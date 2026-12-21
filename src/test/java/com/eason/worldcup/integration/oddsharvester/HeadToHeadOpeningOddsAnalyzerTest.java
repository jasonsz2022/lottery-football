package com.eason.worldcup.integration.oddsharvester;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class HeadToHeadOpeningOddsAnalyzerTest {
    private final HeadToHeadOpeningOddsAnalyzer analyzer = new HeadToHeadOpeningOddsAnalyzer();
    private static final LocalDate CURRENT_DATE = LocalDate.of(2026, 12, 10);

    @Test
    void classifiesSameCompetitionSameOrientationLatestDrawAsH1() {
        var result = analyzer.analyze(current(), List.of(history("old-1", "LEAGUE-1",
                LocalDate.of(2026, 5, 1), "A", "B", 1, 1, openings())));
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.QUALIFIED, result.status());
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Classification.H1, result.classification());
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Direction.HOME, result.direction());
    }

    @Test
    void classifiesDecisiveLatestSameOrderMeetingWithoutInterveningMatchesAsH2() {
        var result = analyzer.analyze(current(), List.of(history("old-1", "LEAGUE-1",
                LocalDate.of(2026, 5, 1), "A", "B", 2, 1, openings())));
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.QUALIFIED, result.status());
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Classification.H2, result.classification());
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Direction.HOME, result.direction());
    }

    @Test
    void classifiesOneInterveningDrawAsH4EvenWhenVenueIsReversed() {
        var baseline = history("old-1", "LEAGUE-1", LocalDate.of(2026, 4, 1),
                "A", "B", 2, 1, openings());
        var middle = history("middle-1", "LEAGUE-1", LocalDate.of(2026, 8, 1),
                "B", "A", 1, 1, openings());
        var result = analyzer.analyze(current(), List.of(baseline, middle));
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.QUALIFIED, result.status());
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Classification.H4, result.classification());
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Direction.HOME, result.direction());
    }

    @Test
    void classifiesH4WithExactlyTwoInterveningMeetingsWhenOneIsDraw() {
        var baseline = history("base", "LEAGUE-1", LocalDate.of(2026, 2, 1),
                "A", "B", 2, 1, openings());
        var draw = history("mid-1", "LEAGUE-1", LocalDate.of(2026, 4, 1),
                "B", "A", 1, 1, openings());
        var latestWin = history("mid-2", "LEAGUE-1", LocalDate.of(2026, 8, 1),
                "B", "A", 0, 1, openings());
        var result = analyzer.analyze(current(), List.of(baseline, draw, latestWin));
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.QUALIFIED, result.status());
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Classification.H4, result.classification());
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Direction.HOME, result.direction());
    }

    @Test
    void classifiesH3WhenOriginalWinnerAlsoWinsMostRecentInterveningMeeting() {
        var baseline = history("old-1", "LEAGUE-1", LocalDate.of(2026, 4, 1),
                "A", "B", 2, 1, openings());
        var middle = history("middle-1", "LEAGUE-1", LocalDate.of(2026, 8, 1),
                "B", "A", 0, 1, openings());
        var result = analyzer.analyze(current(), List.of(baseline, middle));
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.QUALIFIED, result.status());
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Classification.H3, result.classification());
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Direction.HOME, result.direction());
    }

    @Test
    void doesNotCrossCompetitionIdsOrGuessMissingCompetitionIdentity() {
        var otherCompetition = history("old-1", "CUP-9", LocalDate.of(2026, 5, 1),
                "A", "B", 2, 1, openings());
        var result = analyzer.analyze(current(), List.of(otherCompetition));
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.NO_MATCHING_HEAD_TO_HEAD, result.status());
        var noCompetition = fixture("current-1", "", CURRENT_DATE, "A", "B", null, null, openings());
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.INSUFFICIENT_HISTORICAL_DATA,
                analyzer.analyze(noCompetition, List.of(otherCompetition)).status());
    }

    @Test
    void missingHistoricalFixtureIdentityProducesInsufficientData() {
        var missingId = history("", "LEAGUE-1", LocalDate.of(2026, 5, 1),
                "A", "B", 2, 1, openings());
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.INSUFFICIENT_HISTORICAL_DATA,
                analyzer.analyze(current(), List.of(missingId)).status());
    }

    @Test
    void requiresThreeVerifiedBookmakerOpeningSamples() {
        Map<String, HeadToHeadOpeningOddsAnalyzer.OpeningOdds> onlyTwo = new LinkedHashMap<>();
        onlyTwo.put("Betclic", opening());
        onlyTwo.put("Bets.io", opening());
        var baseline = history("old-1", "LEAGUE-1", LocalDate.of(2026, 5, 1),
                "A", "B", 2, 1, onlyTwo);
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.INSUFFICIENT_BOOKMAKER_ODDS,
                analyzer.analyze(current(), List.of(baseline)).status());
    }

    @Test
    void strictFivePercentBoundaryDoesNotPass() {
        var current = fixture("current-1", "LEAGUE-1", CURRENT_DATE, "A", "B",
                null, null, openingsWithCurrentProbabilities("0.45", "0.25", "0.30"));
        var baseline = history("old-1", "LEAGUE-1", LocalDate.of(2026, 5, 1),
                "A", "B", 2, 1, openings());
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.INSUFFICIENT_BOOKMAKER_ODDS,
                analyzer.analyze(current, List.of(baseline)).status());
    }

    @Test
    void twoHomeAndTwoAwayVotesProduceDirectionSplit() {
        Map<String, HeadToHeadOpeningOddsAnalyzer.OpeningOdds> old = new LinkedHashMap<>();
        Map<String, HeadToHeadOpeningOddsAnalyzer.OpeningOdds> now = new LinkedHashMap<>();
        List<String> books = List.of("Betclic", "Bets.io", "bwin", "Unibet");
        for (int i = 0; i < books.size(); i++) {
            old.put(books.get(i), openingFromProbabilities("0.40", "0.25", "0.35"));
            now.put(books.get(i), i < 2
                    ? openingFromProbabilities("0.43", "0.25", "0.32")
                    : openingFromProbabilities("0.37", "0.25", "0.38"));
        }
        var baseline = history("old-1", "LEAGUE-1", LocalDate.of(2026, 5, 1),
                "A", "B", 2, 1, old);
        var current = fixture("current-1", "LEAGUE-1", CURRENT_DATE, "A", "B",
                null, null, now);
        var result = analyzer.analyze(current, List.of(baseline));
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.DIRECTION_SPLIT, result.status());
        assertNull(result.classification());
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Classification.H2, result.candidateClassification());
        assertEquals(2, result.votes().get(HeadToHeadOpeningOddsAnalyzer.Direction.HOME));
        assertEquals(2, result.votes().get(HeadToHeadOpeningOddsAnalyzer.Direction.AWAY));
    }

    @Test
    void qualifiesWhenExactlyThreeSimilarBookmakersVoteForTheSameSide() {
        Map<String, HeadToHeadOpeningOddsAnalyzer.OpeningOdds> now = new LinkedHashMap<>(openings());
        now.put("Unibet", openingFromProbabilities("0.60", "0.20", "0.20"));
        var baseline = history("old-1", "LEAGUE-1", LocalDate.of(2026, 5, 1),
                "A", "B", 2, 1, openings());
        var current = fixture("current-1", "LEAGUE-1", CURRENT_DATE, "A", "B",
                null, null, now);
        var result = analyzer.analyze(current, List.of(baseline));
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.QUALIFIED, result.status());
        assertEquals(3, result.votes().get(HeadToHeadOpeningOddsAnalyzer.Direction.HOME));
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Direction.HOME, result.direction());
    }

    @Test
    void tiedHomeAndAwayOpeningProbabilitiesDoNotCastDirectionVote() {
        Map<String, HeadToHeadOpeningOddsAnalyzer.OpeningOdds> old = new LinkedHashMap<>();
        Map<String, HeadToHeadOpeningOddsAnalyzer.OpeningOdds> now = new LinkedHashMap<>();
        for (String book : List.of("Betclic", "Bets.io", "bwin")) {
            old.put(book, openingFromProbabilities("0.40", "0.25", "0.35"));
            now.put(book, openingFromProbabilities("0.40", "0.25", "0.35"));
        }
        old.put("Unibet", openingFromProbabilities("0.40", "0.25", "0.35"));
        now.put("Unibet", openingFromProbabilities("0.375", "0.25", "0.375"));
        var baseline = history("old-1", "LEAGUE-1", LocalDate.of(2026, 5, 1),
                "A", "B", 2, 1, old);
        var current = fixture("current-1", "LEAGUE-1", CURRENT_DATE, "A", "B",
                null, null, now);
        var result = analyzer.analyze(current, List.of(baseline));
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.QUALIFIED, result.status());
        assertEquals(3, result.votes().get(HeadToHeadOpeningOddsAnalyzer.Direction.HOME));
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Direction.HOME, result.direction());
        assertTrue(result.comparisons().stream().anyMatch(comparison ->
                comparison.bookmaker().equals("Unibet") && comparison.reason().contains("TIED_NO_DIRECTION_VOTE")));
    }

    @Test
    void excludesHistoryOlderThanTheRollingTwoYearWindow() {
        var old = history("old-1", "LEAGUE-1", LocalDate.of(2024, 12, 9),
                "A", "B", 2, 1, openings());
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.NO_MATCHING_HEAD_TO_HEAD,
                analyzer.analyze(current(), List.of(old)).status());
    }

    @Test
    void includesHistoryExactlyTwoYearsBeforeCurrentFixtureDate() {
        var baseline = history("two-year-boundary", "LEAGUE-1", LocalDate.of(2024, 12, 10),
                "A", "B", 2, 1, openings());
        var result = analyzer.analyze(current(), List.of(baseline));
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.QUALIFIED, result.status());
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Classification.H2, result.classification());
    }

    @Test
    void threeOrMoreInterveningMeetingsCannotTriggerH4EvenWhenAnEarlierMeetingWasADraw() {
        var baseline = history("base", "LEAGUE-1", LocalDate.of(2026, 2, 1),
                "A", "B", 2, 1, openings());
        var draw = history("mid-1", "LEAGUE-1", LocalDate.of(2026, 4, 1),
                "B", "A", 1, 1, openings());
        var win2 = history("mid-2", "LEAGUE-1", LocalDate.of(2026, 6, 1),
                "B", "A", 0, 2, openings());
        var loss3 = history("mid-3", "LEAGUE-1", LocalDate.of(2026, 8, 1),
                "B", "A", 1, 0, openings());
        var result = analyzer.analyze(current(), List.of(baseline, draw, win2, loss3));
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.INSUFFICIENT_HISTORICAL_DATA, result.status());
        assertNull(result.classification());
    }

    @Test
    void identicalDuplicateFixtureIdentityIsCountedOnlyOnce() {
        var baseline = history("old-1", "LEAGUE-1", LocalDate.of(2026, 5, 1),
                "A", "B", 2, 1, openings());
        var result = analyzer.analyze(current(), List.of(baseline, baseline));
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.QUALIFIED, result.status());
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Classification.H2, result.classification());
    }

    @Test
    void conflictingRecordsWithSameFixtureIdentityAreRejected() {
        var first = history("old-1", "LEAGUE-1", LocalDate.of(2026, 5, 1),
                "A", "B", 2, 1, openings());
        var conflicting = history("old-1", "LEAGUE-1", LocalDate.of(2026, 5, 1),
                "A", "B", 0, 1, openings());
        var result = analyzer.analyze(current(), List.of(first, conflicting));
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.INSUFFICIENT_HISTORICAL_DATA, result.status());
        assertEquals("CONFLICTING_RECORDS_FOR_SAME_COMPETITION_FIXTURE_ID", result.reason());
    }

    @Test
    void rejectsDistinctDirectMeetingsOnTheSameDateAsChronologicallyAmbiguous() {
        var first = history("old-1", "LEAGUE-1", LocalDate.of(2026, 5, 1),
                "A", "B", 2, 1, openings());
        var second = history("old-2", "LEAGUE-1", LocalDate.of(2026, 5, 1),
                "B", "A", 0, 1, openings());
        var result = analyzer.analyze(current(), List.of(first, second));
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.INSUFFICIENT_HISTORICAL_DATA, result.status());
        assertEquals("MULTIPLE_DIRECT_MEETINGS_ON_SAME_DATE_CANNOT_BE_ORDERED", result.reason());
    }

    @Test
    void deduplicatesSameCompositeMatchIdentityEvenWhenFixtureIdsDiffer() {
        var first = history("source-a", "LEAGUE-1", LocalDate.of(2026, 5, 1),
                "A", "B", 2, 1, openings());
        var duplicate = history("source-b", "LEAGUE-1", LocalDate.of(2026, 5, 1),
                "A", "B", 2, 1, openings());
        var result = analyzer.analyze(current(), List.of(first, duplicate));
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.QUALIFIED, result.status());
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Classification.H2, result.classification());
    }

    @Test
    void reusedFixtureIdAcrossDifferentTeamPairsIsRejectedBeforePairFiltering() {
        var matching = history("reused-id", "LEAGUE-1", LocalDate.of(2026, 5, 1),
                "A", "B", 2, 1, openings());
        var unrelated = history("reused-id", "LEAGUE-1", LocalDate.of(2026, 6, 1),
                "C", "D", 1, 0, openings());
        var result = analyzer.analyze(current(), List.of(matching, unrelated));
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.INSUFFICIENT_HISTORICAL_DATA, result.status());
        assertEquals("FIXTURE_ID_REUSED_FOR_DIFFERENT_COMPOSITE_IDENTITIES", result.reason());
    }

    @Test
    void missingHistoricalCompetitionIdIsRejectedRatherThanSilentlySkipped() {
        var missingCompetition = history("old-x", "", LocalDate.of(2026, 5, 1),
                "A", "B", 2, 1, openings());
        var result = analyzer.analyze(current(), List.of(missingCompetition));
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.INSUFFICIENT_HISTORICAL_DATA, result.status());
        assertEquals("HISTORICAL_COMPETITION_ID_MISSING", result.reason());
    }

    @Test
    void missingHistoricalTeamIdOrDateReturnsInsufficientData() {
        var missingTeam = history("old-x", "LEAGUE-1", LocalDate.of(2026, 5, 1),
                null, "B", 2, 1, openings());
        var missingDate = history("old-y", "LEAGUE-1", null,
                "A", "B", 2, 1, openings());
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.INSUFFICIENT_HISTORICAL_DATA,
                analyzer.analyze(current(), List.of(missingTeam)).status());
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.INSUFFICIENT_HISTORICAL_DATA,
                analyzer.analyze(current(), List.of(missingDate)).status());
    }

    @Test
    void threeOrMoreInterveningMeetingsDoNotTriggerH4WhenLatestMeetingIsWonByBaselineWinner() {
        var baseline = history("base", "LEAGUE-1", LocalDate.of(2026, 2, 1),
                "A", "B", 2, 1, openings());
        var draw = history("mid-1", "LEAGUE-1", LocalDate.of(2026, 4, 1),
                "B", "A", 1, 1, openings());
        var win2 = history("mid-2", "LEAGUE-1", LocalDate.of(2026, 6, 1),
                "B", "A", 0, 2, openings());
        var win3 = history("mid-3", "LEAGUE-1", LocalDate.of(2026, 8, 1),
                "B", "A", 0, 1, openings());
        var result = analyzer.analyze(current(), List.of(baseline, draw, win2, win3));
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.QUALIFIED, result.status());
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Classification.H3, result.classification());
    }

    @Test
    void discoversThreeTargetBookmakersWithoutAnyLegacyHardcodedProviders() {
        List<String> targetBooks = List.of("Betclic", "Bets.io", "bwin");
        Map<String, HeadToHeadOpeningOddsAnalyzer.OpeningOdds> old = new LinkedHashMap<>();
        Map<String, HeadToHeadOpeningOddsAnalyzer.OpeningOdds> now = new LinkedHashMap<>();
        for (String book : targetBooks) {
            old.put(book, opening());
            now.put(book, opening());
        }
        var baseline = history("old-target", "LEAGUE-1", LocalDate.of(2026, 5, 1),
                "A", "B", 2, 1, old);
        var current = fixture("current-target", "LEAGUE-1", CURRENT_DATE, "A", "B",
                null, null, now);
        var result = analyzer.analyze(current, List.of(baseline));
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.QUALIFIED, result.status());
        assertEquals(3, result.votes().get(HeadToHeadOpeningOddsAnalyzer.Direction.HOME));
        assertEquals(targetBooks.stream().sorted(String.CASE_INSENSITIVE_ORDER).toList(),
                result.comparisons().stream().map(HeadToHeadOpeningOddsAnalyzer.BookmakerComparison::bookmaker).toList());
    }

    private static HeadToHeadOpeningOddsAnalyzer.Fixture current() {
        return fixture("current-1", "LEAGUE-1", CURRENT_DATE, "A", "B",
                null, null, openings());
    }
    private static HeadToHeadOpeningOddsAnalyzer.Fixture history(
            String id, String competition, LocalDate date, String home, String away,
            Integer homeScore, Integer awayScore,
            Map<String, HeadToHeadOpeningOddsAnalyzer.OpeningOdds> odds) {
        return fixture(id, competition, date, home, away, homeScore, awayScore, odds);
    }
    private static HeadToHeadOpeningOddsAnalyzer.Fixture fixture(
            String id, String competition, LocalDate date, String home, String away,
            Integer homeScore, Integer awayScore,
            Map<String, HeadToHeadOpeningOddsAnalyzer.OpeningOdds> odds) {
        return new HeadToHeadOpeningOddsAnalyzer.Fixture(id, competition, date, home, away,
                homeScore, awayScore, odds);
    }
    private static Map<String, HeadToHeadOpeningOddsAnalyzer.OpeningOdds> openings() {
        Map<String, HeadToHeadOpeningOddsAnalyzer.OpeningOdds> map = new LinkedHashMap<>();
        for (String book : List.of("Betclic", "Bets.io", "bwin", "Unibet")) map.put(book, opening());
        return map;
    }
    private static Map<String, HeadToHeadOpeningOddsAnalyzer.OpeningOdds> openingsWithCurrentProbabilities(
            String home, String draw, String away) {
        Map<String, HeadToHeadOpeningOddsAnalyzer.OpeningOdds> map = new LinkedHashMap<>();
        for (String book : List.of("Betclic", "Bets.io", "bwin", "Unibet")) {
            map.put(book, openingFromProbabilities(home, draw, away));
        }
        return map;
    }
    private static HeadToHeadOpeningOddsAnalyzer.OpeningOdds opening() {
        return openingFromProbabilities("0.50", "0.25", "0.25");
    }
    private static Map<String, HeadToHeadOpeningOddsAnalyzer.OpeningOdds> asymmetricOpenings(
            String home, String draw, String away) {
        var opening = new HeadToHeadOpeningOddsAnalyzer.OpeningOdds(Map.of(
                "1", new BigDecimal(home), "X", new BigDecimal(draw), "2", new BigDecimal(away)), true);
        Map<String, HeadToHeadOpeningOddsAnalyzer.OpeningOdds> map = new LinkedHashMap<>();
        for (String book : List.of("Betclic", "Bets.io", "bwin", "Unibet")) map.put(book, opening);
        return map;
    }

    @Test
    void excludesHistoryOlderThanTheRolling24MonthWindow() {
        var old = history("old-1", "LEAGUE-1", LocalDate.of(2024, 12, 9),
                "A", "B", 2, 1, openings());
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.NO_MATCHING_HEAD_TO_HEAD,
                analyzer.analyze(current(), List.of(old)).status());
    }

    @Test
    void includesHistoryExactly24MonthsBeforeCurrentFixtureDate() {
        var baseline = history("24-month-boundary", "LEAGUE-1", LocalDate.of(2024, 12, 10),
                "A", "B", 2, 1, openings());
        var result = analyzer.analyze(current(), List.of(baseline));
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.QUALIFIED, result.status());
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Classification.H2, result.classification());
    }

    @Test
    void excludesFutureDatedHeadToHeadFixtures() {
        var future = history("future-1", "LEAGUE-1", LocalDate.of(2026, 12, 11),
                "A", "B", 2, 1, openings());
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.NO_MATCHING_HEAD_TO_HEAD,
                analyzer.analyze(current(), List.of(future)).status());
    }

    @Test
    void latestSameOrderBaselineWithoutVerifiedOpeningOddsDoesNotFallBackToOlderMeeting() {
        var olderWithOdds = history("older", "LEAGUE-1", LocalDate.of(2026, 5, 1),
                "A", "B", 2, 1, openings());
        var latestWithoutOdds = history("latest", "LEAGUE-1", LocalDate.of(2026, 11, 1),
                "A", "B", 1, 0, Map.of());
        var result = analyzer.analyze(current(), List.of(olderWithOdds, latestWithoutOdds));
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.INSUFFICIENT_BOOKMAKER_ODDS, result.status());
        assertEquals("latest", result.historicalBaseline().fixtureId());
        assertEquals("FEWER_THAN_THREE_BOOKMAKERS_HAVE_VERIFIED_OPENING_ODDS", result.reason());
    }

    @Test
    void deduplicatesReversedVenueAndScoreWhenOpeningHomeAndAwayOddsAreAlsoReversed() {
        var original = history("source-a", "LEAGUE-1", LocalDate.of(2026, 5, 1),
                "A", "B", 2, 1, asymmetricOpenings("2.0", "4.0", "3.0"));
        var reversed = history("source-b", "LEAGUE-1", LocalDate.of(2026, 5, 1),
                "B", "A", 1, 2, asymmetricOpenings("3.0", "4.0", "2.0"));

        var current = fixture("current-1", "LEAGUE-1", CURRENT_DATE, "A", "B",
                null, null, asymmetricOpenings("2.0", "4.0", "3.0"));
        var result = analyzer.analyze(current, List.of(original, reversed));

        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.QUALIFIED, result.status());
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Classification.H2, result.classification());
        assertEquals("source-a", result.historicalBaseline().fixtureId());
    }

    @Test
    void rejectsReversedVenueDuplicateWhenOpeningOddsAreNotTeamOrientedEquivalents() {
        var original = history("source-a", "LEAGUE-1", LocalDate.of(2026, 5, 1),
                "A", "B", 2, 1, asymmetricOpenings("2.0", "4.0", "3.0"));
        var conflicting = history("source-b", "LEAGUE-1", LocalDate.of(2026, 5, 1),
                "B", "A", 1, 2, asymmetricOpenings("2.0", "4.0", "3.0"));

        var result = analyzer.analyze(current(), List.of(original, conflicting));

        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.INSUFFICIENT_HISTORICAL_DATA, result.status());
        assertEquals("MULTIPLE_DIRECT_MEETINGS_ON_SAME_DATE_CANNOT_BE_ORDERED", result.reason());
    }

    @Test
    void deduplicatesSameOrientationOddsWithDifferentBigDecimalScales() {
        var original = history("source-a", "LEAGUE-1", LocalDate.of(2026, 5, 1),
                "A", "B", 2, 1, asymmetricOpenings("2.0", "4.0", "3.0"));
        var samePricesDifferentScale = history("source-b", "LEAGUE-1", LocalDate.of(2026, 5, 1),
                "A", "B", 2, 1, asymmetricOpenings("2.00", "4.000", "3.000"));

        var current = fixture("current-1", "LEAGUE-1", CURRENT_DATE, "A", "B",
                null, null, asymmetricOpenings("2.0", "4.0", "3.0"));
        var result = analyzer.analyze(current, List.of(original, samePricesDifferentScale));

        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.QUALIFIED, result.status());
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Classification.H2, result.classification());
        assertEquals("source-a", result.historicalBaseline().fixtureId());
    }

    @Test
    void deduplicatesReversedVenueOddsWithDifferentBigDecimalScales() {
        var original = history("source-a", "LEAGUE-1", LocalDate.of(2026, 5, 1),
                "A", "B", 2, 1, asymmetricOpenings("2.0", "4.0", "3.0"));
        var reversed = history("source-b", "LEAGUE-1", LocalDate.of(2026, 5, 1),
                "B", "A", 1, 2, asymmetricOpenings("3.000", "4.00", "2.00"));

        var current = fixture("current-1", "LEAGUE-1", CURRENT_DATE, "A", "B",
                null, null, asymmetricOpenings("2.0", "4.0", "3.0"));
        var result = analyzer.analyze(current, List.of(original, reversed));

        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.QUALIFIED, result.status());
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Classification.H2, result.classification());
        assertEquals("source-a", result.historicalBaseline().fixtureId());
    }

    private static HeadToHeadOpeningOddsAnalyzer.OpeningOdds openingFromProbabilities(
            String home, String draw, String away) {
        MathContext mc = MathContext.DECIMAL128;
        Map<String, BigDecimal> odds = Map.of(
                "1", BigDecimal.ONE.divide(new BigDecimal(home), mc),
                "X", BigDecimal.ONE.divide(new BigDecimal(draw), mc),
                "2", BigDecimal.ONE.divide(new BigDecimal(away), mc));
        return new HeadToHeadOpeningOddsAnalyzer.OpeningOdds(odds, true);
    }
}
