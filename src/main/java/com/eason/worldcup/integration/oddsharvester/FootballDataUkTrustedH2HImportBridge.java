package com.eason.worldcup.integration.oddsharvester;

import java.util.List;
import java.util.Objects;

/**
 * Explicit application entry point for verifying and projecting one signed
 * football-data.co.uk season artifact. A single artifact is deliberately not
 * promoted to a complete rolling 24-month H2H window.
 *
 * <p>Multi-season inventory enumeration, completeness proof and aggregation
 * must be performed by a separate window-level coordinator before the
 * TrustedH2HHistoryImporter can create a complete-window manifest.</p>
 */
public final class FootballDataUkTrustedH2HImportBridge {
    public record VerifiedArtifactProjection(
            FootballDataUkH2HSourceEvidenceVerifier.VerifiedArtifactEvidence evidence,
            FootballDataUkH2HArtifactAdapter.ArtifactDescriptor descriptor,
            String artifactSha256,
            String retainedArtifactPayload,
            List<TrustedH2HHistoryImporter.SourceResult> results) {
        public VerifiedArtifactProjection {
            Objects.requireNonNull(evidence, "evidence");
            Objects.requireNonNull(descriptor, "descriptor");
            Objects.requireNonNull(artifactSha256, "artifactSha256");
            Objects.requireNonNull(retainedArtifactPayload, "retainedArtifactPayload");
            results = List.copyOf(Objects.requireNonNull(results, "results"));
        }
    }

    private final FootballDataUkH2HArtifactAdapter adapter;
    private final TrustedH2HHistoryImporter importer;
    private final FootballDataUkH2HSourceIdentityRegistry sourceIdentityRegistry;

    public FootballDataUkTrustedH2HImportBridge(
            FootballDataUkH2HArtifactAdapter adapter,
            TrustedH2HHistoryImporter importer,
            FootballDataUkH2HSourceIdentityRegistry sourceIdentityRegistry) {
        this.adapter = Objects.requireNonNull(adapter, "adapter");
        this.importer = Objects.requireNonNull(importer, "importer");
        this.sourceIdentityRegistry = Objects.requireNonNull(sourceIdentityRegistry, "sourceIdentityRegistry");
    }

    /**
     * Verifies the evidence against the importer's application-owned trust root
     * and projects this artifact's H2H rows. It does not create a window manifest.
     */
    public VerifiedArtifactProjection verifyAndProjectArtifact(
            FootballDataUkH2HSourceEvidenceVerifier.VerifiedArtifactEvidence evidence,
            FootballDataUkH2HArtifactAdapter.ArtifactDescriptor descriptor,
            byte[] artifactBytes,
            HeadToHeadOpeningOddsAnalyzer.Fixture current,
            List<FootballDataUkH2HArtifactAdapter.CanonicalFixtureBinding> canonicalBindings) {
        importer.validateVerifiedArtifactEvidence(evidence, descriptor, artifactBytes);
        var projected = adapter.projectHeadToHead(
                descriptor, artifactBytes, current, sourceIdentityRegistry, canonicalBindings);
        return new VerifiedArtifactProjection(
                evidence, descriptor, FootballDataUkH2HSourceEvidenceVerifier.sha256(artifactBytes),
                projected.retainedPagePayload(), projected.results());
    }
}
