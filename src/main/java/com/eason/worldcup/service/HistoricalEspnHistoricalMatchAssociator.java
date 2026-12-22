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
    /**
     * Reverse view for callers that need one fail-closed outcome per historical row.
     * Only the exact ESPN source ID and exact event date are association keys.
     */
    public List<HistoricalRowAssociation> associateHistoricalRows(
            java.util.Collection<HistoricalMatch> historicalMatches,
            java.util.Collection<HistoricalEspnIdentityEvidenceParser.Evidence> evidenceItems) {
        java.util.Objects.requireNonNull(historicalMatches, "historicalMatches");
        java.util.Objects.requireNonNull(evidenceItems, "evidenceItems");

        Map<String, Integer> historicalIdCounts = new HashMap<>();
        for (HistoricalMatch match : historicalMatches) {
            if (match != null && match.getSourceMatchId() != null) {
                historicalIdCounts.merge(match.getSourceMatchId(), 1, Integer::sum);
            }
        }
        Map<String, List<HistoricalEspnIdentityEvidenceParser.Evidence>> evidenceByEventId = new HashMap<>();
        for (var evidence : evidenceItems) {
            if (evidence != null && evidence.eventId() != null && !evidence.eventId().isBlank()) {
                evidenceByEventId.computeIfAbsent(evidence.eventId(), ignored -> new ArrayList<>()).add(evidence);
            }
        }

        List<HistoricalRowAssociation> result = new ArrayList<>();
        for (HistoricalMatch match : historicalMatches) {
            if (match == null) {
                result.add(unresolved(null, HistoricalRowStatus.INVALID_HISTORICAL_ROW));
                continue;
            }
            String sourceId = match.getSourceMatchId();
            if (sourceId == null || sourceId.isBlank()) {
                result.add(unresolved(sourceId, HistoricalRowStatus.MISSING_SOURCE_MATCH_ID));
                continue;
            }
            if (!sourceId.startsWith("ESPN-")) {
                result.add(unresolved(sourceId, HistoricalRowStatus.NON_ESPN_SOURCE_ID));
                continue;
            }
            String eventId = sourceId.substring("ESPN-".length());
            if (eventId.isBlank()) {
                result.add(unresolved(sourceId, HistoricalRowStatus.INVALID_ESPN_SOURCE_ID));
                continue;
            }
            if (historicalIdCounts.getOrDefault(sourceId, 0) != 1) {
                result.add(unresolved(sourceId, HistoricalRowStatus.DUPLICATE_HISTORICAL_SOURCE_ID));
                continue;
            }
            List<HistoricalEspnIdentityEvidenceParser.Evidence> candidates =
                    evidenceByEventId.getOrDefault(eventId, List.of());
            if (candidates.isEmpty()) {
                result.add(unresolved(sourceId, HistoricalRowStatus.MISSING_EVIDENCE));
                continue;
            }
            if (candidates.size() != 1) {
                result.add(unresolved(sourceId, HistoricalRowStatus.DUPLICATE_EVIDENCE));
                continue;
            }
            var evidence = candidates.get(0);
            if (!eventId.equals(evidence.eventId())) {
                result.add(unresolved(sourceId, HistoricalRowStatus.EVIDENCE_IDENTITY_MISMATCH));
                continue;
            }
            if (match.getMatchDate() == null || evidence.eventDate() == null) {
                result.add(unresolved(sourceId, HistoricalRowStatus.MISSING_DATE));
                continue;
            }
            if (!match.getMatchDate().equals(evidence.eventDate())) {
                result.add(unresolved(sourceId, HistoricalRowStatus.DATE_MISMATCH));
                continue;
            }
            if (blank(evidence.homeTeamProviderId()) || blank(evidence.awayTeamProviderId())
                    || evidence.homeTeamProviderId().equals(evidence.awayTeamProviderId())
                    || blank(evidence.payloadSha256())) {
                result.add(unresolved(sourceId, HistoricalRowStatus.INCOMPLETE_EVIDENCE));
                continue;
            }
            result.add(new HistoricalRowAssociation(sourceId, eventId, HistoricalRowStatus.EXACT_FIXTURE_MATCH,
                    evidence.eventDate(), evidence.homeTeamProviderId(), evidence.awayTeamProviderId(),
                    evidence.payloadSha256()));
        }
        return List.copyOf(result);
    }

    private boolean blank(String value) { return value == null || value.isBlank(); }

    private HistoricalRowAssociation unresolved(String sourceId, HistoricalRowStatus status) {
        return new HistoricalRowAssociation(sourceId, null, status, null, null, null, null);
    }

    public enum HistoricalRowStatus {
        EXACT_FIXTURE_MATCH, MISSING_SOURCE_MATCH_ID, NON_ESPN_SOURCE_ID,
        INVALID_ESPN_SOURCE_ID, DUPLICATE_HISTORICAL_SOURCE_ID, MISSING_EVIDENCE,
        DUPLICATE_EVIDENCE, EVIDENCE_IDENTITY_MISMATCH, MISSING_DATE,
        DATE_MISMATCH, INCOMPLETE_EVIDENCE, INVALID_HISTORICAL_ROW
    }

    public record HistoricalRowAssociation(String sourceMatchId, String eventId, HistoricalRowStatus status,
            java.time.LocalDate eventDate, String homeTeamProviderId, String awayTeamProviderId,
            String sourcePayloadSha256) {
        public boolean isExactFixtureMatch() { return status == HistoricalRowStatus.EXACT_FIXTURE_MATCH; }
    }


}
