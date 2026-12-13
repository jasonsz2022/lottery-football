package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.*;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsBatchArchive;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.module.SimpleModule;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class EuropeanOddsBatchArchiveConcurrencyTest {
    @TempDir Path directory;

    private EuropeanOddsImportBatch batch() {
        var bookmaker = new EuropeanBookmakerIdentity("bookmaker:betclic", "Betclic", "Betclic.fr", "", "registry-v1");
        var quote = new EuropeanOddsQuoteRecord("q-1", "APP-1", "source-1", bookmaker, "1x2",
                OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "", "1", EuropeanOddsQuoteType.CURRENT,
                new BigDecimal("2.10"), null, Instant.parse("2026-01-01T11:00:00Z"), "payload.json", "{}");
        return new EuropeanOddsImportBatch("same-batch", "OddsHarvester", "v1",
                Instant.parse("2026-01-01T12:00:00Z"), Instant.parse("2026-01-01T11:00:00Z"),
                "payload.json", "", "{}", List.of(quote));
    }

    @Test void separateArchiveInstancesCannotPublishSameBatchIdConcurrently() throws Exception {
        var first = new EuropeanOddsBatchArchive(new ObjectMapper(), directory);
        var second = new EuropeanOddsBatchArchive(new ObjectMapper(), directory);
        var pool = Executors.newFixedThreadPool(2);
        var gate = new CountDownLatch(1);
        try {
            Future<Boolean> a = pool.submit(() -> appendAfterGate(first, gate));
            Future<Boolean> b = pool.submit(() -> appendAfterGate(second, gate));
            gate.countDown();
            assertNotEquals(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS));
            assertEquals(1, first.readAll().size());
        } finally {
            pool.shutdownNow();
        }
    }

    private boolean appendAfterGate(EuropeanOddsBatchArchive archive, CountDownLatch gate) throws Exception {
        gate.await();
        try { archive.append(batch()); return true; }
        catch (java.nio.file.FileAlreadyExistsException expected) { return false; }
    }

    @Test void serializationFailureLeavesNoPublishedJsonOrTemporaryFile() throws Exception {
        var module = new SimpleModule();
        module.addSerializer(EuropeanOddsImportBatch.class, new JsonSerializer<>() {
            @Override public void serialize(EuropeanOddsImportBatch value, JsonGenerator gen,
                    SerializerProvider serializers) throws IOException {
                gen.writeStartObject();
                throw new IOException("injected serialization failure");
            }
        });
        var mapper = new ObjectMapper().registerModule(module);
        var archive = new EuropeanOddsBatchArchive(mapper, directory);
        assertThrows(IOException.class, () -> archive.append(batch()));
        List<String> names;
        try (var files = Files.list(directory)) {
            names = files.map(path -> path.getFileName().toString()).toList();
        }
        assertTrue(names.stream().noneMatch(name -> name.endsWith(".json")));
        assertTrue(names.stream().noneMatch(name -> name.endsWith(".tmp")));
        assertTrue(archive.readAll().isEmpty());
    }
}
