package com.eason.worldcup.model;

import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsQuoteType;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsSourceTimestamp;
import com.eason.worldcup.integration.oddsharvester.model.OddsMarketType;
import com.eason.worldcup.integration.oddsharvester.model.OddsPeriod;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

/** Read-only application-facing response for archived European bookmaker quotes. */
public record EuropeanOddsQuoteQueryResponse(
        MatchSummary match,
        List<Quote> quotes) {
    public EuropeanOddsQuoteQueryResponse {
        quotes = quotes == null ? List.of() : List.copyOf(quotes);
    }

    public record MatchSummary(
            String competition,
            String matchId,
            LocalDate matchDate,
            LocalTime kickoffTime,
            String homeTeamCn,
            String awayTeamCn,
            String homeTeamEn,
            String awayTeamEn,
            String venue) {}

    public record Quote(
            String batchId,
            String quoteId,
            String sourceMatchId,
            String bookmakerId,
            String bookmakerName,
            OddsMarketType marketType,
            OddsPeriod period,
            String marketLine,
            String outcomeKey,
            EuropeanOddsQuoteType quoteType,
            BigDecimal odds,
            EuropeanOddsSourceTimestamp sourceTimestamp,
            Instant capturedAt,
            String associationStatus,
            String associationReason,
            List<String> candidateMatchIds) {
        public Quote {
            candidateMatchIds = candidateMatchIds == null ? List.of() : List.copyOf(candidateMatchIds);
        }
    }
}
