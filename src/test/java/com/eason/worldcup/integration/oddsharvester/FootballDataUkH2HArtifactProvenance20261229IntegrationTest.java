package com.eason.worldcup.integration.oddsharvester;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Audits the 2026-12-29 evidence package offline. Broad date bounds are diagnostic
 * only and must never be copied into the signed production Inventory. This verifies
 * reviewer attestations and byte consistency; it does not establish publisher
 * authenticity, archive completeness, season boundaries, identity mappings,
 * Inventory approval, or production admission.
 */
class FootballDataUkH2HArtifactProvenance20261229IntegrationTest {
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final Path NEW_PACKAGE = Path.of("evidence/football-data-uk/artifact-provenance/2026-12-29");
    private static final Path PRIOR_PACKAGE = Path.of("evidence/football-data-uk/artifact-provenance/2026-12-27");
    private static final LocalDate DIAGNOSTIC_START = LocalDate.of(1900, 1, 1);
    private static final LocalDate DIAGNOSTIC_END = LocalDate.of(2100, 1, 1);
    private static final Set<String> UNCHANGED_2627_DIVISIONS = Set.of("D1", "D2", "F1", "F2", "G1", "I1", "N1", "SP1", "SP2", "T1");
    private static final String[] BOUND_FIELDS = {"sourceId", "sourceUrl", "seasonCode", "divisionCode", "sourceVersion", "capturedAt", "artifactSha256", "archiveReference", "signerId", "signatureBase64"};

    @Test
    void verifiesNewSignedArtifactsCrossArchiveIdentityAndAdapterParse() throws Exception {
        verifyPackageChecksums(NEW_PACKAGE);
        JsonNode manifest = MAPPER.readTree(Files.readAllBytes(NEW_PACKAGE.resolve("registration/manifest.registration.json")));
        assertEquals(1, manifest.path("manifestVersion").asInt());
        assertEquals("SIGNED_REVIEWER_ATTESTATIONS_READY_FOR_REGISTRATION", manifest.path("status").asText());
        assertEquals(12, manifest.path("recordCount").asInt());
        Map<String, JsonNode> attestations = readJsonLines(NEW_PACKAGE.resolve("registration/attestations.jsonl"));
        Map<String, JsonNode> signatures = readJsonLines(NEW_PACKAGE.resolve("registration/signatures.jsonl"));
        assertEquals(12, attestations.size());
        assertEquals(12, signatures.size());

        byte[] signerRegistryBytes;
        try (InputStream input = getClass().getResourceAsStream("/oddsharvester/football-data-uk-h2h-trusted-signers.json")) {
            assertNotNull(input, "application-pinned trusted signer registry is required");
            signerRegistryBytes = input.readAllBytes();
        }
        var signerLoader = TrustedH2HTestAccess.signerLoader(new ByteArrayInputStream(signerRegistryBytes), MAPPER);
        Map<String, JsonNode> priorRecords = readManifestRecords(PRIOR_PACKAGE.resolve("registration/manifest.registration.json"));
        Set<String> seen = new HashSet<>();
        FootballDataUkH2HArtifactAdapter adapter = new FootballDataUkH2HArtifactAdapter();
        int totalCompletedRows = 0;
        int parsedArtifactCount = 0;
        int quarantinedPriorArtifactCount = 0;
        Set<String> quarantinedPriorArtifacts = new HashSet<>();
        List<Map<String, Object>> rosterArtifacts = new ArrayList<>();
        List<Map<String, Object>> quarantinedDiagnostics = new ArrayList<>();

        try (ZipFile newArchive = new ZipFile(NEW_PACKAGE.resolve("source-archive/fduk-audit-20261229.zip").toFile());
             ZipFile priorArchive = new ZipFile(PRIOR_PACKAGE.resolve("source-archive/fduk-audit-20261227.zip").toFile())) {
            for (JsonNode record : manifest.path("records")) {
                String id = record.path("id").asText();
                assertTrue(seen.add(id), "duplicate manifest record: " + id);
                assertEquals(record.path("seasonCode").asText() + "-" + record.path("divisionCode").asText(), id);
                assertEquals("2627", record.path("seasonCode").asText());
                JsonNode attestationRecord = attestations.get(id);
                JsonNode detachedSignature = signatures.get(id);
                assertNotNull(attestationRecord, "missing attestation: " + id);
                assertNotNull(detachedSignature, "missing detached signature: " + id);
                for (String field : BOUND_FIELDS) assertEquals(record.path(field), attestationRecord.path(field), id + " attestation mismatch: " + field);
                assertEquals(record.path("payloadSha256"), detachedSignature.path("payloadSha256"));
                assertEquals(record.path("signatureBase64"), detachedSignature.path("signatureBase64"));

                String entryName = record.path("rawZipEntry").asText();
                assertEquals(record.path("divisionCode").asText() + ".csv", entryName);
                byte[] rawCsv = readZipEntry(newArchive, entryName, id);
                assertEquals(record.path("rawBytes").asLong(), rawCsv.length, id + " byte length");
                assertEquals(record.path("artifactSha256").asText(), sha256(rawCsv), id + " artifact hash");
                Path payloadPath = NEW_PACKAGE.resolve(record.path("payloadFile").asText()).normalize();
                assertTrue(payloadPath.startsWith(NEW_PACKAGE.normalize()), "payload path escapes package");
                byte[] payloadBytes = Files.readAllBytes(payloadPath);
                assertEquals(record.path("payloadBytes").asInt(), payloadBytes.length, id + " payload length");
                assertEquals(record.path("payloadSha256").asText(), sha256(payloadBytes), id + " payload hash");

                Instant capturedAt = Instant.parse(record.path("capturedAt").asText());
                var attestation = new FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation(
                        record.path("sourceId").asText(), record.path("sourceUrl").asText(),
                        record.path("seasonCode").asText(), record.path("divisionCode").asText(),
                        record.path("sourceVersion").asText(), capturedAt, record.path("artifactSha256").asText(),
                        record.path("archiveReference").asText(), record.path("signerId").asText(),
                        record.path("signatureBase64").asText());
                var verifier = signerLoader.verifierForAttestation(capturedAt, FootballDataUkH2HArtifactAdapter.SOURCE_ID)
                        .orElseThrow(() -> new AssertionError("no pinned ARTIFACT_PROVENANCE signer for " + id));
                var verified = verifier.verify(attestation, rawCsv);
                assertEquals(record.path("seasonCode").asText(), verified.seasonCode());
                assertEquals(record.path("artifactSha256").asText(), verified.artifactSha256());

                var descriptor = new FootballDataUkH2HArtifactAdapter.ArtifactDescriptor(
                        record.path("seasonCode").asText(), record.path("divisionCode").asText(),
                        record.path("sourceUrl").asText(), record.path("artifactSha256").asText(),
                        record.path("archiveReference").asText(), record.path("sourceVersion").asText());
                var parsed = adapter.parse(descriptor, rawCsv, DIAGNOSTIC_START, DIAGNOSTIC_END, DIAGNOSTIC_START, DIAGNOSTIC_END);
                String rowSetDigest = adapter.playedMatchSetSha256(descriptor, rawCsv, DIAGNOSTIC_START, DIAGNOSTIC_END);
                totalCompletedRows += parsed.size();
                parsedArtifactCount++;
                emitCandidateTeamRoster(descriptor, parsed);
                rosterArtifacts.add(rosterArtifact(descriptor, parsed, id));
                rosterArtifacts.add(rosterArtifact(descriptor, parsed, id));
                System.out.printf("H2H_EVIDENCE_DIAGNOSTIC season=%s division=%s completedRows=%d candidatePlayedMatchSetSha256=%s bounds=%s..%s (NON_AUTHORITATIVE)%n",
                        descriptor.seasonCode(), descriptor.divisionCode(), parsed.size(), rowSetDigest, DIAGNOSTIC_START, DIAGNOSTIC_END);
            }
        }
        assertEquals(12, seen.size());
        assertEquals(seen, attestations.keySet());
        assertEquals(seen, signatures.keySet());
        assertEquals(10, UNCHANGED_2627_DIVISIONS.stream().filter(d -> priorRecords.containsKey("2627-" + d)).count());

        try (ZipFile newArchive = new ZipFile(NEW_PACKAGE.resolve("source-archive/fduk-audit-20261229.zip").toFile());
             ZipFile priorArchive = new ZipFile(PRIOR_PACKAGE.resolve("source-archive/fduk-audit-20261227.zip").toFile())) {
            for (String division : UNCHANGED_2627_DIVISIONS) {
                String id = "2627-" + division;
                JsonNode prior = priorRecords.get(id);
                assertNotNull(prior, "prior signed evidence missing " + id);
                byte[] oldBytes = readZipEntry(priorArchive, prior.path("rawZipEntry").asText(), id);
                byte[] newBytes = readZipEntry(newArchive, division + ".csv", id);
                assertArrayEquals(oldBytes, newBytes, id + " declared unchanged but differs across archives");
                assertEquals(prior.path("artifactSha256").asText(), sha256(newBytes), id + " prior digest mismatch");
            }
        }
        // Parse the remaining 54 artifacts from the 2026-12-27 signed package.
        // The 12 changed 2627 files above are taken from the 2026-12-29 package;
        // the ten unchanged 2627 files were byte-compared against the newer archive.
        assertEquals(66, priorRecords.size(), "prior evidence package must enumerate all 66 source artifacts");
        try (ZipFile priorArchive = new ZipFile(
                PRIOR_PACKAGE.resolve("source-archive/fduk-audit-20261227.zip").toFile())) {
            for (Map.Entry<String, JsonNode> priorEntry : priorRecords.entrySet()) {
                if (seen.contains(priorEntry.getKey())) continue;
                JsonNode record = priorEntry.getValue();
                String id = priorEntry.getKey();
                byte[] rawCsv = readZipEntry(priorArchive, record.path("rawZipEntry").asText(), id);
                assertEquals(record.path("rawBytes").asLong(), rawCsv.length, id + " prior byte length");
                assertEquals(record.path("artifactSha256").asText(), sha256(rawCsv), id + " prior artifact hash");
                var descriptor = new FootballDataUkH2HArtifactAdapter.ArtifactDescriptor(
                        record.path("seasonCode").asText(), record.path("divisionCode").asText(),
                        record.path("sourceUrl").asText(), record.path("artifactSha256").asText(),
                        record.path("archiveReference").asText(), record.path("sourceVersion").asText());
                final java.util.List<FootballDataUkH2HArtifactAdapter.SourceMatch> parsed;
                try {
                    parsed = adapter.parse(descriptor, rawCsv,
                            DIAGNOSTIC_START, DIAGNOSTIC_END, DIAGNOSTIC_START, DIAGNOSTIC_END);
                } catch (RuntimeException ex) {
                    String diagnostic = diagnoseUnnamedHeaderValues(rawCsv);
                    System.err.printf("H2H_CSV_REJECTION_DIAGNOSTIC artifact=%s details=%s%n", id, diagnostic);
                    // This exact archived source snapshot has a trailing unnamed header
                    // column populated with 0.38 on row 416. Preserve the raw evidence,
                    // but quarantine it rather than weakening the production CSV parser.
                    if (!"2526-E3".equals(id)
                            || !"CSV_EMPTY_HEADER_COLUMN_NOT_EMPTY".equals(ex.getMessage())) {
                        throw new IllegalStateException("Prior evidence adapter parse rejected unexpected artifact " + id
                                + " (" + descriptor.seasonCode() + "/" + descriptor.divisionCode()
                                + "): " + diagnostic, ex);
                    }
                    assertTrue(diagnostic.contains("firstPopulatedUnnamedColumn row=416 column=133 value=0.38"),
                            "2526-E3 quarantine reason must remain byte-level reproducible: " + diagnostic);
                    assertTrue(quarantinedPriorArtifacts.add(id), "duplicate quarantined prior artifact: " + id);
                    quarantinedPriorArtifactCount++;
                    quarantinedDiagnostics.add(Map.of("manifestRecordId", id,
                            "seasonCode", descriptor.seasonCode(), "divisionCode", descriptor.divisionCode(),
                            "artifactSha256", record.path("artifactSha256").asText(),
                            "reason", "CSV_EMPTY_HEADER_COLUMN_NOT_EMPTY",
                            "reviewStatus", "QUARANTINED_REQUIRES_INDEPENDENT_REVIEW"));
                    System.err.printf("H2H_CSV_QUARANTINED artifact=%s reason=CSV_EMPTY_HEADER_COLUMN_NOT_EMPTY details=%s%n",
                            id, diagnostic);
                    continue;
                }
                String rowSetDigest = adapter.playedMatchSetSha256(
                        descriptor, rawCsv, DIAGNOSTIC_START, DIAGNOSTIC_END);
                totalCompletedRows += parsed.size();
                parsedArtifactCount++;
                emitCandidateTeamRoster(descriptor, parsed);
                System.out.printf(
                        "H2H_EVIDENCE_DIAGNOSTIC season=%s division=%s completedRows=%d candidatePlayedMatchSetSha256=%s bounds=%s..%s (NON_AUTHORITATIVE; prior signed snapshot)%n",
                        descriptor.seasonCode(), descriptor.divisionCode(), parsed.size(),
                        rowSetDigest, DIAGNOSTIC_START, DIAGNOSTIC_END);
            }
        }
        assertEquals(65, parsedArtifactCount, "all but the explicitly quarantined malformed source artifact must pass adapter parsing");
        assertEquals(1, quarantinedPriorArtifactCount, "exactly one known malformed prior source artifact must be quarantined");
        assertEquals(Set.of("2526-E3"), quarantinedPriorArtifacts,
                "no other source artifact may be silently excluded from adapter parsing");
        assertTrue(totalCompletedRows > 0);
        writeRosterDiagnostic(rosterArtifacts, quarantinedDiagnostics);
        System.out.printf("H2H_EVIDENCE_DIAGNOSTIC_SUMMARY parsedArtifacts=%d quarantinedArtifacts=%d changedArtifacts=%d unchangedCrossArchiveArtifacts=%d totalCompletedRows=%d%n",
                parsedArtifactCount, quarantinedPriorArtifactCount, seen.size(), UNCHANGED_2627_DIVISIONS.size(), totalCompletedRows);
    }

    private static Map<String, Object> rosterArtifact(
            FootballDataUkH2HArtifactAdapter.ArtifactDescriptor descriptor,
            List<FootballDataUkH2HArtifactAdapter.SourceMatch> matches,
            String manifestRecordId) {
        Set<String> names = new java.util.TreeSet<>();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (var match : matches) {
            names.add(match.homeTeamName());
            names.add(match.awayTeamName());
            rows.add(Map.of(
                    "rowNumber", match.rowNumber(),
                    "date", match.date().toString(),
                    "homeTeamName", match.homeTeamName(),
                    "awayTeamName", match.awayTeamName(),
                    "homeScore", match.homeScore(),
                    "awayScore", match.awayScore(),
                    "sourceFixtureId", match.sourceFixtureId(),
                    "rawRecordSha256", match.rawRecordSha256()));
        }
        Map<String, Object> artifact = new java.util.LinkedHashMap<>();
        artifact.put("manifestRecordId", manifestRecordId);
        artifact.put("sourceId", FootballDataUkH2HArtifactAdapter.SOURCE_ID);
        artifact.put("seasonCode", descriptor.seasonCode());
        artifact.put("divisionCode", descriptor.divisionCode());
        artifact.put("sourceUrl", descriptor.sourceUrl());
        artifact.put("sourceVersion", descriptor.sourceVersion());
        artifact.put("archiveReference", descriptor.archiveReference());
        artifact.put("artifactSha256", matches.isEmpty() ? descriptor.expectedSha256()
                : matches.get(0).artifactSha256());
        artifact.put("completedRows", matches.size());
        artifact.put("uniqueSourceTeamNames", names.size());
        artifact.put("sourceTeamNames", names);
        artifact.put("playedRows", rows);
        artifact.put("reviewStatus", "REQUIRES_INDEPENDENT_REVIEW");
        artifact.put("authority", "NON_AUTHORITATIVE_DIAGNOSTIC_ONLY");
        return artifact;
    }

    private static void writeRosterDiagnostic(
            List<Map<String, Object>> artifacts,
            List<Map<String, Object>> quarantined) throws Exception {
        Map<String, Object> root = new java.util.LinkedHashMap<>();
        root.put("schemaVersion", 1);
        root.put("authority", "NON_AUTHORITATIVE_DIAGNOSTIC_ONLY");
        root.put("reviewStatus", "REQUIRES_INDEPENDENT_REVIEW");
        root.put("description", "Source-native labels and row digests only; no canonical identity assignments.");
        root.put("parsedArtifacts", artifacts.size());
        root.put("quarantinedArtifacts", quarantined.size());
        root.put("artifacts", artifacts);
        root.put("quarantinedArtifactsDetail", quarantined);
        Path output = Path.of("target/football-data-uk-h2h-identity-review-candidates.json");
        Files.createDirectories(output.getParent());
        Files.writeString(output, MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(root),
                StandardCharsets.UTF_8);
        System.out.printf("H2H_IDENTITY_REVIEW_CANDIDATE_FILE path=%s parsedArtifacts=%d quarantinedArtifacts=%d (NON_AUTHORITATIVE)%n",
                output, artifacts.size(), quarantined.size());
    }

    private static void emitCandidateTeamRoster(
            FootballDataUkH2HArtifactAdapter.ArtifactDescriptor descriptor,
            java.util.List<FootballDataUkH2HArtifactAdapter.SourceMatch> matches) throws Exception {
        Set<String> names = new java.util.TreeSet<>();
        for (var match : matches) {
            names.add(match.homeTeamName());
            names.add(match.awayTeamName());
        }
        System.out.printf("H2H_TEAM_ROSTER_CANDIDATE season=%s division=%s completedRows=%d uniqueSourceTeamNames=%d names=%s (NON_AUTHORITATIVE; source labels only)%n",
                descriptor.seasonCode(), descriptor.divisionCode(), matches.size(),
                names.size(), MAPPER.writeValueAsString(names));
    }

    private static String diagnoseUnnamedHeaderValues(byte[] rawCsv) {
        String csv = new String(rawCsv, StandardCharsets.UTF_8).replaceFirst("^\\uFEFF", "");
        String[] lines = csv.split("\\r?\\n", -1);
        if (lines.length == 0) return "empty CSV";
        String[] header = lines[0].split(",", -1);
        StringBuilder details = new StringBuilder("headerColumns=").append(java.util.Arrays.toString(header));
        for (int row = 1; row < lines.length; row++) {
            if (lines[row].isBlank()) continue;
            String[] fields = lines[row].split(",", -1);
            for (int column = 0; column < header.length; column++) {
                if (header[column].isBlank() && column < fields.length && !fields[column].isBlank()) {
                    return details.append("; firstPopulatedUnnamedColumn row=").append(row + 1)
                            .append(" column=").append(column + 1)
                            .append(" value=").append(fields[column])
                            .append("; rawLine=").append(lines[row]).toString();
                }
            }
        }
        return details.append("; no simple-split offender found (quoted/multiline CSV may be involved)").toString();
    }

    private static void verifyPackageChecksums(Path root) throws Exception {
        for (String line : Files.readAllLines(root.resolve("SHA256SUMS"), StandardCharsets.UTF_8)) {
            if (line.isBlank()) continue;
            String[] fields = line.trim().split("\\s+", 2);
            assertEquals(2, fields.length, "invalid SHA256SUMS row: " + line);
            Path file = root.resolve(fields[1]).normalize();
            assertTrue(file.startsWith(root.normalize()), "checksum path escapes package");
            assertTrue(Files.isRegularFile(file), "missing checksummed file: " + fields[1]);
            assertEquals(fields[0], sha256(Files.readAllBytes(file)), "package checksum mismatch: " + fields[1]);
        }
    }

    private static Map<String, JsonNode> readJsonLines(Path file) throws Exception {
        Map<String, JsonNode> records = new HashMap<>();
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            if (line.isBlank()) continue;
            JsonNode record = MAPPER.readTree(line);
            String id = record.path("id").asText();
            if (id.isBlank()) id = record.path("seasonCode").asText() + "-" + record.path("divisionCode").asText();
            assertFalse(id.isBlank(), "JSONL record identity is required");
            assertNull(records.putIfAbsent(id, record), "duplicate JSONL record: " + id);
        }
        return records;
    }

    private static Map<String, JsonNode> readManifestRecords(Path file) throws Exception {
        JsonNode manifest = MAPPER.readTree(Files.readAllBytes(file));
        Map<String, JsonNode> records = new HashMap<>();
        for (JsonNode record : manifest.path("records")) {
            String id = record.path("id").asText();
            assertFalse(id.isBlank());
            assertNull(records.putIfAbsent(id, record), "duplicate prior manifest record: " + id);
        }
        return records;
    }

    private static byte[] readZipEntry(ZipFile archive, String name, String id) throws Exception {
        var entry = archive.getEntry(name);
        assertNotNull(entry, id + " missing ZIP entry " + name);
        try (InputStream input = archive.getInputStream(entry)) { return input.readAllBytes(); }
    }

    private static String sha256(byte[] bytes) throws Exception {
        return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
