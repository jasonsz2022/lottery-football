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
import java.util.TreeMap;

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

        Map<String, List<EuropeanOddsQuoteRecord>> byBookmaker = new LinkedHashMap<>();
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
                byBookmaker.get(bookmakerId).add(quote);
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
        List<EuropeanOddsQuoteRecord> quotes = queryService.query(query).stream()
                .map(EuropeanOddsQuoteQueryService.Observation::quote).toList();
        Map<String, Map<Instant, Map<String, BigDecimal>>> grouped = new TreeMap<>();
        Set<String> unresolvedBooks = new HashSet<>();
        for (EuropeanOddsQuoteRecord quote : quotes) {
            String bookmaker = quote.bookmaker().bookmakerId();
            EuropeanOddsSourceTimestamp sourceTime = quote.sourceTimestamp();
            if (sourceTime == null || !sourceTime.isUsableForChronologicalAnalysis()) {
                unresolvedBooks.add(bookmaker);
                continue;
            }
            grouped.computeIfAbsent(bookmaker, ignored -> new TreeMap<>())
                    .computeIfAbsent(sourceTime.normalizedInstant(), ignored -> new LinkedHashMap<>())
                    .putIfAbsent(quote.outcomeKey(), quote.odds());
        }
        Map<String, HeadToHeadOpeningOddsAnalyzer.OpeningOdds> openings = new LinkedHashMap<>();
        for (Map.Entry<String, Map<Instant, Map<String, BigDecimal>>> bookmaker : grouped.entrySet()) {
            Map<String, BigDecimal> selected = Map.of();
            for (Map<String, BigDecimal> atTime : bookmaker.getValue().values()) {
                if (atTime.keySet().containsAll(ONE_X_TWO)) {
                    selected = Map.copyOf(atTime);
                    break;
                }
            }
            boolean verified = !selected.isEmpty() && !unresolvedBooks.contains(bookmaker.getKey());
            openings.put(bookmaker.getKey(),
                    new HeadToHeadOpeningOddsAnalyzer.OpeningOdds(selected, verified));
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
            String bookmakerId, List<EuropeanOddsQuoteRecord> quotes) {
        Map<Instant, Map<String, BigDecimal>> openingByTime = new TreeMap<>();
        Set<Instant> openingConflicts = new HashSet<>();
        Map<Instant, Map<String, List<BigDecimal>>> historyByTime = new TreeMap<>();
        boolean unresolvedOpeningTime = false;

        for (EuropeanOddsQuoteRecord quote : quotes) {
            EuropeanOddsSourceTimestamp sourceTime = quote.sourceTimestamp();
            if (sourceTime == null || !sourceTime.isUsableForChronologicalAnalysis()) {
                if (quote.quoteType() == EuropeanOddsQuoteType.OPENING) unresolvedOpeningTime = true;
                continue;
            }
            Instant instant = sourceTime.normalizedInstant();
            if (quote.quoteType() == EuropeanOddsQuoteType.OPENING) {
                Map<String, BigDecimal> values =
                        openingByTime.computeIfAbsent(instant, ignored -> new LinkedHashMap<>());
                BigDecimal previous = values.putIfAbsent(quote.outcomeKey(), quote.odds());
                if (previous != null && previous.compareTo(quote.odds()) != 0) {
                    openingConflicts.add(instant);
                }
            } else if (quote.quoteType() == EuropeanOddsQuoteType.HISTORY
                    && ONE_X_TWO.contains(quote.outcomeKey())) {
                historyByTime.computeIfAbsent(instant, ignored -> new LinkedHashMap<>())
                        .computeIfAbsent(quote.outcomeKey(), ignored -> new ArrayList<>())
                        .add(quote.odds());
            }
        }

        Instant openingAt = null;
        Map<String, BigDecimal> openingOdds = Map.of();
        boolean openingVerified = false;
        if (!openingByTime.isEmpty()) {
            Map.Entry<Instant, Map<String, BigDecimal>> earliest = openingByTime.entrySet().iterator().next();
            if (earliest.getValue().keySet().containsAll(ONE_X_TWO)
                    && !openingConflicts.contains(earliest.getKey())
                    && !unresolvedOpeningTime) {
                openingAt = earliest.getKey();
                openingOdds = Map.copyOf(earliest.getValue());
                openingVerified = true;
            }
        }

        List<OddsMovementAnalyzer.Observation> observations = new ArrayList<>();
        if (openingAt != null) {
            for (Map.Entry<Instant, Map<String, List<BigDecimal>>> entry : historyByTime.entrySet()) {
                if (entry.getKey().isBefore(openingAt)) continue;
                Map<String, List<BigDecimal>> values = entry.getValue();
                if (!values.keySet().containsAll(ONE_X_TWO)
                        || ONE_X_TWO.stream().anyMatch(key -> values.get(key).isEmpty())) continue;
                int variants = ONE_X_TWO.stream().mapToInt(key -> values.get(key).size()).max().orElse(0);
                for (int variant = 0; variant < variants; variant++) {
                    Map<String, BigDecimal> odds = new LinkedHashMap<>();
                    for (String outcome : ONE_X_TWO) {
                        List<BigDecimal> candidates = values.get(outcome);
                        odds.put(outcome, candidates.get(Math.min(variant, candidates.size() - 1)));
                    }
                    observations.add(new OddsMovementAnalyzer.Observation(entry.getKey(), odds));
                }
            }
        }
        observations.sort(Comparator.comparing(OddsMovementAnalyzer.Observation::capturedAt));
        return new OddsMovementAnalyzer.BookmakerSeries(
                bookmakerId, openingVerified, openingAt, openingOdds, observations);
    }
}
