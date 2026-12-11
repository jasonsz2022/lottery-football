package com.eason.worldcup.model.european;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static com.eason.worldcup.model.european.EuropeanOddsSourceEligibility.Decision.*;
import static com.eason.worldcup.model.european.EuropeanOddsSourceEligibility.Direction.*;
import static org.junit.jupiter.api.Assertions.*;

class EuropeanOddsSourceEligibilityTest {

    private static EuropeanOddsSourceEligibility.BookmakerEvidence usable(
            String id, String time, boolean qualified, EuropeanOddsSourceEligibility.Direction direction,
            boolean similarity) {
        return new EuropeanOddsSourceEligibility.BookmakerEvidence(id, true, null, qualified, direction,
                Instant.parse(time), similarity);
    }

    private static EuropeanOddsSourceEligibility.BookmakerEvidence historicalOnly(String id, boolean similarity) {
        return new EuropeanOddsSourceEligibility.BookmakerEvidence(id, true, null, false, null, null, similarity);
    }

    private static EuropeanOddsSourceEligibility.BookmakerEvidence skipped(String id, String reason) {
        return new EuropeanOddsSourceEligibility.BookmakerEvidence(id, false, reason, false, null, null, false);
    }

    @Test
    void principleOneSkipsOneMissingSourceAndContinuesWithThree() {
        var result = EuropeanOddsSourceEligibility.evaluateMovementAndDirection(List.of(
                usable("a", "2026-12-10T10:00:00Z", true, HOME, true),
                usable("b", "2026-12-10T10:01:00Z", true, HOME, true),
                usable("c", "2026-12-10T10:02:00Z", false, HOME, true),
                skipped("d", "missing_history")));

        assertEquals(CONTINUE, result.decision());
        assertEquals(3, result.includedBookmakers().size());
        assertEquals("missing_history", result.skippedBookmakers().get("d"));
        assertEquals(2, result.qualificationPassCount());
        assertEquals(3, result.directionAgreementCount());
    }

    @Test
    void principleOneRejectsWhenOnlyTwoSourcesRemain() {
        var result = EuropeanOddsSourceEligibility.evaluateMovementAndDirection(List.of(
                usable("a", "2026-12-10T10:00:00Z", true, HOME, true),
                usable("b", "2026-12-10T10:01:00Z", true, HOME, true),
                skipped("c", "missing_opening"),
                skipped("d", "missing_history")));

        assertEquals(NO_RECOMMENDATION_INSUFFICIENT_BOOKMAKERS, result.decision());
    }

    @Test
    void principleOneRequiresThreeVotesAndTwoQualificationPasses() {
        var insufficientVotes = EuropeanOddsSourceEligibility.evaluateMovementAndDirection(List.of(
                usable("a", "2026-12-10T10:00:00Z", true, HOME, true),
                usable("b", "2026-12-10T10:01:00Z", true, HOME, true),
                usable("c", "2026-12-10T10:02:00Z", false, DRAW, true),
                usable("d", "2026-12-10T10:03:00Z", false, DRAW, true)));
        assertEquals(NO_RECOMMENDATION_DIRECTION_NOT_MET, insufficientVotes.decision());

        var insufficientQualification = EuropeanOddsSourceEligibility.evaluateMovementAndDirection(List.of(
                usable("a", "2026-12-10T10:00:00Z", true, HOME, true),
                usable("b", "2026-12-10T10:01:00Z", false, HOME, true),
                usable("c", "2026-12-10T10:02:00Z", false, HOME, true),
                skipped("d", "missing_history")));
        assertEquals(NO_RECOMMENDATION_QUALIFICATION_NOT_MET, insufficientQualification.decision());
    }

    @Test
    void principleOneRejectsWhenEarliestTwoDisagree() {
        var result = EuropeanOddsSourceEligibility.evaluateMovementAndDirection(List.of(
                usable("a", "2026-12-10T10:00:00Z", true, HOME, true),
                usable("b", "2026-12-10T10:01:00Z", true, AWAY, true),
                usable("c", "2026-12-10T10:02:00Z", false, HOME, true),
                usable("d", "2026-12-10T10:03:00Z", false, HOME, true)));

        assertEquals(NO_RECOMMENDATION_EARLIEST_TWO_DISAGREE, result.decision());
        assertEquals(List.of("a", "b"), result.earliestTwoBookmakers());
    }

    @Test
    void principleTwoAllowsOneMissingSourceWhenOtherThreePass() {
        var result = EuropeanOddsSourceEligibility.evaluateHistoricalHeadToHead(List.of(
                historicalOnly("a", true),
                historicalOnly("b", true),
                historicalOnly("c", true),
                skipped("d", "missing_historical_opening")));

        assertEquals(CONTINUE, result.decision());
        assertEquals(3, result.historicalSimilarityPassCount());
        assertEquals("missing_historical_opening", result.skippedBookmakers().get("d"));
    }

    @Test
    void principleTwoRejectsWhenOnlyTwoSourcesRemain() {
        var result = EuropeanOddsSourceEligibility.evaluateHistoricalHeadToHead(List.of(
                historicalOnly("a", true),
                historicalOnly("b", true),
                skipped("c", "missing_history"),
                skipped("d", "missing_opening")));

        assertEquals(NO_RECOMMENDATION_INSUFFICIENT_BOOKMAKERS, result.decision());
    }

    @Test
    void principleTwoRejectsWhenFewerThanThreePassSimilarity() {
        var result = EuropeanOddsSourceEligibility.evaluateHistoricalHeadToHead(List.of(
                historicalOnly("a", true),
                historicalOnly("b", true),
                historicalOnly("c", false),
                skipped("d", "missing_historical_opening")));

        assertEquals(NO_RECOMMENDATION_HISTORICAL_SIMILARITY_NOT_MET, result.decision());
    }

    @Test
    void missingSourceIsNotCountedAsSuspensionOrAValidVote() {
        var result = EuropeanOddsSourceEligibility.evaluateMovementAndDirection(List.of(
                usable("a", "2026-12-10T10:00:00Z", true, HOME, true),
                usable("b", "2026-12-10T10:01:00Z", true, HOME, true),
                usable("c", "2026-12-10T10:02:00Z", false, HOME, true),
                skipped("d", "source_history_not_provided")));

        assertFalse(result.includedBookmakers().contains("d"));
        assertEquals("source_history_not_provided", result.skippedBookmakers().get("d"));
    }
}
