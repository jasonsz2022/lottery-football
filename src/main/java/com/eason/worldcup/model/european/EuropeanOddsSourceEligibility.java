package com.eason.worldcup.model.european;

import java.time.Instant;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Applies the already-approved bookmaker-count and skip rules.
 *
 * This class deliberately does not calculate odds movement, persistence,
 * de-vig probabilities, or historical opening-odds similarity. Those
 * calculations must supply their results as evidence; this class only
 * applies the agreed eligibility gates without inventing missing values.
 */
public final class EuropeanOddsSourceEligibility {

    private EuropeanOddsSourceEligibility() {
    }

    public enum Direction {
        HOME, DRAW, AWAY
    }

    public enum Decision {
        CONTINUE,
        NO_RECOMMENDATION_INSUFFICIENT_BOOKMAKERS,
        NO_RECOMMENDATION_QUALIFICATION_NOT_MET,
        NO_RECOMMENDATION_DIRECTION_NOT_MET,
        NO_RECOMMENDATION_EARLIEST_TWO_DISAGREE,
        NO_RECOMMENDATION_HISTORICAL_SIMILARITY_NOT_MET
    }

    public record BookmakerEvidence(
            String bookmakerId,
            boolean available,
            String unavailableReason,
            boolean qualificationPassed,
            Direction direction,
            Instant openingAt,
            boolean historicalSimilarityPassed) {

        public BookmakerEvidence {
            if (bookmakerId == null || bookmakerId.isBlank()) {
                throw new IllegalArgumentException("bookmakerId is required");
            }
            if (!available && (unavailableReason == null || unavailableReason.isBlank())) {
                throw new IllegalArgumentException("unavailableReason is required for skipped bookmaker");
            }
            if (available && (direction == null || openingAt == null)) {
                throw new IllegalArgumentException("available bookmaker requires direction and openingAt");
            }
        }
    }

    public record Evaluation(
            Decision decision,
            List<String> includedBookmakers,
            Map<String, String> skippedBookmakers,
            int qualificationPassCount,
            int directionAgreementCount,
            int historicalSimilarityPassCount,
            List<String> earliestTwoBookmakers) {

        public Evaluation {
            Objects.requireNonNull(decision, "decision");
            includedBookmakers = List.copyOf(includedBookmakers);
            skippedBookmakers = Map.copyOf(skippedBookmakers);
            earliestTwoBookmakers = List.copyOf(earliestTwoBookmakers);
        }

        public boolean mayContinue() {
            return decision == Decision.CONTINUE;
        }
    }

    /**
     * Principle 1: minimum three usable sources, at least two qualification
     * passes, at least three matching directions, and no disagreement between
     * the two earliest valid opening bookmakers.
     */
    public static Evaluation evaluateMovementAndDirection(List<BookmakerEvidence> evidence) {
        validateFourConfiguredBookmakers(evidence);
        List<BookmakerEvidence> usable = evidence.stream().filter(BookmakerEvidence::available).toList();
        Map<String, String> skipped = skipped(evidence);

        if (usable.size() < 3) {
            return result(Decision.NO_RECOMMENDATION_INSUFFICIENT_BOOKMAKERS, usable, skipped, evidence, List.of());
        }

        int qualificationPasses = (int) usable.stream().filter(BookmakerEvidence::qualificationPassed).count();
        if (qualificationPasses < 2) {
            return result(Decision.NO_RECOMMENDATION_QUALIFICATION_NOT_MET, usable, skipped, evidence, List.of());
        }

        Map<Direction, Long> votes = usable.stream().collect(Collectors.groupingBy(
                BookmakerEvidence::direction, Collectors.counting()));
        int maxAgreement = votes.values().stream().mapToInt(Long::intValue).max().orElse(0);
        if (maxAgreement < 3) {
            return result(Decision.NO_RECOMMENDATION_DIRECTION_NOT_MET, usable, skipped, evidence, List.of());
        }

        List<BookmakerEvidence> earliest = usable.stream()
                .sorted(Comparator.comparing(BookmakerEvidence::openingAt))
                .limit(2)
                .toList();
        List<String> earliestIds = earliest.stream().map(BookmakerEvidence::bookmakerId).toList();
        if (earliest.get(0).direction() != earliest.get(1).direction()) {
            return result(Decision.NO_RECOMMENDATION_EARLIEST_TWO_DISAGREE, usable, skipped, evidence, earliestIds);
        }

        return result(Decision.CONTINUE, usable, skipped, evidence, earliestIds);
    }

    /**
     * Principle 2: skipped sources do not block other bookmakers; at least
     * three usable bookmakers must each pass the existing similarity check.
     */
    public static Evaluation evaluateHistoricalHeadToHead(List<BookmakerEvidence> evidence) {
        validateFourConfiguredBookmakers(evidence);
        List<BookmakerEvidence> usable = evidence.stream().filter(BookmakerEvidence::available).toList();
        Map<String, String> skipped = skipped(evidence);

        if (usable.size() < 3) {
            return result(Decision.NO_RECOMMENDATION_INSUFFICIENT_BOOKMAKERS, usable, skipped, evidence, List.of());
        }

        int similarityPasses = (int) usable.stream()
                .filter(BookmakerEvidence::historicalSimilarityPassed).count();
        if (similarityPasses < 3) {
            return result(Decision.NO_RECOMMENDATION_HISTORICAL_SIMILARITY_NOT_MET,
                    usable, skipped, evidence, List.of());
        }
        return result(Decision.CONTINUE, usable, skipped, evidence, List.of());
    }

    private static void validateFourConfiguredBookmakers(List<BookmakerEvidence> evidence) {
        Objects.requireNonNull(evidence, "evidence");
        if (evidence.size() != 4) {
            throw new IllegalArgumentException("exactly four configured bookmakers are required");
        }
        long unique = evidence.stream().map(BookmakerEvidence::bookmakerId).distinct().count();
        if (unique != 4 || new HashSet<>(evidence.stream().map(BookmakerEvidence::bookmakerId).toList()).size() != 4) {
            throw new IllegalArgumentException("bookmakerId values must be unique");
        }
    }

    private static Map<String, String> skipped(List<BookmakerEvidence> evidence) {
        return evidence.stream().filter(item -> !item.available())
                .collect(Collectors.toUnmodifiableMap(BookmakerEvidence::bookmakerId,
                        BookmakerEvidence::unavailableReason));
    }

    private static Evaluation result(
            Decision decision,
            List<BookmakerEvidence> usable,
            Map<String, String> skipped,
            List<BookmakerEvidence> all,
            List<String> earliestIds) {
        int qualificationPasses = (int) usable.stream().filter(BookmakerEvidence::qualificationPassed).count();
        int directionAgreement = usable.stream().filter(BookmakerEvidence::available)
                .collect(Collectors.groupingBy(BookmakerEvidence::direction, Collectors.counting()))
                .values().stream().mapToInt(Long::intValue).max().orElse(0);
        int similarityPasses = (int) usable.stream().filter(BookmakerEvidence::historicalSimilarityPassed).count();
        return new Evaluation(decision, usable.stream().map(BookmakerEvidence::bookmakerId).toList(),
                skipped, qualificationPasses, directionAgreement, similarityPasses, earliestIds);
    }
}
