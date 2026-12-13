package com.eason.worldcup.integration.oddsharvester.persistence;

import com.eason.worldcup.integration.oddsharvester.OddsHarvesterJsonAdapter;
import com.eason.worldcup.integration.oddsharvester.OddsHarvesterMatchMatcher;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsImportBatch;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsMatch;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsQuoteRecord;
import com.eason.worldcup.model.MatchSchedule;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Offline, rebuildable query facade that joins archived quote observations to
 * application schedules using the retained source-event payload in each batch.
 *
 * The archive remains authoritative. No association is written back to a batch,
 * and no source event identifier is ever accepted as an application match ID.
 */
public final class EuropeanOddsMatchAwareQuoteQueryService {
    private static final Comparator<EuropeanOddsMatchAssociationProjection.AssociatedObservation> ORDER =
            Comparator.comparing(
                            (EuropeanOddsMatchAssociationProjection.AssociatedObservation row) ->
                                    row.observation().normalizedSourceTime(),
                            Comparator.nullsLast(Comparator.naturalOrder()))
                    .thenComparing(row -> row.observation().quote().capturedAt())
                    .thenComparing(row -> row.observation().batchId())
                    .thenComparing(row -> row.observation().quote().quoteId());

    private final EuropeanOddsBatchArchive archive;
    private final EuropeanOddsQuoteQueryService quoteQueryService;
    private final OddsHarvesterJsonAdapter adapter;
    private final ObjectMapper mapper;
    private final EuropeanOddsMatchAssociationProjection projection;

    public EuropeanOddsMatchAwareQuoteQueryService(
            EuropeanOddsBatchArchive archive,
            EuropeanOddsQuoteQueryService quoteQueryService,
            OddsHarvesterJsonAdapter adapter,
            ObjectMapper mapper,
            OddsHarvesterMatchMatcher matcher) {
        this.archive = Objects.requireNonNull(archive, "archive");
        this.quoteQueryService = Objects.requireNonNull(quoteQueryService, "quoteQueryService");
        this.adapter = Objects.requireNonNull(adapter, "adapter");
        this.mapper = Objects.requireNonNull(mapper, "mapper").copy().findAndRegisterModules();
        this.projection = new EuropeanOddsMatchAssociationProjection(
                Objects.requireNonNull(matcher, "matcher"));
    }

    /**
     * Rebuilds associations for every archived observation. Batches with only an
     * external payload reference remain visible as MISSING_SOURCE_EVENT because
     * this offline query layer never fetches external resources.
     */
    public List<EuropeanOddsMatchAssociationProjection.AssociatedObservation> projectAll(
            List<MatchSchedule> schedules) throws IOException {
        List<EuropeanOddsMatchAssociationProjection.AssociatedObservation> result = new ArrayList<>();
        for (EuropeanOddsImportBatch batch : archive.readAll()) {
            List<EuropeanOddsQuoteQueryService.Observation> observations =
                    quoteQueryService.queryAll().stream()
                            .filter(row -> row.batchId().equals(batch.batchId()))
                            .toList();
            if (observations.isEmpty()) continue;

            List<EuropeanOddsMatch> sourceMatches = batch.rawPayloadJson().isBlank()
                    ? List.of()
                    : adapter.parse(mapper.readTree(batch.rawPayloadJson()));
            result.addAll(projection.project(observations, sourceMatches, schedules));
        }
        result.sort(ORDER);
        return List.copyOf(result);
    }

    /**
     * Queries observations only when the retained source event uniquely matches
     * the requested application match. All other filters are applied without
     * merging observations or changing their raw evidence.
     */
    public List<EuropeanOddsMatchAssociationProjection.AssociatedObservation> query(
            EuropeanOddsQuoteQuery query,
            List<MatchSchedule> schedules) throws IOException {
        Objects.requireNonNull(query, "query");
        if (query.applicationMatchId().isBlank()) {
            throw new IllegalArgumentException("applicationMatchId is required for match-aware queries");
        }
        return projectAll(schedules).stream()
                .filter(row -> row.status() == EuropeanOddsMatchAssociationProjection.Status.MATCHED)
                .filter(row -> query.applicationMatchId().equals(row.applicationMatchId()))
                .filter(row -> matchesRemainingFilters(query, row.observation()))
                .toList();
    }

    private static boolean matchesRemainingFilters(
            EuropeanOddsQuoteQuery query,
            EuropeanOddsQuoteQueryService.Observation observation) {
        EuropeanOddsQuoteRecord quote = observation.quote();
        if (!query.sourceMatchId().isBlank()
                && !query.sourceMatchId().equals(quote.sourceMatchId())) return false;
        if (!query.bookmakerId().isBlank()
                && !query.bookmakerId().equals(quote.bookmaker().bookmakerId())) return false;
        if (query.marketType() != null && query.marketType() != quote.marketType()) return false;
        if (query.period() != null && query.period() != quote.period()) return false;
        if (!query.outcomeKey().isBlank()
                && !query.outcomeKey().equals(quote.outcomeKey())) return false;
        if (query.quoteType() != null && query.quoteType() != quote.quoteType()) return false;

        Instant sourceTime = observation.normalizedSourceTime();
        Instant from = query.sourceTimeFromInclusive();
        Instant to = query.sourceTimeToExclusive();
        if ((from != null || to != null) && sourceTime == null) return false;
        if (from != null && sourceTime.isBefore(from)) return false;
        return to == null || sourceTime == null || sourceTime.isBefore(to);
    }
}
