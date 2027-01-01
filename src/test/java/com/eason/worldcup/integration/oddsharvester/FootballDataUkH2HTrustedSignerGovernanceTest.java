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

class FootballDataUkH2HTrustedSignerGovernanceTest {
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final String SOURCE = FootballDataUkH2HArtifactAdapter.SOURCE_ID;
    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant HANDOFF = Instant.parse("2026-06-01T00:00:00Z");
    private static final Instant END = Instant.parse("2027-01-01T00:00:00Z");

    @Test
    void loaderResolvesRetiredAndSuccessorKeysAtTheExclusiveHandoffBoundary() throws Exception {
        KeyPair oldPair = keyPair();
        KeyPair newPair = keyPair();
        String oldPublic = encoded(oldPair);
        String newPublic = encoded(newPair);
        var oldEntry = keyEntry("reviewer-test", "old-test-key", oldPublic, START, HANDOFF,
                FootballDataUkH2HTrustedSignerRegistry.KeyStatus.RETIRED, null, null);
        var newEntry = keyEntry("reviewer-test", "new-test-key", newPublic, HANDOFF, END,
                FootballDataUkH2HTrustedSignerRegistry.KeyStatus.ACTIVE, null, "old-test-key");

        var loader = load(document(oldEntry, newEntry));

        assertEquals(oldPublic, loader.trustedSignersForAttestation(
                HANDOFF.minusNanos(1), SOURCE).get(0).publicKeyX509Base64());
        assertEquals(newPublic, loader.trustedSignersForAttestation(
                HANDOFF, SOURCE).get(0).publicKeyX509Base64());
        assertTrue(loader.trustedSignersForAttestation(END, SOURCE).isEmpty());
    }

    @Test
    void loaderNeverResolvesRevokedKeyAndAllowsSuccessorAtRevocationBoundary() throws Exception {
        KeyPair compromisedPair = keyPair();
        KeyPair replacementPair = keyPair();
        String compromisedPublic = encoded(compromisedPair);
        String replacementPublic = encoded(replacementPair);
        var revoked = keyEntry("reviewer-test", "compromised-test-key", compromisedPublic, START, END,
                FootballDataUkH2HTrustedSignerRegistry.KeyStatus.REVOKED, HANDOFF, null);
        var replacement = keyEntry("reviewer-test", "replacement-test-key", replacementPublic,
                HANDOFF, END.plusSeconds(86400),
                FootballDataUkH2HTrustedSignerRegistry.KeyStatus.ACTIVE, null, "compromised-test-key");

        var loader = load(document(revoked, replacement));

        assertTrue(loader.trustedSignersForAttestation(HANDOFF.minusNanos(1), SOURCE).isEmpty());
        var atBoundary = loader.trustedSignersForAttestation(HANDOFF, SOURCE);
        assertEquals(1, atBoundary.size());
        assertEquals(replacementPublic, atBoundary.get(0).publicKeyX509Base64());
        assertNotEquals(compromisedPublic, atBoundary.get(0).publicKeyX509Base64());
    }

    private static FootballDataUkH2HTrustedSignerRegistryLoader load(String json) {
        return TrustedH2HTestAccess.signerLoader(
                new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)), MAPPER);
    }

    private static KeyPair keyPair() throws Exception {
        return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
    }

    private static String encoded(KeyPair pair) {
        return Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
    }

    private static FootballDataUkH2HTrustedSignerRegistry.KeyEntry keyEntry(
            String signer, String keyId, String publicKey, Instant from, Instant to,
            FootballDataUkH2HTrustedSignerRegistry.KeyStatus status, Instant revokedAt, String supersedes) {
        return FootballDataUkH2HTrustedSignerRegistry.keyEntry(
                signer, keyId, publicKey, Set.of(SOURCE), Set.of(FootballDataUkH2HTrustedSignerRegistry.SignerPurpose.ARTIFACT_PROVENANCE), from, to, status, revokedAt, supersedes);
    }

    private static String document(FootballDataUkH2HTrustedSignerRegistry.KeyEntry... entries) {
        StringBuilder keys = new StringBuilder();
        for (var entry : entries) {
            if (!keys.isEmpty()) keys.append(',');
            keys.append("""
                    {
                      "signerId":"%s",
                      "keyId":"%s",
                      "publicKeyX509Base64":"%s",
                      "publicKeySha256":"%s",
                      "authorizedSourceIds":["%s"],\n                      "authorizedPurposes":["ARTIFACT_PROVENANCE"],
                      "validFromInclusive":"%s",
                      "validToExclusive":"%s",
                      "status":"%s",
                      "revokedAt":%s,
                      "supersedesKeyId":%s
                    }
                    """.formatted(entry.signerId(), entry.keyId(), entry.publicKeyX509Base64(),
                    entry.publicKeySha256(), SOURCE, entry.validFromInclusive(), entry.validToExclusive(),
                    entry.status(), entry.revokedAt() == null ? "null" : "\"" + entry.revokedAt() + "\"",
                    entry.supersedesKeyId() == null ? "null" : "\"" + entry.supersedesKeyId() + "\""));
        }
        return "{\"schemaVersion\":2,\"keys\":[" + keys + "]}";
    }
}