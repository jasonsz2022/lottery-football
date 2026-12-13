package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.*;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class EuropeanOddsImportBatchIntegrityTest {
    private EuropeanOddsQuoteRecord quote(String id, String outcome, String sourceRef) {
        var bookmaker = new EuropeanBookmakerIdentity("bookmaker:betclic", "Betclic", "Betclic.fr", "", "registry-v1");
        return new EuropeanOddsQuoteRecord(id, "APP-1", "source-1", bookmaker, "1x2", OddsMarketType.ONE_X_TWO,
                OddsPeriod.FULL_TIME, "", outcome, EuropeanOddsQuoteType.HISTORY, new BigDecimal("2.10"),
                EuropeanOddsSourceTimestamp.unresolved("2026-01-01T10:00:00", ""),
                Instant.parse("2026-01-01T11:00:00Z"), sourceRef, "{}");
    }
    private EuropeanOddsQuoteRecord quoteForMatch(String id, String matchId) {
        var bookmaker = new EuropeanBookmakerIdentity("bookmaker:betclic", "Betclic", "Betclic.fr", "", "registry-v1");
        return new EuropeanOddsQuoteRecord(id, "", matchId, bookmaker, "1x2", OddsMarketType.ONE_X_TWO,
                OddsPeriod.FULL_TIME, "", "1", EuropeanOddsQuoteType.HISTORY, new BigDecimal("2.10"),
                EuropeanOddsSourceTimestamp.unresolved("2026-01-01T10:00:00", ""),
                Instant.parse("2026-01-01T11:00:00Z"), "payload.json", "{}");
    }
    private EuropeanOddsQuoteRecord currentQuote(String id, Instant capturedAt) {
        var bookmaker = new EuropeanBookmakerIdentity("bookmaker:betclic", "Betclic", "Betclic.fr", "", "registry-v1");
        return new EuropeanOddsQuoteRecord(id, "APP-1", "source-1", bookmaker, "1x2", OddsMarketType.ONE_X_TWO,
                OddsPeriod.FULL_TIME, "", "1", EuropeanOddsQuoteType.CURRENT, new BigDecimal("2.10"),
                null, capturedAt, "payload.json", "{}");
    }
    private EuropeanOddsImportBatch batch(String hash, String raw, List<EuropeanOddsQuoteRecord> quotes) {
        return new EuropeanOddsImportBatch("batch-1", "OddsHarvester", "v1",
                Instant.parse("2026-01-01T12:00:00Z"), Instant.parse("2026-01-01T11:02:00Z"),
                "payload.json", hash, raw, quotes);
    }
    @Test void computesAndValidatesSha256OverExactUtf8Payload() {
        String payload = "{\"hello\":\"足球\"}";
        var result = batch("", payload, List.of(quote("q1", "1", "payload.json")));
        assertEquals(EuropeanOddsImportBatch.sha256Utf8(payload), result.sourcePayloadSha256());
    }
    @Test void rejectsWellFormedButIncorrectSha256() {
        assertThrows(IllegalArgumentException.class, () -> batch("0".repeat(64), "{\"x\":1}",
                List.of(quote("q1", "1", "payload.json"))));
    }
    @Test void allowsReferenceOnlyBatchWithoutClaimingPayloadHash() {
        var result = batch("", "", List.of(quote("q1", "1", "external://payload")));
        assertTrue(result.sourcePayloadSha256().isBlank());
    }
    @Test void permitsSameMarketQuoteAcrossDifferentSourceMatches() {
        var result = batch("", "{}", List.of(
                quoteForMatch("q1", "match-a"), quoteForMatch("q2", "match-b")));
        assertEquals(2, result.quotes().size());
    }
    @Test void allowsDistinctCurrentObservationsAtDifferentCaptureTimes() {
        var result = batch("", "{}", List.of(
                currentQuote("current-1", Instant.parse("2026-01-01T11:00:00Z")),
                currentQuote("current-2", Instant.parse("2026-01-01T11:01:00Z"))));
        assertEquals(2, result.quotes().size());
    }
    @Test void rejectsUnverifiableDigestForReferenceOnlyPayload() {
        assertThrows(IllegalArgumentException.class, () -> batch("0".repeat(64), "",
                List.of(quote("q1", "1", "external://payload"))));
    }
    @Test void rejectsDuplicateQuoteIds() {
        assertThrows(IllegalArgumentException.class, () -> batch("", "{}", List.of(
                quote("same", "1", "payload.json"), quote("same", "X", "payload.json"))));
    }
    @Test void rejectsDuplicateLogicalObservationEvenWhenIdsDiffer() {
        assertThrows(IllegalArgumentException.class, () -> batch("", "{}", List.of(
                quote("q1", "1", "payload.json"), quote("q2", "1", "payload.json"))));
    }
    @Test void rejectsQuoteCapturedAfterBatchCaptureAndImportBeforeCapture() {
        var late = new EuropeanOddsQuoteRecord("late", "APP-1", "source-1",
                new EuropeanBookmakerIdentity("bookmaker:betclic", "Betclic", "Betclic.fr", "", "registry-v1"),
                "1x2", OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "", "1",
                EuropeanOddsQuoteType.CURRENT, new BigDecimal("2.10"), null,
                Instant.parse("2026-01-01T12:00:01Z"), "payload.json", "{}");
        assertThrows(IllegalArgumentException.class, () -> batch("", "{}", List.of(late)));
        assertThrows(IllegalArgumentException.class, () -> new EuropeanOddsImportBatch("batch-2", "OddsHarvester", "v1",
                Instant.parse("2026-01-01T10:00:00Z"), Instant.parse("2026-01-01T11:00:00Z"),
                "payload.json", "", "{}", List.of(quote("q1", "1", "payload.json"))));
    }
    @Test void rejectsEmptyBatch() {
        assertThrows(IllegalArgumentException.class, () -> batch("", "{}", List.of()));
    }
}
