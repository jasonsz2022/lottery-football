package com.eason.worldcup.integration.teamidentity;

import com.eason.worldcup.model.HistoricalMatch;
import com.eason.worldcup.model.HistoricalMatchType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class HistoricalMatchIdentityProjectionTest {
    private static final LocalDate DATE = LocalDate.of(2026, 12, 14);
    private static final String SOURCE_COMPETITION = "Example League";
    private static final HistoricalMatchIdentityProjection.CompetitionContext CONTEXT =
            new HistoricalMatchIdentityProjection.CompetitionContext(
                    "competition-1", "league-1", "GB", "en", TeamIdentityRegistry.EntityType.SENIOR);

    private static TeamIdentityRegistry.IdentityEvidence evidence(String id) {
        return new TeamIdentityRegistry.IdentityEvidence(id, "SYNTHETIC_FIXTURE",
                "test-fixture:" + id, "sha256:" + id, Instant.parse("2026-12-14T00:00:00Z"),
                "test-reviewer", "SYNTHETIC_MANUAL_REVIEW", "Synthetic test evidence only");
    }

    private static TeamIdentityRegistry.AliasAssertion alias(String aliasId, String teamId, String name,
            String competition, TeamIdentityRegistry.VerificationState state, String evidenceId) {
        return new TeamIdentityRegistry.AliasAssertion(aliasId, teamId, null, null, name, "en",
                competition, "GB", null, null, TeamIdentityRegistry.EntityType.SENIOR, state,
                evidenceId == null ? List.of() : List.of(evidenceId));
    }

    private static HistoricalMatch match(String sourceId, String home, String away) {
        HistoricalMatch row = new HistoricalMatch();
        row.setSourceMatchId(sourceId);
        row.setMatchDate(DATE);
        row.setSourceCompetition(SOURCE_COMPETITION);
        row.setTournament(SOURCE_COMPETITION);
        row.setHomeTeam(home);
        row.setAwayTeam(away);
        row.setHomeScore(2);
        row.setAwayScore(1);
        row.setMatchType(HistoricalMatchType.OFFICIAL);
        return row;
    }

    private static HistoricalMatchIdentityProjection projection(
            List<TeamIdentityRegistry.TeamIdentity> teams,
            List<TeamIdentityRegistry.AliasAssertion> aliases,
            List<TeamIdentityRegistry.IdentityEvidence> evidence) {
        TeamIdentityRegistry registry = new TeamIdentityRegistry(teams, aliases, evidence, List.of());
        return new HistoricalMatchIdentityProjection(registry);
    }

    private static Map<String, HistoricalMatchIdentityProjection.CompetitionContext> contexts() {
        return Map.of(SOURCE_COMPETITION, CONTEXT);
    }

    @Test
    void resolvesOnlyTwoVerifiedAliasesAndPreservesSourceProvenanceAndResults() {
        var projection = projection(
                List.of(new TeamIdentityRegistry.TeamIdentity("team-A", TeamIdentityRegistry.EntityType.SENIOR, true),
                        new TeamIdentityRegistry.TeamIdentity("team-B", TeamIdentityRegistry.EntityType.SENIOR, true)),
                List.of(alias("a1", "team-A", "Alpha FC", "league-1",
                                TeamIdentityRegistry.VerificationState.VERIFIED, "e1"),
                        alias("a2", "team-B", "Beta FC", "league-1",
                                TeamIdentityRegistry.VerificationState.VERIFIED, "e2")),
                List.of(evidence("e1"), evidence("e2")));

        var result = projection.project(List.of(match("ESPN-123", "Alpha FC", "Beta FC")), contexts());
        var row = result.matches().get(0);

        assertEquals(1, result.resolvedCount());
        assertEquals(0, result.quarantinedCount());
        assertEquals("ESPN-123", row.sourceMatchId());
        assertEquals("competition-1", row.competitionId());
        assertEquals("team-A", row.homeTeamId());
        assertEquals("team-B", row.awayTeamId());
        assertEquals(2, row.homeScore());
        assertEquals(1, row.awayScore());
        assertEquals(HistoricalMatchType.OFFICIAL, row.matchType());
    }

    @Test
    void unverifiedLegacyAliasIsNotPromotedToTeamIdentity() {
        var projection = projection(
                List.of(new TeamIdentityRegistry.TeamIdentity("team-A", TeamIdentityRegistry.EntityType.SENIOR, true),
                        new TeamIdentityRegistry.TeamIdentity("team-B", TeamIdentityRegistry.EntityType.SENIOR, true)),
                List.of(alias("a1", "team-A", "Alpha FC", "league-1",
                                TeamIdentityRegistry.VerificationState.UNVERIFIED, "e1"),
                        alias("a2", "team-B", "Beta FC", "league-1",
                                TeamIdentityRegistry.VerificationState.VERIFIED, "e2")),
                List.of(evidence("e1"), evidence("e2")));

        var row = projection.project(List.of(match("row-1", "Alpha FC", "Beta FC")), contexts()).matches().get(0);
        assertEquals(HistoricalMatchIdentityProjection.Status.HOME_UNRESOLVED, row.status());
        assertNull(row.homeTeamId());
        assertEquals("team-B", row.awayResolution().teamId());
    }

    @Test
    void ambiguousVerifiedAliasIsQuarantined() {
        var projection = projection(
                List.of(new TeamIdentityRegistry.TeamIdentity("team-A", TeamIdentityRegistry.EntityType.SENIOR, true),
                        new TeamIdentityRegistry.TeamIdentity("team-B", TeamIdentityRegistry.EntityType.SENIOR, true),
                        new TeamIdentityRegistry.TeamIdentity("team-C", TeamIdentityRegistry.EntityType.SENIOR, true)),
                List.of(alias("a1", "team-A", "United", "league-1",
                                TeamIdentityRegistry.VerificationState.VERIFIED, "e1"),
                        alias("a2", "team-C", "United", "league-1",
                                TeamIdentityRegistry.VerificationState.VERIFIED, "e2"),
                        alias("a3", "team-B", "Beta FC", "league-1",
                                TeamIdentityRegistry.VerificationState.VERIFIED, "e3")),
                List.of(evidence("e1"), evidence("e2"), evidence("e3")));

        var row = projection.project(List.of(match("row-1", "United", "Beta FC")), contexts()).matches().get(0);
        assertEquals(HistoricalMatchIdentityProjection.Status.HOME_AMBIGUOUS, row.status());
        assertNull(row.homeTeamId());
    }

    @Test
    void exactSourceCompetitionContextIsRequired() {
        var projection = projection(List.of(), List.of(), List.of());
        var row = projection.project(List.of(match("row-1", "Alpha FC", "Beta FC")),
                Map.of("example league", CONTEXT)).matches().get(0);
        assertEquals(HistoricalMatchIdentityProjection.Status.UNMAPPED_COMPETITION, row.status());
    }

    @Test
    void duplicateSourceMatchIdsQuarantineEveryConflictingRow() {
        var projection = projection(List.of(), List.of(), List.of());
        var result = projection.project(List.of(
                match("same-id", "Alpha FC", "Beta FC"),
                match("same-id", "Beta FC", "Alpha FC")), contexts());
        assertEquals(0, result.resolvedCount());
        assertEquals(2, result.quarantinedCount());
        assertTrue(result.matches().stream().allMatch(row ->
                row.status() == HistoricalMatchIdentityProjection.Status.DUPLICATE_SOURCE_MATCH_ID));
    }

    @Test
    void missingSourceIdAndMissingDateAreExplicitlyQuarantined() {
        var projection = projection(List.of(), List.of(), List.of());
        HistoricalMatch noId = match(" ", "Alpha FC", "Beta FC");
        HistoricalMatch noDate = match("row-2", "Alpha FC", "Beta FC");
        noDate.setMatchDate(null);

        var result = projection.project(List.of(noId, noDate), contexts());
        assertEquals(HistoricalMatchIdentityProjection.Status.MISSING_SOURCE_MATCH_ID,
                result.matches().get(0).status());
        assertEquals(HistoricalMatchIdentityProjection.Status.MISSING_MATCH_DATE,
                result.matches().get(1).status());
    }

    @Test
    void sameResolvedTeamOnBothSidesIsRejected() {
        var projection = projection(
                List.of(new TeamIdentityRegistry.TeamIdentity("team-A", TeamIdentityRegistry.EntityType.SENIOR, true)),
                List.of(alias("a1", "team-A", "Alpha", "league-1",
                                TeamIdentityRegistry.VerificationState.VERIFIED, "e1")),
                List.of(evidence("e1")));

        var row = projection.project(List.of(match("row-1", "Alpha", "Alpha")), contexts()).matches().get(0);
        assertEquals(HistoricalMatchIdentityProjection.Status.SAME_TEAM_ON_BOTH_SIDES, row.status());
        assertNull(row.homeTeamId());
        assertNull(row.awayTeamId());
    }

    @Test
    void nullRowsRemainVisibleInOutputOrder() {
        var projection = projection(List.of(), List.of(), List.of());
        var result = projection.project(java.util.Arrays.asList(null, match("row-2", "A", "B")), contexts());
        assertEquals(2, result.matches().size());
        assertEquals(HistoricalMatchIdentityProjection.Status.NULL_MATCH_RECORD, result.matches().get(0).status());
        assertEquals(2, result.matches().get(1).inputRowNumber());
    }
}
