package com.eason.worldcup.integration.oddsharvester;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Instant;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FootballDataUkH2HSourceEvidenceVerifierTest {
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

        var expiredVerifier = new FootballDataUkH2HSourceEvidenceVerifier(List.of(
                new FootballDataUkH2HSourceEvidenceVerifier.TrustedSigner(
                        "unknown-reviewer", Base64.getEncoder().encodeToString(pair.getPublic().getEncoded()),
                        FootballDataUkH2HArtifactAdapter.SOURCE_ID,
                        Instant.parse("2025-01-01T00:00:00Z"), Instant.parse("2026-01-01T00:00:00Z"))));
        assertEquals("ATTESTATION_SIGNER_OUTSIDE_VALIDITY",
                assertThrows(IllegalArgumentException.class,
                        () -> expiredVerifier.verify(attestation, CSV)).getMessage());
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
        return new FootballDataUkH2HSourceEvidenceVerifier(List.of(
                new FootballDataUkH2HSourceEvidenceVerifier.TrustedSigner(
                        signerId, Base64.getEncoder().encodeToString(pair.getPublic().getEncoded()),
                        FootballDataUkH2HArtifactAdapter.SOURCE_ID,
                        Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2027-01-01T00:00:00Z"))));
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
