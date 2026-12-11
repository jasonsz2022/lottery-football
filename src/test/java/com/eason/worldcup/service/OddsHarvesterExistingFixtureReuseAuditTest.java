package com.eason.worldcup.service;

import com.eason.worldcup.integration.oddsharvester.OddsHarvesterJsonAdapter;
import com.eason.worldcup.model.Competition;
import com.eason.worldcup.model.MatchSchedule;
import com.eason.worldcup.util.ClubTeamNameTranslator;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class OddsHarvesterExistingFixtureReuseAuditTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void readsThePreservedTwentySevenMatchSampleAndUsesProductionTeamTranslator() throws Exception {
        String configured = System.getProperty("oddsharvester.input", "");
        assertFalse(configured.isBlank(), "the preserved OddsHarvester sample path must be supplied");
        Path source = Path.of(configured);
        assertTrue(Files.isRegularFile(source), "the preserved OddsHarvester sample must exist");

        List<OddsHarvesterJsonAdapter.MatchOdds> rows =
                new OddsHarvesterJsonAdapter(mapper).read(source);
        assertEquals(27, rows.size(), "the original, user-confirmed 27-match sample must be unchanged");

        OddsHarvesterJsonAdapter.MatchOdds hamburgerFixture = rows.stream()
                .filter(row -> row.homeTeam().equalsIgnoreCase("Hamburger SV"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Hamburger SV fixture is missing from preserved sample"));

        assertEquals("汉堡", ClubTeamNameTranslator.translate(
                Competition.BUNDESLIGA, hamburgerFixture.homeTeam()));
        assertEquals("沙尔克04", ClubTeamNameTranslator.translate(
                Competition.BUNDESLIGA, "Schalke 04"));

        // The source sample's raw away-name variant is deliberately recorded rather than
        // silently equated with the mapped "Schalke 04" alias.
        assertTrue(hamburgerFixture.awayTeam().equalsIgnoreCase("Schalke")
                        || hamburgerFixture.awayTeam().equalsIgnoreCase("Schalke 04"),
                "unexpected away-team variant in the preserved fixture: " + hamburgerFixture.awayTeam());
        String rawAwayTranslation = ClubTeamNameTranslator.translate(
                Competition.BUNDESLIGA, hamburgerFixture.awayTeam());
        System.out.printf(
                "SOURCE_FIXTURE home=%s -> %s; away=%s -> %s; explicitSchalke04 -> %s%n",
                hamburgerFixture.homeTeam(),
                ClubTeamNameTranslator.translate(Competition.BUNDESLIGA, hamburgerFixture.homeTeam()),
                hamburgerFixture.awayTeam(),
                rawAwayTranslation,
                ClubTeamNameTranslator.translate(Competition.BUNDESLIGA, "Schalke 04"));
    }

    @Test
    void dataRepositoryDeduplicationPreservesTheExistingFixtureMatchId() {
        DataRepository repository = new DataRepository(null, null, null, null, null, null);

        MatchSchedule oddsHarvesterEquivalent = scheduled(
                "ODDSHARVESTER-EVENT-ONLY",
                "Hamburger SV",
                "Schalke 04");
        MatchSchedule existingApplicationFixture = scheduled(
                "FOTMOB-BUNDESLIGA-EXISTING-12345",
                "汉堡",
                "沙尔克04");
        existingApplicationFixture.setSportteryMatchId("20261212-001");

        List<MatchSchedule> deduplicated = repository.deduplicateSchedulesByFixture(
                new ArrayList<>(List.of(oddsHarvesterEquivalent, existingApplicationFixture)));

        assertEquals(1, deduplicated.size(),
                "production DataRepository should collapse the equivalent normalized fixture");
        assertEquals("FOTMOB-BUNDESLIGA-EXISTING-12345", deduplicated.get(0).getMatchId(),
                "the existing application's fixture ID must be retained");
        assertEquals("汉堡", deduplicated.get(0).getHomeTeamCn());
        assertEquals("沙尔克04", deduplicated.get(0).getAwayTeamCn());
    }

    private MatchSchedule scheduled(String matchId, String home, String away) {
        MatchSchedule schedule = new MatchSchedule();
        schedule.setMatchId(matchId);
        schedule.setCompetition(Competition.BUNDESLIGA);
        schedule.setGroupName("德甲");
        schedule.setMatchDate(LocalDate.of(2026, 12, 12));
        schedule.setKickoffTime(LocalTime.of(3, 30));
        schedule.setHomeTeamCn(home);
        schedule.setAwayTeamCn(away);
        schedule.setHomeTeamEn(home);
        schedule.setAwayTeamEn(away);
        schedule.setStatus("SCHEDULED");
        return schedule;
    }
}
