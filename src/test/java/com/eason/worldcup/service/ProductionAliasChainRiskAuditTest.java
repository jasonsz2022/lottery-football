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
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class ProductionAliasChainRiskAuditTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void reportsCrossClubAliasChainsWithoutChangingProductionMappings() throws Exception {
        List<MappingRow> rows = readMappings();
        List<Map<String,Object>> findings = new ArrayList<>();

        String saoJoao = ClubTeamNameTranslator.translate(Competition.PREMIER_LEAGUE, "São João de Ver");
        assertEquals(normalize(ClubTeamNameTranslator.translate(Competition.PREMIER_LEAGUE, "Aston Villa")), normalize(saoJoao),
                "This audit intentionally detects the current cross-club translation chain; it does not approve it.");
        findings.add(finding("CONFIRMED_CROSS_CLUB_COLLISION",
                List.of("São João de Ver", "维拉", "Aston Villa"),
                "São João de Ver is a separate Portuguese club; its translation equals the production translation of Aston Villa (both resolve to the short canonical label 维拉).",
                rows, "São João de Ver", "维拉", "Aston Villa"));

        String fredericia = ClubTeamNameTranslator.translate(null, "FC Fredericia");
        String fredrikstad = ClubTeamNameTranslator.translate(null, "Fredrikstad");
        assertEquals(normalize(fredericia), normalize(fredrikstad),
                "Danish FC Fredericia and Norwegian Fredrikstad must not share a canonical team identity.");
        findings.add(finding("CONFIRMED_CROSS_CLUB_COLLISION",
                List.of("FC Fredericia", "腓特烈", "腓特烈斯塔", "Fredrikstad"),
                "FC Fredericia (Denmark) and Fredrikstad FK (Norway) are separate clubs but collapse to one terminal translation.",
                rows, "FC Fredericia", "腓特烈", "腓特烈斯塔", "Fredrikstad"));

        String cova = ClubTeamNameTranslator.translate(null, "Cova da Piedade SAD");
        assertEquals("CF Os Belenenses", cova);
        findings.add(finding("MANUAL_IDENTITY_REVIEW_REQUIRED",
                List.of("Cova da Piedade SAD", "比兰尼", "CF Os Belenenses"),
                "Portuguese SAD history includes a complex B-SAD/Cova da Piedade relationship and subsequent separation; do not label this a confirmed false match without season/entity evidence.",
                rows, "Cova da Piedade SAD", "比兰尼", "CF Os Belenenses"));

        Map<String,Object> report = new LinkedHashMap<>();
        report.put("audit", "production-alias-chain-risk-audit");
        report.put("mappingResource", "actual production src/main/resources/data/team_name_mappings.csv");
        report.put("scope", "read-only audit; no production source or mapping changes");
        report.put("findingCount", findings.size());
        report.put("confirmedCrossClubCollisionCount", findings.stream().filter(x -> "CONFIRMED_CROSS_CLUB_COLLISION".equals(x.get("classification"))).count());
        report.put("manualIdentityReviewCount", findings.stream().filter(x -> "MANUAL_IDENTITY_REVIEW_REQUIRED".equals(x.get("classification"))).count());
        report.put("findings", findings);

        Path out = Path.of(System.getProperty("team.chain.audit.report",
                "target/five-major-league-team-name-audit/production-alias-chain-risk-report.json"));
        Files.createDirectories(out.getParent());
        MAPPER.writerWithDefaultPrettyPrinter().writeValue(out.toFile(), report);
        System.out.println("PRODUCTION_ALIAS_CHAIN_RISK_REPORT=" + out.toAbsolutePath());
    }

    private static Map<String,Object> finding(String classification, List<String> chain, String rationale,
                                               List<MappingRow> rows, String... names) {
        Set<String> wanted = new HashSet<>(Arrays.asList(names));
        List<Map<String,Object>> provenance = new ArrayList<>();
        for (MappingRow row : rows) {
            if (wanted.contains(row.alias()) || wanted.contains(row.standard())) {
                Map<String,Object> item = new LinkedHashMap<>();
                item.put("line", row.line());
                item.put("competition", row.competition());
                item.put("standard", row.standard());
                item.put("alias", row.alias());
                item.put("aliasType", row.aliasType());
                item.put("source", row.source());
                item.put("lastSeenDate", row.lastSeenDate());
                provenance.add(item);
            }
        }
        Map<String,Object> item = new LinkedHashMap<>();
        item.put("classification", classification);
        item.put("translationChain", chain);
        item.put("rationale", rationale);
        item.put("mappingRows", provenance);
        return item;
    }

    private static List<MappingRow> readMappings() throws Exception {
        var input = ProductionAliasChainRiskAuditTest.class.getClassLoader()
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

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]", "");
    }

    private record MappingRow(int line, String competition, String standard, String alias,
                              String aliasType, String source, String lastSeenDate) { }
}
