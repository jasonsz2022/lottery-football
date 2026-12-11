package com.eason.worldcup.model;

import java.time.Instant;
import java.util.List;

/**
 * Source-level OddsHarvester payload attached to one canonical schedule.
 * Raw JSON is retained at both match and bookmaker level for auditability.
 */
public record OddsHarvesterMatchData(
        String sourceEventId,
        String matchLink,
        String sourceLeague,
        String sourceKickoff,
        String rawJson,
        Instant ingestedAt,
        List<EuropeanBookmakerOdds> bookmakers) {
    public OddsHarvesterMatchData {
        bookmakers = bookmakers == null ? List.of() : List.copyOf(bookmakers);
    }
}
