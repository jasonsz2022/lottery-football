package com.eason.worldcup.integration.oddsharvester;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure, offline implementation of the agreed 1X2 movement rule.
 * No network, persistence, scheduling, or production wiring is performed here. Instant values\n * must already be timezone-normalized from verified evidence; timezone-naive source\n * timestamps must never be interpreted as UTC by this analyzer.
 */
public final class OddsMovementAnalyzer {
    private static final MathContext MC = MathContext.DECIMAL128;
    private static final BigDecimal ONE = BigDecimal.ONE;
    private static final BigDecimal CHANGE_THRESHOLD = new BigDecimal("0.20");
    private static final BigDecimal PERSISTENCE_THRESHOLD = new BigDecimal("0.70");
    private static final List<String> OUTCOMES = List.of("1", "X", "2");

    public enum Direction { HOME, DRAW, AWAY }
    public enum Status {
        QUALIFIED, INSUFFICIENT_DATA, OPENING_TIME_UNVERIFIED,
        MOVEMENT_NOT_QUALIFIED, EARLIEST_OPENERS_CONFLICT, DIRECTION_SPLIT, DIRECTION_UNRESOLVED
    }

    public record Observation(Instant capturedAt, Map<String, BigDecimal> odds) {
        public Observation {
            odds = odds == null ? Map.of() : Map.copyOf(odds);
        }
    }

    public record BookmakerSeries(
            String bookmaker,
            boolean openingTimeVerified,
            Instant actualOpeningAt,
            Map<String, BigDecimal> openingOdds,
            List<Observation> observations) {
        public BookmakerSeries {
            openingOdds = openingOdds == null ? Map.of() : Map.copyOf(openingOdds);
            observations = observations == null ? List.of() : List.copyOf(observations);
        }
    }

    public record OutcomePersistence(String outcome, int validNodes, int changedNodes,
                                     BigDecimal persistenceRatio, boolean passed) { }

    public record BookmakerEvaluation(String bookmaker, boolean valid,
                                      boolean movementQualified, Direction direction,
                                      List<OutcomePersistence> outcomes,
                                      String reason, Instant actualOpeningAt) {
        public BookmakerEvaluation {
            outcomes = outcomes == null ? List.of() : List.copyOf(outcomes);
        }
    }

    public record Evaluation(Status status, Direction direction,
                             List<BookmakerEvaluation> bookmakers,
                             List<String> earliestTwo, Map<Direction, Integer> votes,
                             String reason) {
        public Evaluation {
            bookmakers = List.copyOf(bookmakers);
            earliestTwo = List.copyOf(earliestTwo);
            votes = Map.copyOf(votes);
        }
    }

    public Evaluation analyze(List<BookmakerSeries> input) {
        if (input == null) throw new IllegalArgumentException("input must not be null");
        // The caller selects the core providers (normally by coverage); this analyzer
        // accepts at most four and never silently truncates or reorders that selection.
        // Coverage ranking and provider selection remain the caller's responsibility.
        long distinctProviders = input.stream()
                .filter(series -> series != null && series.bookmaker() != null && !series.bookmaker().isBlank())
                .map(series -> normalizeBookmakerKey(series.bookmaker()))
                .distinct().count();
        if (distinctProviders > 4) {
            return result(Status.INSUFFICIENT_DATA, null, List.of(), List.of(), Map.of(),
                    "MORE_THAN_FOUR_CORE_BOOKMAKERS_SUPPLIED");
        }
        Map<String, BookmakerSeries> byBook = new LinkedHashMap<>();
        Set<String> duplicateKeys = new HashSet<>();
        for (BookmakerSeries series : input) {
            if (series == null || series.bookmaker() == null || series.bookmaker().isBlank()) continue;
            String key = normalizeBookmakerKey(series.bookmaker());
            if (duplicateKeys.contains(key)) continue;
            if (byBook.putIfAbsent(key, series) != null) {
                byBook.remove(key);
                duplicateKeys.add(key);
            }
        }
        List<BookmakerEvaluation> evaluated = new ArrayList<>();
        byBook.values().stream().map(this::evaluateBookmaker).forEach(evaluated::add);
        duplicateKeys.forEach(key -> evaluated.add(invalid(key, "DUPLICATE_BOOKMAKER_IDENTITY_AFTER_NORMALIZATION")));
        evaluated.sort(Comparator.comparing(BookmakerEvaluation::bookmaker, String.CASE_INSENSITIVE_ORDER));

        List<BookmakerEvaluation> valid = evaluated.stream().filter(BookmakerEvaluation::valid).toList();
        if (valid.size() < 3) {
            boolean unverified = evaluated.stream()
                    .anyMatch(v -> "OPENING_TIME_UNVERIFIED".equals(v.reason()));
            return result(unverified ? Status.OPENING_TIME_UNVERIFIED : Status.INSUFFICIENT_DATA,
                    null, evaluated, List.of(), Map.of(),
                    unverified ? "FEWER_THAN_THREE_BOOKMAKERS_WITH_VERIFIED_REAL_OPENINGS"
                            : "FEWER_THAN_THREE_VALID_BOOKMAKERS");
        }

        long qualifiedCount = valid.stream().filter(BookmakerEvaluation::movementQualified).count();
        if (qualifiedCount < 2) return result(Status.MOVEMENT_NOT_QUALIFIED, null, evaluated, List.of(), Map.of(),
                "FEWER_THAN_TWO_BOOKMAKERS_PASS_MOVEMENT_QUALIFICATION");

        // Earliest-opening priority is restricted to movement-qualified books.
        // A qualified opener with unresolved direction remains in the priority pair and blocks a guess.
        List<BookmakerEvaluation> qualifiedBooks = valid.stream()
                .filter(BookmakerEvaluation::movementQualified)
                .toList();
        List<BookmakerEvaluation> orderedQualifiedBooks = qualifiedBooks.stream()
                .sorted(Comparator.comparing(BookmakerEvaluation::actualOpeningAt)
                        .thenComparing(BookmakerEvaluation::bookmaker))
                .toList();
        List<BookmakerEvaluation> openers = orderedQualifiedBooks.stream().limit(2).toList();
        List<String> earliest = openers.stream().map(BookmakerEvaluation::bookmaker).toList();
        Instant secondOpeningAt = openers.size() == 2 ? openers.get(1).actualOpeningAt() : null;
        long booksAtOrBeforeSecondOpening = secondOpeningAt == null ? 0
                : orderedQualifiedBooks.stream()
                        .filter(book -> !book.actualOpeningAt().isAfter(secondOpeningAt)).count();
        boolean earliestTwoShareOpeningTime = openers.size() == 2
                && openers.get(0).actualOpeningAt().equals(openers.get(1).actualOpeningAt());
        if (earliestTwoShareOpeningTime || booksAtOrBeforeSecondOpening > 2) {
            return result(Status.DIRECTION_UNRESOLVED, null, evaluated, List.of(), Map.of(),
                    "TIED_OPENING_TIME_AT_SECOND_QUALIFIED_OPENER");
        }

        if (openers.size() < 2 || openers.get(0).direction() == null || openers.get(1).direction() == null) {
            return result(Status.DIRECTION_UNRESOLVED, null, evaluated, earliest, Map.of(),
                    "EARLIEST_TWO_QUALIFIED_OPENERS_HAVE_NO_UNIQUE_DIRECTION");
        }
        if (openers.get(0).direction() != openers.get(1).direction()) {
            return result(Status.EARLIEST_OPENERS_CONFLICT, null, evaluated, earliest, Map.of(),
                    "EARLIEST_TWO_QUALIFIED_OPENERS_DISAGREE");
        }

        // Only bookmakers that pass the bookmaker-level movement qualification
        // may contribute a direction vote. A valid but unqualified provider remains
        // visible in the evaluation for diagnostics, but cannot influence the result.
        Map<Direction, Integer> votes = new EnumMap<>(Direction.class);
        int directionalVoters = 0;
        for (BookmakerEvaluation book : qualifiedBooks) {
            if (book.direction() != null) {
                votes.merge(book.direction(), 1, Integer::sum);
                directionalVoters++;
            }
        }
        if (directionalVoters < 3) {
            return result(Status.DIRECTION_UNRESOLVED, null, evaluated, earliest, votes,
                    "FEWER_THAN_THREE_DIRECTIONAL_VOTES");
        }
        Direction winner = votes.entrySet().stream().max(Map.Entry.comparingByValue())
                .filter(e -> e.getValue() >= 3).map(Map.Entry::getKey).orElse(null);
        if (winner == null) return result(Status.DIRECTION_SPLIT, null, evaluated, earliest, votes,
                "NO_DIRECTION_HAS_AT_LEAST_THREE_VOTES");
        return result(Status.QUALIFIED, winner, evaluated, earliest, votes, "RULES_SATISFIED");
    }

    private BookmakerEvaluation evaluateBookmaker(BookmakerSeries series) {
        if (!series.openingTimeVerified() || series.actualOpeningAt() == null) {
            return new BookmakerEvaluation(series.bookmaker(), false, false, null, List.of(),
                    "OPENING_TIME_UNVERIFIED", series.actualOpeningAt());
        }
        Map<String, BigDecimal> openingProbabilities = probabilities(series.openingOdds());
        if (openingProbabilities.isEmpty()) return invalid(series.bookmaker(), "INVALID_OPENING_1X2_ODDS");
        Map<Instant, Observation> uniqueByCaptureTime = new LinkedHashMap<>();
        for (Observation observation : series.observations()) {
            if (observation == null || observation.capturedAt() == null
                    || observation.capturedAt().isBefore(series.actualOpeningAt())) continue;
            Observation previous = uniqueByCaptureTime.putIfAbsent(observation.capturedAt(), observation);
            if (previous != null && !previous.odds().equals(observation.odds())) {
                return invalid(series.bookmaker(), "CONFLICTING_NODES_AT_SAME_CAPTURE_TIME");
            }
        }
        List<Observation> ordered = uniqueByCaptureTime.values().stream()
                .sorted(Comparator.comparing(Observation::capturedAt)).toList();
        List<Map<String, BigDecimal>> validNodes = new ArrayList<>();
        for (Observation observation : ordered) {
            Map<String, BigDecimal> p = probabilities(observation.odds());
            if (!p.isEmpty()) validNodes.add(p);
        }
        if (validNodes.isEmpty()) return invalid(series.bookmaker(), "NO_VALID_TIMESTAMPED_POST_OPENING_1X2_NODES");

        List<OutcomePersistence> persistence = new ArrayList<>();
        Map<String, BigDecimal> maximumAbsoluteChanges = new LinkedHashMap<>();
        for (String outcome : OUTCOMES) maximumAbsoluteChanges.put(outcome, BigDecimal.ZERO);
        int passedOutcomes = 0;
        for (String outcome : OUTCOMES) {
            int changed = 0;
            BigDecimal base = openingProbabilities.get(outcome);
            for (Map<String, BigDecimal> node : validNodes) {
                BigDecimal absoluteChange = node.get(outcome).subtract(base).abs();
                BigDecimal relative = absoluteChange.divide(base, MC);
                if (absoluteChange.compareTo(maximumAbsoluteChanges.get(outcome)) > 0) {
                    maximumAbsoluteChanges.put(outcome, absoluteChange);
                }
                if (relative.compareTo(CHANGE_THRESHOLD) >= 0) changed++;
            }
            BigDecimal ratio = BigDecimal.valueOf(changed).divide(BigDecimal.valueOf(validNodes.size()), MC);
            boolean passed = ratio.compareTo(PERSISTENCE_THRESHOLD) >= 0;
            if (passed) passedOutcomes++;
            persistence.add(new OutcomePersistence(outcome, validNodes.size(), changed, ratio, passed));
        }

        // Direction is selected by the largest absolute de-vigged probability change,
        // considering only outcomes that passed the 70% persistence gate.
        BigDecimal maximum = OUTCOMES.stream()
                .filter(outcome -> persistence.stream().anyMatch(p -> p.outcome().equals(outcome) && p.passed()))
                .map(maximumAbsoluteChanges::get).max(BigDecimal::compareTo).orElse(BigDecimal.ZERO);
        List<String> strongest = OUTCOMES.stream()
                .filter(outcome -> persistence.stream().anyMatch(p -> p.outcome().equals(outcome) && p.passed()))
                .filter(outcome -> maximumAbsoluteChanges.get(outcome).compareTo(maximum) == 0).toList();
        Direction direction = strongest.size() == 1 ? direction(strongest.get(0)) : null;
        boolean qualified = passedOutcomes >= 2;
        String reason = !qualified ? "FEWER_THAN_TWO_OUTCOMES_MEET_70_PERCENT"
                : direction == null ? "NO_UNIQUE_MAXIMUM_PROBABILITY_MOVEMENT" : "QUALIFIED";
        return new BookmakerEvaluation(series.bookmaker(), true, qualified, direction, persistence,
                reason, series.actualOpeningAt());
    }

    private static Map<String, BigDecimal> probabilities(Map<String, BigDecimal> odds) {
        if (odds == null || !odds.keySet().containsAll(OUTCOMES)) return Map.of();
        BigDecimal sum = BigDecimal.ZERO;
        for (String key : OUTCOMES) {
            BigDecimal odd = odds.get(key);
            if (odd == null || odd.compareTo(ONE) <= 0) return Map.of();
            sum = sum.add(ONE.divide(odd, MC));
        }
        if (sum.signum() <= 0) return Map.of();
        Map<String, BigDecimal> result = new LinkedHashMap<>();
        for (String key : OUTCOMES) result.put(key, ONE.divide(odds.get(key), MC).divide(sum, MC));
        return Map.copyOf(result);
    }

    private static String normalizeBookmakerKey(String bookmaker) {
        return bookmaker.trim().replaceAll("\\s+", " ").toLowerCase(java.util.Locale.ROOT);
    }

    private static Direction direction(String outcome) {
        return switch (outcome) { case "1" -> Direction.HOME; case "X" -> Direction.DRAW; default -> Direction.AWAY; };
    }
    private static BookmakerEvaluation invalid(String b, String reason) {
        return new BookmakerEvaluation(b, false, false, null, List.of(), reason, null);
    }
    private static Evaluation result(Status status, Direction direction, List<BookmakerEvaluation> books,
                                     List<String> earliest, Map<Direction,Integer> votes, String reason) {
        return new Evaluation(status, direction, books, earliest, votes, reason);
    }
}
