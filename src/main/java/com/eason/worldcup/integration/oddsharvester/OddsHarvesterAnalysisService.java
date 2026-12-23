package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsQuoteRecord;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsQuoteType;
import com.eason.worldcup.integration.oddsharvester.model.OddsMarketType;
import com.eason.worldcup.integration.oddsharvester.model.OddsPeriod;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsQuoteQuery;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsQuoteQueryService;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsMatchAssociationProjection;
import com.eason.worldcup.model.MatchSchedule;
import com.eason.worldcup.service.DataRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Read-only production adapters for the two agreed offline analyzers.
 * The JSON archive remains authoritative; this service never writes or collects odds.
 */
@Service
public class OddsHarvesterAnalysisService {
    private static final List<String> ONE_X_TWO = List.of("1", "X", "2");

    private final EuropeanOddsQuoteQueryService queryService;
    private final EuropeanOddsMovementInputAssembler movementInputAssembler;
    private final DataRepository dataRepository;
    private final OddsMovementAnalyzer movementAnalyzer = new OddsMovementAnalyzer();
    private final HeadToHeadOpeningOddsAnalyzer headToHeadAnalyzer = new HeadToHeadOpeningOddsAnalyzer();
    private final VerifiedH2HIdentityRegistry identityRegistry;
    private final VerifiedH2HHistoryEvidence historyEvidence;

    /** Compatibility constructor: both H2H trust boundaries fail closed by default. */
    public OddsHarvesterAnalysisService(
            EuropeanOddsQuoteQueryService queryService,
            DataRepository dataRepository) {
        this(queryService, dataRepository,
                new VerifiedH2HIdentityRegistry(List.of(), List.of(), List.of()),
                new FailClosedH2HHistoryEvidenceStore());
    }

    /** Compatibility constructor for isolated evidence-store tests; identity remains fail-closed. */
    public OddsHarvesterAnalysisService(
            EuropeanOddsQuoteQueryService queryService,
            DataRepository dataRepository,
            VerifiedH2HHistoryEvidence.EvidenceStore evidenceStore) {
        this(queryService, dataRepository,
                new VerifiedH2HIdentityRegistry(List.of(), List.of(), List.of()), evidenceStore);
    }

    @Autowired
    public OddsHarvesterAnalysisService(
            EuropeanOddsQuoteQueryService queryService,
            DataRepository dataRepository,
            VerifiedH2HIdentityRegistry identityRegistry,
            VerifiedH2HHistoryEvidence.EvidenceStore evidenceStore) {
        this.queryService = queryService;
        this.movementInputAssembler = new EuropeanOddsMovementInputAssembler(queryService);
        this.dataRepository = dataRepository;
        this.identityRegistry = java.util.Objects.requireNonNull(identityRegistry, "identityRegistry");
        this.historyEvidence = new VerifiedH2HHistoryEvidence(evidenceStore);
    }

    /**
     * Analyzes only uniquely schedule-associated full-time 1X2 observations.
     * Core bookmaker IDs are explicit caller input; no coverage-based guessing occurs.
     * All quote evidence is validated by the shared fail-closed movement assembler.
     */
    public OddsMovementAnalyzer.Evaluation analyzeMovement(
            String applicationMatchId, List<String> coreBookmakerIds) throws IOException {
        if (applicationMatchId == null || applicationMatchId.isBlank()) {
            throw new IllegalArgumentException("applicationMatchId is required");
        }
        List<String> selected = normalizeSelection(coreBookmakerIds);
        List<MatchSchedule> schedules = dataRepository.getSchedules();
        EuropeanOddsMovementInputAssembler.Assembly assembly = movementInputAssembler.assemble(
                applicationMatchId, schedules == null ? List.of() : schedules, selected);
        return movementAnalyzer.analyze(assembly.bookmakerSeries());
    }

    /**
     * Historical results and the complete rolling 24-month fixture set are
     * verified against a server-owned evidence store before archive quote hydration.
     * Caller-supplied scores are discarded by the verifier.
     */
    public HeadToHeadOpeningOddsAnalyzer.Evaluation analyzeHeadToHead(
            HeadToHeadOpeningOddsAnalyzer.Fixture current,
            List<HeadToHeadOpeningOddsAnalyzer.Fixture> verifiedHistory) throws IOException {
        VerifiedH2HIdentityRegistry.Validation identity;
        try {
            identity = identityRegistry.validate(current, verifiedHistory);
        } catch (RuntimeException registryFailure) {
            return new HeadToHeadOpeningOddsAnalyzer.Evaluation(
                    HeadToHeadOpeningOddsAnalyzer.Status.INSUFFICIENT_HISTORICAL_DATA,
                    null, null, null, null, List.of(), Map.of(), "H2H_IDENTITY_REGISTRY_UNAVAILABLE");
        }
        if (!identity.verified()) {
            return new HeadToHeadOpeningOddsAnalyzer.Evaluation(
                    HeadToHeadOpeningOddsAnalyzer.Status.INSUFFICIENT_HISTORICAL_DATA,
                    null, null, null, null, List.of(), Map.of(), identity.reason());
        }

        VerifiedH2HHistoryEvidence.Validation validation = historyEvidence.validate(current, verifiedHistory);
        if (!validation.valid()) {
            return new HeadToHeadOpeningOddsAnalyzer.Evaluation(
                    HeadToHeadOpeningOddsAnalyzer.Status.INSUFFICIENT_HISTORICAL_DATA,
                    null, null, null, null, List.of(), Map.of(), validation.reason());
        }
        HeadToHeadOpeningOddsAnalyzer.Fixture hydratedCurrent = withArchivedOpenings(current);
        List<HeadToHeadOpeningOddsAnalyzer.Fixture> hydratedHistory = new ArrayList<>();
        for (HeadToHeadOpeningOddsAnalyzer.Fixture fixture : validation.history()) {
            hydratedHistory.add(withArchivedOpenings(fixture));
        }
        return headToHeadAnalyzer.analyze(hydratedCurrent, hydratedHistory);
    }

    private HeadToHeadOpeningOddsAnalyzer.Fixture withArchivedOpenings(
            HeadToHeadOpeningOddsAnalyzer.Fixture fixture) throws IOException {
        if (fixture.fixtureId() == null || fixture.fixtureId().isBlank()) return fixture;
        EuropeanOddsQuoteQuery query = new EuropeanOddsQuoteQuery(
                null, fixture.fixtureId(), null, OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME,
                null, EuropeanOddsQuoteType.OPENING, null, null);
        List<EuropeanOddsMatchAssociationProjection.AssociatedObservation> associated =
                queryService.queryWithAssociations(query, List.of());
        Map<String, Map<SnapshotKey, SnapshotOdds>> grouped = new TreeMap<>();
        Set<String> unresolvedBooks = new HashSet<>();
        for (var row : associated) {
            EuropeanOddsQuoteQueryService.Observation observation = row.observation();
            EuropeanOddsQuoteRecord quote = observation.quote();
            String bookmaker = quote.bookmaker().bookmakerId();
            // With no application schedules supplied, only the precise
            // NO_EXACT_DATE_AND_HOME_AWAY_TEAM_MATCH reason is expected for a
            // retained event with parseable date/time and both team names.
            // Other NO_MATCH reasons (missing teams/time or unusable evidence),
            // as well as ambiguous classifications, fail closed.
            if (row.status() != EuropeanOddsMatchAssociationProjection.Status.NO_MATCH
                    || !"NO_EXACT_DATE_AND_HOME_AWAY_TEAM_MATCH".equals(row.reason())) {
                unresolvedBooks.add(bookmaker);
                continue;
            }
            SnapshotKey key = snapshotKey(observation);
            if (key == null) { unresolvedBooks.add(bookmaker); continue; }
            SnapshotOdds snapshot = grouped.computeIfAbsent(bookmaker, ignored -> new TreeMap<>())
                    .computeIfAbsent(key, ignored -> new SnapshotOdds());
            snapshot.add(quote);
        }
        Map<String, HeadToHeadOpeningOddsAnalyzer.OpeningOdds> openings = new LinkedHashMap<>();
        for (Map.Entry<String, Map<SnapshotKey, SnapshotOdds>> bookmaker : grouped.entrySet()) {
            List<Map<String, BigDecimal>> completeSnapshots = new ArrayList<>();
            boolean conflictingSnapshot = false;
            for (SnapshotOdds snapshot : bookmaker.getValue().values()) {
                if (snapshot.hasConflict()) {
                    conflictingSnapshot = true;
                    break;
                }
                if (snapshot.isCompleteAndValid()) {
                    completeSnapshots.add(Map.copyOf(snapshot.values));
                } else {
                    // An additional partial opening snapshot is unresolved evidence.
                    // Do not silently ignore it merely because another snapshot is complete.
                    unresolvedBooks.add(bookmaker.getKey());
                }
            }
            Map<String, BigDecimal> selected = Map.of();
            if (!conflictingSnapshot && !completeSnapshots.isEmpty()
                    && completeSnapshots.stream().allMatch(candidate ->
                            sameOdds(completeSnapshots.get(0), candidate))) {
                selected = completeSnapshots.get(0);
            } else if (conflictingSnapshot || completeSnapshots.size() > 1) {
                unresolvedBooks.add(bookmaker.getKey());
            }
            boolean verified = !selected.isEmpty() && !unresolvedBooks.contains(bookmaker.getKey());
            openings.put(bookmaker.getKey(), new HeadToHeadOpeningOddsAnalyzer.OpeningOdds(selected, verified));
        }
        return new HeadToHeadOpeningOddsAnalyzer.Fixture(
                fixture.fixtureId(), fixture.competitionId(), fixture.date(),
                fixture.homeTeamId(), fixture.awayTeamId(), fixture.homeScore(), fixture.awayScore(), openings);
    }

    private static boolean sameOdds(Map<String, BigDecimal> left, Map<String, BigDecimal> right) {
        if (!left.keySet().equals(right.keySet())) return false;
        return left.entrySet().stream().allMatch(entry -> {
            BigDecimal other = right.get(entry.getKey());
            return other != null && entry.getValue().compareTo(other) == 0;
        });
    }

    private static List<String> normalizeSelection(List<String> bookmakerIds) {
        if (bookmakerIds == null || bookmakerIds.size() < 3 || bookmakerIds.size() > 4) {
            throw new IllegalArgumentException("between three and four explicit coreBookmakerIds are required");
        }
        Set<String> unique = new LinkedHashSet<>();
        for (String id : bookmakerIds) {
            if (id == null || id.isBlank() || !unique.add(id.trim())) {
                throw new IllegalArgumentException("coreBookmakerIds must be nonblank and unique");
            }
        }
        return List.copyOf(unique);
    }

    private static SnapshotKey snapshotKey(EuropeanOddsQuoteQueryService.Observation observation) {
        EuropeanOddsQuoteRecord quote = observation.quote();
        var sourceTime = quote.sourceTimestamp();
        if (sourceTime == null || !sourceTime.isUsableForChronologicalAnalysis()) return null;
        return new SnapshotKey(observation.batchId(), quote.capturedAt(), sourceTime.normalizedInstant(),
                quote.bookmaker().bookmakerId(), quote.sourceMarketKey(), quote.marketLine(), quote.quoteType());
    }

    private record SnapshotKey(String batchId, Instant capturedAt, Instant sourceTime,
                               String bookmakerId, String marketKey, String marketLine,
                               EuropeanOddsQuoteType quoteType) implements Comparable<SnapshotKey> {
        @Override public int compareTo(SnapshotKey other) {
            int c = sourceTime.compareTo(other.sourceTime); if (c != 0) return c;
            c = capturedAt.compareTo(other.capturedAt); if (c != 0) return c;
            c = batchId.compareTo(other.batchId); if (c != 0) return c;
            c = marketKey.compareTo(other.marketKey); if (c != 0) return c;
            c = marketLine.compareTo(other.marketLine); if (c != 0) return c;
            return quoteType.compareTo(other.quoteType);
        }
    }

    private static final class SnapshotOdds {
        private final Map<String, BigDecimal> values = new LinkedHashMap<>();
        private boolean conflict;
        private void add(EuropeanOddsQuoteRecord quote) {
            BigDecimal previous = values.putIfAbsent(quote.outcomeKey(), quote.odds());
            if (previous != null && previous.compareTo(quote.odds()) != 0) conflict = true;
        }
        private boolean hasConflict() { return conflict; }
        private boolean isCompleteAndValid() { return !conflict && values.keySet().containsAll(ONE_X_TWO); }
    }
}
