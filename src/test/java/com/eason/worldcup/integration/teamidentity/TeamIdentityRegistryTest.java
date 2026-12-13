package com.eason.worldcup.integration.teamidentity;

import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class TeamIdentityRegistryTest {
    private static final LocalDate DATE = LocalDate.of(2026, 12, 14);
    private static TeamIdentityRegistry.TeamIdentity team(String id, TeamIdentityRegistry.EntityType type) {
        return new TeamIdentityRegistry.TeamIdentity(id, type, true);
    }
    private static TeamIdentityRegistry.IdentityEvidence evidence(String id) {
        return new TeamIdentityRegistry.IdentityEvidence(id, "SYNTHETIC_FIXTURE",
                "test-fixture:" + id, "sha256:" + id, Instant.parse("2026-12-14T00:00:00Z"),
                "test-reviewer", "SYNTHETIC_MANUAL_REVIEW", "Synthetic test evidence only");
    }
    private static TeamIdentityRegistry.AliasAssertion alias(String aliasId, String teamId, String name,
            String provider, String externalId, String competition, String territory,
            TeamIdentityRegistry.EntityType type, TeamIdentityRegistry.VerificationState state,
            List<String> evidence) {
        return new TeamIdentityRegistry.AliasAssertion(aliasId, teamId, provider, externalId, name,
                "en", competition, territory, null, null, type, state, evidence);
    }
    private static TeamIdentityRegistry.Query query(String name, String provider, String externalId,
            String competition, String territory, TeamIdentityRegistry.EntityType type) {
        return new TeamIdentityRegistry.Query(name, provider, externalId, "en", competition,
                territory, type, DATE);
    }
    private static TeamIdentityRegistry registry(List<TeamIdentityRegistry.TeamIdentity> teams,
            List<TeamIdentityRegistry.AliasAssertion> aliases, List<TeamIdentityRegistry.IdentityEvidence> evidence) {
        return new TeamIdentityRegistry(teams, aliases, evidence, List.of());
    }

    @Test void matchesOnlyVerifiedAliasWithEvidenceAndCorrectScope() {
        var r = registry(List.of(team("team-A", TeamIdentityRegistry.EntityType.SENIOR)),
                List.of(alias("a1", "team-A", "Example FC", "provider-a", "10", "league-a", "GB",
                        TeamIdentityRegistry.EntityType.SENIOR, TeamIdentityRegistry.VerificationState.VERIFIED, List.of("e1"))),
                List.of(evidence("e1")));
        assertEquals("team-A", r.resolve(query("Example FC", "provider-a", "10", "league-a", "GB",
                TeamIdentityRegistry.EntityType.SENIOR)).teamId());
        assertEquals(TeamIdentityRegistry.ResolutionStatus.UNRESOLVED,
                r.resolve(query("Example FC", "provider-a", "10", "league-b", "GB",
                        TeamIdentityRegistry.EntityType.SENIOR)).status());
    }

    @Test void unverifiedAliasNeverResolvesEvenIfItHasEvidence() {
        var r = registry(List.of(team("team-A", TeamIdentityRegistry.EntityType.SENIOR)),
                List.of(alias("a1", "team-A", "Example FC", null, null, "*", "*",
                        TeamIdentityRegistry.EntityType.SENIOR, TeamIdentityRegistry.VerificationState.UNVERIFIED, List.of("e1"))),
                List.of(evidence("e1")));
        assertEquals(TeamIdentityRegistry.ResolutionStatus.UNRESOLVED,
                r.resolve(query("Example FC", null, null, "league-a", "GB",
                        TeamIdentityRegistry.EntityType.SENIOR)).status());
    }

    @Test void verifiedAliasWithoutEvidenceIsRejectedAtConstruction() {
        assertThrows(IllegalArgumentException.class, () -> registry(
                List.of(team("team-A", TeamIdentityRegistry.EntityType.SENIOR)),
                List.of(alias("a1", "team-A", "Example FC", null, null, "*", "*",
                        TeamIdentityRegistry.EntityType.SENIOR, TeamIdentityRegistry.VerificationState.VERIFIED, List.of())),
                List.of()));
    }

    @Test void overlappingVerifiedAliasForTwoTeamsIsAmbiguous() {
        var r = registry(List.of(team("team-A", TeamIdentityRegistry.EntityType.SENIOR),
                        team("team-B", TeamIdentityRegistry.EntityType.SENIOR)),
                List.of(alias("a1", "team-A", "United", null, null, "league-a", "GB",
                                TeamIdentityRegistry.EntityType.SENIOR, TeamIdentityRegistry.VerificationState.VERIFIED, List.of("e1")),
                        alias("a2", "team-B", "United", null, null, "league-a", "GB",
                                TeamIdentityRegistry.EntityType.SENIOR, TeamIdentityRegistry.VerificationState.VERIFIED, List.of("e2"))),
                List.of(evidence("e1"), evidence("e2")));
        assertEquals(TeamIdentityRegistry.ResolutionStatus.AMBIGUOUS,
                r.resolve(query("United", null, null, "league-a", "GB", TeamIdentityRegistry.EntityType.SENIOR)).status());
    }

    @Test void providerNamespacePreventsCrossProviderIdCollision() {
        var r = registry(List.of(team("team-A", TeamIdentityRegistry.EntityType.SENIOR),
                        team("team-B", TeamIdentityRegistry.EntityType.SENIOR)),
                List.of(alias("a1", "team-A", "Alpha", "provider-a", "42", "*", "*",
                                TeamIdentityRegistry.EntityType.SENIOR, TeamIdentityRegistry.VerificationState.VERIFIED, List.of("e1")),
                        alias("a2", "team-B", "Beta", "provider-b", "42", "*", "*",
                                TeamIdentityRegistry.EntityType.SENIOR, TeamIdentityRegistry.VerificationState.VERIFIED, List.of("e2"))),
                List.of(evidence("e1"), evidence("e2")));
        assertEquals("team-A", r.resolve(query("Alpha", "provider-a", "42", "league-a", "GB",
                TeamIdentityRegistry.EntityType.SENIOR)).teamId());
        assertEquals("team-B", r.resolve(query("Beta", "provider-b", "42", "league-a", "GB",
                TeamIdentityRegistry.EntityType.SENIOR)).teamId());
    }

    @Test void conflictingProviderIdAssignmentFailsClosed() {
        var r = registry(List.of(team("team-A", TeamIdentityRegistry.EntityType.SENIOR),
                        team("team-B", TeamIdentityRegistry.EntityType.SENIOR)),
                List.of(alias("a1", "team-A", "Alpha", "provider-a", "42", "*", "*",
                                TeamIdentityRegistry.EntityType.SENIOR, TeamIdentityRegistry.VerificationState.VERIFIED, List.of("e1")),
                        alias("a2", "team-B", "Beta", "provider-a", "42", "*", "*",
                                TeamIdentityRegistry.EntityType.SENIOR, TeamIdentityRegistry.VerificationState.VERIFIED, List.of("e2"))),
                List.of(evidence("e1"), evidence("e2")));
        assertEquals(TeamIdentityRegistry.ResolutionStatus.CONFLICTING_EVIDENCE,
                r.resolve(query("Alpha", "provider-a", "42", "league-a", "GB",
                        TeamIdentityRegistry.EntityType.SENIOR)).status());
    }

    @Test void providerIdConflictAcrossCompetitionScopesFailsClosed() {
        var r = registry(List.of(team("team-A", TeamIdentityRegistry.EntityType.SENIOR),
                        team("team-B", TeamIdentityRegistry.EntityType.SENIOR)),
                List.of(alias("a1", "team-A", "Alpha", "provider-a", "99", "league-a", "GB",
                                TeamIdentityRegistry.EntityType.SENIOR, TeamIdentityRegistry.VerificationState.VERIFIED, List.of("e1")),
                        alias("a2", "team-B", "Beta", "provider-a", "99", "league-b", "FR",
                                TeamIdentityRegistry.EntityType.SENIOR, TeamIdentityRegistry.VerificationState.VERIFIED, List.of("e2"))),
                List.of(evidence("e1"), evidence("e2")));
        assertEquals(TeamIdentityRegistry.ResolutionStatus.CONFLICTING_EVIDENCE,
                r.resolve(query("Alpha", "provider-a", "99", "league-a", "GB",
                        TeamIdentityRegistry.EntityType.SENIOR)).status());
    }

    @Test void seniorAndReserveEntitiesRemainDistinct() {
        var r = registry(List.of(team("senior", TeamIdentityRegistry.EntityType.SENIOR),
                        team("reserve", TeamIdentityRegistry.EntityType.RESERVE)),
                List.of(alias("a1", "senior", "City", null, null, "*", "*",
                                TeamIdentityRegistry.EntityType.SENIOR, TeamIdentityRegistry.VerificationState.VERIFIED, List.of("e1")),
                        alias("a2", "reserve", "City", null, null, "*", "*",
                                TeamIdentityRegistry.EntityType.RESERVE, TeamIdentityRegistry.VerificationState.VERIFIED, List.of("e2"))),
                List.of(evidence("e1"), evidence("e2")));
        assertEquals("senior", r.resolve(query("City", null, null, "league-a", "GB",
                TeamIdentityRegistry.EntityType.SENIOR)).teamId());
        assertEquals("reserve", r.resolve(query("City", null, null, "league-a", "GB",
                TeamIdentityRegistry.EntityType.RESERVE)).teamId());
    }

    @Test void wildcardScopeStillFailsWhenTwoTeamsClaimSameAlias() {
        var r = registry(List.of(team("team-A", TeamIdentityRegistry.EntityType.SENIOR),
                        team("team-B", TeamIdentityRegistry.EntityType.SENIOR)),
                List.of(alias("a1", "team-A", "Rovers", null, null, "*", "*",
                                TeamIdentityRegistry.EntityType.SENIOR, TeamIdentityRegistry.VerificationState.VERIFIED, List.of("e1")),
                        alias("a2", "team-B", "Rovers", null, null, "*", "*",
                                TeamIdentityRegistry.EntityType.SENIOR, TeamIdentityRegistry.VerificationState.VERIFIED, List.of("e2"))),
                List.of(evidence("e1"), evidence("e2")));
        assertEquals(TeamIdentityRegistry.ResolutionStatus.AMBIGUOUS,
                r.resolve(query("Rovers", null, null, "league-a", "GB",
                        TeamIdentityRegistry.EntityType.SENIOR)).status());
    }

    @Test void retiredTeamCannotResolve() {
        var r = registry(List.of(new TeamIdentityRegistry.TeamIdentity("team-A",
                        TeamIdentityRegistry.EntityType.SENIOR, false)),
                List.of(alias("a1", "team-A", "Example", null, null, "*", "*",
                        TeamIdentityRegistry.EntityType.SENIOR, TeamIdentityRegistry.VerificationState.VERIFIED, List.of("e1"))),
                List.of(evidence("e1")));
        assertEquals(TeamIdentityRegistry.ResolutionStatus.UNRESOLVED,
                r.resolve(query("Example", null, null, "league-a", "GB",
                        TeamIdentityRegistry.EntityType.SENIOR)).status());
    }

    @Test void resolutionIsIndependentOfInsertionOrder() {
        var teams = List.of(team("team-A", TeamIdentityRegistry.EntityType.SENIOR),
                team("team-B", TeamIdentityRegistry.EntityType.SENIOR));
        var aliases = List.of(
                alias("a1", "team-A", "One", null, null, "*", "*", TeamIdentityRegistry.EntityType.SENIOR,
                        TeamIdentityRegistry.VerificationState.VERIFIED, List.of("e1")),
                alias("a2", "team-B", "Two", null, null, "*", "*", TeamIdentityRegistry.EntityType.SENIOR,
                        TeamIdentityRegistry.VerificationState.VERIFIED, List.of("e2")));
        var ev = List.of(evidence("e1"), evidence("e2"));
        var first = registry(teams, aliases, ev);
        var second = registry(List.of(teams.get(1), teams.get(0)),
                List.of(aliases.get(1), aliases.get(0)), List.of(ev.get(1), ev.get(0)));
        var q = query("Two", null, null, "league-a", "GB", TeamIdentityRegistry.EntityType.SENIOR);
        assertEquals(first.resolve(q), second.resolve(q));
    }

    @Test void aliasValidityWindowIncludesBothBoundaryDates() {
        var valid = new TeamIdentityRegistry.AliasAssertion("a1", "team-A", null, null, "Example FC",
                "en", "*", "*", LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 14),
                TeamIdentityRegistry.EntityType.SENIOR, TeamIdentityRegistry.VerificationState.VERIFIED, List.of("e1"));
        var r = registry(List.of(team("team-A", TeamIdentityRegistry.EntityType.SENIOR)),
                List.of(valid), List.of(evidence("e1")));
        assertEquals("team-A", r.resolve(query("Example FC", null, null, "league-a", "GB",
                TeamIdentityRegistry.EntityType.SENIOR)).teamId());
        var before = new TeamIdentityRegistry.Query("Example FC", null, null, "en", "league-a", "GB",
                TeamIdentityRegistry.EntityType.SENIOR, DATE.minusDays(1));
        var after = new TeamIdentityRegistry.Query("Example FC", null, null, "en", "league-a", "GB",
                TeamIdentityRegistry.EntityType.SENIOR, DATE.plusDays(1));
        assertEquals(TeamIdentityRegistry.ResolutionStatus.UNRESOLVED, r.resolve(before).status());
        assertEquals(TeamIdentityRegistry.ResolutionStatus.UNRESOLVED, r.resolve(after).status());
    }

    @Test void normalizedAliasMatchingIsStableForWhitespaceCaseAndUnicodeWidth() {
        var r = registry(List.of(team("team-A", TeamIdentityRegistry.EntityType.SENIOR)),
                List.of(alias("a1", "team-A", "ＡＬＰＨＡ FC", null, null, "*", "*",
                        TeamIdentityRegistry.EntityType.SENIOR, TeamIdentityRegistry.VerificationState.VERIFIED, List.of("e1"))),
                List.of(evidence("e1")));
        assertEquals("team-A", r.resolve(query("  alpha fc  ", null, null, "league-a", "GB",
                TeamIdentityRegistry.EntityType.SENIOR)).teamId());
    }

    @Test void scopedAliasDoesNotResolveWhenRequiredCompetitionContextIsMissing() {
        var r = registry(List.of(team("team-A", TeamIdentityRegistry.EntityType.SENIOR)),
                List.of(alias("a1", "team-A", "Example FC", null, null, "league-a", "GB",
                        TeamIdentityRegistry.EntityType.SENIOR, TeamIdentityRegistry.VerificationState.VERIFIED, List.of("e1"))),
                List.of(evidence("e1")));
        var q = new TeamIdentityRegistry.Query("Example FC", null, null, "en", null, "GB",
                TeamIdentityRegistry.EntityType.SENIOR, DATE);
        assertEquals(TeamIdentityRegistry.ResolutionStatus.UNRESOLVED, r.resolve(q).status());
    }

    @Test void aliasCannotReferenceAnUnknownTeam() {
        assertThrows(IllegalArgumentException.class, () -> registry(List.of(),
                List.of(alias("a1", "missing-team", "Example FC", null, null, "*", "*",
                        TeamIdentityRegistry.EntityType.SENIOR, TeamIdentityRegistry.VerificationState.VERIFIED, List.of("e1"))),
                List.of(evidence("e1"))));
    }

    @Test void providerIdReuseOutsideTheHistoricalValidityWindowDoesNotCreateFalseConflict() {
        var oldAssignment = new TeamIdentityRegistry.AliasAssertion("old", "team-old", "provider-a", "77",
                "Old FC", "en", "*", "GB", LocalDate.of(2020, 1, 1), LocalDate.of(2021, 12, 31),
                TeamIdentityRegistry.EntityType.SENIOR, TeamIdentityRegistry.VerificationState.VERIFIED, List.of("e1"));
        var currentAssignment = new TeamIdentityRegistry.AliasAssertion("current", "team-current", "provider-a", "77",
                "Current FC", "en", "*", "GB", LocalDate.of(2026, 1, 1), null,
                TeamIdentityRegistry.EntityType.SENIOR, TeamIdentityRegistry.VerificationState.VERIFIED, List.of("e2"));
        var r = registry(List.of(team("team-old", TeamIdentityRegistry.EntityType.SENIOR),
                        team("team-current", TeamIdentityRegistry.EntityType.SENIOR)),
                List.of(oldAssignment, currentAssignment), List.of(evidence("e1"), evidence("e2")));
        assertEquals("team-current", r.resolve(query("Current FC", "provider-a", "77", "league-a", "GB",
                TeamIdentityRegistry.EntityType.SENIOR)).teamId());
    }

    @Test void duplicateAliasIdsAreRejected() {
        var a1 = alias("same-id", "team-A", "Alpha", null, null, "*", "*",
                TeamIdentityRegistry.EntityType.SENIOR, TeamIdentityRegistry.VerificationState.VERIFIED, List.of("e1"));
        var a2 = alias("same-id", "team-A", "Beta", null, null, "*", "*",
                TeamIdentityRegistry.EntityType.SENIOR, TeamIdentityRegistry.VerificationState.VERIFIED, List.of("e1"));
        assertThrows(IllegalArgumentException.class, () -> registry(
                List.of(team("team-A", TeamIdentityRegistry.EntityType.SENIOR)),
                List.of(a1, a2), List.of(evidence("e1"))));
    }
}
