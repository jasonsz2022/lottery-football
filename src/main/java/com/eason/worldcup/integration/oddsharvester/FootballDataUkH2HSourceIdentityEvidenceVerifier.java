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

/** Verifies independent reviewer approval of the exact source-identity registry bytes. */
public final class FootballDataUkH2HSourceIdentityEvidenceVerifier {
    public static final String VERIFICATION_KIND =
            "INDEPENDENT_IDENTITY_MAPPING_REVIEWER_SIGNATURE_OVER_RAW_BYTES";

    public record SignedIdentityAttestation(
            String sourceId, int schemaVersion, Instant capturedAt,
            String evidenceReference, String reviewer, String signerId, String signatureBase64) {
        public SignedIdentityAttestation {
            requireText(sourceId, "sourceId");
            if (schemaVersion != FootballDataUkH2HSourceIdentityRegistry.CURRENT_SCHEMA_VERSION)
                throw reject("SOURCE_IDENTITY_ATTESTATION_SCHEMA_VERSION_UNSUPPORTED");
            Objects.requireNonNull(capturedAt, "capturedAt");
            requireText(evidenceReference, "evidenceReference");
            requireText(reviewer, "reviewer");
            requireText(signerId, "signerId");
            requireText(signatureBase64, "signatureBase64");
        }
    }

    public record VerifiedIdentityDocument(
            String sourceId, int schemaVersion, Instant capturedAt,
            String evidenceReference, String reviewer, String signerId,
            String rawDocumentSha256, String verificationKind) { }

    private final List<FootballDataUkH2HSourceEvidenceVerifier.TrustedSigner> signers;

    public FootballDataUkH2HSourceIdentityEvidenceVerifier(
            List<FootballDataUkH2HSourceEvidenceVerifier.TrustedSigner> signers) {
        if (signers == null || signers.isEmpty())
            throw reject("SOURCE_IDENTITY_TRUSTED_SIGNER_REGISTRY_EMPTY");
        this.signers = List.copyOf(signers);
        if (this.signers.stream().map(FootballDataUkH2HSourceEvidenceVerifier.TrustedSigner::signerId)
                .distinct().count() != this.signers.size())
            throw reject("SOURCE_IDENTITY_TRUSTED_SIGNER_ID_DUPLICATE");
    }

    public VerifiedIdentityDocument verify(SignedIdentityAttestation attestation, byte[] rawBytes) {
        Objects.requireNonNull(attestation, "attestation");
        Objects.requireNonNull(rawBytes, "rawBytes");
        if (!FootballDataUkH2HArtifactAdapter.SOURCE_ID.equals(attestation.sourceId()))
            throw reject("SOURCE_IDENTITY_ATTESTATION_SOURCE_NOT_ALLOWED");
        if (rawBytes.length == 0) throw reject("SOURCE_IDENTITY_DOCUMENT_BYTES_EMPTY");
        var matches = signers.stream().filter(s -> s.signerId().equals(attestation.signerId())).toList();
        if (matches.isEmpty()) throw reject("SOURCE_IDENTITY_ATTESTATION_SIGNER_NOT_TRUSTED");
        if (matches.size() != 1) throw reject("SOURCE_IDENTITY_ATTESTATION_SIGNER_AMBIGUOUS");
        var signer = matches.get(0);
        if (attestation.capturedAt().isBefore(signer.validFromInclusive())
                || !attestation.capturedAt().isBefore(signer.validToExclusive()))
            throw reject("SOURCE_IDENTITY_ATTESTATION_SIGNER_OUTSIDE_VALIDITY");
        String digest = sha256(rawBytes);
        try {
            PublicKey key = KeyFactory.getInstance("Ed25519").generatePublic(
                    new X509EncodedKeySpec(Base64.getDecoder().decode(signer.publicKeyX509Base64())));
            Signature signature = Signature.getInstance("Ed25519");
            signature.initVerify(key);
            signature.update(signingPayload(attestation, digest));
            if (!signature.verify(Base64.getDecoder().decode(attestation.signatureBase64())))
                throw reject("SOURCE_IDENTITY_ATTESTATION_SIGNATURE_INVALID");
        } catch (IllegalArgumentException invalid) {
            if (invalid.getMessage() != null && invalid.getMessage().startsWith("SOURCE_IDENTITY_"))
                throw invalid;
            throw reject("SOURCE_IDENTITY_ATTESTATION_ENCODING_INVALID");
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("Unable to verify Ed25519 identity evidence", failure);
        }
        return new VerifiedIdentityDocument(attestation.sourceId(), attestation.schemaVersion(),
                attestation.capturedAt(), attestation.evidenceReference(), attestation.reviewer(),
                attestation.signerId(), digest, VERIFICATION_KIND);
    }

    public static byte[] signingPayload(SignedIdentityAttestation attestation, String rawSha256) {
        Objects.requireNonNull(attestation, "attestation");
        if (rawSha256 == null || !rawSha256.matches("(?i)[0-9a-f]{64}"))
            throw reject("SOURCE_IDENTITY_DOCUMENT_SHA256_INVALID");
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (DataOutputStream out = new DataOutputStream(bytes)) {
                write(out, "football-data-h2h-source-identity-attestation-v1");
                write(out, attestation.sourceId());
                write(out, Integer.toString(attestation.schemaVersion()));
                write(out, attestation.capturedAt().toString());
                write(out, attestation.evidenceReference());
                write(out, attestation.reviewer());
                write(out, attestation.signerId());
                write(out, rawSha256.toLowerCase(java.util.Locale.ROOT));
            }
            return bytes.toByteArray();
        } catch (IOException impossible) {
            throw new IllegalStateException("Unable to encode identity signing payload", impossible);
        }
    }

    private static void write(DataOutputStream out, String value) throws IOException {
        byte[] data = Objects.requireNonNull(value).getBytes(StandardCharsets.UTF_8);
        out.writeInt(data.length); out.write(data);
    }
    private static String sha256(byte[] bytes) {
        try { return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (GeneralSecurityException impossible) { throw new IllegalStateException("SHA-256 unavailable", impossible); }
    }
    private static void requireText(String value, String field) {
        if (value == null || value.isBlank())
            throw reject("SOURCE_IDENTITY_ATTESTATION_" + field.toUpperCase(java.util.Locale.ROOT) + "_REQUIRED");
    }
    private static IllegalArgumentException reject(String code) { return new IllegalArgumentException(code); }
}
