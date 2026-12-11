package com.eason.worldcup.model.european;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * One timestamped three-way price observation from one bookmaker for one match/market.
 * Keep decimal odds at source precision; never round values used by calculations.
 */
public record EuropeanOddsSnapshot(
        String snapshotId,
        String matchId,
        String bookmakerId,
        String marketId,
        Instant capturedAt,
        BigDecimal homeOdds,
        BigDecimal drawOdds,
        BigDecimal awayOdds,
        String sourceEventId,
        String rawPayloadReference) {
    public EuropeanOddsSnapshot {
        if (snapshotId == null || snapshotId.isBlank()) throw new IllegalArgumentException("snapshotId is required");
        if (matchId == null || matchId.isBlank()) throw new IllegalArgumentException("matchId is required");
        if (bookmakerId == null || bookmakerId.isBlank()) throw new IllegalArgumentException("bookmakerId is required");
        if (marketId == null || marketId.isBlank()) throw new IllegalArgumentException("marketId is required");
        if (capturedAt == null) throw new IllegalArgumentException("capturedAt is required");
        requirePositive(homeOdds, "homeOdds");
        requirePositive(drawOdds, "drawOdds");
        requirePositive(awayOdds, "awayOdds");
    }

    private static void requirePositive(BigDecimal value, String field) {
        if (value == null || value.signum() <= 0) {
            throw new IllegalArgumentException(field + " must be greater than zero");
        }
    }
}
