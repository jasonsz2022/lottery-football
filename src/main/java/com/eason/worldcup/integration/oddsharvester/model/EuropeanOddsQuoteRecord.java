package com.eason.worldcup.integration.oddsharvester.model;

import java.math.BigDecimal;
import java.time.Instant;

/** One bookmaker/outcome quote at one source-time point. */
public record EuropeanOddsQuoteRecord(String quoteId, String applicationMatchId, String sourceMatchId,
        EuropeanBookmakerIdentity bookmaker, String sourceMarketKey, OddsMarketType marketType,
        OddsPeriod period, String marketLine, String outcomeKey, EuropeanOddsQuoteType quoteType,
        BigDecimal odds, EuropeanOddsSourceTimestamp sourceTimestamp, Instant capturedAt,
        String sourcePayloadReference, String rawQuoteJson) {
    public EuropeanOddsQuoteRecord {
        requireText(quoteId, "quoteId");
        requireText(sourceMatchId, "sourceMatchId");
        if (bookmaker == null) throw new IllegalArgumentException("bookmaker must not be null");
        requireText(sourceMarketKey, "sourceMarketKey");
        if (marketType == null || marketType == OddsMarketType.UNKNOWN)
            throw new IllegalArgumentException("marketType must be a known market");
        if (period == null) throw new IllegalArgumentException("period must not be null");
        requireText(outcomeKey, "outcomeKey");
        if (quoteType == null) throw new IllegalArgumentException("quoteType must not be null");
        if (odds == null || odds.compareTo(BigDecimal.ONE) <= 0)
            throw new IllegalArgumentException("odds must be greater than 1.0");
        if (quoteType != EuropeanOddsQuoteType.CURRENT && sourceTimestamp == null)
            throw new IllegalArgumentException("opening/history quote requires sourceTimestamp evidence");
        if (capturedAt == null) throw new IllegalArgumentException("capturedAt must not be null");
        sourcePayloadReference = sourcePayloadReference == null ? "" : sourcePayloadReference.trim();
        rawQuoteJson = rawQuoteJson == null ? "" : rawQuoteJson;
        if (sourcePayloadReference.isBlank() && rawQuoteJson.isBlank())
            throw new IllegalArgumentException("source payload reference or raw quote JSON is required");
        applicationMatchId = applicationMatchId == null ? "" : applicationMatchId.trim();
        marketLine = marketLine == null ? "" : marketLine.trim();
        if (period == OddsPeriod.UNKNOWN)
            throw new IllegalArgumentException("period must be a recognized market period");
        if (marketType == OddsMarketType.OVER_UNDER || marketType == OddsMarketType.ASIAN_HANDICAP) {
            if (marketLine.isBlank())
                throw new IllegalArgumentException("totals and Asian handicap quotes require a market line");
            try {
                new BigDecimal(marketLine);
            } catch (NumberFormatException invalidLine) {
                throw new IllegalArgumentException("marketLine must be numeric", invalidLine);
            }
        }
    }
    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(field + " must not be blank");
    }
}
