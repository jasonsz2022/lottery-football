package com.eason.worldcup.service;

import com.eason.worldcup.model.Competition;
import com.eason.worldcup.util.ClubTeamNameTranslator;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.time.*;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class ProductionCountryAwareFixtureMatchAuditTest {
    private static final ZoneId APP_ZONE = ZoneId.of("Asia/Shanghai");
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void classifyByCountryThenResolveAgainstPreservedScheduleAndProductionTeamMappings() throws Exception {
        Path sourcePath = Path.of(System.getProperty("oddsharvester.input", ""));
        Path schedulesPath = Path.of(System.getProperty("schedule.snapshot", ""));
        assertTrue(Files.isRegularFile(sourcePath), "fixed original OddsHarvester JSON is required");
        assertTrue(Files.isRegularFile(schedulesPath), "preserved schedule snapshot is required");

        JsonNode sources = mapper.readTree(sourcePath.toFile());
        JsonNode scheduleNodes = mapper.readTree(schedulesPath.toFile());
        assertTrue(sources.isArray());
        assertTrue(scheduleNodes.isArray());
        assertEquals(27, sources.size());
        assertTrue(scheduleNodes.size() >= 80, "full refreshed project schedule snapshot must contain the preserved window and additional schedules");

        List<Fixture> schedules = new ArrayList<>();
        for (JsonNode n : scheduleNodes) {
            schedules.add(new Fixture(
                    text(n, "matchId"),
                    text(n, "competition"),
                    LocalDate.parse(text(n, "date")),
                    LocalTime.parse(text(n, "kickoff")),
                    text(n, "homeTeamEn"), text(n, "awayTeamEn"),
                    text(n, "homeTeamCn"), text(n, "awayTeamCn")));
        }

        List<Map<String, Object>> rows = new ArrayList<>();
        Map<String, Long> summary = new TreeMap<>();
        for (JsonNode source : sources) {
            String country = text(source, "venue_country");
            String league = first(text(source, "league_name"), text(source, "league"));
            String home = text(source, "home_team");
            String away = text(source, "away_team");
            LocalDateTime kickoff = parseKickoff(first(text(source, "match_date"),
                    first(text(source, "kickoff"), text(source, "kickoff_utc"))));
            Optional<Competition> classified = classify(country, league);

            List<Fixture> teamCandidates = new ArrayList<>();
            List<Fixture> kickoffCandidates = new ArrayList<>();
            List<Fixture> exactCandidates = new ArrayList<>();
            if (classified.isPresent()) {
                Competition competition = classified.get();
                teamCandidates = schedules.stream()
                        .filter(f -> competition.name().equals(f.competition()))
                        .filter(f -> teamMatches(competition, home, f.homeEn(), f.homeCn())
                                && teamMatches(competition, away, f.awayEn(), f.awayCn()))
                        .collect(Collectors.toList());
                if (kickoff != null) {
                    kickoffCandidates = teamCandidates.stream()
                            .filter(f -> Duration.between(
                                    LocalDateTime.of(f.date(), f.time()), kickoff).abs()
                                    .compareTo(Duration.ofMinutes(90)) <= 0)
                            .collect(Collectors.toList());
                }
                exactCandidates = kickoffCandidates.stream()
                        .filter(f -> f.matchId() != null && !f.matchId().isBlank())
                        .collect(Collectors.toList());
            }

            String status = classified.isEmpty() ? "COUNTRY_LEAGUE_NOT_SUPPORTED"
                    : teamCandidates.isEmpty() ? "NO_TEAM_PAIR_IN_SCHEDULE_WINDOW"
                    : kickoffCandidates.isEmpty() ? "TEAM_PAIR_FOUND_KICKOFF_OUTSIDE_90M"
                    : exactCandidates.size() == 1 ? "UNIQUE_MATCH_ID_RESOLVED"
                    : exactCandidates.isEmpty() ? "LOCAL_MATCH_ID_MISSING"
                    : "AMBIGUOUS_SCHEDULE_MATCH";
            summary.merge(status, 1L, Long::sum);

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("fixture", home + " - " + away);
            item.put("country", country);
            item.put("sourceLeague", league);
            item.put("countryConstrainedCompetition", classified.map(Enum::name).orElse(""));
            item.put("teamPairCandidateCount", teamCandidates.size());
            item.put("kickoffWithin90MinutesCandidateCount", kickoffCandidates.size());
            item.put("uniqueMatchIds", exactCandidates.stream().map(Fixture::matchId).toList());
            item.put("status", status);
            rows.add(item);
        }

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("auditMode", "read-only diagnostic; country+league classification; existing ClubTeamNameTranslator production resource; preserved schedule snapshot");
        report.put("pr3SourceBranch", "feature/european-odds-repository-integration-20261211");
        report.put("sourceSample", "unchanged original OddsHarvester JSON; 27 matches");
        report.put("scheduleFixtureCount", scheduleNodes.size());
        report.put("scheduleSnapshot", "full GUI-equivalent refreshed project schedule snapshot; " + scheduleNodes.size() + " fixtures");
        report.put("teamIdentityRule", "compare source and local English/Chinese names after applying existing ClubTeamNameTranslator; no aliases added");
        report.put("kickoffRule", "Asia/Shanghai normalization and existing 90-minute tolerance");
        report.put("summary", summary);
        report.put("matches", rows);

        Path output = Path.of("target/country-aware-fixture-match-audit/report.json");
        Files.createDirectories(output.getParent());
        mapper.writerWithDefaultPrettyPrinter().writeValue(output.toFile(), report);
        System.out.printf(Locale.ROOT, "COUNTRY_AWARE_FIXTURE_AUDIT sources=%d schedules=%d summary=%s report=%s%n",
                sources.size(), schedules.size(), summary, output);
        assertTrue(Files.size(output) > 0);
    }

    private Optional<Competition> classify(String country, String league) {
        String c = normalize(country);
        String l = normalize(league);
        if (c.equals("spain") && Set.of("laliga", "spanishlaliga", "primera").contains(l))
            return Optional.of(Competition.LA_LIGA);
        if (c.equals("germany") && Set.of("bundesliga", "germanbundesliga").contains(l))
            return Optional.of(Competition.BUNDESLIGA);
        if (c.equals("italy") && Set.of("seriea", "italianseriea").contains(l))
            return Optional.of(Competition.SERIE_A);
        if (c.equals("france") && Set.of("ligue1", "frenchligue1").contains(l))
            return Optional.of(Competition.LIGUE_1);
        if (c.equals("portugal") && Set.of("primeiraliga", "portugueseliga", "ligaportugal").contains(l))
            return Optional.of(Competition.PRIMEIRA_LIGA);
        return Optional.empty();
    }

    private boolean teamMatches(Competition competition, String source, String localEn, String localCn) {
        String translatedSource = ClubTeamNameTranslator.translate(competition, source);
        String translatedEn = ClubTeamNameTranslator.translate(competition, localEn);
        String translatedCn = ClubTeamNameTranslator.translate(competition, localCn);
        Set<String> localKeys = new HashSet<>(Arrays.asList(normalize(localEn), normalize(localCn),
                normalize(translatedEn), normalize(translatedCn)));
        localKeys.removeIf(String::isBlank);
        return localKeys.contains(normalize(source)) || localKeys.contains(normalize(translatedSource));
    }

    private LocalDateTime parseKickoff(String value) {
        if (value == null || value.isBlank()) return null;
        String text = value.trim();
        try {
            String offsetText = text.endsWith(" UTC")
                    ? text.substring(0, text.length() - 4).replace(" ", "T") + "Z"
                    : text;
            return OffsetDateTime.parse(offsetText).atZoneSameInstant(APP_ZONE).toLocalDateTime();
        } catch (DateTimeParseException ignored) {
            try {
                return LocalDateTime.parse(text.replace(" UTC", ""),
                        java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
            } catch (DateTimeParseException ignoredAgain) {
                return null;
            }
        }
    }

    private String normalize(String value) {
        if (value == null) return "";
        return Normalizer.normalize(value.trim(), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]", "");
    }

    private String text(JsonNode node, String key) {
        JsonNode value = node.path(key);
        return value.isMissingNode() || value.isNull() ? "" : value.asText("");
    }

    private String first(String a, String b) { return a == null || a.isBlank() ? b : a; }

    private record Fixture(String matchId, String competition, LocalDate date, LocalTime time,
                           String homeEn, String awayEn, String homeCn, String awayCn) { }
}
