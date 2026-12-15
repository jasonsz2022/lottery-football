package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.teamidentity.HistoricalMatchIdentityProjection;
import com.eason.worldcup.integration.teamidentity.TeamIdentityRegistry;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class HistoricalMatchOddsAssociationProjectionTest {
    private static final LocalDate DATE = LocalDate.of(2026, 5, 1);
    private static final HistoricalMatchOddsAssociationProjection.CompetitionKey KEY =
            new HistoricalMatchOddsAssociationProjection.CompetitionKey("odds-harvester", "Example League", "2025/26");
    private static final HistoricalMatchOddsAssociationProjection.CompetitionContext CONTEXT =
            new HistoricalMatchOddsAssociationProjection.CompetitionContext(
                    "competition-1", "league-identity-1", "GB", "en",
                    TeamIdentityRegistry.EntityType.SENIOR);

    private static TeamIdentityRegistry.IdentityEvidence evidence(String id) {
        return new TeamIdentityRegistry.IdentityEvidence(id, "SYNTHETIC_FIXTURE",
                "test-fixture:" + id, "sha256:" + id, Instant.parse("2026-05-01T00:00:00Z"),
                "test-reviewer", "SYNTHETIC_MANUAL_REVIEW", "Synthetic test evidence only");
    }

    private static TeamIdentityRegistry.AliasAssertion alias(
            String aliasId, String teamId, String name, String evidenceId) {
        return new TeamIdentityRegistry.AliasAssertion(aliasId, teamId, null, null, name, "en",
                "league-identity-1", "GB", null, null, TeamIdentityRegistry.EntityType.SENIOR,
                TeamIdentityRegistry.VerificationState.VERIFIED, List.of(evidenceId));
    }

    private static HistoricalMatchOddsAssociationProjection adapter() {
        var registry = new TeamIdentityRegistry(
                List.of(new TeamIdentityRegistry.TeamIdentity("team-home", TeamIdentityRegistry.EntityType.SENIOR, true),
                        new TeamIdentityRegistry.TeamIdentity("team-away", TeamIdentityRegistry.EntityType.SENIOR, true)),
                List.of(alias("home-alias", "team-home", "Alpha FC", "e1"),
                        alias("away-alias", "team-away", "Beta FC", "e2")),
                List.of(evidence("e1"), evidence("e2")), List.of());
        return new HistoricalMatchOddsAssociationProjection(registry);
    }

    private static HistoricalMatchOddsAssociationProjection.SourceMatch source(
            String sourceSystem, String sourceId, String home, String away) {
        return new HistoricalMatchOddsAssociationProjection.SourceMatch(
                sourceSystem, sourceId, "Example League", "2025/26", home, away,
                "2026-05-01 15:00:00 UTC");
    }

    private static HistoricalMatchIdentityProjection.ProjectedMatch history(String sourceId) {
        return new HistoricalMatchIdentityProjection.ProjectedMatch(
                1, sourceId, HistoricalMatchIdentityProjection.Status.RESOLVED,
                "BOTH_TEAMS_EXACTLY_VERIFIED", "competition-1", DATE,
                "team-home", "team-away", 2, 1, null, false, null, null);
    }

    private static Map<HistoricalMatchOddsAssociationProjection.CompetitionKey,
            HistoricalMatchOddsAssociationProjection.CompetitionContext> contexts() {
        return Map.of(KEY, CONTEXT);
    }

    @Test
    void associatesByVerifiedFixtureAndPreservesBothIndependentSourceIds() {
        var result = adapter().project(List.of(source("odds-harvester", "OH-9001", "Alpha FC", "Beta FC")),
                List.of(history("HIST-430293")), contexts());
        var row = result.associations().get(0);

        assertEquals(1, result.matchedCount());
        assertEquals(0, result.quarantinedCount());
        assertEquals(HistoricalMatchOddsAssociationProjection.Status.MATCHED, row.status());
        assertEquals("OH-9001", row.sourceMatchId());
        assertEquals("HIST-430293", row.historicalSourceMatchId());
        assertNotEquals(row.sourceMatchId(), row.historicalSourceMatchId());
        assertEquals("team-home", row.homeTeamId());
        assertEquals("team-away", row.awayTeamId());
        assertEquals(DATE, row.matchDate());
    }

    @Test
    void reversedHomeAwayOrientationDoesNotMatch() {
        var result = adapter().project(List.of(source("odds-harvester", "OH-1", "Beta FC", "Alpha FC")),
                List.of(history("HIST-1")), contexts());
        assertEquals(HistoricalMatchOddsAssociationProjection.Status.NO_HISTORICAL_MATCH,
                result.associations().get(0).status());
    }

    @Test
    void multipleHistoricalFixturesWithSameVerifiedIdentityAreAmbiguous() {
        var result = adapter().project(List.of(source("odds-harvester", "OH-1", "Alpha FC", "Beta FC")),
                List.of(history("HIST-1"), history("HIST-2")), contexts());
        var row = result.associations().get(0);
        assertEquals(HistoricalMatchOddsAssociationProjection.Status.AMBIGUOUS_HISTORICAL_MATCH, row.status());
        assertNull(row.historicalSourceMatchId());
        assertEquals(List.of("HIST-1", "HIST-2"), row.candidateHistoricalSourceMatchIds());
    }

    @Test
    void sourceIdsAreNamespacedAndMayRepeatAcrossDifferentSourceSystems() {
        var result = adapter().project(List.of(
                        source("odds-harvester-a", "42", "Alpha FC", "Beta FC"),
                        source("odds-harvester-b", "42", "Alpha FC", "Beta FC")),
                List.of(history("HIST-1")), Map.of(
                        new HistoricalMatchOddsAssociationProjection.CompetitionKey(
                                "odds-harvester-a", "Example League", "2025/26"), CONTEXT,
                        new HistoricalMatchOddsAssociationProjection.CompetitionKey(
                                "odds-harvester-b", "Example League", "2025/26"), CONTEXT));
        assertEquals(2, result.matchedCount());
        assertEquals("odds-harvester-a", result.associations().get(0).sourceSystem());
        assertEquals("odds-harvester-b", result.associations().get(1).sourceSystem());
    }

    @Test
    void duplicateSourceIdWithinOneNamespaceQuarantinesEveryDuplicate() {
        var result = adapter().project(List.of(
                        source("odds-harvester", "same", "Alpha FC", "Beta FC"),
                        source("odds-harvester", "same", "Alpha FC", "Beta FC")),
                List.of(history("HIST-1")), contexts());
        assertEquals(0, result.matchedCount());
        assertTrue(result.associations().stream().allMatch(row ->
                row.status() == HistoricalMatchOddsAssociationProjection.Status.DUPLICATE_SOURCE_ID));
    }

    @Test
    void unverifiedTeamAliasCannotCreateAssociation() {
        var registry = new TeamIdentityRegistry(
                List.of(new TeamIdentityRegistry.TeamIdentity("team-home", TeamIdentityRegistry.EntityType.SENIOR, true),
                        new TeamIdentityRegistry.TeamIdentity("team-away", TeamIdentityRegistry.EntityType.SENIOR, true)),
                List.of(new TeamIdentityRegistry.AliasAssertion("home", "team-home", null, null, "Alpha FC",
                                "en", "league-identity-1", "GB", null, null, TeamIdentityRegistry.EntityType.SENIOR,
                                TeamIdentityRegistry.VerificationState.UNVERIFIED, List.of()),
                        alias("away-alias", "team-away", "Beta FC", "e2")),
                List.of(evidence("e2")), List.of());
        var row = new HistoricalMatchOddsAssociationProjection(registry)
                .project(List.of(source("odds-harvester", "OH-1", "Alpha FC", "Beta FC")),
                        List.of(history("HIST-1")), contexts()).associations().get(0);
        assertEquals(HistoricalMatchOddsAssociationProjection.Status.HOME_TEAM_UNRESOLVED, row.status());
    }

    @Test
    void exactCompetitionMappingAndDocumentedUtcKickoffAreRequired() {
        var adapter = adapter();
        var unmapped = adapter.project(List.of(source("other-source", "OH-1", "Alpha FC", "Beta FC")),
                List.of(history("HIST-1")), contexts()).associations().get(0);
        assertEquals(HistoricalMatchOddsAssociationProjection.Status.UNMAPPED_SOURCE_COMPETITION, unmapped.status());

        var invalidTime = new HistoricalMatchOddsAssociationProjection.SourceMatch(
                "odds-harvester", "OH-2", "Example League", "2025/26",
                "Alpha FC", "Beta FC", "2026-05-01T15:00:00Z");
        var invalid = adapter.project(List.of(invalidTime), List.of(history("HIST-1")), contexts())
                .associations().get(0);
        assertEquals(HistoricalMatchOddsAssociationProjection.Status.INVALID_SOURCE_KICKOFF, invalid.status());
    }

    @Test
    void nonResolvedHistoricalRowsAreNeverCandidates() {
        var unresolved = new HistoricalMatchIdentityProjection.ProjectedMatch(
                1, "HIST-1", HistoricalMatchIdentityProjection.Status.HOME_UNRESOLVED,
                "HOME_UNRESOLVED", "competition-1", DATE, null, null,
                2, 1, null, false, null, null);
        var row = adapter().project(List.of(source("odds-harvester", "OH-1", "Alpha FC", "Beta FC")),
                List.of(unresolved), contexts()).associations().get(0);
        assertEquals(HistoricalMatchOddsAssociationProjection.Status.NO_HISTORICAL_MATCH, row.status());
    }

    @Test
    void duplicateHistoricalSourceIdentityIsRejectedRatherThanChosen() {
        var duplicate = history("HIST-1");
        var row = adapter().project(List.of(source("odds-harvester", "OH-1", "Alpha FC", "Beta FC")),
                List.of(duplicate, duplicate), contexts()).associations().get(0);
        assertEquals(HistoricalMatchOddsAssociationProjection.Status.INVALID_HISTORICAL_CANDIDATE, row.status());
    }
}
