package com.eason.worldcup.integration.oddsharvester.model;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public record EuropeanBookmakerMarket(
        String sourceMarketKey,
        String bookmakerRawName,
        String bookmakerKey,
        OddsMarketType marketType,
        OddsPeriod period,
        String submarketName,
        BigDecimal lineValue,
        Map<String, EuropeanOddsOutcome> outcomes,
        List<String> validationIssues,
        String rawJson) {
    public EuropeanBookmakerMarket {
        outcomes = outcomes == null ? Map.of()
                : Collections.unmodifiableMap(new TreeMap<>(outcomes));
        validationIssues = validationIssues == null ? List.of() : List.copyOf(validationIssues);
    }
}
