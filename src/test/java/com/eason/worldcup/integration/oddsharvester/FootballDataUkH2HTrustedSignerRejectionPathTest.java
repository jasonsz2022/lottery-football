package com.eason.worldcup.integration.oddsharvester;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.*;

class FootballDataUkH2HTrustedSignerRejectionPathTest {
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final String SOURCE = FootballDataUkH2HArtifactAdapter.SOURCE_ID;
    private static final String SIGNER = "offline-reviewer";
    private static final Instant CAPTURED = Instant.parse("2026-12-20T12:00:00Z");
    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant END = Instant.parse("2027-01-01T00:00:00Z");
    private static final Instant REVOCATION = Instant.parse("2026-12-21T00:00:00Z");
    private static final byte[] ARTIFACT =
            "Div,Date,HomeTeam,AwayTeam,FTHG,FTAG,FTR\r\nE0,12/09/20,Fulham,Arsenal,0,3,A\r\n"
                    .getBytes(StandardCharsets.UTF_8);

    @Test
    void malformedPublicKeyEncodingIsRejectedWhileLoadingTheTrustRegistry() throws Exception {
        String json = document("%%%not-base64%%%", "0".repeat(64), SOURCE,
                START, END, "ACTIVE", null);

        assertEquals("REGISTRY_PUBLIC_KEY_ENCODING_INVALID",
                assertThrows(IllegalArgumentException.class, () -> load(json)).getMessage());
    }

    @Test
    void undecodableEd25519KeyCannotProduceVerifiedEvidence() throws Exception {
        KeyPair signingPair = keyPair();
        byte[] invalidDer = new byte[]{1, 2, 3};
        String invalidPublicKey = Base64.getEncoder().encodeToString(invalidDer);
        String fingerprint = sha256(invalidDer);
        var loader = load(document(invalidPublicKey, fingerprint, SOURCE,
                START, END, "ACTIVE", null));
        var verifier = loader.verifierForAttestation(CAPTURED, SOURCE).orElseThrow();
        var signed = signed(signingPair, CAPTURED);

        assertThrows(IllegalStateException.class, () -> verifier.verify(signed, ARTIFACT));
    }

    @Test
    void expiredSignerCannotProduceVerifiedEvidence() throws Exception {
        KeyPair pair = keyPair();
        var loader = load(document(encoded(pair), fingerprint(pair), SOURCE,
                START.minusSeconds(86400), START, "ACTIVE", null));

        assertTrue(loader.verifierForAttestation(CAPTURED, SOURCE).isEmpty());
        assertTrue(loader.trustedSignersForAttestation(CAPTURED, SOURCE).isEmpty());
    }

    @Test
    void revokedSignerCannotProduceEvidenceEvenForCaptureBeforeRevocation() throws Exception {
        KeyPair pair = keyPair();
        var loader = load(document(encoded(pair), fingerprint(pair), SOURCE,
                START, END, "REVOKED", REVOCATION.toString()));

        assertTrue(loader.verifierForAttestation(REVOCATION.minusNanos(1), SOURCE).isEmpty());
        assertTrue(loader.trustedSignersForAttestation(REVOCATION.minusNanos(1), SOURCE).isEmpty());
    }

    @Test
    void keyNotAuthorizedForFootballDataSourceCannotEnterTheTrustRegistry() throws Exception {
        KeyPair pair = keyPair();
        String json = document(encoded(pair), fingerprint(pair), "another-source",
                START, END, "ACTIVE", null);

        assertEquals("REGISTRY_SOURCE_NOT_ALLOWED",
                assertThrows(IllegalArgumentException.class, () -> load(json)).getMessage());
    }

    @Test
    void validButUntrustedPublicKeyCannotProduceVerifiedEvidence() throws Exception {
        KeyPair trustedPair = keyPair();
        KeyPair untrustedPair = keyPair();
        var loader = load(document(encoded(trustedPair), fingerprint(trustedPair), SOURCE,
                START, END, "ACTIVE", null));
        var verifier = loader.verifierForAttestation(CAPTURED, SOURCE).orElseThrow();
        var signedByDifferentPrivateKey = signed(untrustedPair, CAPTURED);

        assertEquals("ATTESTATION_SIGNATURE_INVALID",
                assertThrows(IllegalArgumentException.class,
                        () -> verifier.verify(signedByDifferentPrivateKey, ARTIFACT)).getMessage());
    }

    @Test
    void activeAuthorizedSignerCanProduceEvidenceAsPositiveControl() throws Exception {
        KeyPair pair = keyPair();
        var loader = load(document(encoded(pair), fingerprint(pair), SOURCE,
                START, END, "ACTIVE", null));

        var evidence = loader.verifierForAttestation(CAPTURED, SOURCE).orElseThrow()
                .verify(signed(pair, CAPTURED), ARTIFACT);

        assertEquals(SIGNER, evidence.signerId());
        assertEquals(FootballDataUkH2HSourceEvidenceVerifier.sha256(ARTIFACT), evidence.artifactSha256());
    }

    private static FootballDataUkH2HTrustedSignerRegistryLoader load(String json) {
        return TrustedH2HTestAccess.signerLoader(
                new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)), MAPPER);
    }

    private static String document(
            String publicKey, String fingerprint, String source, Instant from, Instant to,
            String status, String revokedAt) {
        return """
                {"schemaVersion":2,"keys":[{
                  "signerId":"%s","keyId":"offline-key",
                  "publicKeyX509Base64":"%s","publicKeySha256":"%s",
                  "authorizedSourceIds":["%s"],
                      "authorizedPurposes":["ARTIFACT_PROVENANCE"],
                  "validFromInclusive":"%s","validToExclusive":"%s",
                  "status":"%s","revokedAt":%s,"supersedesKeyId":null
                }]}
                """.formatted(SIGNER, publicKey, fingerprint,
                source, from, to, status, revokedAt == null ? "null" : "\"" + revokedAt + "\"");
    }

    private static String encoded(KeyPair pair) {
        return Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
    }

    private static String fingerprint(KeyPair pair) throws Exception {
        return sha256(pair.getPublic().getEncoded());
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static KeyPair keyPair() throws Exception {
        return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
    }

    private static FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation signed(
            KeyPair pair, Instant capturedAt) throws Exception {
        String digest = FootballDataUkH2HSourceEvidenceVerifier.sha256(ARTIFACT);
        var unsigned = new FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation(
                SOURCE, "https://www.football-data.co.uk/mmz4281/2021/E0.csv",
                "2021", "E0", "offline-signer-rejection-test-v1", capturedAt,
                digest, "archive:season-2021:E0", SIGNER, Base64.getEncoder().encodeToString(new byte[]{1}));
        Signature signature = Signature.getInstance("Ed25519");
        signature.initSign(pair.getPrivate());
        signature.update(FootballDataUkH2HSourceEvidenceVerifier.signingPayload(unsigned));
        return new FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation(
                unsigned.sourceId(), unsigned.sourceUrl(), unsigned.seasonCode(), unsigned.divisionCode(),
                unsigned.sourceVersion(), unsigned.capturedAt(), unsigned.artifactSha256(),
                unsigned.archiveReference(), unsigned.signerId(),
                Base64.getEncoder().encodeToString(signature.sign()));
    }
}
