package com.eason.worldcup.service;

import com.eason.worldcup.model.Competition;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class ProductionCompetitionCountryAuditTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void auditOriginalOddsHarvesterCountriesAgainstActualPr3CompetitionMatcher() throws Exception {
        Path sourcePath = Path.of(System.getProperty("oddsharvester.input", ""));
        Path schedulesPath = Path.of(System.getProperty("schedule.snapshot", ""));
        assertTrue(Files.isRegularFile(sourcePath), "fixed original OddsHarvester JSON is required");
        assertTrue(Files.isRegularFile(schedulesPath), "fixed GUI-refresh schedule-window snapshot is required");

        JsonNode sourceRows = mapper.readTree(sourcePath.toFile());
        JsonNode scheduleRows = mapper.readTree(schedulesPath.toFile());
        assertTrue(sourceRows.isArray());
        assertTrue(scheduleRows.isArray());
        assertEquals(27, sourceRows.size(), "must use the original 27-match sample");
        assertEquals(80, scheduleRows.size(), "must use the preserved 80-fixture source-date-window snapshot");

        EuropeanBookmakerOddsRepository repository = new EuropeanBookmakerOddsRepository();
        Method matcher = EuropeanBookmakerOddsRepository.class.getDeclaredMethod(
                "matchesCompetition", String.class, Competition.class);
        matcher.setAccessible(true);

        List<Map<String, Object>> matches = new ArrayList<>();
        Map<String, Long> summary = new TreeMap<>();
        for (JsonNode source : sourceRows) {
            String league = first(text(source, "league_name"), text(source, "league"));
            String country = text(source, "venue_country");
            List<String> candidates = new ArrayList<>();
            for (Competition competition : Competition.values()) {
                if (Boolean.TRUE.equals(matcher.invoke(repository, league, competition))) {
                    candidates.add(competition.name());
                }
            }
            String status = candidates.isEmpty() ? "NO_PRODUCTION_COMPETITION_ALIAS"
                    : candidates.size() == 1 ? "SINGLE_PRODUCTION_COMPETITION_ALIAS"
                    : "AMBIGUOUS_PRODUCTION_COMPETITION_ALIAS";
            summary.merge(status, 1L, Long::sum);

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("fixture", text(source, "home_team") + " - " + text(source, "away_team"));
            item.put("sourceLeague", league);
            item.put("venueCountryFromOriginalJson", country);
            item.put("actualPr3CompetitionCandidates", candidates);
            item.put("status", status);
            item.put("countryPresentOnlyInRawJson", !country.isBlank());
            matches.add(item);
        }

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("auditMode", "isolated PR #3 checkout; reflectively invokes actual EuropeanBookmakerOddsRepository.matchesCompetition");
        report.put("pr3SourceBranch", "feature/european-odds-repository-integration-20261211");
        report.put("sourceSample", "original OddsHarvester artifact; unchanged 27 matches");
        report.put("scheduleSnapshot", "preserved GUI refresh report fullSourceWindowSchedules; 80 fixtures from the 29,734-schedule refresh");
        report.put("sourceMatchCount", sourceRows.size());
        report.put("preservedScheduleWindowFixtureCount", scheduleRows.size());
        report.put("summary", summary);
        report.put("matches", matches);

        Path output = Path.of("target/production-competition-country-audit/report.json");
        Files.createDirectories(output.getParent());
        mapper.writerWithDefaultPrettyPrinter().writeValue(output.toFile(), report);
        System.out.printf(Locale.ROOT,
                "PR3_PRODUCTION_COMPETITION_COUNTRY_AUDIT sourceMatches=%d scheduleWindowFixtures=%d summary=%s report=%s%n",
                sourceRows.size(), scheduleRows.size(), summary, output);
        assertTrue(Files.size(output) > 0);
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isMissingNode() || value.isNull() ? "" : value.asText("");
    }

    private String first(String a, String b) {
        return a == null || a.isBlank() ? b : a;
    }
}
