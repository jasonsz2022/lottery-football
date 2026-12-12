package com.eason.worldcup.integration.oddsharvester.model;

import java.util.List;

public record EuropeanOddsMatch(
        String sourceMatchId,
        String sourceMatchLink,
        String leagueName,
        String season,
        String homeTeam,
        String awayTeam,
        String kickoffRaw,
        String scrapedAtRaw,
        List<EuropeanBookmakerMarket> markets,
        String rawJson) {
    public EuropeanOddsMatch {
        markets = markets == null ? List.of() : List.copyOf(markets);
    }
}
