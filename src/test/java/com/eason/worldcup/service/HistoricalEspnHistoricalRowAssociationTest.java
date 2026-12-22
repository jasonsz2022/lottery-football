package com.eason.worldcup.service;

import com.eason.worldcup.model.HistoricalMatch;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class HistoricalEspnHistoricalRowAssociationTest {

    private final HistoricalEspnHistoricalMatchAssociator associator =
            new HistoricalEspnHistoricalMatchAssociator();

    private final HistoricalEspnIdentityEvidenceParser.Evidence evidence =
            new HistoricalEspnIdentityEvidenceParser.Evidence("430293", LocalDate.of(2020, 1, 1),
                    "espn-home-17", "espn-away-29", "a".repeat(64));

    @Test
    void associatesOnlyExactSourceIdAndDateAndPreservesHomeAwayOrientation() {
        var result = associator.associateHistoricalRows(
                List.of(row("ESPN-430293", LocalDate.of(2020, 1, 1))), List.of(evidence)).get(0);

        assertEquals(HistoricalEspnHistoricalMatchAssociator.HistoricalRowStatus.EXACT_FIXTURE_MATCH,
                result.status());
        assertEquals("espn-home-17", result.homeTeamProviderId());
        assertEquals("espn-away-29", result.awayTeamProviderId());
        assertEquals("430293", result.eventId());
        assertEquals("a".repeat(64), result.sourcePayloadSha256());
    }

    @Test
    void rejectsDateMismatchAndExposesNoProviderIds() {
        var result = associator.associateHistoricalRows(
                List.of(row("ESPN-430293", LocalDate.of(2020, 1, 2))), List.of(evidence)).get(0);
        assertEquals(HistoricalEspnHistoricalMatchAssociator.HistoricalRowStatus.DATE_MISMATCH, result.status());
        assertNull(result.homeTeamProviderId());
        assertNull(result.awayTeamProviderId());
    }

    @Test
    void rejectsDuplicateEvidenceAndDuplicateHistoricalSourceIds() {
        var duplicateEvidence = associator.associateHistoricalRows(
                List.of(row("ESPN-430293", LocalDate.of(2020, 1, 1))), List.of(evidence, evidence)).get(0);
        assertEquals(HistoricalEspnHistoricalMatchAssociator.HistoricalRowStatus.DUPLICATE_EVIDENCE,
                duplicateEvidence.status());

        var duplicateRows = associator.associateHistoricalRows(List.of(
                row("ESPN-430293", LocalDate.of(2020, 1, 1)),
                row("ESPN-430293", LocalDate.of(2020, 1, 1))), List.of(evidence));
        assertTrue(duplicateRows.stream().allMatch(result ->
                result.status() == HistoricalEspnHistoricalMatchAssociator.HistoricalRowStatus
                        .DUPLICATE_HISTORICAL_SOURCE_ID));
        assertTrue(duplicateRows.stream().allMatch(result -> result.homeTeamProviderId() == null));
    }

    @Test
    void rejectsNonEspnMalformedMissingDateAndMissingEvidence() {
        var results = associator.associateHistoricalRows(List.of(
                row("EXCEL-430293", LocalDate.of(2020, 1, 1)),
                row("ESPN-", LocalDate.of(2020, 1, 1)),
                row("ESPN-430293", null),
                row("ESPN-430294", LocalDate.of(2020, 1, 1))), List.of(evidence));

        assertEquals(HistoricalEspnHistoricalMatchAssociator.HistoricalRowStatus.NON_ESPN_SOURCE_ID,
                results.get(0).status());
        assertEquals(HistoricalEspnHistoricalMatchAssociator.HistoricalRowStatus.INVALID_ESPN_SOURCE_ID,
                results.get(1).status());
        assertEquals(HistoricalEspnHistoricalMatchAssociator.HistoricalRowStatus.MISSING_DATE,
                results.get(2).status());
        assertEquals(HistoricalEspnHistoricalMatchAssociator.HistoricalRowStatus.MISSING_EVIDENCE,
                results.get(3).status());
    }

    @Test
    void resultIsImmutableAndNeverUsesDisplayNames() {
        var results = associator.associateHistoricalRows(
                List.of(row("ESPN-430293", LocalDate.of(2020, 1, 1))), List.of(evidence));
        assertThrows(UnsupportedOperationException.class, results::clear);
        assertEquals("different home display name", row("ESPN-430293", LocalDate.of(2020, 1, 1)).getHomeTeam());
    }

    private HistoricalMatch row(String id, LocalDate date) {
        HistoricalMatch row = new HistoricalMatch();
        row.setSourceMatchId(id);
        row.setMatchDate(date);
        row.setHomeTeam("different home display name");
        row.setAwayTeam("different away display name");
        return row;
    }
}
