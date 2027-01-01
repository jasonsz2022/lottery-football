package com.eason.worldcup.integration.oddsharvester;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VerifiedH2HIdentityRegistryTest {
    private static final LocalDate FIXTURE_DATE = LocalDate.of(2026, 1, 10);
    private static final Instant CAPTURED_AT = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant VERIFIED_AT = Instant.parse("2026-01-02T00:00:00Z");

    @Test
    void acceptsOnlyAnExactVerifiedFixtureCompetitionAndOrientedTeamChain() {
        var result = registry(validTeams(), validCompetitions(), List.of(binding("source-1", "source-1", "event-1")))
                .validate(fixture("source-1", "team:home", "team:away"), List.of());

        assertTrue(result.verified());
        assertEquals("H2H_IDENTITY_VERIFIED", result.reason());
    }

    @Test
    void rejectsProviderFixtureIdReusedByAnotherSourceFixture() {
        var result = registry(validTeams(), validCompetitions(),
                List.of(binding("source-1", "source-1", "event-1"), binding("source-2", "source-2", "event-1")))
                .validate(fixture("source-1", "team:home", "team:away"), List.of());

        assertEquals("H2H_IDENTITY_REGISTRY_PROVIDER_FIXTURE_ID_REUSED", result.reason());
    }

    @Test
    void allowsSameProviderFixtureIdInDifferentProviderNamespaces() {
        var result = registry(validTeams(), validCompetitions(),
                List.of(
                        binding("source-1", "source-1", "event-1"),
                        binding("source-2", "source-2", "OTHER_PROVIDER", "event-1")))
                .validate(fixture("source-1", "team:home", "team:away"), List.of());

        assertTrue(result.verified());
        assertEquals("H2H_IDENTITY_VERIFIED", result.reason());
    }

    @Test
    void providerNamespacesArePartOfTeamIdentityLookup() {
        var teams = List.of(
                team("OTHER", "provider-home", "team:home", VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED,
                        LocalDate.of(2000, 1, 1), null, CAPTURED_AT, VERIFIED_AT),
                team("ESPN", "provider-away", "team:away", VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED,
                        LocalDate.of(2000, 1, 1), null, CAPTURED_AT, VERIFIED_AT));
        var result = registry(teams, validCompetitions(), List.of(binding("source-1", "source-1", "event-1")))
                .validate(fixture("source-1", "team:home", "team:away"), List.of());

        assertEquals("H2H_IDENTITY_REGISTRY_HOME_TEAM_MAPPING_MISSING_OR_AMBIGUOUS", result.reason());
    }

    @Test
    void validityEndIsExclusiveAndOutOfRangeMappingsAreRejected() {
        var teams = List.of(
                team("ESPN", "provider-home", "team:home", VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED,
                        LocalDate.of(2000, 1, 1), FIXTURE_DATE, CAPTURED_AT, VERIFIED_AT),
                team("ESPN", "provider-away", "team:away", VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED,
                        LocalDate.of(2000, 1, 1), null, CAPTURED_AT, VERIFIED_AT));
        var result = registry(teams, validCompetitions(), List.of(binding("source-1", "source-1", "event-1")))
                .validate(fixture("source-1", "team:home", "team:away"), List.of());

        assertEquals("H2H_IDENTITY_REGISTRY_HOME_TEAM_MAPPING_MISSING_OR_AMBIGUOUS", result.reason());
    }

    @Test
    void rejectsMappingsWhoseEvidenceWasCapturedAfterVerification() {
        var teams = List.of(
                team("ESPN", "provider-home", "team:home", VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED,
                        LocalDate.of(2000, 1, 1), null, VERIFIED_AT.plusSeconds(60), VERIFIED_AT),
                team("ESPN", "provider-away", "team:away", VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED,
                        LocalDate.of(2000, 1, 1), null, CAPTURED_AT, VERIFIED_AT));
        var result = registry(teams, validCompetitions(), List.of(binding("source-1", "source-1", "event-1")))
                .validate(fixture("source-1", "team:home", "team:away"), List.of());

        assertEquals("H2H_IDENTITY_REGISTRY_HOME_TEAM_EVIDENCE_INCOMPLETE", result.reason());
    }

    @Test
    void rejectsCallerSuppliedReversedHomeAwayCanonicalIds() {
        var result = registry(validTeams(), validCompetitions(), List.of(binding("source-1", "source-1", "event-1")))
                .validate(fixture("source-1", "team:away", "team:home"), List.of());

        assertEquals("H2H_CANONICAL_HOME_AWAY_IDENTITY_MISMATCH", result.reason());
    }

    @Test
    void rejectsCallerSelectedCanonicalFixtureIdNotPresentInReviewedBinding() {
        var identityRegistry = registry(validTeams(), validCompetitions(), List.of(
                binding("source-current", "source-current", "event-current"),
                binding("source-historical", "fixture:reviewed-history", "event-historical")));
        var current = new HeadToHeadOpeningOddsAnalyzer.Fixture(
                "source-current", "competition", FIXTURE_DATE, "team:home", "team:away",
                null, null, Map.of());
        var forged = new TrustedH2HHistoryImporter.SourceResult(
                "source-historical", "fixture:caller-selected", "record-1", "competition",
                FIXTURE_DATE, "team:home", "team:away", 2, 1, "{}");

        var result = identityRegistry.validateSourceResult(current, "source-historical", forged);

        assertEquals("H2H_CANONICAL_FIXTURE_ID_MISMATCH", result.reason());
    }

    private static VerifiedH2HIdentityRegistry registry(
            List<VerifiedH2HIdentityRegistry.TeamMapping> teams,
            List<VerifiedH2HIdentityRegistry.CompetitionMapping> competitions,
            List<VerifiedH2HIdentityRegistry.FixtureBinding> bindings) {
        return TrustedH2HTestAccess.identityRegistry(teams, competitions, bindings);
    }

    private static List<VerifiedH2HIdentityRegistry.TeamMapping> validTeams() {
        return List.of(
                team("ESPN", "provider-home", "team:home",
                        VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED,
                        LocalDate.of(2000, 1, 1), null, CAPTURED_AT, VERIFIED_AT),
                team("ESPN", "provider-away", "team:away",
                        VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED,
                        LocalDate.of(2000, 1, 1), null, CAPTURED_AT, VERIFIED_AT));
    }

    private static VerifiedH2HIdentityRegistry.TeamMapping team(
            String provider, String providerId, String canonicalId,
            VerifiedH2HIdentityRegistry.VerificationStatus status,
            LocalDate from, LocalDate to, Instant capturedAt, Instant verifiedAt) {
        return new VerifiedH2HIdentityRegistry.TeamMapping(
                provider, providerId, canonicalId, status, "evidence:" + providerId,
                capturedAt, verifiedAt, "offline-review", from, to);
    }

    private static List<VerifiedH2HIdentityRegistry.CompetitionMapping> validCompetitions() {
        return List.of(new VerifiedH2HIdentityRegistry.CompetitionMapping(
                "ESPN", "provider-competition", "competition",
                VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED,
                "evidence:competition", CAPTURED_AT, VERIFIED_AT, "offline-review",
                LocalDate.of(2000, 1, 1), null));
    }

    private static VerifiedH2HIdentityRegistry.FixtureBinding binding(
            String sourceFixtureId, String canonicalFixtureId, String providerFixtureId) {
        return new VerifiedH2HIdentityRegistry.FixtureBinding(
                sourceFixtureId, canonicalFixtureId, "ESPN", providerFixtureId, "provider-competition",
                "provider-home", "provider-away", FIXTURE_DATE,
                VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED,
                "evidence:" + providerFixtureId, CAPTURED_AT, VERIFIED_AT, "offline-review");
    }
    private static VerifiedH2HIdentityRegistry.FixtureBinding binding(
            String sourceFixtureId, String canonicalFixtureId,
            String provider, String providerFixtureId) {
        return new VerifiedH2HIdentityRegistry.FixtureBinding(
                sourceFixtureId, canonicalFixtureId, provider, providerFixtureId,
                "provider-competition", "provider-home", "provider-away", FIXTURE_DATE,
                VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED,
                "evidence:" + providerFixtureId, CAPTURED_AT, VERIFIED_AT, "offline-review");
    }
    private static HeadToHeadOpeningOddsAnalyzer.Fixture fixture(
            String fixtureId, String homeTeamId, String awayTeamId) {
        return new HeadToHeadOpeningOddsAnalyzer.Fixture(
                fixtureId, "competition", FIXTURE_DATE, homeTeamId, awayTeamId,
                null, null, Map.of());
    }
}
