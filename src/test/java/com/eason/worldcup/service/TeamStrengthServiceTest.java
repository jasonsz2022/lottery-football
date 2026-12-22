package com.eason.worldcup.service;

import com.eason.worldcup.model.Competition;
import com.eason.worldcup.model.HistoricalMatch;
import com.eason.worldcup.model.HistoricalMatchType;
import com.eason.worldcup.model.MatchSchedule;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TeamStrengthServiceTest {

    private static final double HOST_FACTOR = 1.20D;
    private static final double SEED_FACTOR = 1.80D;

    private final TeamStrengthService teamStrengthService = new TeamStrengthService(null);

    @Test
    void shouldBuildGenericOfficialClubModelFromExactSourceCompetitionOnly() {
        DataRepository dataRepository = mock(DataRepository.class);
        HistoricalMatch faCupMatch = new HistoricalMatch();
        faCupMatch.setMatchDate(LocalDate.of(2025, 1, 10));
        faCupMatch.setSourceCompetition("英足总杯");
        faCupMatch.setTournament(Competition.CLUB_OFFICIAL_OTHER.getDisplayName());
        faCupMatch.setMatchType(HistoricalMatchType.OFFICIAL);
        faCupMatch.setHomeTeam("阿森纳");
        faCupMatch.setAwayTeam("曼联");
        faCupMatch.setHomeScore(2);
        faCupMatch.setAwayScore(1);

        when(dataRepository.getClubHistoricalMatches(
                Competition.CLUB_OFFICIAL_OTHER, "英足总杯")).thenReturn(List.of(faCupMatch));
        when(dataRepository.getClubHistoricalMatches()).thenReturn(Collections.emptyList());
        when(dataRepository.getSchedules()).thenReturn(Collections.emptyList());
        when(dataRepository.getSchedules(Competition.CLUB_OFFICIAL_OTHER)).thenReturn(Collections.emptyList());

        TeamStrengthService service = new TeamStrengthService(dataRepository);
        MatchSchedule schedule = new MatchSchedule();
        schedule.setCompetition(Competition.CLUB_OFFICIAL_OTHER);
        schedule.setGroupName("英足总杯");
        schedule.setMatchDate(LocalDate.of(2026, 12, 20));
        schedule.setHomeTeamCn("阿森纳");
        schedule.setAwayTeamCn("曼联");

        TeamStrengthService.AdjustedExpectedGoals result = service.calculateCurrentExpectedGoals(schedule);

        assertEquals(1, result.getCorrectionMatchCount());
    }

    @Test
    void shouldKeepSameDayDoubleHeadersSeparateInClubModelSamples() {
        DataRepository dataRepository = mock(DataRepository.class);
        HistoricalMatch earlyMatch = historicalMatch("英足总杯", LocalDate.of(2025, 1, 10), LocalTime.of(14, 0));
        HistoricalMatch lateMatch = historicalMatch("英足总杯", LocalDate.of(2025, 1, 10), LocalTime.of(19, 0));

        when(dataRepository.getClubHistoricalMatches(
                Competition.CLUB_OFFICIAL_OTHER, "英足总杯")).thenReturn(List.of(earlyMatch, lateMatch));
        when(dataRepository.getClubHistoricalMatches()).thenReturn(List.of(earlyMatch, lateMatch));
        when(dataRepository.getSchedules()).thenReturn(Collections.emptyList());
        when(dataRepository.getSchedules(Competition.CLUB_OFFICIAL_OTHER)).thenReturn(Collections.emptyList());

        TeamStrengthService service = new TeamStrengthService(dataRepository);
        MatchSchedule target = new MatchSchedule();
        target.setCompetition(Competition.CLUB_OFFICIAL_OTHER);
        target.setGroupName("英足总杯");
        target.setMatchDate(LocalDate.of(2026, 12, 20));
        target.setHomeTeamCn("阿森纳");
        target.setAwayTeamCn("曼联");

        TeamStrengthService.AdjustedExpectedGoals result = service.calculateCurrentExpectedGoals(target);

        assertEquals(2, result.getCorrectionMatchCount());
    }

    @Test
    void shouldNotDoubleCountLegacyCsvRowAgainstSameDayDoubleHeaderSchedules() {
        DataRepository dataRepository = mock(DataRepository.class);
        HistoricalMatch legacyCsvMatch = historicalMatch(
                "英足总杯", LocalDate.of(2025, 1, 10), null);
        MatchSchedule earlySchedule = completedClubSchedule(
                LocalDate.of(2025, 1, 10), LocalTime.of(14, 0), "ESPN-CLUB_OFFICIAL_OTHER-1001");
        MatchSchedule lateSchedule = completedClubSchedule(
                LocalDate.of(2025, 1, 10), LocalTime.of(19, 0), "ESPN-CLUB_OFFICIAL_OTHER-1002");

        when(dataRepository.getClubHistoricalMatches(
                Competition.CLUB_OFFICIAL_OTHER, "英足总杯")).thenReturn(List.of(legacyCsvMatch));
        when(dataRepository.getClubHistoricalMatches()).thenReturn(List.of(legacyCsvMatch));
        when(dataRepository.getSchedules()).thenReturn(List.of(earlySchedule, lateSchedule));
        when(dataRepository.getSchedules(Competition.CLUB_OFFICIAL_OTHER))
                .thenReturn(List.of(earlySchedule, lateSchedule));

        TeamStrengthService service = new TeamStrengthService(dataRepository);
        MatchSchedule target = new MatchSchedule();
        target.setCompetition(Competition.CLUB_OFFICIAL_OTHER);
        target.setGroupName("英足总杯");
        target.setMatchDate(LocalDate.of(2026, 12, 20));
        target.setHomeTeamCn("阿森纳");
        target.setAwayTeamCn("曼联");

        TeamStrengthService.AdjustedExpectedGoals result = service.calculateCurrentExpectedGoals(target);

        assertEquals(2, result.getCorrectionMatchCount());
    }

    @Test
    void shouldPreferScheduleOverMatchingLegacyCsvRowWithoutDoubleCounting() {
        DataRepository dataRepository = mock(DataRepository.class);
        HistoricalMatch legacyCsvMatch = historicalMatch(
                "英足总杯", LocalDate.of(2025, 1, 10), null);
        MatchSchedule schedule = completedClubSchedule(
                LocalDate.of(2025, 1, 10), LocalTime.of(14, 0), "ESPN-CLUB_OFFICIAL_OTHER-1001");

        when(dataRepository.getClubHistoricalMatches(
                Competition.CLUB_OFFICIAL_OTHER, "英足总杯")).thenReturn(List.of(legacyCsvMatch));
        when(dataRepository.getClubHistoricalMatches()).thenReturn(List.of(legacyCsvMatch));
        when(dataRepository.getSchedules()).thenReturn(List.of(schedule));
        when(dataRepository.getSchedules(Competition.CLUB_OFFICIAL_OTHER)).thenReturn(List.of(schedule));

        TeamStrengthService service = new TeamStrengthService(dataRepository);
        MatchSchedule target = new MatchSchedule();
        target.setCompetition(Competition.CLUB_OFFICIAL_OTHER);
        target.setGroupName("英足总杯");
        target.setMatchDate(LocalDate.of(2026, 12, 20));
        target.setHomeTeamCn("阿森纳");
        target.setAwayTeamCn("曼联");

        TeamStrengthService.AdjustedExpectedGoals result = service.calculateCurrentExpectedGoals(target);

        assertEquals(1, result.getCorrectionMatchCount());
    }

    @Test
    void shouldExcludeLegacyUnresolvedEspnCacheRowsFromClubModel() {
        DataRepository dataRepository = mock(DataRepository.class);
        MatchSchedule legacySchedule = completedClubSchedule(
                LocalDate.of(2025, 1, 10),
                LocalTime.of(14, 0),
                "ESPN-CLUB_OFFICIAL_OTHER-10001");
        legacySchedule.setGroupName(
                "[ESPN:LEGACY_UNRESOLVED:ESPN-CLUB_OFFICIAL_OTHER-10001] 2026");

        when(dataRepository.getClubHistoricalMatches(
                Competition.CLUB_OFFICIAL_OTHER, legacySchedule.getGroupName())).thenReturn(Collections.emptyList());
        when(dataRepository.getClubHistoricalMatches()).thenReturn(Collections.emptyList());
        when(dataRepository.getSchedules()).thenReturn(List.of(legacySchedule));
        when(dataRepository.getSchedules(Competition.CLUB_OFFICIAL_OTHER)).thenReturn(List.of(legacySchedule));

        TeamStrengthService service = new TeamStrengthService(dataRepository);
        MatchSchedule target = new MatchSchedule();
        target.setCompetition(Competition.CLUB_OFFICIAL_OTHER);
        target.setGroupName(legacySchedule.getGroupName());
        target.setMatchDate(LocalDate.of(2026, 12, 20));
        target.setHomeTeamCn("阿森纳");
        target.setAwayTeamCn("曼联");

        TeamStrengthService.AdjustedExpectedGoals result = service.calculateCurrentExpectedGoals(target);

        assertEquals(0, result.getCorrectionMatchCount());
    }

    @Test
    void shouldExcludeLegacyGenericEspnQualificationLabelsFromClubModel() {
        DataRepository dataRepository = mock(DataRepository.class);
        HistoricalMatch ambiguousLegacyMatch = historicalMatch(
                "资格赛", LocalDate.of(2025, 1, 10), LocalTime.of(14, 0));

        when(dataRepository.getClubHistoricalMatches(
                Competition.CLUB_OFFICIAL_OTHER, "资格赛")).thenReturn(List.of(ambiguousLegacyMatch));
        when(dataRepository.getClubHistoricalMatches()).thenReturn(List.of(ambiguousLegacyMatch));
        when(dataRepository.getSchedules()).thenReturn(Collections.emptyList());
        when(dataRepository.getSchedules(Competition.CLUB_OFFICIAL_OTHER)).thenReturn(Collections.emptyList());

        TeamStrengthService service = new TeamStrengthService(dataRepository);
        MatchSchedule target = new MatchSchedule();
        target.setCompetition(Competition.CLUB_OFFICIAL_OTHER);
        target.setGroupName("资格赛");
        target.setMatchDate(LocalDate.of(2026, 12, 20));
        target.setHomeTeamCn("阿森纳");
        target.setAwayTeamCn("曼联");

        TeamStrengthService.AdjustedExpectedGoals result = service.calculateCurrentExpectedGoals(target);

        assertEquals(0, result.getCorrectionMatchCount());
    }

    private MatchSchedule completedClubSchedule(LocalDate date, LocalTime kickoff, String matchId) {
        MatchSchedule schedule = new MatchSchedule();
        schedule.setCompetition(Competition.CLUB_OFFICIAL_OTHER);
        schedule.setGroupName("英足总杯");
        schedule.setMatchDate(date);
        schedule.setKickoffTime(kickoff);
        schedule.setMatchId(matchId);
        schedule.setHomeTeamCn("阿森纳");
        schedule.setAwayTeamCn("曼联");
        schedule.setHomeScore(2);
        schedule.setAwayScore(1);
        schedule.setStatus("COMPLETED");
        return schedule;
    }

    private HistoricalMatch historicalMatch(String source, LocalDate date, LocalTime kickoff) {
        HistoricalMatch match = new HistoricalMatch();
        match.setMatchDate(date);
        match.setSourceCompetition(source);
        match.setTournament(Competition.CLUB_OFFICIAL_OTHER.getDisplayName());
        match.setMatchType(HistoricalMatchType.OFFICIAL);
        match.setHomeTeam("阿森纳");
        match.setAwayTeam("曼联");
        match.setHomeScore(2);
        match.setAwayScore(1);
        match.setKickoffTime(kickoff);
        return match;
    }

    @Test
    void shouldUseQatarAs2022Host() {
        MatchSchedule schedule = worldCupSchedule(LocalDate.of(2022, 11, 21));

        assertEquals(HOST_FACTOR, teamStrengthService.getTournamentTeamFactor(
                schedule,
                "Qatar",
                HOST_FACTOR,
                SEED_FACTOR));
    }

    @Test
    void shouldUse2022PotOneTeamsAsSeededTeams() {
        MatchSchedule schedule = worldCupSchedule(LocalDate.of(2022, 12, 18));

        for (String team : List.of("Brazil", "Belgium", "France", "Argentina", "England", "Spain", "Portugal")) {
            assertEquals(SEED_FACTOR, teamStrengthService.getTournamentTeamFactor(
                    schedule,
                    team,
                    HOST_FACTOR,
                    SEED_FACTOR));
        }
    }

    @Test
    void shouldNotUse2026HostListFor2022WorldCup() {
        MatchSchedule schedule = worldCupSchedule(LocalDate.of(2022, 11, 23));

        for (String team : List.of("Canada", "Mexico", "United States")) {
            assertEquals(1.0D, teamStrengthService.getTournamentTeamFactor(
                    schedule,
                    team,
                    HOST_FACTOR,
                    SEED_FACTOR));
        }
    }

    @Test
    void shouldUse2026HostAndPotOneTeams() {
        MatchSchedule schedule = worldCupSchedule(LocalDate.of(2026, 6, 12));

        for (String team : List.of("Canada", "Mexico", "United States")) {
            assertEquals(HOST_FACTOR, teamStrengthService.getTournamentTeamFactor(
                    schedule,
                    team,
                    HOST_FACTOR,
                    SEED_FACTOR));
        }
        for (String team : List.of("Spain", "Argentina", "France", "England", "Brazil", "Portugal", "Netherlands", "Belgium", "Germany")) {
            assertEquals(SEED_FACTOR, teamStrengthService.getTournamentTeamFactor(
                    schedule,
                    team,
                    HOST_FACTOR,
                    SEED_FACTOR));
        }
        assertEquals(1.0D, teamStrengthService.getTournamentTeamFactor(
                schedule,
                "Qatar",
                HOST_FACTOR,
                SEED_FACTOR));
    }

    @Test
    void shouldIgnoreWorldCupFactorsForOtherCompetitionsAndUnknownEditions() {
        MatchSchedule leagueSchedule = worldCupSchedule(LocalDate.of(2026, 6, 12));
        leagueSchedule.setCompetition(Competition.PREMIER_LEAGUE);
        MatchSchedule unknownEditionSchedule = worldCupSchedule(LocalDate.of(2018, 6, 14));

        assertEquals(1.0D, teamStrengthService.getTournamentTeamFactor(
                leagueSchedule,
                "Canada",
                HOST_FACTOR,
                SEED_FACTOR));
        assertEquals(1.0D, teamStrengthService.getTournamentTeamFactor(
                unknownEditionSchedule,
                "Brazil",
                HOST_FACTOR,
                SEED_FACTOR));
    }

    @Test
    void shouldUseDefaultAndDynamicMatchTypeWeights() {
        assertEquals(1.0D, teamStrengthService.resolveMatchTypeWeight(
                HistoricalMatchType.OFFICIAL,
                null,
                null,
                null));
        assertEquals(0.5D, teamStrengthService.resolveMatchTypeWeight(
                HistoricalMatchType.INTERNATIONAL_FRIENDLY,
                null,
                null,
                null));
        assertEquals(0.3D, teamStrengthService.resolveMatchTypeWeight(
                HistoricalMatchType.CLUB_FRIENDLY,
                null,
                null,
                null));
        assertEquals(0.0D, teamStrengthService.resolveMatchTypeWeight(
                HistoricalMatchType.UNCLASSIFIED,
                null,
                null,
                null));
        assertEquals(1.0D, teamStrengthService.resolveMatchTypeWeight(
                HistoricalMatchType.OFFICIAL,
                0.82D,
                0.44D,
                0.21D));
        assertEquals(0.44D, teamStrengthService.resolveMatchTypeWeight(
                HistoricalMatchType.INTERNATIONAL_FRIENDLY,
                0.82D,
                0.44D,
                0.21D));
        assertEquals(0.21D, teamStrengthService.resolveMatchTypeWeight(
                HistoricalMatchType.CLUB_FRIENDLY,
                0.82D,
                0.44D,
                0.21D));
        assertEquals(2.0D, teamStrengthService.resolveMatchTypeWeight(
                HistoricalMatchType.OFFICIAL,
                2.0D,
                -1.0D,
                0.21D));
        assertEquals(3.0D, teamStrengthService.resolveMatchTypeWeight(
                HistoricalMatchType.OFFICIAL,
                4.0D,
                -1.0D,
                0.21D));
        assertEquals(0.0D, teamStrengthService.resolveMatchTypeWeight(
                HistoricalMatchType.INTERNATIONAL_FRIENDLY,
                2.0D,
                -1.0D,
                0.21D));
    }

    @Test
    void shouldUseDynamicHomeTeamGoalFactorForNonNeutralMatches() {
        MatchSchedule leagueSchedule = worldCupSchedule(LocalDate.of(2026, 8, 7));
        leagueSchedule.setCompetition(Competition.EREDIVISIE);
        MatchSchedule worldCupSchedule = worldCupSchedule(LocalDate.of(2026, 6, 12));
        MatchSchedule neutralSchedule = worldCupSchedule(LocalDate.of(2026, 6, 12));
        neutralSchedule.setNeutral(true);

        assertEquals(1.06D, teamStrengthService.getHomeAdvantage(leagueSchedule, 1.06D));
        assertEquals(1.18D, teamStrengthService.getHomeAdvantage(worldCupSchedule, 1.18D));
        assertEquals(1.0D, teamStrengthService.getHomeAdvantage(neutralSchedule, 1.18D));
    }

    private MatchSchedule worldCupSchedule(LocalDate matchDate) {
        MatchSchedule schedule = new MatchSchedule();
        schedule.setCompetition(Competition.WORLD_CUP);
        schedule.setMatchDate(matchDate);
        return schedule;
    }

}
