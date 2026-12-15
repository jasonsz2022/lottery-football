package com.eason.worldcup.integration.oddsharvester.persistence;

import com.eason.worldcup.integration.oddsharvester.OddsHarvesterJsonAdapter;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsImportBatch;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsMatch;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsQuoteRecord;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsSourceTimestamp;
import com.eason.worldcup.model.MatchSchedule;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Read-only query projection over the append-only batch archive.
 *
 * The archive remains the durable source of truth. This service rebuilds its
 * result from archived batches on every query, so no in-memory state is needed
 * for correctness after a process restart.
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
    private final OddsHarvesterJsonAdapter jsonAdapter;
    private final EuropeanOddsMatchAssociationProjection associationProjection;

    /** Legacy constructor. Existing quote-only query behavior remains unchanged. */
    public EuropeanOddsQuoteQueryService(EuropeanOddsBatchArchive archive) {
        this(archive, null, null);
    }

    /** Enables explicit batch-aware association without changing the quote-only query contract. */
    public EuropeanOddsQuoteQueryService(
            EuropeanOddsBatchArchive archive,
            OddsHarvesterJsonAdapter jsonAdapter,
            EuropeanOddsMatchAssociationProjection associationProjection) {
        this.archive = Objects.requireNonNull(archive, "archive");
        this.jsonAdapter = jsonAdapter;
        this.associationProjection = associationProjection;
        if ((jsonAdapter == null) != (associationProjection == null)) {
            throw new IllegalArgumentException("JSON adapter and association projection must be supplied together");
        }
    }

    /**
     * Reads every archived batch before returning. A corrupt/unreadable archive
     * entry therefore fails the query instead of producing a silently partial result.
     */
    public List<Observation> query(EuropeanOddsQuoteQuery query) throws IOException {
        Objects.requireNonNull(query, "query");
        List<Observation> matches = new ArrayList<>();
        for (EuropeanOddsImportBatch batch : archive.readAll()) {
            for (EuropeanOddsQuoteRecord quote : batch.quotes()) {
                if (matches(query, quote)) matches.add(new Observation(batch.batchId(), quote));
            }
        }
        matches.sort(ORDER);
        return List.copyOf(matches);
    }

    /**
     * Queries archived quotes and associates them using source events parsed from
     * each original batch payload. All batches are considered so conflicting
     * cross-batch source identities cannot be hidden by quote filters.
     *
     * Reference-only batches remain represented as unassociated observations.
     * Malformed stored source JSON fails closed. This method performs no network
     * access and does not write or mutate the archive.
     */
    public List<EuropeanOddsMatchAssociationProjection.AssociatedObservation> queryAssociated(
            EuropeanOddsQuoteQuery query,
            List<MatchSchedule> schedules) throws IOException {
        Objects.requireNonNull(query, "query");
        if (jsonAdapter == null || associationProjection == null) {
            throw new IllegalStateException(
                    "batch-aware association requires an OddsHarvesterJsonAdapter and projection");
        }

        List<Observation> candidates = new ArrayList<>();
        Map<String, List<EuropeanOddsMatch>> sourceMatchesByBatch = new LinkedHashMap<>();
        for (EuropeanOddsImportBatch batch : archive.readAll()) {
            for (EuropeanOddsQuoteRecord quote : batch.quotes()) {
                // applicationMatchId is resolved by the projection, so it must not
                // be used as a pre-projection filter. All other quote filters remain
                // safe to apply before association.
                if (matchesAssociatedFilters(query, quote)) {
                    candidates.add(new Observation(batch.batchId(), quote));
                }
            }
            String rawPayload = batch.rawPayloadJson();
            sourceMatchesByBatch.put(batch.batchId(), rawPayload == null || rawPayload.isBlank()
                    ? List.of() : jsonAdapter.parse(rawPayload));
        }
        candidates.sort(ORDER);
        List<EuropeanOddsMatchAssociationProjection.AssociatedObservation> associated =
                associationProjection.projectByBatch(candidates, sourceMatchesByBatch, schedules);
        if (query.applicationMatchId().isBlank()) return associated;
        return associated.stream()
                .filter(row -> query.applicationMatchId().equals(row.applicationMatchId()))
                .toList();
    }

    private static boolean matches(EuropeanOddsQuoteQuery query, EuropeanOddsQuoteRecord quote) {
        return (query.applicationMatchId().isBlank()
                || query.applicationMatchId().equals(quote.applicationMatchId()))
                && matchesAssociatedFilters(query, quote);
    }

    private static boolean matchesAssociatedFilters(EuropeanOddsQuoteQuery query, EuropeanOddsQuoteRecord quote) {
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
