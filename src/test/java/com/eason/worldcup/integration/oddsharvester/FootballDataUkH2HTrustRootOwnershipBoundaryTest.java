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
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FootballDataUkH2HTrustRootOwnershipBoundaryTest {
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final String SOURCE = FootballDataUkH2HArtifactAdapter.SOURCE_ID;
    private static final String SIGNER = "offline-trust-boundary-reviewer";
    private static final String VERSION = "offline-trust-boundary-v1";
    private static final Instant VALID_FROM = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant CAPTURED_AT = Instant.parse("2026-12-20T12:00:00Z");
    private static final Instant VALID_TO = Instant.parse("2027-01-01T00:00:00Z");
    private static final String URL = "https://www.football-data.co.uk/mmz4281/2021/E0.csv";
    private static final String ARCHIVE = "archive:offline-trust-boundary:2021:E0";
    private static final byte[] ARTIFACT =
            "Div,Date,HomeTeam,AwayTeam,FTHG,FTAG,FTR\r\nE0,12/09/20,Fulham,Arsenal,0,3,A\r\n"
                    .getBytes(StandardCharsets.UTF_8);

    @Test
    void callerCreatedRegistryAndSelfSignedEvidenceCannotCrossApplicationTrustRoot() throws Exception {
        KeyPair pair = keyPair();
        var callerRegistry = new FootballDataUkH2HTrustedSignerRegistry.Registry(
                FootballDataUkH2HTrustedSignerRegistry.CURRENT_SCHEMA_VERSION,
                List.of(FootballDataUkH2HTrustedSignerRegistry.keyEntry(
                        SIGNER, "caller-created-key", encoded(pair), Set.of(SOURCE), Set.of(FootballDataUkH2HTrustedSignerRegistry.SignerPurpose.ARTIFACT_PROVENANCE),
                        VALID_FROM, VALID_TO, FootballDataUkH2HTrustedSignerRegistry.KeyStatus.ACTIVE,
                        null, null)));
        var callerVerifier = new FootballDataUkH2HSourceEvidenceVerifier(
                callerRegistry.trustedSignersForAttestation(CAPTURED_AT, SOURCE), new Object());
        var callerEvidence = callerVerifier.verify(signed(pair), ARTIFACT);

        // Even a cryptographically valid signature from a caller-created registry
        // is not owned by the separately supplied application trust-root loader.
        assertRejectedByApplicationRoot(callerEvidence, emptyApplicationLoader());
    }

    @Test
    void independentlyLoadedRegistryCannotTransferEvidenceAcrossTrustRootInstances() throws Exception {
        KeyPair pair = keyPair();
        String registryDocument = registryDocument(pair);
        var applicationLoader = load(registryDocument);
        var independentlyCreatedLoader = load(registryDocument);
        var independentlyVerified = independentlyCreatedLoader
                .verifierForAttestation(CAPTURED_AT, SOURCE).orElseThrow()
                .verify(signed(pair), ARTIFACT);

        // Same key, signer, artifact and valid signature; only the private
        // in-memory trust-root ownership differs.
        assertRejectedByApplicationRoot(independentlyVerified, applicationLoader);
    }

    private static void assertRejectedByApplicationRoot(
            FootballDataUkH2HSourceEvidenceVerifier.VerifiedArtifactEvidence evidence,
            FootballDataUkH2HTrustedSignerRegistryLoader applicationLoader) {
        var importer = new TrustedH2HHistoryImporter(
                new TrustedH2HHistoryImporter.SourcePolicy(
                        SOURCE, VERSION, "offline-enumerator-v1",
                        FootballDataUkH2HSourceEvidenceVerifier.VERIFICATION_KIND + ":" + SIGNER),
                TrustedH2HTestAccess.identityRegistry(List.of(), List.of(), List.of()),
                applicationLoader);
        var descriptor = new FootballDataUkH2HArtifactAdapter.ArtifactDescriptor(
                "2021", "E0", URL, sha256(ARTIFACT), ARCHIVE, VERSION);

        var rejected = assertThrows(TrustedH2HHistoryImporter.ImportRejectedException.class,
                () -> importer.importVerifiedArtifactWindow(
                        evidence, descriptor, ARTIFACT, null, null, null, null));

        assertEquals("VERIFIED_ARTIFACT_TRUST_ROOT_MISMATCH", rejected.getMessage());
    }

    private static FootballDataUkH2HTrustedSignerRegistryLoader emptyApplicationLoader() {
        return load("{\"schemaVersion\":2,\"keys\":[]}");
    }

    private static FootballDataUkH2HTrustedSignerRegistryLoader load(String json) {
        return TrustedH2HTestAccess.signerLoader(
                new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)), MAPPER);
    }

    private static String registryDocument(KeyPair pair) throws Exception {
        return """
                {"schemaVersion":2,"keys":[{
                  "signerId":"%s","keyId":"application-pinned-test-key",
                  "publicKeyX509Base64":"%s","publicKeySha256":"%s",
                  "authorizedSourceIds":["%s"],\n                  "authorizedPurposes":["ARTIFACT_PROVENANCE"],
                  "validFromInclusive":"%s","validToExclusive":"%s",
                  "status":"ACTIVE","revokedAt":null,"supersedesKeyId":null
                }]}
                """.formatted(SIGNER, encoded(pair), sha256(pair.getPublic().getEncoded()),
                SOURCE, VALID_FROM, VALID_TO);
    }

    private static String encoded(KeyPair pair) {
        return Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
    }

    private static KeyPair keyPair() throws Exception {
        return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
    }

    private static FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation signed(
            KeyPair pair) throws Exception {
        var unsigned = new FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation(
                SOURCE, URL, "2021", "E0", VERSION, CAPTURED_AT, sha256(ARTIFACT),
                ARCHIVE, SIGNER, Base64.getEncoder().encodeToString(new byte[]{1}));
        Signature signature = Signature.getInstance("Ed25519");
        signature.initSign(pair.getPrivate());
        signature.update(FootballDataUkH2HSourceEvidenceVerifier.signingPayload(unsigned));
        return new FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation(
                unsigned.sourceId(), unsigned.sourceUrl(), unsigned.seasonCode(), unsigned.divisionCode(),
                unsigned.sourceVersion(), unsigned.capturedAt(), unsigned.artifactSha256(),
                unsigned.archiveReference(), unsigned.signerId(),
                Base64.getEncoder().encodeToString(signature.sign()));
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}