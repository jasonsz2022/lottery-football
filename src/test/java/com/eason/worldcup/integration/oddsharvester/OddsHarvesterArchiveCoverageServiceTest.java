package com.eason.worldcup.integration.oddsharvester;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class OddsHarvesterArchiveCoverageServiceTest {
    @TempDir
    Path tempDir;

    @Test
    void missingConfigurationIsReportedWithoutCreatingAnyDirectory() {
        Path absent = tempDir.resolve("not-created");
        var service = new OddsHarvesterArchiveCoverageService(new ObjectMapper(), "");
        var report = service.report();

        assertEquals("NO_ARCHIVE", report.status());
        assertEquals("NOT_CONFIGURED", report.archiveDirectoryStatus());
        assertFalse(report.realHistoricalCoverageAvailable());
        assertFalse(Files.exists(absent));
    }

    @Test
    void configuredButMissingDirectoryIsNotReportedAsZeroCoverage() {
        Path absent = tempDir.resolve("missing-archive");
        var service = new OddsHarvesterArchiveCoverageService(new ObjectMapper(), absent.toString());
        var report = service.report();

        assertEquals("NO_ARCHIVE", report.status());
        assertEquals("DIRECTORY_NOT_FOUND", report.archiveDirectoryStatus());
        assertEquals(0, report.archivedQuoteCount());
        assertFalse(report.realHistoricalCoverageAvailable());
        assertFalse(Files.exists(absent));
    }

    @Test
    void existingEmptyDirectoryIsDistinguishedFromMissingArchive() throws Exception {
        Path archive = Files.createDirectory(tempDir.resolve("archive"));
        var service = new OddsHarvesterArchiveCoverageService(new ObjectMapper(), archive.toString());
        var report = service.report();

        assertEquals("EMPTY_ARCHIVE", report.status());
        assertEquals("READABLE", report.archiveDirectoryStatus());
        assertEquals(0, report.archivedBatchCount());
        assertEquals(0, report.archivedQuoteCount());
        assertEquals("NOT_CONFIGURED", report.historicalIdentityStatus());
        assertFalse(report.realHistoricalCoverageAvailable());
    }

    @Test
    void corruptArchiveFailsClosedWithoutReturningPartialCounts() throws Exception {
        Path archive = Files.createDirectory(tempDir.resolve("corrupt-archive"));
        Files.writeString(archive.resolve("broken.json"), "{not-json");
        var service = new OddsHarvesterArchiveCoverageService(new ObjectMapper(), archive.toString());
        var report = service.report();

        assertEquals("ARCHIVE_READ_FAILED", report.status());
        assertEquals("READ_FAILED", report.archiveDirectoryStatus());
        assertEquals(0, report.archivedBatchCount());
        assertEquals(0, report.archivedQuoteCount());
        assertFalse(report.realHistoricalCoverageAvailable());
    }
}
