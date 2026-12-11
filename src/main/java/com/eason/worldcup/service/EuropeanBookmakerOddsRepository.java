package com.eason.worldcup.service;

import com.eason.worldcup.integration.oddsharvester.OddsHarvesterJsonAdapter.MatchOdds;
import com.eason.worldcup.model.Competition;
import com.eason.worldcup.model.EuropeanBookmakerOdds;
import com.eason.worldcup.model.MatchSchedule;
import org.springframework.stereotype.Component;

import java.text.Normalizer;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

/**
 * In-memory, replaceable snapshot of European bookmaker quotes.
 * It never mutates MatchSchedule or any Sporttery market field.
 */
@Component
public class EuropeanBookmakerOddsRepository {
    private static final ZoneId APP_ZONE = ZoneId.of("Asia/Shanghai");
    private static final Duration KICKOFF_TOLERANCE = Duration.ofMinutes(90);

    private final AtomicReference<Map<String, List<EuropeanBookmakerOdds>>> byMatchId =
            new AtomicReference<>(Map.of());
    private volatile List<UnmatchedFixture> unmatchedFixtures = List.of();

    public synchronized ImportSummary replace(List<MatchOdds> sourceMatches, List<MatchSchedule> schedules) {
        if (sourceMatches == null || sourceMatches.isEmpty()) {
            throw new IllegalArgumentException("Refusing to replace the European odds snapshot with empty input");
        }
        if (schedules == null || schedules.isEmpty()) {
            throw new IllegalArgumentException("Refusing to import European odds without local fixtures");
        }
        List<MatchOdds> input = List.copyOf(sourceMatches);
        Map<String, List<EuropeanBookmakerOdds>> next = new LinkedHashMap<>();
        List<UnmatchedFixture> unmatched = new ArrayList<>();
        Set<String> seenSourceFixtures = new HashSet<>();
        int matchedFixtures = 0;
        int quoteCount = 0;
        int duplicateFixtures = 0;
        int duplicateQuotes = 0;

        for (MatchOdds source : input) {
            if (source == null) {
                unmatched.add(new UnmatchedFixture(null, "NULL_SOURCE_FIXTURE", 0));
                continue;
            }
            String sourceKey = sourceFixtureKey(source);
            if (!seenSourceFixtures.add(sourceKey)) {
                duplicateFixtures++;
                continue;
            }

            List<MatchSchedule> candidates = schedules.stream()
                    .filter(fixture -> sameFixture(source, fixture))
                    .toList();
            if (candidates.size() != 1) {
                unmatched.add(new UnmatchedFixture(source,
                        candidates.isEmpty() ? "NO_UNIQUE_FIXTURE_MATCH" : "AMBIGUOUS_FIXTURE_MATCH",
                        candidates.size()));
                continue;
            }
            MatchSchedule fixture = candidates.get(0);
            if (fixture.getMatchId() == null || fixture.getMatchId().isBlank()) {
                unmatched.add(new UnmatchedFixture(source, "LOCAL_FIXTURE_MISSING_ID", 1));
                continue;
            }
            matchedFixtures++;
            List<EuropeanBookmakerOdds> quotes = next.computeIfAbsent(
                    fixture.getMatchId(), ignored -> new ArrayList<>());
            Set<String> seenBookmakers = quotes.stream()
                    .map(quote -> normalize(quote.bookmaker()))
                    .collect(Collectors.toCollection(HashSet::new));
            for (var bookmaker : source.bookmakers()) {
                if (bookmaker == null || bookmaker.bookmaker() == null || bookmaker.bookmaker().isBlank()) {
                    unmatched.add(new UnmatchedFixture(source, "BOOKMAKER_NAME_MISSING", 1));
                    continue;
                }
                String bookmakerKey = normalize(bookmaker.bookmaker());
                if (!seenBookmakers.add(bookmakerKey)) {
                    duplicateQuotes++;
                    continue;
                }
                quotes.add(new EuropeanBookmakerOdds(
                        fixture.getMatchId(), source.eventId(), source.matchLink(), source.league(),
                        source.homeTeam(), source.awayTeam(), source.kickoff(), source.collectedAt(),
                        bookmaker.bookmaker(), bookmaker.home(), bookmaker.draw(), bookmaker.away(),
                        bookmaker.blockedOutcomesJson(), bookmaker.rawJson(), source.rawJson()));
                quoteCount++;
            }
        }

        ImportSummary summary = new ImportSummary(input.size(), matchedFixtures, quoteCount, unmatched.size(),
                unmatched.stream().filter(item -> item.reason().equals("AMBIGUOUS_FIXTURE_MATCH")).count(),
                duplicateFixtures, duplicateQuotes);
        // An empty/zero-quote scrape is not a valid replacement snapshot.
        if (quoteCount == 0) {
            unmatchedFixtures = List.copyOf(unmatched);
            return summary;
        }
        Map<String, List<EuropeanBookmakerOdds>> immutable = next.entrySet().stream()
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey,
                        entry -> List.copyOf(entry.getValue())));
        // Publish only after the entire new snapshot has been validated and built.
        byMatchId.set(immutable);
        unmatchedFixtures = List.copyOf(unmatched);
        return summary;
    }

    public List<EuropeanBookmakerOdds> findByMatchId(String matchId) {
        if (matchId == null || matchId.isBlank()) return List.of();
        return byMatchId.get().getOrDefault(matchId, List.of());
    }

    public List<UnmatchedFixture> getUnmatchedFixtures() {
        return unmatchedFixtures;
    }

    private boolean sameFixture(MatchOdds source, MatchSchedule fixture) {
        if (source == null || fixture == null || fixture.getMatchDate() == null
                || fixture.getKickoffTime() == null || fixture.getCompetition() == null) return false;
        if (!matchesCompetition(source.league(), fixture.getCompetition())) return false;
        if (!normalize(source.homeTeam()).equals(normalize(firstNonBlank(
                fixture.getHomeTeamEn(), fixture.getHomeTeamCn())))) return false;
        if (!normalize(source.awayTeam()).equals(normalize(firstNonBlank(
                fixture.getAwayTeamEn(), fixture.getAwayTeamCn())))) return false;
        LocalDateTime sourceKickoff = parseKickoff(source.kickoff());
        if (sourceKickoff == null) return false;
        LocalDateTime localKickoff = LocalDateTime.of(fixture.getMatchDate(), fixture.getKickoffTime());
        return Duration.between(localKickoff, sourceKickoff).abs().compareTo(KICKOFF_TOLERANCE) <= 0;
    }

    private boolean matchesCompetition(String sourceLeague, Competition competition) {
        String league = normalize(sourceLeague);
        if (league.isBlank()) return false;
        Set<String> aliases = switch (competition) {
            case CHAMPIONS_LEAGUE -> Set.of("championsleague", "uefachampionsleague", "ucl");
            case EUROPA_LEAGUE -> Set.of("europaleague", "uefaeuropaleague", "uel");
            case PREMIER_LEAGUE -> Set.of("premierleague", "englishpremierleague", "epl");
            case LA_LIGA -> Set.of("laliga", "spanishlaliga", "primera");
            case SERIE_A -> Set.of("seriea", "italianseriea");
            case BUNDESLIGA -> Set.of("bundesliga", "germanbundesliga");
            case LIGUE_1 -> Set.of("ligue1", "frenchligue1");
            case PRIMEIRA_LIGA -> Set.of("primeiraliga", "portugueseliga", "ligaportugal");
            case EREDIVISIE -> Set.of("eredivisie", "dutcheredivisie");
            case ARGENTINE_PRIMERA_DIVISION -> Set.of("argentineprimera", "argentineprimeradivision");
            case SWEDISH_ALLSVENSKAN -> Set.of("allsvenskan", "swedishallsvenskan");
            case FINNISH_VEIKKAUSLIIGA -> Set.of("veikkausliiga", "finnishveikkausliiga");
            case K_LEAGUE_1 -> Set.of("kleague1", "kleague");
            case SCOTTISH_FA_CUP -> Set.of("scottishfacup", "scottishcup");
            case WORLD_CUP -> Set.of("worldcup", "fifaworldcup");
            case EUROPEAN_CHAMPIONSHIP -> Set.of("europeanchampionship", "uefaeuro", "euro");
            case COPA_AMERICA -> Set.of("copaamerica");
            case INTERNATIONAL_OFFICIAL -> Set.of("internationalofficial");
            case INTERNATIONAL_FRIENDLY -> Set.of("internationalfriendly");
            case CLUB_WORLD_CUP -> Set.of("clubworldcup", "fifaclubworldcup");
            case CLUB_FRIENDLY -> Set.of("clubfriendly", "clubfriendlies");
            case CLUB_OFFICIAL_OTHER -> Set.of("clubofficialother");
        };
        return aliases.contains(league)
                || league.equals(normalize(competition.name()))
                || league.equals(normalize(competition.getDisplayName()));
    }

    private String sourceFixtureKey(MatchOdds source) {
        if (source.eventId() != null && !source.eventId().isBlank()) {
            return "event:" + normalize(source.eventId());
        }
        if (source.matchLink() != null && !source.matchLink().isBlank()) {
            return "link:" + normalize(source.matchLink());
        }
        return "fixture:" + normalize(source.league()) + ":"
                + normalize(source.homeTeam()) + ":" + normalize(source.awayTeam()) + ":"
                + String.valueOf(source.kickoff()).trim();
    }

    private LocalDateTime parseKickoff(String value) {
        if (value == null || value.isBlank()) return null;
        String text = value.trim();
        try {
            String offsetText = text.endsWith(" UTC")
                    ? text.substring(0, text.length() - 4).replace(" ", "T") + "Z"
                    : text;
            return OffsetDateTime.parse(offsetText)
                    .atZoneSameInstant(APP_ZONE).toLocalDateTime();
        } catch (DateTimeParseException ignored) {
            try {
                return LocalDateTime.parse(text, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
            } catch (DateTimeParseException ignoredAgain) {
                return null;
            }
        }
    }

    private String normalize(String value) {
        if (value == null) return "";
        return Normalizer.normalize(value.trim(), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]", "");
    }

    private String firstNonBlank(String first, String second) {
        return first == null || first.isBlank() ? (second == null ? "" : second) : first;
    }

    public record ImportSummary(int sourceFixtures, int matchedFixtures, int importedQuotes,
                                int unmatchedFixtures, long ambiguousFixtures,
                                int duplicateFixtures, int duplicateQuotes) { }

    public record UnmatchedFixture(MatchOdds source, String reason, int candidateCount) { }
}
