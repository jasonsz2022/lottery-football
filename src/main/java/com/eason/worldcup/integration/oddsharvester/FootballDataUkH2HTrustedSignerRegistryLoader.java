package com.eason.worldcup.integration.oddsharvester;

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
import java.util.Set;

/**
 * Loads the application-pinned reviewer trust roots from a local resource.
 *
 * <p>The default resource is deliberately empty. This loader performs no
 * network access, enrollment, persistence, or automatic evidence import.
 * Registry bytes are configuration, never taken from an attestation.</p>
 */
@Component
public final class FootballDataUkH2HTrustedSignerRegistryLoader {
    public static final String DEFAULT_LOCATION =
            "classpath:oddsharvester/football-data-uk-h2h-trusted-signers.json";

    private static final Set<String> ROOT_FIELDS = Set.of("schemaVersion", "keys");
    private static final Set<String> KEY_FIELDS = Set.of(
            "signerId", "keyId", "publicKeyX509Base64", "publicKeySha256",
            "authorizedSourceIds", "validFromInclusive", "validToExclusive",
            "status", "revokedAt", "supersedesKeyId");

    private final FootballDataUkH2HTrustedSignerRegistry.Registry registry;

    @Autowired
    public FootballDataUkH2HTrustedSignerRegistryLoader(
            ResourceLoader resourceLoader,
            ObjectMapper objectMapper,
            @Value("${football-data.h2h-trusted-signer-registry.location:"
                    + DEFAULT_LOCATION + "}") String location) {
        if (resourceLoader == null || objectMapper == null || location == null || location.isBlank()) {
            throw new IllegalArgumentException("H2H trusted signer registry resource configuration is required");
        }
        Resource resource = resourceLoader.getResource(location);
        try (InputStream input = resource.getInputStream()) {
            this.registry = parse(input, objectMapper);
        } catch (IOException exception) {
            throw new IllegalStateException("Unable to load H2H trusted signer registry resource: " + location,
                    exception);
        }
    }

    /** Constructor for offline tests and explicit local-resource loading. */
    public FootballDataUkH2HTrustedSignerRegistryLoader(InputStream input, ObjectMapper objectMapper) {
        if (input == null || objectMapper == null) {
            throw new IllegalArgumentException("H2H trusted signer registry input and mapper are required");
        }
        try (InputStream source = input) {
            this.registry = parse(source, objectMapper);
        } catch (IOException exception) {
            throw new IllegalArgumentException("H2H trusted signer registry document is unreadable", exception);
        }
    }

    public FootballDataUkH2HTrustedSignerRegistry.Registry registry() {
        return registry;
    }

    public List<FootballDataUkH2HSourceEvidenceVerifier.TrustedSigner> trustedSignersForAttestation(
            Instant capturedAt, String requiredSourceId) {
        return registry.trustedSignersForAttestation(capturedAt, requiredSourceId);
    }

    /**
     * Returns no verifier when the pinned registry has no eligible key.
     * Callers must treat an empty result as unavailable evidence, not as success.
     */
    public java.util.Optional<FootballDataUkH2HSourceEvidenceVerifier> verifierForAttestation(
            Instant capturedAt, String requiredSourceId) {
        List<FootballDataUkH2HSourceEvidenceVerifier.TrustedSigner> signers =
                trustedSignersForAttestation(capturedAt, requiredSourceId);
        return signers.isEmpty()
                ? java.util.Optional.empty()
                : java.util.Optional.of(new FootballDataUkH2HSourceEvidenceVerifier(signers));
    }

    private static FootballDataUkH2HTrustedSignerRegistry.Registry parse(
            InputStream input, ObjectMapper objectMapper) throws IOException {
        JsonNode root = objectMapper.readTree(input);
        if (root == null || !root.isObject()) {
            throw reject("REGISTRY_DOCUMENT_OBJECT_REQUIRED");
        }
        requireExactFields(root, ROOT_FIELDS, "REGISTRY_DOCUMENT_FIELDS_INVALID");
        JsonNode schemaVersion = root.get("schemaVersion");
        if (schemaVersion == null || !schemaVersion.isIntegralNumber()
                || !schemaVersion.canConvertToInt()) {
            throw reject("REGISTRY_SCHEMA_VERSION_INVALID");
        }
        JsonNode keysNode = root.get("keys");
        if (keysNode == null || !keysNode.isArray()) {
            throw reject("REGISTRY_KEYS_ARRAY_REQUIRED");
        }

        List<FootballDataUkH2HTrustedSignerRegistry.KeyEntry> keys = new ArrayList<>();
        for (JsonNode key : keysNode) {
            if (!key.isObject()) throw reject("REGISTRY_KEY_ENTRY_OBJECT_REQUIRED");
            requireExactFields(key, KEY_FIELDS, "REGISTRY_KEY_FIELDS_INVALID");
            Set<String> sourceIds = new HashSet<>();
            JsonNode sources = key.get("authorizedSourceIds");
            if (sources == null || !sources.isArray()) {
                throw reject("REGISTRY_SOURCE_AUTHORIZATION_ARRAY_REQUIRED");
            }
            for (JsonNode source : sources) {
                if (!source.isTextual()) throw reject("REGISTRY_SOURCE_AUTHORIZATION_INVALID");
                sourceIds.add(source.textValue());
            }
            keys.add(new FootballDataUkH2HTrustedSignerRegistry.KeyEntry(
                    requiredText(key, "signerId"),
                    requiredText(key, "keyId"),
                    requiredText(key, "publicKeyX509Base64"),
                    requiredText(key, "publicKeySha256"),
                    sourceIds,
                    requiredInstant(key, "validFromInclusive"),
                    requiredInstant(key, "validToExclusive"),
                    parseStatus(key),
                    optionalInstant(key, "revokedAt"),
                    optionalText(key, "supersedesKeyId")));
        }
        return new FootballDataUkH2HTrustedSignerRegistry.Registry(
                schemaVersion.intValue(), keys);
    }

    private static void requireExactFields(JsonNode node, Set<String> expected, String error) {
        Set<String> actual = new HashSet<>();
        Iterator<String> names = node.fieldNames();
        while (names.hasNext()) actual.add(names.next());
        if (!actual.equals(expected)) throw reject(error);
    }

    private static String requiredText(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual() || value.textValue().isBlank()) {
            throw reject("REGISTRY_" + field.toUpperCase(java.util.Locale.ROOT) + "_REQUIRED");
        }
        return value.textValue();
    }

    private static String optionalText(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) return null;
        if (!value.isTextual() || value.textValue().isBlank()) {
            throw reject("REGISTRY_" + field.toUpperCase(java.util.Locale.ROOT) + "_INVALID");
        }
        return value.textValue();
    }

    private static Instant requiredInstant(JsonNode node, String field) {
        String value = requiredText(node, field);
        try {
            return Instant.parse(value);
        } catch (RuntimeException invalid) {
            throw reject("REGISTRY_" + field.toUpperCase(java.util.Locale.ROOT) + "_INVALID");
        }
    }

    private static Instant optionalInstant(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) return null;
        if (!value.isTextual()) throw reject("REGISTRY_" + field.toUpperCase(java.util.Locale.ROOT) + "_INVALID");
        try {
            return Instant.parse(value.textValue());
        } catch (RuntimeException invalid) {
            throw reject("REGISTRY_" + field.toUpperCase(java.util.Locale.ROOT) + "_INVALID");
        }
    }

    private static FootballDataUkH2HTrustedSignerRegistry.KeyStatus parseStatus(JsonNode node) {
        String value = requiredText(node, "status");
        try {
            return FootballDataUkH2HTrustedSignerRegistry.KeyStatus.valueOf(value);
        } catch (IllegalArgumentException invalid) {
            throw reject("REGISTRY_KEY_STATUS_INVALID");
        }
    }

    private static IllegalArgumentException reject(String reason) {
        return new IllegalArgumentException(reason);
    }
}
