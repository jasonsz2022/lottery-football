package com.eason.worldcup.model.european;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class EuropeanOddsQuoteTest {

    @Test
    void openingAndHistoryAreIndependentOutcomeQuotes() {
        EuropeanOddsQuote opening = new EuropeanOddsQuote(
                "q-open-home", "match-1", "book-1", "1x2",
                EuropeanOddsOutcome.HOME, EuropeanOddsQuote.QuoteType.OPENING,
                new BigDecimal("2.03175"), "2026-12-10T17:08:00",
                "Europe/London", null, "event-1", "raw/opening.json");
        EuropeanOddsQuote history = new EuropeanOddsQuote(
                "q-history-home", "match-1", "book-1", "1x2",
                EuropeanOddsOutcome.HOME, EuropeanOddsQuote.QuoteType.HISTORY,
                new BigDecimal("2.14005"), "2026-12-10T17:13:00",
                "Europe/London", Instant.parse("2026-12-10T17:13:00Z"),
                "event-1", "raw/history.json");

        assertEquals(EuropeanOddsQuote.QuoteType.OPENING, opening.quoteType());
        assertEquals(EuropeanOddsQuote.QuoteType.HISTORY, history.quoteType());
        assertEquals(new BigDecimal("2.03175"), opening.odds());
        assertEquals("2026-12-10T17:08:00", opening.sourceTimestamp());
        assertNull(opening.normalizedAt(), "naive timestamps must not be silently converted");
        assertEquals(Instant.parse("2026-12-10T17:13:00Z"), history.normalizedAt());
    }

    @Test
    void unknownTimezonePreservesRawTimestampWithoutInventingUtcInstant() {
        EuropeanOddsQuote quote = new EuropeanOddsQuote(
                "q-unknown-zone", "match-1", "book-1", "1x2",
                EuropeanOddsOutcome.DRAW, EuropeanOddsQuote.QuoteType.HISTORY,
                new BigDecimal("3.25"), "2026-12-10T17:13:00",
                null, null, "event-2", "raw/unknown-zone.json");

        assertEquals("2026-12-10T17:13:00", quote.sourceTimestamp());
        assertNull(quote.sourceTimezone());
        assertNull(quote.normalizedAt());
    }

    @Test
    void quoteRequiresPositiveOddsAndSourceTimestamp() {
        assertThrows(IllegalArgumentException.class, () -> new EuropeanOddsQuote(
                "q-1", "match-1", "book-1", "1x2",
                EuropeanOddsOutcome.DRAW, EuropeanOddsQuote.QuoteType.HISTORY,
                BigDecimal.ZERO, "2026-12-10T17:08:00", null, null, null, null));

        assertThrows(IllegalArgumentException.class, () -> new EuropeanOddsQuote(
                "q-2", "match-1", "book-1", "1x2",
                EuropeanOddsOutcome.AWAY, EuropeanOddsQuote.QuoteType.OPENING,
                new BigDecimal("3.4"), " ", null, null, null, null));
    }
}
