package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.*;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.Instant;
import static org.junit.jupiter.api.Assertions.*;

class EuropeanOddsQuoteRecordTest {
    private EuropeanBookmakerIdentity bookmaker() {
        return new EuropeanBookmakerIdentity("bookmaker:betclic", "Betclic", "Betclic.fr",
                "source-provider-17", "registry-v1");
    }

    @Test void preservesDistinctOutcomeTimesAndCollectorCaptureTime() {
        Instant capturedAt = Instant.parse("2026-01-04T17:05:00Z");
        var home = new EuropeanOddsQuoteRecord("quote-home", "APP-1", "lMp9YMye", bookmaker(),
                "1x2_market", OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "", "1",
                EuropeanOddsQuoteType.HISTORY, new BigDecimal("1.46"),
                EuropeanOddsSourceTimestamp.unresolved("2026-01-04T16:58:00", ""),
                capturedAt, "batch:batch-1", "{\"odds\":\"1.46\"}");
        var draw = new EuropeanOddsQuoteRecord("quote-draw", "APP-1", "lMp9YMye", bookmaker(),
                "1x2_market", OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "", "X",
                EuropeanOddsQuoteType.HISTORY, new BigDecimal("4.70"),
                EuropeanOddsSourceTimestamp.unresolved("2026-01-04T16:59:00", ""),
                capturedAt, "batch:batch-1", "{\"odds\":\"4.70\"}");
        assertNotEquals(home.sourceTimestamp().rawValue(), draw.sourceTimestamp().rawValue());
        assertEquals(capturedAt, home.capturedAt());
        assertEquals(capturedAt, draw.capturedAt());
        assertNull(home.sourceTimestamp().normalizedInstant());
    }

    @Test void requiresSourceTimeForOpeningAndHistoryQuotes() {
        assertThrows(IllegalArgumentException.class, () -> new EuropeanOddsQuoteRecord(
                "quote-1", "", "event-1", bookmaker(), "1x2_market", OddsMarketType.ONE_X_TWO,
                OddsPeriod.FULL_TIME, "", "1", EuropeanOddsQuoteType.OPENING, new BigDecimal("2.10"),
                null, Instant.parse("2026-01-01T00:00:00Z"), "batch:batch-1", "{}"));
    }

    @Test void rejectsInvalidOddsAndUntraceableQuotes() {
        assertThrows(IllegalArgumentException.class, () -> new EuropeanOddsQuoteRecord(
                "quote-1", "", "event-1", bookmaker(), "1x2_market", OddsMarketType.ONE_X_TWO,
                OddsPeriod.FULL_TIME, "", "1", EuropeanOddsQuoteType.CURRENT, BigDecimal.ONE,
                null, Instant.parse("2026-01-01T00:00:00Z"), "batch:batch-1", "{}"));
        assertThrows(IllegalArgumentException.class, () -> new EuropeanOddsQuoteRecord(
                "quote-2", "", "event-1", bookmaker(), "1x2_market", OddsMarketType.ONE_X_TWO,
                OddsPeriod.FULL_TIME, "", "1", EuropeanOddsQuoteType.CURRENT, new BigDecimal("2.10"),
                null, Instant.parse("2026-01-01T00:00:00Z"), "", ""));
    }


    @Test void rejectsUnknownPeriodAndTotalsQuotesWithoutNumericLine() {
        assertThrows(IllegalArgumentException.class, () -> new EuropeanOddsQuoteRecord(
                "quote-unknown-period", "", "event-1", bookmaker(), "1x2_market",
                OddsMarketType.ONE_X_TWO, OddsPeriod.UNKNOWN, "", "1",
                EuropeanOddsQuoteType.CURRENT, new BigDecimal("2.10"), null,
                Instant.parse("2026-01-01T00:00:00Z"), "batch:1", "{}"));

        assertThrows(IllegalArgumentException.class, () -> new EuropeanOddsQuoteRecord(
                "quote-no-line", "", "event-1", bookmaker(), "over_under_2_5",
                OddsMarketType.OVER_UNDER, OddsPeriod.FULL_TIME, "", "OVER",
                EuropeanOddsQuoteType.CURRENT, new BigDecimal("1.90"), null,
                Instant.parse("2026-01-01T00:00:00Z"), "batch:1", "{}"));

        assertThrows(IllegalArgumentException.class, () -> new EuropeanOddsQuoteRecord(
                "quote-invalid-line", "", "event-1", bookmaker(), "over_under_x",
                OddsMarketType.OVER_UNDER, OddsPeriod.FULL_TIME, "not-a-line", "OVER",
                EuropeanOddsQuoteType.CURRENT, new BigDecimal("1.90"), null,
                Instant.parse("2026-01-01T00:00:00Z"), "batch:1", "{}"));
    }

    @Test void allowsUnmatchedSourceFixtureBeforeConservativeAssociation() {
        var quote = new EuropeanOddsQuoteRecord("quote-1", "", "source-event-1", bookmaker(),
                "1x2_market", OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "", "1",
                EuropeanOddsQuoteType.OPENING, new BigDecimal("2.10"),
                EuropeanOddsSourceTimestamp.unresolved("2026-01-01T10:00:00", ""),
                Instant.parse("2026-01-01T12:00:00Z"), "batch:batch-1", "{}");
        assertEquals("", quote.applicationMatchId());
        assertEquals("source-event-1", quote.sourceMatchId());
    }
}
