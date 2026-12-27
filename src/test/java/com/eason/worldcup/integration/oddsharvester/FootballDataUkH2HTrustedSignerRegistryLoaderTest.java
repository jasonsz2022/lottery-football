package com.eason.worldcup.integration.oddsharvester;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.util.Base64;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class FootballDataUkH2HTrustedSignerRegistryLoaderTest {
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant END = Instant.parse("2027-01-01T00:00:00Z");
    private static final String SOURCE = FootballDataUkH2HArtifactAdapter.SOURCE_ID;

    private static final FootballDataUkH2HTrustedSignerRegistry.SignerPurpose ARTIFACT =
            FootballDataUkH2HTrustedSignerRegistry.SignerPurpose.ARTIFACT_PROVENANCE;

    private static final FootballDataUkH2HTrustedSignerRegistry.SignerPurpose ROW_COVERAGE =
            FootballDataUkH2HTrustedSignerRegistry.SignerPurpose.ROW_COVERAGE;

    private static final FootballDataUkH2HTrustedSignerRegistry.SignerPurpose INVENTORY_COVERAGE =
            FootballDataUkH2HTrustedSignerRegistry.SignerPurpose.INVENTORY_COVERAGE;

    @Test
    void defaultRegistryResourcePinsOwnerKeyForArtifactInventoryAndIdentityReview() throws Exception {
        Instant afterEnrollment = Instant.parse("2026-12-28T00:00:00Z");
        try (var input = getClass().getClassLoader().getResourceAsStream(
                "oddsharvester/football-data-uk-h2h-trusted-signers.json")) {
            assertNotNull(input);
            var loader = TrustedH2HTestAccess.signerLoader(input, MAPPER);

            assertEquals(1, loader.registry().keys().size());
            var key = loader.registry().keys().get(0);
            assertEquals("project-owner-reviewer", key.signerId());
            assertEquals("project-owner-ed25519-20261227", key.keyId());
            assertEquals(Set.of(SOURCE), key.authorizedSourceIds());
            assertEquals(Set.of(ARTIFACT,
                    INVENTORY_COVERAGE,
                    FootballDataUkH2HTrustedSignerRegistry.SignerPurpose.IDENTITY_MAPPING),
                    key.authorizedPurposes());

            assertEquals(1, loader.trustedSignersForInventoryCoverage(afterEnrollment, SOURCE).size());
            assertEquals(1, loader.trustedSignersForPurpose(afterEnrollment, SOURCE,
                    FootballDataUkH2HTrustedSignerRegistry.SignerPurpose.IDENTITY_MAPPING).size());
            assertEquals(1, loader.trustedSignersForAttestation(afterEnrollment, SOURCE).size());
            assertTrue(loader.verifierForAttestation(afterEnrollment, SOURCE).isPresent());
            assertTrue(loader.trustedSignersForPurpose(afterEnrollment, SOURCE, ROW_COVERAGE).isEmpty());
            assertTrue(loader.verifierForAttestation(afterEnrollment, SOURCE).isEmpty());
        }
    }

    @Test
    void loadsOnlyPinnedSignerFieldsAndResolvesVerifierByCaptureTime() throws Exception {
        KeyPair pair = keyPair();
        String publicKey = publicKey(pair);

        var entry = FootballDataUkH2HTrustedSignerRegistry.keyEntry(
                "reviewer-1", "key-1", publicKey,
                Set.of(SOURCE), Set.of(ARTIFACT), START, END,
                FootballDataUkH2HTrustedSignerRegistry.KeyStatus.ACTIVE, null, null);

        var loader = load(document(publicKey, entry.publicKeySha256(), SOURCE));

        assertEquals(1, loader.registry().keys().size());
        assertEquals("key-1", loader.registry().keys().get(0).keyId());
        assertEquals(Set.of(ARTIFACT), loader.registry().keys().get(0).authorizedPurposes());
        assertTrue(loader.verifierForAttestation(START, SOURCE).isPresent());
        assertTrue(loader.verifierForAttestation(END, SOURCE).isEmpty());
    }

    @Test
    void rejectsUnknownOrMissingFieldsRatherThanSilentlyIgnoringThem() {
        assertEquals("REGISTRY_DOCUMENT_FIELDS_INVALID",
                assertThrows(IllegalArgumentException.class,
                        () -> load("{\"schemaVersion\":2,\"keys\":[],\"unexpected\":true}"))
                        .getMessage());

        assertEquals("REGISTRY_KEY_FIELDS_INVALID",
                assertThrows(IllegalArgumentException.class,
                        () -> load("{\"schemaVersion\":2,\"keys\":[{\"keyId\":\"x\"}]}"))
                        .getMessage());
    }

    @Test
    void rejectsDuplicateJsonFieldsAtEveryObjectLevel() {
        assertThrows(Exception.class,
                () -> load("{\"schemaVersion\":2,\"schemaVersion\":2,\"keys\":[]}"));

        assertThrows(Exception.class,
                () -> load("{\"schemaVersion\":2,\"keys\":[{\"signerId\":\"a\",\"signerId\":\"b\"}]}"));
    }

    @Test
    void rejectsTrailingJsonDocumentsAndNonJsonContent() {
        assertEquals("REGISTRY_TRAILING_CONTENT",
                assertThrows(IllegalArgumentException.class,
                        () -> load("{\"schemaVersion\":2,\"keys\":[]} {}")).getMessage());

        assertThrows(IllegalArgumentException.class,
                () -> load("{\"schemaVersion\":2,\"keys\":[]} trailing"));
    }

    @Test
    void rejectsDuplicateAuthorizedSourceIds() throws Exception {
        KeyPair pair = keyPair();
        String publicKey = publicKey(pair);

        var entry = FootballDataUkH2HTrustedSignerRegistry.keyEntry(
                "reviewer-1", "key-1", publicKey,
                Set.of(SOURCE), Set.of(ARTIFACT), START, END,
                FootballDataUkH2HTrustedSignerRegistry.KeyStatus.ACTIVE, null, null);

        String json = """
                {"schemaVersion":2,"keys":[{
                  "signerId":"reviewer-1","keyId":"key-1",
                  "publicKeyX509Base64":"%s","publicKeySha256":"%s",
                  "authorizedSourceIds":["%s","%s"],
                  "authorizedPurposes":["ARTIFACT_PROVENANCE"],
                  "validFromInclusive":"%s","validToExclusive":"%s",
                  "status":"ACTIVE","revokedAt":null,"supersedesKeyId":null
                }]}
                """.formatted(publicKey, entry.publicKeySha256(), SOURCE, SOURCE, START, END);

        assertEquals("REGISTRY_SOURCE_AUTHORIZATION_DUPLICATE",
                assertThrows(IllegalArgumentException.class, () -> load(json)).getMessage());
    }

    @Test
    void resolvesSignersOnlyForExplicitlyAuthorizedPurpose() throws Exception {
        KeyPair pair = keyPair();
        String publicKey = publicKey(pair);

        String artifactDocument = document(publicKey, fingerprint(publicKey), SOURCE);
        var artifactLoader = load(artifactDocument);

        assertEquals(1, artifactLoader.trustedSignersForAttestation(START, SOURCE).size());
        assertTrue(artifactLoader.trustedSignersForPurpose(START, SOURCE, ROW_COVERAGE).isEmpty());

        String coverageDocument = artifactDocument.replace(
                "\"authorizedPurposes\":[\"ARTIFACT_PROVENANCE\"]",
                "\"authorizedPurposes\":[\"ROW_COVERAGE\"]");

        var coverageLoader = load(coverageDocument);

        assertTrue(coverageLoader.trustedSignersForAttestation(START, SOURCE).isEmpty());
        assertEquals(1, coverageLoader.trustedSignersForPurpose(START, SOURCE, ROW_COVERAGE).size());
        assertTrue(coverageLoader.verifierForAttestation(START, SOURCE).isEmpty());
    }

    @Test
    void inventoryCoverageAuthorizationIsIndependentFromArtifactAndRowCoverage() throws Exception {
        KeyPair pair = keyPair();
        String publicKey = publicKey(pair);
        String artifactDocument = document(publicKey, fingerprint(publicKey), SOURCE);
        var artifactLoader = load(artifactDocument);
        assertTrue(artifactLoader.trustedSignersForInventoryCoverage(START, SOURCE).isEmpty());

        String inventoryDocument = artifactDocument.replace(
                "\"authorizedPurposes\":[\"ARTIFACT_PROVENANCE\"]",
                "\"authorizedPurposes\":[\"INVENTORY_COVERAGE\"]");
        var inventoryLoader = load(inventoryDocument);
        assertEquals(1, inventoryLoader.trustedSignersForInventoryCoverage(START, SOURCE).size());
        assertTrue(inventoryLoader.trustedSignersForAttestation(START, SOURCE).isEmpty());
        assertTrue(inventoryLoader.trustedSignersForPurpose(START, SOURCE, ROW_COVERAGE).isEmpty());

        String rowDocument = artifactDocument.replace(
                "\"authorizedPurposes\":[\"ARTIFACT_PROVENANCE\"]",
                "\"authorizedPurposes\":[\"ROW_COVERAGE\"]");
        var rowLoader = load(rowDocument);
        assertTrue(rowLoader.trustedSignersForInventoryCoverage(START, SOURCE).isEmpty());
    }

    @Test
    void rejectsMissingEmptyDuplicateUnknownAndNonStringPurposes() throws Exception {
        KeyPair pair = keyPair();
        String publicKey = publicKey(pair);

        String valid = document(publicKey, fingerprint(publicKey), SOURCE);
        String purposeField = "\"authorizedPurposes\":[\"ARTIFACT_PROVENANCE\"]";

        assertEquals("REGISTRY_KEY_FIELDS_INVALID",
                assertThrows(IllegalArgumentException.class,
                        () -> load(valid.replace(purposeField + ",", "")))
                        .getMessage());

        assertEquals("REGISTRY_PURPOSE_AUTHORIZATION_EMPTY",
                assertThrows(IllegalArgumentException.class,
                        () -> load(valid.replace(purposeField, "\"authorizedPurposes\":[]")))
                        .getMessage());

        assertEquals("REGISTRY_PURPOSE_AUTHORIZATION_DUPLICATE",
                assertThrows(IllegalArgumentException.class,
                        () -> load(valid.replace(purposeField,
                                "\"authorizedPurposes\":[\"ARTIFACT_PROVENANCE\",\"ARTIFACT_PROVENANCE\"]")))
                        .getMessage());

        assertEquals("REGISTRY_PURPOSE_AUTHORIZATION_UNKNOWN",
                assertThrows(IllegalArgumentException.class,
                        () -> load(valid.replace(purposeField,
                                "\"authorizedPurposes\":[\"UNKNOWN\"]")))
                        .getMessage());

        assertEquals("REGISTRY_PURPOSE_AUTHORIZATION_INVALID",
                assertThrows(IllegalArgumentException.class,
                        () -> load(valid.replace(purposeField, "\"authorizedPurposes\":[7]")))
                        .getMessage());

        assertEquals("REGISTRY_PURPOSE_AUTHORIZATION_ARRAY_REQUIRED",
                assertThrows(IllegalArgumentException.class,
                        () -> load(valid.replace(purposeField, "\"authorizedPurposes\":\"ARTIFACT_PROVENANCE\"")))
                        .getMessage());

        assertEquals("REGISTRY_PURPOSE_AUTHORIZATION_INVALID",
                assertThrows(IllegalArgumentException.class,
                        () -> load(valid.replace(purposeField, "\"authorizedPurposes\":[\"   \"]")))
                        .getMessage());
    }

    @Test
    void rejectsUnsupportedSchemaAndMalformedDocuments() {
        assertEquals("REGISTRY_SCHEMA_VERSION_UNSUPPORTED",
                assertThrows(IllegalArgumentException.class,
                        () -> load("{\"schemaVersion\":1,\"keys\":[]}"))
                        .getMessage());

        assertThrows(IllegalArgumentException.class, () -> load("[]"));
        assertThrows(Exception.class, () -> load("{not-json"));
    }

    @Test
    void rejectsUntrustedSourcesAndFingerprintMismatchDuringLoad() throws Exception {
        KeyPair pair = keyPair();
        String publicKey = publicKey(pair);

        String wrongSource = document(publicKey, "0".repeat(64), "other-source");

        assertEquals("REGISTRY_PUBLIC_KEY_FINGERPRINT_MISMATCH",
                assertThrows(IllegalArgumentException.class,
                        () -> load(wrongSource)).getMessage());

        var valid = FootballDataUkH2HTrustedSignerRegistry.keyEntry(
                "reviewer-1", "key-1", publicKey,
                Set.of(SOURCE), Set.of(ARTIFACT), START, END,
                FootballDataUkH2HTrustedSignerRegistry.KeyStatus.ACTIVE, null, null);

        assertEquals("REGISTRY_SOURCE_NOT_ALLOWED",
                assertThrows(IllegalArgumentException.class,
                        () -> load(document(publicKey, valid.publicKeySha256(), "other-source")))
                        .getMessage());
    }

    private static KeyPair keyPair() throws Exception {
        return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
    }

    private static String publicKey(KeyPair pair) {
        return Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
    }

    private static String fingerprint(String publicKey) throws Exception {
        byte[] der = Base64.getDecoder().decode(publicKey);
        return java.util.HexFormat.of().formatHex(
                java.security.MessageDigest.getInstance("SHA-256").digest(der));
    }

    private static FootballDataUkH2HTrustedSignerRegistryLoader load(String json) {
        return TrustedH2HTestAccess.signerLoader(
                new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)), MAPPER);
    }

    private static String document(String publicKey, String fingerprint, String source) {
        return """
                {"schemaVersion":2,"keys":[{
                  "signerId":"reviewer-1","keyId":"key-1",
                  "publicKeyX509Base64":"%s","publicKeySha256":"%s",
                  "authorizedSourceIds":["%s"],
                  "authorizedPurposes":["ARTIFACT_PROVENANCE"],
                  "validFromInclusive":"2026-01-01T00:00:00Z",
                  "validToExclusive":"2027-01-01T00:00:00Z",
                  "status":"ACTIVE","revokedAt":null,"supersedesKeyId":null
                }]}
                """.formatted(publicKey, fingerprint, source);
    }
}