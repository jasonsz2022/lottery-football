package com.eason.worldcup.integration.oddsharvester.historical;

import com.eason.worldcup.model.HistoricalMatch;
import java.time.LocalDate;
import java.util.*;

public final class HistoricalEspnHistoricalMatchAssociator {
    private static final String ESPN_PREFIX = "ESPN-";

    public List<Association> associate(Collection<HistoricalMatch> historicalMatches,
            Collection<HistoricalEspnIdentityEvidenceParser.Evidence> evidenceItems) {
        Objects.requireNonNull(historicalMatches, "historicalMatches");
        Objects.requireNonNull(evidenceItems, "evidenceItems");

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

        List<Association> result = new ArrayList<>();
        for (HistoricalMatch match : historicalMatches) {
            if (match == null) { result.add(unresolved(null, Status.INVALID_HISTORICAL_ROW)); continue; }
            String sourceId = match.getSourceMatchId();
            if (sourceId == null || sourceId.isBlank()) { result.add(unresolved(sourceId, Status.MISSING_SOURCE_MATCH_ID)); continue; }
            if (!sourceId.startsWith(ESPN_PREFIX)) { result.add(unresolved(sourceId, Status.NON_ESPN_SOURCE_ID)); continue; }
            String eventId = sourceId.substring(ESPN_PREFIX.length());
            if (eventId.isBlank()) { result.add(unresolved(sourceId, Status.INVALID_ESPN_SOURCE_ID)); continue; }
            if (historicalIdCounts.getOrDefault(sourceId, 0) != 1) {
                result.add(unresolved(sourceId, Status.DUPLICATE_HISTORICAL_SOURCE_ID)); continue;
            }
            List<HistoricalEspnIdentityEvidenceParser.Evidence> candidates =
                    evidenceByEventId.getOrDefault(eventId, List.of());
            if (candidates.isEmpty()) { result.add(unresolved(sourceId, Status.MISSING_EVIDENCE)); continue; }
            if (candidates.size() != 1) { result.add(unresolved(sourceId, Status.DUPLICATE_EVIDENCE)); continue; }
            var evidence = candidates.get(0);
            if (!"ESPN".equals(evidence.provider()) || !eventId.equals(evidence.eventId())) {
                result.add(unresolved(sourceId, Status.EVIDENCE_IDENTITY_MISMATCH)); continue;
            }
            if (match.getMatchDate() == null || evidence.eventDate() == null) {
                result.add(unresolved(sourceId, Status.MISSING_DATE)); continue;
            }
            if (!match.getMatchDate().equals(evidence.eventDate())) {
                result.add(unresolved(sourceId, Status.DATE_MISMATCH)); continue;
            }
            if (blank(evidence.homeTeamProviderId()) || blank(evidence.awayTeamProviderId())
                    || evidence.homeTeamProviderId().equals(evidence.awayTeamProviderId())
                    || blank(evidence.sourcePayloadSha256())) {
                result.add(unresolved(sourceId, Status.INCOMPLETE_EVIDENCE)); continue;
            }
            result.add(new Association(sourceId, eventId, Status.EXACT_FIXTURE_MATCH,
                    evidence.eventDate(), evidence.homeTeamProviderId(),
                    evidence.awayTeamProviderId(), evidence.sourcePayloadSha256()));
        }
        return Collections.unmodifiableList(result);
    }

    private boolean blank(String value) { return value == null || value.isBlank(); }
    private Association unresolved(String sourceId, Status status) {
        return new Association(sourceId, null, status, null, null, null, null);
    }

    public enum Status {
        EXACT_FIXTURE_MATCH, MISSING_SOURCE_MATCH_ID, NON_ESPN_SOURCE_ID,
        INVALID_ESPN_SOURCE_ID, DUPLICATE_HISTORICAL_SOURCE_ID, MISSING_EVIDENCE,
        DUPLICATE_EVIDENCE, EVIDENCE_IDENTITY_MISMATCH, MISSING_DATE,
        DATE_MISMATCH, INCOMPLETE_EVIDENCE, INVALID_HISTORICAL_ROW
    }

    public record Association(String sourceMatchId, String eventId, Status status,
            LocalDate eventDate, String homeTeamProviderId, String awayTeamProviderId,
            String sourcePayloadSha256) {
        public boolean isExactFixtureMatch() { return status == Status.EXACT_FIXTURE_MATCH; }
    }
}
