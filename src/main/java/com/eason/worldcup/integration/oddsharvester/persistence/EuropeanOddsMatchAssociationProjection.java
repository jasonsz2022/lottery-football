package com.eason.worldcup.integration.oddsharvester.persistence;

import com.eason.worldcup.integration.oddsharvester.OddsHarvesterMatchMatcher;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsMatch;
import com.eason.worldcup.model.MatchSchedule;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;

/**
 * Rebuildable, read-only association projection over archived quote observations.
 * Raw batches remain authoritative; this projection never edits or drops evidence.
 *
 * The schedule-aware quote query service uses this projection to rebuild
 * associations from retained source fixtures. This remains a derived, read-only
 * view and is not wired into DataRepository or PredictionService read paths.
 * Callers supply quote observations and source events grouped by archive batch.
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

    private record FixtureIdentity(String league, String season, String home, String away, String kickoff) {
        private static final DateTimeFormatter UTC_EXPORT =
                DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss 'UTC'", Locale.ROOT);
        private static final DateTimeFormatter LOCAL_EXPORT =
                DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss", Locale.ROOT);

        static FixtureIdentity of(EuropeanOddsMatch source) {
            return new FixtureIdentity(clean(source.leagueName()), clean(source.season()),
                    clean(source.homeTeam()), clean(source.awayTeam()), canonicalKickoff(source.kickoffRaw()));
        }

        private static String canonicalKickoff(String value) {
            if (value == null || value.isBlank()) return "";
            String raw = value.trim();
            try {
                return "instant:" + OffsetDateTime.parse(raw).toInstant();
            } catch (DateTimeParseException ignored) {
                // Try the source's documented UTC export and ISO instant forms.
            }
            try {
                return "instant:" + Instant.parse(raw);
            } catch (DateTimeParseException ignored) {
                // Continue with the explicit UTC export format.
            }
            try {
                return "instant:" + LocalDateTime.parse(raw, UTC_EXPORT).toInstant(ZoneOffset.UTC);
            } catch (DateTimeParseException ignored) {
                // A timestamp without a zone must not be assigned an assumed timezone.
            }
            try {
                return "local:" + LocalDateTime.parse(raw);
            } catch (DateTimeParseException ignored) {
                // Support the documented export without its optional UTC suffix as local time.
            }
            try {
                return "local:" + LocalDateTime.parse(raw, LOCAL_EXPORT);
            } catch (DateTimeParseException ignored) {
                return "raw:" + clean(raw);
            }
        }

        private static String clean(String value) {
            return value == null ? "" : value.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        }
    }

    private final OddsHarvesterMatchMatcher matcher;

    public EuropeanOddsMatchAssociationProjection(OddsHarvesterMatchMatcher matcher) {
        this.matcher = Objects.requireNonNull(matcher, "matcher");
    }

    /**
     * Legacy flat-input contract. A repeated ID is ambiguous because the input
     * carries no batch provenance with which to distinguish a repeated snapshot
     * from a duplicate event inside one source batch.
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
                result.add(classify(observation, Status.MISSING_SOURCE_EVENT, "", List.of(),
                        "SOURCE_EVENT_NOT_AVAILABLE"));
            } else if (matches.size() != 1) {
                result.add(classify(observation, Status.DUPLICATE_SOURCE_EVENT_ID, "", List.of(),
                        "SOURCE_EVENT_ID_IS_NOT_UNIQUE_WITHOUT_BATCH_PROVENANCE"));
            } else {
                result.add(match(observation, matches.get(0), schedules));
            }
        }
        return List.copyOf(result);
    }

    /**
     * Batch-aware contract. Repeated source IDs across batches are accepted only
     * when their fixture identity is consistent. A duplicate within one batch,
     * or conflicting fixture identities across batches, is quarantined.
     * Each quote is associated only with the source event from its own batch.
     */
    public List<AssociatedObservation> projectByBatch(
            List<EuropeanOddsQuoteQueryService.Observation> observations,
            Map<String, List<EuropeanOddsMatch>> sourceMatchesByBatch,
            List<MatchSchedule> schedules) {
        Objects.requireNonNull(observations, "observations");
        Map<String, List<EuropeanOddsMatch>> bySourceId = new HashMap<>();
        if (sourceMatchesByBatch != null) {
            for (List<EuropeanOddsMatch> batchMatches : sourceMatchesByBatch.values()) {
                if (batchMatches == null) continue;
                for (EuropeanOddsMatch source : batchMatches) {
                    if (source == null || source.sourceMatchId() == null || source.sourceMatchId().isBlank()) continue;
                    bySourceId.computeIfAbsent(source.sourceMatchId(), ignored -> new ArrayList<>()).add(source);
                }
            }
        }

        Map<String, Set<FixtureIdentity>> identitiesBySourceId = new HashMap<>();
        bySourceId.forEach((sourceId, matches) -> {
            Set<FixtureIdentity> identities = new HashSet<>();
            matches.forEach(source -> identities.add(FixtureIdentity.of(source)));
            identitiesBySourceId.put(sourceId, identities);
        });

        List<AssociatedObservation> result = new ArrayList<>(observations.size());
        for (var observation : observations) {
            String sourceId = observation.quote().sourceMatchId();
            List<EuropeanOddsMatch> allMatches = bySourceId.getOrDefault(sourceId, List.of());
            if (identitiesBySourceId.getOrDefault(sourceId, Set.of()).size() > 1) {
                result.add(classify(observation, Status.DUPLICATE_SOURCE_EVENT_ID, "",
                        List.of(), "SOURCE_EVENT_ID_HAS_CONFLICTING_FIXTURE_IDENTITIES"));
                continue;
            }

            List<EuropeanOddsMatch> batchMatches = sourceMatchesByBatch == null
                    ? List.of()
                    : sourceMatchesByBatch.getOrDefault(observation.batchId(), List.of());
            List<EuropeanOddsMatch> matchingBatchEvents = batchMatches == null ? List.of()
                    : batchMatches.stream()
                    .filter(source -> source != null && sourceId.equals(source.sourceMatchId()))
                    .toList();

            if (matchingBatchEvents.isEmpty()) {
                result.add(classify(observation, Status.MISSING_SOURCE_EVENT, "",
                        List.of(), allMatches.isEmpty()
                                ? "SOURCE_EVENT_NOT_AVAILABLE"
                                : "SOURCE_EVENT_NOT_PRESENT_IN_QUOTE_BATCH"));
            } else if (matchingBatchEvents.size() != 1) {
                result.add(classify(observation, Status.DUPLICATE_SOURCE_EVENT_ID, "",
                        List.of(), "SOURCE_EVENT_ID_IS_NOT_UNIQUE_WITHIN_BATCH"));
            } else {
                result.add(match(observation, matchingBatchEvents.get(0), schedules));
            }
        }
        return List.copyOf(result);
    }

    private AssociatedObservation match(
            EuropeanOddsQuoteQueryService.Observation observation,
            EuropeanOddsMatch source,
            List<MatchSchedule> schedules) {
        OddsHarvesterMatchMatcher.Result match = matcher.match(source, schedules);
        Status status = switch (match.status()) {
            case MATCHED -> Status.MATCHED;
            case NO_MATCH -> Status.NO_MATCH;
            case AMBIGUOUS -> Status.AMBIGUOUS;
            case INVALID_SOURCE_DATE -> Status.INVALID_SOURCE_DATE;
        };
        return classify(observation, status,
                status == Status.MATCHED ? match.applicationMatchId() : "",
                match.candidateMatchIds(), match.reason());
    }

    private static AssociatedObservation classify(
            EuropeanOddsQuoteQueryService.Observation observation,
            Status status,
            String applicationMatchId,
            List<String> candidateMatchIds,
            String reason) {
        return new AssociatedObservation(observation, status, applicationMatchId, candidateMatchIds, reason);
    }
}
