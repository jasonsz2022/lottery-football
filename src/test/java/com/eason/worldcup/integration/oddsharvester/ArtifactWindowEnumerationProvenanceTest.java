package com.eason.worldcup.integration.oddsharvester;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class ArtifactWindowEnumerationProvenanceTest {
    private static final LocalDate CURRENT_DATE = LocalDate.of(2026, 12, 20);
    private static final LocalDate HISTORY_DATE = LocalDate.of(2025, 12, 20);
    private static final String COMPETITION = "competition:test";
    private static final String HOME = "team:home";
    private static final String AWAY = "team:away";
    private static final String FIXTURE = "fixture:current";
    private static final String HISTORY = "fixture:history";
    private static final Instant VERIFIED_AT = Instant.parse("2026-12-20T12:00:00Z");
    private static final String SHA256 = "a".repeat(64);

    @Test
    void artifactManifestValidatesWithoutInventingPageCounts() {
        var provenance = new ArtifactWindowEnumerationProvenance(
                FootballDataUkH2HArtifactAdapter.SOURCE_ID, "football-data-csv-v1",
                "football-data-uk-season-division-inventory-v1", scope(),
                7, 1, true, SHA256, VERIFIED_AT.minusSeconds(30), VERIFIED_AT);
        var result = new VerifiedH2HHistoryEvidence.FixtureResultEvidence(
                HISTORY, COMPETITION, HISTORY_DATE, HOME, AWAY, 1, 0,
                FootballDataUkH2HArtifactAdapter.SOURCE_ID, "source-record-1", SHA256,
                VerifiedH2HHistoryEvidence.VerificationStatus.VERIFIED, "reviewer", VERIFIED_AT);
        var manifest = new VerifiedH2HHistoryEvidence.WindowManifest(
                FIXTURE, COMPETITION, HOME, AWAY, CURRENT_DATE.minusMonths(24), CURRENT_DATE,
                List.of(HISTORY), List.of(HISTORY), SHA256,
                VerifiedH2HHistoryEvidence.VerificationStatus.VERIFIED, "reviewer", VERIFIED_AT,
                null, provenance);
        var store = store(manifest, result);
        var current = new HeadToHeadOpeningOddsAnalyzer.Fixture(
                FIXTURE, COMPETITION, CURRENT_DATE, HOME, AWAY, null, null, Map.of());
        var history = new HeadToHeadOpeningOddsAnalyzer.Fixture(
                HISTORY, COMPETITION, HISTORY_DATE, HOME, AWAY, null, null, Map.of());

        var validation = new VerifiedH2HHistoryEvidence(store).validate(current, List.of(history));

        assertTrue(validation.valid(), validation.reason());
        assertEquals(1, validation.history().size());
        assertEquals(1, validation.history().get(0).homeScore());
        assertEquals(0, validation.history().get(0).awayScore());
    }

    @Test
    void rejectsManifestThatClaimsBothPageAndArtifactEnumeration() {
        var artifact = new ArtifactWindowEnumerationProvenance(
                FootballDataUkH2HArtifactAdapter.SOURCE_ID, "v1", "artifact-enumerator-v1",
                scope(), 1, 1, true, SHA256, VERIFIED_AT, VERIFIED_AT);
        var page = new VerifiedH2HHistoryEvidence.WindowEnumerationProvenance(
                "some-source", "v1", "page-enumerator-v1", scope(),
                1, 1, true, SHA256, VERIFIED_AT, VERIFIED_AT);
        var manifest = new VerifiedH2HHistoryEvidence.WindowManifest(
                FIXTURE, COMPETITION, HOME, AWAY, CURRENT_DATE.minusMonths(24), CURRENT_DATE,
                List.of(HISTORY), List.of(HISTORY), SHA256,
                VerifiedH2HHistoryEvidence.VerificationStatus.VERIFIED, "reviewer", VERIFIED_AT,
                page, artifact);
        var result = new VerifiedH2HHistoryEvidence.FixtureResultEvidence(
                HISTORY, COMPETITION, HISTORY_DATE, HOME, AWAY, 1, 0,
                FootballDataUkH2HArtifactAdapter.SOURCE_ID, "source-record-1", SHA256,
                VerifiedH2HHistoryEvidence.VerificationStatus.VERIFIED, "reviewer", VERIFIED_AT);
        var current = new HeadToHeadOpeningOddsAnalyzer.Fixture(
                FIXTURE, COMPETITION, CURRENT_DATE, HOME, AWAY, null, null, Map.of());
        var history = new HeadToHeadOpeningOddsAnalyzer.Fixture(
                HISTORY, COMPETITION, HISTORY_DATE, HOME, AWAY, null, null, Map.of());

        var validation = new VerifiedH2HHistoryEvidence(store(manifest, result))
                .validate(current, List.of(history));

        assertFalse(validation.valid());
        assertEquals("H2H_WINDOW_ENUMERATION_PROVENANCE_INVALID", validation.reason());
    }

    @Test
    void rejectsIncompleteArtifactInventoryCoverage() {
        assertEquals("ARTIFACT_ENUMERATION_INVENTORY_INCOMPLETE",
                assertThrows(IllegalArgumentException.class, () -> new ArtifactWindowEnumerationProvenance(
                        FootballDataUkH2HArtifactAdapter.SOURCE_ID, "v1", "artifact-enumerator-v1",
                        scope(), 1, 0, false, SHA256, VERIFIED_AT, VERIFIED_AT)).getMessage());
    }

    private static VerifiedH2HHistoryEvidence.EvidenceStore store(
            VerifiedH2HHistoryEvidence.WindowManifest manifest,
            VerifiedH2HHistoryEvidence.FixtureResultEvidence result) {
        return new VerifiedH2HHistoryEvidence.EvidenceStore() {
            @Override
            public Optional<VerifiedH2HHistoryEvidence.WindowManifest> findWindowManifest(
                    String fixtureId, String competitionId, String homeTeamId, String awayTeamId,
                    LocalDate from, LocalDate to) {
                return Optional.of(manifest);
            }

            @Override
            public Optional<VerifiedH2HHistoryEvidence.FixtureResultEvidence> findFixtureResult(String fixtureId) {
                return HISTORY.equals(fixtureId) ? Optional.of(result) : Optional.empty();
            }
        };
    }

    private static String scope() {
        return "competition=" + COMPETITION + "\n"
                + "home=" + HOME + "\n"
                + "away=" + AWAY + "\n"
                + "fromInclusive=" + CURRENT_DATE.minusMonths(24) + "\n"
                + "toExclusive=" + CURRENT_DATE;
    }
}
