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

class FootballDataUkH2HInventoryEvidenceVerifierTest {
    private static final Instant CAPTURED = Instant.parse("2026-12-20T12:00:00Z");
    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant END = Instant.parse("2027-01-01T00:00:00Z");
    private static final byte[] INVENTORY = """
            {"schemaVersion":4,"inventoryVersion":"inventory-v4","evidenceReference":"review-42","reviewer":"independent-reviewer","seasons":[]}
            """.getBytes(StandardCharsets.UTF_8);

    @Test
    void verifiesSignatureOverExactRawInventoryBytesAndGovernanceMetadata() throws Exception {
        KeyPair pair = keyPair();
        var attestation = signed(pair, INVENTORY, "reviewer-1");
        var verified = verifier(pair, "reviewer-1", START, END).verify(attestation, INVENTORY);

        assertEquals(FootballDataUkH2HArtifactAdapter.SOURCE_ID, verified.sourceId());
        assertEquals(4, verified.schemaVersion());
        assertEquals("inventory-v4", verified.inventoryVersion());
        assertEquals("review-42", verified.evidenceReference());
        assertEquals("independent-reviewer", verified.reviewer());
        assertEquals("reviewer-1", verified.signerId());
        assertEquals(FootballDataUkH2HInventoryEvidenceVerifier.VERIFICATION_KIND, verified.verificationKind());
        assertEquals(FootballDataUkH2HSourceEvidenceVerifier.sha256(INVENTORY), verified.rawDocumentSha256());
    }

    @Test
    void rejectsAnyRawByteChangeEvenWhenJsonSemanticsWouldBeEquivalent() throws Exception {
        KeyPair pair = keyPair();
        var attestation = signed(pair, INVENTORY, "reviewer-1");
        byte[] changed = new String(INVENTORY, StandardCharsets.UTF_8)
                .replace("\"schemaVersion\":4", "\"schemaVersion\": 4").getBytes(StandardCharsets.UTF_8);

        assertEquals("INVENTORY_ATTESTATION_SIGNATURE_INVALID",
                assertThrows(IllegalArgumentException.class,
                        () -> verifier(pair, "reviewer-1", START, END).verify(attestation, changed)).getMessage());
    }

    @Test
    void rejectsUnknownSignerAndSignerOutsideValidity() throws Exception {
        KeyPair pair = keyPair();
        var attestation = signed(pair, INVENTORY, "reviewer-1");
        assertEquals("INVENTORY_ATTESTATION_SIGNER_NOT_TRUSTED",
                assertThrows(IllegalArgumentException.class,
                        () -> verifier(pair, "different-reviewer", START, END)
                                .verify(attestation, INVENTORY)).getMessage());

        assertEquals("INVENTORY_ATTESTATION_SIGNER_OUTSIDE_VALIDITY",
                assertThrows(IllegalArgumentException.class,
                        () -> verifier(pair, "reviewer-1", START, CAPTURED)
                                .verify(attestation, INVENTORY)).getMessage());
    }

    @Test
    void rejectsInvalidSourceAndEmptyDocumentBytes() throws Exception {
        KeyPair pair = keyPair();
        var valid = signed(pair, INVENTORY, "reviewer-1");
        var wrongSource = new FootballDataUkH2HInventoryEvidenceVerifier.SignedInventoryAttestation(
                "other-source", valid.schemaVersion(), valid.inventoryVersion(), valid.capturedAt(),
                valid.evidenceReference(), valid.reviewer(), valid.signerId(), valid.signatureBase64());
        var verifier = verifier(pair, "reviewer-1", START, END);
        assertEquals("INVENTORY_ATTESTATION_SOURCE_NOT_ALLOWED",
                assertThrows(IllegalArgumentException.class,
                        () -> verifier.verify(wrongSource, INVENTORY)).getMessage());
        assertEquals("INVENTORY_DOCUMENT_BYTES_EMPTY",
                assertThrows(IllegalArgumentException.class,
                        () -> verifier.verify(valid, new byte[0])).getMessage());
    }

    @Test
    void rejectsTamperedGovernanceMetadata() throws Exception {
        KeyPair pair = keyPair();
        var valid = signed(pair, INVENTORY, "reviewer-1");
        var changed = new FootballDataUkH2HInventoryEvidenceVerifier.SignedInventoryAttestation(
                valid.sourceId(), valid.schemaVersion(), valid.inventoryVersion(), valid.capturedAt(),
                valid.evidenceReference(), "different-reviewer", valid.signerId(), valid.signatureBase64());
        assertEquals("INVENTORY_ATTESTATION_SIGNATURE_INVALID",
                assertThrows(IllegalArgumentException.class,
                        () -> verifier(pair, "reviewer-1", START, END).verify(changed, INVENTORY)).getMessage());
    }

    private static FootballDataUkH2HInventoryEvidenceVerifier verifier(
            KeyPair pair, String signerId, Instant from, Instant to) {
        String encoded = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
        var trusted = new FootballDataUkH2HSourceEvidenceVerifier.TrustedSigner(
                signerId, encoded, FootballDataUkH2HArtifactAdapter.SOURCE_ID, from, to);
        return new FootballDataUkH2HInventoryEvidenceVerifier(List.of(trusted));
    }

    private static KeyPair keyPair() throws Exception {
        return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
    }

    private static FootballDataUkH2HInventoryEvidenceVerifier.SignedInventoryAttestation signed(
            KeyPair pair, byte[] bytes, String signerId) throws Exception {
        var unsigned = new FootballDataUkH2HInventoryEvidenceVerifier.SignedInventoryAttestation(
                FootballDataUkH2HArtifactAdapter.SOURCE_ID, 4, "inventory-v4", CAPTURED,
                "review-42", "independent-reviewer", signerId, "placeholder-signature");
        String digest = FootballDataUkH2HSourceEvidenceVerifier.sha256(bytes);
        Signature signature = Signature.getInstance("Ed25519");
        signature.initSign(pair.getPrivate());
        signature.update(FootballDataUkH2HInventoryEvidenceVerifier.signingPayload(unsigned, digest));
        String encoded = Base64.getEncoder().encodeToString(signature.sign());
        return new FootballDataUkH2HInventoryEvidenceVerifier.SignedInventoryAttestation(
                unsigned.sourceId(), unsigned.schemaVersion(), unsigned.inventoryVersion(), unsigned.capturedAt(),
                unsigned.evidenceReference(), unsigned.reviewer(), unsigned.signerId(), encoded);
    }
}
