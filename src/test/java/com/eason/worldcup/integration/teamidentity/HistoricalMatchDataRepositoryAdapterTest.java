package com.eason.worldcup.integration.teamidentity;

import com.eason.worldcup.model.HistoricalMatch;
import com.eason.worldcup.service.DataRepository;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class HistoricalMatchDataRepositoryAdapterTest {
    private static final LocalDate DATE = LocalDate.of(2026, 12, 14);

    private static TeamIdentityRegistry.IdentityEvidence evidence(String id) {
        return new TeamIdentityRegistry.IdentityEvidence(id, "SYNTHETIC_FIXTURE",
                "test-fixture:" + id, "sha256:" + id, Instant.parse("2026-12-14T00:00:00Z"),
                "test-reviewer", "SYNTHETIC_MANUAL_REVIEW", "Synthetic test evidence only");
    }

    private static TeamIdentityRegistry.AliasAssertion alias(
            String aliasId, String teamId, String name, String scope, String evidenceId,
            TeamIdentityRegistry.EntityType entityType) {
        return new TeamIdentityRegistry.AliasAssertion(aliasId, teamId, null, null, name, "en",
                scope, null, null, null, entityType, TeamIdentityRegistry.VerificationState.VERIFIED,
                List.of(evidenceId));
    }

    private static HistoricalMatch match(String sourceId, String competition, String home, String away) {
        HistoricalMatch row = new HistoricalMatch();
        row.setSourceMatchId(sourceId);
        row.setSourceCompetition(competition);
        row.setMatchDate(DATE);
        row.setHomeTeam(home);
        row.setAwayTeam(away);
        row.setHomeScore(2);
        row.setAwayScore(1);
        return row;
    }

    private static TeamIdentityRegistry registry() {
        List<TeamIdentityRegistry.TeamIdentity> teams = List.of(
                new TeamIdentityRegistry.TeamIdentity("national-home", TeamIdentityRegistry.EntityType.NATIONAL, true),
                new TeamIdentityRegistry.TeamIdentity("national-away", TeamIdentityRegistry.EntityType.NATIONAL, true),
                new TeamIdentityRegistry.TeamIdentity("club-home", TeamIdentityRegistry.EntityType.SENIOR, true),
                new TeamIdentityRegistry.TeamIdentity("club-away", TeamIdentityRegistry.EntityType.SENIOR, true));
        List<TeamIdentityRegistry.IdentityEvidence> evidence =
                List.of(evidence("e1"), evidence("e2"), evidence("e3"), evidence("e4"));
        List<TeamIdentityRegistry.AliasAssertion> aliases = List.of(
                alias("a1", "national-home", "National Home", "national-scope", "e1", TeamIdentityRegistry.EntityType.NATIONAL),
                alias("a2", "national-away", "National Away", "national-scope", "e2", TeamIdentityRegistry.EntityType.NATIONAL),
                alias("a3", "club-home", "Club Home", "club-scope", "e3", TeamIdentityRegistry.EntityType.SENIOR),
                alias("a4", "club-away", "Club Away", "club-scope", "e4", TeamIdentityRegistry.EntityType.SENIOR));
        return new TeamIdentityRegistry(teams, aliases, evidence, List.of());
    }

    private static Map<String, HistoricalMatchIdentityProjection.CompetitionContext> contexts() {
        return Map.of(
                "National Cup", new HistoricalMatchIdentityProjection.CompetitionContext(
                        "national-cup", "national-scope", null, "en", TeamIdentityRegistry.EntityType.NATIONAL),
                "Club League", new HistoricalMatchIdentityProjection.CompetitionContext(
                        "club-league", "club-scope", null, "en", TeamIdentityRegistry.EntityType.SENIOR));
    }

    @Test
    void projectsNationalAndClubRowsInRepositoryOrderWithoutMutatingSourceRows() {
        DataRepository repository = mock(DataRepository.class);
        HistoricalMatch national = match("N-1", "National Cup", "National Home", "National Away");
        HistoricalMatch club = match("C-1", "Club League", "Club Home", "Club Away");
        HistoricalMatch legacyWithoutId = match("", "Club League", "Club Home", "Club Away");
        when(repository.getHistoricalMatches()).thenReturn(List.of(national));
        when(repository.getClubHistoricalMatches()).thenReturn(List.of(club, legacyWithoutId));

        var result = new HistoricalMatchDataRepositoryAdapter(repository, registry(), contexts()).project();

        assertEquals(3, result.matches().size());
        assertEquals(List.of("N-1", "C-1", ""),
                result.matches().stream().map(HistoricalMatchIdentityProjection.ProjectedMatch::sourceMatchId).toList());
        assertEquals("national-home", result.matches().get(0).homeTeamId());
        assertEquals("club-home", result.matches().get(1).homeTeamId());
        assertEquals(HistoricalMatchIdentityProjection.Status.MISSING_SOURCE_MATCH_ID,
                result.matches().get(2).status());
        assertEquals(2, result.resolvedCount());
        assertEquals(1, result.quarantinedCount());

        assertEquals("National Home", national.getHomeTeam());
        assertEquals("Club Home", club.getHomeTeam());
        verify(repository, times(1)).getHistoricalMatches();
        verify(repository, times(1)).getClubHistoricalMatches();
        verifyNoMoreInteractions(repository);
    }

    @Test
    void duplicateSourceIdsAcrossNationalAndClubCollectionsAreBothQuarantined() {
        DataRepository repository = mock(DataRepository.class);
        when(repository.getHistoricalMatches()).thenReturn(List.of(
                match("DUP-1", "National Cup", "National Home", "National Away")));
        when(repository.getClubHistoricalMatches()).thenReturn(List.of(
                match("DUP-1", "Club League", "Club Home", "Club Away")));

        var result = new HistoricalMatchDataRepositoryAdapter(repository, registry(), contexts()).project();

        assertEquals(0, result.resolvedCount());
        assertEquals(2, result.quarantinedCount());
        assertTrue(result.matches().stream().allMatch(row ->
                row.status() == HistoricalMatchIdentityProjection.Status.DUPLICATE_SOURCE_MATCH_ID));
    }
}
