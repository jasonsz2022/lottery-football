package com.eason.worldcup.service;

import com.eason.worldcup.model.HistoricalMatch;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Exact, offline association of archived ESPN evidence to historical CSV rows.
 * Source IDs and dates are the only association keys; names are never consulted.
 */
public final class HistoricalEspnHistoricalMatchAssociator {

    public List<Association> associate(
            List<HistoricalEspnIdentityEvidenceParser.Evidence> evidence,
            List<HistoricalMatch> historicalMatches) {
        Map<String, List<HistoricalMatch>> bySourceId = new HashMap<>();
        for (HistoricalMatch match : historicalMatches) {
            if (match == null || match.getSourceMatchId() == null
                    || !match.getSourceMatchId().startsWith("ESPN-")) {
                continue;
            }
            bySourceId.computeIfAbsent(match.getSourceMatchId(), ignored -> new ArrayList<>()).add(match);
        }

        List<Association> result = new ArrayList<>();
        for (HistoricalEspnIdentityEvidenceParser.Evidence item : evidence) {
            List<HistoricalMatch> candidates = bySourceId.getOrDefault("ESPN-" + item.eventId(), List.of());
            if (candidates.isEmpty()) {
                result.add(new Association(item, null, Status.NO_EXACT_SOURCE_ID));
            } else if (candidates.size() != 1) {
                result.add(new Association(item, null, Status.AMBIGUOUS_SOURCE_ID));
            } else {
                HistoricalMatch match = candidates.get(0);
                if (match.getMatchDate() == null || !item.eventDate().equals(match.getMatchDate())) {
                    result.add(new Association(item, null, Status.DATE_MISMATCH));
                } else {
                    result.add(new Association(item, match, Status.MATCHED));
                }
            }
        }
        return List.copyOf(result);
    }

    public enum Status {
        MATCHED,
        NO_EXACT_SOURCE_ID,
        AMBIGUOUS_SOURCE_ID,
        DATE_MISMATCH
    }

    public record Association(
            HistoricalEspnIdentityEvidenceParser.Evidence evidence,
            HistoricalMatch historicalMatch,
            Status status) {
    }
}
