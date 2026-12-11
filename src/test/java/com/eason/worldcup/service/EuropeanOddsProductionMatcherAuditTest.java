package com.eason.worldcup.service;

import com.eason.worldcup.integration.oddsharvester.OddsHarvesterJsonAdapter.BookmakerOdds;
import com.eason.worldcup.integration.oddsharvester.OddsHarvesterJsonAdapter.MatchOdds;
import com.eason.worldcup.model.Competition;
import com.eason.worldcup.model.MatchSchedule;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class EuropeanOddsProductionMatcherAuditTest {

    private static final String QUOTE = "{\"bookmaker\":\"AuditBook\",\"home\":\"2.1\",\"draw\":\"3.2\",\"away\":\"3.4\"}";

    @Test
    void exactProductionFixtureMatchImportsQuoteUnderTheExistingMatchId() {
        EuropeanBookmakerOddsRepository repository = new EuropeanBookmakerOddsRepository();
        var summary = repository.replace(List.of(source("Hamburger SV", "Schalke 04",
                "2026-12-12 03:30:00", "Bundesliga")), List.of(schedule(
                "FOTMOB-EXISTING-001", Competition.BUNDESLIGA, "Hamburger SV", "Schalke 04",
                LocalDate.of(2026, 12, 12), LocalTime.of(3, 30))));

        assertEquals(1, summary.matchedFixtures());
        assertEquals(1, summary.importedQuotes());
        assertEquals("FOTMOB-EXISTING-001",
                repository.findByMatchId("FOTMOB-EXISTING-001").get(0).matchId());
    }

    @Test
    void sourceSchalkeVariantDoesNotMatchExistingSchalke04DespiteProductionTranslatorCoverage() {
        EuropeanBookmakerOddsRepository repository = new EuropeanBookmakerOddsRepository();
        var summary = repository.replace(List.of(source("Hamburger SV", "Schalke",
                "2026-12-12 03:30:00", "Bundesliga")), List.of(schedule(
                "FOTMOB-EXISTING-001", Competition.BUNDESLIGA, "Hamburger SV", "Schalke 04",
                LocalDate.of(2026, 12, 12), LocalTime.of(3, 30))));

        assertEquals(0, summary.matchedFixtures());
        assertEquals("NO_UNIQUE_FIXTURE_MATCH", repository.getUnmatchedFixtures().get(0).reason());
    }

    @Test
    void similarButDifferentTeamAndReversedHomeAwayAreRejected() {
        EuropeanBookmakerOddsRepository similarRepository = new EuropeanBookmakerOddsRepository();
        var similar = similarRepository.replace(List.of(source("Manchester City", "Arsenal",
                "2026-12-12 20:00:00", "Premier League")), List.of(schedule(
                "CITY-U21", Competition.PREMIER_LEAGUE, "Manchester City U21", "Arsenal",
                LocalDate.of(2026, 12, 12), LocalTime.of(20, 0))));
        assertEquals(0, similar.matchedFixtures());

        EuropeanBookmakerOddsRepository reversedRepository = new EuropeanBookmakerOddsRepository();
        var reversed = reversedRepository.replace(List.of(source("Schalke 04", "Hamburger SV",
                "2026-12-12 03:30:00", "Bundesliga")), List.of(schedule(
                "FOTMOB-EXISTING-001", Competition.BUNDESLIGA, "Hamburger SV", "Schalke 04",
                LocalDate.of(2026, 12, 12), LocalTime.of(3, 30))));
        assertEquals(0, reversed.matchedFixtures());
    }

    @Test
    void multipleExactCandidatesAreRejectedAsAmbiguousWithoutChoosingAnId() {
        EuropeanBookmakerOddsRepository repository = new EuropeanBookmakerOddsRepository();
        var summary = repository.replace(List.of(source("Hamburger SV", "Schalke 04",
                "2026-12-12 03:30:00", "Bundesliga")), List.of(
                schedule("CANDIDATE-A", Competition.BUNDESLIGA, "Hamburger SV", "Schalke 04",
                        LocalDate.of(2026, 12, 12), LocalTime.of(3, 30)),
                schedule("CANDIDATE-B", Competition.BUNDESLIGA, "Hamburger SV", "Schalke 04",
                        LocalDate.of(2026, 12, 12), LocalTime.of(4, 0))));

        assertEquals(0, summary.matchedFixtures());
        assertEquals(1, summary.ambiguousFixtures());
        assertEquals("AMBIGUOUS_FIXTURE_MATCH", repository.getUnmatchedFixtures().get(0).reason());
        assertTrue(repository.findByMatchId("CANDIDATE-A").isEmpty());
        assertTrue(repository.findByMatchId("CANDIDATE-B").isEmpty());
    }

    @Test
    void productionNinetyMinuteToleranceIsInclusiveAndRejectsNinetyOneMinutes() {
        assertEquals(1, importAt("2026-12-12 05:00:00").matchedFixtures());
        assertEquals(0, importAt("2026-12-12 05:01:00").matchedFixtures());
    }

    @Test
    void timezoneLessKickoffIsCurrentlyAcceptedAsApplicationLocalTime() {
        // Diagnostic assertion records current behavior; it is not a safety endorsement.
        assertEquals(1, importAt("2026-12-12 03:30:00").matchedFixtures());
    }

    private static EuropeanBookmakerOddsRepository.ImportSummary importAt(String kickoff) {
        EuropeanBookmakerOddsRepository repository = new EuropeanBookmakerOddsRepository();
        return repository.replace(List.of(source("Hamburger SV", "Schalke 04",
                kickoff, "Bundesliga")), List.of(schedule(
                "FOTMOB-EXISTING-001", Competition.BUNDESLIGA, "Hamburger SV", "Schalke 04",
                LocalDate.of(2026, 12, 12), LocalTime.of(3, 30))));
    }

    private static MatchOdds source(String home, String away, String kickoff, String league) {
        return new MatchOdds("https://source.invalid/event/1", "audit-event-1",
                home, away, kickoff, league, "2026-12-11T00:00:00Z",
                List.of(new BookmakerOdds("AuditBook", "2.1", "3.2", "3.4", "[]", QUOTE)),
                "{\"audit\":true}");
    }

    private static MatchSchedule schedule(String id, Competition competition, String home, String away,
                                          LocalDate date, LocalTime time) {
        MatchSchedule fixture = new MatchSchedule();
        fixture.setMatchId(id);
        fixture.setCompetition(competition);
        fixture.setMatchDate(date);
        fixture.setKickoffTime(time);
        fixture.setHomeTeamEn(home);
        fixture.setAwayTeamEn(away);
        fixture.setHomeTeamCn(home);
        fixture.setAwayTeamCn(away);
        return fixture;
    }
}
