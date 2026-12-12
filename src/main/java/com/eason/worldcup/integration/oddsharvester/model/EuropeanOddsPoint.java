package com.eason.worldcup.integration.oddsharvester.model;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * A source odds observation. OddsHarvester history timestamps are currently
 * timezone-naive, so normalizedInstant remains null until a timezone is known.
 */
public record EuropeanOddsPoint(
        BigDecimal odds,
        String sourceTimestampRaw,
        String sourceTimezone,
        Instant normalizedInstant,
        boolean opening,
        boolean capturedAt) {
}
