package com.eason.worldcup.integration.teamidentity;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Explicit-input, offline, read-only inventory for legacy team-name mappings.
 * This tool never creates registry identities or verification assertions.
 */
public final class TeamIdentityCsvInventory {
    private static final List<String> REQUIRED_HEADER = List.of(
            "competition", "standard_team_name", "alias_team_name",
            "alias_type", "source", "last_seen_date");
    private static final Set<String> KNOWN_SOURCES = Set.of(
            "HISTORICAL_MATCHES", "HISTORICAL_ODDS", "INFERRED_DUPLICATE",
            "MANUAL", "VERIFIED_ALIAS", "VERIFIED_SPORTTERY");
    private static final Set<String> KNOWN_ALIAS_TYPES =
            Set.of("STANDARD", "EN", "ZH", "ABBREVIATION");
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(SerializationFeature.INDENT_OUTPUT);

    private TeamIdentityCsvInventory() {}

    public static void main(String[] args) {
        try {
            Map<String, String> options = parseArgs(args);
            Path input = Path.of(required(options, "--input"));
            Path report = Path.of(required(options, "--report"));
            Map<String, Object> result = inventory(input, report);
            System.out.println(JSON.writeValueAsString(result));
        } catch (Exception e) {
            System.err.println("TEAM_IDENTITY_INVENTORY_FAILED: " + e.getMessage());
            System.exit(2);
        }
    }

    public static Map<String, Object> inventory(Path inputPath, Path reportPath) throws IOException {
        Objects.requireNonNull(inputPath, "inputPath");
        Objects.requireNonNull(reportPath, "reportPath");
        Path input = inputPath.toRealPath();
        if (!Files.isRegularFile(input) || !Files.isReadable(input)) {
            throw new IOException("input must be a readable regular file");
        }
        Path reportFile = resolveNewReportPath(reportPath, input);
        byte[] sourceBytes = Files.readAllBytes(input);
        String sourceText = decodeUtf8(sourceBytes);
        List<CsvRecord> records = parseCsv(sourceText);
        if (records.isEmpty()) throw new IOException("CSV is empty");
        List<String> header = records.get(0).fields();
        if (!header.isEmpty() && header.get(0).startsWith("\uFEFF")) {
            List<String> copy = new ArrayList<>(header);
            copy.set(0, copy.get(0).substring(1));
            header = List.copyOf(copy);
        }
        if (!header.equals(REQUIRED_HEADER)) {
            throw new IOException("unexpected CSV header; expected " + REQUIRED_HEADER);
        }

        List<Map<String, Object>> rowFindings = new ArrayList<>();
        List<Row> rows = new ArrayList<>();
        for (int i = 1; i < records.size(); i++) {
            CsvRecord record = records.get(i);
            if (record.fields().size() != REQUIRED_HEADER.size()) {
                throw new IOException("row " + record.rowNumber() + " has " +
                        record.fields().size() + " fields; expected " + REQUIRED_HEADER.size());
            }
            List<String> f = record.fields();
            Row row = new Row(record.rowNumber(), f, sha256(record.raw().getBytes(StandardCharsets.UTF_8)));
            rows.add(row);
            Map<String, Object> finding = new LinkedHashMap<>();
            finding.put("rowNumber", row.rowNumber());
            finding.put("rowFingerprint", row.fingerprint());
            finding.put("original", originalFields(f));
            finding.put("importDisposition", "UNVERIFIED_CANDIDATE");
            finding.put("normalizedComparisonKeys", Map.of(
                    "competition", normalize(f.get(0)),
                    "standardTeamName", normalize(f.get(1)),
                    "aliasTeamName", normalize(f.get(2))));
            finding.put("flags", rowFlags(f));
            rowFindings.add(finding);
        }

        List<Map<String, Object>> diagnostics = buildDiagnostics(rows);
        Map<String, Object> reportDocument = new LinkedHashMap<>();
        reportDocument.put("schemaVersion", 1);
        reportDocument.put("toolVersion", "1.0.0");
        reportDocument.put("inputPathLabel", inputPath.toString());
        reportDocument.put("inputSha256", sha256(sourceBytes));
        reportDocument.put("inputByteCount", sourceBytes.length);
        reportDocument.put("rowCount", rows.size());
        reportDocument.put("verificationPerformed", false);
        reportDocument.put("registryRecordsCreated", 0);
        reportDocument.put("diagnostics", diagnostics);
        reportDocument.put("rows", rowFindings);

        byte[] reportBytes = JSON.writeValueAsBytes(reportDocument);
        // CREATE_NEW is intentional: an existing report is never overwritten.
        Files.write(reportFile, reportBytes, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        return reportDocument;
    }

    private static Path resolveNewReportPath(Path requested, Path input) throws IOException {
        Path absolute = requested.toAbsolutePath().normalize();
        Path parent = absolute.getParent();
        if (parent == null || !Files.isDirectory(parent)) {
            throw new IOException("report parent directory must already exist");
        }
        Path realParent = parent.toRealPath();
        Path resolved = realParent.resolve(absolute.getFileName()).normalize();
        if (resolved.equals(input) || resolved.toString().equals(input.toString())) {
            throw new IOException("report path aliases input path");
        }
        if (Files.exists(resolved, LinkOption.NOFOLLOW_LINKS)) {
            if (Files.isSymbolicLink(resolved) || Files.isSameFile(resolved, input)) {
                throw new IOException("report path aliases input path");
            }
            throw new IOException("report already exists; refusing to overwrite");
        }
        return resolved;
    }

    private static String decodeUtf8(byte[] bytes) throws IOException {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(bytes)).toString();
        } catch (java.nio.charset.CharacterCodingException e) {
            throw new IOException("input is not valid UTF-8", e);
        }
    }

    private static List<CsvRecord> parseCsv(String text) throws IOException {
        List<CsvRecord> records = new ArrayList<>();
        List<String> fields = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        StringBuilder raw = new StringBuilder();
        boolean quoted = false;
        boolean afterQuote = false;
        boolean atFieldStart = true;
        int rowNumber = 1;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            raw.append(c);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        raw.append(text.charAt(++i));
                        field.append('"');
                    } else {
                        quoted = false;
                        afterQuote = true;
                    }
                } else {
                    field.append(c);
                }
                continue;
            }
            if (afterQuote && c != ',' && c != '\r' && c != '\n') {
                throw new IOException("unexpected character after closing quote at record " + rowNumber);
            }
            if (c == '"' && atFieldStart) {
                quoted = true;
                atFieldStart = false;
            } else if (c == ',' ) {
                fields.add(field.toString());
                field.setLength(0);
                atFieldStart = true;
                afterQuote = false;
            } else if (c == '\n' || c == '\r') {
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                    raw.append(text.charAt(++i));
                }
                fields.add(field.toString());
                if (!(fields.size() == 1 && fields.get(0).isEmpty() && raw.toString().isEmpty())) {
                    records.add(new CsvRecord(rowNumber, List.copyOf(fields), raw.toString()));
                }
                rowNumber++;
                fields.clear();
                field.setLength(0);
                raw.setLength(0);
                atFieldStart = true;
                afterQuote = false;
            } else {
                if (c == '"') throw new IOException("quote inside unquoted field at record " + rowNumber);
                field.append(c);
                atFieldStart = false;
            }
        }
        if (quoted) throw new IOException("unterminated quoted field at record " + rowNumber);
        if (raw.length() > 0 || field.length() > 0 || !fields.isEmpty()) {
            fields.add(field.toString());
            records.add(new CsvRecord(rowNumber, List.copyOf(fields), raw.toString()));
        }
        // A UTF-8 BOM is part of the first raw record but not its first logical header value.
        return records;
    }

    private static List<Map<String, Object>> buildDiagnostics(List<Row> rows) {
        List<Map<String, Object>> result = new ArrayList<>();
        addGroups(result, "EXACT_DUPLICATE_RECORD", rows,
                r -> String.join("\u001f", r.fields()));
        addGroups(result, "SAME_COMPETITION_ALIAS_MULTIPLE_STANDARD_NAMES", rows,
                r -> normalize(r.fields().get(0)) + "\u001f" + normalize(r.fields().get(2)),
                r -> normalize(r.fields().get(1)));
        addGroups(result, "ALIAS_MULTIPLE_STANDARD_NAMES_ACROSS_COMPETITIONS", rows,
                r -> normalize(r.fields().get(2)), r -> normalize(r.fields().get(1)));
        addGroups(result, "ALIAS_MULTIPLE_COMPETITION_SCOPES", rows,
                r -> normalize(r.fields().get(2)), r -> normalize(r.fields().get(0)));
        for (Row row : rows) {
            List<String> f = row.fields();
            if (f.get(4).toUpperCase(Locale.ROOT).contains("VERIFIED")) {
                result.add(diagnostic("LEGACY_VERIFIED_LABEL_WITHOUT_EVIDENCE", List.of(row),
                        "Legacy source label is not verification evidence."));
            }
            if ("INFERRED_DUPLICATE".equalsIgnoreCase(f.get(4))) {
                result.add(diagnostic("INFERRED_DUPLICATE_CANDIDATE", List.of(row),
                        "Inferred duplicate requires independent review."));
            }
            if (f.get(5).isBlank()) {
                result.add(diagnostic("BLANK_LAST_SEEN_DATE", List.of(row), "last_seen_date is blank."));
            } else {
                try { LocalDate.parse(f.get(5)); }
                catch (DateTimeParseException e) {
                    result.add(diagnostic("INVALID_LAST_SEEN_DATE", List.of(row), "last_seen_date is not ISO yyyy-MM-dd."));
                }
            }
            if (f.stream().anyMatch(String::isBlank)) {
                result.add(diagnostic("BLANK_FIELD", List.of(row), "One or more CSV fields are blank."));
            }
            if (!KNOWN_SOURCES.contains(f.get(4))) {
                result.add(diagnostic("UNKNOWN_SOURCE_VALUE", List.of(row), "Unrecognized source value."));
            }
            if (!KNOWN_ALIAS_TYPES.contains(f.get(3))) {
                result.add(diagnostic("UNKNOWN_ALIAS_TYPE", List.of(row), "Unrecognized alias_type value."));
            }
            if ("*".equals(f.get(0))) {
                result.add(diagnostic("WILDCARD_COMPETITION_SCOPE", List.of(row),
                        "Wildcard scope is not proof of global uniqueness."));
            }
        }
        result.sort(Comparator.comparing((Map<String, Object> d) -> (String) d.get("code"))
                .thenComparing(d -> ((List<Integer>) d.get("rowNumbers")).get(0)));
        return result;
    }

    private static void addGroups(List<Map<String, Object>> out, String code, List<Row> rows,
                                  java.util.function.Function<Row, String> key) {
        addGroups(out, code, rows, key, r -> "");
    }

    private static void addGroups(List<Map<String, Object>> out, String code, List<Row> rows,
                                  java.util.function.Function<Row, String> key,
                                  java.util.function.Function<Row, String> value) {
        Map<String, List<Row>> groups = rows.stream().collect(Collectors.groupingBy(
                key, TreeMap::new, Collectors.toList()));
        for (List<Row> group : groups.values()) {
            if (group.size() < 2) continue;
            long distinct = group.stream().map(value).distinct().count();
            if (distinct < 2 && !code.equals("EXACT_DUPLICATE_RECORD")) continue;
            out.add(diagnostic(code, group, "Review group; no row was selected or resolved."));
        }
    }

    private static Map<String, Object> diagnostic(String code, List<Row> rows, String note) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("code", code);
        d.put("rowNumbers", rows.stream().map(Row::rowNumber).sorted().toList());
        d.put("rowFingerprints", rows.stream().map(Row::fingerprint).sorted().toList());
        d.put("note", note);
        return d;
    }

    private static Map<String, Object> originalFields(List<String> f) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (int i = 0; i < REQUIRED_HEADER.size(); i++) values.put(REQUIRED_HEADER.get(i), f.get(i));
        return values;
    }

    private static Map<String, Object> rowFlags(List<String> f) {
        Map<String, Object> flags = new LinkedHashMap<>();
        flags.put("wildcardCompetition", "*".equals(f.get(0)));
        flags.put("legacyVerifiedLabel", f.get(4).toUpperCase(Locale.ROOT).contains("VERIFIED"));
        flags.put("inferredDuplicate", "INFERRED_DUPLICATE".equalsIgnoreCase(f.get(4)));
        flags.put("blankField", f.stream().anyMatch(String::isBlank));
        flags.put("blankLastSeenDate", f.get(5).isBlank());
        flags.put("invalidLastSeenDate", !f.get(5).isBlank() && !isDate(f.get(5)));
        return flags;
    }

    private static boolean isDate(String value) {
        try { LocalDate.parse(value); return true; }
        catch (DateTimeParseException e) { return false; }
    }

    private static String normalize(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC).trim().toLowerCase(Locale.ROOT);
    }

    private static String sha256(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private static Map<String, String> parseArgs(String[] args) {
        if (args.length != 4) throw new IllegalArgumentException("usage: --input <csv> --report <new-json>");
        Map<String, String> result = new HashMap<>();
        for (int i = 0; i < args.length; i += 2) {
            if (!Set.of("--input", "--report").contains(args[i]) || result.put(args[i], args[i + 1]) != null)
                throw new IllegalArgumentException("invalid or duplicate option: " + args[i]);
        }
        return result;
    }

    private static String required(Map<String, String> options, String key) {
        String value = options.get(key);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("missing " + key);
        return value;
    }

    private record CsvRecord(int rowNumber, List<String> fields, String raw) {}
    private record Row(int rowNumber, List<String> fields, String fingerprint) {}
}
