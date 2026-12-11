package com.eason.worldcup.service;

import com.eason.worldcup.integration.oddsharvester.OddsHarvesterJsonAdapter;
import com.eason.worldcup.model.Competition;
import com.eason.worldcup.model.MatchSchedule;
import com.eason.worldcup.model.SportteryOdds;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class EuropeanBookmakerOddsRepositoryTest {
    private final OddsHarvesterJsonAdapter adapter =
            new OddsHarvesterJsonAdapter(new com.fasterxml.jackson.databind.ObjectMapper());
    private final EuropeanBookmakerOddsRepository repository = new EuropeanBookmakerOddsRepository();

    @Test
    void importsQuotesOnlyForOneUniquelyMatchedFixtureAndPreservesSportteryIsolation() throws Exception {
        MatchSchedule fixture = fixture("fixture-1");
        fixture.setSportteryMatchId("sporttery-123");
        fixture.setSportteryNormalOdds(new SportteryOdds(2.0, 3.0, 4.0, "test"));
        var source = parse("""
                [{
                  "event_id":"event-1","match_date":"2026-12-12 07:00:00 UTC",
                  "league_name":"Premier League","home_team":"Home FC","away_team":"Away FC",
                  "scraped_at_utc":"2026-12-11T08:00:00Z",
                  "1x2_market":[{"bookmaker_name":"Book A","1":"2.10","X":"3.20","2":"3.60",
                    "provider_extra":"keep-me"}]
                }]
                """);
        var summary = repository.replace(source, List.of(fixture));
        assertEquals(1, summary.matchedFixtures());
        assertEquals(1, summary.importedQuotes());
        var quote = repository.findByMatchId("fixture-1").get(0);
        assertEquals("event-1", quote.sourceEventId());
        assertEquals("2.10", quote.homeOdds());
        assertEquals("3.20", quote.drawOdds());
        assertEquals("3.60", quote.awayOdds());
        assertTrue(quote.rawBookmakerJson().contains("provider_extra"));
        assertTrue(quote.rawMatchJson().contains("scraped_at_utc"));
        assertEquals("sporttery-123", fixture.getSportteryMatchId());
        assertEquals(2.0, fixture.getSportteryNormalOdds().getWin());
    }

    @Test
    void refusesCrossCompetitionSameTeamAndKickoffCollision() throws Exception {
        var source = parse("""
                [{"event_id":"event-league","match_date":"2026-12-12 07:00:00 UTC",
                  "league_name":"Premier League","home_team":"Home FC","away_team":"Away FC",
                  "1x2_market":[{"bookmaker_name":"Book A","1":"2.1","X":"3.2","2":"3.6"}]}]
                """);
        MatchSchedule premier = fixture("premier");
        MatchSchedule laLiga = fixture("laliga");
        laLiga.setCompetition(Competition.LA_LIGA);
        var summary = repository.replace(source, List.of(premier, laLiga));
        assertEquals(1, summary.matchedFixtures());
        assertEquals(0, summary.unmatchedFixtures());
        assertEquals(1, repository.findByMatchId("premier").size());
        assertTrue(repository.findByMatchId("laliga").isEmpty());
    }

    @Test
    void rejectsAmbiguousSameCompetitionFixturesInsteadOfGuessing() throws Exception {
        var source = parse("""
                [{"event_id":"event-2","match_date":"2026-12-12 07:00:00 UTC",
                  "league_name":"Premier League","home_team":"Home FC","away_team":"Away FC","1x2_market":[]}]
                """);
        var summary = repository.replace(source, List.of(fixture("fixture-1"), fixture("fixture-2")));
        assertEquals(0, summary.matchedFixtures());
        assertEquals(1, summary.unmatchedFixtures());
        assertEquals("AMBIGUOUS_FIXTURE_MATCH", repository.getUnmatchedFixtures().get(0).reason());
        assertTrue(repository.findByMatchId("fixture-1").isEmpty());
    }

    @Test
    void deduplicatesRepeatedSourceEventsAndBookmakerQuotes() throws Exception {
        var source = parse("""
                [
                  {"event_id":"event-dup","match_date":"2026-12-12 07:00:00 UTC",
                   "league_name":"Premier League","home_team":"Home FC","away_team":"Away FC",
                   "1x2_market":[
                     {"bookmaker_name":"Book A","1":"2.10","X":"3.20","2":"3.60"},
                     {"bookmaker_name":"Book A","1":"2.11","X":"3.21","2":"3.61"},
                     {"bookmaker_name":"Book B","1":"2.20","X":"3.30","2":"3.70"}]},
                  {"event_id":"event-dup","match_date":"2026-12-12 07:00:00 UTC",
                   "league_name":"Premier League","home_team":"Home FC","away_team":"Away FC",
                   "1x2_market":[{"bookmaker_name":"Book C","1":"2.30","X":"3.40","2":"3.80"}]}
                ]
                """);
        var summary = repository.replace(source, List.of(fixture("fixture-1")));
        assertEquals(1, summary.matchedFixtures());
        assertEquals(2, summary.importedQuotes());
        assertEquals(1, summary.duplicateFixtures());
        assertEquals(1, summary.duplicateQuotes());
        assertEquals(List.of("Book A", "Book B"),
                repository.findByMatchId("fixture-1").stream().map(q -> q.bookmaker()).toList());
    }

    @Test
    void emptyOrInvalidReplacementDoesNotErasePreviouslyPublishedSnapshot() throws Exception {
        repository.replace(parse("""
                [{"event_id":"event-1","match_date":"2026-12-12 07:00:00 UTC",
                  "league_name":"Premier League","home_team":"Home FC","away_team":"Away FC",
                  "1x2_market":[{"bookmaker_name":"Book A","1":"2.10","X":"3.20","2":"3.60"}]}]
                """), List.of(fixture("fixture-1")));
        var before = repository.findByMatchId("fixture-1");
        assertThrows(IllegalArgumentException.class, () -> repository.replace(List.of(), List.of(fixture("fixture-1"))));
        var zeroQuoteSummary = repository.replace(parse("""
                [{"event_id":"event-2","match_date":"2026-12-12 07:00:00 UTC",
                  "league_name":"Premier League","home_team":"Home FC","away_team":"Away FC","1x2_market":[]}]
                """), List.of(fixture("fixture-1")));
        assertEquals(0, zeroQuoteSummary.importedQuotes());
        assertEquals(before, repository.findByMatchId("fixture-1"));
    }

    @Test
    void readsAndImportsActualWorkflowOutputWhenProvided() throws Exception {
        String input = System.getProperty("oddsharvester.input", "");
        if (input.isBlank()) return;
        Path path = Path.of(input);
        assertTrue(Files.isRegularFile(path), "live OddsHarvester output file must exist");
        List<OddsHarvesterJsonAdapter.MatchOdds> matches = adapter.read(path);
        assertFalse(matches.isEmpty(), "live OddsHarvester output must contain candidate matches");
        List<MatchSchedule> fixtures = new ArrayList<>();
        for (var match : matches) {
            Competition competition = competitionFor(match.league());
            LocalDateTime kickoff = parseKickoff(match.kickoff());
            if (competition == null || kickoff == null || match.homeTeam().isBlank() || match.awayTeam().isBlank()) {
                continue;
            }
            MatchSchedule fixture = new MatchSchedule();
            fixture.setMatchId("LIVE-" + fixtures.size());
            fixture.setCompetition(competition);
            fixture.setMatchDate(kickoff.toLocalDate());
            fixture.setKickoffTime(kickoff.toLocalTime());
            fixture.setHomeTeamEn(match.homeTeam());
            fixture.setAwayTeamEn(match.awayTeam());
            fixtures.add(fixture);
        }
        assertFalse(fixtures.isEmpty(), "at least one live fixture must have a supported league and kickoff");
        var summary = repository.replace(matches, fixtures);
        assertTrue(summary.matchedFixtures() > 0, "real source matches must pass repository association");
        assertTrue(summary.importedQuotes() > 0, "real bookmaker quotes must reach repository");
        int storedQuotes = fixtures.stream()\n                .mapToInt(fixture -> repository.findByMatchId(fixture.getMatchId()).size())\n                .sum();\n        assertEquals(summary.importedQuotes(), storedQuotes,\n                "every reported imported quote must be retrievable from the repository");
    }

    private Competition competitionFor(String league) {
        String value = league == null ? "" : league.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        return switch (value) {
            case "premierleague", "englishpremierleague" -> Competition.PREMIER_LEAGUE;
            case "laliga", "spanishlaliga" -> Competition.LA_LIGA;
            case "seriea", "italianseriea" -> Competition.SERIE_A;
            case "bundesliga", "germanbundesliga" -> Competition.BUNDESLIGA;
            case "ligue1", "frenchligue1" -> Competition.LIGUE_1;
            case "primeiraliga", "portugueseliga", "ligaportugal" -> Competition.PRIMEIRA_LIGA;
            case "eredivisie", "dutcheredivisie" -> Competition.EREDIVISIE;
            case "championsleague", "uefachampionsleague" -> Competition.CHAMPIONS_LEAGUE;
            case "europaleague", "uefaeuropaleague" -> Competition.EUROPA_LEAGUE;
            case "allsvenskan" -> Competition.SWEDISH_ALLSVENSKAN;
            case "veikkausliiga" -> Competition.FINNISH_VEIKKAUSLIIGA;
            case "kleague1" -> Competition.K_LEAGUE_1;
            default -> null;
        };
    }

    private LocalDateTime parseKickoff(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            String normalized = value.endsWith(" UTC")
                    ? value.substring(0, value.length() - 4).replace(" ", "T") + "Z" : value;
            return OffsetDateTime.parse(normalized).atZoneSameInstant(ZoneId.of("Asia/Shanghai")).toLocalDateTime();
        } catch (RuntimeException ex) {
            try {
                return LocalDateTime.parse(value, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
            } catch (RuntimeException ignored) {
                return null;
            }
        }
    }

    private List<OddsHarvesterJsonAdapter.MatchOdds> parse(String json) throws Exception {
        return adapter.parse(new com.fasterxml.jackson.databind.ObjectMapper().readTree(json));
    }

    private MatchSchedule fixture(String id) {
        MatchSchedule fixture = new MatchSchedule();
        fixture.setMatchId(id);
        fixture.setCompetition(Competition.PREMIER_LEAGUE);
        fixture.setMatchDate(LocalDate.of(2026, 12, 12));
        fixture.setKickoffTime(LocalTime.of(15, 0));
        fixture.setHomeTeamEn("Home FC");
        fixture.setAwayTeamEn("Away FC");
        return fixture;
    }
}
