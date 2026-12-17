package com.eason.worldcup.integration.oddsharvester.persistence;

import com.eason.worldcup.integration.oddsharvester.model.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class VerifiedEuropeanOddsSqliteIndexTest {
    @TempDir Path directory;

    private EuropeanOddsQuoteRecord quote(String id, String source, String bookmaker, String outcome,
                                          EuropeanOddsQuoteType type, String sourceTime, Instant captured) {
        var identity = new EuropeanBookmakerIdentity(bookmaker, bookmaker, bookmaker, "", "registry-v1");
        var timestamp = sourceTime == null ? null
                : new EuropeanOddsTimestampParser(Set.of("UTC")).parse(sourceTime, "UTC");
        return new EuropeanOddsQuoteRecord(id, "", source, identity, "1x2_market",
                OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "", outcome, type,
                new BigDecimal("2.10"), timestamp, captured, "synthetic.json", "{\"raw\":true}");
    }

    private EuropeanOddsImportBatch batch(String id, Instant captured, List<EuropeanOddsQuoteRecord> quotes) {
        String raw = "[{\"event_id\":\"SRC-1\",\"league_name\":\"Premier League\","
                + "\"season\":\"2025-2026\",\"home_team\":\"Manchester City\","
                + "\"away_team\":\"Chelsea\",\"match_date\":\"2026-01-04 09:30:00 UTC\","
                + "\"1x2_market\":[]}]";
        return new EuropeanOddsImportBatch(id, "OddsHarvester", "sqlite-prototype",
                captured.plusSeconds(1), captured, "synthetic.json", "", raw, quotes);
    }

    @Test
    void fullyValidatesThenIndexesAndReturnsSameFilteredQuotesAsJsonQuery() throws Exception {
        Path archivePath = directory.resolve("archive");
        var archive = new EuropeanOddsBatchArchive(new ObjectMapper(), archivePath);
        Instant captured = Instant.parse("2026-01-04T18:00:00Z");
        archive.append(batch("batch-001", captured, List.of(
                quote("q-1", "SRC-1", "bookmaker:a", "1", EuropeanOddsQuoteType.OPENING,
                        "2026-01-04T09:00:00Z", captured),
                quote("q-2", "SRC-1", "bookmaker:b", "X", EuropeanOddsQuoteType.HISTORY,
                        "2026-01-04T09:01:00Z", captured),
                quote("q-3", "SRC-2", "bookmaker:a", "2", EuropeanOddsQuoteType.CURRENT, null, captured))));
        Path database = directory.resolve("derived-index.sqlite");
        var index = new VerifiedEuropeanOddsSqliteIndex(archivePath, database, new ObjectMapper());

        index.buildFromFullyVerifiedArchive();

        var query = new EuropeanOddsQuoteQuery(null, "SRC-1", "bookmaker:a",
                OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "1",
                EuropeanOddsQuoteType.OPENING, null, null);
        var expected = new EuropeanOddsQuoteQueryService(archive).query(query);
        var actual = index.query(query);
        assertEquals(expected.stream().map(o -> o.batchId() + "/" + o.quote().quoteId()).toList(),
                actual.stream().map(o -> o.batchId() + "/" + o.quote().quoteId()).toList());
        assertEquals(1, actual.size());
        assertTrue(Files.isRegularFile(database));
    }

    @Test
    void refusesToBuildIndexWhenAnyArchivePayloadIsCorrupt() throws Exception {
        Path archivePath = directory.resolve("corrupt-archive");
        Files.createDirectories(archivePath);
        Files.writeString(archivePath.resolve("bad.json"), "{not-json");
        Path database = directory.resolve("must-not-exist.sqlite");
        var index = new VerifiedEuropeanOddsSqliteIndex(archivePath, database, new ObjectMapper());

        assertThrows(Exception.class, index::buildFromFullyVerifiedArchive);
        assertFalse(Files.exists(database));
    }

    @Test
    void refusesQueriesWhenArchiveContentChangesWithoutManifestMetadataChange() throws Exception {
        Path archivePath = directory.resolve("same-metadata-archive");
        var archive = new EuropeanOddsBatchArchive(new ObjectMapper(), archivePath);
        Instant captured = Instant.parse("2026-01-04T18:00:00Z");
        archive.append(batch("batch-001", captured, List.of(
                quote("q-1", "SRC-1", "bookmaker:a", "1", EuropeanOddsQuoteType.CURRENT, null, captured))));
        Path database = directory.resolve("same-metadata-index.sqlite");
        var index = new VerifiedEuropeanOddsSqliteIndex(archivePath, database, new ObjectMapper());
        index.buildFromFullyVerifiedArchive();

        Path archiveFile = archivePath.resolve("batch-001.json");
        String original = Files.readString(archiveFile);
        String tampered = original.replaceFirst("Premier League", "Premier Leagux");
        assertNotEquals(original, tampered);
        assertEquals(original.getBytes(java.nio.charset.StandardCharsets.UTF_8).length,
                tampered.getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
        var originalModifiedTime = Files.getLastModifiedTime(archiveFile);
        Files.writeString(archiveFile, tampered);
        Files.setLastModifiedTime(archiveFile, originalModifiedTime);
        assertEquals(originalModifiedTime, Files.getLastModifiedTime(archiveFile));

        assertThrows(java.io.IOException.class,
                () -> index.query(EuropeanOddsQuoteQuery.forSourceMatch("SRC-1")));
    }

    @Test
    void fastManifestLookupIsCheapButExplicitShaAuditDetectsMetadataPreservingTampering() throws Exception {
        Path archivePath = directory.resolve("fast-check-archive");
        var archive = new EuropeanOddsBatchArchive(new ObjectMapper(), archivePath);
        Instant captured = Instant.parse("2026-01-04T18:00:00Z");
        archive.append(batch("batch-001", captured, List.of(
                quote("q-1", "SRC-1", "bookmaker:a", "1", EuropeanOddsQuoteType.CURRENT, null, captured))));
        Path database = directory.resolve("fast-check-index.sqlite");
        var index = new VerifiedEuropeanOddsSqliteIndex(archivePath, database, new ObjectMapper());
        index.buildFromFullyVerifiedArchive();

        Path archiveFile = archivePath.resolve("batch-001.json");
        String original = Files.readString(archiveFile);
        String tampered = original.replaceFirst("Premier League", "Premier Leagux");
        assertNotEquals(original, tampered);
        var originalModifiedTime = Files.getLastModifiedTime(archiveFile);
        Files.writeString(archiveFile, tampered);
        Files.setLastModifiedTime(archiveFile, originalModifiedTime);

        // A metadata-only check is intentionally not a content-integrity audit.
        assertEquals(1, index.queryWithFastManifestCheck(
                EuropeanOddsQuoteQuery.forSourceMatch("SRC-1")).size());
        assertThrows(java.io.IOException.class, index::auditArchiveSha256);
        assertThrows(java.io.IOException.class,
                () -> index.query(EuropeanOddsQuoteQuery.forSourceMatch("SRC-1")));
    }

    @Test
    void refusesQueriesWhenArchiveManifestChangesAfterValidation() throws Exception {
        Path archivePath = directory.resolve("mutable-archive");
        var archive = new EuropeanOddsBatchArchive(new ObjectMapper(), archivePath);
        Instant captured = Instant.parse("2026-01-04T18:00:00Z");
        archive.append(batch("batch-001", captured, List.of(
                quote("q-1", "SRC-1", "bookmaker:a", "1", EuropeanOddsQuoteType.CURRENT, null, captured))));
        Path database = directory.resolve("stale-index.sqlite");
        var index = new VerifiedEuropeanOddsSqliteIndex(archivePath, database, new ObjectMapper());
        index.buildFromFullyVerifiedArchive();
        archive.append(batch("batch-002", captured.plusSeconds(60), List.of(
                quote("q-2", "SRC-1", "bookmaker:a", "X", EuropeanOddsQuoteType.CURRENT, null, captured.plusSeconds(60)))));

        assertThrows(java.io.IOException.class,
                () -> index.query(EuropeanOddsQuoteQuery.forSourceMatch("SRC-1")));
    }

    @Test
    void reportsSqlitePageStorageAndActualQueryPlannerDetails() throws Exception {
        Path archivePath = directory.resolve("diagnostic-archive");
        var archive = new EuropeanOddsBatchArchive(new ObjectMapper(), archivePath);
        Instant captured = Instant.parse("2026-01-04T18:00:00Z");
        archive.append(batch("batch-diagnostic", captured, List.of(
                quote("q-diagnostic", "SRC-1", "bookmaker:a", "1",
                        EuropeanOddsQuoteType.CURRENT, null, captured))));
        Path database = directory.resolve("diagnostic-index.sqlite");
        var index = new VerifiedEuropeanOddsSqliteIndex(archivePath, database, new ObjectMapper());
        index.buildFromFullyVerifiedArchive();

        String storage = index.storageDiagnostics();
        assertTrue(storage.contains("sqliteStorage pageSize="));
        assertTrue(storage.contains("sqliteRows quotes=1 sourceFixtures=0"));

        List<String> plan = index.explainQueryPlan(EuropeanOddsQuoteQuery.forSourceMatch("SRC-1"));
        assertFalse(plan.isEmpty());
        assertTrue(plan.stream().anyMatch(detail ->
                detail.contains("idx_quotes_source") || detail.contains("quotes")));

        var timeQuery = new EuropeanOddsQuoteQuery(null, null, null, null, null, null, null,
                Instant.parse("2026-01-04T08:00:00Z"), Instant.parse("2026-01-04T10:00:00Z"));
        List<String> timePlan = index.explainQueryPlan(timeQuery);
        assertTrue(timePlan.stream().anyMatch(detail -> detail.contains("idx_quotes_source_time_order")),
                "time-range query should use the dedicated chronological index: " + timePlan);
        assertFalse(timePlan.stream().anyMatch(detail -> detail.contains("USE TEMP B-TREE FOR ORDER BY")),
                "time-range query should not require a temporary sort: " + timePlan);
    }

}
