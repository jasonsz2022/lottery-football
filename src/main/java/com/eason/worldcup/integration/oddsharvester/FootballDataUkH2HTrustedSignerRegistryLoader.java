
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
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Component
public final class FootballDataUkH2HTrustedSignerRegistryLoader {
    public static final String DEFAULT_LOCATION =
            "classpath:oddsharvester/football-data-uk-h2h-trusted-signers.json";

    private static final Set<String> ROOT_FIELDS =
            Set.of("schemaVersion", "keys");

    private static final Set<String> KEY_FIELDS = Set.of(
            "signerId",
            "keyId",
            "publicKeyX509Base64",
            "publicKeySha256",
            "authorizedSourceIds",
            "authorizedPurposes",
            "validFromInclusive",
            "validToExclusive",
            "status",
            "revokedAt",
            "supersedesKeyId"
    );

    private final FootballDataUkH2HTrustedSignerRegistry.Registry registry;
    private final Object trustAnchor = new Object();

    @Autowired
    private FootballDataUkH2HTrustedSignerRegistryLoader(
            ResourceLoader resourceLoader,
            ObjectMapper objectMapper,
            @Value("${football-data.h2h-trusted-signer-registry.location:"
                    + DEFAULT_LOCATION + "}") String location) {

        if (resourceLoader == null
                || objectMapper == null
                || location == null
                || location.isBlank()) {
            throw new IllegalArgumentException(
                    "H2H trusted signer registry resource configuration is required");
        }

        Resource resource = resourceLoader.getResource(location);

        try (InputStream input = resource.getInputStream()) {
            this.registry = parse(input, objectMapper);
        } catch (IOException exception) {
            throw new IllegalStateException(
                    "Unable to load H2H trusted signer registry resource: " + location,
                    exception);
        }
    }

    private FootballDataUkH2HTrustedSignerRegistryLoader(
            InputStream input,
            ObjectMapper objectMapper) {

        if (input == null || objectMapper == null) {
            throw new IllegalArgumentException(
                    "H2H trusted signer registry input and mapper are required");
        }

        try (InputStream source = input) {
            this.registry = parse(source, objectMapper);
        } catch (IOException exception) {
            throw new IllegalArgumentException(
                    "H2H trusted signer registry document is unreadable",
                    exception);
        }
    }

    public FootballDataUkH2HTrustedSignerRegistry.Registry registry() {
        return registry;
    }

    boolean owns(
            FootballDataUkH2HSourceEvidenceVerifier.VerifiedArtifactEvidence evidence) {
        return evidence != null && evidence.wasVerifiedBy(trustAnchor);
    }

    public List<FootballDataUkH2HSourceEvidenceVerifier.TrustedSigner>
    trustedSignersForAttestation(
            Instant capturedAt,
            String requiredSourceId) {

        return trustedSignersForPurpose(
                capturedAt,
                requiredSourceId,
                FootballDataUkH2HTrustedSignerRegistry.SignerPurpose.ARTIFACT_PROVENANCE);
    }

    public List<FootballDataUkH2HSourceEvidenceVerifier.TrustedSigner>
    trustedSignersForPurpose(
            Instant capturedAt,
            String requiredSourceId,
            FootballDataUkH2HTrustedSignerRegistry.SignerPurpose purpose) {

        return registry.trustedSignersForPurpose(
                capturedAt,
                requiredSourceId,
                purpose);
    }

    /**
     * Resolve only keys explicitly authorized to sign the independent inventory
     * coverage attestation. Artifact and row-coverage keys are never promoted.
     */
    public List<FootballDataUkH2HSourceEvidenceVerifier.TrustedSigner>
    trustedSignersForInventoryCoverage(Instant capturedAt, String requiredSourceId) {
        return trustedSignersForPurpose(
                capturedAt,
                requiredSourceId,
                FootballDataUkH2HTrustedSignerRegistry.SignerPurpose.INVENTORY_COVERAGE);
    }

    public java.util.Optional<FootballDataUkH2HSourceEvidenceVerifier>
    verifierForAttestation(
            Instant capturedAt,
            String requiredSourceId) {

        List<FootballDataUkH2HSourceEvidenceVerifier.TrustedSigner> signers =
                trustedSignersForPurpose(
                        capturedAt,
                        requiredSourceId,
                        FootballDataUkH2HTrustedSignerRegistry.SignerPurpose.ARTIFACT_PROVENANCE);

        return signers.isEmpty()
                ? java.util.Optional.empty()
                : java.util.Optional.of(
                        new FootballDataUkH2HSourceEvidenceVerifier(signers, trustAnchor));
    }

    private static FootballDataUkH2HTrustedSignerRegistry.Registry parse(
            InputStream input,
            ObjectMapper objectMapper) throws IOException {

        JsonFactory factory = new JsonFactory();
        factory.enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);

        JsonNode root;

        try (JsonParser parser = factory.createParser(input)) {
            root = objectMapper.readTree(parser);

            if (parser.nextToken() != null) {
                throw reject("REGISTRY_TRAILING_CONTENT");
            }
        }

        if (root == null || !root.isObject()) {
            throw reject("REGISTRY_DOCUMENT_OBJECT_REQUIRED");
        }

        requireExactFields(
                root,
                ROOT_FIELDS,
                "REGISTRY_DOCUMENT_FIELDS_INVALID");

        JsonNode schemaVersion = root.get("schemaVersion");

        if (schemaVersion == null
                || !schemaVersion.isIntegralNumber()
                || !schemaVersion.canConvertToInt()) {
            throw reject("REGISTRY_SCHEMA_VERSION_INVALID");
        }

        int version = schemaVersion.intValue();

        if (version != FootballDataUkH2HTrustedSignerRegistry.CURRENT_SCHEMA_VERSION) {
            throw reject("REGISTRY_SCHEMA_VERSION_UNSUPPORTED");
        }

        JsonNode keysNode = root.get("keys");

        if (keysNode == null || !keysNode.isArray()) {
            throw reject("REGISTRY_KEYS_ARRAY_REQUIRED");
        }

        List<FootballDataUkH2HTrustedSignerRegistry.KeyEntry> keys =
                new ArrayList<>();

        for (JsonNode key : keysNode) {
            if (!key.isObject()) {
                throw reject("REGISTRY_KEY_ENTRY_OBJECT_REQUIRED");
            }

            requireExactFields(
                    key,
                    KEY_FIELDS,
                    "REGISTRY_KEY_FIELDS_INVALID");

            Set<String> sourceIds = parseSourceIds(key);
            Set<FootballDataUkH2HTrustedSignerRegistry.SignerPurpose> purposes =
                    parsePurposes(key);

            keys.add(new FootballDataUkH2HTrustedSignerRegistry.KeyEntry(
                    requiredText(key, "signerId"),
                    requiredText(key, "keyId"),
                    requiredText(key, "publicKeyX509Base64"),
                    requiredText(key, "publicKeySha256"),
                    sourceIds,
                    purposes,
                    requiredInstant(key, "validFromInclusive"),
                    requiredInstant(key, "validToExclusive"),
                    parseStatus(key),
                    optionalInstant(key, "revokedAt"),
                    optionalText(key, "supersedesKeyId")
            ));
        }

        return new FootballDataUkH2HTrustedSignerRegistry.Registry(
                version,
                keys);
    }

    private static Set<String> parseSourceIds(JsonNode key) {
        Set<String> sourceIds = new HashSet<>();

        JsonNode sources = key.get("authorizedSourceIds");

        if (sources == null || !sources.isArray()) {
            throw reject("REGISTRY_SOURCE_AUTHORIZATION_ARRAY_REQUIRED");
        }

        for (JsonNode source : sources) {
            if (!source.isTextual() || source.textValue().isBlank()) {
                throw reject("REGISTRY_SOURCE_AUTHORIZATION_INVALID");
            }

            if (!sourceIds.add(source.textValue())) {
                throw reject("REGISTRY_SOURCE_AUTHORIZATION_DUPLICATE");
            }
        }

        return Set.copyOf(sourceIds);
    }

    private static Set<FootballDataUkH2HTrustedSignerRegistry.SignerPurpose>
    parsePurposes(JsonNode key) {

        JsonNode purposesNode = key.get("authorizedPurposes");

        if (purposesNode == null || purposesNode.isNull()) {
            throw reject("REGISTRY_KEY_FIELDS_INVALID");
        }

        if (!purposesNode.isArray()) {
            throw reject("REGISTRY_PURPOSE_AUTHORIZATION_ARRAY_REQUIRED");
        }

        Set<FootballDataUkH2HTrustedSignerRegistry.SignerPurpose> purposes =
                new HashSet<>();

        for (JsonNode purposeNode : purposesNode) {
            if (!purposeNode.isTextual()
                    || purposeNode.textValue().isBlank()) {
                throw reject("REGISTRY_PURPOSE_AUTHORIZATION_INVALID");
            }

            final FootballDataUkH2HTrustedSignerRegistry.SignerPurpose purpose;

            try {
                purpose =
                        FootballDataUkH2HTrustedSignerRegistry.SignerPurpose.valueOf(
                                purposeNode.textValue());
            } catch (IllegalArgumentException invalid) {
                throw reject("REGISTRY_PURPOSE_AUTHORIZATION_UNKNOWN");
            }

            if (!purposes.add(purpose)) {
                throw reject("REGISTRY_PURPOSE_AUTHORIZATION_DUPLICATE");
            }
        }

        if (purposes.isEmpty()) {
            throw reject("REGISTRY_PURPOSE_AUTHORIZATION_EMPTY");
        }

        return Set.copyOf(purposes);
    }

    private static void requireExactFields(
            JsonNode node,
            Set<String> expected,
            String error) {

        Set<String> actual = new HashSet<>();
        Iterator<String> names = node.fieldNames();

        while (names.hasNext()) {
            actual.add(names.next());
        }

        if (!actual.equals(expected)) {
            throw reject(error);
        }
    }

    private static String requiredText(JsonNode node, String field) {
        JsonNode value = node.get(field);

        if (value == null
                || !value.isTextual()
                || value.textValue().isBlank()) {
            throw reject(
                    "REGISTRY_" + field.toUpperCase(Locale.ROOT) + "_REQUIRED");
        }

        return value.textValue();
    }

    private static String optionalText(JsonNode node, String field) {
        JsonNode value = node.get(field);

        if (value == null || value.isNull()) {
            return null;
        }

        if (!value.isTextual() || value.textValue().isBlank()) {
            throw reject(
                    "REGISTRY_" + field.toUpperCase(Locale.ROOT) + "_INVALID");
        }

        return value.textValue();
    }

    private static Instant requiredInstant(JsonNode node, String field) {
        try {
            return Instant.parse(requiredText(node, field));
        } catch (RuntimeException invalid) {
            throw reject(
                    "REGISTRY_" + field.toUpperCase(Locale.ROOT) + "_INVALID");
        }
    }

    private static Instant optionalInstant(JsonNode node, String field) {
        JsonNode value = node.get(field);

        if (value == null || value.isNull()) {
            return null;
        }

        if (!value.isTextual()) {
            throw reject(
                    "REGISTRY_" + field.toUpperCase(Locale.ROOT) + "_INVALID");
        }

        try {
            return Instant.parse(value.textValue());
        } catch (RuntimeException invalid) {
            throw reject(
                    "REGISTRY_" + field.toUpperCase(Locale.ROOT) + "_INVALID");
        }
    }

    private static FootballDataUkH2HTrustedSignerRegistry.KeyStatus
    parseStatus(JsonNode node) {

        try {
            return FootballDataUkH2HTrustedSignerRegistry.KeyStatus.valueOf(
                    requiredText(node, "status"));
        } catch (IllegalArgumentException invalid) {
            throw reject("REGISTRY_KEY_STATUS_INVALID");
        }
    }

    private static IllegalArgumentException reject(String reason) {
        return new IllegalArgumentException(reason);
    }
}
