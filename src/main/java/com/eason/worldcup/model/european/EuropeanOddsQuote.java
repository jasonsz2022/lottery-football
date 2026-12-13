package com.eason.worldcup.model.european;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * One source quote for one outcome. Opening prices and later history nodes are
 * separate records because outcomes can have different source timestamps.
 *
 * sourceTimestamp is retained verbatim. normalizedAt must remain null when a
 * naive local timestamp cannot be resolved using a known source timezone.
 */
public record EuropeanOddsQuote(
        String quoteId,
        String matchId,
        String bookmakerId,
        String marketId,
        EuropeanOddsOutcome outcome,
        QuoteType quoteType,
        BigDecimal odds,
        String sourceTimestamp,
        String sourceTimezone,
        Instant normalizedAt,
        String sourceEventId,
        String rawPayloadReference) {

    public enum QuoteType {
        OPENING,
        HISTORY,
        CURRENT
    }

    public EuropeanOddsQuote {
        if (quoteId == null || quoteId.isBlank()) throw new IllegalArgumentException("quoteId is required");
        if (matchId == null || matchId.isBlank()) throw new IllegalArgumentException("matchId is required");
        if (bookmakerId == null || bookmakerId.isBlank()) throw new IllegalArgumentException("bookmakerId is required");
        if (marketId == null || marketId.isBlank()) throw new IllegalArgumentException("marketId is required");
        if (outcome == null) throw new IllegalArgumentException("outcome is required");
        if (quoteType == null) throw new IllegalArgumentException("quoteType is required");
        if (odds == null || odds.signum() <= 0) throw new IllegalArgumentException("odds must be greater than zero");
        if (sourceTimestamp == null || sourceTimestamp.isBlank()) {
            throw new IllegalArgumentException("sourceTimestamp is required");
        }
        if (sourceTimezone != null && sourceTimezone.isBlank()) {
            throw new IllegalArgumentException("sourceTimezone cannot be blank");
        }
    }
}
