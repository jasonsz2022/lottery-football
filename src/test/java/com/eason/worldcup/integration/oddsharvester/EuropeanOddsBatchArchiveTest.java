package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.*;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsBatchArchive;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.time.Instant;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class EuropeanOddsBatchArchiveTest {
    @TempDir Path temporaryDirectory;

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();

    private EuropeanOddsImportBatch batch(String id) {
        var bookmaker = new EuropeanBookmakerIdentity("bookmaker:betclic", "Betclic",
                "Betclic.fr", "", "registry-v1");
        var quote = new EuropeanOddsQuoteRecord("quote-1", "APP-1", "source-event-1", bookmaker,
                "1x2_market", OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "", "1",
                EuropeanOddsQuoteType.OPENING, new BigDecimal("1.600"),
                EuropeanOddsSourceTimestamp.unresolved("2025-12-27T17:08:00", ""),
                Instant.parse("2026-01-04T17:00:00Z"), "batch:" + id, "{\\"odds\\":\\"1.600\\"}");
        return new EuropeanOddsImportBatch(id, "OddsHarvester", "pinned-test-version",
                Instant.parse("2026-01-04T17:01:00Z"), Instant.parse("2026-01-04T17:00:00Z"),
                "fixture:manchester-city-chelsea.json",
                EuropeanOddsImportBatch.sha256Utf8("[{\\"event_id\\":\\"source-event-1\\"}]"),
                "[{\\"event_id\\":\\"source-event-1\\"}]", List.of(quote));
    }

    @Test void appendsAndReadsBackCompleteImmutableBatch() throws Exception {
        var archive = new EuropeanOddsBatchArchive(mapper, temporaryDirectory);
        Path stored = archive.append(batch("batch-001"));
        assertTrue(stored.startsWith(temporaryDirectory));
        var restored = archive.read("batch-001").orElseThrow();
        assertEquals("OddsHarvester", restored.sourceSystem());
        assertEquals(EuropeanOddsImportBatch.sha256Utf8("[{\\"event_id\\":\\"source-event-1\\"}]"),
                restored.sourcePayloadSha256());
        assertEquals("[{\\"event_id\\":\\"source-event-1\\"}]", restored.rawPayloadJson());
        assertEquals(new BigDecimal("1.600"), restored.quotes().get(0).odds());
        assertEquals("2025-12-27T17:08:00", restored.quotes().get(0).sourceTimestamp().rawValue());
        assertNull(restored.quotes().get(0).sourceTimestamp().normalizedInstant());
        assertEquals(Instant.parse("2026-01-04T17:00:00Z"), restored.quotes().get(0).capturedAt());
    }

    @Test void neverOverwritesAnExistingBatch() throws Exception {
        var archive = new EuropeanOddsBatchArchive(mapper, temporaryDirectory);
        archive.append(batch("batch-002"));
        assertThrows(FileAlreadyExistsException.class, () -> archive.append(batch("batch-002")));
        assertEquals(1, archive.readAll().size());
    }

    @Test void readsBatchesInStableFilenameOrder() throws Exception {
        var archive = new EuropeanOddsBatchArchive(mapper, temporaryDirectory);
        archive.append(batch("batch-b"));
        archive.append(batch("batch-a"));
        assertEquals(List.of("batch-a", "batch-b"),
                archive.readAll().stream().map(EuropeanOddsImportBatch::batchId).toList());
    }

    @Test void rejectsUnsafeBatchIds() throws Exception {
        var archive = new EuropeanOddsBatchArchive(mapper, temporaryDirectory);
        assertThrows(IllegalArgumentException.class, () -> archive.read("../escape"));
        assertThrows(IllegalArgumentException.class, () -> archive.append(batch("../escape")));
    }

    @Test void missingArchiveDirectoryFailsClosedInsteadOfLookingLikeAnEmptyArchive() throws Exception {
        Path missing = temporaryDirectory.resolve("not-created");
        var archive = new EuropeanOddsBatchArchive(mapper, missing);
        assertThrows(NoSuchFileException.class, archive::readAll);
        assertThrows(NoSuchFileException.class, () -> archive.read("batch-missing"));
    }

    @Test void existingEmptyArchiveDirectoryIsAValidEmptyArchive() throws Exception {
        Path empty = Files.createDirectory(temporaryDirectory.resolve("empty-archive"));
        var archive = new EuropeanOddsBatchArchive(mapper, empty);
        assertTrue(archive.readAll().isEmpty());
        assertTrue(archive.read("batch-absent").isEmpty());
    }

    @Test void nonDirectoryArchivePathFailsClosed() throws Exception {
        Path notDirectory = Files.writeString(temporaryDirectory.resolve("archive-file"), "not a directory");
        var archive = new EuropeanOddsBatchArchive(mapper, notDirectory);
        assertThrows(NotDirectoryException.class, archive::readAll);
    }

    @Test void readRejectsFilenameAndInternalBatchIdMismatch() throws Exception {
        Path directory = Files.createDirectory(temporaryDirectory.resolve("mismatch"));
        mapper.writeValue(directory.resolve("filename-batch.json").toFile(), batch("internal-batch"));
        var archive = new EuropeanOddsBatchArchive(mapper, directory);
        assertThrows(IOException.class, archive::readAll);
        assertThrows(IOException.class, () -> archive.read("filename-batch"));
    }

    @Test void readAllRejectsDuplicateInternalBatchIdsAcrossDifferentFiles() throws Exception {
        Path directory = Files.createDirectory(temporaryDirectory.resolve("duplicate-ids"));
        mapper.writeValue(directory.resolve("copy-one.json").toFile(), batch("same-internal-id"));
        mapper.writeValue(directory.resolve("copy-two.json").toFile(), batch("same-internal-id"));
        var archive = new EuropeanOddsBatchArchive(mapper, directory);
        assertThrows(IOException.class, archive::readAll);
    }

    @Test void readAllRejectsJsonNamedDirectoriesInsteadOfSilentlySkippingThem() throws Exception {
        Path directory = Files.createDirectory(temporaryDirectory.resolve("non-regular-entry"));
        Files.createDirectory(directory.resolve("batch-directory.json"));
        var archive = new EuropeanOddsBatchArchive(mapper, directory);
        assertThrows(IOException.class, archive::readAll);
    }
}
