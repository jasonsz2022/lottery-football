package com.eason.worldcup.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CompetitionTest {

    @Test
    void shouldResolveSelectableCompetitionFromStoredSourceName() {
        assertEquals(
                Competition.SWEDISH_ALLSVENSKAN,
                Competition.fromSourceCompetition("瑞超 第15轮", Competition.CLUB_OFFICIAL_OTHER));
        assertEquals(
                Competition.FINNISH_VEIKKAUSLIIGA,
                Competition.fromSourceCompetition("芬超", Competition.CLUB_OFFICIAL_OTHER));
        assertEquals(
                Competition.K_LEAGUE_1,
                Competition.fromSourceCompetition("韩国职业联赛", Competition.CLUB_OFFICIAL_OTHER));
        assertEquals(
                Competition.KOREA_FA_CUP,
                Competition.fromSourceCompetition("韩国杯", Competition.CLUB_OFFICIAL_OTHER));
        assertEquals(
                Competition.KOREA_FA_CUP,
                Competition.fromSourceCompetition("韩足总杯 第3轮", Competition.CLUB_OFFICIAL_OTHER));
        assertEquals(
                Competition.KOREA_FA_CUP,
                Competition.fromSourceCompetition("韩国足总杯 第3轮", Competition.CLUB_OFFICIAL_OTHER));
        assertEquals(
                Competition.SCOTTISH_FA_CUP,
                Competition.fromSourceCompetition("苏足总杯 第1轮", Competition.CLUB_OFFICIAL_OTHER));
    }

    @Test
    void shouldKeepKoreanFaCupSeparateAndUseCalendarYearSeason() {
        assertEquals("韩国足总杯", Competition.KOREA_FA_CUP.getDisplayName());
        assertEquals(
                Competition.K_LEAGUE_1.getSeasonStartDate(java.time.LocalDate.of(2026, 12, 20)),
                java.time.LocalDate.of(2026, 1, 1));
        assertEquals(
                Competition.KOREA_FA_CUP.getSeasonStartDate(java.time.LocalDate.of(2026, 12, 20)),
                java.time.LocalDate.of(2026, 1, 1));
    }

    @Test
    void shouldKeepFallbackForOtherSourceCompetition() {
        assertEquals(
                Competition.CLUB_OFFICIAL_OTHER,
                Competition.fromSourceCompetition("芬兰杯", Competition.CLUB_OFFICIAL_OTHER));
    }

}
