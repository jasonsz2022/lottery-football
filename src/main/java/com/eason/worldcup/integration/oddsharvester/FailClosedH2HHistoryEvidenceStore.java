package com.eason.worldcup.integration.oddsharvester;

import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.Optional;

/**
 * Safe default until a separately reviewed, server-owned result source and
 * complete-window enumerator are configured. Never promotes caller data.
 */
@Component
public final class FailClosedH2HHistoryEvidenceStore
        implements VerifiedH2HHistoryEvidence.EvidenceStore {
    @Override
    public Optional<VerifiedH2HHistoryEvidence.WindowManifest> findWindowManifest(
            String currentFixtureId, String competitionId, String homeTeamId, String awayTeamId,
            LocalDate windowStartInclusive, LocalDate windowEndExclusive) {
        return Optional.empty();
    }

    @Override
    public Optional<VerifiedH2HHistoryEvidence.FixtureResultEvidence> findFixtureResult(String fixtureId) {
        return Optional.empty();
    }
}
