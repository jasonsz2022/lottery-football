package com.eason.worldcup.integration.oddsharvester.persistence;

import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsImportBatch;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsQuoteRecord;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsSourceTimestamp;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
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

    public EuropeanOddsQuoteQueryService(EuropeanOddsBatchArchive archive) {
        this.archive = Objects.requireNonNull(archive, "archive");
    }

    /**
     * Reads every archived batch before returning. A corrupt/unreadable archive
     * entry therefore fails the query instead of producing a silently partial result.
     */
    public List<Observation> query(EuropeanOddsQuoteQuery query) throws IOException {
        Objects.requireNonNull(query, "query");
        return queryAll().stream()
                .filter(observation -> matches(query, observation.quote()))
                .toList();
    }

    /** Returns every archived observation in deterministic order, including rows without an application match ID. */
    public List<Observation> queryAll() throws IOException {
        List<Observation> observations = new ArrayList<>();
        for (EuropeanOddsImportBatch batch : archive.readAll()) {
            for (EuropeanOddsQuoteRecord quote : batch.quotes()) {
                observations.add(new Observation(batch.batchId(), quote));
            }
        }
        observations.sort(ORDER);
        return List.copyOf(observations);
    }

    private static boolean matches(EuropeanOddsQuoteQuery query, EuropeanOddsQuoteRecord quote) {
        if (!query.applicationMatchId().isBlank()
                && !query.applicationMatchId().equals(quote.applicationMatchId())) return false;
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
