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

}
