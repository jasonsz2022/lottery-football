package com.eason.worldcup.integration.oddsharvester.persistence;

import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsQuoteType;
import com.eason.worldcup.integration.oddsharvester.model.OddsMarketType;
import com.eason.worldcup.integration.oddsharvester.model.OddsPeriod;

import java.time.Instant;

/** Optional filters for querying immutable archived bookmaker quote observations. */
public record EuropeanOddsQuoteQuery(
        String applicationMatchId,
        String sourceMatchId,
        String bookmakerId,
        OddsMarketType marketType,
        OddsPeriod period,
        String outcomeKey,
        EuropeanOddsQuoteType quoteType,
        Instant sourceTimeFromInclusive,
        Instant sourceTimeToExclusive) {

    public EuropeanOddsQuoteQuery {
        applicationMatchId = clean(applicationMatchId);
        sourceMatchId = clean(sourceMatchId);
        bookmakerId = clean(bookmakerId);
        outcomeKey = clean(outcomeKey);
        if (sourceTimeFromInclusive != null && sourceTimeToExclusive != null
                && !sourceTimeFromInclusive.isBefore(sourceTimeToExclusive)) {
            throw new IllegalArgumentException("source time range must be increasing");
        }
        if (applicationMatchId.isBlank() && sourceMatchId.isBlank()
                && bookmakerId.isBlank() && marketType == null && period == null
                && outcomeKey.isBlank() && quoteType == null
                && sourceTimeFromInclusive == null && sourceTimeToExclusive == null) {
            throw new IllegalArgumentException("at least one query filter is required");
        }
    }

    public static EuropeanOddsQuoteQuery forApplicationMatch(String matchId) {
        return new EuropeanOddsQuoteQuery(matchId, null, null, null, null, null, null, null, null);
    }

    public static EuropeanOddsQuoteQuery forSourceMatch(String sourceMatchId) {
        return new EuropeanOddsQuoteQuery(null, sourceMatchId, null, null, null, null, null, null, null);
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim();
    }
}
