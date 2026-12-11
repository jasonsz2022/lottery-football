package com.eason.worldcup.service;

import com.eason.worldcup.integration.oddsharvester.OddsHarvesterJsonAdapter;
import com.eason.worldcup.model.Competition;
import com.eason.worldcup.model.MatchSchedule;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class EuropeanBookmakerOddsRepositoryTest {
    private final OddsHarvesterJsonAdapter adapter =
            new OddsHarvesterJsonAdapter(new com.fasterxml.jackson.databind.ObjectMapper());
    private final EuropeanBookmakerOddsRepository repository = new EuropeanBookmakerOddsRepository();

    @Test
    void importsQuotesOnlyForOneUniquelyMatchedFixtureAndPreservesSportteryIsolation() throws Exception {
        MatchSchedule fixture = fixture("fixture-1");
        fixture.setSportteryMatchId("sporttery-123");
        fixture.setSportteryNormalOdds(new com.eason.worldcup.model.SportteryOdds(2.0, 3.0, 4.0, "test"));
        var source = adapter.parse(new com.fasterxml.jackson.databind.ObjectMapper().readTree("""
                [{
                  "event_id":"event-1","match_date":"2026-12-12 07:00:00 UTC",
                  "league_name":"Premier League","home_team":"Home FC","away_team":"Away FC",
                  "scraped_at_utc":"2026-12-11T08:00:00Z",
                  "1x2_market":[{"bookmaker_name":"Book A","1":"2.10","X":"3.20","2":"3.60",
                    "provider_extra":"keep-me"}]
                }]
                """));
        var summary = repository.replace(source, List.of(fixture));
        assertEquals(1, summary.matchedFixtures());
        assertEquals(1, summary.importedQuotes());
        var quote = repository.findByMatchId("fixture-1").get(0);
        assertEquals("event-1", quote.sourceEventId());
        assertEquals("2.10", quote.homeOdds());
        assertEquals("3.20", quote.drawOdds());
        assertEquals("3.60", quote.awayOdds());
        assertTrue(quote.rawBookmakerJson().contains("provider_extra"));
        assertTrue(quote.rawMatchJson().contains("scraped_at_utc"));
        assertEquals("sporttery-123", fixture.getSportteryMatchId());
        assertEquals(2.0, fixture.getSportteryNormalOdds().getWin());
    }

    @Test
    void rejectsAmbiguousAndUnmatchedFixturesInsteadOfGuessing() throws Exception {
        var source = adapter.parse(new com.fasterxml.jackson.databind.ObjectMapper().readTree("""
                [{"event_id":"event-2","match_date":"2026-12-12 07:00:00 UTC",
                  "home_team":"Home FC","away_team":"Away FC","1x2_market":[]}]
                """));
        var first = fixture("fixture-1");
        var second = fixture("fixture-2");
        var summary = repository.replace(source, List.of(first, second));
        assertEquals(0, summary.matchedFixtures());
        assertEquals(1, summary.unmatchedFixtures());
        assertEquals("AMBIGUOUS_FIXTURE_MATCH", repository.getUnmatchedFixtures().get(0).reason());
        assertTrue(repository.findByMatchId("fixture-1").isEmpty());
    }

    private MatchSchedule fixture(String id) {
        MatchSchedule fixture = new MatchSchedule();
        fixture.setMatchId(id);
        fixture.setCompetition(Competition.PREMIER_LEAGUE);
        fixture.setMatchDate(LocalDate.of(2026, 12, 12));
        fixture.setKickoffTime(LocalTime.of(15, 0));
        fixture.setHomeTeamEn("Home FC");
        fixture.setAwayTeamEn("Away FC");
        return fixture;
    }
}
