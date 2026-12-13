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
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class EuropeanOddsMovementInputAssemblerTest {
    @TempDir Path directory;

    private final ObjectMapper mapper = new ObjectMapper();
    private final EuropeanOddsTimestampParser timestamps = new EuropeanOddsTimestampParser(Set.of("UTC"));
    private final Instant capture = Instant.parse("2026-01-04T18:00:00Z");

    private EuropeanOddsMatchAwareQuoteQueryService queryService() {
        var archive = new EuropeanOddsBatchArchive(mapper, directory);
        return new EuropeanOddsMatchAwareQuoteQueryService(
                archive, new OddsHarvesterJsonAdapter(mapper), mapper, new OddsHarvesterMatchMatcher());
    }

    private MatchSchedule schedule() {
        MatchSchedule schedule = new MatchSchedule();
        schedule.setMatchId("APP-1");
        schedule.setMatchDate(LocalDate.parse("2026-01-04"));
        schedule.setHomeTeamEn("Manchester City");
        schedule.setAwayTeamEn("Chelsea");
        schedule.setKickoffTime(java.time.LocalTime.of(17, 30));
        return schedule;
    }

    private String payload() {
        return """
                [{
                  "event_id":"SRC-1",
                  "league_name":"Premier League",
                  "season":"2025-2026",
                  "home_team":"Manchester City",
                  "away_team":"Chelsea",
                  "match_date":"2026-01-04 17:30:00 UTC",
                  "1x2_market":[]
                }]
                """;
    }

    private EuropeanOddsQuoteRecord quote(
            String id, String bookmakerId, String outcome, EuropeanOddsQuoteType type,
            String sourceTime, String odds) {
        EuropeanOddsSourceTimestamp timestamp = sourceTime == null ? null
                : timestamps.parse(sourceTime, "UTC");
        return new EuropeanOddsQuoteRecord(id, "", "SRC-1",
                new EuropeanBookmakerIdentity(bookmakerId, bookmakerId, bookmakerId, "test", "registry-v1"),
                "1x2_market", OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "", outcome,
                type, new BigDecimal(odds), timestamp, capture, "payload:" + id,
                "{\"outcome\":\"" + outcome + "\"}");
    }

    private EuropeanOddsImportBatch batch(String id, List<EuropeanOddsQuoteRecord> quotes) {
        return new EuropeanOddsImportBatch(id, "OddsHarvester", "test",
                capture.plusSeconds(2), capture, "payload:" + id, "", payload(), quotes);
    }

    private void appendBook(String bookmakerId, String suffix, boolean unresolvedCurrent) throws Exception {
        var archive = new EuropeanOddsBatchArchive(mapper, directory);
        List<EuropeanOddsQuoteRecord> quotes = new ArrayList<>();
        quotes.add(quote("o1-" + suffix, bookmakerId, "1", EuropeanOddsQuoteType.OPENING,
                "2026-01-04T10:00:00Z", "2.10"));
        quotes.add(quote("ox-" + suffix, bookmakerId, "X", EuropeanOddsQuoteType.OPENING,
                "2026-01-04T10:00:00Z", "3.20"));
        quotes.add(quote("o2-" + suffix, bookmakerId, "2", EuropeanOddsQuoteType.OPENING,
                "2026-01-04T10:00:00Z", "3.50"));
        quotes.add(quote("h1-" + suffix, bookmakerId, "1", EuropeanOddsQuoteType.HISTORY,
                "2026-01-04T11:00:00Z", "1.95"));
        quotes.add(quote("hx-" + suffix, bookmakerId, "X", EuropeanOddsQuoteType.HISTORY,
                "2026-01-04T11:00:00Z", "3.30"));
        quotes.add(quote("h2-" + suffix, bookmakerId, "2", EuropeanOddsQuoteType.HISTORY,
                "2026-01-04T11:00:00Z", "3.80"));
        quotes.add(quote("c1-" + suffix, bookmakerId, "1", EuropeanOddsQuoteType.CURRENT,
                unresolvedCurrent ? null : "2026-01-04T12:00:00Z", "1.90"));
        quotes.add(quote("cx-" + suffix, bookmakerId, "X", EuropeanOddsQuoteType.CURRENT,
                unresolvedCurrent ? null : "2026-01-04T12:00:00Z", "3.40"));
        quotes.add(quote("c2-" + suffix, bookmakerId, "2", EuropeanOddsQuoteType.CURRENT,
                unresolvedCurrent ? null : "2026-01-04T12:00:00Z", "4.00"));
        archive.append(batch("batch-" + suffix, quotes));
    }

    @Test
    void assemblesStableBookmakerSeriesFromRebuiltApplicationMatchAssociation() throws Exception {
        appendBook("bookmaker:betclic", "betclic", false);
        var assembler = new EuropeanOddsMovementInputAssembler(queryService());

        var result = assembler.assemble("APP-1", List.of(schedule()), List.of("bookmaker:betclic"));

        assertEquals(1, result.bookmakerSeries().size());
        var series = result.bookmakerSeries().get(0);
        assertEquals("bookmaker:betclic", series.bookmaker());
        assertTrue(series.openingTimeVerified());
        assertEquals(Instant.parse("2026-01-04T10:00:00Z"), series.actualOpeningAt());
        assertEquals(new BigDecimal("2.10"), series.openingOdds().get("1"));
        assertEquals(2, series.observations().size());
        assertEquals(Instant.parse("2026-01-04T11:00:00Z"), series.observations().get(0).capturedAt());
        assertEquals(Instant.parse("2026-01-04T12:00:00Z"), series.observations().get(series.observations().size() - 1).capturedAt());
        assertEquals(EuropeanOddsMovementInputAssembler.EvidenceStatus.READY, result.evidence().get(0).status());
    }

    @Test
    void neverUsesCollectorCaptureTimeWhenSourceTimeIsUnresolved() throws Exception {
        appendBook("bookmaker:betclic", "unresolved", true);
        var result = new EuropeanOddsMovementInputAssembler(queryService()).assemble(
                "APP-1", List.of(schedule()), List.of("bookmaker:betclic"));

        assertTrue(result.bookmakerSeries().get(0).openingTimeVerified());
        assertEquals(1, result.bookmakerSeries().get(0).observations().size());
        assertEquals(Instant.parse("2026-01-04T11:00:00Z"),
                result.bookmakerSeries().get(0).observations().get(0).capturedAt());
        assertEquals(1, result.evidence().get(0).usableObservationCount());
    }

    @Test
    void missingSelectedBookmakerRemainsAnExplicitInvalidSeries() throws Exception {
        appendBook("bookmaker:betclic", "present", false);
        var result = new EuropeanOddsMovementInputAssembler(queryService()).assemble(
                "APP-1", List.of(schedule()), List.of("bookmaker:betclic", "bookmaker:missing", "bookmaker:other"));

        assertEquals(3, result.bookmakerSeries().size());
        assertFalse(result.bookmakerSeries().get(1).openingTimeVerified());
        assertEquals(EuropeanOddsMovementInputAssembler.EvidenceStatus.MISSING_OPENING,
                result.evidence().get(1).status());
    }

    @Test
    void rejectsMoreThanFourOrDuplicateCoreBookmakerIds() throws Exception {
        var assembler = new EuropeanOddsMovementInputAssembler(queryService());
        assertThrows(IllegalArgumentException.class, () -> assembler.assemble(
                "APP-1", List.of(schedule()),
                List.of("a", "b", "c", "d", "e")));
        assertThrows(IllegalArgumentException.class, () -> assembler.assemble(
                "APP-1", List.of(schedule()),
                List.of("a", "a")));
    }

    @Test
    void incompleteOpeningSnapshotCannotBePromotedToVerifiedOpening() throws Exception {
        var archive = new EuropeanOddsBatchArchive(mapper, directory);
        archive.append(batch("batch-partial-opening", List.of(
                quote("partial-1", "bookmaker:betclic", "1", EuropeanOddsQuoteType.OPENING,
                        "2026-01-04T10:00:00Z", "2.10"),
                quote("partial-x", "bookmaker:betclic", "X", EuropeanOddsQuoteType.OPENING,
                        "2026-01-04T10:00:00Z", "3.20"))));

        var result = new EuropeanOddsMovementInputAssembler(queryService()).assemble(
                "APP-1", List.of(schedule()), List.of("bookmaker:betclic"));
        assertFalse(result.bookmakerSeries().get(0).openingTimeVerified());
        assertEquals(EuropeanOddsMovementInputAssembler.EvidenceStatus.INCOMPLETE_OPENING,
                result.evidence().get(0).status());
    }

    @Test
    void conflictingValuesAtOneVerifiedSourceTimeFailClosedForThatBookmaker() throws Exception {
        var archive = new EuropeanOddsBatchArchive(mapper, directory);
        List<EuropeanOddsQuoteRecord> firstBatch = new ArrayList<>();
        firstBatch.add(quote("o1", "bookmaker:betclic", "1", EuropeanOddsQuoteType.OPENING,
                "2026-01-04T10:00:00Z", "2.10"));
        firstBatch.add(quote("ox", "bookmaker:betclic", "X", EuropeanOddsQuoteType.OPENING,
                "2026-01-04T10:00:00Z", "3.20"));
        firstBatch.add(quote("o2", "bookmaker:betclic", "2", EuropeanOddsQuoteType.OPENING,
                "2026-01-04T10:00:00Z", "3.50"));
        firstBatch.add(quote("h1-a", "bookmaker:betclic", "1", EuropeanOddsQuoteType.HISTORY,
                "2026-01-04T11:00:00Z", "1.95"));
        firstBatch.add(quote("hx", "bookmaker:betclic", "X", EuropeanOddsQuoteType.HISTORY,
                "2026-01-04T11:00:00Z", "3.30"));
        firstBatch.add(quote("h2", "bookmaker:betclic", "2", EuropeanOddsQuoteType.HISTORY,
                "2026-01-04T11:00:00Z", "3.80"));
        archive.append(batch("batch-conflict-a", firstBatch));

        archive.append(batch("batch-conflict-b", List.of(quote("h1-b", "bookmaker:betclic", "1",
                EuropeanOddsQuoteType.HISTORY, "2026-01-04T11:00:00Z", "1.90"))));

        var result = new EuropeanOddsMovementInputAssembler(queryService()).assemble(
                "APP-1", List.of(schedule()), List.of("bookmaker:betclic"));
        assertFalse(result.bookmakerSeries().get(0).openingTimeVerified());
        assertEquals(EuropeanOddsMovementInputAssembler.EvidenceStatus.CONFLICTING_QUOTES,
                result.evidence().get(0).status());
    }

    @Test
    void doesNotCombineHistoryAndCurrentOutcomesAtTheSameSourceInstant() throws Exception {
        var archive = new EuropeanOddsBatchArchive(mapper, directory);
        archive.append(batch("batch-mixed-types", List.of(
                quote("open-1", "bookmaker:betclic", "1", EuropeanOddsQuoteType.OPENING,
                        "2026-01-04T10:00:00Z", "2.10"),
                quote("open-x", "bookmaker:betclic", "X", EuropeanOddsQuoteType.OPENING,
                        "2026-01-04T10:00:00Z", "3.20"),
                quote("open-2", "bookmaker:betclic", "2", EuropeanOddsQuoteType.OPENING,
                        "2026-01-04T10:00:00Z", "3.50"),
                quote("history-1", "bookmaker:betclic", "1", EuropeanOddsQuoteType.HISTORY,
                        "2026-01-04T11:00:00Z", "1.95"),
                quote("history-x", "bookmaker:betclic", "X", EuropeanOddsQuoteType.HISTORY,
                        "2026-01-04T11:00:00Z", "3.30"),
                quote("current-2", "bookmaker:betclic", "2", EuropeanOddsQuoteType.CURRENT,
                        "2026-01-04T11:00:00Z", "3.80"))));

        var result = new EuropeanOddsMovementInputAssembler(queryService()).assemble(
                "APP-1", List.of(schedule()), List.of("bookmaker:betclic"));

        assertTrue(result.bookmakerSeries().get(0).openingTimeVerified());
        assertTrue(result.bookmakerSeries().get(0).observations().isEmpty());
        assertEquals(EuropeanOddsMovementInputAssembler.EvidenceStatus.NO_POST_OPENING_NODES,
                result.evidence().get(0).status());
    }

    @Test
    void conflictingCompleteHistoryAndCurrentNodesAtSameInstantFailClosed() throws Exception {
        var archive = new EuropeanOddsBatchArchive(mapper, directory);
        archive.append(batch("batch-cross-type-conflict", List.of(
                quote("open-1", "bookmaker:betclic", "1", EuropeanOddsQuoteType.OPENING,
                        "2026-01-04T10:00:00Z", "2.10"),
                quote("open-x", "bookmaker:betclic", "X", EuropeanOddsQuoteType.OPENING,
                        "2026-01-04T10:00:00Z", "3.20"),
                quote("open-2", "bookmaker:betclic", "2", EuropeanOddsQuoteType.OPENING,
                        "2026-01-04T10:00:00Z", "3.50"),
                quote("history-1", "bookmaker:betclic", "1", EuropeanOddsQuoteType.HISTORY,
                        "2026-01-04T11:00:00Z", "1.95"),
                quote("history-x", "bookmaker:betclic", "X", EuropeanOddsQuoteType.HISTORY,
                        "2026-01-04T11:00:00Z", "3.30"),
                quote("history-2", "bookmaker:betclic", "2", EuropeanOddsQuoteType.HISTORY,
                        "2026-01-04T11:00:00Z", "3.80"),
                quote("current-1", "bookmaker:betclic", "1", EuropeanOddsQuoteType.CURRENT,
                        "2026-01-04T11:00:00Z", "1.90"),
                quote("current-x", "bookmaker:betclic", "X", EuropeanOddsQuoteType.CURRENT,
                        "2026-01-04T11:00:00Z", "3.30"),
                quote("current-2", "bookmaker:betclic", "2", EuropeanOddsQuoteType.CURRENT,
                        "2026-01-04T11:00:00Z", "3.80"))));

        var result = new EuropeanOddsMovementInputAssembler(queryService()).assemble(
                "APP-1", List.of(schedule()), List.of("bookmaker:betclic"));

        assertFalse(result.bookmakerSeries().get(0).openingTimeVerified());
        assertEquals(EuropeanOddsMovementInputAssembler.EvidenceStatus.CONFLICTING_QUOTES,
                result.evidence().get(0).status());
    }

}
