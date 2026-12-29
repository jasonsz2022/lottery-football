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
    /**
     * Bridge-minted capability for one verified artifact projection.
     *
     * <p>The constructor is private and the capability is bound to the bridge
     * instance that verified the source evidence. Copying its visible data into
     * another object cannot transfer that ownership.</p>
     */
    public static final class VerifiedArtifactProjection {
        private final Object trustAnchor;
        private final FootballDataUkH2HSourceEvidenceVerifier.VerifiedArtifactEvidence evidence;
        private final FootballDataUkH2HArtifactAdapter.ArtifactDescriptor descriptor;
        private final String artifactSha256;
        private final String retainedArtifactPayload;
        private final byte[] artifactBytes;
        private final List<TrustedH2HHistoryImporter.SourceResult> results;

        private VerifiedArtifactProjection(
                Object trustAnchor,
                FootballDataUkH2HSourceEvidenceVerifier.VerifiedArtifactEvidence evidence,
                FootballDataUkH2HArtifactAdapter.ArtifactDescriptor descriptor,
                String artifactSha256,
                String retainedArtifactPayload,
                byte[] artifactBytes,
                List<TrustedH2HHistoryImporter.SourceResult> results) {
            this.trustAnchor = Objects.requireNonNull(trustAnchor, "trustAnchor");
            this.evidence = Objects.requireNonNull(evidence, "evidence");
            this.descriptor = Objects.requireNonNull(descriptor, "descriptor");
            this.artifactSha256 = Objects.requireNonNull(artifactSha256, "artifactSha256");
            this.retainedArtifactPayload = Objects.requireNonNull(retainedArtifactPayload, "retainedArtifactPayload");
            this.artifactBytes = Objects.requireNonNull(artifactBytes, "artifactBytes").clone();
            this.results = List.copyOf(Objects.requireNonNull(results, "results"));
        }

        public FootballDataUkH2HSourceEvidenceVerifier.VerifiedArtifactEvidence evidence() { return evidence; }
        public FootballDataUkH2HArtifactAdapter.ArtifactDescriptor descriptor() { return descriptor; }
        public String artifactSha256() { return artifactSha256; }
        public String retainedArtifactPayload() { return retainedArtifactPayload; }
        /** Exact original bytes covered by the verified artifact digest. */
        public byte[] artifactBytes() { return artifactBytes.clone(); }
        public List<TrustedH2HHistoryImporter.SourceResult> results() { return results; }

        private boolean wasVerifiedBy(Object expectedTrustAnchor) {
            return trustAnchor == expectedTrustAnchor;
        }
    }

    private final Object trustAnchor = new Object();
    private final FootballDataUkH2HArtifactAdapter adapter;
    private final TrustedH2HHistoryImporter importer;
    private final FootballDataUkH2HSourceIdentityRegistry sourceIdentityRegistry;
    private final FootballDataUkH2HSourceIdentityRegistryLoader sourceIdentityRegistryLoader;
    private final VerifiedFootballDataUkH2HSourceIdentityRegistry verifiedSourceIdentityRegistry;

    /**
     * Production constructor: identity mappings must carry a capability minted
     * by the configured loader after IDENTITY_MAPPING signature verification.
     */
    public FootballDataUkTrustedH2HImportBridge(
            FootballDataUkH2HArtifactAdapter adapter,
            TrustedH2HHistoryImporter importer,
            FootballDataUkH2HSourceIdentityRegistryLoader loader,
            VerifiedFootballDataUkH2HSourceIdentityRegistry verifiedRegistry) {
        this.adapter = Objects.requireNonNull(adapter, "adapter");
        this.importer = Objects.requireNonNull(importer, "importer");
        this.sourceIdentityRegistryLoader = Objects.requireNonNull(loader, "loader");
        this.verifiedSourceIdentityRegistry = Objects.requireNonNull(verifiedRegistry, "verifiedRegistry");
        if (!loader.owns(verifiedRegistry))
            throw new IllegalArgumentException("SOURCE_IDENTITY_VERIFIED_CAPABILITY_NOT_OWNED");
        this.sourceIdentityRegistry = verifiedRegistry.registry();
    }

    /** Package-private fixture constructor; production callers cannot bypass signed admission. */
    FootballDataUkTrustedH2HImportBridge(
            FootballDataUkH2HArtifactAdapter adapter,
            TrustedH2HHistoryImporter importer,
            FootballDataUkH2HSourceIdentityRegistry sourceIdentityRegistry) {
        this.adapter = Objects.requireNonNull(adapter, "adapter");
        this.importer = Objects.requireNonNull(importer, "importer");
        this.sourceIdentityRegistry = Objects.requireNonNull(sourceIdentityRegistry, "sourceIdentityRegistry");
        this.sourceIdentityRegistryLoader = null;
        this.verifiedSourceIdentityRegistry = null;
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
                trustAnchor, evidence, descriptor, FootballDataUkH2HSourceEvidenceVerifier.sha256(artifactBytes),
                projected.retainedPagePayload(), artifactBytes, projected.results());
    }

    /**
     * Verifies and projects an artifact using the exact season boundaries from the
     * independently verified Inventory. Production window coordination must use this
     * overload rather than deriving dates from the opaque season directory code.
     */
    public VerifiedArtifactProjection verifyAndProjectArtifact(
            FootballDataUkH2HSourceEvidenceVerifier.VerifiedArtifactEvidence evidence,
            FootballDataUkH2HArtifactAdapter.ArtifactDescriptor descriptor,
            byte[] artifactBytes,
            HeadToHeadOpeningOddsAnalyzer.Fixture current,
            List<FootballDataUkH2HArtifactAdapter.CanonicalFixtureBinding> canonicalBindings,
            java.time.LocalDate seasonStartInclusive,
            java.time.LocalDate seasonEndExclusive) {
        importer.validateVerifiedArtifactEvidence(evidence, descriptor, artifactBytes);
        var projected = adapter.projectHeadToHead(
                descriptor, artifactBytes, current, sourceIdentityRegistry, canonicalBindings,
                seasonStartInclusive, seasonEndExclusive);
        return new VerifiedArtifactProjection(
                trustAnchor, evidence, descriptor, FootballDataUkH2HSourceEvidenceVerifier.sha256(artifactBytes),
                projected.retainedPagePayload(), artifactBytes, projected.results());
    }

    /** Count all completed rows across the full signed season interval. */
    public int countPlayedMatches(
            FootballDataUkH2HArtifactAdapter.ArtifactDescriptor descriptor,
            byte[] artifactBytes,
            java.time.LocalDate seasonStartInclusive,
            java.time.LocalDate seasonEndExclusive) {
        return adapter.parse(descriptor, artifactBytes,
                seasonStartInclusive, seasonEndExclusive,
                seasonStartInclusive, seasonEndExclusive).size();
    }

    /** Digest the exact set of completed raw source rows across the signed season interval. */
    public String playedMatchSetSha256(
            FootballDataUkH2HArtifactAdapter.ArtifactDescriptor descriptor,
            byte[] artifactBytes,
            java.time.LocalDate seasonStartInclusive,
            java.time.LocalDate seasonEndExclusive) {
        return adapter.playedMatchSetSha256(descriptor, artifactBytes,
                seasonStartInclusive, seasonEndExclusive);
    }

    /** Checks whether one reviewed season/division maps to the target competition
     * for the complete portion of the rolling window covered by that season. */
    boolean mapsCompetitionForWindow(
            String seasonCode, String divisionCode, String canonicalCompetitionId,
            java.time.LocalDate windowStartInclusive, java.time.LocalDate windowEndExclusive) {
        return sourceIdentityRegistry.mapsCompetitionForWindow(
                seasonCode, divisionCode, canonicalCompetitionId,
                windowStartInclusive, windowEndExclusive);
    }

    FootballDataUkH2HSourceIdentityRegistry sourceIdentityRegistry() {
        return sourceIdentityRegistry;
    }

    /** Returns true only for projections minted by this exact bridge instance. */
    public boolean owns(VerifiedArtifactProjection projection) {
        return projection != null && projection.wasVerifiedBy(trustAnchor);
    }
}
