package com.eason.worldcup.service;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class HistoricalEspnIdentityEvidenceParserTest {

    private final HistoricalEspnIdentityEvidenceParser parser = new HistoricalEspnIdentityEvidenceParser();

    @Test
    void parsesExactEventDateAndHomeAwayProviderIdsAndHashesRawPayload() throws Exception {
        String payload = """
                {"events":[{"id":"401234567","date":"2024-05-01T18:00:00Z","competitions":[{"competitors":[
                {"homeAway":"away","team":{"id":"200","displayName":"Away"}},
                {"homeAway":"home","team":{"id":"100","displayName":"Home"}}
                ]}]}]}
                """;
        var evidence = parser.parse(payload).get(0);
        assertEquals("401234567", evidence.eventId());
        assertEquals("2024-05-01", evidence.eventDate().toString());
        assertEquals("100", evidence.homeTeamProviderId());
        assertEquals("200", evidence.awayTeamProviderId());
        assertEquals(64, evidence.payloadSha256().length());
    }

    @Test
    void allowsEmptyEventsArray() throws Exception {
        assertTrue(parser.parse("{\"events\":[]}").isEmpty());
    }

    @Test
    void rejectsDuplicateEventIdsAsWholePayload() {
        String event = """
                {"id":"1","date":"2024-01-01T00:00:00Z","competitions":[{"competitors":[
                {"homeAway":"home","team":{"id":"10"}},{"homeAway":"away","team":{"id":"20"}}
                ]}]}
                """;
        assertThrows(IOException.class, () -> parser.parse("{\"events\":[" + event + "," + event + "]}"));
    }

    @Test
    void rejectsMissingOrientationAndDuplicateOrientation() {
        String payload = """
                {"events":[{"id":"1","date":"2024-01-01T00:00:00Z","competitions":[{"competitors":[
                {"homeAway":"home","team":{"id":"10"}},{"homeAway":"neutral","team":{"id":"20"}}
                ]}]}]}
                """;
        assertThrows(IOException.class, () -> parser.parse(payload));
    }

    @Test
    void rejectsMissingOrSameTeamIds() {
        String missing = """
                {"events":[{"id":"1","date":"2024-01-01T00:00:00Z","competitions":[{"competitors":[
                {"homeAway":"home","team":{}},{"homeAway":"away","team":{"id":"20"}}
                ]}]}]}
                """;
        String same = """
                {"events":[{"id":"1","date":"2024-01-01T00:00:00Z","competitions":[{"competitors":[
                {"homeAway":"home","team":{"id":"20"}},{"homeAway":"away","team":{"id":"20"}}
                ]}]}]}
                """;
        assertThrows(IOException.class, () -> parser.parse(missing));
        assertThrows(IOException.class, () -> parser.parse(same));
    }

    @Test
    void rejectsAmbiguousCompetitorCount() {
        String payload = """
                {"events":[{"id":"1","date":"2024-01-01T00:00:00Z","competitions":[{"competitors":[
                {"homeAway":"home","team":{"id":"10"}},{"homeAway":"away","team":{"id":"20"}},
                {"homeAway":"away","team":{"id":"30"}}
                ]}]}]}
                """;
        assertThrows(IOException.class, () -> parser.parse(payload));
    }
}
