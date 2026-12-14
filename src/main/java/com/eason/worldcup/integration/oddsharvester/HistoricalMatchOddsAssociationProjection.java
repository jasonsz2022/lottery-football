package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.teamidentity.HistoricalMatchIdentityProjection;
import com.eason.worldcup.integration.teamidentity.TeamIdentityRegistry;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Read-only, offline association between OddsHarvester event identities and
 * verified historical match identities. Source IDs are retained independently;
 * neither source's ID is ever treated as the other's.
 */
public final class HistoricalMatchOddsAssociationProjection {
    private static final DateTimeFormatter KICKOFF =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss 'UTC'");

    public enum Status {
        MATCHED,
        NULL_SOURCE_MATCH,
        MISSING_SOURCE_SYSTEM,
        MISSING_SOURCE_MATCH_ID,
        DUPLICATE_SOURCE_ID,
        MISSING_SOURCE_COMPETITION,
        UNMAPPED_SOURCE_COMPETITION,
        INVALID_SOURCE_KICKOFF,
        MISSING_SOURCE_TEAM,
        HOME_TEAM_UNRESOLVED,
        AWAY_TEAM_UNRESOLVED,
        HOME_TEAM_AMBIGUOUS,
        AWAY_TEAM_AMBIGUOUS,
        HOME_TEAM_CONFLICTING_EVIDENCE,
        AWAY_TEAM_CONFLICTING_EVIDENCE,
        SAME_TEAM_ON_BOTH_SIDES,
        NO_HISTORICAL_MATCH,
        AMBIGUOUS_HISTORICAL_MATCH,
        INVALID_HISTORICAL_CANDIDATE
    }

    /** Exact source namespace + competition label + season mapping. */
    public record CompetitionKey(String sourceSystem, String leagueName, String season) {
        public CompetitionKey {
            require(sourceSystem, "sourceSystem");
            require(leagueName, "leagueName");
            season = season == null ? "" : season.trim();
        }
    }

    /** Explicit bridge from one OddsHarvester competition to verified identity scope. */
    public record CompetitionContext(
            String competitionId,
            String identityCompetitionScope,
            String territory,
            String locale,
            TeamIdentityRegistry.EntityType entityType) {
        public CompetitionContext {
            require(competitionId, "competitionId");
            Objects.requireNonNull(entityType, "entityType");
        }
    }

    /** Event metadata parsed from one archived OddsHarvester batch. */
    public record SourceMatch(
            String sourceSystem,
            String sourceMatchId,
            String leagueName,
            String season,
            String homeTeam,
            String awayTeam,
            String kickoffRaw) {}

    public record Association(
            int inputRowNumber,
            Status status,
            String reasonCode,
            String sourceSystem,
            String sourceMatchId,
            String historicalSourceMatchId,
            String competitionId,
            LocalDate matchDate,
            String homeTeamId,
            String awayTeamId,
            List<String> candidateHistoricalSourceMatchIds) {
        public Association {
            if (inputRowNumber < 1) throw new IllegalArgumentException("inputRowNumber must be positive");
            Objects.requireNonNull(status, "status");
            require(reasonCode, "reasonCode");
            candidateHistoricalSourceMatchIds = candidateHistoricalSourceMatchIds == null
                    ? List.of() : List.copyOf(candidateHistoricalSourceMatchIds);
            if (status == Status.MATCHED
                    && (historicalSourceMatchId == null || competitionId == null || matchDate == null
                    || homeTeamId == null || awayTeamId == null)) {
                throw new IllegalArgumentException("matched association requires complete verified identity");
            }
        }
    }

    public record Result(List<Association> associations) {
        public Result {
            associations = List.copyOf(associations);
        }
        public long matchedCount() {
            return associations.stream().filter(row -> row.status() == Status.MATCHED).count();
        }
        public long quarantinedCount() {
            return associations.size() - matchedCount();
        }
    }

    private final TeamIdentityRegistry registry;

    public HistoricalMatchOddsAssociationProjection(TeamIdentityRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    /**
     * Associates source events only when explicit competition context, date,
     * verified home/away identities and orientation produce exactly one
     * RESOLVED historical candidate. Duplicate source IDs are scoped by
     * (sourceSystem, sourceMatchId), never by raw ID alone.
     */
    public Result project(
            Collection<SourceMatch> sourceMatches,
            Collection<HistoricalMatchIdentityProjection.ProjectedMatch> historicalMatches,
            Map<CompetitionKey, CompetitionContext> competitionContexts) {
        Objects.requireNonNull(sourceMatches, "sourceMatches");
        Objects.requireNonNull(historicalMatches, "historicalMatches");
        Objects.requireNonNull(competitionContexts, "competitionContexts");

        List<SourceMatch> sources = new ArrayList<>(sourceMatches);
        List<HistoricalMatchIdentityProjection.ProjectedMatch> history = new ArrayList<>(historicalMatches);
        Map<SourceKey, Integer> sourceIdCounts = new HashMap<>();
        Map<String, Integer> historicalIdCounts = new HashMap<>();
        for (SourceMatch source : sources) {
            if (source != null && !blank(source.sourceSystem()) && !blank(source.sourceMatchId())) {
                sourceIdCounts.merge(new SourceKey(source.sourceSystem(), source.sourceMatchId()), 1, Integer::sum);
            }
        }
        for (var historical : history) {
            if (historical != null && !blank(historical.sourceMatchId())) {
                historicalIdCounts.merge(historical.sourceMatchId(), 1, Integer::sum);
            }
        }

        List<Association> result = new ArrayList<>(sources.size());
        for (int i = 0; i < sources.size(); i++) {
            SourceMatch source = sources.get(i);
            int row = i + 1;
            if (source == null) {
                result.add(empty(row, null, null, Status.NULL_SOURCE_MATCH, "NULL_ODDSHAREVESTER_MATCH"));
                continue;
            }
            if (blank(source.sourceSystem())) {
                result.add(empty(row, source.sourceSystem(), source.sourceMatchId(),
                        Status.MISSING_SOURCE_SYSTEM, "SOURCE_SYSTEM_REQUIRED_FOR_ID_NAMESPACE"));
                continue;
            }
            if (blank(source.sourceMatchId())) {
                result.add(empty(row, source.sourceSystem(), source.sourceMatchId(),
                        Status.MISSING_SOURCE_MATCH_ID, "ODDSHAREVESTER_SOURCE_MATCH_ID_REQUIRED"));
                continue;
            }
            if (sourceIdCounts.getOrDefault(new SourceKey(source.sourceSystem(), source.sourceMatchId()), 0) > 1) {
                result.add(empty(row, source.sourceSystem(), source.sourceMatchId(),
                        Status.DUPLICATE_SOURCE_ID, "SOURCE_ID_DUPLICATED_WITHIN_SOURCE_SYSTEM"));
                continue;
            }
            if (blank(source.leagueName())) {
                result.add(empty(row, source.sourceSystem(), source.sourceMatchId(),
                        Status.MISSING_SOURCE_COMPETITION, "SOURCE_LEAGUE_NAME_REQUIRED"));
                continue;
            }
            CompetitionKey key = new CompetitionKey(source.sourceSystem(), source.leagueName(), source.season());
            CompetitionContext context = competitionContexts.get(key);
            if (context == null) {
                result.add(empty(row, source.sourceSystem(), source.sourceMatchId(),
                        Status.UNMAPPED_SOURCE_COMPETITION, "NO_EXACT_SOURCE_COMPETITION_CONTEXT"));
                continue;
            }
            LocalDate date = parseUtcDate(source.kickoffRaw());
            if (date == null) {
                result.add(empty(row, source.sourceSystem(), source.sourceMatchId(),
                        Status.INVALID_SOURCE_KICKOFF, "SOURCE_KICKOFF_MUST_MATCH_DOCUMENTED_UTC_FORMAT"));
                continue;
            }
            if (blank(source.homeTeam()) || blank(source.awayTeam())) {
                result.add(empty(row, source.sourceSystem(), source.sourceMatchId(),
                        Status.MISSING_SOURCE_TEAM, "BOTH_SOURCE_TEAM_NAMES_REQUIRED"));
                continue;
            }

            var home = registry.resolve(query(source.homeTeam(), date, context));
            var away = registry.resolve(query(source.awayTeam(), date, context));
            Status identityFailure = resolutionFailure(home.status(), away.status());
            if (identityFailure != null) {
                result.add(empty(row, source.sourceSystem(), source.sourceMatchId(),
                        identityFailure, identityFailure.name()));
                continue;
            }
            if (home.teamId().equals(away.teamId())) {
                result.add(empty(row, source.sourceSystem(), source.sourceMatchId(),
                        Status.SAME_TEAM_ON_BOTH_SIDES, "SOURCE_HOME_AND_AWAY_RESOLVE_TO_SAME_TEAM"));
                continue;
            }

            List<HistoricalMatchIdentityProjection.ProjectedMatch> candidates = history.stream()
                    .filter(Objects::nonNull)
                    .filter(h -> h.status() == HistoricalMatchIdentityProjection.Status.RESOLVED)
                    .filter(h -> !blank(h.sourceMatchId()))
                    .filter(h -> h.competitionId().equals(context.competitionId()))
                    .filter(h -> date.equals(h.matchDate()))
                    .filter(h -> home.teamId().equals(h.homeTeamId()))
                    .filter(h -> away.teamId().equals(h.awayTeamId()))
                    .toList();
            if (candidates.stream().anyMatch(h -> historicalIdCounts.getOrDefault(h.sourceMatchId(), 0) > 1)) {
                result.add(empty(row, source.sourceSystem(), source.sourceMatchId(),
                        Status.INVALID_HISTORICAL_CANDIDATE, "HISTORICAL_SOURCE_ID_NOT_UNIQUE"));
                continue;
            }
            List<String> candidateIds = candidates.stream()
                    .map(HistoricalMatchIdentityProjection.ProjectedMatch::sourceMatchId)
                    .distinct().sorted().toList();
            if (candidateIds.isEmpty()) {
                result.add(empty(row, source.sourceSystem(), source.sourceMatchId(),
                        Status.NO_HISTORICAL_MATCH, "NO_EXACT_COMPETITION_DATE_AND_HOME_AWAY_ID_MATCH"));
            } else if (candidateIds.size() > 1) {
                result.add(new Association(row, Status.AMBIGUOUS_HISTORICAL_MATCH,
                        "MULTIPLE_HISTORICAL_MATCHES_HAVE_IDENTICAL_VERIFIED_FIXTURE",
                        source.sourceSystem(), source.sourceMatchId(), null, context.competitionId(),
                        date, home.teamId(), away.teamId(), candidateIds));
            } else {
                result.add(new Association(row, Status.MATCHED, "UNIQUE_VERIFIED_CROSS_SOURCE_FIXTURE",
                        source.sourceSystem(), source.sourceMatchId(), candidateIds.get(0),
                        context.competitionId(), date, home.teamId(), away.teamId(), candidateIds));
            }
        }
        return new Result(result);
    }

    private static TeamIdentityRegistry.Query query(String alias, LocalDate date, CompetitionContext context) {
        return new TeamIdentityRegistry.Query(alias, null, null, context.locale(),
                context.identityCompetitionScope(), context.territory(), context.entityType(), date);
    }

    private static Status resolutionFailure(
            TeamIdentityRegistry.ResolutionStatus home, TeamIdentityRegistry.ResolutionStatus away) {
        if (home != TeamIdentityRegistry.ResolutionStatus.MATCHED) return mapFailure(home, true);
        if (away != TeamIdentityRegistry.ResolutionStatus.MATCHED) return mapFailure(away, false);
        return null;
    }

    private static Status mapFailure(TeamIdentityRegistry.ResolutionStatus status, boolean home) {
        return switch (status) {
            case MATCHED -> throw new IllegalArgumentException("MATCHED is not a failure");
            case UNRESOLVED -> home ? Status.HOME_TEAM_UNRESOLVED : Status.AWAY_TEAM_UNRESOLVED;
            case AMBIGUOUS -> home ? Status.HOME_TEAM_AMBIGUOUS : Status.AWAY_TEAM_AMBIGUOUS;
            case CONFLICTING_EVIDENCE -> home
                    ? Status.HOME_TEAM_CONFLICTING_EVIDENCE : Status.AWAY_TEAM_CONFLICTING_EVIDENCE;
        };
    }

    private static LocalDate parseUtcDate(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return java.time.LocalDateTime.parse(raw.trim(), KICKOFF).toLocalDate();
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }

    private static Association empty(int row, String system, String sourceId, Status status, String reason) {
        return new Association(row, status, reason, system, sourceId, null,
                null, null, null, null, List.of());
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static void require(String value, String field) {
        if (blank(value)) throw new IllegalArgumentException(field + " is required");
    }

    private record SourceKey(String sourceSystem, String sourceMatchId) {}
}
