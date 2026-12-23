package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.*;
import com.eason.worldcup.integration.oddsharvester.persistence.*;
import com.eason.worldcup.model.MatchSchedule;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.LongPredicate;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Opt-in, offline five-year archive benchmark.
 *
 * Run from the repository root after test compilation:
 *   java -cp "target/test-classes;target/classes;<dependency classpath>" \\
 *     com.eason.worldcup.integration.oddsharvester.EuropeanOddsArchiveCapacityBenchmark 4 200
 *
 * Arguments are batches per day (1, 4, or 24) and quotes per day (100, 200, or 400).
 * Each batch contains ten source fixtures; each fixture contains four bookmakers
 * in both 1X2 and over/under markets. All files are written beneath a fresh
 * temporary directory and deleted on exit. No live API or production paths are used.
 */
public final class EuropeanOddsArchiveCapacityBenchmark {
    private static final int RETENTION_DAYS = 1_827;
    private static final int FIXTURES_PER_BATCH = 10;
    private static final int BOOKMAKERS_PER_MARKET = 4;
    private static final Instant BASE_CAPTURE = Instant.parse("2026-01-04T18:00:00Z");
    private static final Instant BASE_SOURCE = Instant.parse("2026-01-04T09:30:00Z");
    private static final LocalDate BASE_MATCH_DATE = LocalDate.parse("2026-01-04");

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
        long heapBefore = usedHeap();
        HeapSampler heapSampler = new HeapSampler();
        long appendStart = System.nanoTime();
        int remaining = quoteCount;
        long quoteSequence = 0L;
        for (int batchIndex = 0; batchIndex < batchCount; batchIndex++) {
            int remainingBatches = batchCount - batchIndex;
            int quotesInBatch = (remaining + remainingBatches - 1) / remainingBatches;
            Instant capturedAt = BASE_CAPTURE.plusSeconds(
                    (long) batchIndex * 86_400L / Math.max(1, batchCount / retentionDays));
            List<EuropeanOddsQuoteRecord> quotes =
                    quotes(batchIndex, quotesInBatch, quoteSequence, capturedAt, batchCount / retentionDays);
            archive.append(batch(batchIndex, capturedAt, quotes));
            quoteSequence += quotesInBatch;
            remaining -= quotesInBatch;
        }
        long appendNanos = System.nanoTime() - appendStart;

        Path indexDirectory = root.resolve("sqlite-index");
        Files.createDirectories(indexDirectory);
        Path indexDatabase = indexDirectory.resolve("quotes.sqlite");
        VerifiedEuropeanOddsSqliteIndex sqliteIndex =
                new VerifiedEuropeanOddsSqliteIndex(root, indexDatabase, mapper);
        long sqliteBuildNanos = timed(sqliteIndex::buildFromFullyVerifiedArchive);
        long sqliteIndexBytes = Files.size(indexDatabase);
        System.out.print(sqliteIndex.storageDiagnostics());

        long readStart = System.nanoTime();
        List<EuropeanOddsImportBatch> restored = archive.readAll();
        long readNanos = System.nanoTime() - readStart;

        EuropeanOddsQuoteQueryService queryService = new EuropeanOddsQuoteQueryService(archive, mapper);
        List<MatchSchedule> schedules = schedules();
        long matchQueryNanos = timed(() ->
                queryService.query(EuropeanOddsQuoteQuery.forApplicationMatch("APP-CAPACITY-0"), schedules));
        long bookmakerQueryNanos = timed(() -> queryService.query(new EuropeanOddsQuoteQuery(
                null, null, "bookmaker:capacity-0", null, null, null, null, null, null)));
        long timeRangeQueryNanos = timed(() ->
                queryService.query(timeRangeQuery(retentionDays, Math.min(30, retentionDays))));
        long fullQueryNanos = timed(() -> queryService.query(new EuropeanOddsQuoteQuery(
                null, null, null, OddsMarketType.ONE_X_TWO, null, null, null, null, null)));

        EuropeanOddsQuoteQuery sqliteSourceQuery = EuropeanOddsQuoteQuery.forSourceMatch("SRC-CAPACITY-0");
        EuropeanOddsQuoteQuery sqliteBookmakerQuery = new EuropeanOddsQuoteQuery(
                null, null, "bookmaker:capacity-0", null, null, null, null, null, null);
        EuropeanOddsQuoteQuery sqliteTimeRangeQuery = timeRangeQuery(retentionDays, retentionDays);
        EuropeanOddsQuoteQuery sqliteMarketQuery = new EuropeanOddsQuoteQuery(
                null, null, null, OddsMarketType.ONE_X_TWO, null, null, null, null, null);

        printQueryPlan("source", sqliteIndex, sqliteSourceQuery);
        printQueryPlan("bookmaker", sqliteIndex, sqliteBookmakerQuery);
        printQueryPlan("time-range", sqliteIndex, sqliteTimeRangeQuery);
        printQueryPlan("market", sqliteIndex, sqliteMarketQuery);

        benchmarkIndexQuery("source", queryService, sqliteIndex, sqliteSourceQuery);
        benchmarkIndexQuery("bookmaker", queryService, sqliteIndex, sqliteBookmakerQuery);
        for (int windowDays : List.of(1, 7, 30, 365, retentionDays).stream().distinct().filter(days -> days <= retentionDays).toList()) {
            EuropeanOddsQuoteQuery windowQuery = timeRangeQuery(retentionDays, windowDays);
            printQueryPlan("time-range-" + windowDays + "d", sqliteIndex, windowQuery);
            benchmarkIndexQuery("time-range-" + windowDays + "d", queryService, sqliteIndex, windowQuery);
        }
        benchmarkIndexQuery("market", queryService, sqliteIndex, sqliteMarketQuery);

        // Compare source-index replacement in a separate disposable copy; keep baseline untouched.
        Path sourceReplacementDatabase = indexDirectory.resolve("source-replacement.sqlite");
        Files.copy(indexDatabase, sourceReplacementDatabase);
        VerifiedEuropeanOddsSqliteIndex sourceReplacementIndex =
                new VerifiedEuropeanOddsSqliteIndex(root, sourceReplacementDatabase, mapper);
        long sourceReplacementBuildNanos =
                timed(sourceReplacementIndex::replaceSourceIndexWithCompositeOrderingIndexForExperiment);
        long sourceReplacementBytes = Files.size(sourceReplacementDatabase);
        System.out.printf("sourceIndexReplacement buildMs=%.3f baselineBytes=%d replacementBytes=%d deltaBytes=%d%n",
                millis(sourceReplacementBuildNanos), sqliteIndexBytes, sourceReplacementBytes,
                sourceReplacementBytes - sqliteIndexBytes);
        System.out.print(sourceReplacementIndex.storageDiagnostics());
        printQueryPlan("source-replacement", sourceReplacementIndex, sqliteSourceQuery);
        benchmarkIndexQuery("source-replacement", queryService, sourceReplacementIndex, sqliteSourceQuery);

        // Both index replacement experiments use disposable copies; the authoritative JSON archive and baseline SQLite index remain untouched.
        // Compare bookmaker-index replacement in a separate disposable copy; keep baseline untouched.
        Path bookmakerReplacementDatabase = indexDirectory.resolve("bookmaker-replacement.sqlite");
        Files.copy(indexDatabase, bookmakerReplacementDatabase);
        VerifiedEuropeanOddsSqliteIndex bookmakerReplacementIndex =
                new VerifiedEuropeanOddsSqliteIndex(root, bookmakerReplacementDatabase, mapper);
        long bookmakerReplacementBuildNanos =
                timed(bookmakerReplacementIndex::replaceBookmakerIndexWithCompositeOrderingIndexForExperiment);
        long bookmakerReplacementBytes = Files.size(bookmakerReplacementDatabase);
        System.out.printf("bookmakerIndexReplacement buildMs=%.3f baselineBytes=%d replacementBytes=%d deltaBytes=%d%n",
                millis(bookmakerReplacementBuildNanos), sqliteIndexBytes, bookmakerReplacementBytes,
                bookmakerReplacementBytes - sqliteIndexBytes);
        System.out.print(bookmakerReplacementIndex.storageDiagnostics());
        printQueryPlan("bookmaker-replacement", bookmakerReplacementIndex, sqliteBookmakerQuery);
        benchmarkIndexQuery("bookmaker-replacement", queryService, bookmakerReplacementIndex, sqliteBookmakerQuery);

        // Compare market-index replacement in a separate disposable copy; keep baseline untouched.
        Path marketReplacementDatabase = indexDirectory.resolve("market-replacement.sqlite");
        Files.copy(indexDatabase, marketReplacementDatabase);
        VerifiedEuropeanOddsSqliteIndex marketReplacementIndex =
                new VerifiedEuropeanOddsSqliteIndex(root, marketReplacementDatabase, mapper);
        long marketReplacementBuildNanos =
                timed(marketReplacementIndex::replaceMarketIndexWithCompositeOrderingIndexForExperiment);
        long marketReplacementBytes = Files.size(marketReplacementDatabase);
        System.out.printf("marketIndexReplacement buildMs=%.3f baselineBytes=%d replacementBytes=%d deltaBytes=%d%n",
                millis(marketReplacementBuildNanos), sqliteIndexBytes, marketReplacementBytes,
                marketReplacementBytes - sqliteIndexBytes);
        System.out.print(marketReplacementIndex.storageDiagnostics());
        printQueryPlan("market-replacement", marketReplacementIndex, sqliteMarketQuery);
        benchmarkIndexQuery("market-replacement", queryService, marketReplacementIndex, sqliteMarketQuery);
        benchmarkIndexQueryAlternating("market-replacement-alternating", queryService,
                sqliteIndex, marketReplacementIndex, sqliteMarketQuery);

        // Final compact candidate: replace all three simple indexes instead of stacking them.
        Path compactDatabase = indexDirectory.resolve("compact-three-indexes.sqlite");
        Files.copy(indexDatabase, compactDatabase);
        VerifiedEuropeanOddsSqliteIndex compactIndex =
                new VerifiedEuropeanOddsSqliteIndex(root, compactDatabase, mapper);
        long compactBuildNanos = timed(compactIndex::replaceAllOrderingIndexesForExperiment);
        long compactBytes = Files.size(compactDatabase);
        System.out.printf("compactThreeIndexReplacement buildMs=%.3f baselineBytes=%d compactBytes=%d deltaBytes=%d%n",
                millis(compactBuildNanos), sqliteIndexBytes, compactBytes, compactBytes - sqliteIndexBytes);
        System.out.print(compactIndex.storageDiagnostics());
        printQueryPlan("source-compact", compactIndex, sqliteSourceQuery);
        printQueryPlan("bookmaker-compact", compactIndex, sqliteBookmakerQuery);
        printQueryPlan("market-compact", compactIndex, sqliteMarketQuery);
        benchmarkIndexQueryAlternating("source-compact-alternating", queryService,
                sqliteIndex, compactIndex, sqliteSourceQuery);
        benchmarkIndexQueryAlternating("bookmaker-compact-alternating", queryService,
                sqliteIndex, compactIndex, sqliteBookmakerQuery);
        benchmarkIndexQueryAlternating("market-compact-alternating", queryService,
                sqliteIndex, compactIndex, sqliteMarketQuery);

        // Exact compact-time experiment: replace timestamp TEXT keys with epoch-second/nano INTEGER pairs.
        Path epochCompactDatabase = indexDirectory.resolve("epoch-compact-three-indexes.sqlite");
        Files.copy(indexDatabase, epochCompactDatabase);
        EpochCompactEuropeanOddsSqliteIndex epochCompactIndex =
                new EpochCompactEuropeanOddsSqliteIndex(epochCompactDatabase, mapper);
        long epochCompactBuildNanos = timed(epochCompactIndex::replaceAllOrderingIndexesForExperiment);
        long epochCompactBytes = Files.size(epochCompactDatabase);
        System.out.printf("epochCompactThreeIndexReplacement buildMs=%.3f baselineBytes=%d epochCompactBytes=%d deltaBytes=%d%n",
                millis(epochCompactBuildNanos), sqliteIndexBytes, epochCompactBytes,
                epochCompactBytes - sqliteIndexBytes);
        System.out.print(epochCompactIndex.storageDiagnostics());
        benchmarkEpochCompactQuery("source-epoch-compact", queryService, epochCompactIndex, sqliteSourceQuery);
        benchmarkEpochCompactQuery("bookmaker-epoch-compact", queryService, epochCompactIndex, sqliteBookmakerQuery);
        benchmarkEpochCompactQuery("market-epoch-compact", queryService, epochCompactIndex, sqliteMarketQuery);

        // Exercise Epoch timestamp predicates across the same windows as the authoritative JSON query.
        for (int windowDays : List.of(1, 7, 30, 365, retentionDays).stream()
                .distinct().filter(days -> days <= retentionDays).toList()) {
            EuropeanOddsQuoteQuery epochWindowQuery = timeRangeQuery(retentionDays, windowDays);
            benchmarkEpochCompactQuery("time-range-epoch-compact-" + windowDays + "d",
                    queryService, epochCompactIndex, epochWindowQuery);
        }

        long baselineIndexBytes = Files.size(indexDatabase);
        long compositeIndexBuildNanos = timed(sqliteIndex::createCompositeOrderingIndexesForExperiment);
        long compositeIndexBytes = Files.size(indexDatabase);
        System.out.printf("compositeOrderingIndexes buildMs=%.3f baselineBytes=%d compositeBytes=%d addedBytes=%d%n",
                millis(compositeIndexBuildNanos), baselineIndexBytes, compositeIndexBytes,
                compositeIndexBytes - baselineIndexBytes);
        System.out.print(sqliteIndex.storageDiagnostics());
        printQueryPlan("source-composite", sqliteIndex, sqliteSourceQuery);
        printQueryPlan("bookmaker-composite", sqliteIndex, sqliteBookmakerQuery);
        printQueryPlan("market-composite", sqliteIndex, sqliteMarketQuery);
        benchmarkIndexQuery("source-composite", queryService, sqliteIndex, sqliteSourceQuery);
        benchmarkIndexQuery("bookmaker-composite", queryService, sqliteIndex, sqliteBookmakerQuery);
        benchmarkIndexQuery("market-composite", queryService, sqliteIndex, sqliteMarketQuery);

        long fullShaAuditNanos = medianNanos(sqliteIndex::auditArchiveSha256);
        System.out.printf("sqliteBuildMs=%.3f sqliteIndexBytes=%d fullShaAuditMedianMs=%.3f%n",
                millis(sqliteBuildNanos), sqliteIndexBytes, millis(fullShaAuditNanos));

        EuropeanOddsQuoteQuery sourceAssociationQuery =
                EuropeanOddsQuoteQuery.forSourceMatch("SRC-CAPACITY-0");
        List<EuropeanOddsMatchAssociationProjection.AssociatedObservation> sourceAssociationResults =
                queryService.queryWithAssociations(sourceAssociationQuery, schedules);
        long associationQueryNanos = timed(() ->
                queryService.queryWithAssociations(sourceAssociationQuery, schedules));

        EuropeanOddsQuoteQuery selectiveAssociationQuery = new EuropeanOddsQuoteQuery(
                null,
                "SRC-CAPACITY-0",
                "bookmaker:capacity-0",
                OddsMarketType.ONE_X_TWO,
                OddsPeriod.FULL_TIME,
                "1",
                EuropeanOddsQuoteType.CURRENT,
                BASE_SOURCE,
                BASE_SOURCE.plusSeconds((long) retentionDays * 86_400L));
        List<EuropeanOddsMatchAssociationProjection.AssociatedObservation> selectiveResults =
                queryService.queryWithAssociations(selectiveAssociationQuery, schedules);
        long selectiveAssociationQueryNanos = timed(() ->
                queryService.queryWithAssociations(selectiveAssociationQuery, schedules));

        int expectedSourceQuotes = countMatches(quoteCount, sequence ->
                sequence % FIXTURES_PER_BATCH == 0);
        int expectedSelectiveQuotes = countMatches(quoteCount, sequence ->
                sequence % 60 == 0);
        assertAssociatedResults("source-only", sourceAssociationResults, expectedSourceQuotes);
        assertAssociatedResults("combined selective", selectiveResults, expectedSelectiveQuotes);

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
        System.out.printf("retentionDays=%d batches=%d quotes=%d fixturesPerBatch=%d bookmakersPerFixturePerMarket=%d rawMarketsPerFixture=2 jsonFiles=%d totalFilesIncludingLocks=%d archiveBytesIncludingLocks=%d%n",
                retentionDays, batchCount, quoteCount, FIXTURES_PER_BATCH, BOOKMAKERS_PER_MARKET,
                jsonFiles, totalFiles, archiveBytes);
        System.out.printf("appendMs=%.3f readAllMs=%.3f matchQueryMs=%.3f bookmakerQueryMs=%.3f timeRangeQueryMs=%.3f fullQueryMs=%.3f associationQueryMs=%.3f selectiveAssociationQueryMs=%.3f%n",
                millis(appendNanos), millis(readNanos), millis(matchQueryNanos), millis(bookmakerQueryNanos),
                millis(timeRangeQueryNanos), millis(fullQueryNanos), millis(associationQueryNanos),
                millis(selectiveAssociationQueryNanos));
        heapSampler.close();
        System.out.printf("sourceAssociationQuotes=%d selectiveAssociationQuotes=%d restoredBatches=%d heapDeltaBytes=%d heapUsedAtEndBytes=%d sampledPeakHeapBytes=%d heapSampleIntervalMs=10%n",
                sourceAssociationResults.size(), selectiveResults.size(), restored.size(),
                usedHeap() - heapBefore, usedHeap(), heapSampler.peakBytes());
        if (restored.size() != batchCount || jsonFiles != batchCount) {
            throw new AssertionError("Archive count mismatch: expected " + batchCount + ", restored="
                    + restored.size() + ", files=" + jsonFiles);
        }
    }

    private static List<EuropeanOddsQuoteRecord> quotes(
            int batchIndex, int count, long globalOffset, Instant capturedAt, int batchesPerDay) {
        List<EuropeanOddsQuoteRecord> result = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            long sequence = globalOffset + i;
            int fixtureIndex = (int) (sequence % FIXTURES_PER_BATCH);
            int bookmakerIndex = (int) (sequence % BOOKMAKERS_PER_MARKET);
            String bookmakerId = "bookmaker:capacity-" + bookmakerIndex;
            var bookmaker = new EuropeanBookmakerIdentity(
                    bookmakerId, bookmakerId, bookmakerId, "", "capacity-v2");
            long batchDayOffset = (long) batchIndex * 86_400L / batchesPerDay;
            var timestamp = new EuropeanOddsTimestampParser(Set.of("UTC"))
                    .parse(BASE_SOURCE.plusSeconds(batchDayOffset + i).toString(), "UTC");
            OddsMarketType market = sequence % 2 == 0
                    ? OddsMarketType.ONE_X_TWO : OddsMarketType.OVER_UNDER;
            OddsPeriod period = sequence % 4 < 2
                    ? OddsPeriod.FULL_TIME : OddsPeriod.FIRST_HALF;
            String outcome = market == OddsMarketType.ONE_X_TWO
                    ? switch ((int) (sequence % 3)) {
                        case 0 -> "1";
                        case 1 -> "X";
                        default -> "2";
                    }
                    : (sequence % 4 == 1 ? "OVER" : "UNDER");
            EuropeanOddsQuoteType quoteType = switch ((int) (sequence % 3)) {
                case 0 -> EuropeanOddsQuoteType.CURRENT;
                case 1 -> EuropeanOddsQuoteType.OPENING;
                default -> EuropeanOddsQuoteType.HISTORY;
            };
            String marketKey = market == OddsMarketType.ONE_X_TWO ? "1x2" : "over_under_2.5";
            result.add(new EuropeanOddsQuoteRecord(
                    "q-" + batchIndex + "-" + i,
                    "APP-CAPACITY-" + fixtureIndex,
                    "SRC-CAPACITY-" + fixtureIndex,
                    bookmaker,
                    marketKey,
                    market,
                    period,
                    market == OddsMarketType.ONE_X_TWO ? "" : "2.5",
                    outcome,
                    quoteType,
                    new BigDecimal("2.10"),
                    timestamp,
                    capturedAt,
                    "synthetic-capacity-payload.json",
                    "{\"synthetic\":true}"));
        }
        return result;
    }

    private static EuropeanOddsImportBatch batch(
            int index, Instant capturedAt, List<EuropeanOddsQuoteRecord> quotes) {
        return new EuropeanOddsImportBatch("capacity-" + index, "OddsHarvester", "synthetic-capacity-v2",
                capturedAt.plusSeconds(1), capturedAt, "synthetic-capacity-payload.json",
                "", rawPayload(), quotes);
    }

    private static String rawPayload() {
        StringBuilder json = new StringBuilder("[");
        for (int fixtureIndex = 0; fixtureIndex < FIXTURES_PER_BATCH; fixtureIndex++) {
            if (fixtureIndex > 0) json.append(',');
            LocalDate matchDate = BASE_MATCH_DATE.plusDays(fixtureIndex);
            json.append("{\"event_id\":\"SRC-CAPACITY-").append(fixtureIndex)
                    .append("\",\"league_name\":\"Premier League\",")
                    .append("\"season\":\"2025-2026\",")
                    .append("\"home_team\":\"Manchester City\",")
                    .append("\"away_team\":\"Chelsea\",")
                    .append("\"match_date\":\"").append(matchDate)
                    .append(" 09:30:00 UTC\",\"1x2_market\":[");
            appendBookmakerRows(json, false);
            json.append("],\"over_under_market\":[");
            appendBookmakerRows(json, true);
            json.append("]}");
        }
        return json.append(']').toString();
    }

    private static void appendBookmakerRows(StringBuilder json, boolean overUnder) {
        for (int bookmakerIndex = 0; bookmakerIndex < BOOKMAKERS_PER_MARKET; bookmakerIndex++) {
            if (bookmakerIndex > 0) json.append(',');
            json.append("{\"bookmaker_name\":\"Capacity Bookmaker ")
                    .append(bookmakerIndex).append("\",\"period\":\"full_time\",");
            if (overUnder) {
                json.append("\"submarket_name\":\"2.5\",\"odds_over\":\"1.95\",")
                        .append("\"odds_under\":\"1.95\"}");
            } else {
                json.append("\"1\":\"2.10\",\"X\":\"3.20\",\"2\":\"3.50\"}");
            }
        }
    }

    private static List<MatchSchedule> schedules() {
        List<MatchSchedule> result = new ArrayList<>(FIXTURES_PER_BATCH);
        for (int fixtureIndex = 0; fixtureIndex < FIXTURES_PER_BATCH; fixtureIndex++) {
            MatchSchedule schedule = new MatchSchedule();
            schedule.setMatchId("APP-CAPACITY-" + fixtureIndex);
            schedule.setMatchDate(BASE_MATCH_DATE.plusDays(fixtureIndex));
            schedule.setHomeTeamEn("Manchester City");
            schedule.setAwayTeamEn("Chelsea");
            schedule.setKickoffTime(LocalTime.of(17, 30));
            result.add(schedule);
        }
        return List.copyOf(result);
    }

    private static void assertAssociatedResults(
            String label,
            List<EuropeanOddsMatchAssociationProjection.AssociatedObservation> results,
            int expectedCount) {
        if (results.size() != expectedCount) {
            throw new AssertionError(label + " query count mismatch: expected "
                    + expectedCount + ", actual=" + results.size());
        }
        for (var result : results) {
            var quote = result.observation().quote();
            if (result.status() != EuropeanOddsMatchAssociationProjection.Status.MATCHED
                    || !"APP-CAPACITY-0".equals(result.applicationMatchId())
                    || !"SRC-CAPACITY-0".equals(quote.sourceMatchId())) {
                throw new AssertionError(label + " query returned an unexpected association: " + result);
            }
        }
        if ("combined selective".equals(label)) {
            for (var result : results) {
                var quote = result.observation().quote();
                if (!"bookmaker:capacity-0".equals(quote.bookmaker().bookmakerId())
                        || quote.marketType() != OddsMarketType.ONE_X_TWO
                        || quote.period() != OddsPeriod.FULL_TIME
                        || !"1".equals(quote.outcomeKey())
                        || quote.quoteType() != EuropeanOddsQuoteType.CURRENT) {
                    throw new AssertionError("Combined query returned a quote outside its filters: " + quote);
                }
            }
        }
    }

    private static EuropeanOddsQuoteQuery timeRangeQuery(int retentionDays, int windowDays) {
        int boundedWindow = Math.min(retentionDays, windowDays);
        Instant end = BASE_SOURCE.plusSeconds((long) retentionDays * 86_400L);
        Instant start = end.minusSeconds((long) boundedWindow * 86_400L);
        return new EuropeanOddsQuoteQuery(null, null, null, null, null, null, null, start, end);
    }

    private static int countMatches(int quoteCount, LongPredicate predicate) {
        int count = 0;
        for (long sequence = 0; sequence < quoteCount; sequence++) {
            if (predicate.test(sequence)) count++;
        }
        return count;
    }

    private static void printQueryPlan(
            String label,
            VerifiedEuropeanOddsSqliteIndex sqliteIndex,
            EuropeanOddsQuoteQuery query) throws Exception {
        for (String detail : sqliteIndex.explainQueryPlan(query)) {
            System.out.printf("sqliteQueryPlan query=%s detail=%s%n", label, detail);
        }
    }

    private static void benchmarkIndexQuery(
            String label,
            EuropeanOddsQuoteQueryService jsonService,
            VerifiedEuropeanOddsSqliteIndex sqliteIndex,
            EuropeanOddsQuoteQuery query) throws Exception {
        List<EuropeanOddsQuoteQueryService.Observation> expected = jsonService.query(query);
        List<EuropeanOddsQuoteQueryService.Observation> full =
                sqliteIndex.query(query);
        List<EuropeanOddsQuoteQueryService.Observation> fast =
                sqliteIndex.queryWithFastManifestCheck(query);
        if (!expected.equals(full) || !expected.equals(fast)) {
            throw new AssertionError(label + " query results differ between JSON and SQLite paths");
        }
        long jsonNanos = medianNanos(() -> jsonService.query(query));
        long fullShaNanos = medianNanos(() -> sqliteIndex.query(query));
        long fastManifestNanos = medianNanos(() -> sqliteIndex.queryWithFastManifestCheck(query));
        System.out.printf("indexQuery=%s resultCount=%d jsonMedianMs=%.3f sqliteFullShaMedianMs=%.3f sqliteFastManifestMedianMs=%.3f%n",
                label, expected.size(), millis(jsonNanos), millis(fullShaNanos), millis(fastManifestNanos));
    }

    /**
     * Alternates baseline/candidate execution order to reduce systematic cache-warmup bias.
     * Uses the same fast-manifest validation mode for both disposable index databases.
     */
    private static void benchmarkEpochCompactQuery(
            String label,
            EuropeanOddsQuoteQueryService jsonService,
            EpochCompactEuropeanOddsSqliteIndex sqliteIndex,
            EuropeanOddsQuoteQuery query) throws Exception {
        List<EuropeanOddsQuoteQueryService.Observation> expected = jsonService.query(query);
        List<EuropeanOddsQuoteQueryService.Observation> actual = sqliteIndex.query(query);
        if (!expected.equals(actual)) {
            throw new AssertionError(label + " query results/order differ from authoritative JSON");
        }
        List<String> plan = sqliteIndex.explainQueryPlan(query);
        for (String detail : plan) System.out.printf("sqliteQueryPlan query=%s detail=%s%n", label, detail);
        long median = medianNanos(() -> sqliteIndex.query(query));
        System.out.printf("epochCompactQuery=%s resultCount=%d queryMedianMs=%.3f%n",
                label, expected.size(), millis(median));
    }

    private static void benchmarkIndexQueryAlternating(
            String label,
            EuropeanOddsQuoteQueryService jsonService,
            VerifiedEuropeanOddsSqliteIndex baseline,
            VerifiedEuropeanOddsSqliteIndex candidate,
            EuropeanOddsQuoteQuery query) throws Exception {
        List<EuropeanOddsQuoteQueryService.Observation> expected = jsonService.query(query);
        if (!expected.equals(baseline.queryWithFastManifestCheck(query))
                || !expected.equals(candidate.queryWithFastManifestCheck(query))) {
            throw new AssertionError(label + " query results differ from authoritative JSON");
        }
        long[] baselineSamples = new long[5];
        long[] candidateSamples = new long[5];
        for (int i = 0; i < baselineSamples.length; i++) {
            if ((i & 1) == 0) {
                baselineSamples[i] = timed(() -> baseline.queryWithFastManifestCheck(query));
                candidateSamples[i] = timed(() -> candidate.queryWithFastManifestCheck(query));
            } else {
                candidateSamples[i] = timed(() -> candidate.queryWithFastManifestCheck(query));
                baselineSamples[i] = timed(() -> baseline.queryWithFastManifestCheck(query));
            }
        }
        java.util.Arrays.sort(baselineSamples);
        java.util.Arrays.sort(candidateSamples);
        System.out.printf("indexQueryAlternating=%s resultCount=%d baselineFastManifestMedianMs=%.3f candidateFastManifestMedianMs=%.3f%n",
                label, expected.size(), millis(baselineSamples[baselineSamples.length / 2]),
                millis(candidateSamples[candidateSamples.length / 2]));
    }

    private static long medianNanos(ThrowingRunnable action) throws Exception {
        action.run(); // warm-up
        long[] samples = new long[3];
        for (int i = 0; i < samples.length; i++) samples[i] = timed(action);
        java.util.Arrays.sort(samples);
        return samples[samples.length / 2];
    }

    private static long timed(ThrowingRunnable action) throws Exception {
        long start = System.nanoTime();
        action.run();
        return System.nanoTime() - start;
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

    private static final class HeapSampler implements AutoCloseable {
        private final AtomicBoolean running = new AtomicBoolean(true);
        private final AtomicLong peak = new AtomicLong(usedHeap());
        private final Thread worker = new Thread(() -> {
            while (running.get()) {
                peak.accumulateAndGet(usedHeap(), Math::max);
                try {
                    Thread.sleep(10L);
                } catch (InterruptedException stopped) {
                    if (!running.get()) return;
                }
            }
        }, "oddsharvester-benchmark-heap-sampler");

        private HeapSampler() {
            worker.setDaemon(true);
            worker.start();
        }

        private long peakBytes() {
            return peak.get();
        }

        @Override
        public void close() throws InterruptedException {
            running.set(false);
            worker.interrupt();
            worker.join();
        }
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }
}
