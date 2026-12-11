package com.eason.worldcup.service;

import com.eason.worldcup.integration.oddsharvester.OddsHarvesterJsonAdapter;
import com.eason.worldcup.integration.oddsharvester.OddsHarvesterJsonAdapter.MatchOdds;
import com.eason.worldcup.model.Competition;
import com.eason.worldcup.model.MatchSchedule;
import com.eason.worldcup.util.ClubTeamNameTranslator;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;

import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.verify;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"spring.main.web-application-type=none"})
class EuropeanOddsGuiRefreshMatchDiagnosticTest {

    private static final Duration KICKOFF_TOLERANCE = Duration.ofMinutes(90);

    @Autowired
    private DataRepository dataRepository;

    @Autowired
    private PredictionService predictionService;

    @Autowired
    private OddsHarvesterJsonAdapter adapter;

    @Autowired
    private ObjectMapper mapper;

    // Prevent DataRepository's schedule loader from reading or merging Sporttery data.
    @MockBean
    private SportteryMarketSelectionService sportteryMarketSelectionService;

    @Test
    @Timeout(value = 15, unit = TimeUnit.MINUTES)
    void refreshThroughGuiEquivalentServiceAndCompareLiveOddsWithoutMutatingSportteryData() throws Exception {
        String input = System.getProperty("oddsharvester.input", "");
        assertFalse(input.isBlank(), "oddsharvester.input must point to the live collection JSON");
        Path inputPath = Path.of(input);
        assertTrue(Files.isRegularFile(inputPath), "live OddsHarvester JSON must exist");

        JsonNode rawRoot = mapper.readTree(inputPath.toFile());
        List<MatchOdds> sourceMatches = adapter.read(inputPath);
        assertTrue(rawRoot.isArray() && rawRoot.size() == sourceMatches.size(),
                "raw JSON and adapter records must remain aligned");
        assertFalse(sourceMatches.isEmpty(), "live OddsHarvester collection must not be empty");

        // Capture the startup-only state, then execute the same backend service method used by the GUI job.
        List<MatchSchedule> startupSchedules = dataRepository.getSchedules();
        int startupScheduleCount = startupSchedules.size();
        LocalDate startupMaxDate = startupSchedules.stream()
                .map(MatchSchedule::getMatchDate)
                .filter(Objects::nonNull)
                .max(LocalDate::compareTo)
                .orElse(null);
        List<String> refreshProgress = new ArrayList<>();
        predictionService.refreshData(
                Competition.PREMIER_LEAGUE,
                LocalDate.now(ZoneId.of("Asia/Shanghai")),
                (progress, message) -> refreshProgress.add(progress + ":" + message));
        verify(sportteryMarketSelectionService).forceRefresh(null);

        List<MatchSchedule> localSchedules = dataRepository.getSchedules().stream()
                .filter(Objects::nonNull)
                .filter(s -> s.getMatchId() != null && !s.getMatchId().isBlank())
                .filter(s -> s.getCompetition() != null && s.getMatchDate() != null && s.getKickoffTime() != null)
                .toList();
        assertFalse(localSchedules.isEmpty(),
                "DataRepository returned no usable real project schedules; refusing to self-create fixtures");

        List<MatchDiagnostic> rows = new ArrayList<>();
        for (int i = 0; i < sourceMatches.size(); i++) {
            MatchOdds source = sourceMatches.get(i);
            JsonNode raw = rawRoot.get(i);
            String country = raw.path("venue_country").asText("");
            String league = source.league();
            LocalDateTime kickoff = parseKickoff(source.kickoff());

            Competition legacyCompetition = legacyCompetitionFor(league);
            Competition countryCompetition = countryConstrainedCompetition(league, country);

            MatchDiagnostic row = new MatchDiagnostic(
                    source.matchLink(), source.eventId(), league, country,
                    source.homeTeam(), source.awayTeam(), source.kickoff(),
                    kickoff == null ? null : kickoff.toString(),
                    classify(source, kickoff, legacyCompetition, localSchedules, false),
                    classify(source, kickoff, legacyCompetition, localSchedules, true),
                    countryCompetition == null
                            ? Result.unsupported("UNSUPPORTED_OR_AMBIGUOUS_LEAGUE_COUNTRY")
                            : classify(source, kickoff, countryCompetition, localSchedules, true));
            rows.add(row);
        }

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("diagnosticVersion", 2);
        report.put("diagnosticMode", "GUI-equivalent PredictionService.refreshData");
        report.put("refreshExecution", Map.of(
                "selectedCompetition", Competition.PREMIER_LEAGUE.name(),
                "refreshMethod", "PredictionService.refreshData(competition, date, progressConsumer)",
                "startupScheduleCount", startupScheduleCount,
                "startupMaxScheduleDate", startupMaxDate == null ? "" : startupMaxDate.toString(),
                "refreshedScheduleCount", dataRepository.getSchedules().size(),
                "progressEvents", refreshProgress,
                "sportteryIsolation", "SportteryMarketSelectionService is a Mockito mock; forceRefresh is verified and performs no external refresh.",
                "cacheIsolation", "club-competitions.schedule-update.cache-path is supplied by the workflow under RUNNER_TEMP"));
        report.put("sourceFile", inputPath.getFileName().toString());
        report.put("sourceMatches", sourceMatches.size());
        report.put("localProjectSchedules", localSchedules.size());
        report.put("sportteryPolicy",
                "SportteryMarketSelectionService is mocked; no Sporttery source data or odds fields are read or written.");
        report.put("kickoffToleranceMinutes", KICKOFF_TOLERANCE.toMinutes());
        report.put("localScheduleCoverage", scheduleCoverage(localSchedules, sourceMatches));
        report.put("matchingModes", Map.of(
                "legacyExact", summarize(rows.stream().map(MatchDiagnostic::legacyExact).toList()),
                "translatorAliases", summarize(rows.stream().map(MatchDiagnostic::translatorAliases).toList()),
                "countryLeagueConstrained", summarize(rows.stream().map(MatchDiagnostic::countryLeagueConstrained).toList())));
        report.put("matches", rows);

        Path output = Path.of("target", "european-odds-gui-refresh-diagnostic", "report.json");
        Files.createDirectories(output.getParent());
        mapper.writerWithDefaultPrettyPrinter().writeValue(output.toFile(), report);

        System.out.printf(
                Locale.ROOT,
                "GUI_REFRESH_MATCH_DIAGNOSTIC source=%d startupSchedules=%d refreshedSchedules=%d legacy=%s translator=%s countryLeague=%s report=%s%n",
                sourceMatches.size(), startupScheduleCount, dataRepository.getSchedules().size(),
                summarize(rows.stream().map(MatchDiagnostic::legacyExact).toList()),
                summarize(rows.stream().map(MatchDiagnostic::translatorAliases).toList()),
                summarize(rows.stream().map(MatchDiagnostic::countryLeagueConstrained).toList()),
                output);

        // The diagnostic must not manufacture local fixtures or mutate the repository's odds snapshot.
        assertEquals(sourceMatches.size(), rows.size());
        assertTrue(Files.size(output) > 0, "diagnostic report must be written");
    }

    private Map<String, Object> scheduleCoverage(
            List<MatchSchedule> schedules,
            List<MatchOdds> sources) {
        Map<String, Object> coverage = new LinkedHashMap<>();
        LocalDate minDate = schedules.stream().map(MatchSchedule::getMatchDate).min(LocalDate::compareTo).orElse(null);
        LocalDate maxDate = schedules.stream().map(MatchSchedule::getMatchDate).max(LocalDate::compareTo).orElse(null);
        LocalDate sourceMin = sources.stream().map(s -> parseKickoff(s.kickoff()))
                .filter(Objects::nonNull).map(LocalDateTime::toLocalDate).min(LocalDate::compareTo).orElse(null);
        LocalDate sourceMax = sources.stream().map(s -> parseKickoff(s.kickoff()))
                .filter(Objects::nonNull).map(LocalDateTime::toLocalDate).max(LocalDate::compareTo).orElse(null);
        coverage.put("minScheduleDate", minDate);
        coverage.put("maxScheduleDate", maxDate);
        coverage.put("sourceMinDate", sourceMin);
        coverage.put("sourceMaxDate", sourceMax);
        Map<String, Long> byCompetition = new TreeMap<>();
        for (MatchSchedule schedule : schedules) {
            byCompetition.merge(schedule.getCompetition().name(), 1L, Long::sum);
        }
        coverage.put("scheduleCountByCompetition", byCompetition);
        if (sourceMin != null && sourceMax != null) {
            LocalDate windowStart = sourceMin.minusDays(1);
            LocalDate windowEnd = sourceMax.plusDays(1);
            List<MatchSchedule> inWindow = schedules.stream()
                    .filter(s -> !s.getMatchDate().isBefore(windowStart) && !s.getMatchDate().isAfter(windowEnd))
                    .toList();
            coverage.put("sourceDateWindowStart", windowStart);
            coverage.put("sourceDateWindowEnd", windowEnd);
            coverage.put("schedulesInSourceDateWindow", inWindow.size());
            coverage.put("sourceWindowScheduleSamples", inWindow.stream().limit(20)
                    .map(s -> Map.of(
                            "matchId", s.getMatchId(),
                            "competition", s.getCompetition().name(),
                            "groupName", s.getGroupName() == null ? "" : s.getGroupName(),
                            "date", s.getMatchDate().toString(),
                            "kickoff", s.getKickoffTime().toString(),
                            "homeTeamEn", s.getHomeTeamEn() == null ? "" : s.getHomeTeamEn(),
                            "awayTeamEn", s.getAwayTeamEn() == null ? "" : s.getAwayTeamEn(),
                            "homeTeamCn", s.getHomeTeamCn() == null ? "" : s.getHomeTeamCn(),
                            "awayTeamCn", s.getAwayTeamCn() == null ? "" : s.getAwayTeamCn()))
                    .toList());
        }
        List<Map<String, Object>> sameTeamsAcrossCompetitions = new ArrayList<>();
        for (MatchOdds source : sources) {
            List<Map<String, Object>> matches = schedules.stream()
                    .filter(s -> teamsMatch(source, s, s.getCompetition(), false))
                    .map(s -> {
                        LocalDateTime local = LocalDateTime.of(s.getMatchDate(), s.getKickoffTime());
                        LocalDateTime sourceTime = parseKickoff(source.kickoff());
                        long diff = Duration.between(local, sourceTime).toMinutes();
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("matchId", s.getMatchId());
                        item.put("competition", s.getCompetition().name());
                        item.put("groupName", s.getGroupName());
                        item.put("localKickoff", local.toString());
                        item.put("differenceMinutes", diff);
                        return item;
                    })
                    .toList();
            if (!matches.isEmpty()) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("sourceMatch", source.homeTeam() + " - " + source.awayTeam());
                item.put("sourceLeague", source.league());
                item.put("sourceMatchLink", source.matchLink());
                item.put("candidatesIgnoringCompetition", matches);
                sameTeamsAcrossCompetitions.add(item);
            }
        }
        coverage.put("sameTeamPairsIgnoringCompetitionCount", sameTeamsAcrossCompetitions.size());
        coverage.put("sameTeamPairsIgnoringCompetition", sameTeamsAcrossCompetitions);
        return coverage;
    }

    private Result classify(
            MatchOdds source,
            LocalDateTime sourceKickoff,
            Competition competition,
            List<MatchSchedule> schedules,
            boolean useTranslator) {
        if (sourceKickoff == null) return Result.unsupported("SOURCE_KICKOFF_UNPARSEABLE");

        List<MatchSchedule> teamAndCompetition = schedules.stream()
                .filter(s -> s.getCompetition() == competition)
                .filter(s -> teamsMatch(source, s, competition, useTranslator))
                .toList();

        if (teamAndCompetition.isEmpty()) return Result.unmatched("NO_TEAM_AND_COMPETITION_CANDIDATE");

        List<Candidate> withinTolerance = new ArrayList<>();
        List<Candidate> timeMismatches = new ArrayList<>();
        for (MatchSchedule schedule : teamAndCompetition) {
            LocalDateTime localKickoff = LocalDateTime.of(schedule.getMatchDate(), schedule.getKickoffTime());
            long difference = Duration.between(localKickoff, sourceKickoff).toMinutes();
            Candidate candidate = new Candidate(
                    schedule.getMatchId(), schedule.getCompetition().name(),
                    schedule.getGroupName(), schedule.getHomeTeamEn(), schedule.getAwayTeamEn(),
                    schedule.getHomeTeamCn(), schedule.getAwayTeamCn(), difference);
            if (Math.abs(difference) <= KICKOFF_TOLERANCE.toMinutes()) {
                withinTolerance.add(candidate);
            } else {
                timeMismatches.add(candidate);
            }
        }

        if (withinTolerance.size() == 1) return Result.unique(withinTolerance.get(0));
        if (withinTolerance.size() > 1) return Result.ambiguous(withinTolerance);
        return Result.timeMismatch(timeMismatches);
    }

    private boolean teamsMatch(
            MatchOdds source,
            MatchSchedule local,
            Competition competition,
            boolean useTranslator) {
        if (!useTranslator) {
            return canonical(source.homeTeam()).equals(canonical(firstNonBlank(local.getHomeTeamEn(), local.getHomeTeamCn())))
                    && canonical(source.awayTeam()).equals(canonical(firstNonBlank(local.getAwayTeamEn(), local.getAwayTeamCn())));
        }

        String sourceHome = canonical(ClubTeamNameTranslator.translate(competition, source.homeTeam()));
        String sourceAway = canonical(ClubTeamNameTranslator.translate(competition, source.awayTeam()));
        Set<String> localHomes = translatedNames(competition, local.getHomeTeamEn(), local.getHomeTeamCn());
        Set<String> localAways = translatedNames(competition, local.getAwayTeamEn(), local.getAwayTeamCn());
        return localHomes.contains(sourceHome) && localAways.contains(sourceAway);
    }

    private Set<String> translatedNames(Competition competition, String english, String chinese) {
        Set<String> values = new HashSet<>();
        if (english != null && !english.isBlank()) {
            values.add(canonical(ClubTeamNameTranslator.translate(competition, english)));
        }
        if (chinese != null && !chinese.isBlank()) {
            values.add(canonical(ClubTeamNameTranslator.translate(competition, chinese)));
        }
        return values;
    }

    // Mirrors the competition aliases currently accepted by EuropeanBookmakerOddsRepository.
    private Competition legacyCompetitionFor(String league) {
        String value = canonical(league);
        if (Set.of("championsleague", "uefachampionsleague", "ucl").contains(value)) return Competition.CHAMPIONS_LEAGUE;
        if (Set.of("europaleague", "uefaeuropaleague", "uel").contains(value)) return Competition.EUROPA_LEAGUE;
        if (Set.of("premierleague", "englishpremierleague", "epl").contains(value)) return Competition.PREMIER_LEAGUE;
        if (Set.of("laliga", "spanishlaliga", "primera").contains(value)) return Competition.LA_LIGA;
        if (Set.of("seriea", "italianseriea").contains(value)) return Competition.SERIE_A;
        if (Set.of("bundesliga", "germanbundesliga").contains(value)) return Competition.BUNDESLIGA;
        if (Set.of("ligue1", "frenchligue1").contains(value)) return Competition.LIGUE_1;
        if (Set.of("primeiraliga", "portugueseliga", "ligaportugal").contains(value)) return Competition.PRIMEIRA_LIGA;
        if (Set.of("eredivisie", "dutcheredivisie").contains(value)) return Competition.EREDIVISIE;
        if (Set.of("allsvenskan", "swedishallsvenskan").contains(value)) return Competition.SWEDISH_ALLSVENSKAN;
        if (Set.of("veikkausliiga", "finnishveikkausliiga").contains(value)) return Competition.FINNISH_VEIKKAUSLIIGA;
        if (Set.of("kleague1", "kleague").contains(value)) return Competition.K_LEAGUE_1;
        if (Set.of("scottishfacup", "scottishcup").contains(value)) return Competition.SCOTTISH_FA_CUP;
        return null;
    }

    // Only country/league pairs with an unambiguous mapping to a project Competition are accepted.
    private Competition countryConstrainedCompetition(String league, String country) {
        String l = canonical(league);
        String c = canonical(country);
        if (c.equals("GERMANY") && l.equals("BUNDESLIGA")) return Competition.BUNDESLIGA;
        if (c.equals("ITALY") && l.equals("SERIEA")) return Competition.SERIE_A;
        if (c.equals("PORTUGAL") && Set.of("LIGAPORTUGAL", "PRIMEIRALIGA").contains(l)) return Competition.PRIMEIRA_LIGA;
        if (c.equals("ENGLAND") && l.equals("PREMIERLEAGUE")) return Competition.PREMIER_LEAGUE;
        if (c.equals("SPAIN") && Set.of("LALIGA", "PRIMERADIVISION").contains(l)) return Competition.LA_LIGA;
        if (c.equals("FRANCE") && l.equals("LIGUE1")) return Competition.LIGUE_1;
        if (c.equals("NETHERLANDS") && l.equals("EREDIVISIE")) return Competition.EREDIVISIE;
        if (c.equals("SWEDEN") && l.equals("ALLSVENSKAN")) return Competition.SWEDISH_ALLSVENSKAN;
        if (c.equals("FINLAND") && l.equals("VEIKKAUSLIIGA")) return Competition.FINNISH_VEIKKAUSLIIGA;
        if (c.equals("SOUTHKOREA") && Set.of("KLEAGUE1", "KLEAGUE").contains(l)) return Competition.K_LEAGUE_1;
        if (c.equals("EUROPE") && l.equals("UEFACHAMPIONSLEAGUE")) return Competition.CHAMPIONS_LEAGUE;
        if (c.equals("EUROPE") && l.equals("UEFAEUROPALEAGUE")) return Competition.EUROPA_LEAGUE;
        return null;
    }

    private Map<String, Object> summarize(List<Result> results) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("unique", results.stream().filter(r -> "UNIQUE".equals(r.status())).count());
        summary.put("unmatched", results.stream().filter(r -> "UNMATCHED".equals(r.status())).count());
        summary.put("ambiguous", results.stream().filter(r -> "AMBIGUOUS".equals(r.status())).count());
        summary.put("timeMismatch", results.stream().filter(r -> "TIME_MISMATCH".equals(r.status())).count());
        summary.put("unsupported", results.stream().filter(r -> "UNSUPPORTED".equals(r.status())).count());
        return summary;
    }

    private LocalDateTime parseKickoff(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            String normalized = value.endsWith(" UTC")
                    ? value.substring(0, value.length() - 4).replace(" ", "T") + "Z"
                    : value;
            return OffsetDateTime.parse(normalized).atZoneSameInstant(ZoneId.of("Asia/Shanghai")).toLocalDateTime();
        } catch (RuntimeException ignored) {
            try {
                return LocalDateTime.parse(value, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
            } catch (RuntimeException alsoIgnored) {
                return null;
            }
        }
    }

    private String firstNonBlank(String first, String second) {
        return first == null || first.isBlank() ? (second == null ? "" : second) : first;
    }

    private String canonical(String value) {
        return Normalizer.normalize(value == null ? "" : value, Normalizer.Form.NFKD)
                .replaceAll("\\p{M}", "")
                .toUpperCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]", "");
    }

    private record Candidate(
            String matchId, String competition, String groupName,
            String homeTeamEn, String awayTeamEn, String homeTeamCn, String awayTeamCn,
            long kickoffDifferenceMinutes) { }

    private record Result(String status, String reason, Candidate uniqueCandidate,
                          List<Candidate> candidates) {
        static Result unique(Candidate candidate) { return new Result("UNIQUE", "", candidate, List.of(candidate)); }
        static Result unmatched(String reason) { return new Result("UNMATCHED", reason, null, List.of()); }
        static Result unsupported(String reason) { return new Result("UNSUPPORTED", reason, null, List.of()); }
        static Result ambiguous(List<Candidate> candidates) { return new Result("AMBIGUOUS", "", null, List.copyOf(candidates)); }
        static Result timeMismatch(List<Candidate> candidates) { return new Result("TIME_MISMATCH", "", null, List.copyOf(candidates)); }
    }

    private record MatchDiagnostic(
            String matchLink, String eventId, String league, String country,
            String homeTeam, String awayTeam, String sourceKickoff, String normalizedKickoff,
            Result legacyExact, Result translatorAliases, Result countryLeagueConstrained) { }
}
