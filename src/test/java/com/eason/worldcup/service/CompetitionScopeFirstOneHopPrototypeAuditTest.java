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

class CompetitionScopeFirstOneHopPrototypeAuditTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Map<String, Integer> PRIORITIES = Map.of(
            "HISTORICAL_MATCHES", 1, "HISTORICAL_ODDS", 2,
            "ESPN_SCHEDULE", 3, "INFERRED_DUPLICATE", 3,
            "VERIFIED_ALIAS", 4, "VERIFIED_SPORTTERY", 6, "MANUAL", 7);
    private static final List<League> LEAGUES = List.of(
            new League("Premier League", "PREMIER_LEAGUE", Competition.PREMIER_LEAGUE),
            new League("La Liga", "LA_LIGA", Competition.LA_LIGA),
            new League("Bundesliga", "BUNDESLIGA", Competition.BUNDESLIGA),
            new League("Serie A", "SERIE_A", Competition.SERIE_A),
            new League("Ligue 1", "LIGUE_1", Competition.LIGUE_1));

    @Test
    void comparesProductionChainWithScopeFirstSingleHopPrototype() throws Exception {
        List<MappingRow> rows = readMappings();
        List<Map<String, Object>> differences = new ArrayList<>();
        Map<String, Integer> byLeague = new TreeMap<>();

        for (League league : LEAGUES) {
            Map<String, MappingRow> globalExact = build(rows, "*", true);
            Map<String, MappingRow> globalClub = build(rows, "*", false);
            Map<String, MappingRow> scopedExact = build(rows, league.code(), true);
            Map<String, MappingRow> scopedClub = build(rows, league.code(), false);

            Set<String> aliases = new TreeSet<>();
            rows.stream().filter(r -> r.competition().equals("*") || r.competition().equals(league.code()))
                    .forEach(r -> aliases.add(r.alias()));

            int changed = 0;
            for (String alias : aliases) {
                MappingRow selected = lookup(scopedExact, scopedClub, globalExact, globalClub, alias);
                if (selected == null) continue;
                String prototype = selected.standard();
                String production = ClubTeamNameTranslator.translate(league.competition(), alias);
                if (canonical(prototype).equals(canonical(production))) continue;

                Map<String, Object> item = new LinkedHashMap<>();
                item.put("league", league.name());
                item.put("alias", alias);
                item.put("productionChainedTranslation", production);
                item.put("prototypeScopeFirstSingleHop", prototype);
                item.put("selectedMappingCompetition", selected.competition());
                item.put("selectedMappingSource", selected.source());
                item.put("selectedMappingLine", selected.line());
                item.put("reason", "prototype selects competition-specific mapping first and stops after one mapping");
                differences.add(item);
                changed++;
            }
            byLeague.put(league.name(), changed);
        }

        String sao = scopeFirst(rows, "PREMIER_LEAGUE", "São João de Ver");
        String villa = scopeFirst(rows, "PREMIER_LEAGUE", "Aston Villa");
        assertNotEquals(canonical(sao), canonical(villa),
                "One-hop prototype must not collapse São João de Ver into Aston Villa");

        String fredericia = scopeFirst(rows, "PREMIER_LEAGUE", "FC Fredericia");
        String fredrikstad = scopeFirst(rows, "PREMIER_LEAGUE", "Fredrikstad FK");
        boolean fredericiaFredrikstadCollision = canonical(fredericia).equals(canonical(fredrikstad));
        assertTrue(fredericiaFredrikstadCollision,
                "Current global mappings are expected to expose this unresolved confirmed cross-club collision");

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("audit", "competition-scope-first-single-hop-prototype-audit");
        report.put("scope", "test-only prototype; actual production mapping CSV and translator; no production source or mapping changes");
        report.put("design", "competition-specific lookup before global fallback; one mapping hop only; no fuzzy matching");
        report.put("productionVsPrototypeDifferenceCount", differences.size());
        report.put("differencesByLeague", byLeague);
        report.put("knownCrossClubCollisionChecks", List.of(
                Map.of("clubs", List.of("São João de Ver", "Aston Villa"),
                        "prototypeOutputs", List.of(sao, villa),
                        "sameOutput", canonical(sao).equals(canonical(villa)),
                        "safeToAutoMatch", false,
                        "reason", "distinct clubs remain distinct under one-hop scope-first prototype"),
                Map.of("clubs", List.of("FC Fredericia", "Fredrikstad FK"),
                        "prototypeOutputs", List.of(fredericia, fredrikstad),
                        "sameOutput", fredericiaFredrikstadCollision,
                        "safeToAutoMatch", false,
                        "reason", "confirmed cross-club collision remains in global mappings; must be rejected as ambiguous"))));
        report.put("differences", differences);

        Path out = Path.of(System.getProperty("team.scope.first.prototype.report",
                "target/five-major-league-team-name-audit/production-alias-scope-first-prototype-report.json"));
        Files.createDirectories(out.getParent());
        MAPPER.writerWithDefaultPrettyPrinter().writeValue(out.toFile(), report);
        System.out.println("SCOPE_FIRST_ONE_HOP_PROTOTYPE_REPORT=" + out.toAbsolutePath());
        System.out.println("SCOPE_FIRST_ONE_HOP_DIFFERENCES=" + differences.size());
        System.out.println("SCOPE_FIRST_ONE_HOP_BY_LEAGUE=" + byLeague);
    }

    private static String scopeFirst(List<MappingRow> rows, String competition, String alias) {
        Map<String, MappingRow> globalExact = build(rows, "*", true);
        Map<String, MappingRow> globalClub = build(rows, "*", false);
        Map<String, MappingRow> scopedExact = build(rows, competition, true);
        Map<String, MappingRow> scopedClub = build(rows, competition, false);
        MappingRow row = lookup(scopedExact, scopedClub, globalExact, globalClub, alias);
        return row == null ? alias : row.standard();
    }

    private static MappingRow lookup(Map<String, MappingRow> scopedExact, Map<String, MappingRow> scopedClub,
                                      Map<String, MappingRow> globalExact, Map<String, MappingRow> globalClub,
                                      String alias) {
        MappingRow scoped = scopedExact.get(canonical(alias));
        if (scoped == null) scoped = scopedClub.get(clubCanonical(alias));
        if (scoped != null) return scoped;
        MappingRow global = globalExact.get(canonical(alias));
        if (global == null) global = globalClub.get(clubCanonical(alias));
        return global;
    }

    private static Map<String, MappingRow> build(List<MappingRow> rows, String competition, boolean exact) {
        Map<String, MappingRow> result = new HashMap<>();
        for (MappingRow row : rows) {
            if (!row.competition().equals(competition)) continue;
            String key = exact ? canonical(row.alias()) : clubCanonical(row.alias());
            if (key.isBlank()) continue;
            MappingRow old = result.get(key);
            if (old == null || priority(row.source()) > priority(old.source())
                    || (priority(row.source()) == priority(old.source()) && row.line() > old.line())) {
                result.put(key, row);
            }
        }
        return result;
    }

    private static int priority(String source) { return PRIORITIES.getOrDefault(source, 0); }

    private static List<MappingRow> readMappings() throws Exception {
        var input = CompetitionScopeFirstOneHopPrototypeAuditTest.class.getClassLoader()
                .getResourceAsStream("data/team_name_mappings.csv");
        assertNotNull(input);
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
                List<String> v = CsvUtils.parseLine(line);
                result.add(new MappingRow(number, CsvUtils.get(v, competition).trim(),
                        CsvUtils.get(v, standard).trim(), CsvUtils.get(v, alias).trim(),
                        CsvUtils.get(v, source).trim()));
            }
        }
        return result;
    }

    private static String canonical(String s) {
        return Normalizer.normalize(s == null ? "" : s.trim(), Normalizer.Form.NFKD)
                .replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]", "");
    }

    private static String clubCanonical(String s) {
        return Normalizer.normalize(s == null ? "" : s.trim(), Normalizer.Form.NFKD)
                .replaceAll("\\p{M}", "").toUpperCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]+", " ")
                .replaceAll("^(AFC|AC|AS|CA|CD|CF|FC|FK|SC|SV|TSG)\\s+", "")
                .replaceAll("\\s+(AFC|AC|AS|CA|CD|CF|FC|FK|SC|SV|TSG)$", "")
                .replace(" ", "");
    }

    private record League(String name, String code, Competition competition) { }
    private record MappingRow(int line, String competition, String standard, String alias, String source) { }
}
