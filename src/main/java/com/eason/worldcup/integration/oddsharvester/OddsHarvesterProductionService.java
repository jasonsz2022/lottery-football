package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsImportBatch;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsBatchArchive;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsQuoteQuery;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsQuoteQueryService;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsMatchAssociationProjection;
import com.eason.worldcup.model.MatchSchedule;
import com.eason.worldcup.service.DataRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.Instant;
import java.util.List;

/** Read-only production facade. JSON batches remain the sole authoritative store. */
@Service
public class OddsHarvesterProductionService {

    public record BatchSummary(
            String batchId,
            String sourceSystem,
            String sourceVersion,
            Instant importedAt,
            Instant capturedAt,
            String sourcePayloadSha256,
            int quoteCount) { }

    public record CoverageReport(
            BookmakerCoverageEvaluator.Evaluation evaluation,
            int archivedBatchCount) { }

    private final EuropeanOddsBatchArchive archive;
    private final EuropeanOddsQuoteQueryService quoteQueryService;
    private final OddsHarvesterJsonAdapter adapter;
    private final BookmakerCoverageEvaluator coverageEvaluator;
    private final DataRepository dataRepository;
    private final ObjectMapper objectMapper;

    public OddsHarvesterProductionService(
            EuropeanOddsBatchArchive archive,
            EuropeanOddsQuoteQueryService quoteQueryService,
            OddsHarvesterJsonAdapter adapter,
            DataRepository dataRepository,
            ObjectMapper objectMapper) {
        this.archive = archive;
        this.quoteQueryService = quoteQueryService;
        this.adapter = adapter;
        this.dataRepository = dataRepository;
        this.objectMapper = objectMapper;
        this.coverageEvaluator = new BookmakerCoverageEvaluator();
    }

    public List<BatchSummary> listBatches() throws IOException {
        return archive.readAll().stream()
                .map(batch -> new BatchSummary(
                        batch.batchId(), batch.sourceSystem(), batch.sourceVersion(),
                        batch.importedAt(), batch.capturedAt(), batch.sourcePayloadSha256(),
                        batch.quotes().size()))
                .toList();
    }

    public List<EuropeanOddsMatchAssociationProjection.AssociatedObservation> query(
            EuropeanOddsQuoteQuery query) throws IOException {
        List<MatchSchedule> schedules = dataRepository.getSchedules();
        return quoteQueryService.queryWithAssociations(query, schedules);
    }

    public CoverageReport coverage(Instant evaluatedAt) throws IOException {
        List<EuropeanOddsImportBatch> batches = archive.readAll();
        var matches = batches.stream()
                .filter(batch -> batch.rawPayloadJson() != null && !batch.rawPayloadJson().isBlank())
                .flatMap(batch -> {
                    try {
                        return adapter.parse(objectMapper.readTree(batch.rawPayloadJson())).stream();
                    } catch (IOException | IllegalArgumentException ex) {
                        throw new ArchivedPayloadException(batch.batchId(), ex);
                    }
                })
                .toList();
        return new CoverageReport(coverageEvaluator.evaluate(matches, evaluatedAt), batches.size());
    }

    private static final class ArchivedPayloadException extends RuntimeException {
        private ArchivedPayloadException(String batchId, Exception cause) {
            super("Unable to rebuild coverage from archived batch " + batchId, cause);
        }
    }
}
