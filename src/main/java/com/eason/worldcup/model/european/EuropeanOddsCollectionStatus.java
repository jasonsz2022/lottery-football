package com.eason.worldcup.model.european;

import java.time.Instant;

/**
 * One planned collection-node outcome, retained independently from odds values.
 * RESUMED is an explicit recovery event after a suspended period; it does not
 * imply that any earlier missing quote has been reconstructed.
 */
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
        NO_SOURCE_DATA,
        SUSPENDED,
        RESUMED,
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
        if ((state == State.COLLECTED || state == State.RESUMED) && collectedAt == null) {
            throw new IllegalArgumentException("collectedAt is required for state " + state);
        }
        if (requiresDetail(state) && (detail == null || detail.isBlank())) {
            throw new IllegalArgumentException("detail is required for state " + state);
        }
    }

    private static boolean requiresDetail(State state) {
        return state == State.NO_SOURCE_DATA
                || state == State.SUSPENDED
                || state == State.FAILED
                || state == State.MISSED;
    }
}
