package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.teamidentity.HistoricalMatchIdentityProjection;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HistoricalMatchH2hFixtureAdapterTest {

    private final HistoricalMatchH2hFixtureAdapter adapter = new HistoricalMatchH2hFixtureAdapter();

    @Test
    void adaptsResolvedIdentityAndExplicitOpeningOddsWithoutChangingIdentifiers() {
        var openings = Map.of("bookmaker-stable-id",
                new HeadToHeadOpeningOddsAnalyzer.OpeningOdds(
                        Map.of("1", new BigDecimal("2.10"),
                                "X", new BigDecimal("3.20"),
                                "2", new BigDecimal("3.60")),
                        true));

        var result = adapter.adapt(projection(resolved(1, "source-match-101",
                "competition-1", "team-home-1", "team-away-2", 2, 0)),
                Map.of("source-match-101", openings));

        assertEquals(1, result.adaptedCount());
        assertEquals(0, result.rejectedCount());
        var fixture = result.fixtures().get(0);
        assertEquals("source-match-101", fixture.fixtureId());
        assertEquals("competition-1", fixture.competitionId());
        assertEquals(LocalDate.parse("2026-05-01"), fixture.date());
        assertEquals("team-home-1", fixture.homeTeamId());
        assertEquals("team-away-2", fixture.awayTeamId());
        assertEquals(2, fixture.homeScore());
        assertEquals(0, fixture.awayScore());
        assertEquals(openings, fixture.bookmakerOpenings());
    }

    @Test
    void quarantinesRowsWhoseIdentityProjectionIsNotResolved() {
        var unresolved = projected(2, "source-match-102",
                HistoricalMatchIdentityProjection.Status.HOME_UNRESOLVED,
                null, null, null, null, null, null);

        var result = adapter.adapt(projection(unresolved), Map.of());

        assertTrue(result.fixtures().isEmpty());
        assertEquals(1, result.rejectedCount());
        assertEquals("IDENTITY_PROJECTION_NOT_RESOLVED", result.rejectedMatches().get(0).reasonCode());
        assertEquals(HistoricalMatchIdentityProjection.Status.HOME_UNRESOLVED,
                result.rejectedMatches().get(0).projectionStatus());
    }

    @Test
    void rejectsMissingResultsAndDuplicateResolvedSourceIds() {
        var missingResult = resolved(3, "source-match-103",
                "competition-1", "team-home-1", "team-away-2", null, 1);
        var duplicateA = resolved(4, "source-match-104",
                "competition-1", "team-home-1", "team-away-2", 1, 0);
        var duplicateB = resolved(5, "source-match-104",
                "competition-1", "team-home-1", "team-away-2", 2, 0);

        var result = adapter.adapt(projection(missingResult, duplicateA, duplicateB), Map.of());

        assertTrue(result.fixtures().isEmpty());
        assertEquals(3, result.rejectedCount());
        assertEquals("HISTORICAL_RESULT_REQUIRED", result.rejectedMatches().get(0).reasonCode());
        assertEquals("DUPLICATE_SOURCE_MATCH_ID_IN_RESOLVED_PROJECTION",
                result.rejectedMatches().get(1).reasonCode());
        assertEquals("DUPLICATE_SOURCE_MATCH_ID_IN_RESOLVED_PROJECTION",
                result.rejectedMatches().get(2).reasonCode());
    }

    @Test
    void missingOpeningOddsRemainExplicitlyEmptyRatherThanBeingInferred() {
        var result = adapter.adapt(projection(resolved(6, "source-match-106",
                "competition-1", "team-home-1", "team-away-2", 0, 0)), Map.of());

        assertEquals(1, result.adaptedCount());
        assertTrue(result.fixtures().get(0).bookmakerOpenings().isEmpty());
        assertFalse(result.fixtures().get(0).fixtureId().isBlank());
    }

    private static HistoricalMatchIdentityProjection.Result projection(
            HistoricalMatchIdentityProjection.ProjectedMatch... rows) {
        return new HistoricalMatchIdentityProjection.Result(List.of(rows));
    }

    private static HistoricalMatchIdentityProjection.ProjectedMatch resolved(
            int row,
            String sourceId,
            String competitionId,
            String homeId,
            String awayId,
            Integer homeScore,
            Integer awayScore) {
        return projected(row, sourceId, HistoricalMatchIdentityProjection.Status.RESOLVED,
                competitionId, homeId, awayId, homeScore, awayScore,
                LocalDate.parse("2026-05-01"));
    }

    private static HistoricalMatchIdentityProjection.ProjectedMatch projected(
            int row,
            String sourceId,
            HistoricalMatchIdentityProjection.Status status,
            String competitionId,
            String homeId,
            String awayId,
            Integer homeScore,
            Integer awayScore) {
        return projected(row, sourceId, status, competitionId, homeId, awayId,
                homeScore, awayScore, LocalDate.parse("2026-05-01"));
    }

    private static HistoricalMatchIdentityProjection.ProjectedMatch projected(
            int row,
            String sourceId,
            HistoricalMatchIdentityProjection.Status status,
            String competitionId,
            String homeId,
            String awayId,
            Integer homeScore,
            Integer awayScore,
            LocalDate date) {
        return new HistoricalMatchIdentityProjection.ProjectedMatch(
                row, sourceId, status, status.name(), competitionId, date,
                homeId, awayId, homeScore, awayScore, null, false, null, null);
    }
}
