package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsBatchArchive;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsQuoteQueryService;
import com.eason.worldcup.integration.teamidentity.HistoricalMatchIdentityProjection;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

/**
 * Read-only runtime facade for the configured OddsHarvester archive.
 *
 * Historical identity resolution is deliberately reported as not configured until
 * a verified TeamIdentityRegistry source is supplied. Legacy alias CSVs are not
 * promoted into verification assertions.
 */
@Service
public final class OddsHarvesterArchiveCoverageService {
    public record Report(
            String status,
            String archiveDirectoryStatus,
            int archivedBatchCount,
            int archivedQuoteCount,
            int distinctSourceMatchCount,
            int distinctBookmakerCount,
            String historicalIdentityStatus,
            String historicalIdentityBlocker,
            boolean realHistoricalCoverageAvailable,
            String detail) { }

    private final Path archiveDirectory;
    private final EuropeanOddsQuoteQueryService quoteQueryService;
    private final HistoricalMatchH2hOpeningOddsArchiveAdapter historicalOpeningAdapter;

    public OddsHarvesterArchiveCoverageService(
            ObjectMapper mapper,
            @Value("${oddsharvester.archive.directory:}") String configuredDirectory) {
        if (configuredDirectory == null || configuredDirectory.isBlank()) {
            this.archiveDirectory = null;
            this.quoteQueryService = null;
            this.historicalOpeningAdapter = null;
        } else {
            this.archiveDirectory = Path.of(configuredDirectory).toAbsolutePath().normalize();
            EuropeanOddsBatchArchive archive = new EuropeanOddsBatchArchive(mapper, this.archiveDirectory);
            this.quoteQueryService = new EuropeanOddsQuoteQueryService(archive);
            this.historicalOpeningAdapter = new HistoricalMatchH2hOpeningOddsArchiveAdapter(quoteQueryService);
        }
    }

    /** Inventory only; it never creates the directory, writes files, or starts collection. */
    public Report report() {
        if (archiveDirectory == null) {
            return unavailable("NO_ARCHIVE", "NOT_CONFIGURED",
                    "oddsharvester.archive.directory is not configured");
        }
        if (!Files.isDirectory(archiveDirectory)) {
            return unavailable("NO_ARCHIVE", "DIRECTORY_NOT_FOUND",
                    "Configured archive directory does not exist or is not a directory");
        }
        if (!Files.isReadable(archiveDirectory)) {
            return unavailable("ARCHIVE_NOT_READABLE", "NOT_READABLE",
                    "Configured archive directory is not readable");
        }
        try {
            var observations = quoteQueryService.queryAll();
            Set<String> sourceMatchIds = new HashSet<>();
            Set<String> bookmakerIds = new HashSet<>();
            observations.forEach(row -> {
                sourceMatchIds.add(row.quote().sourceMatchId());
                bookmakerIds.add(row.quote().bookmaker().bookmakerId());
            });
            String status = observations.isEmpty() ? "EMPTY_ARCHIVE" : "ARCHIVE_READABLE";
            return new Report(status, "READABLE", countBatches(), observations.size(),
                    sourceMatchIds.size(), bookmakerIds.size(),
                    "NOT_CONFIGURED", "NO_VERIFIED_TEAM_IDENTITY_REGISTRY_RUNTIME_SOURCE",
                    false, observations.isEmpty()
                    ? "Archive exists but contains no quote observations"
                    : "Archive inventory is available; historical match coverage is not evaluated");
        } catch (IOException | RuntimeException failure) {
            return unavailable("ARCHIVE_READ_FAILED", "READ_FAILED",
                    "Archive could not be read completely; partial results are not reported");
        }
    }

    /**
     * Read-only bridge exposed for the next integration stage once a verified
     * historical identity projection is available from an explicitly configured registry.
     */
    public HistoricalMatchH2hOpeningOddsArchiveAdapter.AdaptationResult adaptHistoricalOpenings(
            HistoricalMatchIdentityProjection.Result projection) throws IOException {
        if (historicalOpeningAdapter == null) {
            throw new IllegalStateException("OddsHarvester archive directory is not configured");
        }
        if (!Files.isDirectory(archiveDirectory) || !Files.isReadable(archiveDirectory)) {
            throw new IOException("Configured OddsHarvester archive directory is unavailable");
        }
        return historicalOpeningAdapter.adapt(projection);
    }

    private int countBatches() throws IOException {
        // Query observations are rebuilt from all batches; this count is kept separate
        // from quote count and is obtained through the archive's deterministic reader.
        return new EuropeanOddsBatchArchive(
                new ObjectMapper().findAndRegisterModules(), archiveDirectory).readAll().size();
    }

    private static Report unavailable(String status, String directoryStatus, String detail) {
        return new Report(status, directoryStatus, 0, 0, 0, 0,
                "NOT_EVALUATED", "NO_VERIFIED_TEAM_IDENTITY_REGISTRY_RUNTIME_SOURCE",
                false, detail);
    }
}
