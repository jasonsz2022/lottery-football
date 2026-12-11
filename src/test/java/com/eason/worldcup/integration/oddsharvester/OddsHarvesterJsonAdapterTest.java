package com.eason.worldcup.integration.oddsharvester;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class OddsHarvesterJsonAdapterTest {
    private final OddsHarvesterJsonAdapter adapter =
            new OddsHarvesterJsonAdapter(new ObjectMapper());

    @Test
    void mapsBookmakerOddsAndPreservesOriginalFields() throws Exception {
        String json = """
                [{
                  "match_link":"https://www.oddsportal.com/football/example/#event-1",
                  "event_id":"event-1","match_date":"2026-12-12 15:00:00 UTC",
                  "league_name":"Premier League","home_team":"Home FC","away_team":"Away FC",
                  "1x2_market":[{"bookmaker_name":"Book A","1":"2.10","X":"3.20","2":"3.60",
                    "blocked_outcomes":["X"],"provider_extra":"keep-me"}]
                }]
                """;
        var rows = adapter.parse(new ObjectMapper().readTree(json));
        assertEquals(1, rows.size());
        var match = rows.get(0);
        assertEquals("Home FC", match.homeTeam());
        assertEquals("Away FC", match.awayTeam());
        assertEquals("Premier League", match.league());
        assertEquals(1, match.bookmakers().size());
        var bookmaker = match.bookmakers().get(0);
        assertEquals("Book A", bookmaker.bookmaker());
        assertEquals("2.10", bookmaker.home());
        assertEquals("3.20", bookmaker.draw());
        assertEquals("3.60", bookmaker.away());
        assertTrue(bookmaker.rawJson().contains("provider_extra"));
        assertTrue(match.rawJson().contains("event-1"));
    }

    @Test
    void acceptsEmptyBookmakerListWithoutInventingOdds() throws Exception {
        var rows = adapter.parse(new ObjectMapper().readTree(
                "[{\"home_team\":\"A\",\"away_team\":\"B\",\"1x2_market\":[]}]"));
        assertEquals(1, rows.size());
        assertTrue(rows.get(0).bookmakers().isEmpty());
    }

    @Test
    void rejectsNonArrayRoot() throws Exception {
        assertThrows(IllegalArgumentException.class,
                () -> adapter.parse(new ObjectMapper().readTree("{\"match\":{}}")));
    }

    @Test
    void readsRealWorkflowOutputWhenProvided() throws Exception {
        String input = System.getProperty("oddsharvester.input", "");
        if (input.isBlank()) return;
        Path path = Path.of(input);
        assertTrue(Files.isRegularFile(path), "live OddsHarvester output file must exist");
        List<OddsHarvesterJsonAdapter.MatchOdds> matches = adapter.read(path);
        assertFalse(matches.isEmpty(), "live OddsHarvester output must contain candidate matches");
        assertTrue(matches.stream().anyMatch(m -> !m.homeTeam().isBlank() && !m.awayTeam().isBlank()),
                "at least one candidate match must have both team names");
        assertTrue(matches.stream().anyMatch(m -> !m.bookmakers().isEmpty()),
                "at least one candidate match must contain bookmaker odds");
    }
}
