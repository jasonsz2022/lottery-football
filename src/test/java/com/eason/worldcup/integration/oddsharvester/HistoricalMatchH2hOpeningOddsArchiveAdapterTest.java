package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.*;
import com.eason.worldcup.integration.oddsharvester.persistence.*;
import com.eason.worldcup.integration.teamidentity.HistoricalMatchIdentityProjection;
import com.eason.worldcup.model.HistoricalMatchType;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class HistoricalMatchH2hOpeningOddsArchiveAdapterTest {
    @TempDir Path directory;

    private final Instant capturedAt = Instant.parse("2026-01-10T12:00:00Z");

    private EuropeanOddsQuoteRecord quote(
            String id, String sourceId, String bookmaker, String marketKey,
            String outcome, String price, String sourceTime, EuropeanOddsQuoteType type) {
        var identity = new EuropeanBookmakerIdentity(bookmaker, bookmaker, bookmaker, "", "registry-v1");
        var timestamp = sourceTime == null ? null
                : new EuropeanOddsTimestampParser(Set.of("UTC")).parse(sourceTime, "UTC");
        return new EuropeanOddsQuoteRecord(id, "", sourceId, identity, marketKey,
                OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "", outcome, type,
                new BigDecimal(price), timestamp, capturedAt, "payload:" + id, "{\"quote\":\"raw\"}");
    }

    private EuropeanOddsQuoteRecord unresolvedQuote(String id, String sourceId, String bookmaker,
            String outcome, String price) {
        var identity = new EuropeanBookmakerIdentity(bookmaker, bookmaker, bookmaker, "", "registry-v1");
        return new EuropeanOddsQuoteRecord(id, "", sourceId, identity, "market-a",
                OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "", outcome, EuropeanOddsQuoteType.OPENING,
                new BigDecimal(price), EuropeanOddsSourceTimestamp.unresolved("2026-01-10T10:00:00", ""),
                capturedAt, "payload:" + id, "{\"quote\":\"raw\"}");
    }

    private void append(String batchId, List<EuropeanOddsQuoteRecord> quotes) throws Exception {
        var batch = new EuropeanOddsImportBatch(batchId, "OddsHarvester", "test",
                capturedAt.plusSeconds(1), capturedAt, "payload:" + batchId, "",
                "{\"batch\":\"" + batchId + "\"}", quotes);
        new EuropeanOddsBatchArchive(new ObjectMapper(), directory).append(batch);
    }

    private HistoricalMatchIdentityProjection.ProjectedMatch projected(
            String sourceId, HistoricalMatchIdentityProjection.Status status) {
        return new HistoricalMatchIdentityProjection.ProjectedMatch(1, sourceId, status,
                status == HistoricalMatchIdentityProjection.Status.RESOLVED ? "OK" : status.name(),
                status == HistoricalMatchIdentityProjection.Status.RESOLVED ? "league:england-premier-league" : null,
                status == HistoricalMatchIdentityProjection.Status.RESOLVED ? LocalDate.parse("2026-01-10") : null,
                status == HistoricalMatchIdentityProjection.Status.RESOLVED ? "team:home" : null,
                status == HistoricalMatchIdentityProjection.Status.RESOLVED ? "team:away" : null,
                2, 1, HistoricalMatchType.OFFICIAL, false, null, null);
    }

    private HistoricalMatchH2hOpeningOddsArchiveAdapter adapter() {
        return new HistoricalMatchH2hOpeningOddsArchiveAdapter(
                new EuropeanOddsQuoteQueryService(new EuropeanOddsBatchArchive(new ObjectMapper(), directory)));
    }

    @Test
    void mapsOnlyExactSourceMatchOpeningQuotesAndPreservesVerifiedBookmakerEvidence() throws Exception {
        append("complete", List.of(
                quote("q1", "HIST-1", "bookmaker:betclic", "market-a", "1", "2.10",
                        "2026-01-10T10:00:00Z", EuropeanOddsQuoteType.OPENING),
                quote("q2", "HIST-1", "bookmaker:betclic", "market-a", "X", "3.20",
                        "2026-01-10T10:00:00Z", EuropeanOddsQuoteType.OPENING),
                quote("q3", "HIST-1", "bookmaker:betclic", "market-a", "2", "3.50",
                        "2026-01-10T10:00:00Z", EuropeanOddsQuoteType.OPENING),
                quote("q4", "OTHER-ID", "bookmaker:other", "market-b", "1", "1.50",
                        "2026-01-10T10:00:00Z", EuropeanOddsQuoteType.OPENING)));

        var result = adapter().adapt(new HistoricalMatchIdentityProjection.Result(
                List.of(projected("HIST-1", HistoricalMatchIdentityProjection.Status.RESOLVED))));

        var opening = result.openingOddsBySourceMatchId().get("HIST-1").get("bookmaker:betclic");
        assertEquals(new BigDecimal("2.10"), opening.odds().get("1"));
        assertEquals(new BigDecimal("3.20"), opening.odds().get("X"));
        assertEquals(new BigDecimal("3.50"), opening.odds().get("2"));
        assertTrue(opening.openingTimeVerified());
        assertEquals(Instant.parse("2026-01-10T10:00:00Z"),
                result.bookmakers().get(0).verifiedSourceTime());
        assertEquals(List.of("q1", "q2", "q3"), result.bookmakers().get(0).quoteIds());
    }

    @Test
    void rejectsUnresolvedSourceTimeAndDoesNotSubstituteCollectorCaptureTime() throws Exception {
        append("unresolved", List.of(
                unresolvedQuote("q1", "HIST-2", "bookmaker:betclic", "1", "2.10"),
                unresolvedQuote("q2", "HIST-2", "bookmaker:betclic", "X", "3.20"),
                unresolvedQuote("q3", "HIST-2", "bookmaker:betclic", "2", "3.50")));

        var result = adapter().adapt(new HistoricalMatchIdentityProjection.Result(
                List.of(projected("HIST-2", HistoricalMatchIdentityProjection.Status.RESOLVED))));

        assertFalse(result.openingOddsBySourceMatchId().containsKey("HIST-2"));
        assertEquals(HistoricalMatchH2hOpeningOddsArchiveAdapter.BookmakerStatus.OPENING_TIME_UNVERIFIED,
                result.bookmakers().get(0).status());
        assertNull(result.bookmakers().get(0).verifiedSourceTime());
    }

    @Test
    void quarantinesIncompleteAndConflictingBookmakerOpeningsIndependently() throws Exception {
        append("incomplete", List.of(
                quote("q1", "HIST-3", "bookmaker:incomplete", "market-a", "1", "2.10",
                        "2026-01-10T10:00:00Z", EuropeanOddsQuoteType.OPENING),
                quote("q2", "HIST-3", "bookmaker:incomplete", "market-a", "X", "3.20",
                        "2026-01-10T10:00:00Z", EuropeanOddsQuoteType.OPENING)));
        append("conflict-a", List.of(quote("q3", "HIST-3", "bookmaker:conflict", "market-b", "1", "2.10",
                "2026-01-10T10:00:00Z", EuropeanOddsQuoteType.OPENING)));
        append("conflict-b", List.of(quote("q4", "HIST-3", "bookmaker:conflict", "market-b", "1", "2.20",
                "2026-01-10T10:00:00Z", EuropeanOddsQuoteType.OPENING)));
        append("conflict-x", List.of(quote("q5", "HIST-3", "bookmaker:conflict", "market-b", "X", "3.20",
                "2026-01-10T10:00:00Z", EuropeanOddsQuoteType.OPENING)));
        append("conflict-2", List.of(quote("q6", "HIST-3", "bookmaker:conflict", "market-b", "2", "3.50",
                "2026-01-10T10:00:00Z", EuropeanOddsQuoteType.OPENING)));

        var result = adapter().adapt(new HistoricalMatchIdentityProjection.Result(
                List.of(projected("HIST-3", HistoricalMatchIdentityProjection.Status.RESOLVED))));

        assertTrue(result.openingOddsBySourceMatchId().getOrDefault("HIST-3", java.util.Map.of()).isEmpty());
        assertTrue(result.bookmakers().stream().anyMatch(row ->
                row.status() == HistoricalMatchH2hOpeningOddsArchiveAdapter.BookmakerStatus.INCOMPLETE_OPENING));
        assertTrue(result.bookmakers().stream().anyMatch(row ->
                row.status() == HistoricalMatchH2hOpeningOddsArchiveAdapter.BookmakerStatus.CONFLICTING_OPENING_QUOTES));
    }

    @Test
    void excludesNonResolvedAndDuplicateResolvedHistoricalSourceIds() throws Exception {
        append("duplicate", List.of(
                quote("q1", "HIST-4", "bookmaker:betclic", "market-a", "1", "2.10",
                        "2026-01-10T10:00:00Z", EuropeanOddsQuoteType.OPENING),
                quote("q2", "HIST-4", "bookmaker:betclic", "market-a", "X", "3.20",
                        "2026-01-10T10:00:00Z", EuropeanOddsQuoteType.OPENING),
                quote("q3", "HIST-4", "bookmaker:betclic", "market-a", "2", "3.50",
                        "2026-01-10T10:00:00Z", EuropeanOddsQuoteType.OPENING)));

        var projection = new HistoricalMatchIdentityProjection.Result(List.of(
                projected("HIST-4", HistoricalMatchIdentityProjection.Status.RESOLVED),
                projected("HIST-4", HistoricalMatchIdentityProjection.Status.RESOLVED),
                projected("HIST-5", HistoricalMatchIdentityProjection.Status.HOME_UNRESOLVED)));

        var result = adapter().adapt(projection);

        assertTrue(result.openingOddsBySourceMatchId().isEmpty());
        assertTrue(result.matches().isEmpty());
        assertTrue(result.bookmakers().isEmpty());
    }

    @Test
    void distinguishesNoArchivedOpeningQuotesFromInvalidOpeningEvidence() throws Exception {
        var result = adapter().adapt(new HistoricalMatchIdentityProjection.Result(
                List.of(projected("HIST-6", HistoricalMatchIdentityProjection.Status.RESOLVED))));

        assertEquals(HistoricalMatchH2hOpeningOddsArchiveAdapter.Status.NO_OPENING_QUOTES,
                result.matches().get(0).status());
        assertTrue(result.openingOddsBySourceMatchId().isEmpty());
    }
}
