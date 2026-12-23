package com.eason.worldcup.integration.oddsharvester;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class VerifiedH2HHistoryEvidenceTest {
    private static final String HASH = "a".repeat(64);
    private static final LocalDate CURRENT_DATE = LocalDate.of(2026, 12, 23);
    private static final HeadToHeadOpeningOddsAnalyzer.Fixture CURRENT = new HeadToHeadOpeningOddsAnalyzer.Fixture(
            "current", "league", CURRENT_DATE, "team-a", "team-b", null, null, Map.of());

    private VerifiedH2HHistoryEvidence.FixtureResultEvidence evidence(
            String id, LocalDate date, int home, int away) {
        return new VerifiedH2HHistoryEvidence.FixtureResultEvidence(
                id, "league", date, "team-a", "team-b", home, away,
                "trusted-results-feed", "record-" + id, HASH,
                VerifiedH2HHistoryEvidence.VerificationStatus.VERIFIED,
                "curator", Instant.parse("2026-12-01T00:00:00Z"));
    }

    private VerifiedH2HHistoryEvidence.WindowManifest manifest(List<String> expected, List<String> observed) {
        return new VerifiedH2HHistoryEvidence.WindowManifest(
                "current", "league", "team-a", "team-b",
                CURRENT_DATE.minusMonths(24), CURRENT_DATE,
                expected, observed, HASH, VerifiedH2HHistoryEvidence.VerificationStatus.VERIFIED,
                "window-auditor", Instant.parse("2026-12-01T00:00:00Z"),
                new VerifiedH2HHistoryEvidence.WindowEnumerationProvenance(
                        "trusted-results-feed", "provider-api-v3", "h2h-enumerator-v1",
                        "competition=league\\n"
                                + "home=team-a\\n"
                                + "away=team-b\\nfromInclusive=" + CURRENT_DATE.minusMonths(24)
                                + "\\ntoExclusive=" + CURRENT_DATE,
                        1, expected == null ? 0 : expected.size(), true, HASH,
                        Instant.parse("2026-12-01T00:00:00Z"),
                        Instant.parse("2026-12-01T00:01:00Z")));
    }

    private VerifiedH2HHistoryEvidence verifier(
            VerifiedH2HHistoryEvidence.WindowManifest manifest,
            Map<String, VerifiedH2HHistoryEvidence.FixtureResultEvidence> evidence) {
        return new VerifiedH2HHistoryEvidence(new VerifiedH2HHistoryEvidence.EvidenceStore() {
            @Override public Optional<VerifiedH2HHistoryEvidence.WindowManifest> findWindowManifest(
                    String fixture, String competition, String home, String away, LocalDate from, LocalDate to) {
                assertEquals(CURRENT_DATE.minusMonths(24), from);
                assertEquals(CURRENT_DATE, to);
                return Optional.ofNullable(manifest);
            }
            @Override public Optional<VerifiedH2HHistoryEvidence.FixtureResultEvidence> findFixtureResult(String id) {
                return Optional.ofNullable(evidence.get(id));
            }
        });
    }

    @Test void verifiedEvidenceReplacesCallerSuppliedScores() {
        var trusted = evidence("h1", CURRENT_DATE.minusMonths(4), 1, 0);
        var supplied = new HeadToHeadOpeningOddsAnalyzer.Fixture(
                "h1", "league", trusted.date(), "team-a", "team-b", 9, 9, Map.of());
        var result = verifier(manifest(List.of("h1"), List.of("h1")), Map.of("h1", trusted))
                .validate(CURRENT, List.of(supplied));
        assertTrue(result.valid(), result.reason());
        assertEquals(1, result.history().get(0).homeScore());
        assertEquals(0, result.history().get(0).awayScore());
    }

    @Test void missingManifestFailsClosed() {
        var result = verifier(null, Map.of()).validate(CURRENT, List.of());
        assertFalse(result.valid());
        assertEquals("H2H_WINDOW_MANIFEST_MISSING", result.reason());
    }

    @Test void omittedHistoricalFixtureFailsClosed() {
        var result = verifier(manifest(List.of("h1", "h2"), List.of("h1")),
                Map.of("h1", evidence("h1", CURRENT_DATE.minusMonths(4), 1, 0)))
                .validate(CURRENT, List.of(new HeadToHeadOpeningOddsAnalyzer.Fixture(
                        "h1", "league", CURRENT_DATE.minusMonths(4), "team-a", "team-b", 1, 0, Map.of())));
        assertFalse(result.valid());
        assertEquals("H2H_WINDOW_FIXTURE_SET_INCOMPLETE_OR_AMBIGUOUS", result.reason());
    }

    @Test void callerCannotOmitFixtureFromVerifiedManifest() {
        var result = verifier(manifest(List.of("h1", "h2"), List.of("h1", "h2")),
                Map.of("h1", evidence("h1", CURRENT_DATE.minusMonths(4), 1, 0),
                       "h2", evidence("h2", CURRENT_DATE.minusMonths(8), 0, 0)))
                .validate(CURRENT, List.of(new HeadToHeadOpeningOddsAnalyzer.Fixture(
                        "h1", "league", CURRENT_DATE.minusMonths(4), "team-a", "team-b", 1, 0, Map.of())));
        assertFalse(result.valid());
        assertEquals("H2H_CALLER_HISTORY_DOES_NOT_MATCH_VERIFIED_WINDOW_SET", result.reason());
    }

    @Test void pendingOrUnattributedScoreEvidenceFailsClosed() {
        var pending = new VerifiedH2HHistoryEvidence.FixtureResultEvidence(
                "h1", "league", CURRENT_DATE.minusMonths(4), "team-a", "team-b", 1, 0,
                "feed", "record-h1", HASH, VerifiedH2HHistoryEvidence.VerificationStatus.PENDING,
                "", null);
        var result = verifier(manifest(List.of("h1"), List.of("h1")), Map.of("h1", pending))
                .validate(CURRENT, List.of(new HeadToHeadOpeningOddsAnalyzer.Fixture(
                        "h1", "league", pending.date(), "team-a", "team-b", 1, 0, Map.of())));
        assertFalse(result.valid());
        assertEquals("H2H_RESULT_EVIDENCE_NOT_TRUSTED", result.reason());
    }

    @Test void identityOrientedScoreEvidenceMustMatchSuppliedFixture() {
        var trusted = new VerifiedH2HHistoryEvidence.FixtureResultEvidence(
                "h1", "league", CURRENT_DATE.minusMonths(4), "team-b", "team-a", 0, 1,
                "feed", "record-h1", HASH, VerifiedH2HHistoryEvidence.VerificationStatus.VERIFIED,
                "curator", Instant.parse("2026-12-01T00:00:00Z"));
        var supplied = new HeadToHeadOpeningOddsAnalyzer.Fixture(
                "h1", "league", trusted.date(), "team-a", "team-b", 1, 0, Map.of());
        var result = verifier(manifest(List.of("h1"), List.of("h1")), Map.of("h1", trusted))
                .validate(CURRENT, List.of(supplied));
        assertFalse(result.valid());
        assertEquals("H2H_CALLER_FIXTURE_IDENTITY_CONFLICTS_WITH_EVIDENCE", result.reason());
    }

    @Test void fixtureOutsideRollingWindowFailsClosed() {
        var old = evidence("h1", CURRENT_DATE.minusMonths(24).minusDays(1), 1, 0);
        var result = verifier(manifest(List.of("h1"), List.of("h1")), Map.of("h1", old))
                .validate(CURRENT, List.of(new HeadToHeadOpeningOddsAnalyzer.Fixture(
                        "h1", "league", old.date(), "team-a", "team-b", 1, 0, Map.of())));
        assertFalse(result.valid());
        assertEquals("H2H_RESULT_EVIDENCE_FIXTURE_SCOPE_MISMATCH", result.reason());
    }

    @Test void attestedEmptyWindowIsValidAndClassifiesAsNoMatchingHistory() {
        var result = verifier(manifest(List.of(), List.of()), Map.of()).validate(CURRENT, List.of());
        assertTrue(result.valid(), result.reason());
        assertTrue(result.history().isEmpty());
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.NO_MATCHING_HEAD_TO_HEAD,
                new HeadToHeadOpeningOddsAnalyzer().analyze(CURRENT, result.history()).status());
    }

    @Test void nullIdsInManifestAreRejectedWithoutConstructorFailure() {
        var malformed = manifest(java.util.Arrays.asList("h1", null),
                java.util.Arrays.asList("h1", null));
        var result = verifier(malformed, Map.of()).validate(CURRENT, List.of());
        assertFalse(result.valid());
        assertEquals("H2H_WINDOW_FIXTURE_SET_INCOMPLETE_OR_AMBIGUOUS", result.reason());
    }

    @Test void nullManifestSetsAreNotTreatedAsAttestedEmptySets() {
        var missingExpected = new VerifiedH2HHistoryEvidence.WindowManifest(
                "current", "league", "team-a", "team-b",
                CURRENT_DATE.minusMonths(24), CURRENT_DATE, null, List.of(), HASH,
                VerifiedH2HHistoryEvidence.VerificationStatus.VERIFIED,
                "window-auditor", Instant.parse("2026-12-01T00:00:00Z"));
        var expectedResult = verifier(missingExpected, Map.of()).validate(CURRENT, List.of());
        assertFalse(expectedResult.valid());
        assertEquals("H2H_WINDOW_FIXTURE_SET_INCOMPLETE_OR_AMBIGUOUS", expectedResult.reason());

        var missingObserved = new VerifiedH2HHistoryEvidence.WindowManifest(
                "current", "league", "team-a", "team-b",
                CURRENT_DATE.minusMonths(24), CURRENT_DATE, List.of(), null, HASH,
                VerifiedH2HHistoryEvidence.VerificationStatus.VERIFIED,
                "window-auditor", Instant.parse("2026-12-01T00:00:00Z"));
        var observedResult = verifier(missingObserved, Map.of()).validate(CURRENT, List.of());
        assertFalse(observedResult.valid());
        assertEquals("H2H_WINDOW_FIXTURE_SET_INCOMPLETE_OR_AMBIGUOUS", observedResult.reason());
    }

    @Test void duplicateAndBlankManifestIdsFailClosed() {
        var duplicate = verifier(manifest(List.of("h1", "h1"), List.of("h1", "h1")), Map.of())
                .validate(CURRENT, List.of());
        assertFalse(duplicate.valid());
        assertEquals("H2H_WINDOW_FIXTURE_SET_INCOMPLETE_OR_AMBIGUOUS", duplicate.reason());

        var blank = verifier(manifest(List.of(" "), List.of(" ")), Map.of()).validate(CURRENT, List.of());
        assertFalse(blank.valid());
        assertEquals("H2H_WINDOW_FIXTURE_SET_INCOMPLETE_OR_AMBIGUOUS", blank.reason());
    }

    @Test void manifestScopeMismatchFailsClosed() {
        var wrongScope = new VerifiedH2HHistoryEvidence.WindowManifest(
                "other-current", "league", "team-a", "team-b",
                CURRENT_DATE.minusMonths(24), CURRENT_DATE, List.of(), List.of(), HASH,
                VerifiedH2HHistoryEvidence.VerificationStatus.VERIFIED,
                "window-auditor", Instant.parse("2026-12-01T00:00:00Z"));
        var result = verifier(wrongScope, Map.of()).validate(CURRENT, List.of());
        assertFalse(result.valid());
        assertEquals("H2H_WINDOW_MANIFEST_SCOPE_MISMATCH", result.reason());
    }

    @Test void manifestCompetitionTeamsAndWindowBoundsMustMatchExactly() {
        var wrongCompetition = new VerifiedH2HHistoryEvidence.WindowManifest(
                "current", "other-league", "team-a", "team-b",
                CURRENT_DATE.minusMonths(24), CURRENT_DATE, List.of(), List.of(), HASH,
                VerifiedH2HHistoryEvidence.VerificationStatus.VERIFIED,
                "window-auditor", Instant.parse("2026-12-01T00:00:00Z"));
        var wrongHome = new VerifiedH2HHistoryEvidence.WindowManifest(
                "current", "league", "other-team", "team-b",
                CURRENT_DATE.minusMonths(24), CURRENT_DATE, List.of(), List.of(), HASH,
                VerifiedH2HHistoryEvidence.VerificationStatus.VERIFIED,
                "window-auditor", Instant.parse("2026-12-01T00:00:00Z"));
        var wrongAway = new VerifiedH2HHistoryEvidence.WindowManifest(
                "current", "league", "team-a", "other-team",
                CURRENT_DATE.minusMonths(24), CURRENT_DATE, List.of(), List.of(), HASH,
                VerifiedH2HHistoryEvidence.VerificationStatus.VERIFIED,
                "window-auditor", Instant.parse("2026-12-01T00:00:00Z"));
        var wrongStart = new VerifiedH2HHistoryEvidence.WindowManifest(
                "current", "league", "team-a", "team-b",
                CURRENT_DATE.minusMonths(24).plusDays(1), CURRENT_DATE, List.of(), List.of(), HASH,
                VerifiedH2HHistoryEvidence.VerificationStatus.VERIFIED,
                "window-auditor", Instant.parse("2026-12-01T00:00:00Z"));
        var wrongEnd = new VerifiedH2HHistoryEvidence.WindowManifest(
                "current", "league", "team-a", "team-b",
                CURRENT_DATE.minusMonths(24), CURRENT_DATE.minusDays(1), List.of(), List.of(), HASH,
                VerifiedH2HHistoryEvidence.VerificationStatus.VERIFIED,
                "window-auditor", Instant.parse("2026-12-01T00:00:00Z"));

        for (var invalid : List.of(wrongCompetition, wrongHome, wrongAway, wrongStart, wrongEnd)) {
            var result = verifier(invalid, Map.of()).validate(CURRENT, List.of());
            assertFalse(result.valid());
            assertEquals("H2H_WINDOW_MANIFEST_SCOPE_MISMATCH", result.reason());
        }
    }

    @Test void missingAndMismatchedResultEvidenceFailClosed() {
        var missing = verifier(manifest(List.of("h1"), List.of("h1")), Map.of())
                .validate(CURRENT, List.of(new HeadToHeadOpeningOddsAnalyzer.Fixture(
                        "h1", "league", CURRENT_DATE.minusMonths(4), "team-a", "team-b", 1, 0, Map.of())));
        assertFalse(missing.valid());
        assertEquals("H2H_RESULT_EVIDENCE_MISSING", missing.reason());

        var wrongFixture = new VerifiedH2HHistoryEvidence.FixtureResultEvidence(
                "different-id", "league", CURRENT_DATE.minusMonths(4), "team-a", "team-b", 1, 0,
                "feed", "record-h1", HASH, VerifiedH2HHistoryEvidence.VerificationStatus.VERIFIED,
                "curator", Instant.parse("2026-12-01T00:00:00Z"));
        var wrongCompetition = new VerifiedH2HHistoryEvidence.FixtureResultEvidence(
                "h1", "other-league", CURRENT_DATE.minusMonths(4), "team-a", "team-b", 1, 0,
                "feed", "record-h1", HASH, VerifiedH2HHistoryEvidence.VerificationStatus.VERIFIED,
                "curator", Instant.parse("2026-12-01T00:00:00Z"));
        var wrongPair = new VerifiedH2HHistoryEvidence.FixtureResultEvidence(
                "h1", "league", CURRENT_DATE.minusMonths(4), "team-a", "other-team", 1, 0,
                "feed", "record-h1", HASH, VerifiedH2HHistoryEvidence.VerificationStatus.VERIFIED,
                "curator", Instant.parse("2026-12-01T00:00:00Z"));
        for (var invalid : List.of(wrongFixture, wrongCompetition, wrongPair)) {
            var result = verifier(manifest(List.of("h1"), List.of("h1")), Map.of("h1", invalid))
                    .validate(CURRENT, List.of(new HeadToHeadOpeningOddsAnalyzer.Fixture(
                            "h1", "league", invalid.date(), "team-a", "team-b", 1, 0, Map.of())));
            assertFalse(result.valid());
            assertEquals("H2H_RESULT_EVIDENCE_FIXTURE_SCOPE_MISMATCH", result.reason());
        }
    }

    @Test void nullAndDuplicateCallerHistoryFailClosed() {
        var validEvidence = evidence("h1", CURRENT_DATE.minusMonths(4), 1, 0);
        var validManifest = manifest(List.of("h1"), List.of("h1"));
        var nullHistory = verifier(validManifest, Map.of("h1", validEvidence)).validate(CURRENT, null);
        assertFalse(nullHistory.valid());
        assertEquals("H2H_HISTORY_NOT_SUPPLIED", nullHistory.reason());

        var duplicate = new HeadToHeadOpeningOddsAnalyzer.Fixture(
                "h1", "league", validEvidence.date(), "team-a", "team-b", 1, 0, Map.of());
        var duplicateHistory = verifier(validManifest, Map.of("h1", validEvidence))
                .validate(CURRENT, List.of(duplicate, duplicate));
        assertFalse(duplicateHistory.valid());
        assertEquals("H2H_CALLER_HISTORY_HAS_NULL_OR_DUPLICATE_FIXTURE", duplicateHistory.reason());
    }

    @Test void malformedResultDigestAndNegativeScoresFailClosed() {
        var malformedDigest = new VerifiedH2HHistoryEvidence.FixtureResultEvidence(
                "h1", "league", CURRENT_DATE.minusMonths(4), "team-a", "team-b", 1, 0,
                "feed", "record-h1", "not-a-sha256",
                VerifiedH2HHistoryEvidence.VerificationStatus.VERIFIED,
                "curator", Instant.parse("2026-12-01T00:00:00Z"));
        var badDigest = verifier(manifest(List.of("h1"), List.of("h1")), Map.of("h1", malformedDigest))
                .validate(CURRENT, List.of(new HeadToHeadOpeningOddsAnalyzer.Fixture(
                        "h1", "league", malformedDigest.date(), "team-a", "team-b", 1, 0, Map.of())));
        assertFalse(badDigest.valid());
        assertEquals("H2H_RESULT_EVIDENCE_NOT_TRUSTED", badDigest.reason());

        var negativeScore = evidence("h1", CURRENT_DATE.minusMonths(4), -1, 0);
        var badScore = verifier(manifest(List.of("h1"), List.of("h1")), Map.of("h1", negativeScore))
                .validate(CURRENT, List.of(new HeadToHeadOpeningOddsAnalyzer.Fixture(
                        "h1", "league", negativeScore.date(), "team-a", "team-b", 1, 0, Map.of())));
        assertFalse(badScore.valid());
        assertEquals("H2H_RESULT_EVIDENCE_NOT_TRUSTED", badScore.reason());
    }

    @Test void evidenceStoreExceptionsAndNullOptionalsFailClosed() {
        var manifestFailure = new VerifiedH2HHistoryEvidence(new VerifiedH2HHistoryEvidence.EvidenceStore() {
            @Override public Optional<VerifiedH2HHistoryEvidence.WindowManifest> findWindowManifest(
                    String fixture, String competition, String home, String away, LocalDate from, LocalDate to) {
                throw new IllegalStateException("store unavailable");
            }
            @Override public Optional<VerifiedH2HHistoryEvidence.FixtureResultEvidence> findFixtureResult(String id) {
                return Optional.empty();
            }
        }).validate(CURRENT, List.of());
        assertFalse(manifestFailure.valid());
        assertEquals("H2H_EVIDENCE_STORE_UNAVAILABLE", manifestFailure.reason());

        var nullManifest = new VerifiedH2HHistoryEvidence(new VerifiedH2HHistoryEvidence.EvidenceStore() {
            @Override public Optional<VerifiedH2HHistoryEvidence.WindowManifest> findWindowManifest(
                    String fixture, String competition, String home, String away, LocalDate from, LocalDate to) {
                return null;
            }
            @Override public Optional<VerifiedH2HHistoryEvidence.FixtureResultEvidence> findFixtureResult(String id) {
                return Optional.empty();
            }
        }).validate(CURRENT, List.of());
        assertFalse(nullManifest.valid());
        assertEquals("H2H_EVIDENCE_STORE_UNAVAILABLE", nullManifest.reason());

        var fixtureFailure = new VerifiedH2HHistoryEvidence(new VerifiedH2HHistoryEvidence.EvidenceStore() {
            @Override public Optional<VerifiedH2HHistoryEvidence.WindowManifest> findWindowManifest(
                    String fixture, String competition, String home, String away, LocalDate from, LocalDate to) {
                return Optional.of(manifest(List.of("h1"), List.of("h1")));
            }
            @Override public Optional<VerifiedH2HHistoryEvidence.FixtureResultEvidence> findFixtureResult(String id) {
                throw new IllegalStateException("result store unavailable");
            }
        }).validate(CURRENT, List.of(new HeadToHeadOpeningOddsAnalyzer.Fixture(
                "h1", "league", CURRENT_DATE.minusMonths(4), "team-a", "team-b", 1, 0, Map.of())));
        assertFalse(fixtureFailure.valid());
        assertEquals("H2H_EVIDENCE_STORE_UNAVAILABLE", fixtureFailure.reason());

        var nullFixture = new VerifiedH2HHistoryEvidence(new VerifiedH2HHistoryEvidence.EvidenceStore() {
            @Override public Optional<VerifiedH2HHistoryEvidence.WindowManifest> findWindowManifest(
                    String fixture, String competition, String home, String away, LocalDate from, LocalDate to) {
                return Optional.of(manifest(List.of("h1"), List.of("h1")));
            }
            @Override public Optional<VerifiedH2HHistoryEvidence.FixtureResultEvidence> findFixtureResult(String id) {
                return null;
            }
        }).validate(CURRENT, List.of(new HeadToHeadOpeningOddsAnalyzer.Fixture(
                "h1", "league", CURRENT_DATE.minusMonths(4), "team-a", "team-b", 1, 0, Map.of())));
        assertFalse(nullFixture.valid());
        assertEquals("H2H_EVIDENCE_STORE_UNAVAILABLE", nullFixture.reason());
    }

    @Test void defaultStoreDoesNotTrustCallerProvidedScoresOrHistory() {
        var result = new VerifiedH2HHistoryEvidence(new FailClosedH2HHistoryEvidenceStore())
                .validate(CURRENT, List.of());
        assertFalse(result.valid());
        assertEquals("H2H_WINDOW_MANIFEST_MISSING", result.reason());
    }
    @Test void enumerationProvenanceMustProveScopePaginationAndCount() {
        var good = manifest(List.of(), List.of());
        var p = good.enumerationProvenance();
        var missingTerminalPage = new VerifiedH2HHistoryEvidence.WindowManifest(
                good.currentFixtureId(), good.competitionId(), good.homeTeamId(), good.awayTeamId(),
                good.windowStartInclusive(), good.windowEndExclusive(), good.expectedFixtureIds(),
                good.observedFixtureIds(), good.sourceSnapshotSha256(), good.status(), good.attestedBy(),
                good.attestedAt(), new VerifiedH2HHistoryEvidence.WindowEnumerationProvenance(
                        p.sourceId(), p.sourceVersion(), p.enumeratorVersion(), p.queryScope(),
                        2, 0, false, HASH, p.enumerationStartedAt(), p.enumerationCompletedAt()));
        var result = verifier(missingTerminalPage, Map.of()).validate(CURRENT, List.of());
        assertFalse(result.valid());
        assertEquals("H2H_WINDOW_ENUMERATION_PROVENANCE_INVALID", result.reason());

        var wrongScope = new VerifiedH2HHistoryEvidence.WindowManifest(
                good.currentFixtureId(), good.competitionId(), good.homeTeamId(), good.awayTeamId(),
                good.windowStartInclusive(), good.windowEndExclusive(), good.expectedFixtureIds(),
                good.observedFixtureIds(), good.sourceSnapshotSha256(), good.status(), good.attestedBy(),
                good.attestedAt(), new VerifiedH2HHistoryEvidence.WindowEnumerationProvenance(
                        p.sourceId(), p.sourceVersion(), p.enumeratorVersion(), "competition=other",
                        1, 0, true, HASH, p.enumerationStartedAt(), p.enumerationCompletedAt()));
        var scopeResult = verifier(wrongScope, Map.of()).validate(CURRENT, List.of());
        assertFalse(scopeResult.valid());
        assertEquals("H2H_WINDOW_ENUMERATION_PROVENANCE_INVALID", scopeResult.reason());

        var missing = new VerifiedH2HHistoryEvidence.WindowManifest(
                good.currentFixtureId(), good.competitionId(), good.homeTeamId(), good.awayTeamId(),
                good.windowStartInclusive(), good.windowEndExclusive(), good.expectedFixtureIds(),
                good.observedFixtureIds(), good.sourceSnapshotSha256(), good.status(), good.attestedBy(),
                good.attestedAt());
        var missingResult = verifier(missing, Map.of()).validate(CURRENT, List.of());
        assertFalse(missingResult.valid());
        assertEquals("H2H_WINDOW_ENUMERATION_PROVENANCE_INVALID", missingResult.reason());
    }

}
