package com.eason.worldcup.service;

import com.eason.worldcup.integration.oddsharvester.OddsHarvesterJsonAdapter.MatchOdds;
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
        List<MatchOdds> input = sourceMatches == null ? List.of() : List.copyOf(sourceMatches);
        List<MatchSchedule> fixtures = schedules == null ? List.of() : schedules;
        Map<String, List<EuropeanBookmakerOdds>> next = new LinkedHashMap<>();
        List<UnmatchedFixture> unmatched = new ArrayList<>();
        int matchedFixtures = 0;
        int quoteCount = 0;

        for (MatchOdds source : input) {
            List<MatchSchedule> candidates = fixtures.stream()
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
            for (var bookmaker : source.bookmakers()) {
                quotes.add(new EuropeanBookmakerOdds(
                        fixture.getMatchId(), source.eventId(), source.matchLink(), source.league(),
                        source.homeTeam(), source.awayTeam(), source.kickoff(), source.collectedAt(),
                        bookmaker.bookmaker(), bookmaker.home(), bookmaker.draw(), bookmaker.away(),
                        bookmaker.blockedOutcomesJson(), bookmaker.rawJson(), source.rawJson()));
                quoteCount++;
            }
        }

        Map<String, List<EuropeanBookmakerOdds>> immutable = next.entrySet().stream()
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey,
                        entry -> List.copyOf(entry.getValue())));
        byMatchId.set(immutable);
        unmatchedFixtures = List.copyOf(unmatched);
        return new ImportSummary(input.size(), matchedFixtures, quoteCount, unmatched.size(),
                unmatched.stream().filter(item -> item.reason().equals("AMBIGUOUS_FIXTURE_MATCH")).count());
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
                || fixture.getKickoffTime() == null) return false;
        if (!normalize(source.homeTeam()).equals(normalize(firstNonBlank(
                fixture.getHomeTeamEn(), fixture.getHomeTeamCn())))) return false;
        if (!normalize(source.awayTeam()).equals(normalize(firstNonBlank(
                fixture.getAwayTeamEn(), fixture.getAwayTeamCn())))) return false;
        LocalDateTime sourceKickoff = parseKickoff(source.kickoff());
        if (sourceKickoff == null) return false;
        LocalDateTime localKickoff = LocalDateTime.of(fixture.getMatchDate(), fixture.getKickoffTime());
        return Duration.between(localKickoff, sourceKickoff).abs().compareTo(KICKOFF_TOLERANCE) <= 0;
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
                                int unmatchedFixtures, long ambiguousFixtures) { }

    public record UnmatchedFixture(MatchOdds source, String reason, int candidateCount) { }
}
