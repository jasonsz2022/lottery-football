package com.eason.worldcup.integration.oddsharvester.historical;

import com.eason.worldcup.model.HistoricalMatch;
import org.junit.jupiter.api.Test;
import java.time.LocalDate;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class HistoricalEspnHistoricalMatchAssociatorTest {
    private final HistoricalEspnHistoricalMatchAssociator associator = new HistoricalEspnHistoricalMatchAssociator();
    private final HistoricalEspnIdentityEvidenceParser.Evidence evidence =
            new HistoricalEspnIdentityEvidenceParser.Evidence("ESPN", "430293", "espn-home-17",
                    "espn-away-29", LocalDate.of(2020, 1, 1), "a".repeat(64));

    @Test void associatesExactFixtureIdAndDateAndPreservesOrientation() {
        var result = associator.associate(List.of(row("ESPN-430293", LocalDate.of(2020, 1, 1))),
                List.of(evidence)).get(0);
        assertEquals(HistoricalEspnHistoricalMatchAssociator.Status.EXACT_FIXTURE_MATCH, result.status());
        assertEquals("espn-home-17", result.homeTeamProviderId());
        assertEquals("espn-away-29", result.awayTeamProviderId());
        assertEquals("430293", result.eventId());
    }

    @Test void rejectsDateMismatch() {
        var result = associator.associate(List.of(row("ESPN-430293", LocalDate.of(2020, 1, 2))),
                List.of(evidence)).get(0);
        assertEquals(HistoricalEspnHistoricalMatchAssociator.Status.DATE_MISMATCH, result.status());
        assertNull(result.homeTeamProviderId());
    }

    @Test void rejectsMissingEvidence() {
        var result = associator.associate(List.of(row("ESPN-430293", LocalDate.of(2020, 1, 1))),
                List.of()).get(0);
        assertEquals(HistoricalEspnHistoricalMatchAssociator.Status.MISSING_EVIDENCE, result.status());
    }

    @Test void rejectsDuplicateArchivedEvidence() {
        var result = associator.associate(List.of(row("ESPN-430293", LocalDate.of(2020, 1, 1))),
                List.of(evidence, evidence)).get(0);
        assertEquals(HistoricalEspnHistoricalMatchAssociator.Status.DUPLICATE_EVIDENCE, result.status());
    }

    @Test void rejectsDuplicateHistoricalSourceIds() {
        var results = associator.associate(List.of(
                row("ESPN-430293", LocalDate.of(2020, 1, 1)),
                row("ESPN-430293", LocalDate.of(2020, 1, 1))), List.of(evidence));
        assertEquals(2, results.size());
        assertTrue(results.stream().allMatch(r ->
                r.status() == HistoricalEspnHistoricalMatchAssociator.Status.DUPLICATE_HISTORICAL_SOURCE_ID));
    }

    @Test void rejectsGeneratedExcelIds() {
        var result = associator.associate(List.of(row("EXCEL-430293", LocalDate.of(2020, 1, 1))),
                List.of(evidence)).get(0);
        assertEquals(HistoricalEspnHistoricalMatchAssociator.Status.NON_ESPN_SOURCE_ID, result.status());
    }

    @Test void rejectsBlankAndMalformedEspnIds() {
        var results = associator.associate(List.of(row(" ", LocalDate.of(2020, 1, 1)),
                row("ESPN-", LocalDate.of(2020, 1, 1))), List.of(evidence));
        assertEquals(HistoricalEspnHistoricalMatchAssociator.Status.MISSING_SOURCE_MATCH_ID,
                results.get(0).status());
        assertEquals(HistoricalEspnHistoricalMatchAssociator.Status.INVALID_ESPN_SOURCE_ID,
                results.get(1).status());
    }

    @Test void rejectsMissingDate() {
        var result = associator.associate(List.of(row("ESPN-430293", null)), List.of(evidence)).get(0);
        assertEquals(HistoricalEspnHistoricalMatchAssociator.Status.MISSING_DATE, result.status());
    }

    @Test void resultIsImmutable() {
        var results = associator.associate(List.of(row("ESPN-430293", LocalDate.of(2020, 1, 1))),
                List.of(evidence));
        assertThrows(UnsupportedOperationException.class, results::clear);
    }

    private HistoricalMatch row(String id, LocalDate date) {
        HistoricalMatch row = new HistoricalMatch();
        row.setSourceMatchId(id);
        row.setMatchDate(date);
        row.setHomeTeam("display-only-home");
        row.setAwayTeam("display-only-away");
        return row;
    }
}
