package com.eason.worldcup.integration.oddsharvester.model;

import java.math.BigDecimal;
import java.util.List;

public record EuropeanOddsOutcome(
        String outcomeKey,
        String rawOutcomeKey,
        BigDecimal currentOdds,
        EuropeanOddsPoint openingPoint,
        List<EuropeanOddsPoint> historyPoints,
        boolean blocked) {
    public EuropeanOddsOutcome {
        historyPoints = historyPoints == null ? List.of() : List.copyOf(historyPoints);
    }
}
