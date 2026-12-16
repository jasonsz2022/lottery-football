package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsMatch;
import com.eason.worldcup.model.MatchSchedule;
import com.eason.worldcup.util.ClubTeamNameTranslator;

import java.text.Normalizer;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Objects;

/**
 * Conservative, read-only bridge between OddsHarvester events and the
 * application's MatchSchedule records. Source event IDs are never treated as
 * application match IDs. A match is accepted only when date, kickoff time,
 * and both teams agree in the same home/away orientation and exactly one
 * schedule qualifies. Missing or unparseable kickoff times fail closed.
 * Zoned source kickoff values are converted to the configured schedule zone
 * before comparison with the application's timezone-free schedule fields.
 */
public final class OddsHarvesterMatchMatcher {
    private static final DateTimeFormatter UTC_EXPORT =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss 'UTC'", Locale.ROOT);
    private static final DateTimeFormatter LOCAL_EXPORT =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss", Locale.ROOT);

    private final ZoneId scheduleZone;

    /**
     * Immutable date index for reusing one schedule scan across many source fixtures.
     * The original schedule objects and their order are preserved within each date.
     */
    public static final class ScheduleIndex {
        private final Map<LocalDate, List<MatchSchedule>> byDate;

        private ScheduleIndex(Map<LocalDate, List<MatchSchedule>> byDate) {
            Map<LocalDate, List<MatchSchedule>> copy = new HashMap<>();
            byDate.forEach((date, matches) -> copy.put(date, List.copyOf(matches)));
            this.byDate = Map.copyOf(copy);
        }

        private List<MatchSchedule> onDate(LocalDate date) {
            return byDate.getOrDefault(date, List.of());
        }
    }

    public ScheduleIndex indexSchedules(List<MatchSchedule> schedules) {
        Map<LocalDate, List<MatchSchedule>> byDate = new HashMap<>();
        {
            for (MatchSchedule schedule : schedules.onDate(sourceDate)) {
                if (schedule == null || schedule.getMatchDate() == null) continue;
                byDate.computeIfAbsent(schedule.getMatchDate(), ignored -> new ArrayList<>()).add(schedule);
            }
        }
        return new ScheduleIndex(byDate);
    }

    public OddsHarvesterMatchMatcher() {
        this(ZoneId.of("Asia/Shanghai"));
    }

    public OddsHarvesterMatchMatcher(ZoneId scheduleZone) {
        this.scheduleZone = Objects.requireNonNull(scheduleZone, "scheduleZone");
    }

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
        return match(source, indexSchedules(schedules));
    }

    public Result match(EuropeanOddsMatch source, ScheduleIndex schedules) {
        if (source == null) {
            throw new IllegalArgumentException("source match must not be null");
        }
        Objects.requireNonNull(schedules, "schedules");
        LocalDateTime sourceKickoff = parseKickoffDateTime(source.kickoffRaw());
        LocalDate sourceDate = sourceKickoff == null ? parseDateOnly(source.kickoffRaw())
                : sourceKickoff.toLocalDate();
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

        LocalTime sourceTime = sourceKickoff == null ? null : sourceKickoff.toLocalTime();
        if (sourceTime == null) {
            return new Result(Status.NO_MATCH, source.sourceMatchId(), null,
                    List.of(), "SOURCE_KICKOFF_TIME_MISSING_OR_UNPARSEABLE");
        }
        List<MatchSchedule> exactCandidates = new ArrayList<>();
        boolean kickoffTimeMismatch = false;
        boolean scheduleKickoffTimeMissing = false;
        if (schedules != null) {
            for (MatchSchedule schedule : schedules) {
                if (schedule == null) continue;
                if (sameTeam(home, schedule.getHomeTeamEn(), schedule.getHomeTeamCn())
                        && sameTeam(away, schedule.getAwayTeamEn(), schedule.getAwayTeamCn())) {
                    if (schedule.getKickoffTime() == null) {
                        scheduleKickoffTimeMissing = true;
                        continue;
                    }
                    if (!schedule.getKickoffTime().equals(sourceTime)) {
                        kickoffTimeMismatch = true;
                        continue;
                    }
                    // Every exact schedule participates in uniqueness checks, even
                    // when its application ID is missing or blank.
                    exactCandidates.add(schedule);
                }
            }
        }
        List<String> candidateIds = exactCandidates.stream()
                .map(MatchSchedule::getMatchId)
                .filter(id -> id != null && !id.isBlank())
                .toList();
        if (exactCandidates.size() == 1) {
            String applicationMatchId = exactCandidates.get(0).getMatchId();
            if (applicationMatchId != null && !applicationMatchId.isBlank()) {
                return new Result(Status.MATCHED, source.sourceMatchId(), applicationMatchId,
                        candidateIds, "EXACT_DATE_KICKOFF_AND_HOME_AWAY_TEAM_MATCH");
            }
            return new Result(Status.NO_MATCH, source.sourceMatchId(), null,
                    List.of(), "EXACT_SCHEDULE_MATCH_MISSING_APPLICATION_ID");
        }
        if (exactCandidates.size() > 1) {
            return new Result(Status.AMBIGUOUS, source.sourceMatchId(), null,
                    candidateIds, "MULTIPLE_SCHEDULES_MATCH_EXACT_DATE_AND_TEAMS");
        }
        return new Result(Status.NO_MATCH, source.sourceMatchId(), null,
                List.of(), scheduleKickoffTimeMissing
                        ? "SCHEDULE_KICKOFF_TIME_MISSING"
                        : kickoffTimeMismatch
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

    private LocalDateTime parseKickoffDateTime(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String value = raw.trim();
        try {
            return OffsetDateTime.parse(value).atZoneSameInstant(scheduleZone).toLocalDateTime();
        } catch (DateTimeParseException ignored) {
            // Continue with the source's explicit UTC and local export formats.
        }
        try {
            return LocalDateTime.parse(value, UTC_EXPORT)
                    .atOffset(ZoneOffset.UTC).atZoneSameInstant(scheduleZone).toLocalDateTime();
        } catch (DateTimeParseException ignored) {
            // Continue with timezone-free ISO/local values without assigning a zone.
        }
        try {
            return LocalDateTime.parse(value);
        } catch (DateTimeParseException ignored) {
            // Continue with the space-separated local export.
        }
        try {
            return LocalDateTime.parse(value, LOCAL_EXPORT);
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }

    private static LocalDate parseDateOnly(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String value = raw.trim();
        if (value.length() < 10) return null;
        try {
            return LocalDate.parse(value.substring(0, 10));
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }
}
