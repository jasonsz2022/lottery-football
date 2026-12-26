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
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class FootballDataUkH2HTrustedSignerVerifierIntegrationTest {
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant CAPTURED = Instant.parse("2026-12-20T12:00:00Z");
    private static final Instant END = Instant.parse("2027-01-01T00:00:00Z");
    private static final String SOURCE = FootballDataUkH2HArtifactAdapter.SOURCE_ID;
    private static final byte[] CSV = ("Div,Date,HomeTeam,AwayTeam,FTHG,FTAG\r\n"
            + "E0,12/09/20,Fulham,Arsenal,0,3\r\n").getBytes(StandardCharsets.UTF_8);

    @Test
    void registryLoaderCreatesVerifierThatAuthenticatesExactArtifactBytes() throws Exception {
        KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        String publicKey = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
        var entry = FootballDataUkH2HTrustedSignerRegistry.keyEntry(
                "reviewer-test", "key-test", publicKey, Set.of(SOURCE), Set.of(FootballDataUkH2HTrustedSignerRegistry.SignerPurpose.ARTIFACT_PROVENANCE), START, END,
                FootballDataUkH2HTrustedSignerRegistry.KeyStatus.ACTIVE, null, null);
        var loader = load(document(entry));

        var attestation = signed(pair, "reviewer-test", CSV);
        var verifier = loader.verifierForAttestation(CAPTURED, SOURCE).orElseThrow();

        var verified = verifier.verify(attestation, CSV);
        assertEquals(SOURCE, verified.sourceId());
        assertEquals(FootballDataUkH2HSourceEvidenceVerifier.sha256(CSV), verified.artifactSha256());
        assertEquals("reviewer-test", verified.signerId());
        assertEquals(FootballDataUkH2HSourceEvidenceVerifier.VERIFICATION_KIND, verified.verificationKind());

        assertEquals("ARTIFACT_BYTES_DIGEST_MISMATCH",
                assertThrows(IllegalArgumentException.class,
                        () -> verifier.verify(attestation, "tampered".getBytes(StandardCharsets.UTF_8))).getMessage());
    }

    @Test
    void revokedRegistryKeyNeverProducesVerifierEvenForHistoricalCaptureTime() throws Exception {
        KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        String publicKey = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
        var revoked = FootballDataUkH2HTrustedSignerRegistry.keyEntry(
                "reviewer-test", "key-revoked", publicKey, Set.of(SOURCE), Set.of(FootballDataUkH2HTrustedSignerRegistry.SignerPurpose.ARTIFACT_PROVENANCE), START, END,
                FootballDataUkH2HTrustedSignerRegistry.KeyStatus.REVOKED,
                Instant.parse("2026-06-01T00:00:00Z"), null);
        var loader = load(document(revoked));

        assertTrue(loader.verifierForAttestation(START, SOURCE).isEmpty());
        assertTrue(loader.verifierForAttestation(CAPTURED, SOURCE).isEmpty());
    }

    private static FootballDataUkH2HTrustedSignerRegistryLoader load(String json) {
        return TrustedH2HTestAccess.signerLoader(
                new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)), MAPPER);
    }

    private static String document(FootballDataUkH2HTrustedSignerRegistry.KeyEntry entry) {
        return """
                {"schemaVersion":2,"keys":[{
                  "signerId":"%s",
                  "keyId":"%s",
                  "publicKeyX509Base64":"%s",
                  "publicKeySha256":"%s",
                  "authorizedSourceIds":["%s"],
                  "authorizedPurposes":["ARTIFACT_PROVENANCE"],
                  "validFromInclusive":"%s",
                  "validToExclusive":"%s",
                  "status":"%s",
                  "revokedAt":%s,
                  "supersedesKeyId":null
                }]}
                """.formatted(entry.signerId(), entry.keyId(), entry.publicKeyX509Base64(),
                entry.publicKeySha256(), SOURCE, entry.validFromInclusive(), entry.validToExclusive(),
                entry.status(), entry.revokedAt() == null ? "null" : "\"" + entry.revokedAt() + "\"");
    }

    private static FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation signed(
            KeyPair pair, String signerId, byte[] artifact) throws Exception {
        var unsigned = new FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation(
                SOURCE,
                "https://www.football-data.co.uk/mmz4281/2021/E0.csv",
                "2021", "E0", "offline-test-source-version", CAPTURED,
                FootballDataUkH2HSourceEvidenceVerifier.sha256(artifact),
                "offline-test-archive-reference", signerId, Base64.getEncoder().encodeToString(new byte[]{1}));
        Signature signature = Signature.getInstance("Ed25519");
        signature.initSign(pair.getPrivate());
        signature.update(FootballDataUkH2HSourceEvidenceVerifier.signingPayload(unsigned));
        return new FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation(
                unsigned.sourceId(), unsigned.sourceUrl(), unsigned.seasonCode(), unsigned.divisionCode(),
                unsigned.sourceVersion(), unsigned.capturedAt(), unsigned.artifactSha256(),
                unsigned.archiveReference(), unsigned.signerId(), Base64.getEncoder().encodeToString(signature.sign()));
    }
}