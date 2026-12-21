package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.OddsMarketType;
import com.eason.worldcup.integration.oddsharvester.model.OddsPeriod;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class OddsHarvesterJsonAdapterTest {
    private final OddsHarvesterJsonAdapter adapter =
            new OddsHarvesterJsonAdapter(new ObjectMapper());

    @Test
    void parsesRealManchesterCityChelseaFixtureIncludingOpeningAndHistory() throws Exception {
        var match = parseFixture("oddsharvester/valid/manchester-city-chelsea-history.json").get(0);
        assertEquals("Manchester City", match.homeTeam());
        assertEquals("Chelsea", match.awayTeam());
        assertEquals("Premier League", match.leagueName());
        assertEquals("2025-2026", match.season());
        assertEquals("lMp9YMye", match.sourceMatchId());

        var oneXTwo = match.markets().stream()
                .filter(m -> m.marketType() == OddsMarketType.ONE_X_TWO).findFirst().orElseThrow();
        assertEquals(7, match.markets().stream()
                .filter(m -> m.marketType() == OddsMarketType.ONE_X_TWO).count());
        assertEquals("Betclic.fr", oneXTwo.bookmakerRawName());
        assertEquals(new java.math.BigDecimal("1.46"), oneXTwo.outcomes().get("1").currentOdds());
        assertEquals(new java.math.BigDecimal("4.70"), oneXTwo.outcomes().get("X").currentOdds());
        assertEquals(new java.math.BigDecimal("5.60"), oneXTwo.outcomes().get("2").currentOdds());
        assertEquals(new java.math.BigDecimal("1.6"), oneXTwo.outcomes().get("1").openingPoint().odds());
        assertEquals(1, oneXTwo.outcomes().get("1").historyPoints().size());
        assertEquals("2026-01-04T16:58:00",
                oneXTwo.outcomes().get("1").historyPoints().get(0).sourceTimestampRaw());
        assertEquals("", oneXTwo.outcomes().get("1").historyPoints().get(0).sourceTimezone());
        assertNull(oneXTwo.outcomes().get("1").historyPoints().get(0).normalizedInstant());
        assertNull(oneXTwo.lineValue());
        assertEquals(OddsPeriod.FULL_TIME, oneXTwo.period());

        var overUnder = match.markets().stream()
                .filter(m -> m.marketType() == OddsMarketType.OVER_UNDER).findFirst().orElseThrow();
        assertEquals(new java.math.BigDecimal("2.5"), overUnder.lineValue());
        assertEquals(new java.math.BigDecimal("1.29"), overUnder.outcomes().get("OVER").currentOdds());
        assertEquals(new java.math.BigDecimal("2.73"), overUnder.outcomes().get("UNDER").currentOdds());
        assertEquals(new java.math.BigDecimal("1.45"), overUnder.outcomes().get("OVER").openingPoint().odds());
    }

    @Test
    void parsesRealOverUnderMarketsAndLineValues() throws Exception {
        var match = parseFixture("oddsharvester/valid/leicester-brentford-over-under.json").get(0);
        var overUnder = match.markets().stream()
                .filter(m -> m.marketType() == OddsMarketType.OVER_UNDER).toList();
        assertEquals(10, overUnder.size());
        var line15 = overUnder.stream().filter(m ->
                new java.math.BigDecimal("1.5").equals(m.lineValue())).findFirst().orElseThrow();
        assertEquals(new java.math.BigDecimal("1.16"), line15.outcomes().get("OVER").currentOdds());
        assertEquals(new java.math.BigDecimal("4.40"), line15.outcomes().get("UNDER").currentOdds());
        assertEquals(OddsPeriod.FULL_TIME, line15.period());
    }

    @Test
    void mapsSyntheticAsianHandicapOutcomeKeysAndLine() throws Exception {
        String json = """
                [{"asian_handicap_-0_25_market":[{
                  "bookmaker_name":"Synthetic Book","period":"FullTime",
                  "submarket_name":"Asian Handicap -0.25",
                  "team1_handicap":"1.91","team2_handicap":"1.99"
                }]}]
                """;
        var market = adapter.parse(new ObjectMapper().readTree(json)).get(0).markets().get(0);
        assertEquals(OddsMarketType.ASIAN_HANDICAP, market.marketType());
        assertEquals(new java.math.BigDecimal("-0.25"), market.lineValue());
        assertEquals(new java.math.BigDecimal("1.91"),
                market.outcomes().get("TEAM1_HANDICAP").currentOdds());
        assertEquals(new java.math.BigDecimal("1.99"),
                market.outcomes().get("TEAM2_HANDICAP").currentOdds());
    }

    @Test
    void preservesCurrentOddsAndReportsIncompleteHistoryBlocks() throws Exception {
        String json = """
                [{"home_team":"A","away_team":"B","1x2_market":[{
                  "bookmaker_name":"Book A","1":"2.10","X":"3.20","2":"3.60",
                  "odds_history_data":[{"opening_odds":{"timestamp":"2026-01-01T10:00:00","odds":2.0}}]
                }]}]
                """;
        var market = adapter.parse(new ObjectMapper().readTree(json)).get(0).markets().get(0);
        assertTrue(market.validationIssues().contains("HISTORY_OUTCOME_COUNT_MISMATCH"));
        assertNull(market.outcomes().get("1").openingPoint());
        assertEquals(new java.math.BigDecimal("2.10"), market.outcomes().get("1").currentOdds());
    }

    @Test
    void recordsInvalidOddsWithoutTreatingThemAsValidPrices() throws Exception {
        String json = """
                [{"1x2_market":[{"bookmaker_name":"Book A","1":"0","X":"NaN","2":"3.60"}]}]
                """;
        var market = adapter.parse(new ObjectMapper().readTree(json)).get(0).markets().get(0);
        assertNull(market.outcomes().get("1").currentOdds());
        assertNull(market.outcomes().get("X").currentOdds());
        assertTrue(market.validationIssues().contains("INVALID_CURRENT_ODDS:1"));
        assertTrue(market.validationIssues().contains("INVALID_CURRENT_ODDS:X"));
    }

    @Test
    void rejectsInvalidOpeningAndHistoryOddsAndReportsIssues() throws Exception {
        String json = """
                [{"1x2_market":[{"bookmaker_name":"Book A","1":"2.10","X":"3.20","2":"3.60",
                  "odds_history_data":[
                    {"opening_odds":{"timestamp":"2026-01-01T10:00:00","odds":1.0},
                     "odds_history":[{"timestamp":"2026-01-01T11:00:00","odds":0}]},
                    {"opening_odds":{"timestamp":"2026-01-01T10:00:00","odds":2.0}},
                    {"opening_odds":{"timestamp":"2026-01-01T10:00:00","odds":2.0}}
                  ]}]}]
                """;
        var market = adapter.parse(new ObjectMapper().readTree(json)).get(0).markets().get(0);
        assertNull(market.outcomes().get("1").openingPoint());
        assertTrue(market.outcomes().get("1").historyPoints().isEmpty());
        assertTrue(market.validationIssues().contains("INVALID_OPENING_POINT:1"));
        assertTrue(market.validationIssues().contains("INVALID_HISTORY_POINT:1"));
    }

    @Test
    void fallsBackToMarketsWhenPrimaryMarketIsNull() throws Exception {
        String json = """
                [{"1x2_market":null,"markets":[{"bookmaker_name":"Book A",
                  "1":"2.10","X":"3.20","2":"3.60"}]}]
                """;
        assertEquals(1, adapter.parse(new ObjectMapper().readTree(json)).get(0).markets().size());
    }

    @Test
    void extractsSourceIdFromLinkWhenEventIdIsAbsent() throws Exception {
        String json = """
                [{"match_link":"https://example.test/match/#source-123","home_team":"A","away_team":"B"}]
                """;
        assertEquals("source-123",
                adapter.parse(new ObjectMapper().readTree(json)).get(0).sourceMatchId());
    }

    @Test
    void selectivelyParsesRequestedSourceFixturesAndStillValidatesEveryPayloadRow() throws Exception {
        String json = """
                [
                  {"event_id":"wanted","home_team":"A","away_team":"B",
                   "1x2_market":[{"bookmaker_name":"Book A","1":"2.10","X":"3.20","2":"3.60"}]},
                  {"event_id":"ignored","home_team":"C","away_team":"D",
                   "1x2_market":[{"bookmaker_name":"Book B","1":"2.20","X":"3.10","2":"3.50"}]}
                ]
                """;
        var root = new ObjectMapper().readTree(json);
        var selected = adapter.parse(root, java.util.Set.of("wanted"));
        assertEquals(1, selected.size());
        assertEquals("wanted", selected.get(0).sourceMatchId());
        assertEquals(1, selected.get(0).markets().size());
        assertTrue(adapter.parse(root, java.util.Set.of()).isEmpty());
        assertThrows(IllegalArgumentException.class, () ->
                adapter.parse(new ObjectMapper().readTree("[{\"event_id\":\"wanted\"},7]"),
                        java.util.Set.of("wanted")));
    }

    @Test
    void acceptsEmptyMarketArrayWithoutInventingOdds() throws Exception {
        var parsed = adapter.parse(new ObjectMapper().readTree(
                "[{\"home_team\":\"A\",\"away_team\":\"B\",\"1x2_market\":[]}]"));
        assertTrue(parsed.get(0).markets().isEmpty());
    }

    @Test
    void rejectsNonArrayRoot() throws Exception {
        assertThrows(IllegalArgumentException.class,
                () -> adapter.parse(new ObjectMapper().readTree("{\"match\":{}}")));
    }


    @Test
    void rejectsMalformedBlockedOutcomesInsteadOfTreatingThemAsUnblocked() throws Exception {
        String json = """
                [{"event_id":"source-1","1x2_market":[{
                  "bookmaker_name":"Book A","period":"FullTime",
                  "blocked_outcomes":{"1":true},
                  "1":"2.10","X":"3.20","2":"3.60"
                }]}]
                """;
        var market = adapter.parse(new ObjectMapper().readTree(json)).get(0).markets().get(0);
        assertTrue(market.validationIssues().contains("BLOCKED_OUTCOMES_INVALID"));
        assertFalse(market.outcomes().get("1").blocked());
    }

    @Test
    void parsesRealCollectionWhenInputPathIsProvided() throws Exception {
        String input = System.getProperty("oddsharvester.input");
        if (input == null || input.isBlank()) {
            return;
        }

        Path path = Path.of(input);
        assertTrue(Files.isRegularFile(path), "real collection JSON must exist: " + path);
        var matches = adapter.read(path);
        assertFalse(matches.isEmpty(), "real collection must contain matches");
        assertTrue(matches.stream().allMatch(match -> match.rawJson() != null && !match.rawJson().isBlank()),
                "raw source JSON must be preserved for every match");

        long marketRows = matches.stream().mapToLong(match -> match.markets().size()).sum();
        assertTrue(marketRows > 0, "real collection must contain parsed bookmaker market rows");
        long rowsWithCurrentOdds = matches.stream()
                .flatMap(match -> match.markets().stream())
                .filter(market -> market.outcomes().values().stream()
                        .anyMatch(outcome -> outcome.currentOdds() != null))
                .count();
        assertTrue(rowsWithCurrentOdds > 0, "real collection must contain parsed current odds");
    }

    private List<com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsMatch> parseFixture(
            String resource) throws Exception {
        try (InputStream input = getClass().getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(input, "fixture resource must exist: " + resource);
            return adapter.parse(new ObjectMapper().readTree(input));
        }
    }
}
