package com.eason.worldcup.integration.oddsharvester;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class OddsMovementAnalyzerTest {
    private final OddsMovementAnalyzer analyzer = new OddsMovementAnalyzer();

    @Test
    void qualifiesThreeOfFourWhenTwoOutcomesPersistAboveTwentyPercentForSeventyPercent() {
        var result = analyzer.analyze(series(4, 10, 7, true));
        assertEquals(OddsMovementAnalyzer.Status.QUALIFIED, result.status());
        assertEquals(OddsMovementAnalyzer.Direction.AWAY, result.direction());
        assertEquals(4, result.votes().get(OddsMovementAnalyzer.Direction.AWAY));
        assertEquals(List.of("Betclic",
                "Bets.io"), result.earliestTwo());
    }

    @Test
    void rejectsMoreThanFourSelectedCoreBookmakersInsteadOfSilentlyTruncating() {
        List<OddsMovementAnalyzer.BookmakerSeries> books = new ArrayList<>(series(4, 10, 10, true));
        var first = books.get(0);
        books.add(new OddsMovementAnalyzer.BookmakerSeries("Pinnacle", true,
                Instant.parse("2026-01-01T00:04:00Z"), first.openingOdds(), first.observations()));

        var result = analyzer.analyze(books);

        assertEquals(OddsMovementAnalyzer.Status.INSUFFICIENT_DATA, result.status());
        assertEquals("MORE_THAN_FOUR_CORE_BOOKMAKERS_SUPPLIED", result.reason());
        assertTrue(result.bookmakers().isEmpty());
    }

    @Test
    void discoversThreeQualifiedTargetBookmakersWithoutFixedProviderAllowlist() {
        var result = analyzer.analyze(series(3, 10, 10, true));
        assertEquals(OddsMovementAnalyzer.Status.QUALIFIED, result.status());
        assertEquals(3, result.votes().get(OddsMovementAnalyzer.Direction.AWAY));
        assertEquals(List.of("Betclic", "Bets.io", "bwin"),
                result.bookmakers().stream().map(OddsMovementAnalyzer.BookmakerEvaluation::bookmaker).toList());
    }

    @Test
    void rejectsDuplicateProviderNamesAfterCaseAndWhitespaceNormalization() {
        List<OddsMovementAnalyzer.BookmakerSeries> books = new ArrayList<>(series(3, 10, 10, true));
        var first = books.get(0);
        books.add(new OddsMovementAnalyzer.BookmakerSeries("  betclic  ", true,
                first.actualOpeningAt(), first.openingOdds(), first.observations()));
        var result = analyzer.analyze(books);
        assertEquals(OddsMovementAnalyzer.Status.INSUFFICIENT_DATA, result.status());
        assertTrue(result.bookmakers().stream().anyMatch(book ->
                book.reason().equals("DUPLICATE_BOOKMAKER_IDENTITY_AFTER_NORMALIZATION")));
    }

    @Test
    void rejectsSixOfTenNodesBecausePersistenceIsBelowSeventyPercent() {
        var result = analyzer.analyze(series(4, 10, 6, true));
        assertEquals(OddsMovementAnalyzer.Status.MOVEMENT_NOT_QUALIFIED, result.status());
    }

    @Test
    void requiresAtLeastThreeValidBookmakers() {
        var result = analyzer.analyze(series(2, 10, 10, true));
        assertEquals(OddsMovementAnalyzer.Status.INSUFFICIENT_DATA, result.status());
    }

    @Test
    void refusesUnverifiedRealOpeningTimeInsteadOfUsingFirstCapture() {
        var result = analyzer.analyze(series(4, 10, 10, false));
        assertEquals(OddsMovementAnalyzer.Status.OPENING_TIME_UNVERIFIED, result.status());
    }

    @Test
    void permitsThreeQualifiedBooksWhenFourthOpeningCannotBeVerified() {
        List<OddsMovementAnalyzer.BookmakerSeries> books = new ArrayList<>(series(4, 10, 10, true));
        var fourth = books.get(3);
        books.set(3, new OddsMovementAnalyzer.BookmakerSeries(fourth.bookmaker(), false,
                null, fourth.openingOdds(), fourth.observations()));
        var result = analyzer.analyze(books);
        assertEquals(OddsMovementAnalyzer.Status.QUALIFIED, result.status());
        assertEquals(3, result.votes().get(OddsMovementAnalyzer.Direction.AWAY));
    }

    @Test
    void earliestTwoActualOpenersHavePriorityAndConflictAborts() {
        List<OddsMovementAnalyzer.BookmakerSeries> books = new ArrayList<>(series(4, 10, 10, true));
        var fourth = books.get(3);
        books.set(3, new OddsMovementAnalyzer.BookmakerSeries(fourth.bookmaker(), true,
                Instant.parse("2026-01-01T00:00:30Z"), fourth.openingOdds(),
                List.of(new OddsMovementAnalyzer.Observation(Instant.parse("2026-01-02T00:00:00Z"),
                        oddsFromProbabilities("0.30", "0.50", "0.20")))));
        var result = analyzer.analyze(books);
        assertEquals(OddsMovementAnalyzer.Status.EARLIEST_OPENERS_CONFLICT, result.status());
    }

    @Test
    void refusesToInventDirectionWhenTwoOutcomesShareTheLargestAbsoluteProbabilityMovement() {
        List<OddsMovementAnalyzer.BookmakerSeries> books = new ArrayList<>();
        var names = List.of("Betclic", "Bets.io", "bwin", "Unibet");
        for (int b = 0; b < 4; b++) {
            books.add(new OddsMovementAnalyzer.BookmakerSeries(names.get(b), true,
                    Instant.parse("2026-01-01T00:00:00Z").plusSeconds(b * 60L),
                    oddsFromProbabilities("0.40", "0.25", "0.35"),
                    List.of(new OddsMovementAnalyzer.Observation(Instant.parse("2026-01-02T00:00:00Z"),
                            oddsFromProbabilities("0.52", "0.25", "0.23")))));
        }
        assertEquals(OddsMovementAnalyzer.Status.DIRECTION_UNRESOLVED, analyzer.analyze(books).status());
    }

    @Test
    void choosesDirectionByMaximumAbsoluteProbabilityChangeRatherThanRelativeChange() {
        List<OddsMovementAnalyzer.BookmakerSeries> books = new ArrayList<>();
        for (var bookmaker : List.of("Betclic", "Bets.io", "bwin", "Unibet")) {
            List<OddsMovementAnalyzer.Observation> nodes = new ArrayList<>();
            for (int n = 0; n < 10; n++) {
                nodes.add(new OddsMovementAnalyzer.Observation(
                        Instant.parse("2026-01-02T00:00:00Z").plusSeconds(n * 60L),
                        oddsFromProbabilities("0.13", "0.51", "0.36")));
            }
            books.add(new OddsMovementAnalyzer.BookmakerSeries(bookmaker, true,
                    Instant.parse("2026-01-01T00:00:00Z").plusSeconds(books.size() * 60L),
                    oddsFromProbabilities("0.10", "0.45", "0.45"), nodes));
        }
        var result = analyzer.analyze(books);
        assertEquals(OddsMovementAnalyzer.Status.QUALIFIED, result.status());
        assertEquals(OddsMovementAnalyzer.Direction.AWAY, result.direction());
    }

    @Test
    void rejectsAmbiguousTieAtSecondQualifiedOpeningTime() {
        List<OddsMovementAnalyzer.BookmakerSeries> books = new ArrayList<>(series(4, 10, 10, true));
        for (int i = 0; i < books.size(); i++) {
            var book = books.get(i);
            Instant opening = switch (i) {
                case 0 -> Instant.parse("2026-01-01T00:00:00Z");
                case 1, 2 -> Instant.parse("2026-01-01T00:01:00Z");
                default -> Instant.parse("2026-01-01T00:02:00Z");
            };
            books.set(i, new OddsMovementAnalyzer.BookmakerSeries(book.bookmaker(), true,
                    opening, book.openingOdds(), book.observations()));
        }
        var result = analyzer.analyze(books);
        assertEquals(OddsMovementAnalyzer.Status.DIRECTION_UNRESOLVED, result.status());
        assertEquals("TIED_OPENING_TIME_AT_SECOND_QUALIFIED_OPENER", result.reason());
        assertTrue(result.earliestTwo().isEmpty());
    }

    @Test
    void deduplicatesCaptureTimesAndExcludesPreOpeningAndUntimestampedNodes() {
        List<OddsMovementAnalyzer.BookmakerSeries> books = new ArrayList<>(series(4, 10, 7, true));
        for (int i = 0; i < books.size(); i++) {
            var book = books.get(i);
            List<OddsMovementAnalyzer.Observation> nodes = new ArrayList<>();
            nodes.add(new OddsMovementAnalyzer.Observation(
                    Instant.parse("2025-12-31T23:59:00Z"),
                    Map.of("1", bd("1.2"), "X", bd("8"), "2", bd("8"))));
            nodes.addAll(book.observations());
            nodes.add(book.observations().get(0)); // identical timestamp and odds: count once
            nodes.add(new OddsMovementAnalyzer.Observation(null,
                    Map.of("1", bd("1.2"), "X", bd("8"), "2", bd("8"))));
            books.set(i, new OddsMovementAnalyzer.BookmakerSeries(book.bookmaker(), true,
                    book.actualOpeningAt(), book.openingOdds(), nodes));
        }
        var result = analyzer.analyze(books);
        assertEquals(OddsMovementAnalyzer.Status.QUALIFIED, result.status());
        assertTrue(result.bookmakers().stream().filter(OddsMovementAnalyzer.BookmakerEvaluation::valid)
                .allMatch(book -> book.outcomes().stream().allMatch(outcome -> outcome.validNodes() == 10)));
    }

    @Test
    void directionUsesOnlyOutcomesThatPassTheSeventyPercentPersistenceGate() {
        List<OddsMovementAnalyzer.BookmakerSeries> books = new ArrayList<>();
        for (var bookmaker : List.of("Betclic", "Bets.io", "bwin", "Unibet")) {
            List<OddsMovementAnalyzer.Observation> nodes = new ArrayList<>();
            for (int n = 0; n < 10; n++) {
                Map<String, BigDecimal> odds;
                if (n < 7) odds = Map.of("1", bd("3.333333333333"), "X", bd("4"), "2", bd("2.222222222222"));
                else if (n == 7) odds = Map.of("1", bd("2"), "X", bd("1.1"), "2", bd("4"));
                else odds = Map.of("1", bd("2"), "X", bd("4"), "2", bd("4"));
                nodes.add(new OddsMovementAnalyzer.Observation(
                        Instant.parse("2026-01-02T00:00:00Z").plusSeconds(n * 60L), odds));
            }
            books.add(new OddsMovementAnalyzer.BookmakerSeries(bookmaker, true,
                    Instant.parse("2026-01-01T00:00:00Z").plusSeconds(books.size() * 60L),
                    Map.of("1", bd("2"), "X", bd("4"), "2", bd("4")), nodes));
        }
        var result = analyzer.analyze(books);
        assertEquals(OddsMovementAnalyzer.Status.QUALIFIED, result.status());
        assertEquals(OddsMovementAnalyzer.Direction.AWAY, result.direction());
        assertTrue(result.bookmakers().stream().allMatch(book -> book.outcomes().stream()
                .filter(outcome -> outcome.outcome().equals("X"))
                .noneMatch(OddsMovementAnalyzer.OutcomePersistence::passed)));
    }

    @Test
    void unqualifiedEarlierOpenerCannotVoteOrDisplaceQualifiedOpeningPriority() {
        List<OddsMovementAnalyzer.BookmakerSeries> books = new ArrayList<>(series(4, 10, 10, true));
        var unqualified = books.get(3);
        List<OddsMovementAnalyzer.Observation> weak = new ArrayList<>();
        for (int n = 0; n < 10; n++) {
            boolean changed = n < 6;
            weak.add(new OddsMovementAnalyzer.Observation(
                    Instant.parse("2026-01-02T00:00:00Z").plusSeconds(n * 60L),
                    changed ? Map.of("1", bd("3"), "X", bd("4"), "2", bd("1.5"))
                            : Map.of("1", bd("2"), "X", bd("4"), "2", bd("4"))));
        }
        books.set(3, new OddsMovementAnalyzer.BookmakerSeries(unqualified.bookmaker(), true,
                Instant.parse("2025-12-31T00:00:00Z"), unqualified.openingOdds(), weak));
        var result = analyzer.analyze(books);
        assertEquals(OddsMovementAnalyzer.Status.QUALIFIED, result.status());
        assertEquals(List.of("Betclic",
                "Bets.io"), result.earliestTwo());
        assertEquals(3, result.votes().get(OddsMovementAnalyzer.Direction.AWAY));
    }

    @Test
    void refusesDirectionWhenOnlyTwoValidProvidersHaveAUniqueDirection() {
        List<OddsMovementAnalyzer.BookmakerSeries> books = new ArrayList<>(series(2, 10, 10, true));
        List<OddsMovementAnalyzer.Observation> stationaryNodes = new ArrayList<>();
        for (int n = 0; n < 10; n++) {
            stationaryNodes.add(new OddsMovementAnalyzer.Observation(
                    Instant.parse("2026-01-02T00:00:00Z").plusSeconds(n * 60L),
                    oddsFromProbabilities("0.50", "0.25", "0.25")));
        }
        for (String bookmaker : List.of("bwin", "Unibet")) {
            books.add(new OddsMovementAnalyzer.BookmakerSeries(bookmaker, true,
                    Instant.parse("2026-01-01T00:02:00Z").plusSeconds(books.size() * 60L),
                    oddsFromProbabilities("0.50", "0.25", "0.25"), stationaryNodes));
        }

        var result = analyzer.analyze(books);

        assertEquals(OddsMovementAnalyzer.Status.DIRECTION_UNRESOLVED, result.status());
        assertEquals("FEWER_THAN_THREE_DIRECTIONAL_VOTES", result.reason());
        assertNull(result.direction());
        assertEquals(2, result.votes().get(OddsMovementAnalyzer.Direction.AWAY));
    }

    private static List<OddsMovementAnalyzer.BookmakerSeries> series(
            int count, int nodes, int changedNodes, boolean verified) {
        List<OddsMovementAnalyzer.BookmakerSeries> result = new ArrayList<>();
        var names = List.of("Betclic", "Bets.io", "bwin", "Unibet");
        for (int b = 0; b < count; b++) {
            List<OddsMovementAnalyzer.Observation> observations = new ArrayList<>();
            for (int n = 0; n < nodes; n++) {
                boolean changed = n < changedNodes;
                Map<String, BigDecimal> odds = changed
                        ? Map.of("1", bd("3"), "X", bd("4"), "2", bd("1.5"))
                        : Map.of("1", bd("2"), "X", bd("4"), "2", bd("4"));
                observations.add(new OddsMovementAnalyzer.Observation(
                        Instant.parse("2026-01-02T00:00:00Z").plusSeconds(n * 60L), odds));
            }
            result.add(new OddsMovementAnalyzer.BookmakerSeries(names.get(b), verified,
                    Instant.parse("2026-01-01T00:00:00Z").plusSeconds(b * 60L),
                    Map.of("1", bd("2"), "X", bd("4"), "2", bd("4")), observations));
        }
        return result;
    }

    private static Map<String, BigDecimal> oddsFromProbabilities(String home, String draw, String away) {
        return Map.of("1", BigDecimal.ONE.divide(bd(home), java.math.MathContext.DECIMAL128),
                "X", BigDecimal.ONE.divide(bd(draw), java.math.MathContext.DECIMAL128),
                "2", BigDecimal.ONE.divide(bd(away), java.math.MathContext.DECIMAL128));
    }

    @Test
    void rejectsTieBetweenExactlyTwoEarliestQualifiedOpeners() {
        List<OddsMovementAnalyzer.BookmakerSeries> books = new ArrayList<>(series(4, 10, 10, true));
        for (int i = 0; i < books.size(); i++) {
            var book = books.get(i);
            Instant opening = switch (i) {
                case 0, 1 -> Instant.parse("2026-01-01T00:00:00Z");
                case 2 -> Instant.parse("2026-01-01T00:01:00Z");
                default -> Instant.parse("2026-01-01T00:02:00Z");
            };
            books.set(i, new OddsMovementAnalyzer.BookmakerSeries(book.bookmaker(), true,
                    opening, book.openingOdds(), book.observations()));
        }

        var result = analyzer.analyze(books);

        assertEquals(OddsMovementAnalyzer.Status.DIRECTION_UNRESOLVED, result.status());
        assertEquals("TIED_OPENING_TIME_AT_SECOND_QUALIFIED_OPENER", result.reason());
        assertTrue(result.earliestTwo().isEmpty());
        assertNull(result.direction());
    }

    @Test
    void unqualifiedBookmakerCannotContributeDirectionVoteEvenWhenItHasOneOutcomeDirection() {
        List<OddsMovementAnalyzer.BookmakerSeries> books = new ArrayList<>(series(2, 10, 10, true));
        List<OddsMovementAnalyzer.Observation> oneOutcomeNodes = new ArrayList<>();
        List<OddsMovementAnalyzer.Observation> stationaryNodes = new ArrayList<>();
        for (int n = 0; n < 10; n++) {
            Instant capturedAt = Instant.parse("2026-01-02T00:00:00Z").plusSeconds(n * 60L);
            oneOutcomeNodes.add(new OddsMovementAnalyzer.Observation(capturedAt,
                    oddsFromProbabilities("0.45", "0.24", "0.31")));
            stationaryNodes.add(new OddsMovementAnalyzer.Observation(capturedAt,
                    oddsFromProbabilities("0.50", "0.25", "0.25")));
        }
        books.add(new OddsMovementAnalyzer.BookmakerSeries("bwin", true,
                Instant.parse("2026-01-01T00:02:00Z"),
                oddsFromProbabilities("0.50", "0.25", "0.25"), oneOutcomeNodes));
        books.add(new OddsMovementAnalyzer.BookmakerSeries("Unibet", true,
                Instant.parse("2026-01-01T00:03:00Z"),
                oddsFromProbabilities("0.50", "0.25", "0.25"), stationaryNodes));

        var result = analyzer.analyze(books);

        assertEquals(OddsMovementAnalyzer.Status.DIRECTION_UNRESOLVED, result.status());
        assertEquals("FEWER_THAN_THREE_DIRECTIONAL_VOTES", result.reason());
        assertNull(result.direction());
        assertEquals(2, result.votes().get(OddsMovementAnalyzer.Direction.AWAY));
        assertEquals(2, result.votes().values().stream().mapToInt(Integer::intValue).sum());
        var thirdBook = result.bookmakers().stream()
                .filter(book -> book.bookmaker().equals("bwin")).findFirst().orElseThrow();
        assertFalse(thirdBook.movementQualified());
        // The provider's diagnostic direction is retained, but it is not counted as a vote.
        assertEquals(OddsMovementAnalyzer.Direction.AWAY, thirdBook.direction());
        assertEquals(List.of("Betclic", "Bets.io"), result.earliestTwo());
    }

    private static BigDecimal bd(String value) { return new BigDecimal(value); }
}
