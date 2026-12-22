package com.eason.worldcup.service;

import com.eason.worldcup.model.Competition;
import com.eason.worldcup.model.MatchSchedule;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.*;

class EspnProviderIdentityRetentionTest {

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    @Test
    void clubEspnParserRetainsProviderScopedHomeAwayIdsAndJsonCompatibility() throws Exception {
        ClubCompetitionScheduleUpdater updater = new ClubCompetitionScheduleUpdater(objectMapper);
        JsonNode event = objectMapper.readTree(eventJson("401999001", "home-espn-1", "away-espn-2"));

        MatchSchedule schedule = updater.parseEspnEvent(event, Competition.WORLD_CUP, ZoneId.of("UTC"));

        assertNotNull(schedule);
        assertEquals("ESPN", schedule.getHomeTeamProvider());
        assertEquals("home-espn-1", schedule.getHomeTeamProviderId());
        assertEquals("ESPN", schedule.getAwayTeamProvider());
        assertEquals("away-espn-2", schedule.getAwayTeamProviderId());

        MatchSchedule restored = objectMapper.readValue(objectMapper.writeValueAsBytes(schedule), MatchSchedule.class);
        assertEquals("home-espn-1", restored.getHomeTeamProviderId());
        assertEquals("away-espn-2", restored.getAwayTeamProviderId());

        MatchSchedule legacy = objectMapper.readValue(
                "{\"competition\":\"WORLD_CUP\",\"matchId\":\"legacy-1\"}", MatchSchedule.class);
        assertNull(legacy.getHomeTeamProviderId());
        assertNull(legacy.getAwayTeamProviderId());
    }

    @Test
    void worldCupAndChampionsLeagueConversionsRetainProviderIds() throws Exception {
        EspnScheduleUpdater updater = new EspnScheduleUpdater(objectMapper);
        JsonNode event = objectMapper.readTree(eventJson("401999002", "10001", "10002"));
        Object remote = ReflectionTestUtils.invokeMethod(updater, "parseEvent", event, ZoneId.of("UTC"));

        MatchSchedule worldCup = ReflectionTestUtils.invokeMethod(updater, "toSchedule", remote);
        MatchSchedule championsLeague = ReflectionTestUtils.invokeMethod(
                updater, "toChampionsLeagueSchedule", remote, "ESPN-UCL-401999002");

        assertEquals("ESPN", worldCup.getHomeTeamProvider());
        assertEquals("10001", worldCup.getHomeTeamProviderId());
        assertEquals("10002", worldCup.getAwayTeamProviderId());
        assertEquals("ESPN", championsLeague.getAwayTeamProvider());
        assertEquals("10001", championsLeague.getHomeTeamProviderId());
        assertEquals("10002", championsLeague.getAwayTeamProviderId());
    }

    @Test
    void incompleteLaterPayloadDoesNotErasePreviouslyRetainedProviderIds() throws Exception {
        EspnScheduleUpdater updater = new EspnScheduleUpdater(objectMapper);
        JsonNode event = objectMapper.readTree(eventJson("401999003", "home-keep", "away-keep"));
        Object remote = ReflectionTestUtils.invokeMethod(updater, "parseEvent", event, ZoneId.of("UTC"));

        MatchSchedule existing = new MatchSchedule();
        ReflectionTestUtils.invokeMethod(updater, "applyRemoteMatch", existing, remote);
        assertEquals("home-keep", existing.getHomeTeamProviderId());
        assertEquals("away-keep", existing.getAwayTeamProviderId());

        JsonNode idlessEvent = objectMapper.readTree(eventJson("401999004", null, null));
        Object idlessRemote = ReflectionTestUtils.invokeMethod(updater, "parseEvent", idlessEvent, ZoneId.of("UTC"));
        ReflectionTestUtils.invokeMethod(updater, "applyRemoteMatch", existing, idlessRemote);

        assertEquals("home-keep", existing.getHomeTeamProviderId());
        assertEquals("away-keep", existing.getAwayTeamProviderId());
    }

    private String eventJson(String eventId, String homeId, String awayId) {
        String homeTeam = homeId == null ? "{\"displayName\":\"Home Team\"}"
                : "{\"id\":\"" + homeId + "\",\"displayName\":\"Home Team\"}";
        String awayTeam = awayId == null ? "{\"displayName\":\"Away Team\"}"
                : "{\"id\":\"" + awayId + "\",\"displayName\":\"Away Team\"}";
        return """
                {
                  "id": "%s",
                  "date": "2026-12-14T18:00:00Z",
                  "status": {"type": {"completed": false, "state": "pre"}},
                  "competitions": [{
                    "competitors": [
                      {"homeAway": "home", "team": %s},
                      {"homeAway": "away", "team": %s}
                    ]
                  }]
                }
                """.formatted(eventId, homeTeam, awayTeam);
    }
}
