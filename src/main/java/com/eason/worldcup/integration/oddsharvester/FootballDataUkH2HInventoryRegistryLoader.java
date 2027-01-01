
package com.eason.worldcup.integration.oddsharvester;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@Component
public final class FootballDataUkH2HInventoryRegistryLoader {

    public static final String DEFAULT_LOCATION =
            "classpath:oddsharvester/football-data-uk-h2h-inventory.json";

    private static final String REVIEW_REQUIRED = "REQUIRES_INDEPENDENT_REVIEW";

    private static final DateTimeFormatter DATE_FORMAT =
            DateTimeFormatter.ofPattern("uuuu-MM-dd")
                    .withResolverStyle(ResolverStyle.STRICT);

    private static final Set<String> ROOT_FIELDS = Set.of(
            "schemaVersion",
            "inventoryVersion",
            "evidenceReference",
            "reviewer",
            "seasons");

    private static final Set<String> SEASON_FIELDS = Set.of(
            "seasonCode",
            "seasonStartInclusive",
            "seasonEndExclusive",
            "divisions");

    private final FootballDataUkH2HInventoryRegistry registry;

    private final Object trustAnchor = new Object();

    private Optional<VerifiedInventoryEvidence> verifiedEvidence;

    private final byte[] rawDocumentBytes;

    @Autowired
    private FootballDataUkH2HInventoryRegistryLoader(
            ResourceLoader resourceLoader,
            ObjectMapper objectMapper,
            @Value("${football-data.h2h-inventory-registry.location:"
                    + DEFAULT_LOCATION + "}") String location) {

        if (resourceLoader == null || objectMapper == null
                || location == null || location.isBlank()) {
            throw new IllegalArgumentException(
                    "H2H inventory registry resource configuration is required");
        }

        Resource resource = resourceLoader.getResource(location);

        try (InputStream input = resource.getInputStream()) {
            this.rawDocumentBytes = input.readAllBytes();
            this.registry = parse(new ByteArrayInputStream(rawDocumentBytes), objectMapper);
        } catch (IOException exception) {
            throw new IllegalStateException(
                    "Unable to load H2H inventory registry resource: " + location,
                    exception);
        }

        this.verifiedEvidence = Optional.empty();
    }

    private FootballDataUkH2HInventoryRegistryLoader(
            InputStream input,
            ObjectMapper objectMapper) {

        if (input == null || objectMapper == null) {
            throw new IllegalArgumentException(
                    "H2H inventory registry input and mapper are required");
        }

        try (InputStream source = input) {
            this.rawDocumentBytes = source.readAllBytes();
            this.registry = parse(new ByteArrayInputStream(rawDocumentBytes), objectMapper);
        } catch (IOException exception) {
            throw new IllegalArgumentException(
                    "H2H inventory registry document is unreadable",
                    exception);
        }

        this.verifiedEvidence = Optional.empty();
    }

    public FootballDataUkH2HInventoryRegistry registry() {
        return registry;
    }

    public Optional<VerifiedInventoryEvidence> verifiedInventoryEvidence() {
        return verifiedEvidence;
    }

    /**
     * Mints the inventory-coverage capability only after an authorized
     * reviewer signature verifies the exact raw bytes parsed by this loader.
     */
    public synchronized VerifiedInventoryEvidence verifyEvidence(
            FootballDataUkH2HInventoryEvidenceVerifier.SignedInventoryAttestation attestation,
            FootballDataUkH2HTrustedSignerRegistryLoader signerRegistryLoader) {

        if (attestation == null || signerRegistryLoader == null) {
            throw reject("INVENTORY_ATTESTATION_AND_SIGNER_REGISTRY_REQUIRED");
        }
        if (registry.isEmpty()) {
            throw reject("INVENTORY_SEASONS_EMPTY");
        }
        if (REVIEW_REQUIRED.equals(registry.evidenceReference())
                || REVIEW_REQUIRED.equals(registry.reviewer())) {
            throw reject("INVENTORY_INDEPENDENT_REVIEW_REQUIRED");
        }

        List<FootballDataUkH2HSourceEvidenceVerifier.TrustedSigner> signers =
                signerRegistryLoader.trustedSignersForInventoryCoverage(
                        attestation.capturedAt(),
                        FootballDataUkH2HArtifactAdapter.SOURCE_ID);

        FootballDataUkH2HInventoryEvidenceVerifier.VerifiedInventoryDocument verified =
                new FootballDataUkH2HInventoryEvidenceVerifier(signers)
                        .verify(attestation, rawDocumentBytes);

        if (verified.schemaVersion() != registry.schemaVersion()
                || !verified.inventoryVersion().equals(registry.inventoryVersion())
                || !verified.evidenceReference().equals(registry.evidenceReference())
                || !verified.reviewer().equals(registry.reviewer())) {
            throw reject("INVENTORY_ATTESTATION_METADATA_MISMATCH");
        }

        VerifiedInventoryEvidence evidence =
                new VerifiedInventoryEvidence(registry, trustAnchor, verified, rawDocumentBytes);
        verifiedEvidence = Optional.of(evidence);
        return evidence;
    }

    boolean owns(VerifiedInventoryEvidence evidence) {
        return evidence != null && evidence.wasVerifiedBy(trustAnchor);
    }

    /**
     * Inventory JSON is parsed as data only. It cannot create a trusted
     * coverage capability until the exact raw document bytes are verified
     * against an INVENTORY_COVERAGE-authorized Ed25519 signer.
     */
    private static FootballDataUkH2HInventoryRegistry parse(
            InputStream input,
            ObjectMapper objectMapper) throws IOException {

        JsonFactory factory = new JsonFactory();
        factory.enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);

        JsonNode root;

        try (JsonParser parser = factory.createParser(input)) {
            root = objectMapper.readTree(parser);

            if (parser.nextToken() != null) {
                throw reject("INVENTORY_TRAILING_CONTENT");
            }
        }

        if (root == null || !root.isObject()) {
            throw reject("INVENTORY_DOCUMENT_OBJECT_REQUIRED");
        }

        requireExactFields(
                root, ROOT_FIELDS, "INVENTORY_DOCUMENT_FIELDS_INVALID");

        JsonNode schemaVersionNode = root.get("schemaVersion");

        if (schemaVersionNode == null
                || !schemaVersionNode.isIntegralNumber()
                || !schemaVersionNode.canConvertToInt()) {
            throw reject("INVENTORY_SCHEMA_VERSION_INVALID");
        }

        int schemaVersion = schemaVersionNode.intValue();

        if (schemaVersion
                != FootballDataUkH2HInventoryRegistry.CURRENT_SCHEMA_VERSION) {
            throw reject("INVENTORY_SCHEMA_VERSION_UNSUPPORTED");
        }

        String inventoryVersion = requireText(
                root.get("inventoryVersion"), "INVENTORY_VERSION_REQUIRED");

        String evidenceReference = requireText(
                root.get("evidenceReference"),
                "INVENTORY_EVIDENCE_REFERENCE_REQUIRED");

        String reviewer = requireText(
                root.get("reviewer"), "INVENTORY_REVIEWER_REQUIRED");

        JsonNode seasonsNode = root.get("seasons");

        if (seasonsNode == null || !seasonsNode.isArray()) {
            throw reject("INVENTORY_SEASONS_ARRAY_REQUIRED");
        }

        List<FootballDataUkH2HInventoryRegistry.SeasonInventory> seasons =
                new ArrayList<>();

        for (JsonNode seasonNode : seasonsNode) {
            if (!seasonNode.isObject()) {
                throw reject("INVENTORY_SEASON_OBJECT_REQUIRED");
            }

            // Check required date fields before exact-field validation.
            // This preserves dedicated error codes for missing dates.
            if (!seasonNode.has("seasonStartInclusive")) {
                throw reject("INVENTORY_SEASON_START_REQUIRED");
            }

            if (!seasonNode.has("seasonEndExclusive")) {
                throw reject("INVENTORY_SEASON_END_REQUIRED");
            }

            Set<String> seasonFields = new java.util.HashSet<>(SEASON_FIELDS);
            if (seasonNode.has("expectedPlayedMatchCounts")) {
                seasonFields.add("expectedPlayedMatchCounts");
            }
            if (seasonNode.has("expectedPlayedMatchSetSha256")) {
                seasonFields.add("expectedPlayedMatchSetSha256");
            }
            requireExactFields(
                    seasonNode, seasonFields,
                    "INVENTORY_SEASON_FIELDS_INVALID");

            String seasonCode = requireText(
                    seasonNode.get("seasonCode"),
                    "INVENTORY_SEASON_CODE_REQUIRED");

            LocalDate seasonStartInclusive = requireDate(
                    seasonNode.get("seasonStartInclusive"),
                    "INVENTORY_SEASON_START_REQUIRED",
                    "INVENTORY_SEASON_START_DATE_INVALID");

            LocalDate seasonEndExclusive = requireDate(
                    seasonNode.get("seasonEndExclusive"),
                    "INVENTORY_SEASON_END_REQUIRED",
                    "INVENTORY_SEASON_END_DATE_INVALID");

            JsonNode divisionsNode = seasonNode.get("divisions");

            if (divisionsNode == null || !divisionsNode.isArray()) {
                throw reject("INVENTORY_DIVISIONS_ARRAY_REQUIRED");
            }

            List<String> divisions = new ArrayList<>();

            for (JsonNode divisionNode : divisionsNode) {
                if (!divisionNode.isTextual()) {
                    throw reject("INVENTORY_DIVISION_TEXT_REQUIRED");
                }

                divisions.add(divisionNode.textValue());
            }

            java.util.Map<String, Integer> expectedPlayedMatchCounts = new java.util.LinkedHashMap<>();
            JsonNode expectedCountsNode = seasonNode.get("expectedPlayedMatchCounts");
            if (expectedCountsNode == null) {
                throw reject("INVENTORY_EXPECTED_PLAYED_MATCH_COUNTS_REQUIRED");
            }
            if (expectedCountsNode != null) {
                if (!expectedCountsNode.isObject()) {
                    throw reject("INVENTORY_EXPECTED_PLAYED_MATCH_COUNTS_OBJECT_REQUIRED");
                }
                Iterator<String> countNames = expectedCountsNode.fieldNames();
                while (countNames.hasNext()) {
                    String division = countNames.next();
                    JsonNode countNode = expectedCountsNode.get(division);
                    if (countNode == null || !countNode.isIntegralNumber()
                            || !countNode.canConvertToInt() || countNode.intValue() < 0) {
                        throw reject("INVENTORY_EXPECTED_PLAYED_MATCH_COUNT_INVALID");
                    }
                    expectedPlayedMatchCounts.put(division, countNode.intValue());
                }
            }
            java.util.Map<String, String> expectedPlayedMatchSetSha256 = new java.util.LinkedHashMap<>();
            JsonNode expectedDigestsNode = seasonNode.get("expectedPlayedMatchSetSha256");
            if (expectedDigestsNode == null) {
                throw reject("INVENTORY_EXPECTED_PLAYED_MATCH_SET_DIGESTS_REQUIRED");
            }
            if (expectedDigestsNode != null) {
                if (!expectedDigestsNode.isObject()) {
                    throw reject("INVENTORY_EXPECTED_PLAYED_MATCH_SET_DIGESTS_OBJECT_REQUIRED");
                }
                Iterator<String> digestNames = expectedDigestsNode.fieldNames();
                while (digestNames.hasNext()) {
                    String division = digestNames.next();
                    JsonNode digestNode = expectedDigestsNode.get(division);
                    if (digestNode == null || !digestNode.isTextual()
                            || !digestNode.textValue().matches("(?i)[0-9a-f]{64}")) {
                        throw reject("INVENTORY_EXPECTED_PLAYED_MATCH_SET_DIGEST_INVALID");
                    }
                    expectedPlayedMatchSetSha256.put(division, digestNode.textValue());
                }
            }
            Set<String> requiredDivisionKeys = new java.util.HashSet<>(divisions);
            if (!expectedPlayedMatchCounts.keySet().equals(requiredDivisionKeys)) {
                throw reject("INVENTORY_EXPECTED_PLAYED_MATCH_COUNTS_DIVISION_SET_MISMATCH");
            }
            if (!expectedPlayedMatchSetSha256.keySet().equals(requiredDivisionKeys)) {
                throw reject("INVENTORY_EXPECTED_PLAYED_MATCH_SET_DIGEST_DIVISION_SET_MISMATCH");
            }

            seasons.add(new FootballDataUkH2HInventoryRegistry.SeasonInventory(
                    seasonCode, seasonStartInclusive, seasonEndExclusive, divisions,
                    expectedPlayedMatchCounts, expectedPlayedMatchSetSha256));
        }

        return new FootballDataUkH2HInventoryRegistry(
                schemaVersion,
                inventoryVersion,
                evidenceReference,
                reviewer,
                seasons);
    }

    private static LocalDate requireDate(
            JsonNode node,
            String missingError,
            String invalidError) {

        if (node == null || node.isNull()) {
            throw reject(missingError);
        }

        if (!node.isTextual()) {
            throw reject(invalidError);
        }

        String value = node.textValue();

        if (!value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
            throw reject(invalidError);
        }

        try {
            return LocalDate.parse(value, DATE_FORMAT);
        } catch (DateTimeParseException exception) {
            throw reject(invalidError);
        }
    }

    private static String requireText(JsonNode node, String error) {
        if (node == null || !node.isTextual()
                || node.textValue().isBlank()) {
            throw reject(error);
        }

        return node.textValue();
    }

    private static void requireExactFields(
            JsonNode object,
            Set<String> expectedFields,
            String error) {

        Set<String> actualFields = new java.util.HashSet<>();

        Iterator<String> names = object.fieldNames();

        while (names.hasNext()) {
            actualFields.add(names.next());
        }

        if (!actualFields.equals(expectedFields)) {
            throw reject(error);
        }
    }

    private static IllegalArgumentException reject(String reason) {
        return new IllegalArgumentException(reason);
    }

    /**
     * Unforgeable capability proving that a non-empty inventory
     * was loaded by one particular loader instance.
     */
    public static final class VerifiedInventoryEvidence {

        private final FootballDataUkH2HInventoryRegistry registry;
        private final Object trustAnchor;
        private final FootballDataUkH2HInventoryEvidenceVerifier.VerifiedInventoryDocument verifiedDocument;
        private final byte[] rawDocumentBytes;

        private VerifiedInventoryEvidence(
                FootballDataUkH2HInventoryRegistry registry,
                Object trustAnchor,
                FootballDataUkH2HInventoryEvidenceVerifier.VerifiedInventoryDocument verifiedDocument,
                byte[] rawDocumentBytes) {

            if (registry == null || registry.isEmpty() || trustAnchor == null || verifiedDocument == null
                    || rawDocumentBytes == null || rawDocumentBytes.length == 0
                    || !verifiedDocument.rawDocumentSha256().equalsIgnoreCase(
                            FootballDataUkH2HSourceEvidenceVerifier.sha256(rawDocumentBytes))) {
                throw new IllegalArgumentException(
                        "A non-empty inventory and trust anchor are required");
            }

            this.registry = registry;
            this.trustAnchor = trustAnchor;
            this.verifiedDocument = verifiedDocument;
            this.rawDocumentBytes = rawDocumentBytes.clone();
        }

        public FootballDataUkH2HInventoryEvidenceVerifier.VerifiedInventoryDocument verifiedDocument() {
            return verifiedDocument;
        }

        public FootballDataUkH2HInventoryRegistry registry() {
            return registry;
        }

        /** Exact inventory bytes covered by the independent reviewer's signature. */
        public byte[] rawDocumentBytes() {
            return rawDocumentBytes.clone();
        }

        boolean wasVerifiedBy(Object expectedTrustAnchor) {
            return trustAnchor == expectedTrustAnchor;
        }
    }
}
