package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.model.Competition;
import com.eason.worldcup.model.MatchSchedule;
import org.junit.jupiter.api.Test;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class OddsHarvesterScheduleMatcherTest {
    private final OddsHarvesterJsonAdapter adapter =
            new OddsHarvesterJsonAdapter(new ObjectMapper());

    @Test
    void attachesRawBookmakerQuotesToUniqueScheduleWithoutChangingSportteryOdds() throws Exception {
        MatchSchedule schedule = schedule("match-1", "Manchester United", "Chelsea");
        schedule.setSportteryMatchId("SPORTTERY-1");
        var originalSportteryOdds = new com.eason.worldcup.model.SportteryOdds(2.0, 3.0, 4.0, "old");
        schedule.setSportteryNormalOdds(originalSportteryOdds);
        var source = adapter.parse(new ObjectMapper().readTree("""
                [{
                  "event_id":"evt-1",
                  "match_link":"https://example.test/match/1",
                  "match_date":"2026-12-12 06:00:00 UTC",
                  "league_name":"England - Premier League",
                  "home_team":"Manchester United",
                  "away_team":"Chelsea",
                  "1x2_market":[{
                    "bookmaker_name":"Book A","1":"2.125","X":"3.40","2":"3.75",
                    "blocked_outcomes":["X"],"extra":"preserve"
                  }]
                }]
                """));
        var result = OddsHarvesterScheduleMatcher.integrate(source, List.of(schedule));

        assertEquals(1, result.matched());
        assertEquals(0, result.unmatched());
        assertEquals(0, result.ambiguous());
        assertEquals("evt-1", schedule.getOddsHarvesterMatchData().sourceEventId());
        assertNotNull(schedule.getOddsHarvesterMatchData().ingestedAt());
        assertEquals("2.125", schedule.getOddsHarvesterMatchData().bookmakers().get(0).home());
        assertTrue(schedule.getOddsHarvesterMatchData().rawJson().contains("evt-1"));
        assertTrue(schedule.getOddsHarvesterMatchData().bookmakers().get(0).rawJson().contains("extra"));
        assertSame(originalSportteryOdds, schedule.getSportteryNormalOdds());
    }

    @Test
    void refusesFuzzyTeamNamesAndDoesNotAttachToWrongFixture() throws Exception {
        MatchSchedule schedule = schedule("match-1", "Manchester City", "Chelsea");
        var source = adapter.parse(new ObjectMapper().readTree("""
                [{
                  "event_id":"evt-1","match_date":"2026-12-12",
                  "league_name":"Premier League",
                  "home_team":"Manchester United","away_team":"Chelsea",
                  "1x2_market":[]
                }]
                """));
        var result = OddsHarvesterScheduleMatcher.integrate(source, List.of(schedule));

        assertEquals(0, result.matched());
        assertEquals(1, result.unmatched());
        assertNull(schedule.getOddsHarvesterMatchData());
    }

    @Test
    void refusesAmbiguousScheduleCandidates() throws Exception {
        MatchSchedule first = schedule("match-1", "Manchester United", "Chelsea");
        MatchSchedule second = schedule("match-2", "Manchester United", "Chelsea");
        var source = adapter.parse(new ObjectMapper().readTree("""
                [{
                  "event_id":"evt-1","match_date":"2026-12-12",
                  "league_name":"Premier League",
                  "home_team":"Manchester United","away_team":"Chelsea",
                  "1x2_market":[]
                }]
                """));
        var result = OddsHarvesterScheduleMatcher.integrate(source, List.of(first, second));

        assertEquals(0, result.matched());
        assertEquals(1, result.ambiguous());
        assertNull(first.getOddsHarvesterMatchData());
        assertNull(second.getOddsHarvesterMatchData());
    }

    @Test
    void refusesCompetitionMismatch() throws Exception {
        MatchSchedule schedule = schedule("match-1", "Manchester United", "Chelsea");
        schedule.setCompetition(Competition.CHAMPIONS_LEAGUE);
        var source = adapter.parse(new ObjectMapper().readTree("""
                [{
                  "event_id":"evt-1","match_date":"2026-12-12",
                  "league_name":"Premier League",
                  "home_team":"Manchester United","away_team":"Chelsea",
                  "1x2_market":[]
                }]
                """));
        var result = OddsHarvesterScheduleMatcher.integrate(source, List.of(schedule));

        assertEquals(0, result.matched());
        assertEquals(1, result.unmatched());
    }


    @Test
    void refusesTwoSourceEventsCompetingForTheSameSchedule() throws Exception {
        MatchSchedule schedule = schedule("match-1", "Manchester United", "Chelsea");
        var source = adapter.parse(new ObjectMapper().readTree("""
                [
                  {"event_id":"evt-1","match_date":"2026-12-12","league_name":"Premier League",
                   "home_team":"Manchester United","away_team":"Chelsea","1x2_market":[]},
                  {"event_id":"evt-2","match_date":"2026-12-12","league_name":"Premier League",
                   "home_team":"Manchester United","away_team":"Chelsea","1x2_market":[]}
                ]
                """));
        var result = OddsHarvesterScheduleMatcher.integrate(source, List.of(schedule));

        assertEquals(0, result.matched());
        assertEquals(2, result.duplicateTargets());
        assertNull(schedule.getOddsHarvesterMatchData());
    }

    private MatchSchedule schedule(String id, String home, String away) {
        MatchSchedule schedule = new MatchSchedule();
        schedule.setMatchId(id);
        schedule.setCompetition(Competition.PREMIER_LEAGUE);
        schedule.setMatchDate(LocalDate.of(2026, 12, 12));
        schedule.setKickoffTime(LocalTime.of(14, 0));
        schedule.setHomeTeamEn(home);
        schedule.setAwayTeamEn(away);
        schedule.setHomeTeamCn(home);
        schedule.setAwayTeamCn(away);
        return schedule;
    }
}
