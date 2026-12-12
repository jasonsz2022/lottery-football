package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.EuropeanBookmakerMarket;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsMatch;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsOutcome;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsPoint;
import com.eason.worldcup.integration.oddsharvester.model.OddsMarketType;
import com.eason.worldcup.integration.oddsharvester.model.OddsPeriod;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Read-only, deterministic coverage evaluator. It never downloads data, writes
 * application state, or makes betting decisions. Unknown bookmaker names remain
 * distinct rather than being guessed into one of the supported identities.
 */
public final class BookmakerCoverageEvaluator {
    private static final Map<String, String> ALIASES = Map.ofEntries(
            Map.entry("betclic", "betclic"), Map.entry("betclicfr", "betclic"),
            Map.entry("betsio", "bets-io"), Map.entry("bwin", "bwin"),
            Map.entry("bwinfr", "bwin"), Map.entry("roobet", "roobet"),
            Map.entry("stake", "stake"), Map.entry("stakecom", "stake"),
            Map.entry("unibet", "unibet"), Map.entry("unibetfr", "unibet"),
            Map.entry("winamax", "winamax")
    );

    public record CoverageRow(
            String league, OddsMarketType marketType, String marketLine, OddsPeriod period,
            String bookmakerKey, int observedMatches, int marketRows, double marketCoverage,
            int expectedOutcomes, int currentOddsPresent, double currentOddsCoverage,
            int marketsWithCompleteOpeningAndHistory, double historyCompleteness,
            int timestampedHistoryPoints, double freshnessCoverage,
            double freshnessScore, double score, boolean freshnessComparable) { }

    public record Evaluation(
            List<CoverageRow> rankedRows, List<String> warnings,
            int rawMatchRecords, int uniqueIdentifiableMatches,
            int missingIdentityRecords, int duplicateMatchRecords,
            String rankingScope) {
        public Evaluation {
            rankedRows = List.copyOf(rankedRows);
            warnings = List.copyOf(warnings);
        }
    }

    public Evaluation evaluate(List<EuropeanOddsMatch> matches, Instant evaluatedAt) {
        if (matches == null) throw new IllegalArgumentException("matches must not be null");
        if (evaluatedAt == null) throw new IllegalArgumentException("evaluatedAt must not be null");

        Map<GroupKey, Group> groups = new TreeMap<>();
        Set<String> warnings = new LinkedHashSet<>();
        Set<String> seenMatches = new LinkedHashSet<>();
        int missingIdentityRecords = 0;
        int duplicateMatchRecords = 0;
        for (EuropeanOddsMatch match : matches) {
            if (match == null) {
                missingIdentityRecords++;
                warnings.add("NULL_MATCH_SKIPPED");
                continue;
            }
            String matchIdentity = matchIdentity(match);
            if (matchIdentity.isBlank()) {
                missingIdentityRecords++;
                warnings.add("MATCH_WITHOUT_IDENTITY_EXCLUDED_FROM_COVERAGE");
                continue;
            }
            String league = clean(match.leagueName());
            if (league.isBlank()) { warnings.add("MATCH_WITHOUT_LEAGUE_SKIPPED"); continue; }
            if (!seenMatches.add(league + "|" + matchIdentity)) {
                duplicateMatchRecords++;
                warnings.add("DUPLICATE_SOURCE_MATCH_SKIPPED");
                continue;
            }
            Set<GroupKey> presentKeys = new LinkedHashSet<>();
            for (EuropeanBookmakerMarket market : match.markets()) {
                if (!validMarket(market)) continue;
                presentKeys.add(groupKey(league, market));
            }
            for (GroupKey key : presentKeys) {
                groups.computeIfAbsent(key, ignored -> new Group()).matches.put(matchIdentity, match);
            }
        }

        List<CoverageRow> rows = new ArrayList<>();
        for (Map.Entry<GroupKey, Group> entry : groups.entrySet()) {
            GroupKey key = entry.getKey();
            Group group = entry.getValue();
            Map<String, BookStats> stats = new LinkedHashMap<>();
            for (EuropeanOddsMatch match : group.matches.values()) {
                Set<String> seenBookmakerMarkets = new LinkedHashSet<>();
                for (EuropeanBookmakerMarket market : match.markets()) {
                    if (!matchesKey(market, key)) continue;
                    String bookmaker = normalizeBookmaker(market.bookmakerRawName());
                    if (bookmaker.isBlank()) { warnings.add("MARKET_WITHOUT_BOOKMAKER_SKIPPED"); continue; }
                    String rowIdentity = bookmaker + "|" + key.period();
                    if (!seenBookmakerMarkets.add(rowIdentity)) {
                        warnings.add("DUPLICATE_BOOKMAKER_MARKET_SKIPPED");
                        continue;
                    }
                    BookStats s = stats.computeIfAbsent(bookmaker, ignored -> new BookStats());
                    s.marketRows++;
                    List<EuropeanOddsOutcome> outcomes = new ArrayList<>(market.outcomes().values());
                    s.expectedOutcomes += outcomes.size();
                    boolean allOpeningAndHistory = !outcomes.isEmpty();
                    for (EuropeanOddsOutcome outcome : outcomes) {
                        boolean current = outcome.currentOdds() != null
                                && outcome.currentOdds().compareTo(java.math.BigDecimal.ONE) > 0;
                        if (current) s.currentOddsPresent++;
                        boolean complete = outcome.openingPoint() != null
                                && !outcome.historyPoints().isEmpty();
                        if (!complete) allOpeningAndHistory = false;
                        for (EuropeanOddsPoint point : outcome.historyPoints()) {
                            if (point.normalizedInstant() == null) continue;
                            s.timestampedHistoryPoints++;
                            s.freshnessComparable = true;
                            long age = Math.max(0, Duration.between(point.normalizedInstant(), evaluatedAt).toMinutes());
                            s.freshnessAgeMinutes += Math.min(age, 7L * 24 * 60);
                            s.freshnessPoints++;
                        }
                    }
                    if (allOpeningAndHistory) s.completeHistoryMarkets++;
                }
            }
            for (Map.Entry<String, BookStats> stat : stats.entrySet()) {
                BookStats s = stat.getValue();
                int expectedMarkets = group.matches.size();
                double marketCoverage = ratio(s.marketRows, expectedMarkets);
                double currentCoverage = ratio(s.currentOddsPresent, s.expectedOutcomes);
                double historyCompleteness = ratio(s.completeHistoryMarkets, s.marketRows);
                int totalHistoryPoints = totalHistoryPoints(group, stat.getKey(), key);
                double freshnessCoverage = ratio(s.timestampedHistoryPoints, totalHistoryPoints);
                boolean freshnessComparable = totalHistoryPoints > 0
                        && s.timestampedHistoryPoints == totalHistoryPoints;
                double freshnessScore = freshnessComparable
                        ? Math.max(0, 1.0 - (s.freshnessAgeMinutes / (double) s.freshnessPoints)
                        / (7.0 * 24 * 60)) : 0;
                double baseScore = 0.55 * currentCoverage + 0.30 * historyCompleteness
                        + 0.10 * marketCoverage;
                // Do not penalize or reward a bookmaker for freshness when timestamps
                // are absent or only partially timezone-normalized. Renormalize the
                // three comparable dimensions to their full 100% weight.
                double score = freshnessComparable
                        ? baseScore + 0.05 * freshnessScore : baseScore / 0.95;
                rows.add(new CoverageRow(key.league(), key.marketType(), key.marketLine(),
                        key.period(), stat.getKey(), group.matches.size(), s.marketRows,
                        marketCoverage, s.expectedOutcomes, s.currentOddsPresent,
                        currentCoverage, s.completeHistoryMarkets, historyCompleteness,
                        s.timestampedHistoryPoints, freshnessCoverage, freshnessScore,
                        score, freshnessComparable));
            }
        }
        rows.sort(Comparator.comparing(CoverageRow::league)
                .thenComparing(r -> r.marketType().name())
                .thenComparing(CoverageRow::marketLine)
                .thenComparing(r -> r.period().name())
                .thenComparing(CoverageRow::score, Comparator.reverseOrder())
                .thenComparing(CoverageRow::bookmakerKey));
        if (rows.stream().anyMatch(r -> !r.freshnessComparable())) {
            warnings.add("TIMEZONE_NAIVE_OR_INCOMPLETE_HISTORY_NOT_USED_FOR_FRESHNESS_RANKING");
        }
        return new Evaluation(rows, new ArrayList<>(warnings), matches.size(),
                seenMatches.size(), missingIdentityRecords, duplicateMatchRecords,
                "PER_LEAGUE_MARKET_LINE_PERIOD");
    }

    public static String normalizeBookmaker(String rawName) {
        if (rawName == null || rawName.isBlank()) return "";
        String compact = rawName.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        return ALIASES.getOrDefault(compact, "unknown-" + compact);
    }

    private static boolean validMarket(EuropeanBookmakerMarket market) {
        return market != null && market.marketType() != null
                && market.marketType() != OddsMarketType.UNKNOWN;
    }

    private static GroupKey groupKey(String league, EuropeanBookmakerMarket market) {
        String line = market.lineValue() == null ? ""
                : market.lineValue().stripTrailingZeros().toPlainString();
        OddsPeriod period = market.period() == null ? OddsPeriod.UNKNOWN : market.period();
        return new GroupKey(league, market.marketType(), line, period);
    }

    private static boolean matchesKey(EuropeanBookmakerMarket market, GroupKey key) {
        if (!validMarket(market) || market.marketType() != key.marketType()) return false;
        return groupKey(key.league(), market).marketLine().equals(key.marketLine())
                && groupKey(key.league(), market).period() == key.period();
    }

    private static int totalHistoryPoints(Group group, String bookmakerKey, GroupKey key) {
        int count = 0;
        for (EuropeanOddsMatch match : group.matches.values()) {
            for (EuropeanBookmakerMarket market : match.markets()) {
                if (matchesKey(market, key)
                        && normalizeBookmaker(market.bookmakerRawName()).equals(bookmakerKey)) {
                    for (EuropeanOddsOutcome outcome : market.outcomes().values()) {
                        count += outcome.historyPoints().size();
                    }
                }
            }
        }
        return count;
    }

    private static String matchIdentity(EuropeanOddsMatch match) {
        if (match.sourceMatchId() != null && !match.sourceMatchId().isBlank()) return match.sourceMatchId().trim();
        if (match.sourceMatchLink() != null && !match.sourceMatchLink().isBlank()) return match.sourceMatchLink().trim();
        String home = clean(match.homeTeam());
        String away = clean(match.awayTeam());
        String kickoff = clean(match.kickoffRaw());
        if (home.isBlank() || away.isBlank() || kickoff.isBlank()) return "";
        return home + "|" + away + "|" + kickoff;
    }

    private static String clean(String value) { return value == null ? "" : value.trim(); }
    private static double ratio(int numerator, int denominator) {
        return denominator <= 0 ? 0 : Math.min(1.0, numerator / (double) denominator);
    }

    private record GroupKey(String league, OddsMarketType marketType, String marketLine,
                            OddsPeriod period) implements Comparable<GroupKey> {
        @Override public int compareTo(GroupKey other) {
            int c = league.compareTo(other.league);
            if (c != 0) return c;
            c = marketType.name().compareTo(other.marketType.name());
            if (c != 0) return c;
            c = marketLine.compareTo(other.marketLine);
            return c != 0 ? c : period.name().compareTo(other.period.name());
        }
    }
    private static final class Group { final Map<String, EuropeanOddsMatch> matches = new LinkedHashMap<>(); }
    private static final class BookStats {
        int marketRows, expectedOutcomes, currentOddsPresent, completeHistoryMarkets;
        int timestampedHistoryPoints, freshnessPoints;
        long freshnessAgeMinutes;
    }
}
