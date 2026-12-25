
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

    private final Optional<VerifiedInventoryEvidence> verifiedEvidence;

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
            this.registry = parse(input, objectMapper);
        } catch (IOException exception) {
            throw new IllegalStateException(
                    "Unable to load H2H inventory registry resource: " + location,
                    exception);
        }

        this.verifiedEvidence = createEvidenceIfEligible();
    }

    private FootballDataUkH2HInventoryRegistryLoader(
            InputStream input,
            ObjectMapper objectMapper) {

        if (input == null || objectMapper == null) {
            throw new IllegalArgumentException(
                    "H2H inventory registry input and mapper are required");
        }

        try (InputStream source = input) {
            this.registry = parse(source, objectMapper);
        } catch (IOException exception) {
            throw new IllegalArgumentException(
                    "H2H inventory registry document is unreadable",
                    exception);
        }

        this.verifiedEvidence = createEvidenceIfEligible();
    }

    public FootballDataUkH2HInventoryRegistry registry() {
        return registry;
    }

    public Optional<VerifiedInventoryEvidence> verifiedInventoryEvidence() {
        return verifiedEvidence;
    }

    boolean owns(VerifiedInventoryEvidence evidence) {
        return evidence != null && evidence.wasVerifiedBy(trustAnchor);
    }

    private Optional<VerifiedInventoryEvidence> createEvidenceIfEligible() {
        if (registry.isEmpty()) {
            return Optional.empty();
        }

        if (REVIEW_REQUIRED.equals(registry.evidenceReference())
                || REVIEW_REQUIRED.equals(registry.reviewer())
                || REVIEW_REQUIRED.equals(registry.inventoryVersion())) {
            throw reject("INVENTORY_REVIEW_METADATA_REQUIRED");
        }

        return Optional.of(new VerifiedInventoryEvidence(registry, trustAnchor));
    }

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

            requireExactFields(
                    seasonNode, SEASON_FIELDS,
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

            seasons.add(
                    new FootballDataUkH2HInventoryRegistry.SeasonInventory(
                            seasonCode,
                            seasonStartInclusive,
                            seasonEndExclusive,
                            divisions));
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

        private VerifiedInventoryEvidence(
                FootballDataUkH2HInventoryRegistry registry,
                Object trustAnchor) {

            if (registry == null || registry.isEmpty() || trustAnchor == null) {
                throw new IllegalArgumentException(
                        "A non-empty inventory and trust anchor are required");
            }

            this.registry = registry;
            this.trustAnchor = trustAnchor;
        }

        public FootballDataUkH2HInventoryRegistry registry() {
            return registry;
        }

        boolean wasVerifiedBy(Object expectedTrustAnchor) {
            return trustAnchor == expectedTrustAnchor;
        }
    }
}
