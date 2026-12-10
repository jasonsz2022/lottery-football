package com.eason.worldcup.model.european;

import java.time.Instant;

/** Collection-node state retained independently from odds values, including gaps and suspensions. */
public record EuropeanOddsCollectionStatus(
        String matchId,
        String bookmakerId,
        String marketId,
        Instant plannedAt,
        Instant collectedAt,
        long plannedIntervalMillis,
        State state,
        String detail) {
    public enum State {
        PLANNED,
        COLLECTED,
        SUSPENDED,
        FAILED,
        MISSED
    }

    public EuropeanOddsCollectionStatus {
        if (matchId == null || matchId.isBlank()) throw new IllegalArgumentException("matchId is required");
        if (bookmakerId == null || bookmakerId.isBlank()) throw new IllegalArgumentException("bookmakerId is required");
        if (marketId == null || marketId.isBlank()) throw new IllegalArgumentException("marketId is required");
        if (plannedAt == null) throw new IllegalArgumentException("plannedAt is required");
        if (plannedIntervalMillis < 0) throw new IllegalArgumentException("plannedIntervalMillis cannot be negative");
        if (state == null) throw new IllegalArgumentException("state is required");
    }
}
