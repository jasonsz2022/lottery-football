package com.eason.worldcup.integration.oddsharvester;

import org.junit.jupiter.api.Test;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.ByteArrayInputStream;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Instant;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FootballDataUkH2HSourceEvidenceVerifierTest {
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final Instant CAPTURED = Instant.parse("2026-12-20T12:00:00Z");
    private static final byte[] CSV = ("Div,Date,HomeTeam,AwayTeam,FTHG,FTAG,FTR\\r\\n"
            + "E0,12/09/20,Fulham,Arsenal,0,3,A\\r\\n").getBytes(StandardCharsets.UTF_8);

    @Test
    void verifiesReviewerSignatureAndExactArtifactBytesOffline() throws Exception {
        KeyPair pair = keyPair();
        var attestation = signed(pair, "reviewer-2026", CSV, "archive://football-data/2021/E0.csv");
        var verifier = verifier(pair, "reviewer-2026");

        var evidence = verifier.verify(attestation, CSV);

        assertEquals(FootballDataUkH2HArtifactAdapter.SOURCE_ID, evidence.sourceId());
        assertEquals("2021", evidence.seasonCode());
        assertEquals("E0", evidence.divisionCode());
        assertEquals(FootballDataUkH2HSourceEvidenceVerifier.sha256(CSV), evidence.artifactSha256());
        assertEquals("football-data-csv-release-2026-12", evidence.sourceVersion());
        assertEquals("reviewer-2026", evidence.signerId());
        assertEquals(FootballDataUkH2HSourceEvidenceVerifier.VERIFICATION_KIND, evidence.verificationKind());
    }

    @Test
    void rejectsTamperedBytesAndTamperedSignedMetadata() throws Exception {
        KeyPair pair = keyPair();
        var attestation = signed(pair, "reviewer-2026", CSV, "archive://football-data/2021/E0.csv");
        var verifier = verifier(pair, "reviewer-2026");

        assertEquals("ARTIFACT_BYTES_DIGEST_MISMATCH",
                assertThrows(IllegalArgumentException.class,
                        () -> verifier.verify(attestation, "tampered".getBytes(StandardCharsets.UTF_8))).getMessage());

        var altered = new FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation(
                attestation.sourceId(), attestation.sourceUrl(), attestation.seasonCode(),
                attestation.divisionCode(), "different-source-version", attestation.capturedAt(),
                attestation.artifactSha256(), attestation.archiveReference(), attestation.signerId(),
                attestation.signatureBase64());
        assertEquals("ATTESTATION_SIGNATURE_INVALID",
                assertThrows(IllegalArgumentException.class, () -> verifier.verify(altered, CSV)).getMessage());
    }

    @Test
    void rejectsUnknownSignerAndSignerOutsidePinnedValidity() throws Exception {
        KeyPair pair = keyPair();
        var attestation = signed(pair, "unknown-reviewer", CSV, "archive://football-data/2021/E0.csv");
        var unknownVerifier = verifier(pair, "different-reviewer");
        assertEquals("ATTESTATION_SIGNER_NOT_TRUSTED",
                assertThrows(IllegalArgumentException.class,
                        () -> unknownVerifier.verify(attestation, CSV)).getMessage());

        var expiredRegistry = registry(pair, "unknown-reviewer",
                Instant.parse("2025-01-01T00:00:00Z"), Instant.parse("2026-01-01T00:00:00Z"));
        assertTrue(expiredRegistry.verifierForAttestation(CAPTURED,
                FootballDataUkH2HArtifactAdapter.SOURCE_ID).isEmpty());
    }

    @Test
    void rejectsUnpinnedSourceUrlAndSourceIdentity() throws Exception {
        KeyPair pair = keyPair();
        var valid = signed(pair, "reviewer-2026", CSV, "archive://football-data/2021/E0.csv");
        var badUrl = new FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation(
                valid.sourceId(), "https://example.com/2021/E0.csv", valid.seasonCode(),
                valid.divisionCode(), valid.sourceVersion(), valid.capturedAt(), valid.artifactSha256(),
                valid.archiveReference(), valid.signerId(), valid.signatureBase64());
        assertThrows(IllegalArgumentException.class, () -> verifier(pair, "reviewer-2026").verify(badUrl, CSV));

        var badSource = new FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation(
                "untrusted-source", valid.sourceUrl(), valid.seasonCode(), valid.divisionCode(),
                valid.sourceVersion(), valid.capturedAt(), valid.artifactSha256(), valid.archiveReference(),
                valid.signerId(), valid.signatureBase64());
        assertEquals("SOURCE_ID_NOT_ALLOWED",
                assertThrows(IllegalArgumentException.class,
                        () -> verifier(pair, "reviewer-2026").verify(badSource, CSV)).getMessage());
    }

    private static FootballDataUkH2HSourceEvidenceVerifier verifier(KeyPair pair, String signerId) {
        return registry(pair, signerId, Instant.parse("2026-01-01T00:00:00Z"),
                Instant.parse("2027-01-01T00:00:00Z"))
                .verifierForAttestation(CAPTURED, FootballDataUkH2HArtifactAdapter.SOURCE_ID)
                .orElseThrow();
    }

    private static FootballDataUkH2HTrustedSignerRegistryLoader registry(
            KeyPair pair, String signerId, Instant validFrom, Instant validTo) {
        try {
            String publicKey = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
            String digest = java.util.HexFormat.of().formatHex(
                    java.security.MessageDigest.getInstance("SHA-256").digest(pair.getPublic().getEncoded()));
            String json = """
                    {"schemaVersion":2,"keys":[{
                      "signerId":"%s","keyId":"test-key",
                      "publicKeyX509Base64":"%s","publicKeySha256":"%s",
                      "authorizedSourceIds":["%s"],
                      "authorizedPurposes":["ARTIFACT_PROVENANCE"],
                      "validFromInclusive":"%s","validToExclusive":"%s",
                      "status":"ACTIVE","revokedAt":null,"supersedesKeyId":null
                    }]}
                    """.formatted(signerId, publicKey, digest,
                    FootballDataUkH2HArtifactAdapter.SOURCE_ID, validFrom, validTo);
            return TrustedH2HTestAccess.signerLoader(
                    new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)), MAPPER);
        } catch (Exception failure) {
            throw new IllegalStateException("Unable to build offline trusted signer registry", failure);
        }
    }

    private static KeyPair keyPair() throws Exception {
        return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
    }

    private static FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation signed(
            KeyPair pair, String signerId, byte[] bytes, String archiveReference) throws Exception {
        String digest = FootballDataUkH2HSourceEvidenceVerifier.sha256(bytes);
        var unsigned = new FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation(
                FootballDataUkH2HArtifactAdapter.SOURCE_ID,
                "https://www.football-data.co.uk/mmz4281/2021/E0.csv",
                "2021", "E0", "football-data-csv-release-2026-12", CAPTURED,
                digest, archiveReference, signerId, Base64.getEncoder().encodeToString(new byte[]{1}));
        Signature signature = Signature.getInstance("Ed25519");
        signature.initSign(pair.getPrivate());
        signature.update(FootballDataUkH2HSourceEvidenceVerifier.signingPayload(unsigned));
        String encoded = Base64.getEncoder().encodeToString(signature.sign());
        return new FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation(
                unsigned.sourceId(), unsigned.sourceUrl(), unsigned.seasonCode(), unsigned.divisionCode(),
                unsigned.sourceVersion(), unsigned.capturedAt(), unsigned.artifactSha256(),
                unsigned.archiveReference(), unsigned.signerId(), encoded);
    }
}
