package com.eason.worldcup.integration.oddsharvester;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Base64;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Versioned, application-pinned trust-root registry contract for reviewer keys.
 *
 * <p>This type deliberately contains no bundled entries. Registry data must be
 * supplied by a separately reviewed trust-root change. It is not an enrollment
 * API and never accepts trust material from an attestation.</p>
 */
public final class FootballDataUkH2HTrustedSignerRegistry {
    public static final int CURRENT_SCHEMA_VERSION = 2;

    public enum KeyStatus { ACTIVE, RETIRED, REVOKED }

    /**
     * Explicitly limits the evidence domains for which a key may be trusted.
     * Purpose authorization is independent: neither purpose implies the other.
     */
    public enum SignerPurpose {
        ARTIFACT_PROVENANCE,
        ROW_COVERAGE,
        INVENTORY_COVERAGE,
        IDENTITY_MAPPING
    }

    public record KeyEntry(
            String signerId,
            String keyId,
            String publicKeyX509Base64,
            String publicKeySha256,
            Set<String> authorizedSourceIds,
            Set<SignerPurpose> authorizedPurposes,
            Instant validFromInclusive,
            Instant validToExclusive,
            KeyStatus status,
            Instant revokedAt,
            String supersedesKeyId) {
        public KeyEntry {
            requireText(signerId, "signerId");
            requireText(keyId, "keyId");
            requireText(publicKeyX509Base64, "publicKeyX509Base64");
            requireText(publicKeySha256, "publicKeySha256");
            if (!publicKeySha256.matches("(?i)[0-9a-f]{64}")) {
                throw reject("REGISTRY_PUBLIC_KEY_FINGERPRINT_INVALID");
            }
            authorizedSourceIds = Set.copyOf(Objects.requireNonNull(authorizedSourceIds, "authorizedSourceIds"));
            if (authorizedSourceIds.isEmpty() || authorizedSourceIds.stream().anyMatch(String::isBlank)) {
                throw reject("REGISTRY_SOURCE_AUTHORIZATION_EMPTY_OR_INVALID");
            }
            authorizedPurposes = Set.copyOf(Objects.requireNonNull(authorizedPurposes, "authorizedPurposes"));
            if (authorizedPurposes.isEmpty()) {
                throw reject("REGISTRY_PURPOSE_AUTHORIZATION_EMPTY");
            }
            Objects.requireNonNull(validFromInclusive, "validFromInclusive");
            Objects.requireNonNull(validToExclusive, "validToExclusive");
            if (!validFromInclusive.isBefore(validToExclusive)) throw reject("REGISTRY_KEY_VALIDITY_INVALID");
            Objects.requireNonNull(status, "status");
            if (status == KeyStatus.REVOKED) {
                if (revokedAt == null) throw reject("REGISTRY_REVOKED_KEY_TIMESTAMP_REQUIRED");
                if (revokedAt.isBefore(validFromInclusive) || !revokedAt.isBefore(validToExclusive)) {
                    throw reject("REGISTRY_REVOCATION_TIMESTAMP_OUTSIDE_VALIDITY");
                }
            } else if (revokedAt != null) {
                throw reject("REGISTRY_REVOCATION_STATUS_MISMATCH");
            }
            if (supersedesKeyId != null && (supersedesKeyId.isBlank() || supersedesKeyId.equals(keyId))) {
                throw reject("REGISTRY_KEY_ROTATION_LINK_INVALID");
            }
        }
    }

    public record Registry(int schemaVersion, List<KeyEntry> keys) {
        public Registry {
            if (schemaVersion != CURRENT_SCHEMA_VERSION) throw reject("REGISTRY_SCHEMA_VERSION_UNSUPPORTED");
            keys = List.copyOf(Objects.requireNonNull(keys, "keys"));
            validateEntries(keys);
        }

        /** Empty is the safe initial state; it trusts nobody and enables no verification. */
        public static Registry empty() {
            return new Registry(CURRENT_SCHEMA_VERSION, List.of());
        }

        /**
         * Resolve keys for exactly one evidence purpose. Key validity, retirement,
         * revocation and source authorization apply identically to every purpose.
         */
        public List<FootballDataUkH2HSourceEvidenceVerifier.TrustedSigner> trustedSignersForPurpose(
                Instant capturedAt, String requiredSourceId, SignerPurpose requiredPurpose) {
            Objects.requireNonNull(capturedAt, "capturedAt");
            requireText(requiredSourceId, "requiredSourceId");
            Objects.requireNonNull(requiredPurpose, "requiredPurpose");
            return keys.stream()
                    .filter(key -> key.status() != KeyStatus.REVOKED)
                    .filter(key -> key.authorizedSourceIds().contains(requiredSourceId))
                    .filter(key -> key.authorizedPurposes().contains(requiredPurpose))
                    .filter(key -> !capturedAt.isBefore(key.validFromInclusive())
                            && capturedAt.isBefore(key.validToExclusive()))
                    .map(key -> new FootballDataUkH2HSourceEvidenceVerifier.TrustedSigner(
                            key.signerId(), key.publicKeyX509Base64(), requiredSourceId,
                            key.validFromInclusive(), key.validToExclusive()))
                    .toList();
        }

        /**
         * Compatibility-named artifact lookup. It deliberately grants no purpose:
         * it delegates only to ARTIFACT_PROVENANCE and never includes ROW_COVERAGE-only keys.
         */
        public List<FootballDataUkH2HSourceEvidenceVerifier.TrustedSigner> trustedSignersForAttestation(
                Instant capturedAt, String requiredSourceId) {
            return trustedSignersForPurpose(capturedAt, requiredSourceId, SignerPurpose.ARTIFACT_PROVENANCE);
        }
    }

    private FootballDataUkH2HTrustedSignerRegistry() { }

    /** Build an entry while deriving its fingerprint from the actual X.509 DER bytes. */
    public static KeyEntry keyEntry(
            String signerId, String keyId, String publicKeyX509Base64, Set<String> authorizedSourceIds,
            Set<SignerPurpose> authorizedPurposes, Instant validFromInclusive, Instant validToExclusive,
            KeyStatus status, Instant revokedAt, String supersedesKeyId) {
        byte[] der;
        try {
            der = Base64.getDecoder().decode(publicKeyX509Base64);
        } catch (IllegalArgumentException invalid) {
            throw reject("REGISTRY_PUBLIC_KEY_ENCODING_INVALID");
        }
        return new KeyEntry(signerId, keyId, publicKeyX509Base64, sha256(der), authorizedSourceIds,
                authorizedPurposes, validFromInclusive, validToExclusive, status, revokedAt, supersedesKeyId);
    }

    private static void validateEntries(List<KeyEntry> keys) {
        Set<String> keyIds = new HashSet<>();
        for (KeyEntry key : keys) {
            if (!keyIds.add(key.keyId())) throw reject("REGISTRY_KEY_ID_DUPLICATE");
            byte[] der;
            try {
                der = Base64.getDecoder().decode(key.publicKeyX509Base64());
            } catch (IllegalArgumentException invalid) {
                throw reject("REGISTRY_PUBLIC_KEY_ENCODING_INVALID");
            }
            if (!sha256(der).equalsIgnoreCase(key.publicKeySha256())) {
                throw reject("REGISTRY_PUBLIC_KEY_FINGERPRINT_MISMATCH");
            }
            if (key.authorizedSourceIds().stream()
                    .anyMatch(source -> !FootballDataUkH2HArtifactAdapter.SOURCE_ID.equals(source))) {
                throw reject("REGISTRY_SOURCE_NOT_ALLOWED");
            }
        }

        for (KeyEntry key : keys) {
            if (key.supersedesKeyId() != null && !keyIds.contains(key.supersedesKeyId())) {
                throw reject("REGISTRY_KEY_ROTATION_PREDECESSOR_MISSING");
            }
        }

        for (int i = 0; i < keys.size(); i++) {
            KeyEntry left = keys.get(i);
            for (int j = i + 1; j < keys.size(); j++) {
                KeyEntry right = keys.get(j);
                if (left.signerId().equals(right.signerId())
                        && left.status() == KeyStatus.ACTIVE && right.status() == KeyStatus.ACTIVE) {
                    throw reject("REGISTRY_MULTIPLE_ACTIVE_KEYS_FOR_SIGNER");
                }
                if (left.signerId().equals(right.signerId())
                        && overlaps(left.validFromInclusive(), left.validToExclusive(),
                                right.validFromInclusive(), right.validToExclusive())
                        && left.status() != KeyStatus.REVOKED && right.status() != KeyStatus.REVOKED) {
                    throw reject("REGISTRY_KEY_VALIDITY_OVERLAP");
                }
                if (Objects.equals(left.supersedesKeyId(), right.keyId())
                        || Objects.equals(right.supersedesKeyId(), left.keyId())) {
                    KeyEntry successor = Objects.equals(left.supersedesKeyId(), right.keyId()) ? left : right;
                    KeyEntry predecessor = successor == left ? right : left;
                    Instant handoffBoundary = predecessor.status() == KeyStatus.REVOKED
                            ? predecessor.revokedAt() : predecessor.validToExclusive();
                    if (!successor.signerId().equals(predecessor.signerId())
                            || successor.validFromInclusive().isBefore(handoffBoundary)) {
                        throw reject("REGISTRY_KEY_ROTATION_LINK_INVALID");
                    }
                }
            }
        }
    }

    private static boolean overlaps(Instant aStart, Instant aEnd, Instant bStart, Instant bEnd) {
        return aStart.isBefore(bEnd) && bStart.isBefore(aEnd);
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) throw reject("REGISTRY_" + field.toUpperCase(Locale.ROOT) + "_REQUIRED");
    }

    private static IllegalArgumentException reject(String reason) {
        return new IllegalArgumentException(reason);
    }
}
