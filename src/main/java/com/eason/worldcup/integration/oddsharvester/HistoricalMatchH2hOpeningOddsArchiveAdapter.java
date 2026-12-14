package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsQuoteRecord;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsQuoteType;
import com.eason.worldcup.integration.oddsharvester.model.OddsMarketType;
import com.eason.worldcup.integration.oddsharvester.model.OddsPeriod;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsQuoteQuery;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsQuoteQueryService;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsQuoteQueryService.Observation;
import com.eason.worldcup.integration.teamidentity.HistoricalMatchIdentityProjection;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * Read-only bridge from exact historical source-match IDs to archived bookmaker
 * opening prices consumed by HistoricalMatchH2hFixtureAdapter.
 *
 * It deliberately queries the archive by sourceMatchId, not applicationMatchId.
 * No team-name/date matching, live collection, persistence, or Analyzer invocation
 * occurs here. Source timestamps must already be verified and normalized.
 */
public final class HistoricalMatchH2hOpeningOddsArchiveAdapter {
    private static final List<String> OUTCOMES = List.of("1", "X", "2");

    public enum Status {
        READY,
        NO_OPENING_QUOTES,
        NO_ELIGIBLE_BOOKMAKER_OPENINGS
    }

    public enum BookmakerStatus {
        READY,
        OPENING_TIME_UNVERIFIED,
        INCOMPLETE_OPENING,
        AMBIGUOUS_OPENING_MARKET,
        CONFLICTING_OPENING_QUOTES
    }

    public record BookmakerEvidence(
            String sourceMatchId,
            String bookmakerId,
            String canonicalBookmakerName,
            BookmakerStatus status,
            int archivedQuoteCount,
            Instant verifiedSourceTime,
            List<String> quoteIds,
            String reasonCode) {
        public BookmakerEvidence {
            quoteIds = quoteIds == null ? List.of() : List.copyOf(quoteIds);
            if (status == BookmakerStatus.READY && verifiedSourceTime == null) {
                throw new IllegalArgumentException("ready bookmaker evidence requires verified source time");
            }
        }
    }

    public record MatchEvidence(
            String sourceMatchId,
            Status status,
            int archivedOpeningQuoteCount,
            int eligibleBookmakerCount,
            String reasonCode) { }

    public record AdaptationResult(
            Map<String, Map<String, HeadToHeadOpeningOddsAnalyzer.OpeningOdds>> openingOddsBySourceMatchId,
            List<MatchEvidence> matches,
            List<BookmakerEvidence> bookmakers) {
        public AdaptationResult {
            Map<String, Map<String, HeadToHeadOpeningOddsAnalyzer.OpeningOdds>> copy = new LinkedHashMap<>();
            openingOddsBySourceMatchId.forEach((sourceId, openings) -> copy.put(sourceId, Map.copyOf(openings)));
            openingOddsBySourceMatchId = Map.copyOf(copy);
            matches = List.copyOf(matches);
            bookmakers = List.copyOf(bookmakers);
        }
    }

    private final EuropeanOddsQuoteQueryService quoteQueryService;

    public HistoricalMatchH2hOpeningOddsArchiveAdapter(EuropeanOddsQuoteQueryService quoteQueryService) {
        this.quoteQueryService = Objects.requireNonNull(quoteQueryService, "quoteQueryService");
    }

    public AdaptationResult adapt(HistoricalMatchIdentityProjection.Result projection) throws IOException {
        Objects.requireNonNull(projection, "projection");

        Map<String, Integer> resolvedSourceIdCounts = new HashMap<>();
        for (HistoricalMatchIdentityProjection.ProjectedMatch row : projection.matches()) {
            if (row != null && row.status() == HistoricalMatchIdentityProjection.Status.RESOLVED
                    && !blank(row.sourceMatchId())) {
                resolvedSourceIdCounts.merge(row.sourceMatchId(), 1, Integer::sum);
            }
        }

        Map<String, Map<String, HeadToHeadOpeningOddsAnalyzer.OpeningOdds>> openingsByMatch =
                new LinkedHashMap<>();
        List<MatchEvidence> matchEvidence = new ArrayList<>();
        List<BookmakerEvidence> bookmakerEvidence = new ArrayList<>();

        for (HistoricalMatchIdentityProjection.ProjectedMatch row : projection.matches()) {
            if (row == null || row.status() != HistoricalMatchIdentityProjection.Status.RESOLVED
                    || blank(row.sourceMatchId())
                    || resolvedSourceIdCounts.getOrDefault(row.sourceMatchId(), 0) != 1) {
                continue;
            }

            List<Observation> archived = quoteQueryService.query(
                    EuropeanOddsQuoteQuery.forSourceMatch(row.sourceMatchId()));
            List<Observation> openingRows = archived.stream()
                    .filter(observation -> isH2hOpening(observation.quote()))
                    .toList();

            Map<String, List<Observation>> byBookmaker = new TreeMap<>();
            for (Observation observation : openingRows) {
                byBookmaker.computeIfAbsent(observation.quote().bookmaker().bookmakerId(),
                        ignored -> new ArrayList<>()).add(observation);
            }

            Map<String, HeadToHeadOpeningOddsAnalyzer.OpeningOdds> matchOpenings = new LinkedHashMap<>();
            for (Map.Entry<String, List<Observation>> entry : byBookmaker.entrySet()) {
                BookmakerEvidence evidence = buildBookmakerEvidence(row.sourceMatchId(),
                        entry.getKey(), entry.getValue());
                bookmakerEvidence.add(evidence);
                if (evidence.status() == BookmakerStatus.READY) {
                    Map<String, BigDecimal> odds = new LinkedHashMap<>();
                    for (Observation observation : entry.getValue()) {
                        odds.put(observation.quote().outcomeKey(), observation.quote().odds());
                    }
                    matchOpenings.put(entry.getKey(),
                            new HeadToHeadOpeningOddsAnalyzer.OpeningOdds(odds, true));
                }
            }

            if (!matchOpenings.isEmpty()) openingsByMatch.put(row.sourceMatchId(), Map.copyOf(matchOpenings));
            Status status = openingRows.isEmpty() ? Status.NO_OPENING_QUOTES
                    : matchOpenings.isEmpty() ? Status.NO_ELIGIBLE_BOOKMAKER_OPENINGS : Status.READY;
            matchEvidence.add(new MatchEvidence(row.sourceMatchId(), status, openingRows.size(),
                    matchOpenings.size(), switch (status) {
                        case READY -> "EXACT_SOURCE_MATCH_ID_AND_VERIFIED_BOOKMAKER_OPENINGS";
                        case NO_OPENING_QUOTES -> "NO_ARCHIVED_FULL_TIME_1X2_OPENING_QUOTES_FOR_SOURCE_MATCH";
                        case NO_ELIGIBLE_BOOKMAKER_OPENINGS -> "ALL_ARCHIVED_OPENINGS_FAILED_STRICT_EVIDENCE_CHECKS";
                    }));
        }

        return new AdaptationResult(openingsByMatch, matchEvidence, bookmakerEvidence);
    }

    private static BookmakerEvidence buildBookmakerEvidence(
            String sourceMatchId, String bookmakerId, List<Observation> rows) {
        String canonicalName = rows.get(0).quote().bookmaker().canonicalName();
        List<String> quoteIds = rows.stream().map(row -> row.quote().quoteId()).sorted().toList();
        Set<String> marketKeys = new HashSet<>();
        Set<Instant> sourceTimes = new HashSet<>();
        Map<String, BigDecimal> outcomes = new HashMap<>();
        boolean duplicateOutcome = false;
        boolean unverifiedTime = false;

        for (Observation observation : rows) {
            EuropeanOddsQuoteRecord quote = observation.quote();
            marketKeys.add(quote.sourceMarketKey());
            Instant sourceTime = observation.normalizedSourceTime();
            if (sourceTime == null) unverifiedTime = true;
            else sourceTimes.add(sourceTime);
            if (outcomes.putIfAbsent(quote.outcomeKey(), quote.odds()) != null) duplicateOutcome = true;
        }

        BookmakerStatus status;
        String reason;
        Instant verifiedTime = null;
        if (marketKeys.size() != 1) {
            status = BookmakerStatus.AMBIGUOUS_OPENING_MARKET;
            reason = "MORE_THAN_ONE_SOURCE_MARKET_KEY_FOR_BOOKMAKER";
        } else if (unverifiedTime || sourceTimes.size() != 1) {
            status = BookmakerStatus.OPENING_TIME_UNVERIFIED;
            reason = "OPENING_QUOTES_DO_NOT_HAVE_ONE_VERIFIED_COMMON_SOURCE_TIME";
        } else if (duplicateOutcome) {
            status = BookmakerStatus.CONFLICTING_OPENING_QUOTES;
            reason = "DUPLICATE_OUTCOME_QUOTE_FOR_BOOKMAKER_OPENING";
        } else if (!outcomes.keySet().equals(Set.copyOf(OUTCOMES))) {
            status = BookmakerStatus.INCOMPLETE_OPENING;
            reason = "OPENING_DOES_NOT_CONTAIN_EXACTLY_1_X_2_OUTCOMES";
        } else {
            status = BookmakerStatus.READY;
            reason = "EXACTLY_ONE_COMPLETE_1X2_OPENING_AT_VERIFIED_SOURCE_TIME";
            verifiedTime = sourceTimes.iterator().next();
        }
        return new BookmakerEvidence(sourceMatchId, bookmakerId, canonicalName, status,
                rows.size(), verifiedTime, quoteIds, reason);
    }

    private static boolean isH2hOpening(EuropeanOddsQuoteRecord quote) {
        return quote.quoteType() == EuropeanOddsQuoteType.OPENING
                && quote.marketType() == OddsMarketType.ONE_X_TWO
                && quote.period() == OddsPeriod.FULL_TIME
                && quote.marketLine().isBlank()
                && OUTCOMES.contains(quote.outcomeKey());
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
