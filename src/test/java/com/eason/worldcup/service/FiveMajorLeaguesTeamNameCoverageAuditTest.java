package com.eason.worldcup.service;

import com.eason.worldcup.model.Competition;
import com.eason.worldcup.util.ClubTeamNameTranslator;
import com.eason.worldcup.util.CsvUtils;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertTrue;

class FiveMajorLeaguesTeamNameCoverageAuditTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final List<League> LEAGUES = List.of(
            new League("Premier League", "eng", Competition.PREMIER_LEAGUE),
            new League("La Liga", "esp", Competition.LA_LIGA),
            new League("Bundesliga", "ger", Competition.BUNDESLIGA),
            new League("Serie A", "ita", Competition.SERIE_A),
            new League("Ligue 1", "fra", Competition.LIGUE_1));

    @Test
    void auditsEveryDistinctCurrentSeasonTeamNameAcrossTwoIndependentFixtureFeeds() throws Exception {
        Path root = Path.of(System.getProperty("team.audit.dir", "target/five-major-league-team-name-audit/input"));
        List<Map<String, Object>> leagueReports = new ArrayList<>();
        int totalTeams = 0;
        int totalMapped = 0;
        int totalUnmapped = 0;

        for (League league : LEAGUES) {
            Path openMatchdayCsv = root.resolve("open-matchday").resolve(league.code() + ".csv");
            Path openFootballJson = root.resolve("openfootball").resolve(league.code() + ".json");
            assertTrue(Files.isRegularFile(openMatchdayCsv), "Missing open-matchday input: " + openMatchdayCsv);
            assertTrue(Files.isRegularFile(openFootballJson), "Missing openfootball input: " + openFootballJson);

            Map<String, Set<String>> sourceNames = new TreeMap<>();
            readCsvTeams(openMatchdayCsv, sourceNames);
            readOpenFootballTeams(openFootballJson, sourceNames);

            assertTrue(sourceNames.size() >= 18,
                    league.name() + " has fewer than 18 distinct team names across both feeds: " + sourceNames.size());

            List<Map<String, Object>> teamReports = new ArrayList<>();
            int mappedCount = 0;
            int unmappedCount = 0;
            int changedCount = 0;

            for (Map.Entry<String, Set<String>> entry : sourceNames.entrySet()) {
                String sourceName = entry.getKey();
                boolean mapped = ClubTeamNameTranslator.hasMapping(league.competition(), sourceName);
                String translated = ClubTeamNameTranslator.translate(league.competition(), sourceName);
                if (mapped) {
                    mappedCount++;
                } else {
                    unmappedCount++;
                }
                if (!sourceName.equals(translated)) {
                    changedCount++;
                }

                Map<String, Object> team = new LinkedHashMap<>();
                team.put("sourceName", sourceName);
                team.put("sources", entry.getValue());
                team.put("mappingFound", mapped);
                team.put("translatedName", translated);
                team.put("translationChanged", !sourceName.equals(translated));
                teamReports.add(team);
            }

            Map<String, Object> leagueReport = new LinkedHashMap<>();
            leagueReport.put("league", league.name());
            leagueReport.put("competition", league.competition().name());
            leagueReport.put("distinctSourceNames", sourceNames.size());
            leagueReport.put("mappingFound", mappedCount);
            leagueReport.put("mappingMissing", unmappedCount);
            leagueReport.put("translationChanged", changedCount);
            leagueReport.put("coveragePercent", roundPercent(mappedCount, sourceNames.size()));
            leagueReport.put("teams", teamReports);
            leagueReports.add(leagueReport);

            totalTeams += sourceNames.size();
            totalMapped += mappedCount;
            totalUnmapped += unmappedCount;

            System.out.printf("TEAM_AUDIT league=%s teams=%d mapped=%d unmapped=%d changed=%d%n",
                    league.name(), sourceNames.size(), mappedCount, unmappedCount, changedCount);
        }

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("audit", "five-major-leagues-current-season-team-name-mapping");
        report.put("season", "2026/27");
        report.put("mappingResource", "src/main/resources/data/team_name_mappings.csv");
        report.put("openMatchdayCommit", "13ff67568fb58b8920f7c1615ae6420066c10149");
        report.put("openFootballCommit", "3b8066e9c5825a84536185b8f11482cee3c7cb97");
        report.put("leagueCount", LEAGUES.size());
        report.put("totalDistinctLeagueTeamNames", totalTeams);
        report.put("mappingFound", totalMapped);
        report.put("mappingMissing", totalUnmapped);
        report.put("coveragePercent", roundPercent(totalMapped, totalTeams));
        report.put("leagues", leagueReports);

        Path reportPath = Path.of(System.getProperty("team.audit.report",
                "target/five-major-league-team-name-audit/report.json"));
        Files.createDirectories(reportPath.getParent());
        MAPPER.writerWithDefaultPrettyPrinter().writeValue(reportPath.toFile(), report);
        System.out.println("TEAM_AUDIT_REPORT=" + reportPath.toAbsolutePath());

        assertTrue(leagueReports.size() == 5, "All five major leagues must be audited");
    }

    private static void readCsvTeams(Path csv, Map<String, Set<String>> names) throws Exception {
        List<String> lines = Files.readAllLines(csv);
        assertTrue(!lines.isEmpty(), "Empty fixture CSV: " + csv);
        List<String> header = CsvUtils.parseLine(lines.get(0));
        int homeIndex = header.indexOf("home");
        int awayIndex = header.indexOf("away");
        assertTrue(homeIndex >= 0 && awayIndex >= 0, "Fixture CSV must contain home and away columns: " + csv);

        for (int i = 1; i < lines.size(); i++) {
            List<String> row = CsvUtils.parseLine(lines.get(i));
            addName(names, CsvUtils.get(row, homeIndex), "open-matchday");
            addName(names, CsvUtils.get(row, awayIndex), "open-matchday");
        }
    }

    private static void readOpenFootballTeams(Path json, Map<String, Set<String>> names) throws Exception {
        JsonNode matches = MAPPER.readTree(json.toFile()).path("matches");
        assertTrue(matches.isArray() && !matches.isEmpty(), "No matches in openfootball JSON: " + json);
        for (JsonNode match : matches) {
            addName(names, match.path("team1").asText(""), "openfootball");
            addName(names, match.path("team2").asText(""), "openfootball");
        }
    }

    private static void addName(Map<String, Set<String>> names, String value, String source) {
        if (value == null || value.isBlank()) {
            return;
        }
        names.computeIfAbsent(value.trim(), ignored -> new TreeSet<>()).add(source);
    }

    private static double roundPercent(int numerator, int denominator) {
        return denominator == 0 ? 0.0 : Math.round(numerator * 10000.0 / denominator) / 100.0;
    }

    private record League(String name, String code, Competition competition) {
    }
}
