package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.*;
import com.eason.worldcup.integration.oddsharvester.persistence.*;
import com.eason.worldcup.model.MatchSchedule;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryType;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Opt-in, offline five-year archive benchmark.
 *
 * Run from the repository root after test compilation:
 *   java -cp "target/test-classes;target/classes;<dependency classpath>" \
 *     com.eason.worldcup.integration.oddsharvester.EuropeanOddsArchiveCapacityBenchmark 4 200
 *
 * Arguments are batches per day (1, 4, or 24) and quotes per day (100, 200, or 400).
 * All files are written beneath a fresh temporary directory and deleted on exit.
 * No live OddsHarvester calls or production paths are used.
 */
public final class EuropeanOddsArchiveCapacityBenchmark {
    private static final int RETENTION_DAYS = 1_827;
    private static final Instant BASE_CAPTURE = Instant.parse("2026-01-04T18:00:00Z");
    private static final Instant BASE_SOURCE = Instant.parse("2026-01-04T09:30:00Z");

    private EuropeanOddsArchiveCapacityBenchmark() {}

    public static void main(String[] args) throws Exception {
        if (args.length < 2 || args.length > 3) {
            throw new IllegalArgumentException("Usage: EuropeanOddsArchiveCapacityBenchmark <batchesPerDay:1|4|24> <quotesPerDay:100|200|400> [retentionDays:positive]");
        }
        int batchesPerDay = Integer.parseInt(args[0]);
        int quotesPerDay = Integer.parseInt(args[1]);
        int retentionDays = args.length == 3 ? Integer.parseInt(args[2]) : RETENTION_DAYS;
        if (retentionDays <= 0) throw new IllegalArgumentException("retentionDays must be positive");
        if (!List.of(1, 4, 24).contains(batchesPerDay)
                || !List.of(100, 200, 400).contains(quotesPerDay)) {
            throw new IllegalArgumentException("Unsupported scenario; batches/day must be 1, 4, or 24 and quotes/day 100, 200, or 400");
        }

        int batchCount = Math.multiplyExact(retentionDays, batchesPerDay);
        int quoteCount = Math.multiplyExact(retentionDays, quotesPerDay);
        Path root = Files.createTempDirectory("oddsharvester-five-year-capacity-");
        try {
            run(root, batchCount, quoteCount, retentionDays);
        } finally {
            deleteTree(root);
        }
    }

    private static void run(Path root, int batchCount, int quoteCount, int retentionDays) throws Exception {
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        EuropeanOddsBatchArchive archive = new EuropeanOddsBatchArchive(mapper, root);
        for (var pool : ManagementFactory.getMemoryPoolMXBeans()) {
            if (pool.getType() == MemoryType.HEAP) pool.resetPeakUsage();
        }
        long heapBefore = usedHeap();
        long appendStart = System.nanoTime();
        int remaining = quoteCount;
        long quoteSequence = 0L;
        for (int batchIndex = 0; batchIndex < batchCount; batchIndex++) {
            int remainingBatches = batchCount - batchIndex;
            int quotesInBatch = (remaining + remainingBatches - 1) / remainingBatches;
            Instant capturedAt = BASE_CAPTURE.plusSeconds((long) batchIndex * 86_400L / Math.max(1, batchCount / retentionDays));
            int matchIndex = batchIndex % 10;
            List<EuropeanOddsQuoteRecord> quotes = quotes(batchIndex, matchIndex, quotesInBatch, quoteSequence, capturedAt);
            archive.append(batch(batchIndex, matchIndex, capturedAt, quotes));
            quoteSequence += quotesInBatch;
            remaining -= quotesInBatch;
        }
        long appendNanos = System.nanoTime() - appendStart;

        long readStart = System.nanoTime();
        List<EuropeanOddsImportBatch> restored = archive.readAll();
        long readNanos = System.nanoTime() - readStart;

        EuropeanOddsQuoteQueryService queryService = new EuropeanOddsQuoteQueryService(archive, mapper);
        long matchQueryNanos = timed(() -> queryService.query(EuropeanOddsQuoteQuery.forApplicationMatch("APP-CAPACITY-0")));
        long bookmakerQueryNanos = timed(() -> queryService.query(new EuropeanOddsQuoteQuery(
                null, null, "bookmaker:capacity-0", null, null, null, null, null, null)));
        long timeRangeQueryNanos = timed(() -> queryService.query(new EuropeanOddsQuoteQuery(
                null, null, null, null, null, null, null,
                BASE_SOURCE, BASE_SOURCE.plusSeconds(quoteCount))));
        long fullQueryNanos = timed(() -> queryService.query(new EuropeanOddsQuoteQuery(
                null, null, null, OddsMarketType.ONE_X_TWO, null, null, null, null, null)));

        List<MatchSchedule> schedules = new ArrayList<>();
        for (int matchIndex = 0; matchIndex < 10; matchIndex++) {
            MatchSchedule schedule = new MatchSchedule();
            schedule.setMatchId("APP-CAPACITY-" + matchIndex);
            schedule.setMatchDate(LocalDate.parse("2026-01-04").plusDays(matchIndex));
            schedule.setHomeTeamEn("Manchester City");
            schedule.setAwayTeamEn("Chelsea");
            schedule.setKickoffTime(LocalTime.of(17, 30));
            schedules.add(schedule);
        }
        long associationQueryNanos = timed(() -> queryService.queryWithAssociations(
                EuropeanOddsQuoteQuery.forSourceMatch("SRC-CAPACITY-0"), schedules));

        long archiveBytes = 0L;
        long jsonFiles = 0L;
        long totalFiles = 0L;
        try (var paths = Files.list(root)) {
            for (Path file : paths.filter(Files::isRegularFile).toList()) {
                totalFiles++;
                archiveBytes += Files.size(file);
                if (file.getFileName().toString().endsWith(".json")) jsonFiles++;
            }
        }
        System.out.printf("retentionDays=%d batches=%d quotes=%d jsonFiles=%d totalFilesIncludingLocks=%d archiveBytesIncludingLocks=%d%n",
                retentionDays, batchCount, quoteCount, jsonFiles, totalFiles, archiveBytes);
        System.out.printf("appendMs=%.3f readAllMs=%.3f matchQueryMs=%.3f bookmakerQueryMs=%.3f timeRangeQueryMs=%.3f fullQueryMs=%.3f associationQueryMs=%.3f%n",
                millis(appendNanos), millis(readNanos), millis(matchQueryNanos), millis(bookmakerQueryNanos),
                millis(timeRangeQueryNanos), millis(fullQueryNanos), millis(associationQueryNanos));
        System.out.printf("restoredBatches=%d heapDeltaBytes=%d peakHeapBytes=%d%n", restored.size(), usedHeap() - heapBefore, peakHeapBytes());
        if (restored.size() != batchCount || jsonFiles != batchCount) {
            throw new AssertionError("Archive count mismatch: expected " + batchCount + ", restored="
                    + restored.size() + ", files=" + jsonFiles);
        }
    }

    private static List<EuropeanOddsQuoteRecord> quotes(
            int batchIndex, int matchIndex, int count, long globalOffset, Instant capturedAt) {
        List<EuropeanOddsQuoteRecord> result = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            long sequence = globalOffset + i;
            String bookmakerId = "bookmaker:capacity-" + (sequence % 4);
            var bookmaker = new EuropeanBookmakerIdentity(bookmakerId, bookmakerId, bookmakerId, "", "capacity-v1");
            var timestamp = new EuropeanOddsTimestampParser(Set.of("UTC"))
                    .parse(BASE_SOURCE.plusSeconds(sequence).toString(), "UTC");
            result.add(new EuropeanOddsQuoteRecord("q-" + batchIndex + "-" + i, "APP-CAPACITY-" + matchIndex, "SRC-CAPACITY-" + matchIndex,
                    bookmaker, "1x2", OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "", "1",
                    EuropeanOddsQuoteType.CURRENT, new BigDecimal("2.10"), timestamp, capturedAt,
                    "synthetic-capacity-payload.json", "{\"synthetic\":true}"));
        }
        return result;
    }

    private static EuropeanOddsImportBatch batch(
            int index, int matchIndex, Instant capturedAt, List<EuropeanOddsQuoteRecord> quotes) {
        String matchDate = LocalDate.parse("2026-01-04").plusDays(matchIndex) + " 09:30:00 UTC";
        String rawPayload = "[{\"event_id\":\"SRC-CAPACITY-" + matchIndex + "\",\"league_name\":\"Premier League\","
                + "\"season\":\"2025-2026\",\"home_team\":\"Manchester City\","
                + "\"away_team\":\"Chelsea\",\"match_date\":\"" + matchDate + "\","
                + "\"1x2_market\":[]}]";
        return new EuropeanOddsImportBatch("capacity-" + index, "OddsHarvester", "synthetic-capacity-v1",
                capturedAt.plusSeconds(1), capturedAt, "synthetic-capacity-payload.json",
                "", rawPayload, quotes);
    }

    private static long timed(ThrowingRunnable action) throws Exception {
        long start = System.nanoTime();
        action.run();
        return System.nanoTime() - start;
    }

    private static long peakHeapBytes() {
        return ManagementFactory.getMemoryPoolMXBeans().stream()
                .filter(pool -> pool.getType() == MemoryType.HEAP)
                .mapToLong(pool -> pool.getPeakUsage().getUsed())
                .sum();
    }

    private static long usedHeap() {
        Runtime runtime = Runtime.getRuntime();
        return runtime.totalMemory() - runtime.freeMemory();
    }

    private static double millis(long nanos) {
        return nanos / 1_000_000.0;
    }

    private static void deleteTree(Path root) throws Exception {
        if (!Files.exists(root)) return;
        try (var paths = Files.walk(root)) {
            for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }
}
