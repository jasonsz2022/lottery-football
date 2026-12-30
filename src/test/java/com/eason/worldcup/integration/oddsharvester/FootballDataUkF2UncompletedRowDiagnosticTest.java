package com.eason.worldcup.integration.oddsharvester;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Diagnostic-only inspection of the exact reviewer-retained 2526-F2 CSV.
 * It does not approve a season boundary, expected row count, or production inventory.
 */
class FootballDataUkF2UncompletedRowDiagnosticTest {
    private static final Path PACKAGE = Path.of("evidence/football-data-uk/artifact-provenance/2026-12-27");
    private static final String EXPECTED_SHA256 = "dcedf4dd66f3e0ac8efb8ccd2e5489882068e5630c041702b15c1d0fe70c6017";

    @Test
    void reportsExactRowsWithoutCompletedScores() throws Exception {
        JsonNode manifest = new ObjectMapper().readTree(Files.readAllBytes(
                PACKAGE.resolve("registration/manifest.registration.json")));
        JsonNode record = null;
        for (JsonNode candidate : manifest.path("records")) {
            if ("2526-F2".equals(candidate.path("id").asText())) {
                record = candidate;
                break;
            }
        }
        assertNotNull(record, "2526-F2 must exist in the retained evidence manifest");
        assertEquals(EXPECTED_SHA256, record.path("artifactSha256").asText());
        byte[] bytes;
        try (ZipFile zip = new ZipFile(PACKAGE.resolve("source-archive/fduk-audit-20261227.zip").toFile())) {
            var entry = zip.getEntry(record.path("rawZipEntry").asText());
            assertNotNull(entry, "retained F2 CSV entry must exist");
            try (InputStream input = zip.getInputStream(entry)) {
                bytes = input.readAllBytes();
            }
        }
        assertEquals(record.path("rawBytes").asInt(), bytes.length);
        assertEquals(EXPECTED_SHA256, sha256(bytes));

        String csv = new String(bytes, StandardCharsets.UTF_8);
        if (csv.startsWith("\uFEFF")) csv = csv.substring(1);
        List<CsvRecord> rows = parseRecords(csv);
        assertFalse(rows.isEmpty(), "CSV header is required");
        Map<String, Integer> columns = new HashMap<>();
        List<String> header = rows.get(0).fields();
        for (int i = 0; i < header.size(); i++) columns.put(header.get(i).trim(), i);
        int date = requiredColumn(columns, "Date");
        int home = requiredColumn(columns, "HomeTeam");
        int away = requiredColumn(columns, "AwayTeam");
        int homeGoals = requiredColumn(columns, "FTHG");
        int awayGoals = requiredColumn(columns, "FTAG");

        int bothBlank = 0;
        int oneBlank = 0;
        int complete = 0;
        for (int i = 1; i < rows.size(); i++) {
            CsvRecord row = rows.get(i);
            if (row.fields().size() == 1 && row.fields().get(0).isBlank()) continue;
            assertTrue(row.fields().size() >= header.size(),
                    "F2 row has fewer fields than header at CSV record " + (i + 1));
            String hg = field(row, homeGoals);
            String ag = field(row, awayGoals);
            if (hg.isBlank() && ag.isBlank()) {
                bothBlank++;
                System.out.printf("F2_UNCOMPLETED_ROW csvRecord=%d date=%s home=%s away=%s FTHG=<blank> FTAG=<blank> rawRecordSha256=%s raw=%s%n",
                        i + 1, field(row, date), field(row, home), field(row, away), sha256(row.raw().getBytes(StandardCharsets.UTF_8)), row.raw());
            } else if (hg.isBlank() || ag.isBlank()) {
                oneBlank++;
                System.out.printf("F2_PARTIAL_SCORE_ROW csvRecord=%d date=%s home=%s away=%s FTHG=%s FTAG=%s raw=%s%n",
                        i + 1, field(row, date), field(row, home), field(row, away), hg, ag, row.raw());
            } else {
                complete++;
            }
        }
        System.out.printf("F2_ROW_DIAGNOSTIC rawCsvRecords=%d dataRecords=%d completedScoreRows=%d bothScoresBlank=%d oneScoreBlank=%d manifestAuditRows=%d authority=NON_AUTHORITATIVE_DIAGNOSTIC_ONLY%n",
                rows.size(), rows.size() - 1, complete, bothBlank, oneBlank,
                record.path("auditRows").asInt());
        assertTrue(complete > 0, "diagnostic must inspect completed F2 rows");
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
                    value.append('"');
                    i++;
                } else if (ch == '"') {
                    quoted = false;
                } else {
                    value.append(ch);
                }
            } else if (ch == '"' && value.length() == 0) {
                quoted = true;
            } else if (ch == ',') {
                fields.add(value.toString());
                value.setLength(0);
            } else if (ch == '\n' || ch == '\r') {
                fields.add(value.toString());
                value.setLength(0);
                int recordEnd = i;
                if (ch == '\r' && i + 1 < csv.length() && csv.charAt(i + 1) == '\n') i++;
                records.add(new CsvRecord(List.copyOf(fields), csv.substring(recordStart, recordEnd)));
                fields.clear();
                recordStart = i + 1;
            } else {
                value.append(ch);
            }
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
