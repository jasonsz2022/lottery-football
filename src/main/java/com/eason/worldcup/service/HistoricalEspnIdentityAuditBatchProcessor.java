package com.eason.worldcup.service;

import com.eason.worldcup.model.HistoricalMatch;
import com.eason.worldcup.util.CsvUtils;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Offline, read-only batch audit of already archived ESPN scoreboard JSON files.
 * The only output is a new JSON report; source archives and historical CSV are never modified.
 */
public final class HistoricalEspnIdentityAuditBatchProcessor {
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .findAndRegisterModules()
            .enable(SerializationFeature.INDENT_OUTPUT);

    private final HistoricalEspnIdentityEvidenceParser parser;
    private final HistoricalEspnHistoricalMatchAssociator associator;

    public HistoricalEspnIdentityAuditBatchProcessor() {
        this(new HistoricalEspnIdentityEvidenceParser(), new HistoricalEspnHistoricalMatchAssociator());
    }

    HistoricalEspnIdentityAuditBatchProcessor(
            HistoricalEspnIdentityEvidenceParser parser,
            HistoricalEspnHistoricalMatchAssociator associator) {
        this.parser = parser;
        this.associator = associator;
    }

    public AuditReport process(Path archiveDirectory, Path historicalCsv, Path reportPath) throws IOException {
        Path archive = requireDirectory(archiveDirectory, "archiveDirectory");
        Path csv = requireRegularFile(historicalCsv, "historicalCsv");
        Path archiveReal = archive.toRealPath();
        Path csvReal = csv.toRealPath();
        Path report = reportPath.toAbsolutePath().normalize();
        Path parent = report.getParent();
        if (parent == null) {
            throw new IOException("reportPath must have a parent directory");
        }
        // Check the prospective location before creating missing parent directories. A symlink
        // ancestor may resolve into the archive even when the final parent does not yet exist.
        Path existingAncestor = parent;
        while (existingAncestor != null && !Files.exists(existingAncestor)) {
            existingAncestor = existingAncestor.getParent();
        }
        if (existingAncestor == null) {
            throw new IOException("reportPath has no existing ancestor directory");
        }
        Path prospectiveParent = existingAncestor.toRealPath()
                .resolve(existingAncestor.relativize(parent)).normalize();
        Path prospectiveReport = prospectiveParent.resolve(report.getFileName()).normalize();
        if (isProtectedReportLocation(prospectiveReport, archiveReal, csvReal)) {
            throw new IOException("reportPath must not overwrite the historical CSV or reside inside the source archive directory (including symbolic-link aliases)");
        }

        Files.createDirectories(parent);
        Path parentReal = parent.toRealPath();
        Path reportReal = parentReal.resolve(report.getFileName()).normalize();
        // Recheck after directory creation to catch path changes and existing symlink components.
        if (isProtectedReportLocation(reportReal, archiveReal, csvReal)) {
            throw new IOException("reportPath must not overwrite the historical CSV or reside inside the source archive directory (including symbolic-link aliases)");
        }
        if (Files.exists(report, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("reportPath already exists; refusing to overwrite: " + report);
        }

        CsvRows csvRows = readHistoricalCsv(csv);
        List<Path> jsonFiles = listJsonFiles(archive);
        List<ParsedFile> parsedFiles = new ArrayList<>();
        List<AuditEntry> entries = new ArrayList<>();

        for (Path file : jsonFiles) {
            String relativeName = archive.relativize(file).toString().replace('\\', '/');
            try {
                byte[] bytes = Files.readAllBytes(file);
                String raw = decodeUtf8(bytes);
                List<HistoricalEspnIdentityEvidenceParser.Evidence> evidence = parser.parse(raw);
                parsedFiles.add(new ParsedFile(relativeName, evidence));
            } catch (Exception ex) {
                entries.add(new AuditEntry(relativeName, "", "", "", "", "", "",
                        "FILE_REJECTED", safeReason(ex)));
            }
        }

        Map<String, Integer> occurrences = new HashMap<>();
        for (ParsedFile file : parsedFiles) {
            for (var evidence : file.evidence()) {
                occurrences.merge(evidence.eventId(), 1, Integer::sum);
            }
        }
        Set<String> duplicateArchiveIds = new HashSet<>();
        occurrences.forEach((id, count) -> {
            if (count > 1) duplicateArchiveIds.add(id);
        });

        List<LocatedEvidence> uniqueEvidence = new ArrayList<>();
        for (ParsedFile file : parsedFiles) {
            for (var evidence : file.evidence()) {
                if (duplicateArchiveIds.contains(evidence.eventId())) {
                    entries.add(new AuditEntry(file.fileName(), evidence.eventId(),
                            evidence.eventDate().toString(), evidence.homeTeamProviderId(),
                            evidence.awayTeamProviderId(), evidence.payloadSha256(), "",
                            "DUPLICATE_ARCHIVE_EVENT_ID", "Event ID occurs in more than one archived JSON file"));
                } else {
                    uniqueEvidence.add(new LocatedEvidence(file.fileName(), evidence));
                }
            }
        }

        List<HistoricalEspnIdentityEvidenceParser.Evidence> evidenceOnly =
                uniqueEvidence.stream().map(LocatedEvidence::evidence).toList();
        List<HistoricalEspnHistoricalMatchAssociator.Association> associations =
                associator.associate(evidenceOnly, csvRows.matches());
        for (int i = 0; i < associations.size(); i++) {
            var association = associations.get(i);
            var located = uniqueEvidence.get(i);
            HistoricalMatch matched = association.historicalMatch();
            String sourceId = matched != null ? matched.getSourceMatchId()
                    : association.status() == HistoricalEspnHistoricalMatchAssociator.Status.NO_EXACT_SOURCE_ID
                    ? "" : "ESPN-" + located.evidence().eventId();
            String reason = switch (association.status()) {
                case MATCHED -> "EXACT_SOURCE_ID_AND_DATE";
                case NO_EXACT_SOURCE_ID -> "NO_EXACT_ESPN_SOURCE_MATCH_ID";
                case AMBIGUOUS_SOURCE_ID -> "MULTIPLE_HISTORICAL_ROWS_SHARE_SOURCE_ID";
                case DATE_MISMATCH -> "HISTORICAL_DATE_DOES_NOT_MATCH_ESPN_EVENT_DATE";
            };
            entries.add(new AuditEntry(located.fileName(), located.evidence().eventId(),
                    located.evidence().eventDate().toString(),
                    located.evidence().homeTeamProviderId(), located.evidence().awayTeamProviderId(),
                    located.evidence().payloadSha256(), sourceId, association.status().name(), reason));
        }

        entries.sort(Comparator.comparing(AuditEntry::sourceFile)
                .thenComparing(AuditEntry::eventId)
                .thenComparing(AuditEntry::status));
        long matched = entries.stream().filter(e -> "MATCHED".equals(e.status())).count();
        long fileRejected = entries.stream().filter(e -> "FILE_REJECTED".equals(e.status())).count();
        long duplicate = entries.stream().filter(e -> "DUPLICATE_ARCHIVE_EVENT_ID".equals(e.status())).count();
        long noMatch = entries.stream().filter(e -> "NO_EXACT_SOURCE_ID".equals(e.status())).count();
        long ambiguous = entries.stream().filter(e -> "AMBIGUOUS_SOURCE_ID".equals(e.status())).count();
        long dateMismatch = entries.stream().filter(e -> "DATE_MISMATCH".equals(e.status())).count();

        AuditReport result = new AuditReport(1, Instant.now(), jsonFiles.size(), csvRows.espnRows(),
                matched, noMatch, ambiguous, dateMismatch, duplicate, fileRejected, List.copyOf(entries));
        // CREATE_NEW prevents accidental replacement if another process races this check.
        try (var output = Files.newOutputStream(report, java.nio.file.StandardOpenOption.CREATE_NEW,
                java.nio.file.StandardOpenOption.WRITE)) {
            MAPPER.writeValue(output, result);
        }
        return result;
    }

    private boolean isProtectedReportLocation(Path reportReal, Path archiveReal, Path csvReal) {
        return reportReal.equals(csvReal) || reportReal.startsWith(archiveReal);
    }

    private CsvRows readHistoricalCsv(Path csv) throws IOException {
        List<HistoricalMatch> matches = new ArrayList<>();
        int espnRows = 0;
        try (BufferedReader reader = Files.newBufferedReader(csv, StandardCharsets.UTF_8)) {
            String line;
            boolean first = true;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank() || line.startsWith("#")) continue;
                if (first) {
                    first = false;
                    continue;
                }
                List<String> row = CsvUtils.parseLine(line);
                String sourceId = CsvUtils.get(row, 0);
                if (!sourceId.startsWith("ESPN-")) continue;
                espnRows++;
                HistoricalMatch match = new HistoricalMatch();
                match.setSourceMatchId(sourceId);
                try {
                    match.setMatchDate(LocalDate.parse(CsvUtils.get(row, 1)));
                } catch (RuntimeException ignored) {
                    // A row with an invalid/missing date remains a candidate and fails closed as DATE_MISMATCH.
                }
                matches.add(match);
            }
        }
        return new CsvRows(List.copyOf(matches), espnRows);
    }

    private List<Path> listJsonFiles(Path directory) throws IOException {
        List<Path> files = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(directory, "*.json")) {
            for (Path file : stream) {
                if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) files.add(file);
            }
        }
        files.sort(Comparator.comparing(path -> path.getFileName().toString()));
        return List.copyOf(files);
    }

    private Path requireDirectory(Path path, String label) throws IOException {
        if (path == null || !Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException(label + " must be an existing directory");
        }
        return path.toAbsolutePath().normalize();
    }

    private Path requireRegularFile(Path path, String label) throws IOException {
        if (path == null || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException(label + " must be an existing regular file");
        }
        return path.toAbsolutePath().normalize();
    }

    private String decodeUtf8(byte[] bytes) throws CharacterCodingException {
        return StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString();
    }

    private String safeReason(Exception ex) {
        String message = ex.getMessage();
        return ex.getClass().getSimpleName() + (message == null || message.isBlank() ? "" : ": " + message);
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            System.err.println("Usage: HistoricalEspnIdentityAuditBatchProcessor <archive-json-dir> <historical_matches.csv> <new-report.json>");
            System.exit(2);
        }
        AuditReport report = new HistoricalEspnIdentityAuditBatchProcessor().process(
                Path.of(args[0]), Path.of(args[1]), Path.of(args[2]));
        System.out.printf("files=%d matched=%d noMatch=%d ambiguous=%d dateMismatch=%d duplicate=%d rejectedFiles=%d report=%s%n",
                report.sourceFileCount(), report.matchedCount(), report.noMatchCount(), report.ambiguousCount(),
                report.dateMismatchCount(), report.duplicateArchiveEventCount(), report.rejectedFileCount(),
                Path.of(args[2]).toAbsolutePath().normalize());
    }

    public record AuditEntry(
            String sourceFile,
            String eventId,
            String eventDate,
            String homeTeamProviderId,
            String awayTeamProviderId,
            String payloadSha256,
            String historicalSourceMatchId,
            String status,
            String reason) {}

    public record AuditReport(
            int schemaVersion,
            Instant generatedAt,
            int sourceFileCount,
            int historicalEspnCsvRowCount,
            long matchedCount,
            long noMatchCount,
            long ambiguousCount,
            long dateMismatchCount,
            long duplicateArchiveEventCount,
            long rejectedFileCount,
            List<AuditEntry> entries) {}

    private record CsvRows(List<HistoricalMatch> matches, int espnRows) {}
    private record ParsedFile(String fileName, List<HistoricalEspnIdentityEvidenceParser.Evidence> evidence) {}
    private record LocatedEvidence(String fileName, HistoricalEspnIdentityEvidenceParser.Evidence evidence) {}
}
