package com.eason.worldcup.integration.teamidentity;

import com.eason.worldcup.model.HistoricalMatch;
import com.eason.worldcup.model.HistoricalMatchType;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Read-only projection of historical match rows onto explicitly verified team identities.
 *
 * Historical source match IDs remain provenance only. Competition scopes and entity types
 * must be supplied explicitly; this adapter never promotes display names or legacy CSV
 * labels into verified identities and never invokes an Analyzer.
 */
public final class HistoricalMatchIdentityProjection {
    public enum Status {
        RESOLVED,
        NULL_MATCH_RECORD,
        MISSING_SOURCE_MATCH_ID,
        DUPLICATE_SOURCE_MATCH_ID,
        MISSING_MATCH_DATE,
        MISSING_SOURCE_COMPETITION,
        UNMAPPED_COMPETITION,
        MISSING_TEAM_NAME,
        HOME_UNRESOLVED,
        AWAY_UNRESOLVED,
        HOME_AMBIGUOUS,
        AWAY_AMBIGUOUS,
        HOME_CONFLICTING_EVIDENCE,
        AWAY_CONFLICTING_EVIDENCE,
        SAME_TEAM_ON_BOTH_SIDES
    }

    /** Explicit mapping from one historical source-competition label to verified identity scope. */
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

    public record TeamResolution(
            TeamIdentityRegistry.ResolutionStatus status,
            String teamId,
            String reasonCode) {
        public TeamResolution {
            Objects.requireNonNull(status, "status");
            require(reasonCode, "reasonCode");
            if ((status == TeamIdentityRegistry.ResolutionStatus.MATCHED) != (teamId != null)) {
                throw new IllegalArgumentException("only MATCHED team resolutions may contain a teamId");
            }
        }
    }

    public record ProjectedMatch(
            int inputRowNumber,
            String sourceMatchId,
            Status status,
            String reasonCode,
            String competitionId,
            LocalDate matchDate,
            String homeTeamId,
            String awayTeamId,
            Integer homeScore,
            Integer awayScore,
            HistoricalMatchType matchType,
            boolean neutral,
            TeamResolution homeResolution,
            TeamResolution awayResolution) {
        public ProjectedMatch {
            if (inputRowNumber < 1) throw new IllegalArgumentException("inputRowNumber must be positive");
            Objects.requireNonNull(status, "status");
            require(reasonCode, "reasonCode");
            if (status == Status.RESOLVED
                    && (competitionId == null || matchDate == null || homeTeamId == null || awayTeamId == null)) {
                throw new IllegalArgumentException("resolved match requires competition, date and both team IDs");
            }
        }
    }

    public record Result(List<ProjectedMatch> matches) {
        public Result {
            matches = List.copyOf(matches);
        }

        public long resolvedCount() {
            return matches.stream().filter(row -> row.status() == Status.RESOLVED).count();
        }

        public long quarantinedCount() {
            return matches.size() - resolvedCount();
        }
    }

    private final TeamIdentityRegistry registry;

    public HistoricalMatchIdentityProjection(TeamIdentityRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    /**
     * Projects rows in input order. The context map is keyed by the exact sourceCompetition
     * value from each historical row; no fuzzy or normalized competition mapping is attempted.
     */
    public Result project(
            Collection<HistoricalMatch> historicalMatches,
            Map<String, CompetitionContext> contextsBySourceCompetition) {
        Objects.requireNonNull(historicalMatches, "historicalMatches");
        Objects.requireNonNull(contextsBySourceCompetition, "contextsBySourceCompetition");
        Map<String, CompetitionContext> contexts = Map.copyOf(contextsBySourceCompetition);

        List<HistoricalMatch> rows = new ArrayList<>(historicalMatches);
        Map<String, Integer> sourceIdCounts = new HashMap<>();
        for (HistoricalMatch row : rows) {
            if (row != null && !blank(row.getSourceMatchId())) {
                sourceIdCounts.merge(row.getSourceMatchId(), 1, Integer::sum);
            }
        }

        List<ProjectedMatch> projected = new ArrayList<>(rows.size());
        for (int i = 0; i < rows.size(); i++) {
            HistoricalMatch row = rows.get(i);
            int rowNumber = i + 1;
            if (row == null) {
                projected.add(empty(rowNumber, null, Status.NULL_MATCH_RECORD, "NULL_HISTORICAL_MATCH"));
                continue;
            }
            String sourceId = row.getSourceMatchId();
            if (blank(sourceId)) {
                projected.add(empty(rowNumber, sourceId, Status.MISSING_SOURCE_MATCH_ID,
                        "HISTORICAL_SOURCE_MATCH_ID_REQUIRED_FOR_TRACEABILITY"));
                continue;
            }
            if (sourceIdCounts.getOrDefault(sourceId, 0) > 1) {
                projected.add(empty(rowNumber, sourceId, Status.DUPLICATE_SOURCE_MATCH_ID,
                        "SOURCE_MATCH_ID_IS_NOT_UNIQUE_IN_INPUT"));
                continue;
            }
            if (row.getMatchDate() == null) {
                projected.add(empty(rowNumber, sourceId, Status.MISSING_MATCH_DATE,
                        "HISTORICAL_MATCH_DATE_REQUIRED"));
                continue;
            }
            if (blank(row.getSourceCompetition())) {
                projected.add(empty(rowNumber, sourceId, Status.MISSING_SOURCE_COMPETITION,
                        "HISTORICAL_SOURCE_COMPETITION_REQUIRED"));
                continue;
            }
            CompetitionContext context = contexts.get(row.getSourceCompetition());
            if (context == null) {
                projected.add(empty(rowNumber, sourceId, Status.UNMAPPED_COMPETITION,
                        "NO_EXPLICIT_COMPETITION_IDENTITY_CONTEXT"));
                continue;
            }
            if (blank(row.getHomeTeam()) || blank(row.getAwayTeam())) {
                projected.add(empty(rowNumber, sourceId, Status.MISSING_TEAM_NAME,
                        "BOTH_HISTORICAL_TEAM_NAMES_ARE_REQUIRED"));
                continue;
            }

            TeamResolution home = resolve(row.getHomeTeam(), row.getMatchDate(), context);
            TeamResolution away = resolve(row.getAwayTeam(), row.getMatchDate(), context);
            Status failure = resolutionFailure(home, away);
            if (failure != null) {
                projected.add(new ProjectedMatch(rowNumber, sourceId, failure,
                        failure.name(), context.competitionId(), row.getMatchDate(),
                        null, null, row.getHomeScore(), row.getAwayScore(), row.getMatchType(),
                        row.isNeutral(), home, away));
                continue;
            }
            if (home.teamId().equals(away.teamId())) {
                projected.add(new ProjectedMatch(rowNumber, sourceId, Status.SAME_TEAM_ON_BOTH_SIDES,
                        "HOME_AND_AWAY_RESOLVE_TO_THE_SAME_TEAM_ID", context.competitionId(),
                        row.getMatchDate(), null, null, row.getHomeScore(), row.getAwayScore(),
                        row.getMatchType(), row.isNeutral(), home, away));
                continue;
            }
            projected.add(new ProjectedMatch(rowNumber, sourceId, Status.RESOLVED, "BOTH_TEAMS_EXACTLY_VERIFIED",
                    context.competitionId(), row.getMatchDate(), home.teamId(), away.teamId(),
                    row.getHomeScore(), row.getAwayScore(), row.getMatchType(), row.isNeutral(), home, away));
        }
        return new Result(projected);
    }

    private TeamResolution resolve(String alias, LocalDate date, CompetitionContext context) {
        TeamIdentityRegistry.Resolution resolution = registry.resolve(new TeamIdentityRegistry.Query(
                alias, null, null, context.locale(), context.identityCompetitionScope(),
                context.territory(), context.entityType(), date));
        return new TeamResolution(resolution.status(), resolution.teamId(), resolution.reasonCode());
    }

    private static Status resolutionFailure(TeamResolution home, TeamResolution away) {
        if (home.status() != TeamIdentityRegistry.ResolutionStatus.MATCHED) {
            return mapFailure(home.status(), true);
        }
        if (away.status() != TeamIdentityRegistry.ResolutionStatus.MATCHED) {
            return mapFailure(away.status(), false);
        }
        return null;
    }

    private static Status mapFailure(TeamIdentityRegistry.ResolutionStatus status, boolean home) {
        return switch (status) {
            case MATCHED -> throw new IllegalArgumentException("MATCHED is not a failure");
            case UNRESOLVED -> home ? Status.HOME_UNRESOLVED : Status.AWAY_UNRESOLVED;
            case AMBIGUOUS -> home ? Status.HOME_AMBIGUOUS : Status.AWAY_AMBIGUOUS;
            case CONFLICTING_EVIDENCE -> home ? Status.HOME_CONFLICTING_EVIDENCE : Status.AWAY_CONFLICTING_EVIDENCE;
        };
    }

    private static ProjectedMatch empty(int rowNumber, String sourceId, Status status, String reason) {
        return new ProjectedMatch(rowNumber, sourceId, status, reason, null, null, null, null,
                null, null, null, false, null, null);
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static void require(String value, String field) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(field + " is required");
    }
}
