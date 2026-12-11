package com.eason.worldcup.service;

import com.eason.worldcup.integration.oddsharvester.OddsHarvesterJsonAdapter;
import com.eason.worldcup.integration.oddsharvester.OddsHarvesterJsonAdapter.MatchOdds;
import com.eason.worldcup.model.Competition;
import com.eason.worldcup.model.EuropeanBookmakerOdds;
import com.eason.worldcup.model.MatchSchedule;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.*;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class EuropeanOddsProductionMatcher27FixtureReplayTest {

    @Test
    void replayOriginal27FixturesAgainstTheFullPreservedScheduleSnapshot() throws Exception {
        Path sourcePath = Path.of(requiredProperty("oddsharvester.input"));
        Path schedulesPath = Path.of(requiredProperty("oddsharvester.schedules"));
        Path reportPath = Path.of(System.getProperty("oddsharvester.report",
                "target/production-matcher-27-replay/report.json"));

        ObjectMapper mapper = new ObjectMapper();
        JsonNode rawSource = mapper.readTree(sourcePath.toFile());
        assertTrue(rawSource.isArray(), "Original OddsHarvester source must be a JSON array");
        assertEquals(27, rawSource.size(), "Replay must use the confirmed original 27-match sample");

        OddsHarvesterJsonAdapter adapter = new OddsHarvesterJsonAdapter(mapper);
        List<MatchOdds> sourceMatches = adapter.parse(rawSource);

        JsonNode rawSchedules = mapper.readTree(schedulesPath.toFile());
        assertTrue(rawSchedules.isArray(), "Preserved full schedule snapshot must be a JSON array");
        assertTrue(rawSchedules.size() >= 29000,
                "Expected the full ~29,734-row schedule snapshot, not the 80-row source-window subset");

        List<MatchSchedule> schedules = new ArrayList<>(rawSchedules.size());
        Map<String, Object> skippedScheduleRows = new LinkedHashMap<>();
        for (int i = 0; i < rawSchedules.size(); i++) {
            JsonNode row = rawSchedules.get(i);
            try {
                MatchSchedule fixture = new MatchSchedule();
                fixture.setMatchId(text(row, "matchId"));
                fixture.setCompetition(Competition.valueOf(text(row, "competition")));
                fixture.setMatchDate(LocalDate.parse(text(row, "date")));
                fixture.setKickoffTime(LocalTime.parse(text(row, "kickoff")));
                fixture.setHomeTeamEn(text(row, "homeTeamEn"));
                fixture.setAwayTeamEn(text(row, "awayTeamEn"));
                fixture.setHomeTeamCn(text(row, "homeTeamCn"));
                fixture.setAwayTeamCn(text(row, "awayTeamCn"));
                schedules.add(fixture);
            } catch (Exception ex) {
                skippedScheduleRows.put("row-" + i, ex.getClass().getSimpleName() + ": " + ex.getMessage());
            }
        }
        assertTrue(schedules.size() >= 29000,
                "Too many schedule rows failed conversion; replay would not represent the full snapshot");

        EuropeanBookmakerOddsRepository repository = new EuropeanBookmakerOddsRepository();
        EuropeanBookmakerOddsRepository.ImportSummary summary =
                repository.replace(sourceMatches, schedules);

        Map<String, List<EuropeanBookmakerOdds>> importedBySourceLink = new HashMap<>();
        Set<String> ids = schedules.stream().map(MatchSchedule::getMatchId)
                .filter(id -> id != null && !id.isBlank()).collect(Collectors.toCollection(LinkedHashSet::new));
        for (String id : ids) {
            for (EuropeanBookmakerOdds quote : repository.findByMatchId(id)) {
                if (quote.sourceMatchLink() != null && !quote.sourceMatchLink().isBlank()) {
                    importedBySourceLink.computeIfAbsent(quote.sourceMatchLink(), ignored -> new ArrayList<>())
                            .add(quote);
                }
            }
        }

        Map<String, EuropeanBookmakerOddsRepository.UnmatchedFixture> unmatchedBySourceLink =
                repository.getUnmatchedFixtures().stream()
                        .filter(item -> item.source() != null && item.source().matchLink() != null)
                        .collect(Collectors.toMap(item -> item.source().matchLink(), item -> item, (a, b) -> a));

        List<Map<String, Object>> perMatch = new ArrayList<>();
        int matched = 0, ambiguous = 0, unmatched = 0, matchedWithoutQuote = 0;
        for (int i = 0; i < sourceMatches.size(); i++) {
            MatchOdds source = sourceMatches.get(i);
            List<EuropeanBookmakerOdds> quotes = importedBySourceLink.getOrDefault(source.matchLink(), List.of());
            EuropeanBookmakerOddsRepository.UnmatchedFixture miss = unmatchedBySourceLink.get(source.matchLink());
            String status;
            String reason = "";
            int candidateCount = 0;
            List<String> matchIds = quotes.stream().map(EuropeanBookmakerOdds::matchId)
                    .filter(Objects::nonNull).distinct().toList();
            if (!matchIds.isEmpty()) {
                status = "MATCHED";
                matched++;
            } else if (miss != null && "AMBIGUOUS_FIXTURE_MATCH".equals(miss.reason())) {
                status = "AMBIGUOUS";
                reason = miss.reason();
                candidateCount = miss.candidateCount();
                ambiguous++;
            } else {
                status = "UNMATCHED";
                if (miss != null) {
                    reason = miss.reason();
                    candidateCount = miss.candidateCount();
                } else if (summary.duplicateFixtures() > 0) {
                    reason = "POSSIBLE_DUPLICATE_SOURCE_FIXTURE";
                } else {
                    reason = "NO_IMPORTED_QUOTE_OR_MATCH_RECORD";
                }
                unmatched++;
            }
            if ("MATCHED".equals(status) && quotes.isEmpty()) matchedWithoutQuote++;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("index", i + 1);
            item.put("league", source.league());
            item.put("home", source.homeTeam());
            item.put("away", source.awayTeam());
            item.put("kickoff", source.kickoff());
            item.put("matchLink", source.matchLink());
            item.put("status", status);
            item.put("reason", reason);
            item.put("candidateCount", candidateCount);
            item.put("matchIds", matchIds);
            item.put("importedBookmakerQuoteCount", quotes.size());
            perMatch.add(item);
        }

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("audit", "PR3_PRODUCTION_REPOSITORY_FULL_27_FIXTURE_REPLAY");
        report.put("productionImplementation", "feature/european-odds-repository-integration-20261211");
        report.put("sourceFile", sourcePath.toString());
        report.put("scheduleSnapshotFile", schedulesPath.toString());
        report.put("sourceFixtureCount", sourceMatches.size());
        report.put("rawScheduleRows", rawSchedules.size());
        report.put("convertedScheduleRows", schedules.size());
        report.put("skippedScheduleRowCount", skippedScheduleRows.size());
        report.put("matchedFixtures", matched);
        report.put("unmatchedFixtures", unmatched);
        report.put("ambiguousFixtures", ambiguous);
        report.put("matchedWithoutImportedQuote", matchedWithoutQuote);
        report.put("importSummary", Map.of(
                "sourceFixtures", summary.sourceFixtures(),
                "matchedFixtures", summary.matchedFixtures(),
                "importedQuotes", summary.importedQuotes(),
                "unmatchedFixtures", summary.unmatchedFixtures(),
                "ambiguousFixtures", summary.ambiguousFixtures(),
                "duplicateFixtures", summary.duplicateFixtures(),
                "duplicateQuotes", summary.duplicateQuotes()));
        report.put("skippedScheduleRows", skippedScheduleRows);
        report.put("perMatch", perMatch);

        Files.createDirectories(reportPath.getParent());
        mapper.writerWithDefaultPrettyPrinter().writeValue(reportPath.toFile(), report);

        System.out.printf("PRODUCTION_27_REPLAY source=%d schedules=%d matched=%d unmatched=%d ambiguous=%d quotes=%d duplicates=%d report=%s%n",
                sourceMatches.size(), schedules.size(), matched, unmatched, ambiguous,
                summary.importedQuotes(), summary.duplicateFixtures(), reportPath);
        for (Map<String, Object> item : perMatch) {
            System.out.printf("PRODUCTION_27_REPLAY_MATCH #%s %s | %s vs %s | %s | ids=%s | reason=%s | candidates=%s | quotes=%s%n",
                    item.get("index"), item.get("league"), item.get("home"), item.get("away"),
                    item.get("status"), item.get("matchIds"), item.get("reason"),
                    item.get("candidateCount"), item.get("importedBookmakerQuoteCount"));
        }
        assertEquals(27, matched + unmatched + ambiguous,
                "Every original source fixture must have exactly one replay classification");
    }

    private static String requiredProperty(String name) {
        String value = System.getProperty(name);
        assertNotNull(value, "Missing required system property: " + name);
        assertFalse(value.isBlank(), "Blank required system property: " + name);
        return value;
    }

    private static String text(JsonNode node, String key) {
        JsonNode value = node.get(key);
        return value == null || value.isNull() ? "" : value.asText("");
    }
}
