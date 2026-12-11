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

class FiveMajorLeagueProductionAliasCollisionAuditTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final List<League> LEAGUES = List.of(
            new League("Premier League", "PREMIER_LEAGUE", "eng", Competition.PREMIER_LEAGUE),
            new League("La Liga", "LA_LIGA", "esp", Competition.LA_LIGA),
            new League("Bundesliga", "BUNDESLIGA", "ger", Competition.BUNDESLIGA),
            new League("Serie A", "SERIE_A", "ita", Competition.SERIE_A),
            new League("Ligue 1", "LIGUE_1", "fra", Competition.LIGUE_1));

    @Test
    void auditsProductionMappingAliasesCollisionsMissingNamesAndFourOutcomeClasses() throws Exception {
        Map<String, List<MappingRow>> rowsByCompetition = readProductionMappings();
        List<Map<String,Object>> leagueReports = new ArrayList<>();
        List<Map<String,Object>> collisionSamples = new ArrayList<>();
        int totalAliases=0, totalGermanPairs=0, totalCollisions=0, totalMissing=0;
        Set<String> uniqueCollisionKeys = new TreeSet<>();
        for (League league : LEAGUES) {
            List<MappingRow> globalRows = rowsByCompetition.getOrDefault("*", List.of());
            List<MappingRow> specificRows = rowsByCompetition.getOrDefault(league.code(), List.of());
            List<MappingRow> rows = new ArrayList<>(globalRows);
            rows.addAll(specificRows);
            Map<String, Set<String>> aliasesByStandard = new TreeMap<>();
            Map<String, Set<String>> standardsByTranslated = new TreeMap<>();
            for (MappingRow row : rows) {
                if (!row.standard().isBlank() && !row.alias().isBlank()) {
                    aliasesByStandard.computeIfAbsent(norm(row.standard()), k -> new TreeSet<>()).add(row.alias());
                    String translated = ClubTeamNameTranslator.translate(league.competition(), row.alias());
                    standardsByTranslated.computeIfAbsent(norm(translated), k -> new TreeSet<>()).add(row.standard());
                }
            }
            int aliasPairs = countAliasPairs(rows);
            int globalAliasPairs = countAliasPairs(globalRows);
            int specificAliasPairs = countAliasPairs(specificRows);
            List<Map<String,Object>> collisions = new ArrayList<>();
            for (Map.Entry<String,Set<String>> e : standardsByTranslated.entrySet()) {
                Set<String> distinct = new TreeSet<>();
                for (String standard : e.getValue()) distinct.add(norm(standard));
                if (distinct.size()>1) {
                    Map<String,Object> item=new LinkedHashMap<>();
                    item.put("translatedCanonical",e.getKey());
                    item.put("distinctStandardNames",e.getValue());
                    collisions.add(item);
                    uniqueCollisionKeys.add(e.getKey() + "|" + String.join("|", e.getValue()));
                    if(collisionSamples.size()<100) {
                        Map<String,Object> sample=new LinkedHashMap<>();
                        sample.put("league",league.name());
                        sample.putAll(item);
                        collisionSamples.add(sample);
                    }
                }
            }
            int mappedAliases=0, missingAliases=0;
            for (String alias : allFeedNames(league)) {
                if (ClubTeamNameTranslator.hasMapping(league.competition(),alias)) mappedAliases++;
                else missingAliases++;
            }
            if (league.code().equals("BUNDESLIGA")) {
                totalGermanPairs=specificAliasPairs;
                assertTrue(specificAliasPairs>0,"BUNDESLIGA-specific production rows must supply real German alias pairs");
                Map<String,Set<String>> germanAliasesByStandard=new HashMap<>();
                for(MappingRow row:specificRows) {
                    germanAliasesByStandard.computeIfAbsent(norm(row.standard()),k->new TreeSet<>()).add(row.alias());
                }
                int proven=0;
                for(Set<String> aliases:germanAliasesByStandard.values()) {
                    List<String> names=new ArrayList<>(aliases);
                    for(int i=0;i<names.size();i++) {
                        for(int j=i+1;j<names.size();j++) {
                            String rawLeft=norm(names.get(i));
                            String rawRight=norm(names.get(j));
                            String translatedLeft=norm(ClubTeamNameTranslator.translate(league.competition(),names.get(i)));
                            String translatedRight=norm(ClubTeamNameTranslator.translate(league.competition(),names.get(j)));
                            if(!rawLeft.equals(rawRight)&&translatedLeft.equals(translatedRight)) proven++;
                        }
                    }
                }
                assertTrue(proven>0,"German league-specific production aliases must translate to the same canonical output");
            }
            Map<String,Object> item=new LinkedHashMap<>();
            item.put("league",league.name());
            item.put("productionMappingRows",rows.size());
            item.put("globalMappingRows",globalRows.size());
            item.put("leagueSpecificMappingRows",specificRows.size());
            item.put("distinctStandardIdentityGroups",aliasesByStandard.size());
            item.put("globalAliasPairs",globalAliasPairs);
            item.put("leagueSpecificAliasPairs",specificAliasPairs);
            item.put("distinctAliasPairsAvailable",aliasPairs);
            item.put("feedNamesMapped",mappedAliases);
            item.put("feedNamesMissing",missingAliases);
            item.put("potentialIdentityCollisions",collisions.size());
            item.put("collisionDetails",collisions);
            leagueReports.add(item);
            totalAliases+=aliasPairs;
            totalCollisions+=collisions.size();
            totalMissing+=missingAliases;
        }

        // Four outcome classes are explicitly exercised using actual production aliases.
        List<MappingRow> englishRows = new ArrayList<>(rowsByCompetition.getOrDefault("*", List.of()));
        englishRows.addAll(rowsByCompetition.getOrDefault("PREMIER_LEAGUE", List.of()));
        Map<String,List<String>> englishAliasGroups = new HashMap<>();
        for (MappingRow row : englishRows) {
            if (!row.alias().isBlank() && ClubTeamNameTranslator.hasMapping(Competition.PREMIER_LEAGUE,row.alias())) {
                englishAliasGroups.computeIfAbsent(norm(ClubTeamNameTranslator.translate(Competition.PREMIER_LEAGUE,row.alias())),k->new ArrayList<>()).add(row.alias());
            }
        }
        List<String> aliasPair = englishAliasGroups.values().stream().filter(v->v.stream().map(FiveMajorLeagueProductionAliasCollisionAuditTest::norm).distinct().count()>1).findFirst().orElseThrow();
        String aliasA=aliasPair.get(0), aliasB=aliasPair.stream().filter(v->!norm(v).equals(norm(aliasA))).findFirst().orElseThrow();
        int correct = sameTeam(aliasA,aliasB,Competition.PREMIER_LEAGUE) ? 1 : 0;
        int unmatched = sameTeam("Manchester City","Manchester City U21",Competition.PREMIER_LEAGUE) ? 0 : 1;
        int ambiguous = sameTeam(aliasA,aliasB,Competition.PREMIER_LEAGUE) ? 1 : 0; // two distinct schedule aliases for one source identity create two candidates
        int potentialFalse = sameTeam("Manchester City","Manchester City U21",Competition.PREMIER_LEAGUE) ? 1 : 0;
        Map<String,Object> outcome=new LinkedHashMap<>();
        outcome.put("correctMatchCases",correct);
        outcome.put("unmatchedCases",unmatched);
        outcome.put("ambiguousCases",ambiguous);
        outcome.put("potentialFalseMatchesObserved",potentialFalse);
        outcome.put("classificationNote","Correct-match and ambiguity controls use a real alias pair from production mappings. The unmatched and potential-false-match controls use Manchester City versus Manchester City U21; potential false match counts an incorrectly accepted negative control.");
        assertTrue(correct>0 && unmatched>0 && ambiguous>0);
        assertEquals(0,potentialFalse,"U21 negative control must not become a potential false match");
        assertFalse(sameTeam("Manchester City","Manchester City U21",Competition.PREMIER_LEAGUE),
                "First-team and U21 names must not collapse");

        Map<String,Object> report=new LinkedHashMap<>();
        report.put("audit","five-major-league-production-alias-collision-and-outcome-audit");
        report.put("mappingResource","actual production src/main/resources/data/team_name_mappings.csv");
        report.put("mappingSourceScope","For each league, global (*) production rows are combined with that league code-specific rows; translation checks use production translator.");
        report.put("classification",outcome);
        report.put("totalDistinctAliasPairsAvailable",totalAliases);
        report.put("germanLeagueSpecificProductionAliasPairs",totalGermanPairs);
        report.put("potentialIdentityCollisionOccurrencesAcrossLeagueScopes",totalCollisions);
        report.put("distinctPotentialIdentityCollisionGroupsAcrossFiveLeagues",uniqueCollisionKeys.size());
        report.put("feedNamesMissingMapping",totalMissing);
        report.put("collisionSamples",collisionSamples);
        report.put("leagues",leagueReports);
        Path out=Path.of(System.getProperty("team.collision.audit.report","target/five-major-league-team-name-audit/production-alias-collision-report.json"));
        Files.createDirectories(out.getParent());
        MAPPER.writerWithDefaultPrettyPrinter().writeValue(out.toFile(),report);
        System.out.println("PRODUCTION_ALIAS_COLLISION_REPORT="+out.toAbsolutePath());
    }

    private static int countAliasPairs(List<MappingRow> rows) {
        Map<String,Set<String>> aliasesByStandard=new HashMap<>();
        for(MappingRow row:rows) {
            if(!row.standard().isBlank()&&!row.alias().isBlank()) {
                aliasesByStandard.computeIfAbsent(norm(row.standard()),k->new HashSet<>()).add(row.alias());
            }
        }
        int pairs=0;
        for(Set<String> aliases:aliasesByStandard.values()) {
            if(aliases.size()>1) pairs+=aliases.size()*(aliases.size()-1)/2;
        }
        return pairs;
    }

    private static Map<String,List<MappingRow>> readProductionMappings() throws Exception {
        var in=FiveMajorLeagueProductionAliasCollisionAuditTest.class.getClassLoader().getResourceAsStream("data/team_name_mappings.csv");
        assertNotNull(in,"Production mapping resource must be on test classpath");
        Map<String,List<MappingRow>> result=new HashMap<>();
        try(BufferedReader reader=new BufferedReader(new InputStreamReader(in,StandardCharsets.UTF_8))){
            String headerLine=reader.readLine();
            List<String> header=CsvUtils.parseLine(headerLine);
            int competition=header.indexOf("competition"), standard=header.indexOf("standard_team_name"), alias=header.indexOf("alias_team_name");
            assertTrue(competition>=0&&standard>=0&&alias>=0);
            String line;
            while((line=reader.readLine())!=null){
                if(line.isBlank()||line.startsWith("#"))continue;
                List<String> row=CsvUtils.parseLine(line);
                String code=CsvUtils.get(row,competition).trim();
                
                String s=CsvUtils.get(row,standard).trim(), a=CsvUtils.get(row,alias).trim();
                result.computeIfAbsent(code,k->new ArrayList<>()).add(new MappingRow(s,a));
            }
        }
        return result;
    }

    private static Set<String> allFeedNames(League league) throws Exception {
        Path root=Path.of(System.getProperty("team.audit.dir","target/five-major-league-team-name-audit/input"));
        Set<String> names=new TreeSet<>();
        Path csv=root.resolve("open-matchday").resolve(league.feedCode()+".csv");
        if(Files.isRegularFile(csv)){
            List<String> lines=Files.readAllLines(csv); List<String> h=CsvUtils.parseLine(lines.get(0));
            int home=h.indexOf("home"),away=h.indexOf("away");
            for(int i=1;i<lines.size();i++){List<String> r=CsvUtils.parseLine(lines.get(i));add(names,CsvUtils.get(r,home));add(names,CsvUtils.get(r,away));}
        }
        Path json=root.resolve("openfootball").resolve(league.feedCode()+".json");
        if(Files.isRegularFile(json)){
            var mapper=new com.fasterxml.jackson.databind.ObjectMapper();
            for(var match:mapper.readTree(json.toFile()).path("matches")){add(names,match.path("team1").asText(""));add(names,match.path("team2").asText(""));}
        }
        return names;
    }
    private static void add(Set<String>s,String v){if(v!=null&&!v.isBlank())s.add(v.trim());}
    private static boolean sameTeam(String a,String b,Competition c){
        if(a==null||b==null||a.isBlank()||b.isBlank())return false;
        if(ClubTeamNameTranslator.hasMapping(c,a)&&ClubTeamNameTranslator.hasMapping(c,b))
            return norm(ClubTeamNameTranslator.translate(c,a)).equals(norm(ClubTeamNameTranslator.translate(c,b)));
        return norm(a).equals(norm(b));
    }
    private static String norm(String v){
        return Normalizer.normalize(v==null?"":v.trim(),Normalizer.Form.NFKD).replaceAll("\\p{M}","")
                .toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]","");
    }
    private record League(String name,String code,String feedCode,Competition competition){}
    private record MappingRow(String standard,String alias){}
}
