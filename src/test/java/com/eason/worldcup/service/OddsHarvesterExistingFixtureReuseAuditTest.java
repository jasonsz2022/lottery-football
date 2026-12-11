package com.eason.worldcup.service;

import com.eason.worldcup.integration.oddsharvester.OddsHarvesterJsonAdapter;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class OddsHarvesterExistingFixtureReuseAuditTest {

    private static final String MAPPINGS = "data/team_name_mappings.csv";
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void readsThePreservedTwentySevenMatchSampleAndUsesProductionTeamTranslator() throws Exception {
        Path source = requiredSource();
        List<OddsHarvesterJsonAdapter.MatchOdds> rows =
                new OddsHarvesterJsonAdapter(mapper).read(source);
        assertEquals(27, rows.size(),
                "the original, user-confirmed 27-match sample must be unchanged");

        OddsHarvesterJsonAdapter.MatchOdds hamburgerFixture = rows.stream()
                .filter(row -> row.homeTeam().equalsIgnoreCase("Hamburger SV"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Hamburger SV fixture is missing"));

        try (ProductionApplicationClassLoader loader = productionLoader()) {
            Class<?> competitionType = loader.loadClass("com.eason.worldcup.model.Competition");
            Object bundesliga = enumValue(competitionType, "BUNDESLIGA");
            Class<?> translator = loader.loadClass("com.eason.worldcup.util.ClubTeamNameTranslator");
            var translate = translator.getMethod("translate", competitionType, String.class);

            assertEquals("汉堡", translate.invoke(null, bundesliga, hamburgerFixture.homeTeam()));
            assertEquals("沙尔克04", translate.invoke(null, bundesliga, "Schalke 04"));

            String rawAway = (String) translate.invoke(null, bundesliga, hamburgerFixture.awayTeam());
            System.out.printf(
                    "SOURCE_FIXTURE home=%s -> %s; away=%s -> %s; explicitSchalke04 -> %s%n",
                    hamburgerFixture.homeTeam(),
                    translate.invoke(null, bundesliga, hamburgerFixture.homeTeam()),
                    hamburgerFixture.awayTeam(),
                    rawAway,
                    translate.invoke(null, bundesliga, "Schalke 04"));
        }
    }

    @Test
    void productionDataRepositoryDeduplicationPreservesTheExistingFixtureMatchId() throws Exception {
        try (ProductionApplicationClassLoader loader = productionLoader()) {
            Class<?> competitionType = loader.loadClass("com.eason.worldcup.model.Competition");
            Object bundesliga = enumValue(competitionType, "BUNDESLIGA");
            Class<?> scheduleType = loader.loadClass("com.eason.worldcup.model.MatchSchedule");

            Object oddsHarvesterEquivalent = scheduled(
                    scheduleType, bundesliga, "ODDSHARVESTER-EVENT-ONLY",
                    "Hamburger SV", "Schalke 04", false);
            Object existingApplicationFixture = scheduled(
                    scheduleType, bundesliga, "FOTMOB-BUNDESLIGA-EXISTING-12345",
                    "汉堡", "沙尔克04", true);

            Class<?> repositoryType = loader.loadClass("com.eason.worldcup.service.DataRepository");
            var constructor = repositoryType.getConstructors()[0];
            Object[] dependencies = new Object[constructor.getParameterCount()];
            Object repository = constructor.newInstance(dependencies);
            var deduplicate = repositoryType.getDeclaredMethod(
                    "deduplicateSchedulesByFixture", List.class);
            deduplicate.setAccessible(true);

            @SuppressWarnings("unchecked")
            List<Object> deduplicated = (List<Object>) deduplicate.invoke(
                    repository,
                    new ArrayList<>(List.of(oddsHarvesterEquivalent, existingApplicationFixture)));

            assertEquals(1, deduplicated.size(),
                    "production DataRepository should collapse the equivalent normalized fixture");
            assertEquals("FOTMOB-BUNDESLIGA-EXISTING-12345",
                    scheduleType.getMethod("getMatchId").invoke(deduplicated.get(0)),
                    "the existing application's fixture ID must be retained");
            assertEquals("汉堡", scheduleType.getMethod("getHomeTeamCn").invoke(deduplicated.get(0)));
            assertEquals("沙尔克04", scheduleType.getMethod("getAwayTeamCn").invoke(deduplicated.get(0)));
        }
    }

    private Path requiredSource() {
        String configured = System.getProperty("oddsharvester.input", "");
        assertFalse(configured.isBlank(), "the preserved OddsHarvester sample path must be supplied");
        Path source = Path.of(configured);
        assertTrue(Files.isRegularFile(source), "the preserved OddsHarvester sample must exist");
        return source;
    }

    private ProductionApplicationClassLoader productionLoader() throws Exception {
        Path productionClasses = Path.of("target/classes").toAbsolutePath();
        assertTrue(Files.isRegularFile(productionClasses.resolve(MAPPINGS)),
                "compiled production mapping resource is missing");
        return new ProductionApplicationClassLoader(
                new URL[]{productionClasses.toUri().toURL()},
                getClass().getClassLoader());
    }

    private static Object enumValue(Class<?> enumType, String name) {
        for (Object value : enumType.getEnumConstants()) {
            if (((Enum<?>) value).name().equals(name)) return value;
        }
        throw new IllegalArgumentException("Missing enum value " + name);
    }

    private static Object scheduled(
            Class<?> scheduleType,
            Object competition,
            String matchId,
            String home,
            String away,
            boolean existing) throws Exception {
        Object schedule = scheduleType.getConstructor().newInstance();
        scheduleType.getMethod("setMatchId", String.class).invoke(schedule, matchId);
        scheduleType.getMethod("setCompetition", competition.getClass()).invoke(schedule, competition);
        scheduleType.getMethod("setGroupName", String.class).invoke(schedule, "德甲");
        scheduleType.getMethod("setMatchDate", LocalDate.class)
                .invoke(schedule, LocalDate.of(2026, 12, 12));
        scheduleType.getMethod("setKickoffTime", LocalTime.class)
                .invoke(schedule, LocalTime.of(3, 30));
        scheduleType.getMethod("setHomeTeamCn", String.class).invoke(schedule, home);
        scheduleType.getMethod("setAwayTeamCn", String.class).invoke(schedule, away);
        scheduleType.getMethod("setHomeTeamEn", String.class).invoke(schedule, home);
        scheduleType.getMethod("setAwayTeamEn", String.class).invoke(schedule, away);
        scheduleType.getMethod("setStatus", String.class).invoke(schedule, "SCHEDULED");
        if (existing) {
            scheduleType.getMethod("setSportteryMatchId", String.class)
                    .invoke(schedule, "20261212-001");
        }
        return schedule;
    }

    private static final class ProductionApplicationClassLoader extends URLClassLoader {
        ProductionApplicationClassLoader(URL[] urls, ClassLoader parent) {
            super(urls, parent);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!name.startsWith("com.eason.worldcup.")) {
                return super.loadClass(name, resolve);
            }
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                if (loaded == null) {
                    try {
                        loaded = findClass(name);
                    } catch (ClassNotFoundException ignored) {
                        loaded = super.loadClass(name, false);
                    }
                }
                if (resolve) resolveClass(loaded);
                return loaded;
            }
        }

        @Override
        public URL getResource(String name) {
            if (MAPPINGS.equals(name)) {
                URL production = findResource(name);
                if (production != null) return production;
            }
            return super.getResource(name);
        }
    }

    @Test
    void productionScheduleDeduplicationCanCollapseSchalkeSubstringVariantWithoutAnExplicitMapping() throws Exception {
        try (ProductionApplicationClassLoader loader = productionLoader()) {
            Class<?> competitionType = loader.loadClass("com.eason.worldcup.model.Competition");
            Object bundesliga = enumValue(competitionType, "BUNDESLIGA");
            Class<?> scheduleType = loader.loadClass("com.eason.worldcup.model.MatchSchedule");

            Object sourceFixture = scheduled(
                    scheduleType, bundesliga, "ODDSHARVESTER-SAMPLE",
                    "Hamburger SV", "Schalke", false);
            scheduleType.getMethod("setHomeTeamEn", String.class).invoke(sourceFixture, "Hamburger SV");
            scheduleType.getMethod("setAwayTeamEn", String.class).invoke(sourceFixture, "Schalke");

            Object existingFixture = scheduled(
                    scheduleType, bundesliga, "FOTMOB-BUNDESLIGA-EXISTING-12345",
                    "汉堡", "沙尔克04", true);
            scheduleType.getMethod("setHomeTeamEn", String.class).invoke(existingFixture, "Hamburger SV");
            scheduleType.getMethod("setAwayTeamEn", String.class).invoke(existingFixture, "Schalke 04");

            Class<?> translator = loader.loadClass("com.eason.worldcup.util.ClubTeamNameTranslator");
            var translate = translator.getMethod("translate", competitionType, String.class);
            assertEquals("Schalke", translate.invoke(null, bundesliga, "Schalke"),
                    "the production translator does not explicitly map the source variant");

            Class<?> updaterType = loader.loadClass(
                    "com.eason.worldcup.service.ClubCompetitionScheduleUpdater");
            Object updater = updaterType.getConstructor(ObjectMapper.class).newInstance(mapper);
            var updaterDeduplicate = updaterType.getDeclaredMethod(
                    "deduplicateSchedulesByFixture", List.class);
            updaterDeduplicate.setAccessible(true);
            @SuppressWarnings("unchecked")
            List<Object> updaterResult = (List<Object>) updaterDeduplicate.invoke(
                    updater, new ArrayList<>(List.of(sourceFixture, existingFixture)));

            Class<?> repositoryType = loader.loadClass("com.eason.worldcup.service.DataRepository");
            var constructor = repositoryType.getConstructors()[0];
            Object repository = constructor.newInstance(new Object[constructor.getParameterCount()]);
            var repositoryDeduplicate = repositoryType.getDeclaredMethod(
                    "deduplicateSchedulesByFixture", List.class);
            repositoryDeduplicate.setAccessible(true);

            Object sourceFixtureForRepository = scheduled(
                    scheduleType, bundesliga, "ODDSHARVESTER-SAMPLE",
                    "Hamburger SV", "Schalke", false);
            scheduleType.getMethod("setHomeTeamEn", String.class)
                    .invoke(sourceFixtureForRepository, "Hamburger SV");
            scheduleType.getMethod("setAwayTeamEn", String.class)
                    .invoke(sourceFixtureForRepository, "Schalke");
            Object existingFixtureForRepository = scheduled(
                    scheduleType, bundesliga, "FOTMOB-BUNDESLIGA-EXISTING-12345",
                    "汉堡", "沙尔克04", true);
            scheduleType.getMethod("setHomeTeamEn", String.class)
                    .invoke(existingFixtureForRepository, "Hamburger SV");
            scheduleType.getMethod("setAwayTeamEn", String.class)
                    .invoke(existingFixtureForRepository, "Schalke 04");

            @SuppressWarnings("unchecked")
            List<Object> repositoryResult = (List<Object>) repositoryDeduplicate.invoke(
                    repository,
                    new ArrayList<>(List.of(sourceFixtureForRepository, existingFixtureForRepository)));

            System.out.printf(
                    "SCHALKE_VARIANT_DIAGNOSTIC translator=%s updaterDedupCount=%d repositoryDedupCount=%d%n",
                    translate.invoke(null, bundesliga, "Schalke"),
                    updaterResult.size(),
                    repositoryResult.size());

            assertEquals(1, updaterResult.size(),
                    "ClubCompetitionScheduleUpdater's adjacent fuzzy-team dedup path currently treats Schalke as similar to Schalke 04 when the other team anchors the candidate");
            assertEquals(1, repositoryResult.size(),
                    "DataRepository's adjacent fuzzy-team dedup path currently treats Schalke as similar to Schalke 04 when the other team anchors the candidate");
        }
    }


    @Test
    void fourthRoundPositiveSchalkeVariantAndExistingMatchIdAreObservedInBothProductionDeduplicators() throws Exception {
        try (ProductionApplicationClassLoader loader = productionLoader()) {
            Class<?> competitionType = loader.loadClass("com.eason.worldcup.model.Competition");
            Object bundesliga = enumValue(competitionType, "BUNDESLIGA");
            Class<?> scheduleType = loader.loadClass("com.eason.worldcup.model.MatchSchedule");

            List<Object> sourceFirst = new ArrayList<>(List.of(
                    fixture(scheduleType, bundesliga, "ODDSHARVESTER-27", LocalDate.of(2026, 12, 12),
                            LocalTime.of(3, 30), "Hamburger SV", "Schalke", "Hamburger SV", "Schalke", null),
                    fixture(scheduleType, bundesliga, "FOTMOB-EXISTING-001", LocalDate.of(2026, 12, 12),
                            LocalTime.of(3, 30), "汉堡", "沙尔克04", "Hamburger SV", "Schalke 04", "20261212-001")));

            List<Object> updaterResult = productionDeduplicate(loader, "com.eason.worldcup.service.ClubCompetitionScheduleUpdater", sourceFirst);
            List<Object> repositoryResult = productionDeduplicate(loader, "com.eason.worldcup.service.DataRepository", sourceFirst);

            String updaterId = matchId(scheduleType, updaterResult.get(0));
            String repositoryId = matchId(scheduleType, repositoryResult.get(0));
            System.out.printf("ROUND4_POSITIVE updaterCount=%d updaterMatchId=%s repositoryCount=%d repositoryMatchId=%s%n",
                    updaterResult.size(), updaterId, repositoryResult.size(), repositoryId);

            assertEquals(1, updaterResult.size());
            assertEquals(1, repositoryResult.size());
            assertEquals("FOTMOB-EXISTING-001", updaterId);
            assertEquals("FOTMOB-EXISTING-001", repositoryId);
        }
    }

    @Test
    void fourthRoundSimilarButDifferentTeamsExposeFalsePositiveDeduplication() throws Exception {
        try (ProductionApplicationClassLoader loader = productionLoader()) {
            Class<?> competitionType = loader.loadClass("com.eason.worldcup.model.Competition");
            Object premierLeague = enumValue(competitionType, "PREMIER_LEAGUE");
            Class<?> scheduleType = loader.loadClass("com.eason.worldcup.model.MatchSchedule");

            List<Object> pair = new ArrayList<>(List.of(
                    fixture(scheduleType, premierLeague, "ODDS-MANCITY", LocalDate.of(2026, 12, 12),
                            LocalTime.of(20, 0), "Manchester City", "Arsenal",
                            "Manchester City", "Arsenal", null),
                    fixture(scheduleType, premierLeague, "PROVIDER-MANCITY-U21", LocalDate.of(2026, 12, 12),
                            LocalTime.of(20, 0), "Manchester City U21", "Arsenal",
                            "Manchester City U21", "Arsenal", "SPORTTERY-U21")));

            List<Object> updaterResult = productionDeduplicate(loader, "com.eason.worldcup.service.ClubCompetitionScheduleUpdater", pair);
            List<Object> repositoryResult = productionDeduplicate(loader, "com.eason.worldcup.service.DataRepository", pair);
            System.out.printf("ROUND4_FALSE_POSITIVE updaterCount=%d updaterIds=%s repositoryCount=%d repositoryIds=%s%n",
                    updaterResult.size(), matchIds(scheduleType, updaterResult),
                    repositoryResult.size(), matchIds(scheduleType, repositoryResult));

            assertEquals(1, updaterResult.size(),
                    "diagnostic: substring similarity currently collapses Manchester City and Manchester City U21");
            assertEquals(1, repositoryResult.size(),
                    "diagnostic: substring similarity currently collapses Manchester City and Manchester City U21");
        }
    }

    @Test
    void fourthRoundReversedHomeAwayAndCompetitionBoundaryAreMeasuredSeparately() throws Exception {
        try (ProductionApplicationClassLoader loader = productionLoader()) {
            Class<?> competitionType = loader.loadClass("com.eason.worldcup.model.Competition");
            Object bundesliga = enumValue(competitionType, "BUNDESLIGA");
            Object laLiga = enumValue(competitionType, "LA_LIGA");
            Class<?> scheduleType = loader.loadClass("com.eason.worldcup.model.MatchSchedule");

            List<Object> reversed = new ArrayList<>(List.of(
                    fixture(scheduleType, bundesliga, "PROVIDER-HOME-AWAY", LocalDate.of(2026, 12, 12),
                            LocalTime.of(3, 30), "汉堡", "沙尔克04", "Hamburger SV", "Schalke 04", null),
                    fixture(scheduleType, bundesliga, "ODDS-REVERSED", LocalDate.of(2026, 12, 12),
                            LocalTime.of(3, 30), "沙尔克04", "汉堡", "Schalke 04", "Hamburger SV", null)));
            List<Object> updaterReversed = productionDeduplicate(loader, "com.eason.worldcup.service.ClubCompetitionScheduleUpdater", reversed);
            List<Object> repositoryReversed = productionDeduplicate(loader, "com.eason.worldcup.service.DataRepository", reversed);

            List<Object> crossCompetition = new ArrayList<>(List.of(
                    fixture(scheduleType, bundesliga, "BUNDESLIGA-FIXTURE", LocalDate.of(2026, 12, 12),
                            LocalTime.of(3, 30), "汉堡", "沙尔克04", "Hamburger SV", "Schalke 04", null),
                    fixture(scheduleType, laLiga, "LALIGA-FIXTURE", LocalDate.of(2026, 12, 12),
                            LocalTime.of(3, 30), "汉堡", "沙尔克04", "Hamburger SV", "Schalke 04", null)));
            List<Object> updaterCross = productionDeduplicate(loader, "com.eason.worldcup.service.ClubCompetitionScheduleUpdater", crossCompetition);
            List<Object> repositoryCross = productionDeduplicate(loader, "com.eason.worldcup.service.DataRepository", crossCompetition);

            System.out.printf("ROUND4_REVERSED updaterCount=%d repositoryCount=%d; CROSS_COMP updaterCount=%d repositoryCount=%d%n",
                    updaterReversed.size(), repositoryReversed.size(), updaterCross.size(), repositoryCross.size());
            assertEquals(1, updaterReversed.size(), "diagnostic: updater treats reversed home/away as the same fixture");
            assertEquals(1, repositoryReversed.size(), "diagnostic: repository treats reversed home/away as the same fixture");
            assertEquals(2, updaterCross.size(), "different competition enum values must not collapse");
            assertEquals(2, repositoryCross.size(), "different competition enum values must not collapse");
        }
    }

    @Test
    void fourthRoundDateAndKickoffBoundariesShowDeduplicationIsNotTimeAwareMatching() throws Exception {
        try (ProductionApplicationClassLoader loader = productionLoader()) {
            Class<?> competitionType = loader.loadClass("com.eason.worldcup.model.Competition");
            Object bundesliga = enumValue(competitionType, "BUNDESLIGA");
            Class<?> scheduleType = loader.loadClass("com.eason.worldcup.model.MatchSchedule");

            List<Object> oneDayApart = new ArrayList<>(List.of(
                    fixture(scheduleType, bundesliga, "FIXTURE-DAY-12", LocalDate.of(2026, 12, 12),
                            LocalTime.of(3, 30), "汉堡", "沙尔克04", "Hamburger SV", "Schalke 04", null),
                    fixture(scheduleType, bundesliga, "FIXTURE-DAY-13", LocalDate.of(2026, 12, 13),
                            LocalTime.of(19, 30), "汉堡", "沙尔克04", "Hamburger SV", "Schalke 04", null)));
            List<Object> twoDaysApart = new ArrayList<>(List.of(
                    fixture(scheduleType, bundesliga, "FIXTURE-DAY-12", LocalDate.of(2026, 12, 12),
                            LocalTime.of(3, 30), "汉堡", "沙尔克04", "Hamburger SV", "Schalke 04", null),
                    fixture(scheduleType, bundesliga, "FIXTURE-DAY-14", LocalDate.of(2026, 12, 14),
                            LocalTime.of(19, 30), "汉堡", "沙尔克04", "Hamburger SV", "Schalke 04", null)));
            List<Object> differentKickoffs = new ArrayList<>(List.of(
                    fixture(scheduleType, bundesliga, "FIXTURE-0330", LocalDate.of(2026, 12, 12),
                            LocalTime.of(3, 30), "汉堡", "沙尔克04", "Hamburger SV", "Schalke 04", null),
                    fixture(scheduleType, bundesliga, "FIXTURE-1930", LocalDate.of(2026, 12, 12),
                            LocalTime.of(19, 30), "汉堡", "沙尔克04", "Hamburger SV", "Schalke 04", null)));

            for (String type : List.of("com.eason.worldcup.service.ClubCompetitionScheduleUpdater",
                    "com.eason.worldcup.service.DataRepository")) {
                List<Object> day1 = productionDeduplicate(loader, type, cloneFixtures(scheduleType, oneDayApart));
                List<Object> day2 = productionDeduplicate(loader, type, cloneFixtures(scheduleType, twoDaysApart));
                List<Object> kickoff = productionDeduplicate(loader, type, cloneFixtures(scheduleType, differentKickoffs));
                System.out.printf("ROUND4_TIME class=%s oneDayApart=%d twoDaysApart=%d sameDayDifferentKickoff=%d%n",
                        type.substring(type.lastIndexOf('.') + 1), day1.size(), day2.size(), kickoff.size());
                assertEquals(1, day1.size(), "adjacent calendar day is treated as duplicate");
                assertEquals(2, day2.size(), "two calendar days apart must remain separate");
                assertEquals(1, kickoff.size(), "same-day kickoff difference is not part of the fixture identity");
            }
        }
    }

    @Test
    void fourthRoundMultipleCandidatesAreNotRejectedAndDeduplicatorsChooseDifferentIds() throws Exception {
        try (ProductionApplicationClassLoader loader = productionLoader()) {
            Class<?> competitionType = loader.loadClass("com.eason.worldcup.model.Competition");
            Object bundesliga = enumValue(competitionType, "BUNDESLIGA");
            Class<?> scheduleType = loader.loadClass("com.eason.worldcup.model.MatchSchedule");

            List<Object> ambiguous = new ArrayList<>(List.of(
                    fixture(scheduleType, bundesliga, "ODDS-SOURCE", LocalDate.of(2026, 12, 12),
                            LocalTime.of(3, 30), "汉堡", "沙尔克04", "Hamburger SV", "Schalke 04", null),
                    fixture(scheduleType, bundesliga, "CANDIDATE-A", LocalDate.of(2026, 12, 12),
                            LocalTime.of(3, 30), "汉堡", "沙尔克04", "Hamburger SV", "Schalke 04", null),
                    fixture(scheduleType, bundesliga, "CANDIDATE-B", LocalDate.of(2026, 12, 12),
                            LocalTime.of(19, 30), "汉堡", "沙尔克04", "Hamburger SV", "Schalke 04", null)));

            List<Object> updaterResult = productionDeduplicate(loader, "com.eason.worldcup.service.ClubCompetitionScheduleUpdater", cloneFixtures(scheduleType, ambiguous));
            List<Object> repositoryResult = productionDeduplicate(loader, "com.eason.worldcup.service.DataRepository", cloneFixtures(scheduleType, ambiguous));
            System.out.printf("ROUND4_AMBIGUOUS updaterCount=%d updaterIds=%s repositoryCount=%d repositoryIds=%s%n",
                    updaterResult.size(), matchIds(scheduleType, updaterResult),
                    repositoryResult.size(), matchIds(scheduleType, repositoryResult));

            assertEquals(1, updaterResult.size(),
                    "diagnostic: the updater collapses multiple same-team/date candidates rather than refusing an ambiguous association");
            assertEquals(1, repositoryResult.size(),
                    "diagnostic: the repository collapses multiple same-team/date candidates rather than refusing an ambiguous association");
            assertEquals("CANDIDATE-B", matchId(scheduleType, updaterResult.get(0)),
                    "updater tie-breaker prefers the later candidate");
            assertEquals("ODDS-SOURCE", matchId(scheduleType, repositoryResult.get(0)),
                    "repository tie-breaker retains the first equal-quality candidate");
        }
    }

    private static Object fixture(
            Class<?> scheduleType, Object competition, String id, LocalDate date, LocalTime kickoff,
            String homeCn, String awayCn, String homeEn, String awayEn, String sportteryId) throws Exception {
        Object schedule = scheduled(scheduleType, competition, id, homeCn, awayCn, false);
        scheduleType.getMethod("setMatchDate", LocalDate.class).invoke(schedule, date);
        scheduleType.getMethod("setKickoffTime", LocalTime.class).invoke(schedule, kickoff);
        scheduleType.getMethod("setHomeTeamEn", String.class).invoke(schedule, homeEn);
        scheduleType.getMethod("setAwayTeamEn", String.class).invoke(schedule, awayEn);
        scheduleType.getMethod("setHomeTeamCn", String.class).invoke(schedule, homeCn);
        scheduleType.getMethod("setAwayTeamCn", String.class).invoke(schedule, awayCn);
        if (sportteryId != null) {
            scheduleType.getMethod("setSportteryMatchId", String.class).invoke(schedule, sportteryId);
        }
        return schedule;
    }

    private static List<Object> productionDeduplicate(
            ProductionApplicationClassLoader loader, String className, List<Object> schedules) throws Exception {
        Class<?> type = loader.loadClass(className);
        Object instance;
        if (className.endsWith("ClubCompetitionScheduleUpdater")) {
            instance = type.getConstructor(ObjectMapper.class).newInstance(new ObjectMapper());
        } else {
            var constructor = type.getConstructors()[0];
            instance = constructor.newInstance(new Object[constructor.getParameterCount()]);
        }
        var method = type.getDeclaredMethod("deduplicateSchedulesByFixture", List.class);
        method.setAccessible(true);
        @SuppressWarnings("unchecked")
        List<Object> result = (List<Object>) method.invoke(instance, schedules);
        return result;
    }

    private static List<Object> cloneFixtures(Class<?> scheduleType, List<Object> fixtures) throws Exception {
        List<Object> copies = new ArrayList<>();
        for (Object fixture : fixtures) {
            copies.add(scheduleType.getConstructor().newInstance());
            Object copy = copies.get(copies.size() - 1);
            for (String field : List.of("competition", "matchId", "matchDate", "kickoffTime", "groupName",
                    "homeTeamCn", "awayTeamCn", "homeTeamEn", "awayTeamEn", "status", "sportteryMatchId")) {
                String suffix = Character.toUpperCase(field.charAt(0)) + field.substring(1);
                var getter = scheduleType.getMethod("get" + suffix);
                var setter = scheduleType.getMethod("set" + suffix, getter.getReturnType());
                setter.invoke(copy, getter.invoke(fixture));
            }
        }
        return copies;
    }

    private static String matchId(Class<?> scheduleType, Object fixture) throws Exception {
        return (String) scheduleType.getMethod("getMatchId").invoke(fixture);
    }

    private static List<String> matchIds(Class<?> scheduleType, List<Object> fixtures) {
        try {
            List<String> ids = new ArrayList<>();
            for (Object fixture : fixtures) ids.add(matchId(scheduleType, fixture));
            return ids;
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

}
