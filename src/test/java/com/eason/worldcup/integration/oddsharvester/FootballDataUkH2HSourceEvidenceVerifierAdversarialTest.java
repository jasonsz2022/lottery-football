package com.eason.worldcup.integration.oddsharvester;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Instant;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FootballDataUkH2HSourceEvidenceVerifierAdversarialTest {
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final String SOURCE = FootballDataUkH2HArtifactAdapter.SOURCE_ID;
    private static final String SIGNER = "offline-reviewer";
    private static final Instant KEY_START = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant CAPTURED = Instant.parse("2026-12-20T12:00:00Z");
    private static final Instant OTHER_CAPTURED = Instant.parse("2026-12-21T12:00:00Z");
    private static final Instant KEY_END = Instant.parse("2027-01-01T00:00:00Z");
    private static final byte[] ARTIFACT =
            "Div,Date,HomeTeam,AwayTeam,FTHG,FTAG,FTR\r\nE0,12/09/20,Fulham,Arsenal,0,3,A\r\n"
                    .getBytes(StandardCharsets.UTF_8);

    @Test
    void malformedSignatureBase64CannotCreateVerifiedEvidence() throws Exception {
        KeyPair trusted = keyPair();
        var valid = signed(trusted, CAPTURED, "archive:season-2021:E0");
        var malformed = copy(valid, valid.capturedAt(), valid.archiveReference(), "%%%not-base64%%%");

        assertRejected(trusted, malformed, "ATTESTATION_ENCODING_INVALID");
    }

    @Test
    void validBase64WithWrongSignatureBytesCannotCreateVerifiedEvidence() throws Exception {
        KeyPair trusted = keyPair();
        var valid = signed(trusted, CAPTURED, "archive:season-2021:E0");
        var invalid = copy(valid, valid.capturedAt(), valid.archiveReference(),
                Base64.getEncoder().encodeToString(new byte[64]));

        assertRejected(trusted, invalid, "ATTESTATION_SIGNATURE_INVALID");
    }

    @Test
    void signatureFromDifferentPrivateKeyCannotMasqueradeUnderTrustedSignerId() throws Exception {
        KeyPair trusted = keyPair();
        KeyPair attacker = keyPair();
        var forged = signed(attacker, CAPTURED, "archive:season-2021:E0");

        assertRejected(trusted, forged, "ATTESTATION_SIGNATURE_INVALID");
    }

    @Test
    void captureTimeAndArchiveReferenceAreCryptographicallyBound() throws Exception {
        KeyPair trusted = keyPair();
        var valid = signed(trusted, CAPTURED, "archive:season-2021:E0");

        var changedCaptureTime = copy(valid, OTHER_CAPTURED, valid.archiveReference(),
                valid.signatureBase64());
        var changedArchiveReference = copy(valid, valid.capturedAt(), "archive:substituted-artifact",
                valid.signatureBase64());

        assertRejected(trusted, changedCaptureTime, "ATTESTATION_SIGNATURE_INVALID");
        assertRejected(trusted, changedArchiveReference, "ATTESTATION_SIGNATURE_INVALID");
    }

    private static void assertRejected(
            KeyPair trusted, FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation attestation,
            String expectedReason) throws Exception {
        var verifier = loader(trusted).verifierForAttestation(attestation.capturedAt(), SOURCE).orElseThrow();

        var rejected = assertThrows(IllegalArgumentException.class,
                () -> verifier.verify(attestation, ARTIFACT));

        assertEquals(expectedReason, rejected.getMessage());
    }

    private static FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation signed(
            KeyPair pair, Instant capturedAt, String archiveReference) throws Exception {
        String digest = FootballDataUkH2HSourceEvidenceVerifier.sha256(ARTIFACT);
        var unsigned = new FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation(
                SOURCE, "https://www.football-data.co.uk/mmz4281/2021/E0.csv",
                "2021", "E0", "offline-adversarial-test-v1", capturedAt,
                digest, archiveReference, SIGNER, Base64.getEncoder().encodeToString(new byte[]{1}));
        Signature signature = Signature.getInstance("Ed25519");
        signature.initSign(pair.getPrivate());
        signature.update(FootballDataUkH2HSourceEvidenceVerifier.signingPayload(unsigned));
        return copy(unsigned, capturedAt, archiveReference,
                Base64.getEncoder().encodeToString(signature.sign()));
    }

    private static FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation copy(
            FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation source,
            Instant capturedAt, String archiveReference, String signatureBase64) {
        return new FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation(
                source.sourceId(), source.sourceUrl(), source.seasonCode(), source.divisionCode(),
                source.sourceVersion(), capturedAt, source.artifactSha256(), archiveReference,
                source.signerId(), signatureBase64);
    }

    private static FootballDataUkH2HTrustedSignerRegistryLoader loader(KeyPair pair) throws Exception {
        String publicKey = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
        String fingerprint = java.util.HexFormat.of().formatHex(
                java.security.MessageDigest.getInstance("SHA-256").digest(pair.getPublic().getEncoded()));
        String json = """
                {"schemaVersion":2,"keys":[{
                  "signerId":"%s","keyId":"offline-test-key",
                  "publicKeyX509Base64":"%s","publicKeySha256":"%s",
                  "authorizedSourceIds":["%s"],
                      "authorizedPurposes":["ARTIFACT_PROVENANCE"],
                  "validFromInclusive":"%s","validToExclusive":"%s",
                  "status":"ACTIVE","revokedAt":null,"supersedesKeyId":null
                }]}
                """.formatted(SIGNER, publicKey, fingerprint, SOURCE, KEY_START, KEY_END);
        return TrustedH2HTestAccess.signerLoader(
                new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)), MAPPER);
    }

    private static KeyPair keyPair() throws Exception {
        return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
    }
}
