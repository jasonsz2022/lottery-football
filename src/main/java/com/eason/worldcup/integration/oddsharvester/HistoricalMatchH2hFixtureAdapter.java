package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.teamidentity.HistoricalMatchIdentityProjection;
import com.eason.worldcup.model.HistoricalMatchType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Read-only adapter from verified historical identity projections to the existing
 * H2H opening-odds analyzer fixture contract.
 *
 * Source match IDs are retained as fixture IDs solely for traceability. Team IDs
 * are copied only from RESOLVED identity projections; this class never resolves
 * names, infers identities, queries odds, invokes an Analyzer, or changes source data.
 */
public final class HistoricalMatchH2hFixtureAdapter {

    public record RejectedMatch(
            int inputRowNumber,
            String sourceMatchId,
            HistoricalMatchIdentityProjection.Status projectionStatus,
            String reasonCode) {
        public RejectedMatch {
            if (inputRowNumber < 1) throw new IllegalArgumentException("inputRowNumber must be positive");
            if (reasonCode == null || reasonCode.isBlank()) {
                throw new IllegalArgumentException("reasonCode is required");
            }
        }
    }

    public record AdaptationResult(
            List<HeadToHeadOpeningOddsAnalyzer.Fixture> fixtures,
            List<RejectedMatch> rejectedMatches) {
        public AdaptationResult {
            fixtures = List.copyOf(fixtures);
            rejectedMatches = List.copyOf(rejectedMatches);
        }

        public long adaptedCount() {
            return fixtures.size();
        }

        public long rejectedCount() {
            return rejectedMatches.size();
        }
    }

    /**
     * Converts only RESOLVED rows. Opening odds are supplied explicitly by source
     * match ID; a missing entry remains an empty opening map so the analyzer can
     * report insufficient bookmaker evidence rather than fabricate prices.
     */
    public AdaptationResult adapt(
            HistoricalMatchIdentityProjection.Result projection,
            Map<String, Map<String, HeadToHeadOpeningOddsAnalyzer.OpeningOdds>> openingOddsBySourceMatchId) {
        Objects.requireNonNull(projection, "projection");
        Objects.requireNonNull(openingOddsBySourceMatchId, "openingOddsBySourceMatchId");

        Map<String, Map<String, HeadToHeadOpeningOddsAnalyzer.OpeningOdds>> openings =
                copyOpeningOdds(openingOddsBySourceMatchId);
        Map<String, Long> resolvedIdCounts = new HashMap<>();
        for (HistoricalMatchIdentityProjection.ProjectedMatch row : projection.matches()) {
            if (row != null && row.status() == HistoricalMatchIdentityProjection.Status.RESOLVED
                    && !blank(row.sourceMatchId())) {
                resolvedIdCounts.merge(row.sourceMatchId(), 1L, Long::sum);
            }
        }

        List<HeadToHeadOpeningOddsAnalyzer.Fixture> fixtures = new ArrayList<>();
        List<RejectedMatch> rejected = new ArrayList<>();
        for (HistoricalMatchIdentityProjection.ProjectedMatch row : projection.matches()) {
            if (row == null) {
                rejected.add(new RejectedMatch(1, null, null, "NULL_PROJECTED_MATCH"));
                continue;
            }
            if (row.status() != HistoricalMatchIdentityProjection.Status.RESOLVED) {
                rejected.add(new RejectedMatch(row.inputRowNumber(), row.sourceMatchId(),
                        row.status(), "IDENTITY_PROJECTION_NOT_RESOLVED"));
                continue;
            }
            if (blank(row.sourceMatchId())) {
                rejected.add(new RejectedMatch(row.inputRowNumber(), null, row.status(),
                        "SOURCE_MATCH_ID_REQUIRED"));
                continue;
            }
            if (resolvedIdCounts.getOrDefault(row.sourceMatchId(), 0L) > 1) {
                rejected.add(new RejectedMatch(row.inputRowNumber(), row.sourceMatchId(), row.status(),
                        "DUPLICATE_SOURCE_MATCH_ID_IN_RESOLVED_PROJECTION"));
                continue;
            }
            if (row.homeScore() == null || row.awayScore() == null) {
                rejected.add(new RejectedMatch(row.inputRowNumber(), row.sourceMatchId(), row.status(),
                        "HISTORICAL_RESULT_REQUIRED"));
                continue;
            }

            fixtures.add(new HeadToHeadOpeningOddsAnalyzer.Fixture(
                    row.sourceMatchId(),
                    row.competitionId(),
                    row.matchDate(),
                    row.homeTeamId(),
                    row.awayTeamId(),
                    row.homeScore(),
                    row.awayScore(),
                    openings.getOrDefault(row.sourceMatchId(), Map.of())));
        }
        return new AdaptationResult(fixtures, rejected);
    }

    private static Map<String, Map<String, HeadToHeadOpeningOddsAnalyzer.OpeningOdds>> copyOpeningOdds(
            Map<String, Map<String, HeadToHeadOpeningOddsAnalyzer.OpeningOdds>> source) {
        Map<String, Map<String, HeadToHeadOpeningOddsAnalyzer.OpeningOdds>> copy = new HashMap<>();
        source.forEach((sourceMatchId, bookmakerOpenings) -> {
            if (blank(sourceMatchId)) {
                throw new IllegalArgumentException("opening odds source match IDs must not be blank");
            }
            if (bookmakerOpenings == null) {
                throw new IllegalArgumentException("bookmaker openings must not be null");
            }
            copy.put(sourceMatchId, Map.copyOf(bookmakerOpenings));
        });
        return Map.copyOf(copy);
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
