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

    @Test
    void defaultRegistryResourceIsEmptyAndProducesNoVerifier() throws Exception {
        try (var input = getClass().getClassLoader().getResourceAsStream(
                "oddsharvester/football-data-uk-h2h-trusted-signers.json")) {
            assertNotNull(input);
            var loader = new FootballDataUkH2HTrustedSignerRegistryLoader(input, MAPPER);
            assertTrue(loader.registry().keys().isEmpty());
            assertTrue(loader.trustedSignersForAttestation(START, SOURCE).isEmpty());
            assertTrue(loader.verifierForAttestation(START, SOURCE).isEmpty());
        }
    }

    @Test
    void loadsOnlyPinnedSignerFieldsAndResolvesVerifierByCaptureTime() throws Exception {
        KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        String publicKey = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
        var entry = FootballDataUkH2HTrustedSignerRegistry.keyEntry(
                "reviewer-1", "key-1", publicKey, Set.of(SOURCE), START, END,
                FootballDataUkH2HTrustedSignerRegistry.KeyStatus.ACTIVE, null, null);
        String json = """
                {"schemaVersion":1,"keys":[{
                  "signerId":"reviewer-1","keyId":"key-1",
                  "publicKeyX509Base64":"%s","publicKeySha256":"%s",
                  "authorizedSourceIds":["%s"],
                  "validFromInclusive":"%s","validToExclusive":"%s",
                  "status":"ACTIVE","revokedAt":null,"supersedesKeyId":null
                }]}
                """.formatted(publicKey, entry.publicKeySha256(), SOURCE, START, END);
        var loader = load(json);
        assertEquals(1, loader.registry().keys().size());
        assertEquals("key-1", loader.registry().keys().get(0).keyId());
        assertTrue(loader.verifierForAttestation(START, SOURCE).isPresent());
        assertTrue(loader.verifierForAttestation(END, SOURCE).isEmpty());
    }

    @Test
    void rejectsUnknownOrMissingFieldsRatherThanSilentlyIgnoringThem() {
        assertEquals("REGISTRY_DOCUMENT_FIELDS_INVALID",
                assertThrows(IllegalArgumentException.class,
                        () -> load("{\"schemaVersion\":1,\"keys\":[],\"unexpected\":true}")).getMessage());
        assertEquals("REGISTRY_KEY_FIELDS_INVALID",
                assertThrows(IllegalArgumentException.class,
                        () -> load("{\"schemaVersion\":1,\"keys\":[{\"keyId\":\"x\"}]}")).getMessage());
    }

    @Test
    void rejectsDuplicateJsonFieldsAtEveryObjectLevel() {
        assertThrows(Exception.class, () -> load("{\"schemaVersion\":1,\"schemaVersion\":1,\"keys\":[]}"));
        assertThrows(Exception.class, () -> load("{\"schemaVersion\":1,\"keys\":[{\"signerId\":\"a\",\"signerId\":\"b\"}]}"));
    }

    @Test
    void rejectsTrailingJsonDocumentsAndNonJsonContent() {
        assertEquals("REGISTRY_TRAILING_CONTENT",
                assertThrows(IllegalArgumentException.class,
                        () -> load("{\"schemaVersion\":1,\"keys\":[]} {}")).getMessage());
        assertEquals("REGISTRY_TRAILING_CONTENT",
                assertThrows(IllegalArgumentException.class,
                        () -> load("{\"schemaVersion\":1,\"keys\":[]} trailing")).getMessage());
    }

    @Test
    void rejectsDuplicateAuthorizedSourceIds() throws Exception {
        KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        String publicKey = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
        var entry = FootballDataUkH2HTrustedSignerRegistry.keyEntry(
                "reviewer-1", "key-1", publicKey, Set.of(SOURCE), START, END,
                FootballDataUkH2HTrustedSignerRegistry.KeyStatus.ACTIVE, null, null);
        String json = """
                {"schemaVersion":1,"keys":[{
                  "signerId":"reviewer-1","keyId":"key-1",
                  "publicKeyX509Base64":"%s","publicKeySha256":"%s",
                  "authorizedSourceIds":["%s","%s"],
                  "validFromInclusive":"%s","validToExclusive":"%s",
                  "status":"ACTIVE","revokedAt":null,"supersedesKeyId":null
                }]}
                """.formatted(publicKey, entry.publicKeySha256(), SOURCE, SOURCE, START, END);
        assertEquals("REGISTRY_SOURCE_AUTHORIZATION_DUPLICATE",
                assertThrows(IllegalArgumentException.class, () -> load(json)).getMessage());
    }

    @Test
    void rejectsUnsupportedSchemaAndMalformedDocuments() {
        assertEquals("REGISTRY_SCHEMA_VERSION_UNSUPPORTED",
                assertThrows(IllegalArgumentException.class,
                        () -> load("{\"schemaVersion\":2,\"keys\":[]}")).getMessage());
        assertThrows(IllegalArgumentException.class, () -> load("[]"));
        assertThrows(Exception.class, () -> load("{not-json"));
    }

    @Test
    void rejectsUntrustedSourcesAndFingerprintMismatchDuringLoad() throws Exception {
        KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        String publicKey = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
        String wrongSource = document(publicKey, "0".repeat(64), "other-source");
        assertEquals("REGISTRY_PUBLIC_KEY_FINGERPRINT_MISMATCH",
                assertThrows(IllegalArgumentException.class, () -> load(wrongSource)).getMessage());
        var valid = FootballDataUkH2HTrustedSignerRegistry.keyEntry(
                "reviewer-1", "key-1", publicKey, Set.of(SOURCE), START, END,
                FootballDataUkH2HTrustedSignerRegistry.KeyStatus.ACTIVE, null, null);
        assertEquals("REGISTRY_SOURCE_NOT_ALLOWED",
                assertThrows(IllegalArgumentException.class,
                        () -> load(document(publicKey, valid.publicKeySha256(), "other-source"))).getMessage());
    }

    private static FootballDataUkH2HTrustedSignerRegistryLoader load(String json) {
        return new FootballDataUkH2HTrustedSignerRegistryLoader(
                new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)), MAPPER);
    }

    private static String document(String publicKey, String fingerprint, String source) {
        return """
                {"schemaVersion":1,"keys":[{
                  "signerId":"reviewer-1","keyId":"key-1",
                  "publicKeyX509Base64":"%s","publicKeySha256":"%s",
                  "authorizedSourceIds":["%s"],
                  "validFromInclusive":"2026-01-01T00:00:00Z",
                  "validToExclusive":"2027-01-01T00:00:00Z",
                  "status":"ACTIVE","revokedAt":null,"supersedesKeyId":null
                }]}
                """.formatted(publicKey, fingerprint, source);
    }
}