package com.eason.worldcup.integration.oddsharvester;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Read-only, diagnostic row-scope audit for the retained 2425-B1 artifact.
 * Calendar buckets are provisional classifiers, not approved season boundaries.
 */
class FootballDataUk2425B1RowScopeDiagnosticTest {
    private static final Path PACKAGE = Path.of("evidence/football-data-uk/artifact-provenance/2026-12-27");
    private static final String EXPECTED_SHA256 = "fcc3ec3a7bdd57ec42df76bb03aa1858ee18be88886a379f42b4c7b2e7f5d0eb";
    private static final LocalDate REGULAR_END = LocalDate.of(2025, 3, 16);
    private static final LocalDate PLAYOFF_START = LocalDate.of(2025, 3, 28);

    @Test
    void reportsEveryB1RowAndProvisionalCalendarBucket() throws Exception {
        JsonNode manifest = new ObjectMapper().readTree(Files.readAllBytes(
                PACKAGE.resolve("registration/manifest.registration.json")));
        JsonNode record = null;
        for (JsonNode candidate : manifest.path("records")) {
            if ("2425-B1".equals(candidate.path("id").asText())) {
                record = candidate;
                break;
            }
        }
        assertNotNull(record, "2425-B1 must exist in the retained evidence manifest");
        assertEquals(EXPECTED_SHA256, record.path("artifactSha256").asText());

        byte[] bytes;
        try (ZipFile zip = new ZipFile(PACKAGE.resolve("source-archive/fduk-audit-20261227.zip").toFile())) {
            var entry = zip.getEntry(record.path("rawZipEntry").asText());
            assertNotNull(entry, "retained B1 CSV entry must exist");
            try (InputStream input = zip.getInputStream(entry)) {
                bytes = input.readAllBytes();
            }
        }
        assertEquals(record.path("rawBytes").asInt(), bytes.length);
        assertEquals(EXPECTED_SHA256, sha256(bytes));

        String csv = new String(bytes, StandardCharsets.UTF_8);
        if (csv.startsWith("\uFEFF")) csv = csv.substring(1);
        List<CsvRecord> rows = parseRecords(csv);
        assertFalse(rows.isEmpty());
        List<String> header = rows.get(0).fields();
        Map<String, Integer> columns = new HashMap<>();
        for (int i = 0; i < header.size(); i++) columns.put(header.get(i).trim(), i);
        int dateCol = requiredColumn(columns, "Date");
        int homeCol = requiredColumn(columns, "HomeTeam");
        int awayCol = requiredColumn(columns, "AwayTeam");
        int homeGoalsCol = requiredColumn(columns, "FTHG");
        int awayGoalsCol = requiredColumn(columns, "FTAG");

        int regular = 0, gap = 0, playoffWindow = 0;
        int complete = 0, bothBlank = 0, oneBlank = 0;
        int duplicateKeys = 0;
        Set<String> fixtureKeys = new HashSet<>();
        LocalDate min = null, max = null;
        List<String> rowHashes = new ArrayList<>();

        for (int i = 1; i < rows.size(); i++) {
            CsvRecord row = rows.get(i);
            if (row.fields().size() == 1 && row.fields().get(0).isBlank()) continue;
            assertTrue(row.fields().size() >= header.size(),
                    "2425-B1 row has fewer fields than header at CSV record " + (i + 1));
            LocalDate date = parseDate(field(row, dateCol));
            min = min == null || date.isBefore(min) ? date : min;
            max = max == null || date.isAfter(max) ? date : max;
            String home = field(row, homeCol);
            String away = field(row, awayCol);
            String hg = field(row, homeGoalsCol);
            String ag = field(row, awayGoalsCol);
            String key = date + "|" + home + "|" + away;
            if (!fixtureKeys.add(key)) duplicateKeys++;
            String rowHash = sha256(row.raw().getBytes(StandardCharsets.UTF_8));
            rowHashes.add(rowHash);

            String bucket;
            if (!date.isAfter(REGULAR_END)) {
                regular++;
                bucket = "REGULAR_CALENDAR_WINDOW";
            } else if (date.isBefore(PLAYOFF_START)) {
                gap++;
                bucket = "BETWEEN_REGULAR_AND_PLAYOFF_WINDOWS";
            } else {
                playoffWindow++;
                bucket = "PLAYOFF_CALENDAR_WINDOW";
            }
            if (hg.isBlank() && ag.isBlank()) bothBlank++;
            else if (hg.isBlank() || ag.isBlank()) oneBlank++;
            else complete++;

            System.out.printf("B1_ROW csvRecord=%d date=%s bucket=%s home=%s away=%s FTHG=%s FTAG=%s rawRecordSha256=%s%n",
                    i + 1, date, bucket, home, away, hg, ag, rowHash);
        }

        System.out.printf("B1_ROW_SCOPE_SUMMARY rawCsvRecords=%d dataRows=%d completeScoreRows=%d bothScoresBlank=%d oneScoreBlank=%d regularCalendarWindowRows=%d interWindowRows=%d playoffCalendarWindowRows=%d duplicateDateHomeAwayKeys=%d minDate=%s maxDate=%s manifestAuditRows=%d artifactSha256=%s authority=NON_AUTHORITATIVE_DIAGNOSTIC_ONLY%n",
                rows.size(), rows.size() - 1, complete, bothBlank, oneBlank,
                regular, gap, playoffWindow, duplicateKeys, min, max,
                record.path("auditRows").asInt(), EXPECTED_SHA256);

        assertEquals(record.path("auditRows").asInt(), rows.size() - 1,
                "2425-B1 manifest audit row count must match the retained CSV");
        assertEquals(312, complete + bothBlank + oneBlank,
                "2425-B1 row count changed; refresh evidence before interpreting this diagnostic");
        assertEquals(0, duplicateKeys,
                "2425-B1 duplicate date/home/away fixture keys require explicit investigation");
        assertEquals(0, oneBlank,
                "partial score rows require explicit investigation");
    }

    private static LocalDate parseDate(String value) {
        for (DateTimeFormatter formatter : List.of(
                DateTimeFormatter.ofPattern("dd/MM/yy", Locale.ROOT),
                DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ROOT))) {
            try { return LocalDate.parse(value, formatter); }
            catch (RuntimeException ignored) { }
        }
        throw new IllegalArgumentException("Unsupported 2425-B1 date: " + value);
    }

    private static int requiredColumn(Map<String, Integer> columns, String name) {
        Integer index = columns.get(name);
        assertNotNull(index, "required CSV column missing: " + name);
        return index;
    }

    private static String field(CsvRecord record, int index) {
        return index < record.fields().size() ? record.fields().get(index) : "";
    }

    private static List<CsvRecord> parseRecords(String csv) {
        List<CsvRecord> records = new ArrayList<>();
        List<String> fields = new ArrayList<>();
        StringBuilder value = new StringBuilder();
        boolean quoted = false;
        int recordStart = 0;
        for (int i = 0; i < csv.length(); i++) {
            char ch = csv.charAt(i);
            if (quoted) {
                if (ch == '"' && i + 1 < csv.length() && csv.charAt(i + 1) == '"') {
                    value.append('"'); i++;
                } else if (ch == '"') quoted = false;
                else value.append(ch);
            } else if (ch == '"' && value.length() == 0) quoted = true;
            else if (ch == ',') { fields.add(value.toString()); value.setLength(0); }
            else if (ch == '\n' || ch == '\r') {
                fields.add(value.toString()); value.setLength(0);
                int end = i;
                if (ch == '\r' && i + 1 < csv.length() && csv.charAt(i + 1) == '\n') i++;
                records.add(new CsvRecord(List.copyOf(fields), csv.substring(recordStart, end)));
                fields.clear(); recordStart = i + 1;
            } else value.append(ch);
        }
        if (recordStart < csv.length() || value.length() > 0 || !fields.isEmpty()) {
            fields.add(value.toString());
            records.add(new CsvRecord(List.copyOf(fields), csv.substring(recordStart)));
        }
        if (quoted) throw new IllegalArgumentException("unterminated quoted CSV field");
        return List.copyOf(records);
    }

    private static String sha256(byte[] bytes) throws Exception {
        return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private record CsvRecord(List<String> fields, String raw) { }
}
