package com.eason.worldcup.integration.oddsharvester;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Conservative, offline H2H opening-price comparison. The caller must supply
 * explicit competition/fixture identities; team-name similarity is never used
 * to invent missing IDs. The production adapter hydrates opening prices from archive quotes.
 */
public final class HeadToHeadOpeningOddsAnalyzer {
    private static final long H2H_HISTORY_WINDOW_MONTHS = 24L;
    private static final MathContext MC = MathContext.DECIMAL128;
    private static final BigDecimal STRICT_FIVE_PERCENT = new BigDecimal("0.05");
    private static final List<String> OUTCOMES = List.of("1", "X", "2");

    public enum Classification { H1, H2, H4, H3 }
    public enum Status {
        QUALIFIED, INSUFFICIENT_HISTORICAL_DATA, NO_MATCHING_HEAD_TO_HEAD,
        INSUFFICIENT_BOOKMAKER_ODDS, DIRECTION_SPLIT
    }
    public enum Direction { HOME, AWAY }

    private record CompositeIdentity(String competitionId, LocalDate date,
                                     String firstTeamId, String secondTeamId) { }

    public record OpeningOdds(Map<String, BigDecimal> odds, boolean openingTimeVerified) {
        public OpeningOdds { odds = odds == null ? Map.of() : Map.copyOf(odds); }
    }

    public record Fixture(
            String fixtureId, String competitionId, LocalDate date,
            String homeTeamId, String awayTeamId, Integer homeScore, Integer awayScore,
            Map<String, OpeningOdds> bookmakerOpenings) {
        public Fixture {
            bookmakerOpenings = bookmakerOpenings == null ? Map.of() : Map.copyOf(bookmakerOpenings);
        }
    }

    public record BookmakerComparison(String bookmaker, boolean similar,
                                      BigDecimal homeProbabilityDifference,
                                      BigDecimal awayProbabilityDifference,
                                      String reason) { }

    public record Evaluation(Status status, Classification classification,
                             Classification candidateClassification, Fixture historicalBaseline,
                             Direction direction, List<BookmakerComparison> comparisons,
                             Map<Direction, Integer> votes, String reason) {
        public Evaluation {
            comparisons = List.copyOf(comparisons);
            votes = Map.copyOf(votes);
        }
    }

    /**
     * history must contain all known prior direct meetings in the inclusive rolling
     * 24-month window, in either venue orientation, so H4's intervening count is auditable.
     * Meetings on the current fixture date and future-dated meetings are excluded.
     */
    public Evaluation analyze(Fixture current, List<Fixture> history) {
        if (current == null || current.fixtureId() == null || current.fixtureId().isBlank()
                || current.competitionId() == null || current.competitionId().isBlank()
                || current.date() == null || blank(current.homeTeamId()) || blank(current.awayTeamId())) {
            return empty(Status.INSUFFICIENT_HISTORICAL_DATA, "CURRENT_FIXTURE_IDENTITY_INCOMPLETE");
        }
        if (history == null) return empty(Status.INSUFFICIENT_HISTORICAL_DATA, "HISTORICAL_DATA_NOT_SUPPLIED");

        LocalDate from = current.date().minusMonths(H2H_HISTORY_WINDOW_MONTHS);
        // Unknown competition identity cannot safely be assumed unrelated to the current competition.
        if (history.stream().anyMatch(f -> f != null && blank(f.competitionId()))) {
            return empty(Status.INSUFFICIENT_HISTORICAL_DATA,
                    "HISTORICAL_COMPETITION_ID_MISSING");
        }
        // Validate fixture-ID consistency across the entire supplied current-competition history
        // before filtering to the current team pair or the 24-month analysis window.
        Map<String, CompositeIdentity> identityByFixtureId = new LinkedHashMap<>();
        for (Fixture f : history) {
            if (f == null || !current.competitionId().equals(f.competitionId())) continue;
            if (f.date() == null || blank(f.homeTeamId()) || blank(f.awayTeamId())) {
                return empty(Status.INSUFFICIENT_HISTORICAL_DATA,
                        "HISTORICAL_FIXTURE_DATE_OR_TEAM_ID_MISSING");
            }
            if (blank(f.fixtureId())) continue;
            CompositeIdentity identity = compositeIdentity(f);
            CompositeIdentity prior = identityByFixtureId.putIfAbsent(f.fixtureId(), identity);
            if (prior != null && !prior.equals(identity)) {
                return empty(Status.INSUFFICIENT_HISTORICAL_DATA,
                        "FIXTURE_ID_REUSED_FOR_DIFFERENT_COMPOSITE_IDENTITIES");
            }
        }
        List<Fixture> matchingHistory = history.stream().filter(f -> f != null
                        && f.date() != null && !f.date().isBefore(from) && f.date().isBefore(current.date())
                        && current.competitionId().equals(f.competitionId())
                        && samePair(current, f)).toList();
        if (matchingHistory.stream().anyMatch(f -> blank(f.fixtureId())
                || f.homeScore() == null || f.awayScore() == null)) {
            return empty(Status.INSUFFICIENT_HISTORICAL_DATA,
                    "A_MATCHING_HISTORICAL_FIXTURE_HAS_MISSING_ID_OR_RESULT");
        }
        if (matchingHistory.isEmpty()) return empty(Status.NO_MATCHING_HEAD_TO_HEAD,
                "NO_SAME_COMPETITION_AND_TEAM_PAIR_WITHIN_ROLLING_24_MONTHS");

        // Composite match identity: competition + date + unordered team IDs.
        // Fixture ID is a consistency check, not the sole deduplication key.
        Map<CompositeIdentity, Fixture> uniqueByCompositeIdentity = new LinkedHashMap<>();
        for (Fixture fixture : matchingHistory) {
            CompositeIdentity composite = compositeIdentity(fixture);
            Fixture previous = uniqueByCompositeIdentity.putIfAbsent(composite, fixture);
            if (previous != null && !sameHistoricalRecord(previous, fixture)) {
                if (previous.fixtureId().equals(fixture.fixtureId())) {
                    return empty(Status.INSUFFICIENT_HISTORICAL_DATA,
                            "CONFLICTING_RECORDS_FOR_SAME_COMPETITION_FIXTURE_ID");
                }
                // Same date + competition + team pair but different source IDs and
                // conflicting contents cannot be safely deduplicated or ordered.
                return empty(Status.INSUFFICIENT_HISTORICAL_DATA,
                        "MULTIPLE_DIRECT_MEETINGS_ON_SAME_DATE_CANNOT_BE_ORDERED");
            }
        }
        List<Fixture> pairHistory = uniqueByCompositeIdentity.values().stream()
                .sorted(Comparator.comparing(Fixture::date)).toList();

        // LocalDate has no time-of-day: separate meetings on one date cannot be ordered.
        Map<LocalDate, Long> fixturesPerDate = pairHistory.stream()
                .collect(java.util.stream.Collectors.groupingBy(Fixture::date,
                        java.util.stream.Collectors.counting()));
        if (fixturesPerDate.values().stream().anyMatch(count -> count > 1)) {
            return empty(Status.INSUFFICIENT_HISTORICAL_DATA,
                    "MULTIPLE_DIRECT_MEETINGS_ON_SAME_DATE_CANNOT_BE_ORDERED");
        }

        List<Fixture> sameOrientation = pairHistory.stream()
                .filter(f -> current.homeTeamId().equals(f.homeTeamId())
                        && current.awayTeamId().equals(f.awayTeamId())).toList();
        if (sameOrientation.isEmpty()) return empty(Status.NO_MATCHING_HEAD_TO_HEAD,
                "NO_SAME_HOME_AWAY_ORDER_HISTORY");
        Fixture baseline = sameOrientation.get(sameOrientation.size() - 1);
        if (blank(baseline.fixtureId()) || baseline.homeScore() == null || baseline.awayScore() == null) {
            return empty(Status.INSUFFICIENT_HISTORICAL_DATA, "LATEST_SAME_ORDER_FIXTURE_ID_OR_RESULT_MISSING");
        }

        List<Fixture> between = pairHistory.stream().filter(f -> f.date().isAfter(baseline.date())).toList();
        Classification classification = classify(baseline, between);
        if (classification == null) return empty(Status.INSUFFICIENT_HISTORICAL_DATA,
                "HISTORICAL_SEQUENCE_DOES_NOT_SUPPORT_A_CONFIRMED_CLASSIFICATION");

        List<BookmakerComparison> comparisons = new ArrayList<>();
        Map<Direction, Integer> votes = new LinkedHashMap<>();
        int complete = 0;
        Map<String, OpeningOdds> oldOpenings = normalizeOpenings(baseline.bookmakerOpenings());
        Map<String, OpeningOdds> newOpenings = normalizeOpenings(current.bookmakerOpenings());
        if (oldOpenings == null || newOpenings == null) {
            return new Evaluation(Status.INSUFFICIENT_BOOKMAKER_ODDS, null, classification, baseline,
                    null, comparisons, votes, "DUPLICATE_BOOKMAKER_IDENTITY_AFTER_NORMALIZATION");
        }
        java.util.Set<String> bookmakerKeys = new java.util.TreeSet<>();
        bookmakerKeys.addAll(oldOpenings.keySet());
        bookmakerKeys.addAll(newOpenings.keySet());
        for (String bookmaker : bookmakerKeys) {
            OpeningOdds oldOdds = oldOpenings.get(bookmaker);
            OpeningOdds newOdds = newOpenings.get(bookmaker);
            String displayName = current.bookmakerOpenings().keySet().stream()
                    .filter(name -> normalizeBookmakerKey(name).equals(bookmaker)).findFirst()
                    .orElseGet(() -> baseline.bookmakerOpenings().keySet().stream()
                            .filter(name -> normalizeBookmakerKey(name).equals(bookmaker)).findFirst()
                            .orElse(bookmaker));
            if (oldOdds == null || newOdds == null || !oldOdds.openingTimeVerified()
                    || !newOdds.openingTimeVerified()) {
                comparisons.add(new BookmakerComparison(displayName, false, null, null,
                        "OPENING_ODDS_OR_VERIFIED_OPENING_TIME_MISSING"));
                continue;
            }
            Map<String, BigDecimal> oldP = probabilities(oldOdds.odds());
            Map<String, BigDecimal> newP = probabilities(newOdds.odds());
            if (oldP.isEmpty() || newP.isEmpty()) {
                comparisons.add(new BookmakerComparison(displayName, false, null, null, "INVALID_1X2_OPENING_ODDS"));
                continue;
            }
            BigDecimal homeDiff = oldP.get("1").subtract(newP.get("1")).abs();
            BigDecimal awayDiff = oldP.get("2").subtract(newP.get("2")).abs();
            boolean similar = homeDiff.compareTo(STRICT_FIVE_PERCENT) < 0
                    && awayDiff.compareTo(STRICT_FIVE_PERCENT) < 0;
            Direction vote = null;
            if (similar) {
                int favorite = newP.get("1").compareTo(newP.get("2"));
                if (favorite > 0) vote = Direction.HOME;
                else if (favorite < 0) vote = Direction.AWAY;
                if (vote != null) votes.merge(vote, 1, Integer::sum);
            }
            comparisons.add(new BookmakerComparison(displayName, similar, homeDiff, awayDiff,
                    !similar ? "OPENING_PROBABILITY_DIFFERENCE_NOT_BELOW_5_PERCENT"
                            : vote == null ? "HOME_AWAY_OPENING_PROBABILITIES_TIED_NO_DIRECTION_VOTE"
                            : "BOTH_HOME_AND_AWAY_DIFFERENCES_STRICTLY_BELOW_5_PERCENT"));
            complete++;
        }
        if (complete < 3) return new Evaluation(Status.INSUFFICIENT_BOOKMAKER_ODDS, null, null, baseline,
                null, comparisons, votes, "FEWER_THAN_THREE_BOOKMAKERS_HAVE_VERIFIED_OPENING_ODDS");
        long similarCount = comparisons.stream().filter(BookmakerComparison::similar).count();
        if (similarCount < 3) return new Evaluation(Status.INSUFFICIENT_BOOKMAKER_ODDS, null, null, baseline,
                null, comparisons, votes, "FEWER_THAN_THREE_BOOKMAKERS_MEET_BOTH_STRICT_SIMILARITY_TESTS");
        Direction direction = votes.entrySet().stream()
                .filter(entry -> entry.getValue() >= 3)
                .map(Map.Entry::getKey).findFirst().orElse(null);
        if (direction == null) return new Evaluation(Status.DIRECTION_SPLIT, null, classification, baseline,
                null, comparisons, votes, "FEWER_THAN_THREE_SIMILAR_BOOKMAKERS_AGREE_ON_HOME_AWAY_DIRECTION");
        return new Evaluation(Status.QUALIFIED, classification, classification, baseline,
                direction, comparisons, votes, "HISTORICAL_EVIDENCE_AND_THREE_BOOKMAKER_DIRECTION_VOTES_QUALIFIED");
    }

    private static Classification classify(Fixture baseline, List<Fixture> between) {
        boolean baselineDraw = baseline.homeScore().equals(baseline.awayScore());
        if (baselineDraw) return Classification.H1;
        int baselineWinner = winnerRelativeToCurrent(baseline, baseline.homeTeamId(), baseline.awayTeamId());
        if (between.isEmpty()) return Classification.H2;
        if (between.size() <= 2 && between.stream().anyMatch(f -> f.homeScore().equals(f.awayScore())
                || winnerRelativeToCurrent(f, baseline.homeTeamId(), baseline.awayTeamId()) != baselineWinner)) {
            return Classification.H4;
        }
        Fixture latest = between.get(between.size() - 1);
        return winnerRelativeToCurrent(latest, baseline.homeTeamId(), baseline.awayTeamId()) == baselineWinner
                ? Classification.H3 : null;
    }

    private static int winnerRelativeToCurrent(Fixture f, String homeId, String awayId) {
        int result = Integer.compare(f.homeScore(), f.awayScore());
        return homeId.equals(f.homeTeamId()) && awayId.equals(f.awayTeamId()) ? result : -result;
    }

    private static boolean samePair(Fixture a, Fixture b) {
        if (a == null || b == null || blank(a.homeTeamId()) || blank(a.awayTeamId())
                || blank(b.homeTeamId()) || blank(b.awayTeamId())) return false;
        return (a.homeTeamId().equals(b.homeTeamId()) && a.awayTeamId().equals(b.awayTeamId()))
                || (a.homeTeamId().equals(b.awayTeamId()) && a.awayTeamId().equals(b.homeTeamId()));
    }

    private static String normalizeBookmakerKey(String bookmaker) {
        return bookmaker == null ? "" : bookmaker.trim().replaceAll("\\s+", " ")
                .toLowerCase(java.util.Locale.ROOT);
    }

    private static Map<String, OpeningOdds> normalizeOpenings(Map<String, OpeningOdds> source) {
        Map<String, OpeningOdds> normalized = new LinkedHashMap<>();
        for (Map.Entry<String, OpeningOdds> entry : source.entrySet()) {
            if (blank(entry.getKey())) continue;
            String key = normalizeBookmakerKey(entry.getKey());
            if (normalized.putIfAbsent(key, entry.getValue()) != null) return null;
        }
        return normalized;
    }

    private static CompositeIdentity compositeIdentity(Fixture f) {
        String first = f.homeTeamId().compareTo(f.awayTeamId()) <= 0 ? f.homeTeamId() : f.awayTeamId();
        String second = f.homeTeamId().compareTo(f.awayTeamId()) <= 0 ? f.awayTeamId() : f.homeTeamId();
        return new CompositeIdentity(f.competitionId(), f.date(), first, second);
    }

    private static boolean sameHistoricalRecord(Fixture a, Fixture b) {
        boolean sameTeamOrientedResult;
        boolean reversedVenue;
        if (a.homeTeamId().equals(b.homeTeamId()) && a.awayTeamId().equals(b.awayTeamId())) {
            reversedVenue = false;
            sameTeamOrientedResult = a.homeScore().equals(b.homeScore())
                    && a.awayScore().equals(b.awayScore());
        } else {
            reversedVenue = a.homeTeamId().equals(b.awayTeamId())
                    && a.awayTeamId().equals(b.homeTeamId());
            sameTeamOrientedResult = reversedVenue
                    && a.homeScore().equals(b.awayScore())
                    && a.awayScore().equals(b.homeScore());
        }
        if (!sameTeamOrientedResult) return false;
        Map<String, OpeningOdds> aOpenings = teamOrientedOpenings(a.bookmakerOpenings(), false);
        Map<String, OpeningOdds> bOpenings = teamOrientedOpenings(b.bookmakerOpenings(), reversedVenue);
        return openingMapsEquivalent(aOpenings, bOpenings);
    }

    /**
     * Odds are decimal measurements: 2.0 and 2.00 represent the same price.
     * BigDecimal.equals() also compares scale, so compare values numerically.
     */
    private static boolean openingMapsEquivalent(
            Map<String, OpeningOdds> first, Map<String, OpeningOdds> second) {
        if (first == null || second == null || !first.keySet().equals(second.keySet())) return false;
        for (String bookmaker : first.keySet()) {
            OpeningOdds a = first.get(bookmaker);
            OpeningOdds b = second.get(bookmaker);
            if (a == null || b == null) {
                if (a != b) return false;
                continue;
            }
            if (a.openingTimeVerified() != b.openingTimeVerified()
                    || !oddsEquivalent(a.odds(), b.odds())) return false;
        }
        return true;
    }

    private static boolean oddsEquivalent(
            Map<String, BigDecimal> first, Map<String, BigDecimal> second) {
        if (first == null || second == null || !first.keySet().equals(second.keySet())) return false;
        for (String outcome : first.keySet()) {
            BigDecimal a = first.get(outcome);
            BigDecimal b = second.get(outcome);
            if (a == null || b == null) {
                if (a != b) return false;
            } else if (a.compareTo(b) != 0) {
                return false;
            }
        }
        return true;
    }

    private static Map<String, OpeningOdds> teamOrientedOpenings(
            Map<String, OpeningOdds> source, boolean reversedVenue) {
        Map<String, OpeningOdds> normalized = normalizeOpenings(source);
        if (normalized == null || !reversedVenue) return normalized;
        Map<String, OpeningOdds> oriented = new LinkedHashMap<>();
        for (Map.Entry<String, OpeningOdds> entry : normalized.entrySet()) {
            OpeningOdds opening = entry.getValue();
            if (opening == null) {
                oriented.put(entry.getKey(), null);
                continue;
            }
            Map<String, BigDecimal> odds = new LinkedHashMap<>(opening.odds());
            boolean hasHome = odds.containsKey("1");
            boolean hasAway = odds.containsKey("2");
            BigDecimal home = odds.remove("1");
            BigDecimal away = odds.remove("2");
            if (hasHome) odds.put("2", home);
            if (hasAway) odds.put("1", away);
            oriented.put(entry.getKey(), new OpeningOdds(odds, opening.openingTimeVerified()));
        }
        return oriented;
    }

    private static boolean blank(String s) { return s == null || s.isBlank(); }

    private static Map<String, BigDecimal> probabilities(Map<String, BigDecimal> odds) {
        if (odds == null || !odds.keySet().containsAll(OUTCOMES)) return Map.of();
        BigDecimal sum = BigDecimal.ZERO;
        for (String key : OUTCOMES) {
            BigDecimal odd = odds.get(key);
            if (odd == null || odd.compareTo(BigDecimal.ONE) <= 0) return Map.of();
            sum = sum.add(BigDecimal.ONE.divide(odd, MC));
        }
        Map<String, BigDecimal> result = new LinkedHashMap<>();
        for (String key : OUTCOMES) result.put(key,
                BigDecimal.ONE.divide(odds.get(key), MC).divide(sum, MC));
        return Map.copyOf(result);
    }

    private static Evaluation empty(Status status, String reason) {
        return new Evaluation(status, null, null, null, null, List.of(), Map.of(), reason);
    }
}
