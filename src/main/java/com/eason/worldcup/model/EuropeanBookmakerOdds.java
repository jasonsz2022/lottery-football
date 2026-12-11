package com.eason.worldcup.model;

/**
 * A bookmaker's raw decimal 1X2 quote from an external odds provider.
 * Values remain strings so source precision and formatting are preserved.
 */
public record EuropeanBookmakerOdds(
        String bookmaker,
        String home,
        String draw,
        String away,
        String blockedOutcomesJson,
        String rawJson) {
}
