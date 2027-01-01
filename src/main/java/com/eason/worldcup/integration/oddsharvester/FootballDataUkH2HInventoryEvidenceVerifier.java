package com.eason.worldcup.integration.oddsharvester;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

/**
 * Verifies an independent reviewer's signature over the exact raw inventory
 * document bytes and its governance metadata. The caller must obtain signers
 * exclusively through INVENTORY_COVERAGE purpose authorization.
 */
public final class FootballDataUkH2HInventoryEvidenceVerifier {
    public static final String VERIFICATION_KIND =
            "INDEPENDENT_INVENTORY_REVIEWER_SIGNATURE_OVER_RAW_BYTES";

    public record SignedInventoryAttestation(
            String sourceId,
            int schemaVersion,
            String inventoryVersion,
            Instant capturedAt,
            String evidenceReference,
            String reviewer,
            String signerId,
            String signatureBase64) {
        public SignedInventoryAttestation {
            requireText(sourceId, "sourceId");
            if (schemaVersion != FootballDataUkH2HInventoryRegistry.CURRENT_SCHEMA_VERSION) {
                throw reject("INVENTORY_ATTESTATION_SCHEMA_VERSION_UNSUPPORTED");
            }
            requireText(inventoryVersion, "inventoryVersion");
            Objects.requireNonNull(capturedAt, "capturedAt");
            requireText(evidenceReference, "evidenceReference");
            requireText(reviewer, "reviewer");
            requireText(signerId, "signerId");
            requireText(signatureBase64, "signatureBase64");
        }
    }

    /** Immutable result proving which exact inventory bytes were reviewed. */
    public record VerifiedInventoryDocument(
            String sourceId,
            int schemaVersion,
            String inventoryVersion,
            Instant capturedAt,
            String evidenceReference,
            String reviewer,
            String signerId,
            String rawDocumentSha256,
            String verificationKind) { }

    private final List<FootballDataUkH2HSourceEvidenceVerifier.TrustedSigner> trustedSigners;

    public FootballDataUkH2HInventoryEvidenceVerifier(
            List<FootballDataUkH2HSourceEvidenceVerifier.TrustedSigner> trustedSigners) {
        if (trustedSigners == null || trustedSigners.isEmpty()) {
            throw reject("INVENTORY_TRUSTED_SIGNER_REGISTRY_EMPTY");
        }
        this.trustedSigners = List.copyOf(trustedSigners);
        if (this.trustedSigners.stream().map(
                FootballDataUkH2HSourceEvidenceVerifier.TrustedSigner::signerId).distinct().count()
                != this.trustedSigners.size()) {
            throw reject("INVENTORY_TRUSTED_SIGNER_ID_DUPLICATE");
        }
    }

    public VerifiedInventoryDocument verify(
            SignedInventoryAttestation attestation, byte[] rawInventoryBytes) {
        Objects.requireNonNull(attestation, "attestation");
        Objects.requireNonNull(rawInventoryBytes, "rawInventoryBytes");
        if (!FootballDataUkH2HArtifactAdapter.SOURCE_ID.equals(attestation.sourceId())) {
            throw reject("INVENTORY_ATTESTATION_SOURCE_NOT_ALLOWED");
        }
        if (rawInventoryBytes.length == 0) {
            throw reject("INVENTORY_DOCUMENT_BYTES_EMPTY");
        }

        var matching = trustedSigners.stream()
                .filter(signer -> signer.signerId().equals(attestation.signerId()))
                .toList();
        if (matching.isEmpty()) throw reject("INVENTORY_ATTESTATION_SIGNER_NOT_TRUSTED");
        if (matching.size() != 1) throw reject("INVENTORY_ATTESTATION_SIGNER_AMBIGUOUS");
        var signer = matching.get(0);
        if (attestation.capturedAt().isBefore(signer.validFromInclusive())
                || !attestation.capturedAt().isBefore(signer.validToExclusive())) {
            throw reject("INVENTORY_ATTESTATION_SIGNER_OUTSIDE_VALIDITY");
        }

        String digest = sha256(rawInventoryBytes);
        try {
            byte[] encodedKey = Base64.getDecoder().decode(signer.publicKeyX509Base64());
            PublicKey publicKey = KeyFactory.getInstance("Ed25519")
                    .generatePublic(new X509EncodedKeySpec(encodedKey));
            Signature verifier = Signature.getInstance("Ed25519");
            verifier.initVerify(publicKey);
            verifier.update(signingPayload(attestation, digest));
            if (!verifier.verify(Base64.getDecoder().decode(attestation.signatureBase64()))) {
                throw reject("INVENTORY_ATTESTATION_SIGNATURE_INVALID");
            }
        } catch (IllegalArgumentException invalidEncoding) {
            if (invalidEncoding.getMessage() != null
                    && invalidEncoding.getMessage().startsWith("INVENTORY_")) throw invalidEncoding;
            throw reject("INVENTORY_ATTESTATION_ENCODING_INVALID");
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("Unable to verify Ed25519 inventory evidence", failure);
        }

        return new VerifiedInventoryDocument(attestation.sourceId(), attestation.schemaVersion(),
                attestation.inventoryVersion(), attestation.capturedAt(), attestation.evidenceReference(),
                attestation.reviewer(), attestation.signerId(), digest, VERIFICATION_KIND);
    }

    /** Deterministic length-prefixed payload; the signature itself is excluded. */
    public static byte[] signingPayload(SignedInventoryAttestation attestation, String rawDocumentSha256) {
        Objects.requireNonNull(attestation, "attestation");
        if (rawDocumentSha256 == null || !rawDocumentSha256.matches("(?i)[0-9a-f]{64}")) {
            throw reject("INVENTORY_DOCUMENT_SHA256_INVALID");
        }
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (DataOutputStream output = new DataOutputStream(bytes)) {
                writeField(output, "football-data-h2h-inventory-attestation-v1");
                writeField(output, attestation.sourceId());
                writeField(output, Integer.toString(attestation.schemaVersion()));
                writeField(output, attestation.inventoryVersion());
                writeField(output, attestation.capturedAt().toString());
                writeField(output, attestation.evidenceReference());
                writeField(output, attestation.reviewer());
                writeField(output, attestation.signerId());
                writeField(output, rawDocumentSha256.toLowerCase(java.util.Locale.ROOT));
            }
            return bytes.toByteArray();
        } catch (IOException impossible) {
            throw new IllegalStateException("Unable to encode inventory signing payload", impossible);
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    private static void writeField(DataOutputStream output, String value) throws IOException {
        byte[] encoded = Objects.requireNonNull(value, "signed field").getBytes(StandardCharsets.UTF_8);
        output.writeInt(encoded.length);
        output.write(encoded);
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) throw reject("INVENTORY_ATTESTATION_" + field.toUpperCase() + "_REQUIRED");
    }

    private static IllegalArgumentException reject(String reason) {
        return new IllegalArgumentException(reason);
    }
}
