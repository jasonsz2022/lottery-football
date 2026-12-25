package com.eason.worldcup.integration.oddsharvester;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/**
 * Explicit application entry point for importing a signed football-data.co.uk
 * artifact as H2H evidence. Artifact acquisition and multi-season enumeration
 * remain the responsibility of the caller; this bridge only accepts an already
 * authenticated artifact and independently reviewed identity bindings.
 */
public final class FootballDataUkTrustedH2HImportBridge {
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

    public TrustedH2HHistoryImporter.ImportResult importArtifact(
            FootballDataUkH2HSourceEvidenceVerifier.VerifiedArtifactEvidence evidence,
            FootballDataUkH2HArtifactAdapter.ArtifactDescriptor descriptor,
            byte[] artifactBytes,
            HeadToHeadOpeningOddsAnalyzer.Fixture current,
            List<FootballDataUkH2HArtifactAdapter.CanonicalFixtureBinding> canonicalBindings,
            Instant enumerationStartedAt,
            Instant enumerationCompletedAt) {
        Objects.requireNonNull(current, "current");
        var projected = adapter.projectHeadToHead(
                descriptor, artifactBytes, current, sourceIdentityRegistry, canonicalBindings);

        LocalDate from = current.date().minusMonths(24);
        LocalDate to = current.date();
        String scope = "competition=" + current.competitionId() + "\n"
                + "home=" + current.homeTeamId() + "\n"
                + "away=" + current.awayTeamId() + "\n"
                + "fromInclusive=" + from + "\n"
                + "toExclusive=" + to;
        var page = new TrustedH2HHistoryImporter.SourcePage(
                FootballDataUkH2HArtifactAdapter.SOURCE_ID,
                descriptor.sourceVersion(),
                scope,
                1,
                null,
                null,
                true,
                projected.results().size(),
                projected.results(),
                projected.retainedPagePayload());
        return importer.importVerifiedArtifactWindow(
                evidence, descriptor, artifactBytes, current, List.of(page),
                enumerationStartedAt, enumerationCompletedAt);
    }
}
