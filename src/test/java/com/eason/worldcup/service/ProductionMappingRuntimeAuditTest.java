package com.eason.worldcup.service;

import com.eason.worldcup.model.Competition;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class ProductionMappingRuntimeAuditTest {
    private static final String RESOURCE = "data/team_name_mappings.csv";
    private static final Duration TOLERANCE = Duration.ofMinutes(90);
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void auditAllSourceTeamsUsingTranslatorLoadedFromProductionResources() throws Exception {
        Path sourcePath = Path.of(System.getProperty("oddsharvester.input", ""));
        Path schedulesPath = Path.of(System.getProperty("schedule.snapshot", "target/european-odds-gui-refresh-diagnostic/refreshed-schedules.json"));
        assertTrue(Files.isRegularFile(sourcePath), "OddsHarvester source JSON is required");
        assertTrue(Files.isRegularFile(schedulesPath), "GUI refresh schedule snapshot is required");

        Path productionClasses = Path.of("target/classes").toAbsolutePath();
        Path productionResource = Path.of("src/main/resources", RESOURCE);
        assertTrue(Files.isRegularFile(productionClasses.resolve(RESOURCE)), "compiled production mapping resource is missing");
        String sourceHash = sha256(Files.readAllBytes(productionResource));
        String runtimeHash = sha256(Files.readAllBytes(productionClasses.resolve(RESOURCE)));
        assertEquals(sourceHash, runtimeHash, "target/classes mapping resource must equal src/main/resources");

        try (ProductionResourceClassLoader loader = new ProductionResourceClassLoader(
                new URL[]{productionClasses.toUri().toURL()}, getClass().getClassLoader())) {
            URL resolved = loader.getResource(RESOURCE);
            assertNotNull(resolved, "isolated production classloader must resolve mapping resource");
            String resolvedHash;
            try (var in = resolved.openStream()) { resolvedHash = sha256(in.readAllBytes()); }
            assertEquals(sourceHash, resolvedHash, "translator classloader must resolve the production CSV");

            Class<?> translator = loader.loadClass("com.eason.worldcup.util.ClubTeamNameTranslator");
            var translate = translator.getMethod("translate", Competition.class, String.class);
            var hasMapping = translator.getMethod("hasMapping", Competition.class, String.class);

            JsonNode sourceRows = mapper.readTree(sourcePath.toFile());
            JsonNode scheduleRows = mapper.readTree(schedulesPath.toFile());
            assertTrue(sourceRows.isArray() && !sourceRows.isEmpty(), "source JSON must contain matches");
            assertTrue(scheduleRows.isArray() && !scheduleRows.isEmpty(), "schedule snapshot must contain fixtures");

            Map<String, Long> summary = new TreeMap<>();
            List<Map<String, Object>> matchResults = new ArrayList<>();
            Set<String> uniqueTeams = new TreeSet<>();
            int mappedTeamCount = 0;

            for (JsonNode row : sourceRows) {
                String home = text(row, "home_team");
                String away = text(row, "away_team");
                String league = first(text(row, "league_name"), text(row, "league"));
                String kickoffText = first(text(row, "match_date"), text(row, "kickoff"));
                Competition competition = competitionFor(league);
                uniqueTeams.add(home);
                uniqueTeams.add(away);
                boolean homeMapped = competition != null && (Boolean) hasMapping.invoke(null, competition, home);
                boolean awayMapped = competition != null && (Boolean) hasMapping.invoke(null, competition, away);
                if (homeMapped) mappedTeamCount++;
                if (awayMapped) mappedTeamCount++;

                String translatedHome = canonical((String) translate.invoke(null, competition, home));
                String translatedAway = canonical((String) translate.invoke(null, competition, away));
                LocalDateTime sourceKickoff = parseKickoff(kickoffText);
                List<Map<String, Object>> candidates = new ArrayList<>();

                for (JsonNode schedule : scheduleRows) {
                    if (competition == null || !competition.name().equals(text(schedule, "competition"))) continue;
                    String localHome = canonical((String) translate.invoke(null, competition, first(text(schedule, "homeTeamEn"), text(schedule, "homeTeamCn"))));
                    String localAway = canonical((String) translate.invoke(null, competition, first(text(schedule, "awayTeamEn"), text(schedule, "awayTeamCn"))));
                    boolean same = translatedHome.equals(localHome) && translatedAway.equals(localAway);
                    boolean reversed = translatedHome.equals(localAway) && translatedAway.equals(localHome);
                    if (!same && !reversed) continue;
                    LocalDateTime localKickoff = LocalDateTime.parse(text(schedule, "date") + "T" + text(schedule, "kickoff"));
                    long diff = sourceKickoff == null ? Long.MAX_VALUE : Duration.between(localKickoff, sourceKickoff).toMinutes();
                    Map<String, Object> candidate = new LinkedHashMap<>();
                    candidate.put("matchId", text(schedule, "matchId"));
                    candidate.put("direction", same ? "SAME_HOME_AWAY" : "REVERSED");
                    candidate.put("kickoffDifferenceMinutes", diff == Long.MAX_VALUE ? null : diff);
                    candidate.put("within90Minutes", diff != Long.MAX_VALUE && Math.abs(diff) <= TOLERANCE.toMinutes());
                    candidates.add(candidate);
                }

                long withinTolerance = candidates.stream().filter(c -> Boolean.TRUE.equals(c.get("within90Minutes"))).count();
                String status;
                if (competition == null) status = "UNSUPPORTED_COMPETITION";
                else if (sourceKickoff == null) status = "INVALID_KICKOFF";
                else if (withinTolerance == 1) status = "UNIQUE_CANDIDATE";
                else if (withinTolerance > 1) status = "AMBIGUOUS_CANDIDATES";
                else if (!candidates.isEmpty()) status = "KICKOFF_MISMATCH";
                else status = "NO_TEAM_PAIR";
                summary.merge(status, 1L, Long::sum);

                Map<String, Object> result = new LinkedHashMap<>();
                result.put("sourceMatch", home + " - " + away);
                result.put("league", league);
                result.put("competition", competition == null ? "" : competition.name());
                result.put("sourceKickoff", kickoffText);
                result.put("homeMappedByProductionTranslator", homeMapped);
                result.put("awayMappedByProductionTranslator", awayMapped);
                result.put("translatedHome", translatedHome);
                result.put("translatedAway", translatedAway);
                result.put("candidatePairs", candidates);
                result.put("status", status);
                matchResults.add(result);
            }

            Map<String, Object> report = new LinkedHashMap<>();
            report.put("auditMode", "isolated child-first ClubTeamNameTranslator using target/classes production CSV");
            report.put("productionCsvSha256", sourceHash);
            report.put("runtimeResolvedCsvSha256", resolvedHash);
            report.put("sourceMatchCount", sourceRows.size());
            report.put("uniqueSourceTeamCount", uniqueTeams.size());
            report.put("mappedSourceTeamOccurrences", mappedTeamCount);
            report.put("statusSummary", summary);
            report.put("matches", matchResults);
            Path output = Path.of("target/production-mapping-runtime-audit/report.json");
            Files.createDirectories(output.getParent());
            mapper.writerWithDefaultPrettyPrinter().writeValue(output.toFile(), report);
            System.out.printf(Locale.ROOT, "PRODUCTION_MAPPING_RUNTIME_AUDIT teams=%d mappedOccurrences=%d summary=%s report=%s%n",
                    uniqueTeams.size(), mappedTeamCount, summary, output);
            assertEquals(sourceRows.size(), matchResults.size());
            assertTrue(Files.size(output) > 0);
        }
    }


    @Test
    void auditProductionCompetitionAliasesAgainstOddsPortalVenueCountry() throws Exception {
        Path sourcePath = Path.of(System.getProperty("oddsharvester.input", ""));
        assertTrue(Files.isRegularFile(sourcePath), "OddsHarvester source JSON is required");
        JsonNode sourceRows = mapper.readTree(sourcePath.toFile());
        EuropeanBookmakerOddsRepository repository = new EuropeanBookmakerOddsRepository();
        var method = EuropeanBookmakerOddsRepository.class.getDeclaredMethod(
                "matchesCompetition", String.class, Competition.class);
        method.setAccessible(true);

        List<Map<String, Object>> rows = new ArrayList<>();
        Map<String, Long> summary = new TreeMap<>();
        for (JsonNode row : sourceRows) {
            String league = first(text(row, "league_name"), text(row, "league"));
            String country = text(row, "venue_country");
            List<String> candidates = new ArrayList<>();
            for (Competition competition : Competition.values()) {
                if ((Boolean) method.invoke(repository, league, competition)) {
                    candidates.add(competition.name());
                }
            }
            String status = candidates.isEmpty() ? "NO_PRODUCTION_COMPETITION_ALIAS"
                    : candidates.size() > 1 ? "AMBIGUOUS_PRODUCTION_COMPETITION_ALIAS"
                    : "SINGLE_PRODUCTION_COMPETITION_ALIAS";
            summary.merge(status, 1L, Long::sum);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("fixture", text(row, "home_team") + " - " + text(row, "away_team"));
            item.put("sourceLeague", league);
            item.put("venueCountryFromOriginalJson", country);
            item.put("productionCompetitionCandidates", candidates);
            item.put("status", status);
            item.put("adapterHasTypedCountryField", false);
            item.put("countryStillPresentInRawJson", !country.isBlank());
            rows.add(item);
        }

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("auditMode", "invoke actual EuropeanBookmakerOddsRepository.matchesCompetition via reflection");
        report.put("sourceMatchCount", sourceRows.size());
        report.put("summary", summary);
        report.put("matches", rows);
        Path output = Path.of("target/production-mapping-runtime-audit/competition-country-audit.json");
        Files.createDirectories(output.getParent());
        mapper.writerWithDefaultPrettyPrinter().writeValue(output.toFile(), report);
        System.out.printf(Locale.ROOT, "PRODUCTION_COMPETITION_COUNTRY_AUDIT matches=%d summary=%s report=%s%n",
                sourceRows.size(), summary, output);
        assertEquals(27, sourceRows.size(), "must audit the original 27 OddsHarvester matches");
        assertTrue(Files.size(output) > 0);
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isMissingNode() || value.isNull() ? "" : value.asText("");
    }

    private String first(String a, String b) { return a == null || a.isBlank() ? b : a; }

    private Competition competitionFor(String league) {
        String value = canonical(league);
        return switch (value) {
            case "PREMIERLEAGUE", "ENGLISHPREMIERLEAGUE", "EPL" -> Competition.PREMIER_LEAGUE;
            case "LALIGA", "SPANISHLALIGA", "PRIMERA" -> Competition.LA_LIGA;
            case "SERIEA", "ITALIANSERIEA" -> Competition.SERIE_A;
            case "BUNDESLIGA", "GERMANBUNDESLIGA" -> Competition.BUNDESLIGA;
            case "LIGUE1", "FRENCHLIGUE1" -> Competition.LIGUE_1;
            case "PRIMEIRALIGA", "PORTUGUESELIGA", "LIGAPORTUGAL" -> Competition.PRIMEIRA_LIGA;
            case "EREDIVISIE", "DUTCHEREDIVISIE" -> Competition.EREDIVISIE;
            case "CHAMPIONSLEAGUE", "UEFACHAMPIONSLEAGUE", "UCL" -> Competition.CHAMPIONS_LEAGUE;
            case "EUROPALEAGUE", "UEFAEUROPALEAGUE", "UEL" -> Competition.EUROPA_LEAGUE;
            case "ALLSVENSKAN", "SWEDISHALLSVENSKAN" -> Competition.SWEDISH_ALLSVENSKAN;
            case "VEIKKAUSLIIGA", "FINNISHVEIKKAUSLIIGA" -> Competition.FINNISH_VEIKKAUSLIIGA;
            case "KLEAGUE1", "KLEAGUE" -> Competition.K_LEAGUE_1;
            case "SCOTTISHFACUP", "SCOTTISHCUP" -> Competition.SCOTTISH_FA_CUP;
            default -> null;
        };
    }

    private LocalDateTime parseKickoff(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            String normalized = value.endsWith(" UTC") ? value.substring(0, value.length() - 4).replace(" ", "T") + "Z" : value;
            return OffsetDateTime.parse(normalized).atZoneSameInstant(ZoneId.of("Asia/Shanghai")).toLocalDateTime();
        } catch (RuntimeException ignored) {
            try { return LocalDateTime.parse(value, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")); }
            catch (RuntimeException alsoIgnored) { return null; }
        }
    }

    private String canonical(String value) {
        return java.text.Normalizer.normalize(value == null ? "" : value, java.text.Normalizer.Form.NFKD)
                .replaceAll("\\p{M}", "").toUpperCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
    }

    private String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static final class ProductionResourceClassLoader extends URLClassLoader {
        private static final String TRANSLATOR = "com.eason.worldcup.util.ClubTeamNameTranslator";
        ProductionResourceClassLoader(URL[] urls, ClassLoader parent) { super(urls, parent); }

        @Override
        public URL getResource(String name) {
            if (RESOURCE.equals(name)) {
                URL production = findResource(name);
                if (production != null) return production;
            }
            return super.getResource(name);
        }

        @Override
        protected synchronized Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!TRANSLATOR.equals(name) && !name.startsWith(TRANSLATOR + "$")) return super.loadClass(name, resolve);
            Class<?> loaded = findLoadedClass(name);
            if (loaded == null) {
                try { loaded = findClass(name); }
                catch (ClassNotFoundException ignored) { loaded = super.loadClass(name, false); }
            }
            if (resolve) resolveClass(loaded);
            return loaded;
        }
    }
}

// Diagnostic workflow trigger marker; no production code or behavior changes.
