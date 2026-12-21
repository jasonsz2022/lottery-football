package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.*;
import com.eason.worldcup.integration.oddsharvester.persistence.*;
import com.eason.worldcup.model.MatchSchedule;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class EuropeanOddsMovementInputAssemblerTest {
    private static final Instant CAPTURED = Instant.parse("2026-01-04T18:00:00Z");
    private static final String OPENING = "2026-01-04T10:00:00Z";
    private static final String HISTORY = "2026-01-04T10:05:00Z";
    @TempDir Path directory;

    private EuropeanOddsQuoteRecord quote(String id, String bookmakerId, String marketKey,
            EuropeanOddsQuoteType type, String outcome, String odds, String sourceTime) {
        EuropeanOddsSourceTimestamp timestamp = sourceTime == null ? null
                : new EuropeanOddsTimestampParser(Set.of("UTC")).parse(sourceTime, "UTC");
        return new EuropeanOddsQuoteRecord(id, "", "SRC-1",
                new EuropeanBookmakerIdentity(bookmakerId, bookmakerId, bookmakerId, "", "registry-v1"),
                marketKey, OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "", outcome, type,
                new BigDecimal(odds), timestamp, CAPTURED, "payload.json", "{}");
    }

    private List<EuropeanOddsQuoteRecord> complete(String bookmakerId, String marketKey) {
        List<EuropeanOddsQuoteRecord> rows = new ArrayList<>();
        rows.add(quote("o1-" + bookmakerId, bookmakerId, marketKey, EuropeanOddsQuoteType.OPENING, "1", "2.10", OPENING));
        rows.add(quote("ox-" + bookmakerId, bookmakerId, marketKey, EuropeanOddsQuoteType.OPENING, "X", "3.20", OPENING));
        rows.add(quote("o2-" + bookmakerId, bookmakerId, marketKey, EuropeanOddsQuoteType.OPENING, "2", "3.40", OPENING));
        rows.add(quote("h1-" + bookmakerId, bookmakerId, marketKey, EuropeanOddsQuoteType.HISTORY, "1", "2.00", HISTORY));
        rows.add(quote("hx-" + bookmakerId, bookmakerId, marketKey, EuropeanOddsQuoteType.HISTORY, "X", "3.30", HISTORY));
        rows.add(quote("h2-" + bookmakerId, bookmakerId, marketKey, EuropeanOddsQuoteType.HISTORY, "2", "3.60", HISTORY));
        return rows;
    }

    private EuropeanOddsMovementInputAssembler assembler(List<EuropeanOddsQuoteRecord> rows) throws Exception {
        var archive = new EuropeanOddsBatchArchive(new ObjectMapper(), directory);
        String payload = "[{\\"event_id\\":\\"SRC-1\\","
                + "\\"home_team\\":\\"Manchester City\\","
                + "\\"away_team\\":\\"Chelsea\\","
                + "\\"match_date\\":\\"2026-01-04 17:30:00 UTC\\","
                + "\\"1x2_market\\":[]}]";
        archive.append(new EuropeanOddsImportBatch("batch-1", "OddsHarvester", "test-version",
                CAPTURED.plusSeconds(1), CAPTURED, "payload.json", "", payload, rows));
        var schedule = new MatchSchedule();
        schedule.setMatchId("APP-1");
        schedule.setMatchDate(LocalDate.parse("2026-01-04"));
        schedule.setHomeTeamEn("Manchester City");
        schedule.setAwayTeamEn("Chelsea");
        schedule.setKickoffTime(LocalTime.of(17, 30));
        return new EuropeanOddsMovementInputAssembler(new EuropeanOddsQuoteQueryService(archive));
    }

    private EuropeanOddsMovementInputAssembler.Assembly assemble(
            List<EuropeanOddsQuoteRecord> rows) throws Exception {
        return assembler(rows).assemble("APP-1", List.of(schedule()), List.of("bookmaker:a"));
    }

    private MatchSchedule schedule() {
        var schedule = new MatchSchedule();
        schedule.setMatchId("APP-1");
        schedule.setMatchDate(LocalDate.parse("2026-01-04"));
        schedule.setHomeTeamEn("Manchester City");
        schedule.setAwayTeamEn("Chelsea");
        schedule.setKickoffTime(LocalTime.of(17, 30));
        return schedule;
    }

    @Test
    void assemblesOnlyCompleteSourceTimedOpeningAndMovementSnapshots() throws Exception {
        var result = assemble(complete("bookmaker:a", "market-1"));

        assertEquals(1, result.bookmakerSeries().size());
        assertTrue(result.bookmakerSeries().get(0).openingTimeVerified());
        assertEquals(Instant.parse(OPENING), result.bookmakerSeries().get(0).actualOpeningAt());
        assertEquals(1, result.bookmakerSeries().get(0).observations().size());
        assertEquals(EuropeanOddsMovementInputAssembler.EvidenceStatus.READY, result.evidence().get(0).status());
    }

    @Test
    void rejectsIncompleteMovementSnapshotInsteadOfSilentlyDroppingIt() throws Exception {
        var rows = complete("bookmaker:a", "market-1");
        rows.removeIf(row -> row.quoteType() == EuropeanOddsQuoteType.HISTORY && !"1".equals(row.outcomeKey()));

        var result = assemble(rows);

        assertEquals(EuropeanOddsMovementInputAssembler.EvidenceStatus.INCOMPLETE_MOVEMENT,
                result.evidence().get(0).status());
        assertFalse(result.bookmakerSeries().get(0).openingTimeVerified());
        assertTrue(result.bookmakerSeries().get(0).observations().isEmpty());
    }

    @Test
    void rejectsMovementQuotesWithoutVerifiedSourceTime() throws Exception {
        var rows = complete("bookmaker:a", "market-1");
        rows.removeIf(row -> row.quoteType() == EuropeanOddsQuoteType.HISTORY);
        rows.add(quote("h1-unresolved", "bookmaker:a", "market-1", EuropeanOddsQuoteType.CURRENT,
                "1", "2.00", null));

        var result = assemble(rows);

        assertEquals(EuropeanOddsMovementInputAssembler.EvidenceStatus.MOVEMENT_TIME_UNVERIFIED,
                result.evidence().get(0).status());
    }

    @Test
    void rejectsMultipleOpeningSnapshotsRatherThanChoosingTheEarliestSilently() throws Exception {
        var rows = complete("bookmaker:a", "market-1");
        rows.add(quote("o1-later", "bookmaker:a", "market-1", EuropeanOddsQuoteType.OPENING,
                "1", "2.05", "2026-01-04T10:01:00Z"));
        rows.add(quote("ox-later", "bookmaker:a", "market-1", EuropeanOddsQuoteType.OPENING,
                "X", "3.25", "2026-01-04T10:01:00Z"));
        rows.add(quote("o2-later", "bookmaker:a", "market-1", EuropeanOddsQuoteType.OPENING,
                "2", "3.45", "2026-01-04T10:01:00Z"));

        var result = assemble(rows);

        assertEquals(EuropeanOddsMovementInputAssembler.EvidenceStatus.MULTIPLE_OPENING_SNAPSHOTS,
                result.evidence().get(0).status());
    }

    @Test
    void rejectsMissingIncompleteConflictingAndAmbiguousOpeningEvidence() throws Exception {
        var completeRows = complete("bookmaker:a", "market-1");
        var noOpening = completeRows.stream()
                .filter(row -> row.quoteType() != EuropeanOddsQuoteType.OPENING).toList();
        assertEquals(EuropeanOddsMovementInputAssembler.EvidenceStatus.MISSING_OPENING,
                assemble(noOpening).evidence().get(0).status());

        var incompleteOpening = completeRows.stream()
                .filter(row -> row.quoteType() != EuropeanOddsQuoteType.OPENING || "1".equals(row.outcomeKey()))
                .toList();
        assertEquals(EuropeanOddsMovementInputAssembler.EvidenceStatus.INCOMPLETE_OPENING,
                assemble(incompleteOpening).evidence().get(0).status());

        var conflict = new ArrayList<>(completeRows);
        conflict.add(quote("o1-conflict", "bookmaker:a", "market-1", EuropeanOddsQuoteType.OPENING,
                "1", "2.30", OPENING));
        assertEquals(EuropeanOddsMovementInputAssembler.EvidenceStatus.CONFLICTING_QUOTES,
                assemble(conflict).evidence().get(0).status());

        var ambiguous = new ArrayList<>(completeRows);
        ambiguous.add(quote("h1-other-market", "bookmaker:a", "market-2", EuropeanOddsQuoteType.HISTORY,
                "1", "2.00", HISTORY));
        assertEquals(EuropeanOddsMovementInputAssembler.EvidenceStatus.AMBIGUOUS_MARKET,
                assemble(ambiguous).evidence().get(0).status());
    }
}
