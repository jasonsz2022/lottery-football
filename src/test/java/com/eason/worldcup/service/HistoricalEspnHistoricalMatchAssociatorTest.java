package com.eason.worldcup.service;

import com.eason.worldcup.model.HistoricalMatch;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class HistoricalEspnHistoricalMatchAssociatorTest {

    private final HistoricalEspnHistoricalMatchAssociator associator =
            new HistoricalEspnHistoricalMatchAssociator();

    private HistoricalEspnIdentityEvidenceParser.Evidence evidence(String id, LocalDate date) {
        return new HistoricalEspnIdentityEvidenceParser.Evidence(id, date, "100", "200", "a".repeat(64));
    }

    private HistoricalMatch match(String sourceId, LocalDate date) {
        HistoricalMatch match = new HistoricalMatch();
        match.setSourceMatchId(sourceId);
        match.setMatchDate(date);
        match.setHomeTeam("Names are deliberately irrelevant");
        match.setAwayTeam("Names are deliberately irrelevant");
        return match;
    }

    @Test
    void matchesOnlyExactEspnSourceIdAndExactDate() {
        HistoricalMatch expected = match("ESPN-401", LocalDate.of(2024, 5, 1));
        var result = associator.associate(
                List.of(evidence("401", LocalDate.of(2024, 5, 1))),
                List.of(expected, match("ESPN-0401", LocalDate.of(2024, 5, 1))))
                .get(0);
        assertEquals(HistoricalEspnHistoricalMatchAssociator.Status.MATCHED, result.status());
        assertSame(expected, result.historicalMatch());
    }

    @Test
    void failsClosedForMissingDuplicateAndDateMismatchedRows() {
        var evidence = List.of(
                evidence("missing", LocalDate.of(2024, 5, 1)),
                evidence("duplicate", LocalDate.of(2024, 5, 1)),
                evidence("wrong-date", LocalDate.of(2024, 5, 1)));
        var rows = List.of(
                match("ESPN-duplicate", LocalDate.of(2024, 5, 1)),
                match("ESPN-duplicate", LocalDate.of(2024, 5, 1)),
                match("ESPN-wrong-date", LocalDate.of(2024, 5, 2)));
        var results = associator.associate(evidence, rows);
        assertEquals(HistoricalEspnHistoricalMatchAssociator.Status.NO_EXACT_SOURCE_ID, results.get(0).status());
        assertEquals(HistoricalEspnHistoricalMatchAssociator.Status.AMBIGUOUS_SOURCE_ID, results.get(1).status());
        assertEquals(HistoricalEspnHistoricalMatchAssociator.Status.DATE_MISMATCH, results.get(2).status());
        results.forEach(result -> assertNull(result.historicalMatch()));
    }

    @Test
    void ignoresNonEspnAndNeverUsesTeamNamesAsFallback() {
        var result = associator.associate(
                List.of(evidence("123", LocalDate.of(2024, 5, 1))),
                List.of(match("FOTMOB-123", LocalDate.of(2024, 5, 1))))
                .get(0);
        assertEquals(HistoricalEspnHistoricalMatchAssociator.Status.NO_EXACT_SOURCE_ID, result.status());
    }
}
