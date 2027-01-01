
package com.eason.worldcup.integration.oddsharvester;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Instant;
import java.util.Base64;
import java.util.Set;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FootballDataUkH2HInventoryRegistryLoaderTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private static final String VALID_INVENTORY = """
            {
              "schemaVersion": 4,
              "inventoryVersion": "test-inventory-v4",
              "evidenceReference": "test-review-reference",
              "reviewer": "test-reviewer",
              "seasons": [
                {
                  "seasonCode": "2526",
                  "seasonStartInclusive": "2025-08-01",
                  "seasonEndExclusive": "2026-08-01",
                  "divisions": ["E0", "E1"],
                  "expectedPlayedMatchCounts": {"E0": 380, "E1": 552},
                  "expectedPlayedMatchSetSha256": {"E0": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", "E1": "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"}
                },
                {
                  "seasonCode": "2024",
                  "seasonStartInclusive": "2024-08-01",
                  "seasonEndExclusive": "2025-08-01",
                  "divisions": ["SC0"],
                  "expectedPlayedMatchCounts": {"SC0": 12},
                  "expectedPlayedMatchSetSha256": {"SC0": "cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc"}
                }
              ]
            }
            """;

    private FootballDataUkH2HInventoryRegistryLoader load(String json) {
        return TrustedH2HTestAccess.inventoryLoader(
                new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)),
                mapper);
    }

    private void assertRejects(String expectedCode, String json) {
        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> load(json));

        assertEquals(expectedCode, exception.getMessage());
    }

    private String withoutSeasonField(String field) {
        try {
            JsonNode root = mapper.readTree(VALID_INVENTORY);
            for (JsonNode season : root.get("seasons")) {
                ((ObjectNode) season).remove(field);
            }
            return mapper.writeValueAsString(root);
        } catch (Exception exception) {
            throw new AssertionError("Unable to construct inventory test fixture", exception);
        }
    }

    @Test
    void loadsInventoryDataWithoutTreatingSelfAssertedMetadataAsVerifiedEvidence() {
        var loader = load(VALID_INVENTORY);
        var registry = loader.registry();

        assertEquals(4, registry.schemaVersion());
        assertEquals(2, registry.seasons().size());

        var first = registry.seasons().get(0);
        assertEquals("2526", first.seasonCode());
        assertEquals(LocalDate.parse("2025-08-01"),
                first.seasonStartInclusive());
        assertEquals(LocalDate.parse("2026-08-01"),
                first.seasonEndExclusive());
        assertEquals(List.of("E0", "E1"), first.divisions());
        assertEquals("a".repeat(64), first.expectedPlayedMatchSetSha256("E0"));
        assertEquals("b".repeat(64), first.expectedPlayedMatchSetSha256("E1"));

        var second = registry.seasons().get(1);
        assertEquals("2024", second.seasonCode());
        assertEquals(List.of("SC0"), second.divisions());

        assertTrue(loader.verifiedInventoryEvidence().isEmpty());
    }

    @Test
    void onlyInventoryCoverageSignerCanMintEvidenceForExactLoadedBytes() throws Exception {
        String json = """
                {
                  "schemaVersion": 4,
                  "inventoryVersion": "reviewed-inventory-v4",
                  "evidenceReference": "independent-review-2026-12",
                  "reviewer": "reviewer-1",
                  "seasons": [
                    {
                      "seasonCode": "2526",
                      "seasonStartInclusive": "2025-08-01",
                      "seasonEndExclusive": "2026-08-01",
                      "divisions": ["E0"],
                      "expectedPlayedMatchCounts": {"E0": 380},
                      "expectedPlayedMatchSetSha256": {"E0": "dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd"}
                    }
                  ]
                }
                """;
        byte[] raw = json.getBytes(StandardCharsets.UTF_8);
        KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        String publicKey = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
        String fingerprint = FootballDataUkH2HSourceEvidenceVerifier.sha256(pair.getPublic().getEncoded());
        Instant capturedAt = Instant.parse("2026-12-20T12:00:00Z");
        String signerJson = """
                {"schemaVersion":2,"keys":[{
                  "signerId":"reviewer-1","keyId":"inventory-key-1",
                  "publicKeyX509Base64":"%s","publicKeySha256":"%s",
                  "authorizedSourceIds":["%s"],
                  "authorizedPurposes":["INVENTORY_COVERAGE"],
                  "validFromInclusive":"2026-01-01T00:00:00Z",
                  "validToExclusive":"2027-01-01T00:00:00Z",
                  "status":"ACTIVE","revokedAt":null,"supersedesKeyId":null
                }]}
                """.formatted(publicKey, fingerprint, FootballDataUkH2HArtifactAdapter.SOURCE_ID);
        var signerLoader = TrustedH2HTestAccess.signerLoader(
                new ByteArrayInputStream(signerJson.getBytes(StandardCharsets.UTF_8)), mapper);
        var unsigned = new FootballDataUkH2HInventoryEvidenceVerifier.SignedInventoryAttestation(
                FootballDataUkH2HArtifactAdapter.SOURCE_ID, 4, "reviewed-inventory-v4", capturedAt,
                "independent-review-2026-12", "reviewer-1", "reviewer-1", "placeholder");
        Signature signature = Signature.getInstance("Ed25519");
        signature.initSign(pair.getPrivate());
        signature.update(FootballDataUkH2HInventoryEvidenceVerifier.signingPayload(
                unsigned, FootballDataUkH2HSourceEvidenceVerifier.sha256(raw)));
        var attestation = new FootballDataUkH2HInventoryEvidenceVerifier.SignedInventoryAttestation(
                unsigned.sourceId(), unsigned.schemaVersion(), unsigned.inventoryVersion(), unsigned.capturedAt(),
                unsigned.evidenceReference(), unsigned.reviewer(), unsigned.signerId(),
                Base64.getEncoder().encodeToString(signature.sign()));

        var loader = load(json);
        var evidence = loader.verifyEvidence(attestation, signerLoader);
        assertTrue(loader.owns(evidence));
        assertSame(loader.registry(), evidence.registry());
        assertEquals("reviewer-1", evidence.verifiedDocument().signerId());
        assertEquals("reviewed-inventory-v4", evidence.verifiedDocument().inventoryVersion());
        assertEquals(FootballDataUkH2HSourceEvidenceVerifier.sha256(raw),
                evidence.verifiedDocument().rawDocumentSha256());
        assertEquals(FootballDataUkH2HInventoryEvidenceVerifier.VERIFICATION_KIND,
                evidence.verifiedDocument().verificationKind());
        assertArrayEquals(raw, evidence.rawDocumentBytes());
        byte[] exposedInventoryBytes = evidence.rawDocumentBytes();
        exposedInventoryBytes[0] ^= 0x01;
        assertArrayEquals(raw, evidence.rawDocumentBytes(),
                "verified inventory bytes must be defensively copied");
        assertTrue(loader.verifiedInventoryEvidence().isPresent());
    }

    @Test
    void inventoryArtifactPurposeSignerCannotMintInventoryEvidence() throws Exception {
        KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        String publicKey = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
        String fingerprint = FootballDataUkH2HSourceEvidenceVerifier.sha256(pair.getPublic().getEncoded());
        String signerJson = """
                {"schemaVersion":2,"keys":[{
                  "signerId":"reviewer-1","keyId":"artifact-key-1",
                  "publicKeyX509Base64":"%s","publicKeySha256":"%s",
                  "authorizedSourceIds":["%s"],
                  "authorizedPurposes":["ARTIFACT_PROVENANCE"],
                  "validFromInclusive":"2026-01-01T00:00:00Z",
                  "validToExclusive":"2027-01-01T00:00:00Z",
                  "status":"ACTIVE","revokedAt":null,"supersedesKeyId":null
                }]}
                """.formatted(publicKey, fingerprint, FootballDataUkH2HArtifactAdapter.SOURCE_ID);
        var signerLoader = TrustedH2HTestAccess.signerLoader(
                new ByteArrayInputStream(signerJson.getBytes(StandardCharsets.UTF_8)), mapper);
        var attestation = new FootballDataUkH2HInventoryEvidenceVerifier.SignedInventoryAttestation(
                FootballDataUkH2HArtifactAdapter.SOURCE_ID, 4, "test-inventory-v4",
                Instant.parse("2026-12-20T12:00:00Z"), "test-review-reference", "test-reviewer",
                "reviewer-1", "signature");
        var loader = load(VALID_INVENTORY);
        assertEquals("INVENTORY_TRUSTED_SIGNER_REGISTRY_EMPTY",
                assertThrows(IllegalArgumentException.class,
                        () -> loader.verifyEvidence(attestation, signerLoader)).getMessage());
        assertTrue(loader.verifiedInventoryEvidence().isEmpty());
    }

    @Test
    void rejectsMissingExpectedPlayedMatchCounts() {
        String json = withoutSeasonField("expectedPlayedMatchCounts");

        assertRejects("INVENTORY_EXPECTED_PLAYED_MATCH_COUNTS_REQUIRED", json);
    }

    @Test
    void rejectsMissingExpectedPlayedMatchSetDigests() {
        String json = withoutSeasonField("expectedPlayedMatchSetSha256");

        assertRejects("INVENTORY_EXPECTED_PLAYED_MATCH_SET_DIGESTS_REQUIRED", json);
    }

    @Test
    void rejectsPartialExpectedPlayedMatchCounts() {
        String json = VALID_INVENTORY.replace(
                "\"expectedPlayedMatchCounts\": {\"E0\": 380, \"E1\": 552}",
                "\"expectedPlayedMatchCounts\": {\"E0\": 380}");

        assertRejects("INVENTORY_EXPECTED_PLAYED_MATCH_COUNTS_DIVISION_SET_MISMATCH", json);
    }

    @Test
    void rejectsPartialExpectedPlayedMatchSetDigests() {
        String json = VALID_INVENTORY.replace(
                "\"expectedPlayedMatchSetSha256\": {\"E0\": \"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\", \"E1\": \"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb\"}",
                "\"expectedPlayedMatchSetSha256\": {\"E0\": \"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\"}");

        assertRejects("INVENTORY_EXPECTED_PLAYED_MATCH_SET_DIGEST_DIVISION_SET_MISMATCH", json);
    }

    @Test
    void rejectsEmptyExpectedPlayedMatchMetadataMaps() {
        String json = VALID_INVENTORY
                .replace("\"expectedPlayedMatchCounts\": {\"E0\": 380, \"E1\": 552}",
                        "\"expectedPlayedMatchCounts\": {}")
                .replace("\"expectedPlayedMatchSetSha256\": {\"E0\": \"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\", \"E1\": \"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb\"}",
                        "\"expectedPlayedMatchSetSha256\": {}");

        assertRejects("INVENTORY_EXPECTED_PLAYED_MATCH_COUNTS_DIVISION_SET_MISMATCH", json);
    }

    @Test
    void rejectsMalformedPlayedMatchSetDigest() {
        String invalid = VALID_INVENTORY.replace("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", "not-a-sha256");
        assertRejects("INVENTORY_EXPECTED_PLAYED_MATCH_SET_DIGEST_INVALID", invalid);
    }

    @Test
    void emptyInventoryLoadsWithoutVerifiedEvidence() {
        var loader = load("""
                {
                  "schemaVersion": 4,
                  "inventoryVersion": "reviewed-season-division-inventory-v4",
                  "evidenceReference": "REQUIRES_INDEPENDENT_REVIEW",
                  "reviewer": "REQUIRES_INDEPENDENT_REVIEW",
                  "seasons": []
                }
                """);

        assertTrue(loader.registry().isEmpty());
        assertTrue(loader.verifiedInventoryEvidence().isEmpty());
    }

    @Test
    void preservesOriginalSeasonCodesAndPerSeasonDivisions() {
        var registry = load(VALID_INVENTORY).registry();

        assertEquals("2526", registry.seasons().get(0).seasonCode());
        assertEquals("2024", registry.seasons().get(1).seasonCode());
        assertEquals(List.of("E0", "E1"),
                registry.seasons().get(0).divisions());
        assertEquals(List.of("SC0"),
                registry.seasons().get(1).divisions());
    }

    @Test
    void allowsAdjacentHalfOpenSeasonDateRanges() {
        assertDoesNotThrow(() -> load(VALID_INVENTORY));
    }

    @Test
    void rejectsOverlappingSeasonDateRanges() {
        String json = VALID_INVENTORY.replace(
                "\"seasonEndExclusive\": \"2025-08-01\"",
                "\"seasonEndExclusive\": \"2025-10-01\"");

        assertRejects(
                "INVENTORY_SEASON_DATE_RANGES_OVERLAP",
                json);
    }

    @Test
    void rejectsEqualSeasonStartAndEndDates() {
        String json = VALID_INVENTORY.replace(
                "\"seasonEndExclusive\": \"2026-08-01\"",
                "\"seasonEndExclusive\": \"2025-08-01\"");

        assertRejects(
                "INVENTORY_SEASON_DATE_RANGE_INVALID",
                json);
    }

    @Test
    void rejectsSeasonStartAfterEndDate() {
        String json = VALID_INVENTORY.replace(
                "\"seasonStartInclusive\": \"2025-08-01\"",
                "\"seasonStartInclusive\": \"2026-09-01\"");

        assertRejects(
                "INVENTORY_SEASON_DATE_RANGE_INVALID",
                json);
    }

    @Test
    void rejectsInvalidDateFormat() {
        String json = VALID_INVENTORY.replace(
                "\"2025-08-01\"",
                "\"2025/08/01\"");

        assertRejects(
                "INVENTORY_SEASON_START_DATE_INVALID",
                json);
    }

    @Test
    void rejectsImpossibleCalendarDate() {
        String json = VALID_INVENTORY.replace(
                "\"2025-08-01\"",
                "\"2025-02-30\"");

        assertRejects(
                "INVENTORY_SEASON_START_DATE_INVALID",
                json);
    }

    @Test
    void rejectsMissingSeasonStartDateField() {
        String json = VALID_INVENTORY.replace(
                "\"seasonStartInclusive\": \"2025-08-01\",\n",
                "");

        assertRejects(
                "INVENTORY_SEASON_START_REQUIRED",
                json);
    }

    @Test
    void rejectsMissingSeasonEndDateField() {
        String json = VALID_INVENTORY.replace(
                "\"seasonEndExclusive\": \"2026-08-01\",\n",
                "");

        assertRejects(
                "INVENTORY_SEASON_END_REQUIRED",
                json);
    }

    @Test
    void rejectsNullSeasonStartDate() {
        String json = VALID_INVENTORY.replace(
                "\"seasonStartInclusive\": \"2025-08-01\"",
                "\"seasonStartInclusive\": null");

        assertRejects(
                "INVENTORY_SEASON_START_REQUIRED",
                json);
    }

    @Test
    void rejectsNullSeasonEndDate() {
        String json = VALID_INVENTORY.replace(
                "\"seasonEndExclusive\": \"2026-08-01\"",
                "\"seasonEndExclusive\": null");

        assertRejects(
                "INVENTORY_SEASON_END_REQUIRED",
                json);
    }

    @Test
    void rejectsNonTextualSeasonDate() {
        String json = VALID_INVENTORY.replace(
                "\"seasonStartInclusive\": \"2025-08-01\"",
                "\"seasonStartInclusive\": 20250801");

        assertRejects(
                "INVENTORY_SEASON_START_DATE_INVALID",
                json);
    }

    @Test
    void rejectsSchemaVersionOne() {
        String json = VALID_INVENTORY.replace(
                "\"schemaVersion\": 4",
                "\"schemaVersion\": 1");

        assertRejects(
                "INVENTORY_SCHEMA_VERSION_UNSUPPORTED",
                json);
    }

    @Test
    void rejectsDuplicateSeasonCodes() {
        String json = VALID_INVENTORY.replace(
                "\"seasonCode\": \"2024\"",
                "\"seasonCode\": \"2526\"");

        assertThrows(
                IllegalArgumentException.class,
                () -> load(json));
    }

    @Test
    void rejectsDuplicateDivisions() {
        String json = VALID_INVENTORY.replace(
                "\"divisions\": [\"E0\", \"E1\"]",
                "\"divisions\": [\"E0\", \"E0\"]");

        assertThrows(
                IllegalArgumentException.class,
                () -> load(json));
    }

    @Test
    void rejectsInvalidSeasonCode() {
        String json = VALID_INVENTORY.replace(
                "\"seasonCode\": \"2526\"",
                "\"seasonCode\": \"25-26\"");

        assertThrows(
                IllegalArgumentException.class,
                () -> load(json));
    }

    @Test
    void rejectsInvalidDivisionCode() {
        String json = VALID_INVENTORY.replace(
                "\"divisions\": [\"E0\", \"E1\"]",
                "\"divisions\": [\"e0\"]");

        assertThrows(
                IllegalArgumentException.class,
                () -> load(json));
    }

    @Test
    void rejectsUnknownRootField() {
        String json = VALID_INVENTORY.replace(
                "\"schemaVersion\": 4,",
                "\"schemaVersion\": 4,\n  \"unexpected\": true,");

        assertThrows(
                IllegalArgumentException.class,
                () -> load(json));
    }

    @Test
    void rejectsMissingRootField() {
        String json = VALID_INVENTORY.replace(
                "\"reviewer\": \"test-reviewer\",\n",
                "");

        assertRejects(
                "INVENTORY_DOCUMENT_FIELDS_INVALID",
                json);
    }

    @Test
    void rejectsDuplicateJsonKeys() {
        String json = VALID_INVENTORY.replace(
                "\"schemaVersion\": 4,",
                "\"schemaVersion\": 4,\n  \"schemaVersion\": 4,");

        assertThrows(Exception.class, () -> load(json));
    }

    @Test
    void rejectsTrailingJsonContent() {
        assertRejects(
                "INVENTORY_TRAILING_CONTENT",
                VALID_INVENTORY + "{}");
    }

    @Test
    void unsignedInventoryMetadataNeverCreatesVerifiedEvidence() {
        var firstLoader = load(VALID_INVENTORY);
        var secondLoader = load(VALID_INVENTORY);

        assertTrue(firstLoader.verifiedInventoryEvidence().isEmpty());
        assertTrue(secondLoader.verifiedInventoryEvidence().isEmpty());
    }

    @Test
    void rejectsNullSeasonInventory() {
        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> new FootballDataUkH2HInventoryRegistry(
                        4,
                        "test-inventory-v4",
                        "test-review-reference",
                        "test-reviewer",
                        Collections.singletonList(null)));

        assertEquals("INVENTORY_SEASON_REQUIRED", exception.getMessage());
    }

    @Test
    void rejectsNullDivisionEntry() {
        List<String> divisions = new ArrayList<>();
        divisions.add("E0");
        divisions.add(null);

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> new FootballDataUkH2HInventoryRegistry.SeasonInventory(
                        "2526",
                        LocalDate.parse("2025-08-01"),
                        LocalDate.parse("2026-08-01"),
                        divisions));

        assertEquals("INVENTORY_DIVISION_CODE_INVALID", exception.getMessage());
    }

    @Test
    void seasonDivisionsAreDefensivelyCopiedAndImmutable() {
        List<String> divisions = new ArrayList<>(List.of("E0", "E1"));

        var season = new FootballDataUkH2HInventoryRegistry.SeasonInventory(
                "2526",
                LocalDate.parse("2025-08-01"),
                LocalDate.parse("2026-08-01"),
                divisions);

        divisions.add("SC0");

        assertEquals(List.of("E0", "E1"), season.divisions());

        assertThrows(
                UnsupportedOperationException.class,
                () -> season.divisions().add("SC0"));
    }

    @Test
    void registrySeasonsAreDefensivelyCopiedAndImmutable() {
        var season = new FootballDataUkH2HInventoryRegistry.SeasonInventory(
                "2526",
                LocalDate.parse("2025-08-01"),
                LocalDate.parse("2026-08-01"),
                List.of("E0"));

        List<FootballDataUkH2HInventoryRegistry.SeasonInventory> seasons =
                new ArrayList<>(List.of(season));

        var registry = new FootballDataUkH2HInventoryRegistry(
                4,
                "test-inventory-v4",
                "test-review-reference",
                "test-reviewer",
                seasons);

        seasons.clear();

        assertEquals(1, registry.seasons().size());
        assertSame(season, registry.seasons().get(0));

        assertThrows(
                UnsupportedOperationException.class,
                () -> registry.seasons().clear());
    }

    @Test
    void verifiedEvidenceConstructorIsPrivate() {
        Constructor<?>[] constructors =
                FootballDataUkH2HInventoryRegistryLoader
                        .VerifiedInventoryEvidence.class
                        .getDeclaredConstructors();

        assertEquals(1, constructors.length);
        assertTrue(Modifier.isPrivate(constructors[0].getModifiers()));
    }
}
