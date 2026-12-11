package com.eason.worldcup.service;

import com.eason.worldcup.integration.oddsharvester.OddsHarvesterJsonAdapter;
import com.eason.worldcup.model.Competition;
import com.eason.worldcup.model.MatchSchedule;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DataRepositoryOddsHarvesterIntegrationTest {
    @Test
    void repositoryEntryPointAttachesEuropeanOddsWithoutReplacingSportteryData() throws Exception {
        DataRepository repository = new DataRepository(null, null, null, null, null, null);
        MatchSchedule schedule = new MatchSchedule();
        schedule.setMatchId("canonical-1");
        schedule.setCompetition(Competition.PREMIER_LEAGUE);
        schedule.setMatchDate(LocalDate.of(2026, 12, 12));
        schedule.setHomeTeamEn("Manchester United");
        schedule.setAwayTeamEn("Chelsea");
        schedule.setHomeTeamCn("Manchester United");
        schedule.setAwayTeamCn("Chelsea");
        var sporttery = new com.eason.worldcup.model.SportteryOdds(1.9, 3.2, 4.1, "sporttery");
        schedule.setSportteryNormalOdds(sporttery);
        ReflectionTestUtils.setField(repository, "schedules", List.of(schedule));

        OddsHarvesterJsonAdapter adapter = new OddsHarvesterJsonAdapter(new ObjectMapper());
        var source = adapter.parse(new ObjectMapper().readTree("""
                [{
                  "event_id":"odds-event-1",
                  "match_date":"2026-12-12",
                  "league_name":"Premier League",
                  "home_team":"Manchester United",
                  "away_team":"Chelsea",
                  "1x2_market":[{
                    "bookmaker_name":"Book A","1":"2.05","X":"3.30","2":"3.80"
                  }]
                }]
                """));

        var result = repository.integrateOddsHarvesterMatches(source);

        assertEquals(1, result.matched());
        assertEquals("odds-event-1", repository.getSchedules().get(0)
                .getOddsHarvesterMatchData().sourceEventId());
        assertEquals("2.05", repository.getSchedules().get(0)
                .getOddsHarvesterMatchData().bookmakers().get(0).home());
        assertSame(sporttery, repository.getSchedules().get(0).getSportteryNormalOdds());
    }
}
