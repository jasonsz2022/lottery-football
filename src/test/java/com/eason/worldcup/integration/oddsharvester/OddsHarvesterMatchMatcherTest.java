package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsMatch;
import com.eason.worldcup.model.Competition;
import com.eason.worldcup.model.MatchSchedule;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class OddsHarvesterMatchMatcherTest {
    private final OddsHarvesterMatchMatcher matcher = new OddsHarvesterMatchMatcher(ZoneId.of("UTC"));

    @Test
    void matchesFixtureToApplicationIdWithoutReusingSourceId() {
        EuropeanOddsMatch source = source("lMp9YMye", "2026-01-04 17:30:00 UTC",
                "Manchester City", "Chelsea");
        MatchSchedule schedule = schedule("APP-2026-001", "2026-01-04",
                "Manchester City", "Chelsea");

        var result = matcher.match(source, List.of(schedule));

        assertEquals(OddsHarvesterMatchMatcher.Status.MATCHED, result.status());
        assertEquals("APP-2026-001", result.applicationMatchId());
        assertNotEquals(source.sourceMatchId(), result.applicationMatchId());
    }


    @Test
    void defaultsToShanghaiScheduleZoneWhenNormalizingUtcKickoffAcrossLocalDateBoundary() {
        var defaultMatcher = new OddsHarvesterMatchMatcher();
        MatchSchedule schedule = schedule("APP-DEFAULT-SH", "2026-01-05",
                "Manchester City", "Chelsea");
        schedule.setKickoffTime(java.time.LocalTime.of(1, 30));

        var result = defaultMatcher.match(source("src-default-sh", "2026-01-04T17:30:00Z",
                "Manchester City", "Chelsea"), List.of(schedule));

        assertEquals(OddsHarvesterMatchMatcher.Status.MATCHED, result.status());
        assertEquals("APP-DEFAULT-SH", result.applicationMatchId());
    }

    @Test
    void matchesEquivalentOffsetKickoffsInConfiguredScheduleZone() {
        var configuredMatcher = new OddsHarvesterMatchMatcher(ZoneId.of("Asia/Shanghai"));
        MatchSchedule schedule = schedule("APP-OFFSET", "2026-01-05",
                "Manchester City", "Chelsea");
        schedule.setKickoffTime(java.time.LocalTime.of(1, 30));

        var offsetResult = configuredMatcher.match(source("src-offset",
                "2026-01-04T18:30:00+01:00", "Manchester City", "Chelsea"), List.of(schedule));
        var utcResult = configuredMatcher.match(source("src-utc",
                "2026-01-04T17:30:00Z", "Manchester City", "Chelsea"), List.of(schedule));

        assertEquals(OddsHarvesterMatchMatcher.Status.MATCHED, offsetResult.status());
        assertEquals(OddsHarvesterMatchMatcher.Status.MATCHED, utcResult.status());
        assertEquals(offsetResult.applicationMatchId(), utcResult.applicationMatchId());
    }

    @Test
    void normalizesOffsetKickoffAcrossScheduleLocalDateBoundary() {
        var configuredMatcher = new OddsHarvesterMatchMatcher(ZoneId.of("Asia/Shanghai"));
        MatchSchedule schedule = schedule("APP-LOCAL-DAY", "2026-01-05",
                "Manchester City", "Chelsea");
        schedule.setKickoffTime(java.time.LocalTime.of(0, 30));

        var result = configuredMatcher.match(source("src-offset-day", "2026-01-04T16:30:00Z",
                "Manchester City", "Chelsea"), List.of(schedule));

        assertEquals(OddsHarvesterMatchMatcher.Status.MATCHED, result.status());
        assertEquals("APP-LOCAL-DAY", result.applicationMatchId());
    }

    @Test
    void indexedScheduleLookupPreservesExactMatchAndAmbiguityResults() {
        MatchSchedule first = schedule("APP-INDEX-1", "2026-01-04",
                "Manchester City", "Chelsea");
        MatchSchedule second = schedule("APP-INDEX-2", "2026-01-04",
                "Manchester City", "Chelsea");
        MatchSchedule otherDate = schedule("APP-OTHER-DATE", "2026-01-05",
                "Manchester City", "Chelsea");
        List<MatchSchedule> schedules = List.of(first, second, otherDate);
        var source = source("src-index", "2026-01-04 17:30:00 UTC",
                "Manchester City", "Chelsea");

        var direct = matcher.match(source, schedules);
        var indexed = matcher.match(source, matcher.indexSchedules(schedules));

        assertEquals(direct, indexed);
        assertEquals(OddsHarvesterMatchMatcher.Status.AMBIGUOUS, indexed.status());
        assertEquals(List.of("APP-INDEX-1", "APP-INDEX-2"), indexed.candidateMatchIds());
    }

    @Test
    void doesNotMatchReversedHomeAwayTeams() {
        var result = matcher.match(source("src", "2026-01-04 17:30:00 UTC",
                "Manchester City", "Chelsea"),
                List.of(schedule("APP-1", "2026-01-04", "Chelsea", "Manchester City")));
        assertEquals(OddsHarvesterMatchMatcher.Status.NO_MATCH, result.status());
    }

    @Test
    void doesNotMatchDifferentDate() {
        var result = matcher.match(source("src", "2026-01-04 17:30:00 UTC",
                "Manchester City", "Chelsea"),
                List.of(schedule("APP-1", "2026-01-05", "Manchester City", "Chelsea")));
        assertEquals(OddsHarvesterMatchMatcher.Status.NO_MATCH, result.status());
    }

    @Test
    void reportsAmbiguousWhenMoreThanOneScheduleMatches() {
        var result = matcher.match(source("src", "2026-01-04 17:30:00 UTC",
                "Manchester City", "Chelsea"),
                List.of(schedule("APP-1", "2026-01-04", "Manchester City", "Chelsea"),
                        schedule("APP-2", "2026-01-04", "Manchester City", "Chelsea")));
        assertEquals(OddsHarvesterMatchMatcher.Status.AMBIGUOUS, result.status());
        assertNull(result.applicationMatchId());
        assertEquals(2, result.candidateMatchIds().size());
    }

    @Test
    void treatsExactScheduleWithoutApplicationIdAsAmbiguousAlongsideValidCandidate() {
        MatchSchedule identified = schedule("APP-IDENTIFIED", "2026-01-04",
                "Manchester City", "Chelsea");
        MatchSchedule missingId = schedule(null, "2026-01-04",
                "Manchester City", "Chelsea");

        var result = matcher.match(source("src-missing-id-candidate", "2026-01-04 17:30:00 UTC",
                "Manchester City", "Chelsea"), List.of(identified, missingId));

        assertEquals(OddsHarvesterMatchMatcher.Status.AMBIGUOUS, result.status());
        assertNull(result.applicationMatchId());
        assertEquals(List.of("APP-IDENTIFIED"), result.candidateMatchIds());
        assertEquals("MULTIPLE_SCHEDULES_MATCH_EXACT_DATE_AND_TEAMS", result.reason());
    }

    @Test
    void doesNotMatchUniqueExactScheduleWhenApplicationIdIsMissing() {
        MatchSchedule missingId = schedule(" ", "2026-01-04",
                "Manchester City", "Chelsea");

        var result = matcher.match(source("src-only-missing-id", "2026-01-04 17:30:00 UTC",
                "Manchester City", "Chelsea"), List.of(missingId));

        assertEquals(OddsHarvesterMatchMatcher.Status.NO_MATCH, result.status());
        assertNull(result.applicationMatchId());
        assertTrue(result.candidateMatchIds().isEmpty());
        assertEquals("EXACT_SCHEDULE_MATCH_MISSING_APPLICATION_ID", result.reason());
    }

    @Test
    void treatsSameTeamsAndDateAcrossDifferentCompetitionsAsAmbiguous() {
        MatchSchedule league = schedule("APP-LEAGUE", "2026-01-04",
                "Manchester City", "Chelsea");
        league.setCompetition(Competition.PREMIER_LEAGUE);
        MatchSchedule cup = schedule("APP-CUP", "2026-01-04",
                "Manchester City", "Chelsea");
        cup.setCompetition(Competition.CHAMPIONS_LEAGUE);

        var result = matcher.match(source("src", "2026-01-04 17:30:00 UTC",
                "Manchester City", "Chelsea"), List.of(league, cup));

        assertEquals(OddsHarvesterMatchMatcher.Status.AMBIGUOUS, result.status());
        assertNull(result.applicationMatchId());
        assertEquals(2, result.candidateMatchIds().size());
    }

    @Test
    void rejectsSameTeamsAndDateWhenAllKickoffTimesConflict() {
        MatchSchedule early = schedule("APP-EARLY", "2026-01-04",
                "Manchester City", "Chelsea");
        early.setKickoffTime(java.time.LocalTime.of(12, 0));
        MatchSchedule late = schedule("APP-LATE", "2026-01-04",
                "Manchester City", "Chelsea");
        late.setKickoffTime(java.time.LocalTime.of(20, 0));

        var result = matcher.match(source("src", "2026-01-04 17:30:00 UTC",
                "Manchester City", "Chelsea"), List.of(early, late));

        assertEquals(OddsHarvesterMatchMatcher.Status.NO_MATCH, result.status());
        assertNull(result.applicationMatchId());
    }

    @Test
    void rejectsSingleCandidateWhenKickoffTimeConflicts() {
        MatchSchedule schedule = schedule("APP-TIME-MISMATCH", "2026-01-04",
                "Manchester City", "Chelsea");
        schedule.setKickoffTime(java.time.LocalTime.of(12, 0));
        var result = matcher.match(source("src", "2026-01-04 17:30:00 UTC",
                "Manchester City", "Chelsea"), List.of(schedule));
        assertEquals(OddsHarvesterMatchMatcher.Status.NO_MATCH, result.status());
        assertNull(result.applicationMatchId());
        assertEquals("KICKOFF_TIME_MISMATCH_FOR_DATE_AND_HOME_AWAY_TEAMS", result.reason());
    }

    @Test
    void doesNotAssociateWhenSourceKickoffContainsDateOnly() {
        var result = matcher.match(source("src-date-only", "2026-01-04",
                "Manchester City", "Chelsea"),
                List.of(schedule("APP-DATE-ONLY", "2026-01-04",
                        "Manchester City", "Chelsea")));

        assertEquals(OddsHarvesterMatchMatcher.Status.NO_MATCH, result.status());
        assertNull(result.applicationMatchId());
        assertEquals("SOURCE_KICKOFF_TIME_MISSING_OR_UNPARSEABLE", result.reason());
    }

    @Test
    void doesNotAssociateWhenSourceKickoffTimeIsMalformedAfterValidDate() {
        var result = matcher.match(source("src-malformed-time", "2026-01-04 not-a-time",
                "Manchester City", "Chelsea"),
                List.of(schedule("APP-MALFORMED-TIME", "2026-01-04",
                        "Manchester City", "Chelsea")));

        assertEquals(OddsHarvesterMatchMatcher.Status.NO_MATCH, result.status());
        assertNull(result.applicationMatchId());
        assertEquals("SOURCE_KICKOFF_TIME_MISSING_OR_UNPARSEABLE", result.reason());
    }

    @Test
    void doesNotAssociateWhenScheduleKickoffTimeIsMissing() {
        MatchSchedule schedule = schedule("APP-SCHEDULE-TIME-MISSING", "2026-01-04",
                "Manchester City", "Chelsea");
        schedule.setKickoffTime(null);
        var result = matcher.match(source("src-schedule-time-missing", "2026-01-04 17:30:00 UTC",
                "Manchester City", "Chelsea"), List.of(schedule));

        assertEquals(OddsHarvesterMatchMatcher.Status.NO_MATCH, result.status());
        assertNull(result.applicationMatchId());
        assertEquals("SCHEDULE_KICKOFF_TIME_MISSING", result.reason());
    }

    @Test
    void matchesKnownTeamAliasWithExplicitClubAliases() {
        var result = matcher.match(source("src", "2026-01-04 17:30:00 UTC",
                "Man City", "Chelsea"),
                List.of(schedule("APP-ALIAS", "2026-01-04",
                        "Manchester City", "Chelsea")));

        assertEquals(OddsHarvesterMatchMatcher.Status.MATCHED, result.status());
        assertEquals("APP-ALIAS", result.applicationMatchId());
    }

    @Test
    void matchesChineseNamesForExplicitClubAliases() {
        var result = matcher.match(source("src", "2026-01-04 17:30:00 UTC",
                "曼城", "切尔西"),
                List.of(schedule("APP-CN-ALIAS", "2026-01-04",
                        "Manchester City", "Chelsea")));

        assertEquals(OddsHarvesterMatchMatcher.Status.MATCHED, result.status());
        assertEquals("APP-CN-ALIAS", result.applicationMatchId());
    }

    @Test
    void reportsInvalidSourceDateInsteadOfGuessing() {
        var result = matcher.match(source("src", "not-a-date", "Manchester City", "Chelsea"),
                List.of());
        assertEquals(OddsHarvesterMatchMatcher.Status.INVALID_SOURCE_DATE, result.status());
    }

    private static EuropeanOddsMatch source(String id, String kickoff, String home, String away) {
        return new EuropeanOddsMatch(id, "", "Premier League", "2025-2026",
                home, away, kickoff, "", List.of(), "{}");
    }

    private static MatchSchedule schedule(String id, String date, String home, String away) {
        MatchSchedule schedule = new MatchSchedule();
        schedule.setMatchId(id);
        schedule.setMatchDate(LocalDate.parse(date));
        schedule.setHomeTeamEn(home);
        schedule.setAwayTeamEn(away);
        schedule.setKickoffTime(java.time.LocalTime.of(17, 30));
        return schedule;
    }
}
