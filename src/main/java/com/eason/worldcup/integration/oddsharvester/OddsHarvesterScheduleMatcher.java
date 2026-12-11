package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.model.Competition;
import com.eason.worldcup.model.EuropeanBookmakerOdds;
import com.eason.worldcup.model.MatchSchedule;
import com.eason.worldcup.model.OddsHarvesterMatchData;
import com.eason.worldcup.util.ApplicationTime;
import com.eason.worldcup.util.ClubTeamNameTranslator;

import java.text.Normalizer;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Conservative, deterministic association of OddsHarvester records to the
 * existing schedule. It deliberately refuses fuzzy team-name matches and
 * refuses to attach a source record when the target is not unique.
 */
public final class OddsHarvesterScheduleMatcher {
    private static final long MAX_KICKOFF_DIFFERENCE_SECONDS = 2 * 60 * 60L;

    private OddsHarvesterScheduleMatcher() {
    }

    public static IntegrationResult integrate(
            List<OddsHarvesterJsonAdapter.MatchOdds> sourceMatches,
            List<MatchSchedule> schedules) {
        if (sourceMatches == null || sourceMatches.isEmpty()
                || schedules == null || schedules.isEmpty()) {
            return new IntegrationResult(0,
                    sourceMatches == null ? 0 : sourceMatches.size(), 0, 0);
        }

        Map<Integer, List<Integer>> sourceIndexesBySchedule = new HashMap<>();
        List<List<Integer>> candidatesBySource = new ArrayList<>();
        int unmatched = 0;
        for (int sourceIndex = 0; sourceIndex < sourceMatches.size(); sourceIndex++) {
            OddsHarvesterJsonAdapter.MatchOdds source = sourceMatches.get(sourceIndex);
            List<Integer> candidates = findCandidates(source, schedules);
            candidatesBySource.add(candidates);
            if (candidates.isEmpty()) {
                unmatched++;
            } else if (candidates.size() == 1) {
                sourceIndexesBySchedule.computeIfAbsent(candidates.get(0), ignored -> new ArrayList<>())
                        .add(sourceIndex);
            }
        }

        int matched = 0;
        int ambiguous = 0;
        int duplicateTargets = 0;
        for (int sourceIndex = 0; sourceIndex < sourceMatches.size(); sourceIndex++) {
            List<Integer> candidates = candidatesBySource.get(sourceIndex);
            if (candidates.size() > 1) {
                ambiguous++;
                continue;
            }
            if (candidates.isEmpty()) {
                continue;
            }
            int scheduleIndex = candidates.get(0);
            List<Integer> competingSources = sourceIndexesBySchedule.get(scheduleIndex);
            if (competingSources.size() != 1) {
                if (sourceIndex == competingSources.get(0)) {
                    duplicateTargets += competingSources.size();
                }
                continue;
            }
            MatchSchedule schedule = schedules.get(scheduleIndex);
            if (schedule.getOddsHarvesterMatchData() != null) {
                duplicateTargets++;
                continue;
            }
            schedule.setOddsHarvesterMatchData(toMatchData(sourceMatches.get(sourceIndex)));
            matched++;
        }
        return new IntegrationResult(matched, unmatched, ambiguous, duplicateTargets);
    }

    private static List<Integer> findCandidates(
            OddsHarvesterJsonAdapter.MatchOdds source,
            List<MatchSchedule> schedules) {
        Competition competition = resolveCompetition(source.league());
        SourceKickoff kickoff = parseKickoff(source.kickoff());
        if (competition == null || kickoff == null
                || isBlank(source.homeTeam()) || isBlank(source.awayTeam())) {
            return List.of();
        }
        String home = canonicalTeam(competition, source.homeTeam());
        String away = canonicalTeam(competition, source.awayTeam());
        if (home.isBlank() || away.isBlank()) {
            return List.of();
        }

        List<Integer> candidates = new ArrayList<>();
        for (int i = 0; i < schedules.size(); i++) {
            MatchSchedule schedule = schedules.get(i);
            if (schedule == null || schedule.getCompetition() != competition
                    || !Objects.equals(schedule.getMatchDate(), kickoff.date())) {
                continue;
            }
            String scheduleHome = canonicalTeam(competition, firstNonBlank(
                    schedule.getHomeTeamEn(), schedule.getHomeTeamCn()));
            String scheduleAway = canonicalTeam(competition, firstNonBlank(
                    schedule.getAwayTeamEn(), schedule.getAwayTeamCn()));
            if (!home.equals(scheduleHome) || !away.equals(scheduleAway)) {
                continue;
            }
            if (kickoff.hasTime() && schedule.getKickoffTime() != null
                    && secondsBetween(kickoff.time(), schedule.getKickoffTime())
                    > MAX_KICKOFF_DIFFERENCE_SECONDS) {
                continue;
            }
            candidates.add(i);
        }
        return candidates;
    }

    private static OddsHarvesterMatchData toMatchData(OddsHarvesterJsonAdapter.MatchOdds source) {
        List<EuropeanBookmakerOdds> quotes = source.bookmakers().stream()
                .map(book -> new EuropeanBookmakerOdds(
                        book.bookmaker(), book.home(), book.draw(), book.away(),
                        book.blockedOutcomesJson(), book.rawJson()))
                .toList();
        return new OddsHarvesterMatchData(
                source.eventId(), source.matchLink(), source.league(),
                source.kickoff(), source.rawJson(), Instant.now(), quotes);
    }

    private static Competition resolveCompetition(String league) {
        String value = canonicalText(league);
        if (value.isBlank()) return null;
        if (containsAny(value, "UEFACHAMPIONSLEAGUE", "CHAMPIONSLEAGUE", "UCL")) {
            return Competition.CHAMPIONS_LEAGUE;
        }
        if (containsAny(value, "UEFAEUROPALEAGUE", "EUROPALEAGUE")) {
            return Competition.EUROPA_LEAGUE;
        }
        if (containsAny(value, "PREMIERLEAGUE", "ENGLANDPREMIERLEAGUE", "EPL")) {
            return Competition.PREMIER_LEAGUE;
        }
        if (containsAny(value, "LALIGA", "SPAINPRIMERADIVISION", "SPANISHLALIGA")) {
            return Competition.LA_LIGA;
        }
        if (containsAny(value, "SERIEA", "ITALYSERIEA")) return Competition.SERIE_A;
        if (containsAny(value, "BUNDESLIGA", "GERMANYBUNDESLIGA")) return Competition.BUNDESLIGA;
        if (containsAny(value, "LIGUE1", "FRANCELIGUE1")) return Competition.LIGUE_1;
        if (containsAny(value, "PRIMEIRALIGA", "PORTUGALPRIMEIRALIGA")) return Competition.PRIMEIRA_LIGA;
        if (containsAny(value, "EREDIVISIE", "NETHERLANDSEREDIVISIE")) return Competition.EREDIVISIE;
        if (containsAny(value, "ARGENTINEPRIMERADIVISION", "ARGENTINAPRIMERADIVISION")) {
            return Competition.ARGENTINE_PRIMERA_DIVISION;
        }
        if (containsAny(value, "SWEDISHALLSVENSKAN", "ALLSVENSKAN")) return Competition.SWEDISH_ALLSVENSKAN;
        if (containsAny(value, "FINNISHVEIKKAUSLIIGA", "VEIKKAUSLIIGA")) {
            return Competition.FINNISH_VEIKKAUSLIIGA;
        }
        if (containsAny(value, "KOREAKLEAGUE1", "KLEAGUE1")) return Competition.K_LEAGUE_1;
        if (containsAny(value, "SCOTTISHFACUP", "SCOTLANDFACUP")) return Competition.SCOTTISH_FA_CUP;
        if (containsAny(value, "FIFAWORLDCUP", "WORLDCUP")) return Competition.WORLD_CUP;
        if (containsAny(value, "EUROPEANCHAMPIONSHIP", "UEFAEURO")) {
            return Competition.EUROPEAN_CHAMPIONSHIP;
        }
        if (value.contains("COPAAMERICA")) return Competition.COPA_AMERICA;
        if (containsAny(value, "FIFACLUBWORLDCUP", "CLUBWORLDCUP")) return Competition.CLUB_WORLD_CUP;
        return null;
    }

    private static boolean containsAny(String value, String... fragments) {
        for (String fragment : fragments) {
            if (value.contains(fragment)) return true;
        }
        return false;
    }

    private static String canonicalTeam(Competition competition, String value) {
        String translated = ClubTeamNameTranslator.translate(competition, value);
        return Normalizer.normalize(translated == null ? "" : translated,
                        Normalizer.Form.NFKD)
                .replaceAll("\\p{M}", "")
                .toUpperCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]", "");
    }

    private static String canonicalText(String value) {
        return Normalizer.normalize(value == null ? "" : value,
                        Normalizer.Form.NFKD)
                .replaceAll("\\p{M}", "")
                .toUpperCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]", "");
    }

    private static SourceKickoff parseKickoff(String value) {
        if (isBlank(value)) return null;
        String text = value.trim();
        try {
            OffsetDateTime offset = OffsetDateTime.parse(text);
            LocalDateTime shanghai = offset.atZoneSameInstant(ApplicationTime.UTC_PLUS_EIGHT_ZONE)
                    .toLocalDateTime();
            return new SourceKickoff(shanghai.toLocalDate(), shanghai.toLocalTime(), true);
        } catch (DateTimeParseException ignored) {
            // Try other documented/exported date formats below.
        }
        try {
            Instant instant = Instant.parse(text);
            LocalDateTime shanghai = LocalDateTime.ofInstant(instant, ApplicationTime.UTC_PLUS_EIGHT_ZONE);
            return new SourceKickoff(shanghai.toLocalDate(), shanghai.toLocalTime(), true);
        } catch (DateTimeParseException ignored) {
            // Try explicit UTC suffix.
        }
        try {
            String withoutUtc = text.replaceFirst("(?i)\\s+UTC$", "");
            LocalDateTime utc = LocalDateTime.parse(withoutUtc,
                    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
            LocalDateTime shanghai = utc.atOffset(ZoneOffset.UTC)
                    .atZoneSameInstant(ApplicationTime.UTC_PLUS_EIGHT_ZONE)
                    .toLocalDateTime();
            return new SourceKickoff(shanghai.toLocalDate(), shanghai.toLocalTime(), true);
        } catch (DateTimeParseException ignored) {
            // Date-only values can still be matched on the exact date.
        }
        try {
            return new SourceKickoff(LocalDate.parse(text.substring(0, 10)), null, false);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static long secondsBetween(LocalTime left, LocalTime right) {
        long difference = Math.abs(left.toSecondOfDay() - right.toSecondOfDay());
        return Math.min(difference, 24 * 60 * 60L - difference);
    }

    private static String firstNonBlank(String first, String second) {
        return isBlank(first) ? second : first;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private record SourceKickoff(LocalDate date, LocalTime time, boolean hasTime) {
    }

    public record IntegrationResult(int matched, int unmatched, int ambiguous, int duplicateTargets) {
    }
}
