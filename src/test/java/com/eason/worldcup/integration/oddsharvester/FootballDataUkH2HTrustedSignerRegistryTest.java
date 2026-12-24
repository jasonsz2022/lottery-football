package com.eason.worldcup.integration.oddsharvester;

import org.junit.jupiter.api.Test;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class FootballDataUkH2HTrustedSignerRegistryTest {
    private static final String SOURCE = FootballDataUkH2HArtifactAdapter.SOURCE_ID;
    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant MID = Instant.parse("2026-06-01T00:00:00Z");
    private static final Instant END = Instant.parse("2027-01-01T00:00:00Z");

    @Test
    void emptyRegistryIsTheOnlyBundledDefaultAndTrustsNobody() {
        var registry = FootballDataUkH2HTrustedSignerRegistry.Registry.empty();

        assertEquals(FootballDataUkH2HTrustedSignerRegistry.CURRENT_SCHEMA_VERSION, registry.schemaVersion());
        assertTrue(registry.keys().isEmpty());
        assertTrue(registry.trustedSignersForAttestation(MID, SOURCE).isEmpty());
        assertThrows(IllegalArgumentException.class,
                () -> new FootballDataUkH2HSourceEvidenceVerifier(registry.trustedSignersForAttestation(MID, SOURCE), new Object()));
    }

    @Test
    void rejectsUnsupportedSchemaDuplicateKeyIdsAndMultipleActiveKeys() throws Exception {
        var key = entry("reviewer", "key-1", keyPair(), START, END,
                FootballDataUkH2HTrustedSignerRegistry.KeyStatus.ACTIVE, null, null);
        assertEquals("REGISTRY_SCHEMA_VERSION_UNSUPPORTED",
                assertThrows(IllegalArgumentException.class,
                        () -> new FootballDataUkH2HTrustedSignerRegistry.Registry(2, List.of())).getMessage());
        assertEquals("REGISTRY_KEY_ID_DUPLICATE",
                assertThrows(IllegalArgumentException.class,
                        () -> new FootballDataUkH2HTrustedSignerRegistry.Registry(1, List.of(key, key))).getMessage());

        var second = entry("reviewer", "key-2", keyPair(), END, END.plusSeconds(1000),
                FootballDataUkH2HTrustedSignerRegistry.KeyStatus.ACTIVE, null, null);
        assertEquals("REGISTRY_MULTIPLE_ACTIVE_KEYS_FOR_SIGNER",
                assertThrows(IllegalArgumentException.class,
                        () -> new FootballDataUkH2HTrustedSignerRegistry.Registry(1, List.of(key, second))).getMessage());
    }

    @Test
    void rejectsUnauthorizedSourcesAndFingerprintTampering() throws Exception {
        KeyPair pair = keyPair();
        var unauthorized = FootballDataUkH2HTrustedSignerRegistry.keyEntry(
                "reviewer", "key-1", Base64.getEncoder().encodeToString(pair.getPublic().getEncoded()),
                Set.of("another-source"), START, END,
                FootballDataUkH2HTrustedSignerRegistry.KeyStatus.ACTIVE, null, null);
        assertEquals("REGISTRY_SOURCE_NOT_ALLOWED",
                assertThrows(IllegalArgumentException.class,
                        () -> new FootballDataUkH2HTrustedSignerRegistry.Registry(1, List.of(unauthorized))).getMessage());

        var valid = entry("reviewer", "key-1", pair, START, END,
                FootballDataUkH2HTrustedSignerRegistry.KeyStatus.ACTIVE, null, null);
        var alteredFingerprint = new FootballDataUkH2HTrustedSignerRegistry.KeyEntry(
                valid.signerId(), valid.keyId(), valid.publicKeyX509Base64(), "0".repeat(64),
                valid.authorizedSourceIds(), valid.validFromInclusive(), valid.validToExclusive(),
                valid.status(), valid.revokedAt(), valid.supersedesKeyId());
        assertEquals("REGISTRY_PUBLIC_KEY_FINGERPRINT_MISMATCH",
                assertThrows(IllegalArgumentException.class,
                        () -> new FootballDataUkH2HTrustedSignerRegistry.Registry(1, List.of(alteredFingerprint))).getMessage());
    }

    @Test
    void expiredAndRevokedKeysAreNeverReturnedAsTrustedSigners() throws Exception {
        KeyPair expiredPair = keyPair();
        var expired = entry("expired", "expired-key", expiredPair,
                START.minusSeconds(100), START,
                FootballDataUkH2HTrustedSignerRegistry.KeyStatus.ACTIVE, null, null);
        KeyPair revokedPair = keyPair();
        var revoked = entry("revoked", "revoked-key", revokedPair, START, END,
                FootballDataUkH2HTrustedSignerRegistry.KeyStatus.REVOKED, MID, null);
        var registry = new FootballDataUkH2HTrustedSignerRegistry.Registry(1, List.of(expired, revoked));

        assertTrue(registry.trustedSignersForAttestation(MID, SOURCE).isEmpty());
    }

    @Test
    void validatesRevocationMetadataAndKeyRotationLineage() throws Exception {
        KeyPair predecessorPair = keyPair();
        var predecessor = entry("reviewer", "old-key", predecessorPair, START, MID,
                FootballDataUkH2HTrustedSignerRegistry.KeyStatus.RETIRED, null, null);
        KeyPair successorPair = keyPair();
        var successor = entry("reviewer", "new-key", successorPair, MID, END,
                FootballDataUkH2HTrustedSignerRegistry.KeyStatus.ACTIVE, null, "old-key");
        var registry = new FootballDataUkH2HTrustedSignerRegistry.Registry(1, List.of(predecessor, successor));
        assertEquals(1, registry.trustedSignersForAttestation(MID, SOURCE).size());

        assertEquals("REGISTRY_REVOKED_KEY_TIMESTAMP_REQUIRED",
                assertThrows(IllegalArgumentException.class,
                        () -> entry("bad", "bad-key", keyPair(), START, END,
                                FootballDataUkH2HTrustedSignerRegistry.KeyStatus.REVOKED, null, null)).getMessage());

        var brokenSuccessor = entry("reviewer", "broken-key", keyPair(), START, END,
                FootballDataUkH2HTrustedSignerRegistry.KeyStatus.ACTIVE, null, "old-key");
        assertEquals("REGISTRY_KEY_VALIDITY_OVERLAP",
                assertThrows(IllegalArgumentException.class,
                        () -> new FootballDataUkH2HTrustedSignerRegistry.Registry(
                                1, List.of(predecessor, brokenSuccessor))).getMessage());

        var orphanSuccessor = entry("reviewer", "orphan-key", keyPair(), MID, END,
                FootballDataUkH2HTrustedSignerRegistry.KeyStatus.ACTIVE, null, "missing-key");
        assertEquals("REGISTRY_KEY_ROTATION_PREDECESSOR_MISSING",
                assertThrows(IllegalArgumentException.class,
                        () -> new FootballDataUkH2HTrustedSignerRegistry.Registry(1, List.of(orphanSuccessor))).getMessage());
    }

    @Test
    void retiredKeyVerifiesHistoricalCaptureButNotCaptureAtOrAfterRetirement() throws Exception {
        KeyPair oldPair = keyPair();
        var retired = entry("reviewer", "old-key", oldPair, START, MID,
                FootballDataUkH2HTrustedSignerRegistry.KeyStatus.RETIRED, null, null);
        var successor = entry("reviewer", "new-key", keyPair(), MID, END,
                FootballDataUkH2HTrustedSignerRegistry.KeyStatus.ACTIVE, null, "old-key");
        var registry = new FootballDataUkH2HTrustedSignerRegistry.Registry(1, List.of(retired, successor));

        Instant historicalCapture = MID.minusSeconds(1);
        var historicalSigners = registry.trustedSignersForAttestation(historicalCapture, SOURCE);
        assertEquals(1, historicalSigners.size());
        assertEquals(Base64.getEncoder().encodeToString(oldPair.getPublic().getEncoded()),
                historicalSigners.get(0).publicKeyX509Base64());

        byte[] bytes = "historical-season-csv".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var unsigned = new FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation(
                SOURCE, "https://www.football-data.co.uk/mmz4281/2021/E0.csv",
                "2021", "E0", "reviewed-v1", historicalCapture,
                FootballDataUkH2HSourceEvidenceVerifier.sha256(bytes), "archive:old",
                "reviewer", Base64.getEncoder().encodeToString(new byte[]{1}));
        var signer = java.security.Signature.getInstance("Ed25519");
        signer.initSign(oldPair.getPrivate());
        signer.update(FootballDataUkH2HSourceEvidenceVerifier.signingPayload(unsigned));
        var signed = new FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation(
                unsigned.sourceId(), unsigned.sourceUrl(), unsigned.seasonCode(), unsigned.divisionCode(),
                unsigned.sourceVersion(), unsigned.capturedAt(), unsigned.artifactSha256(),
                unsigned.archiveReference(), unsigned.signerId(),
                Base64.getEncoder().encodeToString(signer.sign()));
        var verified = new FootballDataUkH2HSourceEvidenceVerifier(historicalSigners, new Object()).verify(signed, bytes);
        assertEquals(historicalCapture, verified.capturedAt());

        assertTrue(registry.trustedSignersForAttestation(MID, SOURCE).stream()
                .allMatch(candidate -> !candidate.publicKeyX509Base64()
                        .equals(Base64.getEncoder().encodeToString(oldPair.getPublic().getEncoded()))));
    }

    @Test
    void revokedKeyIsNeverProjectedAndSuccessorCanStartAtRevocationBoundary() throws Exception {
        KeyPair revokedPair = keyPair();
        var revoked = entry("reviewer", "compromised-key", revokedPair, START, END,
                FootballDataUkH2HTrustedSignerRegistry.KeyStatus.REVOKED, MID, null);
        var successor = entry("reviewer", "replacement-key", keyPair(), MID, END.plusSeconds(1000),
                FootballDataUkH2HTrustedSignerRegistry.KeyStatus.ACTIVE, null, "compromised-key");
        var registry = new FootballDataUkH2HTrustedSignerRegistry.Registry(1, List.of(revoked, successor));

        assertEquals(1, registry.trustedSignersForAttestation(MID, SOURCE).size());
        assertFalse(registry.trustedSignersForAttestation(MID.minusSeconds(1), SOURCE).stream()
                .anyMatch(candidate -> candidate.publicKeyX509Base64()
                        .equals(Base64.getEncoder().encodeToString(revokedPair.getPublic().getEncoded()))));

        var earlySuccessor = entry("reviewer", "early-replacement-key", keyPair(),
                MID.minusSeconds(1), END.plusSeconds(2000),
                FootballDataUkH2HTrustedSignerRegistry.KeyStatus.ACTIVE, null, "compromised-key");
        assertEquals("REGISTRY_KEY_ROTATION_LINK_INVALID",
                assertThrows(IllegalArgumentException.class,
                        () -> new FootballDataUkH2HTrustedSignerRegistry.Registry(
                                1, List.of(revoked, earlySuccessor))).getMessage());
    }

    @Test
    void rejectsRevocationTimestampOutsideTheKeyValidityInterval() throws Exception {
        assertEquals("REGISTRY_REVOCATION_TIMESTAMP_OUTSIDE_VALIDITY",
                assertThrows(IllegalArgumentException.class,
                        () -> entry("reviewer", "bad-revocation", keyPair(), START, MID,
                                FootballDataUkH2HTrustedSignerRegistry.KeyStatus.REVOKED,
                                MID, null)).getMessage());
    }

    private static FootballDataUkH2HTrustedSignerRegistry.KeyEntry entry(
            String signer, String keyId, KeyPair pair, Instant from, Instant to,
            FootballDataUkH2HTrustedSignerRegistry.KeyStatus status, Instant revokedAt, String supersedes) {
        return FootballDataUkH2HTrustedSignerRegistry.keyEntry(
                signer, keyId, Base64.getEncoder().encodeToString(pair.getPublic().getEncoded()),
                Set.of(SOURCE), from, to, status, revokedAt, supersedes);
    }

    private static KeyPair keyPair() throws Exception {
        return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
    }
}
