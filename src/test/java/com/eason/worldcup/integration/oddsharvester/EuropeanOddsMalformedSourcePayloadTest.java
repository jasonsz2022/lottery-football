package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.*;
import com.eason.worldcup.integration.oddsharvester.persistence.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;

class EuropeanOddsMalformedSourcePayloadTest {
    @TempDir Path directory;

    private void assertRejected(String rawPayload) throws Exception {
        Instant captured = Instant.parse("2026-01-04T18:00:00Z");
        var bookmaker = new EuropeanBookmakerIdentity(
                "bookmaker:test", "Test", "Test", "", "registry-v1");
        var quote = new EuropeanOddsQuoteRecord(
                "quote-1", "", "SRC-1", bookmaker, "1x2_market", OddsMarketType.ONE_X_TWO,
                OddsPeriod.FULL_TIME, "", "1", EuropeanOddsQuoteType.CURRENT,
                new BigDecimal("2.10"), null, captured, "payload.json", "{}");
        var batch = new EuropeanOddsImportBatch("batch-1", "OddsHarvester", "test-version",
                captured.plusSeconds(1), captured, "payload.json", "", rawPayload, List.of(quote));
        var archive = new EuropeanOddsBatchArchive(new ObjectMapper(), directory);
        archive.append(batch);
        var service = new EuropeanOddsQuoteQueryService(archive,
                new OddsHarvesterJsonAdapter(new ObjectMapper()),
                new EuropeanOddsMatchAssociationProjection(new OddsHarvesterMatchMatcher()));

        assertThrows(IOException.class, () -> service.queryAssociated(
                EuropeanOddsQuoteQuery.forSourceMatch("SRC-1"), List.of()));
    }

    @Test
    void rejectsObjectInsteadOfArrayAsArchiveRoot() throws Exception {
        assertRejected("{\"event_id\":\"SRC-1\"}");
    }

    @Test
    void rejectsNonObjectEntriesInsideArchiveArray() throws Exception {
        assertRejected("[null]");
    }
}
