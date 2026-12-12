package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsMatch;
import com.eason.worldcup.model.MatchSchedule;
import com.eason.worldcup.util.ClubTeamNameTranslator;

import java.text.Normalizer;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Conservative, read-only bridge between OddsHarvester events and the
 * application's MatchSchedule records. Source event IDs are never treated as
 * application match IDs. A match is accepted only when date and both teams
 * agree in the same home/away orientation and exactly one schedule qualifies.
 */
public final class OddsHarvesterMatchMatcher {
    public enum Status { MATCHED, NO_MATCH, AMBIGUOUS, INVALID_SOURCE_DATE }

    public record Result(
            Status status,
            String sourceMatchId,
            String applicationMatchId,
            List<String> candidateMatchIds,
            String reason) {
        public Result {
            candidateMatchIds = candidateMatchIds == null ? List.of() : List.copyOf(candidateMatchIds);
        }
    }

    public Result match(EuropeanOddsMatch source, List<MatchSchedule> schedules) {
        if (source == null) {
            throw new IllegalArgumentException("source match must not be null");
        }
        LocalDate sourceDate = parseDate(source.kickoffRaw());
        if (sourceDate == null) {
            return new Result(Status.INVALID_SOURCE_DATE, source.sourceMatchId(), null,
                    List.of(), "SOURCE_KICKOFF_DATE_UNPARSEABLE");
        }
        String home = canonicalTeam(source.homeTeam());
        String away = canonicalTeam(source.awayTeam());
        if (home.isBlank() || away.isBlank()) {
            return new Result(Status.NO_MATCH, source.sourceMatchId(), null,
                    List.of(), "SOURCE_TEAM_NAME_MISSING");
        }

        List<String> candidates = new ArrayList<>();
        if (schedules != null) {
            for (MatchSchedule schedule : schedules) {
                if (schedule == null || schedule.getMatchDate() == null
                        || !sourceDate.equals(schedule.getMatchDate())) {
                    continue;
                }
                if (sameTeam(home, schedule.getHomeTeamEn(), schedule.getHomeTeamCn())
                        && sameTeam(away, schedule.getAwayTeamEn(), schedule.getAwayTeamCn())) {
                    if (schedule.getMatchId() != null && !schedule.getMatchId().isBlank()) {
                        candidates.add(schedule.getMatchId());
                    }
                }
            }
        }
        if (candidates.size() == 1) {
            return new Result(Status.MATCHED, source.sourceMatchId(), candidates.get(0),
                    candidates, "EXACT_DATE_AND_HOME_AWAY_TEAM_MATCH");
        }
        if (candidates.size() > 1) {
            return new Result(Status.AMBIGUOUS, source.sourceMatchId(), null,
                    candidates, "MULTIPLE_SCHEDULES_MATCH_EXACT_DATE_AND_TEAMS");
        }
        return new Result(Status.NO_MATCH, source.sourceMatchId(), null,
                List.of(), "NO_EXACT_DATE_AND_HOME_AWAY_TEAM_MATCH");
    }

    private static boolean sameTeam(String sourceCanonical, String english, String chinese) {
        return sourceCanonical.equals(canonicalTeam(english))
                || sourceCanonical.equals(canonicalTeam(chinese));
    }

    private static String canonicalTeam(String name) {
        if (name == null || name.isBlank()) return "";
        String translated = ClubTeamNameTranslator.translate(name.trim());
        return Normalizer.normalize(translated, Normalizer.Form.NFKD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]", "");
    }

    private static LocalDate parseDate(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String value = raw.trim();
        try {
            return OffsetDateTime.parse(value, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss z", Locale.ROOT))
                    .toLocalDate();
        } catch (DateTimeParseException ignored) {
            // Try the ISO offset form next.
        }
        try {
            return OffsetDateTime.parse(value).toLocalDate();
        } catch (DateTimeParseException ignored) {
            // OddsHarvester may emit a local timestamp without an offset.
        }
        try {
            return LocalDateTime.parse(value, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT))
                    .toLocalDate();
        } catch (DateTimeParseException ignored) {
            // Finally accept a date-only value.
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }
}
