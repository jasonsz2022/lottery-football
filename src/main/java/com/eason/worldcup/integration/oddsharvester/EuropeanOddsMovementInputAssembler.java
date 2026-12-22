package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsQuoteRecord;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsQuoteType;
import com.eason.worldcup.integration.oddsharvester.model.OddsMarketType;
import com.eason.worldcup.integration.oddsharvester.model.OddsPeriod;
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

/** Read-only bridge from immutable archived quotes to OddsMovementAnalyzer. */
public final class EuropeanOddsMovementInputAssembler {
    private static final List<String> OUTCOMES = List.of("1", "X", "2");
    public enum EvidenceStatus { READY, MISSING_OPENING, OPENING_TIME_UNVERIFIED, INCOMPLETE_OPENING,
        AMBIGUOUS_MARKET, CONFLICTING_QUOTES, NO_POST_OPENING_NODES, MULTIPLE_OPENING_SNAPSHOTS, INCOMPLETE_MOVEMENT, MOVEMENT_TIME_UNVERIFIED }
    public record BookmakerEvidence(String bookmakerId, EvidenceStatus status, int archivedQuoteCount,
                                    int usableObservationCount, String reason) { }
    public record Assembly(List<OddsMovementAnalyzer.BookmakerSeries> bookmakerSeries,
                           List<BookmakerEvidence> evidence) {
        public Assembly { bookmakerSeries = List.copyOf(bookmakerSeries); evidence = List.copyOf(evidence); }
    }
    private record NodeKey(String batchId, EuropeanOddsQuoteType type, Instant time) { }
    private record LogicalQuoteKey(EuropeanOddsQuoteType type, Instant time, String outcome) { }
    private record Snapshot(Instant time, Map<String, BigDecimal> odds) { }
    private record SnapshotResult(List<Snapshot> snapshots, boolean conflict, boolean incomplete) { }
    private final EuropeanOddsQuoteQueryService queryService;

    public EuropeanOddsMovementInputAssembler(EuropeanOddsQuoteQueryService queryService) {
        this.queryService = Objects.requireNonNull(queryService, "queryService");
    }

    public Assembly assemble(String applicationMatchId, List<MatchSchedule> schedules,
                             List<String> selectedCoreBookmakerIds) throws IOException {
        if (applicationMatchId == null || applicationMatchId.isBlank())
            throw new IllegalArgumentException("applicationMatchId is required");
        Objects.requireNonNull(schedules, "schedules");
        Objects.requireNonNull(selectedCoreBookmakerIds, "selectedCoreBookmakerIds");
        if (selectedCoreBookmakerIds.isEmpty() || selectedCoreBookmakerIds.size() > 4)
            throw new IllegalArgumentException("between one and four bookmaker IDs are required");
        Set<String> ids = new LinkedHashSet<>();
        for (String id : selectedCoreBookmakerIds) {
            if (id == null || id.isBlank()
                    || !ids.add(OddsMovementAnalyzer.normalizeBookmakerKey(id)))
                throw new IllegalArgumentException("bookmaker IDs must be nonblank and unique after normalization");
        }
        // Schedule-aware query returns only exact MATCHED observations for this application fixture.
        List<EuropeanOddsQuoteQueryService.Observation> matched =
                queryService.query(EuropeanOddsQuoteQuery.forApplicationMatch(applicationMatchId), schedules);
        List<EuropeanOddsQuoteQueryService.Observation> eligible = matched.stream()
                .filter(row -> row.quote().marketType() == OddsMarketType.ONE_X_TWO)
                .filter(row -> row.quote().period() == OddsPeriod.FULL_TIME)
                .filter(row -> row.quote().marketLine().isBlank()).toList();
        List<OddsMovementAnalyzer.BookmakerSeries> series = new ArrayList<>();
        List<BookmakerEvidence> evidence = new ArrayList<>();
        for (String id : ids) {
            List<EuropeanOddsQuoteQueryService.Observation> rows = eligible.stream()
                    .filter(row -> id.equals(OddsMovementAnalyzer.normalizeBookmakerKey(row.quote().bookmaker().bookmakerId()))).toList();
            series.add(buildSeries(id, rows, evidence));
        }
        return new Assembly(series, evidence);
    }

    private static OddsMovementAnalyzer.BookmakerSeries buildSeries(String id,
            List<EuropeanOddsQuoteQueryService.Observation> rows, List<BookmakerEvidence> evidence) {
        if (rows.isEmpty()) return reject(id, EvidenceStatus.MISSING_OPENING, 0,
                "NO_EXACTLY_MATCHED_FULL_TIME_1X2_QUOTES", evidence);
        Set<String> marketKeys = new LinkedHashSet<>();
        rows.forEach(row -> marketKeys.add(row.quote().sourceMarketKey()));
        if (marketKeys.size() != 1) return reject(id, EvidenceStatus.AMBIGUOUS_MARKET,
                rows.size(), "MULTIPLE_SOURCE_MARKET_KEYS", evidence);
        String marketKey = marketKeys.iterator().next();
        rows = rows.stream().filter(row -> marketKey.equals(row.quote().sourceMarketKey())).toList();
        List<EuropeanOddsQuoteQueryService.Observation> opening = rows.stream()
                .filter(row -> row.quote().quoteType() == EuropeanOddsQuoteType.OPENING).toList();
        if (opening.isEmpty()) return reject(id, EvidenceStatus.MISSING_OPENING, rows.size(),
                "NO_EXPLICIT_OPENING_QUOTES", evidence);
        if (opening.stream().anyMatch(row -> row.normalizedSourceTime() == null))
            return reject(id, EvidenceStatus.OPENING_TIME_UNVERIFIED, rows.size(),
                    "OPENING_SOURCE_TIME_UNVERIFIED", evidence);
        SnapshotResult open = snapshots(opening);
        if (open.conflict()) return reject(id, EvidenceStatus.CONFLICTING_QUOTES, rows.size(),
                "CONFLICTING_OPENING_QUOTES", evidence);
        if (open.incomplete() || open.snapshots().isEmpty())
            return reject(id, EvidenceStatus.INCOMPLETE_OPENING, rows.size(),
                    "OPENING_DOES_NOT_CONTAIN_COMPLETE_1X2_SNAPSHOT", evidence);
        if (open.snapshots().size() != 1) return reject(id, EvidenceStatus.MULTIPLE_OPENING_SNAPSHOTS,
                rows.size(), "MULTIPLE_DISTINCT_OPENING_TIMESTAMPS", evidence);
        Snapshot first = open.snapshots().get(0);
        List<EuropeanOddsQuoteQueryService.Observation> movement = rows.stream()
                .filter(row -> row.quote().quoteType() == EuropeanOddsQuoteType.HISTORY
                        || row.quote().quoteType() == EuropeanOddsQuoteType.CURRENT).toList();
        if (movement.stream().anyMatch(row -> row.normalizedSourceTime() == null))
            return reject(id, EvidenceStatus.MOVEMENT_TIME_UNVERIFIED, rows.size(),
                    "MOVEMENT_SOURCE_TIME_UNVERIFIED", evidence);
        SnapshotResult moves = snapshots(movement);
        if (moves.conflict()) return reject(id, EvidenceStatus.CONFLICTING_QUOTES, rows.size(),
                "CONFLICTING_MOVEMENT_QUOTES", evidence);
        if (moves.incomplete()) return reject(id, EvidenceStatus.INCOMPLETE_MOVEMENT, rows.size(),
                "INCOMPLETE_MOVEMENT_1X2_SNAPSHOT", evidence);
        List<OddsMovementAnalyzer.Observation> observations = moves.snapshots().stream()
                .filter(s -> !s.time().isBefore(first.time()))
                .map(s -> new OddsMovementAnalyzer.Observation(s.time(), s.odds())).toList();
        EvidenceStatus status = observations.isEmpty() ? EvidenceStatus.NO_POST_OPENING_NODES : EvidenceStatus.READY;
        evidence.add(new BookmakerEvidence(id, status, rows.size(), observations.size(),
                status == EvidenceStatus.READY ? "VERIFIED_SOURCE_TIME_SNAPSHOTS"
                        : "NO_COMPLETE_VERIFIED_NODE_AT_OR_AFTER_OPENING"));
        return new OddsMovementAnalyzer.BookmakerSeries(id, true, first.time(), first.odds(), observations);
    }

    private static SnapshotResult snapshots(List<EuropeanOddsQuoteQueryService.Observation> rows) {
        Map<NodeKey, Map<String, BigDecimal>> nodes = new TreeMap<>(
                Comparator.comparing(NodeKey::type).thenComparing(NodeKey::time).thenComparing(NodeKey::batchId));
        boolean conflict = false, incomplete = false;
        // Detect contradictory evidence across immutable batches without ever merging
        // their outcomes into one synthetic 1X2 snapshot.
        Map<LogicalQuoteKey, BigDecimal> logicalValues = new LinkedHashMap<>();
        for (var row : rows) {
            Instant time = row.normalizedSourceTime();
            if (time == null) continue;
            EuropeanOddsQuoteRecord quote = row.quote();
            if (!OUTCOMES.contains(quote.outcomeKey())) continue;
            BigDecimal logicalPrior = logicalValues.putIfAbsent(
                    new LogicalQuoteKey(quote.quoteType(), time, quote.outcomeKey()), quote.odds());
            if (logicalPrior != null && logicalPrior.compareTo(quote.odds()) != 0) conflict = true;
            Map<String, BigDecimal> values = nodes.computeIfAbsent(new NodeKey(row.batchId(), quote.quoteType(), time),
                    ignored -> new LinkedHashMap<>());
            BigDecimal prior = values.putIfAbsent(quote.outcomeKey(), quote.odds());
            if (prior != null && prior.compareTo(quote.odds()) != 0) conflict = true;
        }
        Map<Instant, Snapshot> complete = new TreeMap<>();
        for (var entry : nodes.entrySet()) {
            if (!entry.getValue().keySet().containsAll(OUTCOMES)) { incomplete = true; continue; }
            Map<String, BigDecimal> ordered = new LinkedHashMap<>();
            OUTCOMES.forEach(key -> ordered.put(key, entry.getValue().get(key)));
            Snapshot current = new Snapshot(entry.getKey().time(), Map.copyOf(ordered));
            Snapshot prior = complete.putIfAbsent(current.time(), current);
            if (prior != null && OUTCOMES.stream().anyMatch(key ->
                    prior.odds().get(key).compareTo(current.odds().get(key)) != 0)) conflict = true;
        }
        return new SnapshotResult(List.copyOf(complete.values()), conflict, incomplete);
    }

    private static OddsMovementAnalyzer.BookmakerSeries reject(String id, EvidenceStatus status,
            int count, String reason, List<BookmakerEvidence> evidence) {
        evidence.add(new BookmakerEvidence(id, status, count, 0, reason));
        return new OddsMovementAnalyzer.BookmakerSeries(id, false, null, Map.of(), List.of());
    }
}