package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsMatch;
import com.eason.worldcup.model.MatchSchedule;
import com.eason.worldcup.util.ClubTeamNameTranslator;

import java.text.Normalizer;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Conservative, read-only bridge between OddsHarvester events and the
 * application's MatchSchedule records. Source event IDs are never treated as
 * application match IDs. A match is accepted only when date and both teams
 * agree in the same home/away orientation and exactly one schedule qualifies.
 * When both sides provide kickoff times, their wall-clock values must also agree.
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

        LocalTime sourceKickoff = parseKickoffTime(source.kickoffRaw());
        List<String> candidates = new ArrayList<>();
        boolean kickoffTimeMismatch = false;
        if (schedules != null) {
            for (MatchSchedule schedule : schedules) {
                if (schedule == null || schedule.getMatchDate() == null
                        || !sourceDate.equals(schedule.getMatchDate())) {
                    continue;
                }
                if (sameTeam(home, schedule.getHomeTeamEn(), schedule.getHomeTeamCn())
                        && sameTeam(away, schedule.getAwayTeamEn(), schedule.getAwayTeamCn())) {
                    if (schedule.getKickoffTime() != null && sourceKickoff != null
                            && !schedule.getKickoffTime().equals(sourceKickoff)) {
                        kickoffTimeMismatch = true;
                        continue;
                    }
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
                List.of(), kickoffTimeMismatch
                        ? "KICKOFF_TIME_MISMATCH_FOR_DATE_AND_HOME_AWAY_TEAMS"
                        : "NO_EXACT_DATE_AND_HOME_AWAY_TEAM_MATCH");
    }

    private static boolean sameTeam(String sourceCanonical, String english, String chinese) {
        return sourceCanonical.equals(canonicalTeam(english))
                || sourceCanonical.equals(canonicalTeam(chinese));
    }

    private static String canonicalTeam(String name) {
        if (name == null || name.isBlank()) return "";
        String rawCanonical = normalizeTeamName(name.trim());

        // Explicit aliases for the two clubs used by the OddsHarvester
        // integration fixtures. Keep these deterministic instead of relying
        // on translation-table rows that may vary by source priority.
        return switch (rawCanonical) {
            case "mancity", "manchestercity", "曼城", "曼彻斯特城" -> "manchestercity";
            case "chelsea", "切尔西" -> "chelsea";
            default -> normalizeTeamName(ClubTeamNameTranslator.translate(name.trim()));
        };
    }

    private static String normalizeTeamName(String name) {
        return Normalizer.normalize(name, Normalizer.Form.NFKD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]", "");
    }

    private static LocalTime parseKickoffTime(String raw) {
        if (raw == null) return null;
        String value = raw.trim();
        if (value.length() < 16) return null;
        try {
            return LocalTime.parse(value.substring(11, 16));
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }

    private static LocalDate parseDate(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String value = raw.trim();
        // OddsHarvester's documented export uses "yyyy-MM-dd HH:mm:ss UTC";
        // its date component is explicit and must not be shifted by a host timezone.
        if (value.length() >= 10) {
            try {
                return LocalDate.parse(value.substring(0, 10));
            } catch (DateTimeParseException ignored) {
                return null;
            }
        }
        return null;
    }
}
