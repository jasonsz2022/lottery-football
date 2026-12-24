package com.eason.worldcup.integration.oddsharvester;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Offline verifier for independently signed provenance attestations about
 * football-data.co.uk artifacts. The signature authenticates the reviewer
 * attestation, not the publisher or the truth/completeness of publisher data.
 *
 * <p>Trust roots must be provisioned by a separately reviewed application
 * policy. A public key supplied alongside an attestation is never trusted.</p>
 */
public final class FootballDataUkH2HSourceEvidenceVerifier {
    public static final String SOURCE_ID = FootballDataUkH2HArtifactAdapter.SOURCE_ID;
    public static final String VERIFICATION_KIND =
            "INDEPENDENT_REVIEWER_SIGNATURE_NOT_PUBLISHER_SIGNATURE";

    public record TrustedSigner(
            String signerId,
            String publicKeyX509Base64,
            String allowedSourceId,
            Instant validFromInclusive,
            Instant validToExclusive) {
        public TrustedSigner {
            requireText(signerId, "signerId");
            requireText(publicKeyX509Base64, "publicKeyX509Base64");
            if (!SOURCE_ID.equals(allowedSourceId)) {
                throw reject("TRUSTED_SIGNER_SOURCE_NOT_ALLOWED");
            }
            Objects.requireNonNull(validFromInclusive, "validFromInclusive");
            Objects.requireNonNull(validToExclusive, "validToExclusive");
            if (!validFromInclusive.isBefore(validToExclusive)) {
                throw reject("TRUSTED_SIGNER_VALIDITY_INVALID");
            }
        }
    }

    /** Signature over every field plus the complete artifact digest. */
    public record SignedArtifactAttestation(
            String sourceId,
            String sourceUrl,
            String seasonCode,
            String divisionCode,
            String sourceVersion,
            Instant capturedAt,
            String artifactSha256,
            String archiveReference,
            String signerId,
            String signatureBase64) {
        public SignedArtifactAttestation {
            requireText(sourceId, "sourceId");
            requireText(sourceUrl, "sourceUrl");
            requireText(seasonCode, "seasonCode");
            requireText(divisionCode, "divisionCode");
            requireText(sourceVersion, "sourceVersion");
            Objects.requireNonNull(capturedAt, "capturedAt");
            requireText(artifactSha256, "artifactSha256");
            requireText(archiveReference, "archiveReference");
            requireText(signerId, "signerId");
            requireText(signatureBase64, "signatureBase64");
            if (!artifactSha256.matches("(?i)[0-9a-f]{64}")) {
                throw reject("ARTIFACT_SHA256_INVALID");
            }
        }
    }

    /**
     * Capability proving that this exact artifact was checked by this verifier.
     * Construction is private so callers cannot manufacture verified evidence.
     */
    public static final class VerifiedArtifactEvidence {
        private final String sourceId;
        private final String sourceUrl;
        private final String seasonCode;
        private final String divisionCode;
        private final String sourceVersion;
        private final Instant capturedAt;
        private final String artifactSha256;
        private final String archiveReference;
        private final String signerId;
        private final String verificationKind;
        private final Object trustAnchor;

        private VerifiedArtifactEvidence(String sourceId, String sourceUrl, String seasonCode,
                String divisionCode, String sourceVersion, Instant capturedAt, String artifactSha256,
                String archiveReference, String signerId, String verificationKind, Object trustAnchor) {
            this.sourceId = sourceId;
            this.sourceUrl = sourceUrl;
            this.seasonCode = seasonCode;
            this.divisionCode = divisionCode;
            this.sourceVersion = sourceVersion;
            this.capturedAt = capturedAt;
            this.artifactSha256 = artifactSha256;
            this.archiveReference = archiveReference;
            this.signerId = signerId;
            this.verificationKind = verificationKind;
            this.trustAnchor = Objects.requireNonNull(trustAnchor, "trustAnchor");
        }

        public String sourceId() { return sourceId; }
        public String sourceUrl() { return sourceUrl; }
        public String seasonCode() { return seasonCode; }
        public String divisionCode() { return divisionCode; }
        public String sourceVersion() { return sourceVersion; }
        public Instant capturedAt() { return capturedAt; }
        public String artifactSha256() { return artifactSha256; }
        public String archiveReference() { return archiveReference; }
        public String signerId() { return signerId; }
        public String verificationKind() { return verificationKind; }
        boolean wasVerifiedBy(Object expectedTrustAnchor) { return trustAnchor == expectedTrustAnchor; }
    }

    private final List<TrustedSigner> trustedSigners;
    private final Object trustAnchor;

    FootballDataUkH2HSourceEvidenceVerifier(List<TrustedSigner> trustedSigners, Object trustAnchor) {
        if (trustedSigners == null || trustedSigners.isEmpty()) {
            throw reject("TRUSTED_SIGNER_REGISTRY_EMPTY");
        }
        this.trustedSigners = List.copyOf(trustedSigners);
        this.trustAnchor = Objects.requireNonNull(trustAnchor, "trustAnchor");
        if (this.trustedSigners.stream().map(TrustedSigner::signerId).distinct().count()
                != this.trustedSigners.size()) {
            throw reject("TRUSTED_SIGNER_ID_DUPLICATE");
        }
    }

    public VerifiedArtifactEvidence verify(SignedArtifactAttestation attestation, byte[] artifactBytes) {
        Objects.requireNonNull(attestation, "attestation");
        Objects.requireNonNull(artifactBytes, "artifactBytes");
        if (!SOURCE_ID.equals(attestation.sourceId())) throw reject("SOURCE_ID_NOT_ALLOWED");
        // Reuse the existing adapter's exact official URL/season/division contract.
        new FootballDataUkH2HArtifactAdapter.ArtifactDescriptor(
                attestation.seasonCode(), attestation.divisionCode(), attestation.sourceUrl(),
                attestation.artifactSha256(), attestation.archiveReference(), attestation.sourceVersion());

        String actualDigest = sha256(artifactBytes);
        if (!actualDigest.equalsIgnoreCase(attestation.artifactSha256())) {
            throw reject("ARTIFACT_BYTES_DIGEST_MISMATCH");
        }

        List<TrustedSigner> matching = trustedSigners.stream()
                .filter(signer -> signer.signerId().equals(attestation.signerId()))
                .toList();
        if (matching.isEmpty()) throw reject("ATTESTATION_SIGNER_NOT_TRUSTED");
        if (matching.size() != 1) throw reject("ATTESTATION_SIGNER_AMBIGUOUS");
        TrustedSigner signer = matching.get(0);
        if (attestation.capturedAt().isBefore(signer.validFromInclusive())
                || !attestation.capturedAt().isBefore(signer.validToExclusive())) {
            throw reject("ATTESTATION_SIGNER_OUTSIDE_VALIDITY");
        }

        try {
            byte[] encodedKey = Base64.getDecoder().decode(signer.publicKeyX509Base64());
            PublicKey publicKey = KeyFactory.getInstance("Ed25519")
                    .generatePublic(new X509EncodedKeySpec(encodedKey));
            Signature verifier = Signature.getInstance("Ed25519");
            verifier.initVerify(publicKey);
            verifier.update(signingPayload(attestation));
            byte[] signatureBytes = Base64.getDecoder().decode(attestation.signatureBase64());
            if (!verifier.verify(signatureBytes)) throw reject("ATTESTATION_SIGNATURE_INVALID");
        } catch (IllegalArgumentException invalidBase64OrKey) {
            if (invalidBase64OrKey.getMessage() != null
                    && invalidBase64OrKey.getMessage().startsWith("ATTESTATION_")) throw invalidBase64OrKey;
            throw reject("ATTESTATION_ENCODING_INVALID");
        } catch (GeneralSecurityException invalidSignature) {
            throw new IllegalStateException("Unable to verify Ed25519 source evidence attestation", invalidSignature);
        }

        return new VerifiedArtifactEvidence(attestation.sourceId(), attestation.sourceUrl(),
                attestation.seasonCode(), attestation.divisionCode(), attestation.sourceVersion(),
                attestation.capturedAt(), actualDigest, attestation.archiveReference(),
                attestation.signerId(), VERIFICATION_KIND, trustAnchor);
    }

    /**
     * Deterministic, length-prefixed UTF-8 payload to be signed by an independently
     * authorized reviewer. The signature field itself is intentionally excluded.
     */
    public static byte[] signingPayload(SignedArtifactAttestation attestation) {
        Objects.requireNonNull(attestation, "attestation");
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (DataOutputStream output = new DataOutputStream(bytes)) {
                writeField(output, "football-data-h2h-attestation-v1");
                writeField(output, attestation.sourceId());
                writeField(output, attestation.sourceUrl());
                writeField(output, attestation.seasonCode());
                writeField(output, attestation.divisionCode());
                writeField(output, attestation.sourceVersion());
                writeField(output, attestation.capturedAt().toString());
                writeField(output, attestation.artifactSha256().toLowerCase(Locale.ROOT));
                writeField(output, attestation.archiveReference());
                writeField(output, attestation.signerId());
            }
            return bytes.toByteArray();
        } catch (IOException impossibleForByteArray) {
            throw new IllegalStateException("Unable to encode source evidence signing payload", impossibleForByteArray);
        }
    }

    public static String sha256(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }

    private static void writeField(DataOutputStream output, String value) throws IOException {
        byte[] encoded = Objects.requireNonNull(value, "signed field").getBytes(StandardCharsets.UTF_8);
        output.writeInt(encoded.length);
        output.write(encoded);
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(field + " is required");
    }

    private static IllegalArgumentException reject(String reason) {
        return new IllegalArgumentException(reason);
    }
}
