package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class BookmakerCoverageEvaluatorTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final OddsHarvesterJsonAdapter adapter = new OddsHarvesterJsonAdapter(mapper);
    private final BookmakerCoverageEvaluator evaluator = new BookmakerCoverageEvaluator();
    private final Instant now = Instant.parse("2026-12-12T00:00:00Z");

    @Test
    void normalizesSevenCandidateBookmakerNamesWithoutCollapsingUnknownNames() {
        assertEquals("betclic", BookmakerCoverageEvaluator.normalizeBookmaker("Betclic.fr"));
        assertEquals("bets-io", BookmakerCoverageEvaluator.normalizeBookmaker("Bets.io"));
        assertEquals("bwin", BookmakerCoverageEvaluator.normalizeBookmaker("bwin.fr"));
        assertEquals("roobet", BookmakerCoverageEvaluator.normalizeBookmaker("Roobet"));
        assertEquals("stake", BookmakerCoverageEvaluator.normalizeBookmaker("Stake.com"));
        assertEquals("unibet", BookmakerCoverageEvaluator.normalizeBookmaker("Unibet.fr"));
        assertEquals("winamax", BookmakerCoverageEvaluator.normalizeBookmaker("Winamax"));
        assertEquals("unknown-newbook", BookmakerCoverageEvaluator.normalizeBookmaker("NewBook"));
    }

    @Test
    void reportsRealFixtureCoverageByLeagueAndMarketAndDoesNotInventAsianHandicap() throws Exception {
        var matches = fixture("oddsharvester/valid/manchester-city-chelsea-history.json");
        var result = evaluator.evaluate(matches, now);
        var oneXTwo = result.rankedRows().stream()
                .filter(r -> r.marketType() == OddsMarketType.ONE_X_TWO).toList();
        assertEquals(7, oneXTwo.size());
        assertTrue(oneXTwo.stream().allMatch(r -> r.league().equals("Premier League")));
        assertTrue(oneXTwo.stream().allMatch(r -> r.marketCoverage() == 1.0));
        assertTrue(oneXTwo.stream().allMatch(r -> r.currentOddsCoverage() == 1.0));
        assertTrue(result.rankedRows().stream().noneMatch(r -> r.marketType() == OddsMarketType.ASIAN_HANDICAP));
        assertTrue(result.warnings().contains("TIMEZONE_NAIVE_OR_INCOMPLETE_HISTORY_NOT_USED_FOR_FRESHNESS_RANKING"));
        assertEquals("PER_LEAGUE_MARKET_LINE_PERIOD", result.rankingScope());
        assertFalse(oneXTwo.get(0).freshnessComparable());
    }

    @Test
    void distinguishesMarketsWithCurrentOddsFromMarketsWithNoHistory() throws Exception {
        var matches = fixture("oddsharvester/valid/leicester-brentford-over-under.json");
        var result = evaluator.evaluate(matches, now);
        assertEquals(10, result.rankedRows().size());
        assertTrue(result.rankedRows().stream().allMatch(r -> r.marketType() == OddsMarketType.OVER_UNDER));
        assertTrue(result.rankedRows().stream().allMatch(r -> r.currentOddsCoverage() == 1.0));
        assertTrue(result.rankedRows().stream().allMatch(r -> r.historyCompleteness() == 0.0));
    }

    @Test
    void scoresOnlyTimezoneNormalizedTimestampsAsFreshnessEvidence() {
        var point = new EuropeanOddsPoint(new BigDecimal("2.0"), "2026-12-11T23:00:00Z",
                "UTC", Instant.parse("2026-12-11T23:00:00Z"), false, false);
        var outcome = new EuropeanOddsOutcome("1", "1", new BigDecimal("2.1"), point,
                List.of(point), false);
        var market = new EuropeanBookmakerMarket("1x2_market", "Betclic.fr", "betclic",
                OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "1X2", null,
                Map.of("1", outcome), List.of(), "{}");
        var match = new EuropeanOddsMatch("src", "", "Premier League", "2026", "A", "B",
                "2026-12-12 12:00:00 UTC", "", List.of(market), "{}");
        var row = evaluator.evaluate(List.of(match), now).rankedRows().get(0);
        assertTrue(row.freshnessComparable());
        assertEquals(1.0, row.freshnessCoverage());
        assertTrue(row.freshnessScore() > 0.99);
        assertTrue(row.score() > 0.99);
        assertEquals("PER_LEAGUE_MARKET_LINE_PERIOD",
                evaluator.evaluate(List.of(match), now).rankingScope());
    }

    @Test
    void evaluatesEachOverUnderLineSeparatelyAndSkipsDuplicateSourceMatches() throws Exception {
        var original = fixture("oddsharvester/valid/leicester-brentford-over-under.json").get(0);
        var duplicate = new EuropeanOddsMatch(original.sourceMatchId(), original.sourceMatchLink(),
                original.leagueName(), original.season(), original.homeTeam(), original.awayTeam(),
                original.kickoffRaw(), original.scrapedAtRaw(), original.markets(), original.rawJson());
        var result = evaluator.evaluate(List.of(original, duplicate), now);
        assertEquals(10, result.rankedRows().size());
        assertTrue(result.rankedRows().stream().allMatch(r -> r.observedMatches() == 1));
        assertEquals(5, result.rankedRows().stream().filter(r -> r.marketLine().equals("1.5")).count());
        assertEquals(5, result.rankedRows().stream().filter(r -> r.marketLine().equals("2.5")).count());
        assertTrue(result.warnings().contains("DUPLICATE_SOURCE_MATCH_SKIPPED"));
        assertEquals(2, result.rawMatchRecords());
        assertEquals(1, result.uniqueIdentifiableMatches());
        assertEquals(1, result.duplicateMatchRecords());
    }

    @Test
    void ranksProvidersByObservedLeagueMarketCoverageInsteadOfFixedProviderCount() throws Exception {
        var first = fixture("oddsharvester/valid/leicester-brentford-over-under.json").get(0);
        var secondMarkets = first.markets().stream()
                .filter(m -> !m.bookmakerRawName().equals("Unibet.fr")).toList();
        var second = new EuropeanOddsMatch("second-source-id", "second-link", first.leagueName(),
                first.season(), "Arsenal", "Everton", first.kickoffRaw(), first.scrapedAtRaw(),
                secondMarkets, first.rawJson());
        var result = evaluator.evaluate(List.of(first, second), now);
        var unibet = result.rankedRows().stream()
                .filter(r -> r.bookmakerKey().equals("unibet")).toList();
        var betclic = result.rankedRows().stream()
                .filter(r -> r.bookmakerKey().equals("betclic")).toList();
        assertEquals(2, unibet.size());
        assertTrue(unibet.stream().allMatch(r -> r.marketCoverage() == 0.5));
        assertTrue(betclic.stream().allMatch(r -> r.marketCoverage() == 1.0));
        assertTrue(betclic.stream().allMatch(r -> r.score() > unibet.get(0).score()));
    }

    @Test
    void excludesMissingMatchIdentitiesWithoutCollapsingTheirOddsRows() throws Exception {
        var identifiable = fixture("oddsharvester/valid/leicester-brentford-over-under.json").get(0);
        var missingOne = new EuropeanOddsMatch("", "", identifiable.leagueName(),
                identifiable.season(), "", "", "", identifiable.scrapedAtRaw(),
                identifiable.markets(), identifiable.rawJson());
        var missingTwo = new EuropeanOddsMatch("", "", identifiable.leagueName(),
                identifiable.season(), "", "", "", identifiable.scrapedAtRaw(),
                identifiable.markets(), identifiable.rawJson());

        var result = evaluator.evaluate(List.of(identifiable, missingOne, missingTwo), now);

        assertEquals(3, result.rawMatchRecords());
        assertEquals(1, result.uniqueIdentifiableMatches());
        assertEquals(2, result.missingIdentityRecords());
        assertEquals(0, result.duplicateMatchRecords());
        assertTrue(result.warnings().contains("MATCH_WITHOUT_IDENTITY_EXCLUDED_FROM_COVERAGE"));
        assertTrue(result.rankedRows().stream().allMatch(r -> r.observedMatches() == 1));
        assertTrue(result.rankedRows().stream().allMatch(r -> r.marketCoverage() == 1.0));
    }

    @Test
    void countsIdentifiableMatchesWithoutLeagueUnderUnknownLeague() {
        var withLeague = new EuropeanOddsMatch("known", "", "Premier League", "", "A", "B",
                "2026-12-12 12:00:00 UTC", "", List.of(), "{}");
        var withoutLeague = new EuropeanOddsMatch("missing-league", "", "", "", "C", "D",
                "2026-12-12 13:00:00 UTC", "", List.of(), "{}");
        var result = evaluator.evaluate(List.of(withLeague, withoutLeague), now);
        assertEquals(2, result.rawMatchRecords());
        assertEquals(2, result.uniqueIdentifiableMatches());
        assertEquals(0, result.missingIdentityRecords());
        assertEquals(0, result.duplicateMatchRecords());
        assertEquals(1, result.missingLeagueRecords());
        assertTrue(result.warnings().contains("MATCH_WITHOUT_LEAGUE_ASSIGNED_TO_UNKNOWN_LEAGUE"));
    }

    @Test
    void excludesDuplicateBookmakerMarketsFromFreshnessDenominator() {
        var normalized = new EuropeanOddsPoint(new BigDecimal("2.0"),
                "2026-12-11T23:00:00Z", "UTC",
                Instant.parse("2026-12-11T23:00:00Z"), false, false);
        var naive = new EuropeanOddsPoint(new BigDecimal("2.2"),
                "2026-12-11 22:00:00", "", null, false, false);
        var firstOutcome = new EuropeanOddsOutcome("1", "1", new BigDecimal("2.1"),
                normalized, List.of(normalized), false);
        var duplicateOutcome = new EuropeanOddsOutcome("1", "1", new BigDecimal("2.2"),
                naive, List.of(naive, naive), false);
        var firstMarket = new EuropeanBookmakerMarket("1x2_market", "Betclic", "betclic",
                OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "", null,
                Map.of("1", firstOutcome), List.of(), "{}");
        var duplicateMarket = new EuropeanBookmakerMarket("1x2_market", "Betclic.fr", "betclic",
                OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "", null,
                Map.of("1", duplicateOutcome), List.of(), "{}");
        var match = new EuropeanOddsMatch("src", "", "Premier League", "", "A", "B",
                "2026-12-12 12:00:00 UTC", "", List.of(firstMarket, duplicateMarket), "{}");
        var row = evaluator.evaluate(List.of(match), now).rankedRows().get(0);
        assertTrue(row.freshnessComparable());
        assertEquals(1.0, row.freshnessCoverage());
        assertEquals(1, row.timestampedHistoryPoints());
    }

    @Test
    void detectsDuplicateBookmakerMarketRowsInsteadOfInflatingCoverage() throws Exception {
        var original = fixture("oddsharvester/valid/manchester-city-chelsea-history.json").get(0);
        var duplicatedMarkets = new java.util.ArrayList<>(original.markets());
        duplicatedMarkets.add(original.markets().get(0));
        var duplicatedMatch = new EuropeanOddsMatch(original.sourceMatchId(), original.sourceMatchLink(),
                original.leagueName(), original.season(), original.homeTeam(), original.awayTeam(),
                original.kickoffRaw(), original.scrapedAtRaw(), duplicatedMarkets, original.rawJson());
        var result = evaluator.evaluate(List.of(duplicatedMatch), now);
        var oneXTwo = result.rankedRows().stream()
                .filter(r -> r.marketType() == OddsMarketType.ONE_X_TWO).toList();
        assertEquals(7, oneXTwo.size());
        assertTrue(result.warnings().contains("DUPLICATE_BOOKMAKER_MARKET_SKIPPED"));
        assertTrue(oneXTwo.stream().allMatch(r -> r.marketCoverage() == 1.0));
    }

    @Test
    void rejectsNullInputAndDoesNotCreateRowsForMissingLeague() {
        assertThrows(IllegalArgumentException.class, () -> evaluator.evaluate(null, now));
        var match = new EuropeanOddsMatch("src", "", "", "", "A", "B", "", "",
                List.of(), "{}");
        var result = evaluator.evaluate(List.of(match), now);
        assertTrue(result.rankedRows().isEmpty());
        assertEquals(1, result.missingLeagueRecords());
    }

    private List<EuropeanOddsMatch> fixture(String resource) throws Exception {
        try (InputStream input = getClass().getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(input);
            return adapter.parse(mapper.readTree(input));
        }
    }
}
