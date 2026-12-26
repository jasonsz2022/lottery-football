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
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FootballDataUkH2HSourceEvidenceFieldBindingTest {
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final String SOURCE = FootballDataUkH2HArtifactAdapter.SOURCE_ID;
    private static final String SIGNER = "offline-field-binding-reviewer";
    private static final Instant KEY_START = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant CAPTURED = Instant.parse("2026-12-20T12:00:00Z");
    private static final Instant KEY_END = Instant.parse("2027-01-01T00:00:00Z");
    private static final String URL = "https://www.football-data.co.uk/mmz4281/2021/E0.csv";
    private static final String VERSION = "offline-field-binding-v1";
    private static final byte[] ARTIFACT =
            "Div,Date,HomeTeam,AwayTeam,FTHG,FTAG,FTR\r\nE0,12/09/20,Fulham,Arsenal,0,3,A\r\n"
                    .getBytes(StandardCharsets.UTF_8);

    @Test
    void alternateOfficialHostIsStillCryptographicallyBound() throws Exception {
        KeyPair trusted = keyPair();
        var valid = signed(trusted, ARTIFACT);
        var changedUrl = copy(valid, "https://football-data.co.uk/mmz4281/2021/E0.csv",
                valid.seasonCode(), valid.divisionCode(), valid.sourceVersion(),
                valid.artifactSha256());

        assertRejected(trusted, changedUrl, ARTIFACT, "ATTESTATION_SIGNATURE_INVALID");
    }

    @Test
    void seasonAndDivisionMetadataAreCryptographicallyBound() throws Exception {
        KeyPair trusted = keyPair();
        var valid = signed(trusted, ARTIFACT);
        var changedSeason = copy(valid,
                "https://www.football-data.co.uk/mmz4281/2020/E0.csv",
                "2020", valid.divisionCode(), valid.sourceVersion(), valid.artifactSha256());
        var changedDivision = copy(valid,
                "https://www.football-data.co.uk/mmz4281/2021/E1.csv",
                valid.seasonCode(), "E1", valid.sourceVersion(), valid.artifactSha256());

        assertRejected(trusted, changedSeason, ARTIFACT, "ATTESTATION_SIGNATURE_INVALID");
        assertRejected(trusted, changedDivision, ARTIFACT, "ATTESTATION_SIGNATURE_INVALID");

        var seasonOnly = copy(valid, valid.sourceUrl(), "2020", valid.divisionCode(),
                valid.sourceVersion(), valid.artifactSha256());
        var divisionOnly = copy(valid, valid.sourceUrl(), valid.seasonCode(), "E1",
                valid.sourceVersion(), valid.artifactSha256());
        assertFalse(java.util.Arrays.equals(
                FootballDataUkH2HSourceEvidenceVerifier.signingPayload(valid),
                FootballDataUkH2HSourceEvidenceVerifier.signingPayload(seasonOnly)));
        assertFalse(java.util.Arrays.equals(
                FootballDataUkH2HSourceEvidenceVerifier.signingPayload(valid),
                FootballDataUkH2HSourceEvidenceVerifier.signingPayload(divisionOnly)));
    }

    @Test
    void signerIdIsCryptographicallyBoundAcrossTrustedSigners() throws Exception {
        KeyPair originalSigner = keyPair();
        KeyPair alternateSigner = keyPair();
        var valid = signed(originalSigner, ARTIFACT);
        var changedSignerId = copySigner(valid, "offline-field-binding-alternate");

        var verifier = loader(originalSigner, alternateSigner)
                .verifierForAttestation(valid.capturedAt(), SOURCE).orElseThrow();
        assertRejected(verifier, changedSignerId, ARTIFACT, "ATTESTATION_SIGNATURE_INVALID");
    }

    @Test
    void sourceVersionIsCryptographicallyBound() throws Exception {
        KeyPair trusted = keyPair();
        var valid = signed(trusted, ARTIFACT);
        var changedVersion = copy(valid, valid.sourceUrl(), valid.seasonCode(),
                valid.divisionCode(), "substituted-source-version", valid.artifactSha256());

        assertRejected(trusted, changedVersion, ARTIFACT, "ATTESTATION_SIGNATURE_INVALID");
    }

    @Test
    void artifactDigestIsCryptographicallyBoundWhenReplacementBytesMatchReplacementDigest()
            throws Exception {
        KeyPair trusted = keyPair();
        var valid = signed(trusted, ARTIFACT);
        byte[] replacement = (new String(ARTIFACT, StandardCharsets.UTF_8)
                + "E0,13/09/20,Leeds,Liverpool,0,3,A\r\n")
                .getBytes(StandardCharsets.UTF_8);
        var changedDigest = copy(valid, valid.sourceUrl(), valid.seasonCode(),
                valid.divisionCode(), valid.sourceVersion(), sha256(replacement));

        assertRejected(trusted, changedDigest, replacement, "ATTESTATION_SIGNATURE_INVALID");
    }

    @Test
    void artifactBytesMustMatchTheSignedDigest() throws Exception {
        KeyPair trusted = keyPair();
        var valid = signed(trusted, ARTIFACT);
        byte[] substituted = "different artifact bytes".getBytes(StandardCharsets.UTF_8);

        assertRejected(trusted, valid, substituted, "ARTIFACT_BYTES_DIGEST_MISMATCH");
    }

    private static void assertRejected(KeyPair trusted,
            FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation attestation,
            byte[] artifact, String expectedReason) throws Exception {
        var verifier = loader(trusted)
                .verifierForAttestation(attestation.capturedAt(), SOURCE).orElseThrow();
        assertRejected(verifier, attestation, artifact, expectedReason);
    }

    private static void assertRejected(FootballDataUkH2HSourceEvidenceVerifier verifier,
            FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation attestation,
            byte[] artifact, String expectedReason) {
        var rejected = assertThrows(IllegalArgumentException.class,
                () -> verifier.verify(attestation, artifact));
        assertEquals(expectedReason, rejected.getMessage());
    }

    private static FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation signed(
            KeyPair pair, byte[] artifact) throws Exception {
        var unsigned = new FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation(
                SOURCE, URL, "2021", "E0", VERSION, CAPTURED, sha256(artifact),
                "archive:offline-field-binding:2021:E0", SIGNER,
                Base64.getEncoder().encodeToString(new byte[]{1}));
        Signature signature = Signature.getInstance("Ed25519");
        signature.initSign(pair.getPrivate());
        signature.update(FootballDataUkH2HSourceEvidenceVerifier.signingPayload(unsigned));
        return copy(unsigned, unsigned.sourceUrl(), unsigned.seasonCode(), unsigned.divisionCode(),
                unsigned.sourceVersion(), unsigned.artifactSha256(),
                Base64.getEncoder().encodeToString(signature.sign()));
    }

    private static FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation copySigner(
            FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation source,
            String signerId) {
        return new FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation(
                source.sourceId(), source.sourceUrl(), source.seasonCode(), source.divisionCode(),
                source.sourceVersion(), source.capturedAt(), source.artifactSha256(),
                source.archiveReference(), signerId, source.signatureBase64());
    }

    private static FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation copy(
            FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation source,
            String sourceUrl, String seasonCode, String divisionCode, String sourceVersion,
            String digest) {
        return copy(source, sourceUrl, seasonCode, divisionCode, sourceVersion, digest,
                source.signatureBase64());
    }

    private static FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation copy(
            FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation source,
            String sourceUrl, String seasonCode, String divisionCode, String sourceVersion,
            String digest, String signature) {
        return new FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation(
                source.sourceId(), sourceUrl, seasonCode, divisionCode, sourceVersion,
                source.capturedAt(), digest, source.archiveReference(), source.signerId(), signature);
    }

    private static FootballDataUkH2HTrustedSignerRegistryLoader loader(KeyPair pair) throws Exception {
        String publicKey = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
        String fingerprint = sha256(pair.getPublic().getEncoded());
        String json = """
                {"schemaVersion":2,"keys":[{
                  "signerId":"%s","keyId":"offline-field-binding-key",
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

    private static FootballDataUkH2HTrustedSignerRegistryLoader loader(
            KeyPair first, KeyPair second) throws Exception {
        String firstPublicKey = Base64.getEncoder().encodeToString(first.getPublic().getEncoded());
        String firstFingerprint = sha256(first.getPublic().getEncoded());
        String secondPublicKey = Base64.getEncoder().encodeToString(second.getPublic().getEncoded());
        String secondFingerprint = sha256(second.getPublic().getEncoded());
        String json = """
                {"schemaVersion":2,"keys":[
                  {"signerId":"%s","keyId":"offline-field-binding-key-1",
                   "publicKeyX509Base64":"%s","publicKeySha256":"%s",
                   "authorizedSourceIds":["%s"],
                      "authorizedPurposes":["ARTIFACT_PROVENANCE"],
                   "validFromInclusive":"%s","validToExclusive":"%s",
                   "status":"ACTIVE","revokedAt":null,"supersedesKeyId":null},
                  {"signerId":"offline-field-binding-alternate","keyId":"offline-field-binding-key-2",
                   "publicKeyX509Base64":"%s","publicKeySha256":"%s",
                   "authorizedSourceIds":["%s"],
                      "authorizedPurposes":["ARTIFACT_PROVENANCE"],
                   "validFromInclusive":"%s","validToExclusive":"%s",
                   "status":"ACTIVE","revokedAt":null,"supersedesKeyId":null}
                ]}
                """.formatted(SIGNER, firstPublicKey, firstFingerprint, SOURCE, KEY_START, KEY_END,
                secondPublicKey, secondFingerprint, SOURCE, KEY_START, KEY_END);
        return TrustedH2HTestAccess.signerLoader(
                new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)), MAPPER);
    }

    private static KeyPair keyPair() throws Exception {
        return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(
                java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
