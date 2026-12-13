package com.eason.worldcup.integration.oddsharvester.historical;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class HistoricalEspnIdentityEvidenceParserTest {

    private final HistoricalEspnIdentityEvidenceParser parser =
            new HistoricalEspnIdentityEvidenceParser(new ObjectMapper());

    @Test
    void extractsExactEventAndOrientedProviderTeamIds() {
        Map<String, HistoricalEspnIdentityEvidenceParser.Evidence> result =
                parser.parse(payload());

        var evidence = result.get("430293");
        assertNotNull(evidence);
        assertEquals("ESPN", evidence.provider());
        assertEquals("430293", evidence.eventId());
        assertEquals("team-home-17", evidence.homeTeamProviderId());
        assertEquals("team-away-29", evidence.awayTeamProviderId());
        assertEquals("2020-01-01", evidence.eventDate().toString());
        assertEquals(64, evidence.sourcePayloadSha256().length());
    }

    @Test
    void keepsEmptyEventListEmpty() {
        assertTrue(parser.parse("{\"events\":[]}").isEmpty());
    }

    @Test
    void rejectsMissingEventIdRatherThanGuessingFromNames() {
        String json = payload().replace("\"id\": \"430293\",", "");
        assertThrows(IllegalArgumentException.class, () -> parser.parse(json));
    }

    @Test
    void rejectsMissingTeamIdRatherThanUsingDisplayName() {
        String json = payload()
                .replace("\"id\": \"team-home-17\",", "")
                .replace("\"id\": \"competitor-home\",", "");
        assertThrows(IllegalArgumentException.class, () -> parser.parse(json));
    }

    @Test
    void rejectsMissingHomeAwayOrientation() {
        String json = payload().replace("\"homeAway\": \"home\",", "");
        assertThrows(IllegalArgumentException.class, () -> parser.parse(json));
    }

    @Test
    void rejectsDuplicateEventIdsInOneEvidenceBatch() {
        String event = """
                {
                  "id": "430293",
                  "date": "2020-01-01T12:00:00Z",
                  "competitions": [{
                    "competitors": [
                      {"id": "home", "homeAway": "home", "team": {"id": "team-home-17"}},
                      {"id": "away", "homeAway": "away", "team": {"id": "team-away-29"}}
                    ]
                  }]
                }
                """;
        String duplicate = "{\"events\":[" + event + "," + event + "]}";
        assertThrows(IllegalArgumentException.class, () -> parser.parse(duplicate));
    }

    @Test
    void doesNotTreatProviderEventIdAsEitherTeamId() {
        var evidence = parser.parse(payload()).get("430293");
        assertNotEquals(evidence.eventId(), evidence.homeTeamProviderId());
        assertNotEquals(evidence.eventId(), evidence.awayTeamProviderId());
    }

    private String payload() {
        return """
                {
                  "events": [{
                    "id": "430293",
                    "date": "2020-01-01T12:00:00Z",
                    "competitions": [{
                      "competitors": [
                        {
                          "id": "competitor-home",
                          "homeAway": "home",
                          "team": {"id": "team-home-17", "displayName": "Home Example"}
                        },
                        {
                          "id": "competitor-away",
                          "homeAway": "away",
                          "team": {"id": "team-away-29", "displayName": "Away Example"}
                        }
                      ]
                    }]
                  }]
                }
                """;
    }
}
