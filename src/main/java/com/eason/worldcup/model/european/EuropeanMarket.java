package com.eason.worldcup.model.european;

import java.math.BigDecimal;

/** A bookmaker market definition. The line is null for markets such as 1X2. */
public record EuropeanMarket(String marketId, MarketType type, String period, BigDecimal line) {
    public enum MarketType {
        MATCH_RESULT_1X2,
        ASIAN_HANDICAP,
        OVER_UNDER
    }

    public EuropeanMarket {
        if (marketId == null || marketId.isBlank()) throw new IllegalArgumentException("marketId is required");
        if (type == null) throw new IllegalArgumentException("market type is required");
        if (period == null || period.isBlank()) throw new IllegalArgumentException("period is required");
    }
}
