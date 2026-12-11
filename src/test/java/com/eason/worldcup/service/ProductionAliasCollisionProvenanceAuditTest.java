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

class ProductionAliasCollisionProvenanceAuditTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final List<League> LEAGUES = List.of(
            new League("Premier League", "PREMIER_LEAGUE", Competition.PREMIER_LEAGUE),
            new League("La Liga", "LA_LIGA", Competition.LA_LIGA),
            new League("Bundesliga", "BUNDESLIGA", Competition.BUNDESLIGA),
            new League("Serie A", "SERIE_A", Competition.SERIE_A),
            new League("Ligue 1", "LIGUE_1", Competition.LIGUE_1));

    @Test
    void exportsProvenanceForEveryProductionTranslationCollision() throws Exception {
        List<MappingRow> allRows = readMappings();
        List<Map<String,Object>> groups = new ArrayList<>();
        Set<String> uniqueGroupKeys = new TreeSet<>();

        for (League league : LEAGUES) {
            List<MappingRow> scoped = allRows.stream()
                    .filter(r -> r.competition().equals("*") || r.competition().equals(league.code()))
                    .toList();
            Map<String, Set<String>> standardsByTerminal = new TreeMap<>();
            Map<String, List<MappingRow>> rowsByTerminal = new TreeMap<>();
            for (MappingRow row : scoped) {
                String terminal = norm(ClubTeamNameTranslator.translate(league.competition(), row.alias()));
                standardsByTerminal.computeIfAbsent(terminal, k -> new TreeSet<>()).add(row.standard());
                rowsByTerminal.computeIfAbsent(terminal, k -> new ArrayList<>()).add(row);
            }
            for (Map.Entry<String,Set<String>> entry : standardsByTerminal.entrySet()) {
                Set<String> normalizedStandards = new TreeSet<>();
                entry.getValue().forEach(s -> normalizedStandards.add(norm(s)));
                if (normalizedStandards.size() < 2) continue;

                String uniqueKey = entry.getKey() + "|" + String.join("|", normalizedStandards);
                uniqueGroupKeys.add(uniqueKey);
                Map<String,Object> group = new LinkedHashMap<>();
                group.put("league", league.name());
                group.put("translatedTerminal", entry.getKey());
                group.put("distinctStandardNames", entry.getValue());
                List<Map<String,Object>> provenance = new ArrayList<>();
                for (MappingRow row : rowsByTerminal.get(entry.getKey())) {
                    if (!entry.getValue().contains(row.standard())) continue;
                    Map<String,Object> item = new LinkedHashMap<>();
                    item.put("line", row.line());
                    item.put("competition", row.competition());
                    item.put("standard", row.standard());
                    item.put("alias", row.alias());
                    item.put("aliasType", row.aliasType());
                    item.put("source", row.source());
                    item.put("lastSeenDate", row.lastSeenDate());
                    item.put("terminalTranslation", ClubTeamNameTranslator.translate(league.competition(), row.alias()));
                    provenance.add(item);
                }
                group.put("mappingRows", provenance);
                groups.add(group);
            }
        }

        Map<String,Object> report = new LinkedHashMap<>();
        report.put("audit", "production-alias-collision-complete-provenance-audit");
        report.put("mappingResource", "actual production src/main/resources/data/team_name_mappings.csv");
        report.put("scope", "read-only; global and league-specific rows; production translator; no mapping or production source changes");
        report.put("leagueCollisionGroupOccurrences", groups.size());
        report.put("distinctCollisionGroupsAcrossLeagues", uniqueGroupKeys.size());
        report.put("groups", groups);

        Path out = Path.of(System.getProperty("team.collision.provenance.report",
                "target/five-major-league-team-name-audit/production-alias-collision-provenance-report.json"));
        Files.createDirectories(out.getParent());
        MAPPER.writerWithDefaultPrettyPrinter().writeValue(out.toFile(), report);
        assertTrue(groups.size() >= uniqueGroupKeys.size());
        assertTrue(uniqueGroupKeys.size() >= 100, "Expected to preserve the previously observed collision population");
        System.out.println("PRODUCTION_ALIAS_COLLISION_PROVENANCE_REPORT=" + out.toAbsolutePath());
        System.out.println("DISTINCT_PRODUCTION_COLLISION_GROUPS=" + uniqueGroupKeys.size());
    }

    private static List<MappingRow> readMappings() throws Exception {
        var input = ProductionAliasCollisionProvenanceAuditTest.class.getClassLoader()
                .getResourceAsStream("data/team_name_mappings.csv");
        assertNotNull(input, "Production mapping resource must be on test classpath");
        List<MappingRow> result = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            List<String> header = CsvUtils.parseLine(reader.readLine());
            int competition = header.indexOf("competition");
            int standard = header.indexOf("standard_team_name");
            int alias = header.indexOf("alias_team_name");
            int aliasType = header.indexOf("alias_type");
            int source = header.indexOf("source");
            int lastSeen = header.indexOf("last_seen_date");
            assertTrue(competition >= 0 && standard >= 0 && alias >= 0 && aliasType >= 0 && source >= 0);
            String line;
            int number = 1;
            while ((line = reader.readLine()) != null) {
                number++;
                if (line.isBlank() || line.startsWith("#")) continue;
                List<String> values = CsvUtils.parseLine(line);
                result.add(new MappingRow(number, CsvUtils.get(values, competition).trim(),
                        CsvUtils.get(values, standard).trim(), CsvUtils.get(values, alias).trim(),
                        CsvUtils.get(values, aliasType).trim(), CsvUtils.get(values, source).trim(),
                        CsvUtils.get(values, lastSeen).trim()));
            }
        }
        return result;
    }

    private static String norm(String value) {
        return Normalizer.normalize(value == null ? "" : value.trim(), Normalizer.Form.NFKD)
                .replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]", "");
    }

    private record League(String name, String code, Competition competition) { }
    private record MappingRow(int line, String competition, String standard, String alias,
                              String aliasType, String source, String lastSeenDate) { }
}
