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
import java.io.ByteArrayInputStream;
import java.util.Optional;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

@Component
public final class FootballDataUkH2HSourceIdentityRegistryLoader {
    public static final String DEFAULT_LOCATION =
            "classpath:oddsharvester/football-data-uk-h2h-source-identity-registry.json";

    private static final DateTimeFormatter DATE_FORMAT =
            DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT);
    private static final Set<String> ROOT_FIELDS =
            Set.of("schemaVersion", "teamMappings", "competitionMappings");
    private static final Set<String> TEAM_FIELDS = Set.of(
            "seasonCode", "divisionCode", "sourceTeamName", "canonicalTeamId", "status",
            "evidenceReference", "evidenceCapturedAt", "verifiedAt", "verifier",
            "validFromInclusive", "validToExclusive");
    private static final Set<String> COMPETITION_FIELDS = Set.of(
            "seasonCode", "divisionCode", "canonicalCompetitionId", "status",
            "evidenceReference", "evidenceCapturedAt", "verifiedAt", "verifier",
            "validFromInclusive", "validToExclusive");

    private final FootballDataUkH2HSourceIdentityRegistry registry;
    private final byte[] rawDocumentBytes;
    private final Object trustAnchor = new Object();
    private Optional<VerifiedFootballDataUkH2HSourceIdentityRegistry> verifiedRegistry = Optional.empty();

    @Autowired
    private FootballDataUkH2HSourceIdentityRegistryLoader(
            ResourceLoader resourceLoader,
            ObjectMapper objectMapper,
            @Value("${football-data.h2h-source-identity-registry.location:"
                    + DEFAULT_LOCATION + "}") String location) {
        if (resourceLoader == null || objectMapper == null || location == null || location.isBlank()) {
            throw new IllegalArgumentException("SOURCE_IDENTITY_REGISTRY_RESOURCE_REQUIRED");
        }
        Resource resource = resourceLoader.getResource(location);
        try (InputStream input = resource.getInputStream()) {
            this.rawDocumentBytes = input.readAllBytes();
            this.registry = parse(new ByteArrayInputStream(rawDocumentBytes), objectMapper);
        } catch (IOException exception) {
            throw new IllegalStateException(
                    "Unable to load Football-Data UK H2H source identity registry: " + location,
                    exception);
        }
    }

    FootballDataUkH2HSourceIdentityRegistryLoader(InputStream input, ObjectMapper objectMapper) {
        if (input == null || objectMapper == null) {
            throw new IllegalArgumentException("SOURCE_IDENTITY_REGISTRY_INPUT_REQUIRED");
        }
        try (InputStream source = input) {
            this.rawDocumentBytes = source.readAllBytes();
            this.registry = parse(new ByteArrayInputStream(rawDocumentBytes), objectMapper);
        } catch (IOException exception) {
            throw new IllegalArgumentException("SOURCE_IDENTITY_REGISTRY_DOCUMENT_UNREADABLE", exception);
        }
    }

    /** Parsed data only; production consumers must use the verified capability. */
    public FootballDataUkH2HSourceIdentityRegistry registry() {
        return registry;
    }

    public synchronized Optional<VerifiedFootballDataUkH2HSourceIdentityRegistry> verifiedRegistry() {
        return verifiedRegistry;
    }

    /** Verifies the exact bytes parsed by this loader using IDENTITY_MAPPING-only keys. */
    public synchronized VerifiedFootballDataUkH2HSourceIdentityRegistry verifyEvidence(
            FootballDataUkH2HSourceIdentityEvidenceVerifier.SignedIdentityAttestation attestation,
            FootballDataUkH2HTrustedSignerRegistryLoader signerRegistryLoader) {
        if (attestation == null || signerRegistryLoader == null)
            throw reject("SOURCE_IDENTITY_ATTESTATION_AND_SIGNER_REGISTRY_REQUIRED");
        if (registry.isEmpty()) throw reject("SOURCE_IDENTITY_REGISTRY_EMPTY");
        var signers = signerRegistryLoader.trustedSignersForPurpose(
                attestation.capturedAt(), FootballDataUkH2HArtifactAdapter.SOURCE_ID,
                FootballDataUkH2HTrustedSignerRegistry.SignerPurpose.IDENTITY_MAPPING);
        var verified = new FootballDataUkH2HSourceIdentityEvidenceVerifier(signers)
                .verify(attestation, rawDocumentBytes);
        VerifiedFootballDataUkH2HSourceIdentityRegistry capability =
                new VerifiedFootballDataUkH2HSourceIdentityRegistry(registry, trustAnchor, verified);
        verifiedRegistry = Optional.of(capability);
        return capability;
    }

    boolean owns(VerifiedFootballDataUkH2HSourceIdentityRegistry capability) {
        return capability != null && capability.wasIssuedBy(trustAnchor);
    }

    private static FootballDataUkH2HSourceIdentityRegistry parse(
            InputStream input, ObjectMapper objectMapper) throws IOException {
        JsonFactory factory = new JsonFactory();
        factory.enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
        JsonNode root;
        try (JsonParser parser = factory.createParser(input)) {
            root = objectMapper.readTree(parser);
            if (parser.nextToken() != null) throw reject("SOURCE_IDENTITY_TRAILING_CONTENT");
        }
        if (root == null || !root.isObject()) throw reject("SOURCE_IDENTITY_DOCUMENT_OBJECT_REQUIRED");
        requireExactFields(root, ROOT_FIELDS, "SOURCE_IDENTITY_DOCUMENT_FIELDS_INVALID");
        JsonNode version = root.get("schemaVersion");
        if (version == null || !version.isIntegralNumber() || !version.canConvertToInt()) {
            throw reject("SOURCE_IDENTITY_SCHEMA_VERSION_INVALID");
        }
        int schemaVersion = version.intValue();
        if (schemaVersion != FootballDataUkH2HSourceIdentityRegistry.CURRENT_SCHEMA_VERSION) {
            throw reject("SOURCE_IDENTITY_SCHEMA_VERSION_UNSUPPORTED");
        }
        JsonNode teamsNode = root.get("teamMappings");
        JsonNode competitionsNode = root.get("competitionMappings");
        if (teamsNode == null || !teamsNode.isArray()) {
            throw reject("SOURCE_IDENTITY_TEAM_MAPPINGS_ARRAY_REQUIRED");
        }
        if (competitionsNode == null || !competitionsNode.isArray()) {
            throw reject("SOURCE_IDENTITY_COMPETITION_MAPPINGS_ARRAY_REQUIRED");
        }

        List<FootballDataUkH2HSourceIdentityRegistry.TeamMapping> teams = new ArrayList<>();
        for (JsonNode node : teamsNode) {
            if (!node.isObject()) throw reject("SOURCE_IDENTITY_TEAM_MAPPING_OBJECT_REQUIRED");
            requireExactFields(node, TEAM_FIELDS, "SOURCE_IDENTITY_TEAM_MAPPING_FIELDS_INVALID");
            teams.add(new FootballDataUkH2HSourceIdentityRegistry.TeamMapping(
                    text(node, "seasonCode", "SOURCE_IDENTITY_TEAM_SEASON_REQUIRED"),
                    text(node, "divisionCode", "SOURCE_IDENTITY_TEAM_DIVISION_REQUIRED"),
                    text(node, "sourceTeamName", "SOURCE_IDENTITY_TEAM_NAME_REQUIRED"),
                    text(node, "canonicalTeamId", "SOURCE_IDENTITY_TEAM_ID_REQUIRED"),
                    status(node, "status", "SOURCE_IDENTITY_TEAM_STATUS_INVALID"),
                    text(node, "evidenceReference", "SOURCE_IDENTITY_TEAM_EVIDENCE_REQUIRED"),
                    instant(node, "evidenceCapturedAt", "SOURCE_IDENTITY_TEAM_CAPTURE_TIME_INVALID"),
                    instant(node, "verifiedAt", "SOURCE_IDENTITY_TEAM_VERIFIED_TIME_INVALID"),
                    text(node, "verifier", "SOURCE_IDENTITY_TEAM_VERIFIER_REQUIRED"),
                    date(node, "validFromInclusive", false, "SOURCE_IDENTITY_TEAM_VALID_FROM_INVALID"),
                    date(node, "validToExclusive", true, "SOURCE_IDENTITY_TEAM_VALID_TO_INVALID")));
        }

        List<FootballDataUkH2HSourceIdentityRegistry.CompetitionMapping> competitions = new ArrayList<>();
        for (JsonNode node : competitionsNode) {
            if (!node.isObject()) throw reject("SOURCE_IDENTITY_COMPETITION_MAPPING_OBJECT_REQUIRED");
            requireExactFields(node, COMPETITION_FIELDS,
                    "SOURCE_IDENTITY_COMPETITION_MAPPING_FIELDS_INVALID");
            competitions.add(new FootballDataUkH2HSourceIdentityRegistry.CompetitionMapping(
                    text(node, "seasonCode", "SOURCE_IDENTITY_COMPETITION_SEASON_REQUIRED"),
                    text(node, "divisionCode", "SOURCE_IDENTITY_COMPETITION_DIVISION_REQUIRED"),
                    text(node, "canonicalCompetitionId", "SOURCE_IDENTITY_COMPETITION_ID_REQUIRED"),
                    status(node, "status", "SOURCE_IDENTITY_COMPETITION_STATUS_INVALID"),
                    text(node, "evidenceReference", "SOURCE_IDENTITY_COMPETITION_EVIDENCE_REQUIRED"),
                    instant(node, "evidenceCapturedAt", "SOURCE_IDENTITY_COMPETITION_CAPTURE_TIME_INVALID"),
                    instant(node, "verifiedAt", "SOURCE_IDENTITY_COMPETITION_VERIFIED_TIME_INVALID"),
                    text(node, "verifier", "SOURCE_IDENTITY_COMPETITION_VERIFIER_REQUIRED"),
                    date(node, "validFromInclusive", false,
                            "SOURCE_IDENTITY_COMPETITION_VALID_FROM_INVALID"),
                    date(node, "validToExclusive", true,
                            "SOURCE_IDENTITY_COMPETITION_VALID_TO_INVALID")));
        }
        return new FootballDataUkH2HSourceIdentityRegistry(schemaVersion, teams, competitions);
    }

    private static String text(JsonNode object, String field, String error) {
        JsonNode node = object.get(field);
        if (node == null || !node.isTextual() || node.textValue().isBlank()) throw reject(error);
        return node.textValue();
    }

    private static Instant instant(JsonNode object, String field, String error) {
        String value = text(object, field, error);
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException invalid) {
            throw reject(error);
        }
    }

    private static LocalDate date(JsonNode object, String field, boolean nullable, String error) {
        JsonNode node = object.get(field);
        if (node == null || node.isNull()) {
            if (nullable) return null;
            throw reject(error);
        }
        if (!node.isTextual() || !node.textValue().matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
            throw reject(error);
        }
        try {
            return LocalDate.parse(node.textValue(), DATE_FORMAT);
        } catch (DateTimeParseException invalid) {
            throw reject(error);
        }
    }

    private static FootballDataUkH2HSourceIdentityRegistry.VerificationStatus status(
            JsonNode object, String field, String error) {
        String value = text(object, field, error);
        try {
            return FootballDataUkH2HSourceIdentityRegistry.VerificationStatus.valueOf(value);
        } catch (IllegalArgumentException invalid) {
            throw reject(error);
        }
    }

    private static void requireExactFields(JsonNode object, Set<String> expected, String error) {
        Set<String> actual = new java.util.HashSet<>();
        Iterator<String> names = object.fieldNames();
        while (names.hasNext()) actual.add(names.next());
        if (!actual.equals(expected)) throw reject(error);
    }

    private static IllegalArgumentException reject(String reason) {
        return new IllegalArgumentException(reason);
    }
}