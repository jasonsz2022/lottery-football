package com.eason.worldcup.integration.oddsharvester;

import java.time.Instant;

/**
 * Provenance for a rolling H2H window enumerated through reviewed
 * season/division artifacts rather than a paginated HTTP result set.
 *
 * <p>Artifact count and projected fixture count are deliberately separate:
 * neither is represented as a page count. This value is metadata only;
 * the importer must additionally authenticate the coordinator capability
 * and retain the exact inventory and artifact evidence.</p>
 */
public record ArtifactWindowEnumerationProvenance(
        String sourceId,
        String sourceVersion,
        String enumeratorVersion,
        String queryScope,
        int artifactCount,
        int reportedFixtureCount,
        boolean inventoryCoverageComplete,
        String artifactSequenceSha256,
        Instant enumerationStartedAt,
        Instant enumerationCompletedAt) {

    public ArtifactWindowEnumerationProvenance {
        requireText(sourceId, "sourceId");
        requireText(sourceVersion, "sourceVersion");
        requireText(enumeratorVersion, "enumeratorVersion");
        requireText(queryScope, "queryScope");
        if (artifactCount < 1) {
            throw new IllegalArgumentException("ARTIFACT_ENUMERATION_COUNT_INVALID");
        }
        if (reportedFixtureCount < 0) {
            throw new IllegalArgumentException("ARTIFACT_ENUMERATION_FIXTURE_COUNT_INVALID");
        }
        if (!inventoryCoverageComplete) {
            throw new IllegalArgumentException("ARTIFACT_ENUMERATION_INVENTORY_INCOMPLETE");
        }
        if (artifactSequenceSha256 == null
                || !artifactSequenceSha256.matches("(?i)[0-9a-f]{64}")) {
            throw new IllegalArgumentException("ARTIFACT_ENUMERATION_SEQUENCE_SHA256_INVALID");
        }
        if (enumerationStartedAt == null || enumerationCompletedAt == null
                || enumerationCompletedAt.isBefore(enumerationStartedAt)) {
            throw new IllegalArgumentException("ARTIFACT_ENUMERATION_TIME_INVALID");
        }
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("ARTIFACT_ENUMERATION_" + field.toUpperCase() + "_REQUIRED");
        }
    }
}
