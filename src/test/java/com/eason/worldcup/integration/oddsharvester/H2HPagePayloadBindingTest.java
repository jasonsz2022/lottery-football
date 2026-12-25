package com.eason.worldcup.integration.oddsharvester;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class H2HPagePayloadBindingTest {
    private static final TrustedH2HHistoryImporter.SourceResult VALID =
            new TrustedH2HHistoryImporter.SourceResult(
                    "provider-h1", "h1", "r1", "league", LocalDate.of(2026, 8, 24),
                    "team-a", "team-b", 2, 1,
                    "{\"fixtureId\":\"h1\",\"score\":[2,1]}");

    @Test
    void rejectsMalformedDuplicateKeysAndTrailingTokensInIndividualRecordPayload() {
        assertEquals("RAW_RESULT_JSON_INVALID", H2HPagePayloadBinding.rejectionReason(
                "{\"results\":[{\"fixtureId\":\"h1\",\"score\":[2,1]}]}",
                List.of(withRawPayload("{\"fixtureId\":\"h1\",\"fixtureId\":\"h1\",\"score\":[2,1]}")), null, null));

        assertEquals("RAW_RESULT_JSON_INVALID", H2HPagePayloadBinding.rejectionReason(
                "{\"results\":[{\"fixtureId\":\"h1\",\"score\":[2,1]}]}",
                List.of(withRawPayload("{\"fixtureId\":\"h1\",\"score\":[2,1]} {}")), null, null));

        assertEquals("RAW_RESULT_JSON_INVALID", H2HPagePayloadBinding.rejectionReason(
                "{\"results\":[{\"fixtureId\":\"h1\",\"score\":[2,1]}]}",
                List.of(withRawPayload("{")), null, null));
    }

    @Test
    void rejectsNullOrBlankRawRecordAsUnparsedPageResult() {
        String page = "{\"results\":[{\"fixtureId\":\"h1\",\"score\":[2,1]}]}";

        assertEquals("PAGE_RESULT_NOT_PARSED",
                H2HPagePayloadBinding.rejectionReason(page, Arrays.asList((TrustedH2HHistoryImporter.SourceResult) null), null, null));

        assertEquals("PAGE_RESULT_NOT_PARSED",
                H2HPagePayloadBinding.rejectionReason(page, List.of(withRawPayload("   ")), null, null));
    }

    private static TrustedH2HHistoryImporter.SourceResult withRawPayload(String rawPayload) {
        return new TrustedH2HHistoryImporter.SourceResult(
                VALID.sourceFixtureId(), VALID.fixtureId(), VALID.sourceRecordId(),
                VALID.competitionId(), VALID.date(), VALID.homeTeamId(), VALID.awayTeamId(),
                VALID.homeScore(), VALID.awayScore(), rawPayload);
    }
}
