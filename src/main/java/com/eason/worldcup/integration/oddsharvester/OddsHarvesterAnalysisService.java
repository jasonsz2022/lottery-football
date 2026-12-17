package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsQuoteRecord;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsQuoteType;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsSourceTimestamp;
import com.eason.worldcup.integration.oddsharvester.model.OddsMarketType;
import com.eason.worldcup.integration.oddsharvester.model.OddsPeriod;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsMatchAssociationProjection;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsQuoteQuery;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsQuoteQueryService;
import com.eason.worldcup.model.MatchSchedule;
import com.eason.worldcup.service.DataRepository;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.HashSet;

/**
 * Read-only production adapters for the two agreed offline analyzers.
 * The JSON archive remains authoritative; this service never writes or collects odds.
 */
@Service
public class OddsHarvesterAnalysisService {
    private static final List<String> ONE_X_TWO = List.of("1", "X", "2");

    private final EuropeanOddsQuoteQueryService queryService;
    private final DataRepository dataRepository;
    private final OddsMovementAnalyzer movementAnalyzer = new OddsMovementAnalyzer();
    private final HeadToHeadOpeningOddsAnalyzer headToHeadAnalyzer = new HeadToHeadOpeningOddsAnalyzer();

    public OddsHarvesterAnalysisService(
            EuropeanOddsQuoteQueryService queryService,
            DataRepository dataRepository) {
        this.queryService = queryService;
        this.dataRepository = dataRepository;
    }

    /**
     * Analyzes only uniquely schedule-associated full-time 1X2 observations.
     * Core bookmaker IDs are explicit caller input; no coverage-based guessing occurs.
     */
    public OddsMovementAnalyzer.Evaluation analyzeMovement(
            String applicationMatchId, List<String> coreBookmakerIds) throws IOException {
        if (applicationMatchId == null || applicationMatchId.isBlank()) {
            throw new IllegalArgumentException("applicationMatchId is required");
        }
        List<String> selected = normalizeSelection(coreBookmakerIds);
        var query = new EuropeanOddsQuoteQuery(
                applicationMatchId, null, null, OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME,
                null, null, null, null);
        List<MatchSchedule> schedules = dataRepository.getSchedules();
        List<EuropeanOddsMatchAssociationProjection.AssociatedObservation> associated =
                queryService.queryWithAssociations(query, schedules == null ? List.of() : schedules);

        Map<String, List<EuropeanOddsQuoteQueryService.Observation>> byBookmaker = new LinkedHashMap<>();
        selected.forEach(id -> byBookmaker.put(id, new ArrayList<>()));
        for (var row : associated) {
            if (row.status() != EuropeanOddsMatchAssociationProjection.Status.MATCHED
                    || !applicationMatchId.equals(row.applicationMatchId())) {
                continue;
            }
            EuropeanOddsQuoteRecord quote = row.observation().quote();
            String bookmakerId = quote.bookmaker().bookmakerId();
            if (byBookmaker.containsKey(bookmakerId)
                    && quote.marketType() == OddsMarketType.ONE_X_TWO
                    && quote.period() == OddsPeriod.FULL_TIME
                    && quote.quoteType() != EuropeanOddsQuoteType.CURRENT) {
                byBookmaker.get(bookmakerId).add(row.observation());
            }
        }

        List<OddsMovementAnalyzer.BookmakerSeries> series = selected.stream()
                .map(id -> toBookmakerSeries(id, byBookmaker.get(id)))
                .toList();
        return movementAnalyzer.analyze(series);
    }

    /**
     * Fixture IDs in this request are explicit OddsHarvester source event IDs.
     * Team/competition identities and verified historical results remain caller supplied;
     * opening prices are rebuilt only from the matching archived full-time 1X2 quotes.
     */
    public HeadToHeadOpeningOddsAnalyzer.Evaluation analyzeHeadToHead(
            HeadToHeadOpeningOddsAnalyzer.Fixture current,
            List<HeadToHeadOpeningOddsAnalyzer.Fixture> verifiedHistory) throws IOException {
        if (current == null || verifiedHistory == null) {
            return headToHeadAnalyzer.analyze(current, verifiedHistory);
        }
        HeadToHeadOpeningOddsAnalyzer.Fixture hydratedCurrent = withArchivedOpenings(current);
        List<HeadToHeadOpeningOddsAnalyzer.Fixture> hydratedHistory = new ArrayList<>();
        for (HeadToHeadOpeningOddsAnalyzer.Fixture fixture : verifiedHistory) {
            hydratedHistory.add(fixture == null ? null : withArchivedOpenings(fixture));
        }
        return headToHeadAnalyzer.analyze(hydratedCurrent, hydratedHistory);
    }

    private HeadToHeadOpeningOddsAnalyzer.Fixture withArchivedOpenings(
            HeadToHeadOpeningOddsAnalyzer.Fixture fixture) throws IOException {
        if (fixture.fixtureId() == null || fixture.fixtureId().isBlank()) return fixture;
        EuropeanOddsQuoteQuery query = new EuropeanOddsQuoteQuery(
                null, fixture.fixtureId(), null, OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME,
                null, EuropeanOddsQuoteType.OPENING, null, null);
        List<EuropeanOddsQuoteQueryService.Observation> observations = queryService.query(query);
        Map<String, Map<SnapshotKey, SnapshotOdds>> grouped = new TreeMap<>();
        Set<String> unresolvedBooks = new HashSet<>();
        for (var observation : observations) {
            EuropeanOddsQuoteRecord quote = observation.quote();
            String bookmaker = quote.bookmaker().bookmakerId();
            SnapshotKey key = snapshotKey(observation);
            if (key == null) { unresolvedBooks.add(bookmaker); continue; }
            SnapshotOdds snapshot = grouped.computeIfAbsent(bookmaker, ignored -> new TreeMap<>())
                    .computeIfAbsent(key, ignored -> new SnapshotOdds());
            snapshot.add(quote);
        }
        Map<String, HeadToHeadOpeningOddsAnalyzer.OpeningOdds> openings = new LinkedHashMap<>();
        for (Map.Entry<String, Map<SnapshotKey, SnapshotOdds>> bookmaker : grouped.entrySet()) {
            Map<String, BigDecimal> selected = Map.of();
            for (SnapshotOdds snapshot : bookmaker.getValue().values()) {
                if (snapshot.isCompleteAndValid()) { selected = Map.copyOf(snapshot.values); break; }
            }
            boolean verified = !selected.isEmpty() && !unresolvedBooks.contains(bookmaker.getKey());
            openings.put(bookmaker.getKey(), new HeadToHeadOpeningOddsAnalyzer.OpeningOdds(selected, verified));
        }
        return new HeadToHeadOpeningOddsAnalyzer.Fixture(
                fixture.fixtureId(), fixture.competitionId(), fixture.date(),
                fixture.homeTeamId(), fixture.awayTeamId(), fixture.homeScore(), fixture.awayScore(), openings);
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

    private static OddsMovementAnalyzer.BookmakerSeries toBookmakerSeries(
            String bookmakerId, List<EuropeanOddsQuoteQueryService.Observation> quotes) {
        Map<SnapshotKey, SnapshotOdds> openingSnapshots = new TreeMap<>();
        Map<SnapshotKey, SnapshotOdds> historySnapshots = new TreeMap<>();
        boolean unresolvedOpeningTime = false;
        for (var observation : quotes) {
            EuropeanOddsQuoteRecord quote = observation.quote();
            SnapshotKey key = snapshotKey(observation);
            if (key == null) {
                if (quote.quoteType() == EuropeanOddsQuoteType.OPENING) unresolvedOpeningTime = true;
                continue;
            }
            if (quote.quoteType() == EuropeanOddsQuoteType.OPENING) {
                openingSnapshots.computeIfAbsent(key, ignored -> new SnapshotOdds()).add(quote);
            } else if (quote.quoteType() == EuropeanOddsQuoteType.HISTORY
                    && ONE_X_TWO.contains(quote.outcomeKey())) {
                historySnapshots.computeIfAbsent(key, ignored -> new SnapshotOdds()).add(quote);
            }
        }

        SnapshotKey openingKey = null;
        Map<String, BigDecimal> openingOdds = Map.of();
        for (Map.Entry<SnapshotKey, SnapshotOdds> entry : openingSnapshots.entrySet()) {
            if (entry.getValue().isCompleteAndValid()) {
                openingKey = entry.getKey(); openingOdds = Map.copyOf(entry.getValue().values); break;
            }
        }
        boolean openingVerified = openingKey != null && !unresolvedOpeningTime;
        List<OddsMovementAnalyzer.Observation> observations = new ArrayList<>();
        if (openingVerified) {
            for (Map.Entry<SnapshotKey, SnapshotOdds> entry : historySnapshots.entrySet()) {
                SnapshotKey key = entry.getKey();
                if (key.sourceTime.isBefore(openingKey.sourceTime) || !entry.getValue().isCompleteAndValid()) continue;
                observations.add(new OddsMovementAnalyzer.Observation(
                        key.sourceTime, Map.copyOf(entry.getValue().values)));
            }
        }
        observations.sort(Comparator.comparing(OddsMovementAnalyzer.Observation::capturedAt));
        return new OddsMovementAnalyzer.BookmakerSeries(
                bookmakerId, openingVerified, openingVerified ? openingKey.sourceTime : null, openingOdds, observations);
    }

    private static SnapshotKey snapshotKey(EuropeanOddsQuoteQueryService.Observation observation) {
        EuropeanOddsQuoteRecord quote = observation.quote();
        EuropeanOddsSourceTimestamp sourceTime = quote.sourceTimestamp();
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
        private boolean isCompleteAndValid() { return !conflict && values.keySet().containsAll(ONE_X_TWO); }
    }
}
