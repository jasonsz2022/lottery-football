package com.eason.worldcup.service;

import com.eason.worldcup.integration.oddsharvester.OddsHarvesterJsonAdapter.BookmakerOdds;
import com.eason.worldcup.integration.oddsharvester.OddsHarvesterJsonAdapter.MatchOdds;
import com.eason.worldcup.model.Competition;
import com.eason.worldcup.model.MatchSchedule;
import com.eason.worldcup.util.ClubTeamNameTranslator;
import com.eason.worldcup.util.CsvUtils;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class FiveMajorLeagueCrossSourceAliasMatcherAuditTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String QUOTE = "{\"bookmaker\":\"AliasAuditBook\",\"home\":\"2.1\",\"draw\":\"3.2\",\"away\":\"3.4\"}";
    private static final List<League> LEAGUES = List.of(
            new League("Premier League", "eng", "eng", Competition.PREMIER_LEAGUE),
            new League("La Liga", "esp", "esp", Competition.LA_LIGA),
            new League("Bundesliga", "ger", "ger", Competition.BUNDESLIGA),
            new League("Serie A", "ita", "ita", Competition.SERIE_A),
            new League("Ligue 1", "fra", "fra", Competition.LIGUE_1));

    @Test
    void auditsRealSeasonFixtureNamesAgainstCrossFeedAliasesUsingTheProductionOddsMatcher() throws Exception {
        Path root = Path.of(System.getProperty("team.audit.dir", "target/five-major-league-team-name-audit/input"));
        List<Map<String, Object>> leagueReports = new ArrayList<>();
        int totalRealFixtures = 0;
        int totalVariantCases = 0;
        int totalVariantRejected = 0;
        int totalExactBaselineMatches = 0;
        List<Map<String, Object>> samples = new ArrayList<>();

        for (League league : LEAGUES) {
            Path csvPath = root.resolve("open-matchday").resolve(league.csvCode() + ".csv");
            Path jsonPath = root.resolve("openfootball").resolve(league.jsonCode() + ".json");
            List<FixtureRow> fixtures = readCsvFixtures(csvPath);
            Map<String, List<String>> aliasesByCanonical = new HashMap<>();
            addJsonAliases(jsonPath, league.competition(), aliasesByCanonical);
            addCsvAliases(csvPath, league.competition(), aliasesByCanonical);
            aliasesByCanonical.values().forEach(list -> list.sort(String.CASE_INSENSITIVE_ORDER));

            int variants = 0;
            int rejected = 0;
            int exactMatches = 0;
            int aliasClusters = (int) aliasesByCanonical.values().stream().filter(v -> v.size() > 1).count();

            for (int index = 0; index < fixtures.size(); index++) {
                FixtureRow row = fixtures.get(index);
                String alternateHome = alternateAlias(league.competition(), row.home(), aliasesByCanonical);
                String alternateAway = alternateAlias(league.competition(), row.away(), aliasesByCanonical);

                EuropeanBookmakerOddsRepository exactRepository = new EuropeanBookmakerOddsRepository();
                var exact = exactRepository.replace(
                        List.of(source(row, league.name(), row.home(), row.away(), index)),
                        List.of(schedule("AUDIT-EXACT-" + league.csvCode() + "-" + index,
                                league.competition(), row.home(), row.away(), row.date(), row.time())));
                if (exact.matchedFixtures() == 1 && exact.importedQuotes() == 1) {
                    exactMatches++;
                }

                boolean homeChanged = !normalize(row.home()).equals(normalize(alternateHome));
                boolean awayChanged = !normalize(row.away()).equals(normalize(alternateAway));
                if (!homeChanged && !awayChanged) continue;

                variants++;
                EuropeanBookmakerOddsRepository variantRepository = new EuropeanBookmakerOddsRepository();
                var variant = variantRepository.replace(
                        List.of(source(row, league.name(), row.home(), row.away(), index)),
                        List.of(schedule("AUDIT-ALIAS-" + league.csvCode() + "-" + index,
                                league.competition(), alternateHome, alternateAway, row.date(), row.time())));
                if (variant.matchedFixtures() == 0
                        && !variantRepository.getUnmatchedFixtures().isEmpty()
                        && "NO_UNIQUE_FIXTURE_MATCH".equals(variantRepository.getUnmatchedFixtures().get(0).reason())) {
                    rejected++;
                }
                if (samples.size() < 30) {
                    Map<String, Object> sample = new LinkedHashMap<>();
                    sample.put("league", league.name());
                    sample.put("sourceFixture", row.home() + " vs " + row.away());
                    sample.put("scheduleAliases", alternateHome + " vs " + alternateAway);
                    sample.put("canonicalHome", ClubTeamNameTranslator.translate(league.competition(), row.home()));
                    sample.put("canonicalAway", ClubTeamNameTranslator.translate(league.competition(), row.away()));
                    sample.put("productionMatcherMatched", variant.matchedFixtures() == 1);
                    samples.add(sample);
                }
            }

            Map<String, Object> report = new LinkedHashMap<>();
            report.put("league", league.name());
            report.put("realSourceFixtureRows", fixtures.size());
            report.put("canonicalAliasClusters", aliasClusters);
            report.put("crossSourceAliasVariantCases", variants);
            report.put("exactNameBaselineMatches", exactMatches);
            report.put("variantCasesRejectedByCurrentMatcher", rejected);
            report.put("variantCasesUnexpectedlyMatched", variants - rejected);
            leagueReports.add(report);

            totalRealFixtures += fixtures.size();
            totalVariantCases += variants;
            totalVariantRejected += rejected;
            totalExactBaselineMatches += exactMatches;
            System.out.printf("ALIAS_MATCHER_AUDIT league=%s fixtures=%d aliasClusters=%d variants=%d exact=%d variantRejected=%d%n",
                    league.name(), fixtures.size(), aliasClusters, variants, exactMatches, rejected);
        }

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("audit", "five-major-league-cross-source-alias-production-matcher-audit");
        report.put("season", "2026/27");
        report.put("classification", "Real fixture rows from open-matchday; schedule-side aliases selected from same production-translator identity clusters across both feeds. Schedule objects and IDs are synthetic test fixtures, not claims of live application matchId reuse.");
        report.put("productionMatcherSource", "PR #3 EuropeanBookmakerOddsRepository.sameFixture()");
        report.put("strictConstraints", List.of("same competition", "same home/away order", "same kickoff", "unique candidate"));
        report.put("realSourceFixtureRows", totalRealFixtures);
        report.put("exactNameBaselineMatches", totalExactBaselineMatches);
        report.put("crossSourceAliasVariantCases", totalVariantCases);
        report.put("variantCasesRejectedByCurrentMatcher", totalVariantRejected);
        report.put("variantCasesUnexpectedlyMatched", totalVariantCases - totalVariantRejected);
        report.put("leagues", leagueReports);
        report.put("sampleCases", samples);

        Path reportPath = Path.of(System.getProperty("team.alias.audit.report",
                "target/five-major-league-team-name-audit/cross-source-alias-matcher-report.json"));
        Files.createDirectories(reportPath.getParent());
        MAPPER.writerWithDefaultPrettyPrinter().writeValue(reportPath.toFile(), report);
        System.out.println("ALIAS_MATCHER_AUDIT_REPORT=" + reportPath.toAbsolutePath());

        assertEquals(5, leagueReports.size(), "All five major leagues must be included");
        assertTrue(totalExactBaselineMatches > 0, "Exact-name real fixture baselines must prove the test harness");
        assertTrue(totalVariantCases > 0, "At least one cross-source alias variant must be tested");
        assertEquals(totalVariantCases, totalVariantRejected,
                "Current direct-name production matcher should reject distinct aliases even when the production translator resolves them to the same club identity");
    }

    private static List<FixtureRow> readCsvFixtures(Path csv) throws Exception {
        List<String> lines = Files.readAllLines(csv);
        assertFalse(lines.isEmpty(), "Empty fixture CSV: " + csv);
        List<String> header = CsvUtils.parseLine(lines.get(0));
        int date = header.indexOf("date");
        int time = header.indexOf("time");
        int home = header.indexOf("home");
        int away = header.indexOf("away");
        assertTrue(date >= 0 && time >= 0 && home >= 0 && away >= 0, "Unexpected CSV headers: " + header);
        List<FixtureRow> result = new ArrayList<>();
        for (int i = 1; i < lines.size(); i++) {
            List<String> row = CsvUtils.parseLine(lines.get(i));
            String d = CsvUtils.get(row, date).trim();
            String t = CsvUtils.get(row, time).trim();
            String h = CsvUtils.get(row, home).trim();
            String a = CsvUtils.get(row, away).trim();
            if (!d.isBlank() && !t.isBlank() && !h.isBlank() && !a.isBlank()) {
                result.add(new FixtureRow(d, t, h, a));
            }
        }
        assertFalse(result.isEmpty(), "No usable fixtures in " + csv);
        return result;
    }

    private static void addJsonAliases(Path json, Competition competition, Map<String, List<String>> aliases) throws Exception {
        JsonNode matches = MAPPER.readTree(json.toFile()).path("matches");
        assertTrue(matches.isArray() && !matches.isEmpty(), "No openfootball matches in " + json);
        for (JsonNode match : matches) {
            addAlias(competition, match.path("team1").asText(""), aliases);
            addAlias(competition, match.path("team2").asText(""), aliases);
        }
    }

    private static void addCsvAliases(Path csv, Competition competition, Map<String, List<String>> aliases) throws Exception {
        for (FixtureRow row : readCsvFixtures(csv)) {
            addAlias(competition, row.home(), aliases);
            addAlias(competition, row.away(), aliases);
        }
    }

    private static void addAlias(Competition competition, String alias, Map<String, List<String>> aliases) {
        if (alias == null || alias.isBlank()) return;
        String canonical = ClubTeamNameTranslator.translate(competition, alias.trim());
        aliases.computeIfAbsent(canonical, ignored -> new ArrayList<>()).add(alias.trim());
    }

    private static String alternateAlias(Competition competition, String sourceName, Map<String, List<String>> aliases) {
        String canonical = ClubTeamNameTranslator.translate(competition, sourceName);
        return aliases.getOrDefault(canonical, List.of()).stream()
                .filter(candidate -> !normalize(candidate).equals(normalize(sourceName)))
                .findFirst().orElse(sourceName);
    }

    private static MatchOdds source(FixtureRow row, String league, String home, String away, int index) {
        return new MatchOdds("https://audit.invalid/" + index, "audit-" + league + "-" + index,
                home, away, row.date() + " " + row.time() + ":00", league, "2026-12-12T00:00:00Z",
                List.of(new BookmakerOdds("AliasAuditBook", "2.1", "3.2", "3.4", "[]", QUOTE)),
                "{\"audit\":true}");
    }

    private static MatchSchedule schedule(String id, Competition competition, String home, String away,
                                          String date, String time) {
        MatchSchedule fixture = new MatchSchedule();
        fixture.setMatchId(id);
        fixture.setCompetition(competition);
        fixture.setMatchDate(LocalDate.parse(date));
        fixture.setKickoffTime(LocalTime.parse(time));
        fixture.setHomeTeamEn(home);
        fixture.setAwayTeamEn(away);
        fixture.setHomeTeamCn(home);
        fixture.setAwayTeamCn(away);
        return fixture;
    }

    private static String normalize(String value) {
        return Normalizer.normalize(value == null ? "" : value.trim(), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]", "");
    }

    private record FixtureRow(String date, String time, String home, String away) { }
    private record League(String name, String csvCode, String jsonCode, Competition competition) { }
}
