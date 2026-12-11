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
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class TranslationAssistedOddsMatcherPrototypeAuditTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String QUOTE = "{\"bookmaker\":\"PrototypeAudit\",\"home\":\"2.1\",\"draw\":\"3.2\",\"away\":\"3.4\"}";
    private static final Duration TOLERANCE = Duration.ofMinutes(90);
    private static final ZoneId APP_ZONE = ZoneId.of("Asia/Shanghai");
    private static final List<League> LEAGUES = List.of(
            new League("Premier League", "eng", Competition.PREMIER_LEAGUE),
            new League("La Liga", "esp", Competition.LA_LIGA),
            new League("Bundesliga", "ger", Competition.BUNDESLIGA),
            new League("Serie A", "ita", Competition.SERIE_A),
            new League("Ligue 1", "fra", Competition.LIGUE_1));

    @Test
    void translationPrototypeRecoversCrossFeedAliasesAndPreservesSafetyConstraints() throws Exception {
        Path root = Path.of(System.getProperty("team.audit.dir", "target/five-major-league-team-name-audit/input"));
        List<Map<String,Object>> leagueReports = new ArrayList<>();
        int totalRows=0, totalAliases=0, totalRecovered=0, totalUnmapped=0;
        for (League league : LEAGUES) {
            Path csv=root.resolve("open-matchday").resolve(league.code()+".csv");
            Path json=root.resolve("openfootball").resolve(league.code()+".json");
            Map<String,List<String>> aliases=new HashMap<>();
            for (JsonNode match : MAPPER.readTree(json.toFile()).path("matches")) {
                addAlias(league.competition(),match.path("team1").asText(""),aliases);
                addAlias(league.competition(),match.path("team2").asText(""),aliases);
            }
            for (Fixture row : readFixtures(csv)) {
                addAlias(league.competition(),row.home(),aliases);
                addAlias(league.competition(),row.away(),aliases);
            }
            int rows=0, variants=0, recovered=0, unmapped=0;
            for (Fixture row : readFixtures(csv)) {
                rows++;
                String altHome=alternate(league.competition(),row.home(),aliases);
                String altAway=alternate(league.competition(),row.away(),aliases);
                if (norm(altHome).equals(norm(row.home())) && norm(altAway).equals(norm(row.away()))) continue;
                variants++;
                boolean mappingAvailable=ClubTeamNameTranslator.hasMapping(league.competition(),row.home())
                        && ClubTeamNameTranslator.hasMapping(league.competition(),altHome)
                        && ClubTeamNameTranslator.hasMapping(league.competition(),row.away())
                        && ClubTeamNameTranslator.hasMapping(league.competition(),altAway);
                if (!mappingAvailable) unmapped++;
                MatchOdds source=source(row,league.name(),row.home(),row.away());
                MatchSchedule target=schedule(league.competition(),altHome,altAway,row.date(),row.time());
                if (prototypeSameFixture(source,target)) recovered++;
            }
            Map<String,Object> report=new LinkedHashMap<>();
            report.put("league",league.name()); report.put("sourceFixtureRows",rows);
            report.put("aliasVariants",variants); report.put("prototypeRecovered",recovered);
            report.put("casesWithIncompleteMappingCoverage",unmapped);
            leagueReports.add(report);
            totalRows+=rows; totalAliases+=variants; totalRecovered+=recovered; totalUnmapped+=unmapped;
        }

        Map<String,Object> report=new LinkedHashMap<>();
        report.put("audit","translation-assisted-matcher-test-only-prototype");
        report.put("sourceSeason","2026/27");
        report.put("classification","Prototype is test-only and mirrors PR #3 competition, strict home/away order and 90-minute kickoff checks; it does not alter production matcher or import odds.");
        report.put("canonicalizationRule","Use translated names only when both compared names have explicit mappings for the same competition; otherwise require normalized raw-name equality. Never fuzzy-match.");
        report.put("fixtureRows",totalRows); report.put("aliasVariantCases",totalAliases);
        report.put("recoveredAliasCases",totalRecovered); report.put("casesWithIncompleteMappingCoverage",totalUnmapped);
        report.put("leagues",leagueReports);
        Path out=Path.of(System.getProperty("team.prototype.audit.report","target/five-major-league-team-name-audit/translation-prototype-report.json"));
        Files.createDirectories(out.getParent()); MAPPER.writerWithDefaultPrettyPrinter().writeValue(out.toFile(),report);
        System.out.println("TRANSLATION_PROTOTYPE_REPORT="+out.toAbsolutePath());

        assertEquals(5,leagueReports.size());
        assertTrue(totalRows>0 && totalAliases>0);
        assertTrue(totalRecovered>0,"Prototype must recover at least one cross-source alias");
        assertTrue(totalRecovered<=totalAliases);
    }

    @Test
    void prototypePreservesOrderCompetitionNinetyMinuteBoundaryAndAmbiguity() {
        Fixture f=new Fixture("2026-12-12","03:30","Hamburger SV","Schalke 04");
        MatchOdds source=source(f,"Bundesliga",f.home(),f.away());
        assertTrue(prototypeSameFixture(source,schedule(Competition.BUNDESLIGA,f.home(),f.away(),f.date(),f.time())));
        assertFalse(prototypeSameFixture(source,schedule(Competition.BUNDESLIGA,f.away(),f.home(),f.date(),f.time())));
        assertFalse(prototypeSameFixture(source,schedule(Competition.PREMIER_LEAGUE,f.home(),f.away(),f.date(),f.time())));
        assertTrue(prototypeSameFixture(source,schedule(Competition.BUNDESLIGA,f.home(),f.away(),"2026-12-12","05:00")));
        assertFalse(prototypeSameFixture(source,schedule(Competition.BUNDESLIGA,f.home(),f.away(),"2026-12-12","05:01")));
        List<MatchSchedule> candidates=List.of(
                schedule(Competition.BUNDESLIGA,f.home(),f.away(),f.date(),f.time()),
                schedule(Competition.BUNDESLIGA,f.home(),f.away(),f.date(),f.time()));
        assertEquals(2,candidates.stream().filter(c->prototypeSameFixture(source,c)).count(),
                "Ambiguous matches remain ambiguous; caller must reject candidate count other than one");
    }

    @Test
    void countryQualifiedLeagueNamesAreNotSilentlyAcceptedAsTheWrongMajorLeague() {
        Fixture f=new Fixture("2026-12-12","03:30","Hamburger SV","Schalke 04");
        MatchSchedule target=schedule(Competition.BUNDESLIGA,f.home(),f.away(),f.date(),f.time());
        assertFalse(prototypeSameFixture(source(f,"Austria Bundesliga",f.home(),f.away()),target));
        assertFalse(prototypeSameFixture(source(f,"Algeria Ligue 1",f.home(),f.away()),schedule(
                Competition.LIGUE_1,f.home(),f.away(),f.date(),f.time())));
        assertFalse(prototypeSameFixture(source(f,"Bahrain Premier League",f.home(),f.away()),schedule(
                Competition.PREMIER_LEAGUE,f.home(),f.away(),f.date(),f.time())));
        // A generic "Bundesliga" carries no country evidence and remains intrinsically ambiguous.
        assertTrue(prototypeSameFixture(source(f,"Bundesliga",f.home(),f.away()),target));
    }

    private static boolean prototypeSameFixture(MatchOdds source, MatchSchedule fixture) {
        if (source==null || fixture==null || fixture.getCompetition()==null || fixture.getMatchDate()==null || fixture.getKickoffTime()==null) return false;
        if (!competitionMatches(source.league(),fixture.getCompetition())) return false;
        if (!sameTeam(source.homeTeam(),first(fixture.getHomeTeamEn(),fixture.getHomeTeamCn()),fixture.getCompetition())) return false;
        if (!sameTeam(source.awayTeam(),first(fixture.getAwayTeamEn(),fixture.getAwayTeamCn()),fixture.getCompetition())) return false;
        LocalDateTime sourceTime=parseKickoff(source.kickoff());
        if (sourceTime==null) return false;
        LocalDateTime local=LocalDateTime.of(fixture.getMatchDate(),fixture.getKickoffTime());
        return Duration.between(local,sourceTime).abs().compareTo(TOLERANCE)<=0;
    }

    private static boolean sameTeam(String a,String b,Competition c) {
        if (norm(a).isBlank() || norm(b).isBlank()) return false;
        if (ClubTeamNameTranslator.hasMapping(c,a) && ClubTeamNameTranslator.hasMapping(c,b)) {
            return norm(ClubTeamNameTranslator.translate(c,a)).equals(norm(ClubTeamNameTranslator.translate(c,b)));
        }
        return norm(a).equals(norm(b));
    }

    private static boolean competitionMatches(String league,Competition c) {
        String n=norm(league);
        Set<String> names=switch(c) {
            case PREMIER_LEAGUE -> Set.of("premierleague","englishpremierleague","epl");
            case LA_LIGA -> Set.of("laliga","spanishlaliga","primera");
            case BUNDESLIGA -> Set.of("bundesliga","germanbundesliga");
            case SERIE_A -> Set.of("seriea","italianseriea");
            case LIGUE_1 -> Set.of("ligue1","frenchligue1");
            default -> Set.of(norm(c.name()),norm(c.getDisplayName()));
        };
        return names.contains(n) || n.equals(norm(c.name())) || n.equals(norm(c.getDisplayName()));
    }

    private static LocalDateTime parseKickoff(String v) {
        try { return OffsetDateTime.parse(v).atZoneSameInstant(APP_ZONE).toLocalDateTime(); }
        catch(Exception ignored) { try { return LocalDateTime.parse(v,DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")); } catch(Exception ignoredAgain) { return null; } }
    }
    private static void addAlias(Competition c,String name,Map<String,List<String>> m) {
        if(name!=null&&!name.isBlank()) m.computeIfAbsent(norm(ClubTeamNameTranslator.translate(c,name)),k->new ArrayList<>()).add(name.trim());
    }
    private static String alternate(Competition c,String name,Map<String,List<String>> m) {
        String key=norm(ClubTeamNameTranslator.translate(c,name));
        return m.getOrDefault(key,List.of()).stream().filter(x->!norm(x).equals(norm(name))).findFirst().orElse(name);
    }
    private static List<Fixture> readFixtures(Path p)throws Exception {
        List<String> lines=Files.readAllLines(p); List<String> h=CsvUtils.parseLine(lines.get(0));
        int d=h.indexOf("date"),t=h.indexOf("time"),home=h.indexOf("home"),away=h.indexOf("away");
        List<Fixture> out=new ArrayList<>();
        for(int i=1;i<lines.size();i++){List<String> r=CsvUtils.parseLine(lines.get(i));String ds=CsvUtils.get(r,d).trim(),ts=CsvUtils.get(r,t).trim(),hs=CsvUtils.get(r,home).trim(),as=CsvUtils.get(r,away).trim();if(!ds.isBlank()&&!ts.isBlank()&&!hs.isBlank()&&!as.isBlank())out.add(new Fixture(ds,ts,hs,as));}
        return out;
    }
    private static MatchOdds source(Fixture f,String league,String h,String a) {
        return new MatchOdds("https://prototype.invalid/event","prototype",h,a,f.date()+" "+f.time()+":00",league,"2026-12-12T00:00:00Z",
                List.of(new BookmakerOdds("PrototypeAudit","2.1","3.2","3.4","[]",QUOTE)), "{\"audit\":true}");
    }
    private static MatchSchedule schedule(Competition c,String h,String a,String d,String t) {
        MatchSchedule s=new MatchSchedule();s.setCompetition(c);s.setMatchId("SYNTHETIC");s.setMatchDate(LocalDate.parse(d));s.setKickoffTime(LocalTime.parse(t));s.setHomeTeamEn(h);s.setAwayTeamEn(a);s.setHomeTeamCn(h);s.setAwayTeamCn(a);return s;
    }
    private static String first(String a,String b){return a==null||a.isBlank()?(b==null?"":b):a;}
    private static String norm(String v){return Normalizer.normalize(v==null?"":v.trim(),Normalizer.Form.NFD).replaceAll("\\p{M}","").toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]","");}
    private record Fixture(String date,String time,String home,String away){}
    private record League(String name,String code,Competition competition){}
}
