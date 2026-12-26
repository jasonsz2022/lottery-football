package com.eason.worldcup.integration.oddsharvester;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Instant;
import java.util.Base64;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class FootballDataUkH2HSourceIdentityEvidenceVerifierTest {
    private static final Instant CAPTURED = Instant.parse("2026-12-20T12:00:00Z");
    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant END = Instant.parse("2027-01-01T00:00:00Z");
    private static final String SOURCE = FootballDataUkH2HArtifactAdapter.SOURCE_ID;
    private static final String JSON = """
            {"schemaVersion":1,"teamMappings":[{"seasonCode":"2021","divisionCode":"E0",
            "sourceTeamName":"Fulham","canonicalTeamId":"team:opaque-fulham","status":"VERIFIED",
            "evidenceReference":"review:fulham","evidenceCapturedAt":"2021-08-01T00:00:00Z",
            "verifiedAt":"2021-08-02T00:00:00Z","verifier":"reviewer",
            "validFromInclusive":"2020-08-01","validToExclusive":null}],
            "competitionMappings":[]}
            """;

    @Test
    void loaderMintsCapabilityOnlyForExactBytesAndAuthorizedIdentityPurpose() throws Exception {
        var pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        String publicKey = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
        var key = FootballDataUkH2HTrustedSignerRegistry.keyEntry("reviewer-1", "key-1", publicKey,
                Set.of(SOURCE), Set.of(FootballDataUkH2HTrustedSignerRegistry.SignerPurpose.IDENTITY_MAPPING),
                START, END, FootballDataUkH2HTrustedSignerRegistry.KeyStatus.ACTIVE, null, null);
        String signerJson = """
                {"schemaVersion":2,"keys":[{"signerId":"reviewer-1","keyId":"key-1",
                "publicKeyX509Base64":"%s","publicKeySha256":"%s","authorizedSourceIds":["%s"],
                "authorizedPurposes":["IDENTITY_MAPPING"],"validFromInclusive":"%s",
                "validToExclusive":"%s","status":"ACTIVE","revokedAt":null,"supersedesKeyId":null}]}
                """.formatted(publicKey, key.publicKeySha256(), SOURCE, START, END);
        var signerLoader = TrustedH2HTestAccess.signerLoader(
                new ByteArrayInputStream(signerJson.getBytes(StandardCharsets.UTF_8)), new ObjectMapper());
        byte[] raw = JSON.getBytes(StandardCharsets.UTF_8);
        var unsigned = new FootballDataUkH2HSourceIdentityEvidenceVerifier.SignedIdentityAttestation(
                SOURCE, 1, CAPTURED, "review:identity-registry-v1", "independent-reviewer",
                "reviewer-1", "placeholder");
        Signature signature = Signature.getInstance("Ed25519");
        signature.initSign(pair.getPrivate());
        signature.update(FootballDataUkH2HSourceIdentityEvidenceVerifier.signingPayload(
                unsigned, FootballDataUkH2HSourceEvidenceVerifier.sha256(raw)));
        var attestation = new FootballDataUkH2HSourceIdentityEvidenceVerifier.SignedIdentityAttestation(
                SOURCE, 1, CAPTURED, unsigned.evidenceReference(), unsigned.reviewer(), unsigned.signerId(),
                Base64.getEncoder().encodeToString(signature.sign()));
        var loader = new FootballDataUkH2HSourceIdentityRegistryLoader(
                new ByteArrayInputStream(raw), new ObjectMapper());

        var capability = loader.verifyEvidence(attestation, signerLoader);
        assertSame(loader.registry(), capability.registry());
        assertTrue(loader.owns(capability));
        assertEquals(FootballDataUkH2HSourceIdentityEvidenceVerifier.VERIFICATION_KIND,
                capability.evidence().verificationKind());

        byte[] changed = JSON.replace("opaque-fulham", "opaque-fake").getBytes(StandardCharsets.UTF_8);
        var changedLoader = new FootballDataUkH2HSourceIdentityRegistryLoader(
                new ByteArrayInputStream(changed), new ObjectMapper());
        assertEquals("SOURCE_IDENTITY_ATTESTATION_SIGNATURE_INVALID",
                assertThrows(IllegalArgumentException.class,
                        () -> changedLoader.verifyEvidence(attestation, signerLoader)).getMessage());
    }

    @Test
    void rejectsSignerAuthorizedOnlyForInventoryOrArtifactPurpose() throws Exception {
        var pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        String publicKey = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
        var key = FootballDataUkH2HTrustedSignerRegistry.keyEntry("reviewer-1", "key-1", publicKey,
                Set.of(SOURCE), Set.of(FootballDataUkH2HTrustedSignerRegistry.SignerPurpose.INVENTORY_COVERAGE),
                START, END, FootballDataUkH2HTrustedSignerRegistry.KeyStatus.ACTIVE, null, null);
        String signerJson = """
                {"schemaVersion":2,"keys":[{"signerId":"reviewer-1","keyId":"key-1",
                "publicKeyX509Base64":"%s","publicKeySha256":"%s","authorizedSourceIds":["%s"],
                "authorizedPurposes":["INVENTORY_COVERAGE"],"validFromInclusive":"%s",
                "validToExclusive":"%s","status":"ACTIVE","revokedAt":null,"supersedesKeyId":null}]}
                """.formatted(publicKey, key.publicKeySha256(), SOURCE, START, END);
        var signerLoader = TrustedH2HTestAccess.signerLoader(
                new ByteArrayInputStream(signerJson.getBytes(StandardCharsets.UTF_8)), new ObjectMapper());
        var identityLoader = new FootballDataUkH2HSourceIdentityRegistryLoader(
                new ByteArrayInputStream(JSON.getBytes(StandardCharsets.UTF_8)), new ObjectMapper());
        var attestation = new FootballDataUkH2HSourceIdentityEvidenceVerifier.SignedIdentityAttestation(
                SOURCE, 1, CAPTURED, "review", "reviewer", "reviewer-1", "AA==");
        assertEquals("SOURCE_IDENTITY_TRUSTED_SIGNER_REGISTRY_EMPTY",
                assertThrows(IllegalArgumentException.class,
                        () -> identityLoader.verifyEvidence(attestation, signerLoader)).getMessage());
    }
}
