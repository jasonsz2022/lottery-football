package com.eason.worldcup.model;

/**
 * European bookmaker 1X2 quote. Kept separate from Sporttery odds and retains
 * the provider payload for traceability.
 */
public record EuropeanBookmakerOdds(
        String matchId,
        String sourceEventId,
        String sourceMatchLink,
        String sourceLeague,
        String sourceHomeTeam,
        String sourceAwayTeam,
        String sourceKickoff,
        String collectedAt,
        String bookmaker,
        String homeOdds,
        String drawOdds,
        String awayOdds,
        String blockedOutcomesJson,
        String rawBookmakerJson,
        String rawMatchJson) {
}
