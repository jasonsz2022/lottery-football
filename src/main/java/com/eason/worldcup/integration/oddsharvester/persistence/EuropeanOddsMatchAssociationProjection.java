package com.eason.worldcup.integration.oddsharvester.persistence;

import com.eason.worldcup.integration.oddsharvester.OddsHarvesterMatchMatcher;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsMatch;
import com.eason.worldcup.model.MatchSchedule;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Rebuildable, read-only association projection over archived quote observations.
 * Raw batches remain authoritative; this projection never edits or drops evidence.
 */
public final class EuropeanOddsMatchAssociationProjection {
    public enum Status {
        MATCHED, NO_MATCH, AMBIGUOUS, INVALID_SOURCE_DATE,
        MISSING_SOURCE_EVENT, DUPLICATE_SOURCE_EVENT_ID
    }

    public record AssociatedObservation(
            EuropeanOddsQuoteQueryService.Observation observation,
            Status status,
            String applicationMatchId,
            List<String> candidateMatchIds,
            String reason) {
        public AssociatedObservation {
            Objects.requireNonNull(observation, "observation");
            Objects.requireNonNull(status, "status");
            candidateMatchIds = candidateMatchIds == null ? List.of() : List.copyOf(candidateMatchIds);
            applicationMatchId = applicationMatchId == null ? "" : applicationMatchId;
            reason = reason == null ? "" : reason;
            if (status != Status.MATCHED && !applicationMatchId.isBlank()) {
                throw new IllegalArgumentException("only matched observations may carry an application match ID");
            }
            if (status == Status.MATCHED && applicationMatchId.isBlank()) {
                throw new IllegalArgumentException("matched observations require an application match ID");
            }
        }
    }

    private final OddsHarvesterMatchMatcher matcher;

    public EuropeanOddsMatchAssociationProjection(OddsHarvesterMatchMatcher matcher) {
        this.matcher = Objects.requireNonNull(matcher, "matcher");
    }

    /**
     * Associates only source events that have one unique source ID and one unique
     * exact application schedule match. Missing, duplicate, ambiguous and invalid
     * events remain represented by their original archived quote observations.
     */
    public List<AssociatedObservation> project(
            List<EuropeanOddsQuoteQueryService.Observation> observations,
            List<EuropeanOddsMatch> sourceMatches,
            List<MatchSchedule> schedules) {
        Objects.requireNonNull(observations, "observations");
        Map<String, List<EuropeanOddsMatch>> bySourceId = new HashMap<>();
        if (sourceMatches != null) {
            for (EuropeanOddsMatch source : sourceMatches) {
                if (source == null || source.sourceMatchId() == null || source.sourceMatchId().isBlank()) continue;
                bySourceId.computeIfAbsent(source.sourceMatchId(), ignored -> new ArrayList<>()).add(source);
            }
        }

        List<AssociatedObservation> result = new ArrayList<>(observations.size());
        for (var observation : observations) {
            String sourceId = observation.quote().sourceMatchId();
            List<EuropeanOddsMatch> matches = bySourceId.getOrDefault(sourceId, List.of());
            if (matches.isEmpty()) {
                result.add(new AssociatedObservation(observation, Status.MISSING_SOURCE_EVENT,
                        "", List.of(), "SOURCE_EVENT_NOT_AVAILABLE"));
                continue;
            }
            if (matches.size() != 1) {
                result.add(new AssociatedObservation(observation, Status.DUPLICATE_SOURCE_EVENT_ID,
                        "", List.of(), "SOURCE_EVENT_ID_IS_NOT_UNIQUE"));
                continue;
            }
            OddsHarvesterMatchMatcher.Result match = matcher.match(matches.get(0), schedules);
            Status status = switch (match.status()) {
                case MATCHED -> Status.MATCHED;
                case NO_MATCH -> Status.NO_MATCH;
                case AMBIGUOUS -> Status.AMBIGUOUS;
                case INVALID_SOURCE_DATE -> Status.INVALID_SOURCE_DATE;
            };
            result.add(new AssociatedObservation(observation, status,
                    status == Status.MATCHED ? match.applicationMatchId() : "",
                    match.candidateMatchIds(), match.reason()));
        }
        return List.copyOf(result);
    }
}
