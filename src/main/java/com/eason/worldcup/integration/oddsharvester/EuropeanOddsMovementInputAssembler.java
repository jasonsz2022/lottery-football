package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsQuoteRecord;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsQuoteType;
import com.eason.worldcup.integration.oddsharvester.model.OddsMarketType;
import com.eason.worldcup.integration.oddsharvester.model.OddsPeriod;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsMatchAssociationProjection;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsMatchAwareQuoteQueryService;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsQuoteQuery;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsQuoteQueryService;
import com.eason.worldcup.model.MatchSchedule;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * Read-only adapter from verified archived quote evidence to the existing
 * OddsMovementAnalyzer input contract. It does not execute the analyzer.
 *
 * The analyzer's Observation.capturedAt slot is populated with the verified
 * normalized SOURCE timestamp. Collector capture time is never substituted.
 */
public final class EuropeanOddsMovementInputAssembler {
    private static final List<String> OUTCOMES = List.of("1", "X", "2");

    public enum EvidenceStatus {
        READY,
        MISSING_OPENING,
        OPENING_TIME_UNVERIFIED,
        INCOMPLETE_OPENING,
        AMBIGUOUS_MARKET,
        CONFLICTING_QUOTES,
        NO_POST_OPENING_NODES
    }

    public record BookmakerEvidence(
            String bookmakerId,
            EvidenceStatus status,
            int archivedQuoteCount,
            int usableObservationCount,
            String reason) { }

    public record Assembly(
            List<OddsMovementAnalyzer.BookmakerSeries> bookmakerSeries,
            List<BookmakerEvidence> evidence) {
        public Assembly {
            bookmakerSeries = List.copyOf(bookmakerSeries);
            evidence = List.copyOf(evidence);
        }
    }

    private record Snapshot(Instant sourceTime, Map<String, BigDecimal> odds) { }

    private record NodeKey(EuropeanOddsQuoteType quoteType, Instant sourceTime) { }

    private record SnapshotBuild(List<Snapshot> complete, boolean conflict, boolean incomplete) { }

    private final EuropeanOddsMatchAwareQuoteQueryService queryService;

    public EuropeanOddsMovementInputAssembler(EuropeanOddsMatchAwareQuoteQueryService queryService) {
        this.queryService = Objects.requireNonNull(queryService, "queryService");
    }

    public Assembly assemble(
            String applicationMatchId,
            List<MatchSchedule> schedules,
            List<String> selectedCoreBookmakerIds) throws IOException {
        if (applicationMatchId == null || applicationMatchId.isBlank()) {
            throw new IllegalArgumentException("applicationMatchId is required");
        }
        Objects.requireNonNull(schedules, "schedules");
        Objects.requireNonNull(selectedCoreBookmakerIds, "selectedCoreBookmakerIds");
        if (selectedCoreBookmakerIds.isEmpty() || selectedCoreBookmakerIds.size() > 4) {
            throw new IllegalArgumentException("between one and four core bookmaker IDs must be selected");
        }
        Set<String> unique = new LinkedHashSet<>();
        for (String id : selectedCoreBookmakerIds) {
            if (id == null || id.isBlank()) throw new IllegalArgumentException("core bookmaker ID must not be blank");
            if (!unique.add(id.trim())) throw new IllegalArgumentException("duplicate core bookmaker ID: " + id);
        }

        List<EuropeanOddsMatchAssociationProjection.AssociatedObservation> associated =
                queryService.query(EuropeanOddsQuoteQuery.forApplicationMatch(applicationMatchId), schedules);
        List<EuropeanOddsQuoteQueryService.Observation> quotes = associated.stream()
                .map(EuropeanOddsMatchAssociationProjection.AssociatedObservation::observation)
                .filter(row -> row.quote().marketType() == OddsMarketType.ONE_X_TWO)
                .filter(row -> row.quote().period() == OddsPeriod.FULL_TIME)
                .filter(row -> row.quote().marketLine().isBlank())
                .toList();

        List<OddsMovementAnalyzer.BookmakerSeries> series = new ArrayList<>();
        List<BookmakerEvidence> evidence = new ArrayList<>();
        for (String requestedId : unique) {
            String bookmakerId = requestedId.trim();
            List<EuropeanOddsQuoteQueryService.Observation> bookmakerQuotes = quotes.stream()
                    .filter(row -> bookmakerId.equals(row.quote().bookmaker().bookmakerId()))
                    .toList();
            series.add(buildSeries(bookmakerId, bookmakerQuotes, evidence));
        }
        return new Assembly(series, evidence);
    }

    private static OddsMovementAnalyzer.BookmakerSeries buildSeries(
            String bookmakerId,
            List<EuropeanOddsQuoteQueryService.Observation> rows,
            List<BookmakerEvidence> diagnostics) {
        if (rows.isEmpty()) {
            diagnostics.add(new BookmakerEvidence(bookmakerId, EvidenceStatus.MISSING_OPENING,
                    0, 0, "NO_MATCHED_FULL_TIME_1X2_QUOTES_FOR_SELECTED_BOOKMAKER"));
            return unverifiedSeries(bookmakerId);
        }

        Set<String> marketKeys = new LinkedHashSet<>();
        rows.forEach(row -> marketKeys.add(row.quote().sourceMarketKey()));
        if (marketKeys.size() != 1) {
            diagnostics.add(new BookmakerEvidence(bookmakerId, EvidenceStatus.AMBIGUOUS_MARKET,
                    rows.size(), 0, "MORE_THAN_ONE_SOURCE_1X2_MARKET_KEY"));
            return unverifiedSeries(bookmakerId);
        }
        String marketKey = marketKeys.iterator().next();

        List<EuropeanOddsQuoteQueryService.Observation> openingRows = rows.stream()
                .filter(row -> row.quote().quoteType() == EuropeanOddsQuoteType.OPENING)
                .filter(row -> row.quote().sourceMarketKey().equals(marketKey))
                .toList();
        if (openingRows.isEmpty()) {
            diagnostics.add(new BookmakerEvidence(bookmakerId, EvidenceStatus.MISSING_OPENING,
                    rows.size(), 0, "NO_EXPLICIT_OPENING_QUOTES"));
            return unverifiedSeries(bookmakerId);
        }

        SnapshotBuild openingBuild = snapshots(openingRows);
        if (openingBuild.conflict()) {
            diagnostics.add(new BookmakerEvidence(bookmakerId, EvidenceStatus.CONFLICTING_QUOTES,
                    rows.size(), 0, "CONFLICTING_OPENING_VALUES_AT_SAME_VERIFIED_SOURCE_TIME"));
            return unverifiedSeries(bookmakerId);
        }
        if (openingRows.stream().anyMatch(row -> row.normalizedSourceTime() == null)) {
            diagnostics.add(new BookmakerEvidence(bookmakerId, EvidenceStatus.OPENING_TIME_UNVERIFIED,
                    rows.size(), 0, "AT_LEAST_ONE_OPENING_QUOTE_HAS_UNVERIFIED_SOURCE_TIME"));
            return unverifiedSeries(bookmakerId);
        }
        if (openingBuild.incomplete() || openingBuild.complete().isEmpty()) {
            diagnostics.add(new BookmakerEvidence(bookmakerId, EvidenceStatus.INCOMPLETE_OPENING,
                    rows.size(), 0, "OPENING_EVIDENCE_CONTAINS_AN_INCOMPLETE_THREE_OUTCOME_SNAPSHOT"));
            return unverifiedSeries(bookmakerId);
        }

        Snapshot opening = openingBuild.complete().stream()
                .min(Comparator.comparing(Snapshot::sourceTime)).orElseThrow();
        List<EuropeanOddsQuoteQueryService.Observation> movementRows = rows.stream()
                .filter(row -> row.quote().quoteType() == EuropeanOddsQuoteType.HISTORY
                        || row.quote().quoteType() == EuropeanOddsQuoteType.CURRENT)
                .toList();
        SnapshotBuild movementBuild = snapshots(movementRows);
        if (movementBuild.conflict()) {
            diagnostics.add(new BookmakerEvidence(bookmakerId, EvidenceStatus.CONFLICTING_QUOTES,
                    rows.size(), 0, "CONFLICTING_MOVEMENT_VALUES_AT_SAME_VERIFIED_SOURCE_TIME"));
            return unverifiedSeries(bookmakerId);
        }
        List<OddsMovementAnalyzer.Observation> observations = movementBuild.complete().stream()
                .filter(snapshot -> !snapshot.sourceTime().isBefore(opening.sourceTime()))
                .map(snapshot -> new OddsMovementAnalyzer.Observation(snapshot.sourceTime(), snapshot.odds()))
                .toList();

        EvidenceStatus status = observations.isEmpty()
                ? EvidenceStatus.NO_POST_OPENING_NODES : EvidenceStatus.READY;
        diagnostics.add(new BookmakerEvidence(bookmakerId, status, rows.size(), observations.size(),
                status == EvidenceStatus.READY ? "VERIFIED_OPENING_AND_SOURCE_TIME_NODES"
                        : "NO_COMPLETE_VERIFIED_HISTORY_OR_CURRENT_NODE_AT_OR_AFTER_OPENING"));
        return new OddsMovementAnalyzer.BookmakerSeries(
                bookmakerId, true, opening.sourceTime(), opening.odds(), observations);
    }

    /**
     * Builds complete snapshots independently for each quote type and source
     * instant. HISTORY and CURRENT rows can never supply missing outcomes to
     * one another. If both types provide a node at the same instant, their
     * complete values must agree or the bookmaker is rejected as conflicting.
     */
    private static SnapshotBuild snapshots(List<EuropeanOddsQuoteQueryService.Observation> rows) {
        Comparator<NodeKey> keyOrder = Comparator
                .comparing(NodeKey::quoteType)
                .thenComparing(NodeKey::sourceTime);
        Map<NodeKey, Map<String, BigDecimal>> byNode = new TreeMap<>(keyOrder);
        boolean conflict = false;
        boolean incomplete = false;
        for (EuropeanOddsQuoteQueryService.Observation row : rows) {
            Instant sourceTime = row.normalizedSourceTime();
            if (sourceTime == null) continue;
            EuropeanOddsQuoteRecord quote = row.quote();
            if (!OUTCOMES.contains(quote.outcomeKey())) continue;
            NodeKey key = new NodeKey(quote.quoteType(), sourceTime);
            Map<String, BigDecimal> values = byNode.computeIfAbsent(key, ignored -> new LinkedHashMap<>());
            BigDecimal prior = values.putIfAbsent(quote.outcomeKey(), quote.odds());
            if (prior != null && prior.compareTo(quote.odds()) != 0) conflict = true;
        }

        Map<Instant, Snapshot> completeByTime = new TreeMap<>();
        for (Map.Entry<NodeKey, Map<String, BigDecimal>> entry : byNode.entrySet()) {
            if (!entry.getValue().keySet().containsAll(OUTCOMES)) {
                incomplete = true;
                continue;
            }
            Map<String, BigDecimal> ordered = new LinkedHashMap<>();
            OUTCOMES.forEach(outcome -> ordered.put(outcome, entry.getValue().get(outcome)));
            Snapshot snapshot = new Snapshot(entry.getKey().sourceTime(), Map.copyOf(ordered));
            Snapshot prior = completeByTime.putIfAbsent(snapshot.sourceTime(), snapshot);
            if (prior != null && !sameOdds(prior.odds(), snapshot.odds())) conflict = true;
        }
        return new SnapshotBuild(List.copyOf(completeByTime.values()), conflict, incomplete);
    }

    private static boolean sameOdds(Map<String, BigDecimal> left, Map<String, BigDecimal> right) {
        return OUTCOMES.stream().allMatch(outcome ->
                left.get(outcome).compareTo(right.get(outcome)) == 0);
    }

    private static OddsMovementAnalyzer.BookmakerSeries unverifiedSeries(String bookmakerId) {
        return new OddsMovementAnalyzer.BookmakerSeries(bookmakerId, false, null, Map.of(), List.of());
    }
}
