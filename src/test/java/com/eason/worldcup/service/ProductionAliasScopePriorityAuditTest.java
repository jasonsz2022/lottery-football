package com.eason.worldcup.service;

import com.eason.worldcup.model.Competition;
import com.eason.worldcup.util.ClubTeamNameTranslator;
import com.eason.worldcup.util.CsvUtils;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class ProductionAliasScopePriorityAuditTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Map<String, Integer> PRIORITIES = Map.of(
            "HISTORICAL_MATCHES", 1,
            "HISTORICAL_ODDS", 2,
            "ESPN_SCHEDULE", 3,
            "INFERRED_DUPLICATE", 3,
            "VERIFIED_ALIAS", 4,
            "VERIFIED_SPORTTERY", 6,
            "MANUAL", 7);
    private static final List<League> LEAGUES = List.of(
            new League("Premier League", "PREMIER_LEAGUE", Competition.PREMIER_LEAGUE),
            new League("La Liga", "LA_LIGA", Competition.LA_LIGA),
            new League("Bundesliga", "BUNDESLIGA", Competition.BUNDESLIGA),
            new League("Serie A", "SERIE_A", Competition.SERIE_A),
            new League("Ligue 1", "LIGUE_1", Competition.LIGUE_1));

    @Test
    void reportsWhenGlobalMappingsOutrankDifferentCompetitionSpecificMappings() throws Exception {
        List<MappingRow> rows = readMappings();
        Map<String, List<MappingRow>> byAlias = new TreeMap<>();
        for (MappingRow row : rows) {
            byAlias.computeIfAbsent(canonicalName(row.alias()), ignored -> new ArrayList<>()).add(row);
        }

        List<Map<String, Object>> findings = new ArrayList<>();
        Map<String, Integer> byLeague = new TreeMap<>();
        for (League league : LEAGUES) {
            int count = 0;
            for (List<MappingRow> aliasRows : byAlias.values()) {
                MappingRow global = highestPriority(aliasRows.stream()
                        .filter(r -> r.competition().equals("*")).toList());
                MappingRow scoped = highestPriority(aliasRows.stream()
                        .filter(r -> r.competition().equals(league.code())).toList());
                if (global == null || scoped == null
                        || global.standard().equals(scoped.standard())
                        || priority(global.source()) <= priority(scoped.source())) {
                    continue;
                }

                Map<String, Object> item = new LinkedHashMap<>();
                item.put("league", league.name());
                item.put("competition", league.code());
                item.put("alias", scoped.alias());
                item.put("globalStandard", global.standard());
                item.put("globalSource", global.source());
                item.put("globalPriority", priority(global.source()));
                item.put("globalLine", global.line());
                item.put("competitionStandard", scoped.standard());
                item.put("competitionSource", scoped.source());
                item.put("competitionPriority", priority(scoped.source()));
                item.put("competitionLine", scoped.line());
                item.put("actualProductionTranslation",
                        ClubTeamNameTranslator.translate(league.competition(), scoped.alias()));
                item.put("effectiveRule", "global mapping wins because its source priority is higher");
                findings.add(item);
                count++;
            }
            byLeague.put(league.name(), count);
        }

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("audit", "production-global-vs-competition-scope-priority-audit");
        report.put("mappingResource", "actual production src/main/resources/data/team_name_mappings.csv");
        report.put("scope", "read-only; actual production translator; no source or mapping changes");
        report.put("priorityTable", PRIORITIES);
        report.put("findingCount", findings.size());
        report.put("findingsByLeague", byLeague);
        report.put("findings", findings);

        Path out = Path.of(System.getProperty("team.scope.priority.report",
                "target/five-major-league-team-name-audit/production-alias-scope-priority-report.json"));
        Files.createDirectories(out.getParent());
        MAPPER.writerWithDefaultPrettyPrinter().writeValue(out.toFile(), report);

        assertTrue(findings.size() >= 50,
                "Expected to detect the previously observed global-over-scope priority conflicts");
        System.out.println("PRODUCTION_ALIAS_SCOPE_PRIORITY_REPORT=" + out.toAbsolutePath());
        System.out.println("GLOBAL_MAPPING_PRIORITY_SHADOW_CONFLICTS=" + findings.size());
        System.out.println("GLOBAL_MAPPING_PRIORITY_SHADOW_BY_LEAGUE=" + byLeague);
    }

    private static MappingRow highestPriority(List<MappingRow> candidates) {
        return candidates.stream().max(Comparator
                .comparingInt((MappingRow r) -> priority(r.source()))
                .thenComparingInt(MappingRow::line)).orElse(null);
    }

    private static int priority(String source) {
        return PRIORITIES.getOrDefault(source, 0);
    }

    private static List<MappingRow> readMappings() throws Exception {
        var input = ProductionAliasScopePriorityAuditTest.class.getClassLoader()
                .getResourceAsStream("data/team_name_mappings.csv");
        assertNotNull(input, "Production mapping resource must be on test classpath");
        List<MappingRow> result = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            List<String> header = CsvUtils.parseLine(reader.readLine());
            int competition = header.indexOf("competition");
            int standard = header.indexOf("standard_team_name");
            int alias = header.indexOf("alias_team_name");
            int source = header.indexOf("source");
            assertTrue(competition >= 0 && standard >= 0 && alias >= 0 && source >= 0);
            String line;
            int number = 1;
            while ((line = reader.readLine()) != null) {
                number++;
                if (line.isBlank() || line.startsWith("#")) continue;
                List<String> values = CsvUtils.parseLine(line);
                result.add(new MappingRow(number, CsvUtils.get(values, competition).trim(),
                        CsvUtils.get(values, standard).trim(), CsvUtils.get(values, alias).trim(),
                        CsvUtils.get(values, source).trim()));
            }
        }
        return result;
    }

    private static String canonicalName(String value) {
        return Normalizer.normalize(value == null ? "" : value.trim(), Normalizer.Form.NFKD)
                .replaceAll("\\p{M}", "")
                .toUpperCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]", "");
    }

    private record League(String name, String code, Competition competition) { }
    private record MappingRow(int line, String competition, String standard, String alias, String source) { }
}
