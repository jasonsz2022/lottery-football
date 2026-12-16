package com.eason.worldcup.integration.oddsharvester.persistence;

import com.eason.worldcup.integration.oddsharvester.OddsHarvesterJsonAdapter;
import com.eason.worldcup.integration.oddsharvester.OddsHarvesterMatchMatcher;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsImportBatch;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsMatch;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsQuoteRecord;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsSourceTimestamp;
import com.eason.worldcup.model.MatchSchedule;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Read-only query projection over the append-only batch archive.
 *
 * The archive remains the durable source of truth. The schedule-aware query
 * rebuilds source fixtures and conservative match associations from each
 * batch's retained raw payload before applying an application-match filter.
 */
public final class EuropeanOddsQuoteQueryService {
    public record Observation(String batchId, EuropeanOddsQuoteRecord quote) {
        public Observation {
            if (batchId == null || batchId.isBlank()) throw new IllegalArgumentException("batchId is required");
            Objects.requireNonNull(quote, "quote");
        }

        public Instant normalizedSourceTime() {
            EuropeanOddsSourceTimestamp timestamp = quote.sourceTimestamp();
            return timestamp != null && timestamp.isUsableForChronologicalAnalysis()
                    ? timestamp.normalizedInstant() : null;
        }
    }

    private static final Comparator<Observation> ORDER = Comparator
            .comparing(Observation::normalizedSourceTime, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(o -> o.quote().capturedAt())
            .thenComparing(Observation::batchId)
            .thenComparing(o -> o.quote().quoteId());

    private final EuropeanOddsBatchArchive archive;
    private final ObjectMapper mapper;
    private final OddsHarvesterJsonAdapter adapter;
    private final EuropeanOddsMatchAssociationProjection associationProjection;

    public EuropeanOddsQuoteQueryService(EuropeanOddsBatchArchive archive) {
        this(archive, new ObjectMapper().findAndRegisterModules());
    }

    public EuropeanOddsQuoteQueryService(EuropeanOddsBatchArchive archive, ObjectMapper mapper) {
        this.archive = Objects.requireNonNull(archive, "archive");
        this.mapper = Objects.requireNonNull(mapper, "mapper").copy().findAndRegisterModules();
        this.adapter = new OddsHarvesterJsonAdapter(this.mapper);
        this.associationProjection = new EuropeanOddsMatchAssociationProjection(new OddsHarvesterMatchMatcher());
    }

    /**
     * Compatibility query using only associations already stored on quote records.
     * New callers should use the schedule-aware overload so application-match
     * filtering is based on a freshly rebuilt, exact fixture association.
     */
    public List<Observation> query(EuropeanOddsQuoteQuery query) throws IOException {
        Objects.requireNonNull(query, "query");
        List<Observation> matches = new ArrayList<>();
        for (EuropeanOddsImportBatch batch : archive.readAll()) {
            for (EuropeanOddsQuoteRecord quote : batch.quotes()) {
                if (matches(query, quote, quote.applicationMatchId())) {
                    matches.add(new Observation(batch.batchId(), quote));
                }
            }
        }
        matches.sort(ORDER);
        return List.copyOf(matches);
    }

    /**
     * Rebuilds fixture associations from each batch's retained OddsHarvester
     * payload, then applies the query filters. Only a unique exact date,
     * kickoff-time, and home/away match can satisfy applicationMatchId.
     * Unmatched observations remain queryable by sourceMatchId and other
     * quote dimensions; no raw quote evidence is discarded.
     */
    public List<Observation> query(
            EuropeanOddsQuoteQuery query,
            List<MatchSchedule> schedules) throws IOException {
        return queryWithAssociations(query, schedules).stream()
                .map(EuropeanOddsMatchAssociationProjection.AssociatedObservation::observation)
                .toList();
    }

    /**
     * Schedule-aware query that preserves the complete association classification
     * for every returned quote. Callers can distinguish matched, unmatched,
     * ambiguous, invalid-date, missing-event, and duplicate-event observations
     * without rebuilding the projection themselves.
     *
     * Application-match filtering includes only MATCHED observations for the
     * requested application ID. Other query dimensions remain available for
     * retrieving and auditing unassociated observations.
     */
    public List<EuropeanOddsMatchAssociationProjection.AssociatedObservation> queryWithAssociations(
            EuropeanOddsQuoteQuery query,
            List<MatchSchedule> schedules) throws IOException {
        Objects.requireNonNull(query, "query");
        List<EuropeanOddsImportBatch> batches = archive.readAll();
        List<Observation> observations = new ArrayList<>();
        java.util.Set<String> relevantSourceIds = new java.util.HashSet<>();

        // Push quote-only predicates ahead of fixture parsing and association.
        // Application-match filtering must remain after association because the
        // archived quote's applicationMatchId is not authoritative.
        for (EuropeanOddsImportBatch batch : batches) {
            for (EuropeanOddsQuoteRecord quote : batch.quotes()) {
                if (!matchesNonAssociationFilters(query, quote)) continue;
                observations.add(new Observation(batch.batchId(), quote));
                if (!quote.sourceMatchId().isBlank()) relevantSourceIds.add(quote.sourceMatchId());
            }
        }
        if (observations.isEmpty()) return List.of();

        Map<String, List<EuropeanOddsMatch>> sourceMatchesByBatch = new HashMap<>();
        for (EuropeanOddsImportBatch batch : batches) {
            if (batch.rawPayloadJson() == null || batch.rawPayloadJson().isBlank()) {
                sourceMatchesByBatch.put(batch.batchId(), List.of());
                continue;
            }
            // Parse every batch for the selected source IDs so cross-batch
            // fixture-identity conflicts remain detectable. The adapter still
            // validates each payload row but skips market/model construction for
            // unrelated source fixtures.
            var root = mapper.readTree(batch.rawPayloadJson());
            sourceMatchesByBatch.put(batch.batchId(), adapter.parse(root, relevantSourceIds));
        }

        List<EuropeanOddsMatchAssociationProjection.AssociatedObservation> associated =
                associationProjection.projectByBatch(observations, sourceMatchesByBatch, schedules);

        List<EuropeanOddsMatchAssociationProjection.AssociatedObservation> matches = new ArrayList<>();
        for (var row : associated) {
            String applicationMatchId = row.status()
                    == EuropeanOddsMatchAssociationProjection.Status.MATCHED
                    ? row.applicationMatchId() : "";
            if (query.applicationMatchId().isBlank()
                    || query.applicationMatchId().equals(applicationMatchId)) {
                matches.add(row);
            }
        }
        matches.sort(Comparator
                .comparing((EuropeanOddsMatchAssociationProjection.AssociatedObservation row) ->
                        row.observation(), ORDER));
        return List.copyOf(matches);
    }

    private static boolean matches(
            EuropeanOddsQuoteQuery query,
            EuropeanOddsQuoteRecord quote,
            String applicationMatchId) {
        return (query.applicationMatchId().isBlank()
                || query.applicationMatchId().equals(applicationMatchId))
                && matchesNonAssociationFilters(query, quote);
    }

    private static boolean matchesNonAssociationFilters(
            EuropeanOddsQuoteQuery query,
            EuropeanOddsQuoteRecord quote) {
        if (!query.sourceMatchId().isBlank()
                && !query.sourceMatchId().equals(quote.sourceMatchId())) return false;
        if (!query.bookmakerId().isBlank()
                && !query.bookmakerId().equals(quote.bookmaker().bookmakerId())) return false;
        if (query.marketType() != null && query.marketType() != quote.marketType()) return false;
        if (query.period() != null && query.period() != quote.period()) return false;
        if (!query.outcomeKey().isBlank()
                && !query.outcomeKey().equals(quote.outcomeKey())) return false;
        if (query.quoteType() != null && query.quoteType() != quote.quoteType()) return false;

        Instant from = query.sourceTimeFromInclusive();
        Instant to = query.sourceTimeToExclusive();
        if (from != null || to != null) {
            Instant sourceTime = new Observation("query", quote).normalizedSourceTime();
            if (sourceTime == null) return false;
            if (from != null && sourceTime.isBefore(from)) return false;
            if (to != null && !sourceTime.isBefore(to)) return false;
        }
        return true;
    }
}
