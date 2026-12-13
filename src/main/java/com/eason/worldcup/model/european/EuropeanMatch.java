package com.eason.worldcup.model.european;

import java.time.Instant;

/** Fixture identity for European bookmaker data; deliberately independent of MatchSchedule. */
public record EuropeanMatch(
        String matchId,
        String competition,
        String homeTeamId,
        String awayTeamId,
        Instant kickoffAt,
        String status) {
    public EuropeanMatch {
        if (matchId == null || matchId.isBlank()) throw new IllegalArgumentException("matchId is required");
        if (homeTeamId == null || homeTeamId.isBlank()) throw new IllegalArgumentException("homeTeamId is required");
        if (awayTeamId == null || awayTeamId.isBlank()) throw new IllegalArgumentException("awayTeamId is required");
        if (homeTeamId.equals(awayTeamId)) throw new IllegalArgumentException("home and away teams must differ");
    }
}
