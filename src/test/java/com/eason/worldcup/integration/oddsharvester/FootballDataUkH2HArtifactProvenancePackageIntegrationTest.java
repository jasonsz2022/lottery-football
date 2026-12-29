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
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies the committed reviewer-attestation package against the exact raw
 * CSV bytes retained in its ZIP. This authenticates reviewer attestations only;
 * it does not establish publisher authenticity, archive completeness, Inventory
 * approval, identity mappings, or production admission.
 */
class FootballDataUkH2HArtifactProvenancePackageIntegrationTest {
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final Path PACKAGE = Path.of(
            "evidence/football-data-uk/artifact-provenance/2026-12-27");
    private static final String SOURCE_ID = FootballDataUkH2HArtifactAdapter.SOURCE_ID;
    private static final String[] BOUND_FIELDS = {
            "sourceId", "sourceUrl", "seasonCode", "divisionCode",
            "sourceVersion", "capturedAt", "artifactSha256", "archiveReference",
            "signerId", "signatureBase64"
    };

    @Test
    void verifiesEveryRegisteredAttestationAgainstExactArchivedCsvBytes() throws Exception {
        Path manifestPath = PACKAGE.resolve("registration/manifest.registration.json");
        Path attestationsPath = PACKAGE.resolve("registration/attestations.jsonl");
        Path signaturesPath = PACKAGE.resolve("registration/signatures.jsonl");
        Path archivePath = PACKAGE.resolve("source-archive/fduk-audit-20261227.zip");

        verifyPackageChecksums();

        JsonNode manifest = MAPPER.readTree(Files.readAllBytes(manifestPath));
        assertEquals(1, manifest.path("manifestVersion").asInt());
        assertEquals("SIGNED_REVIEWER_ATTESTATIONS_READY_FOR_REGISTRATION",
                manifest.path("status").asText());
        int expectedCount = manifest.path("recordCount").asInt();
        assertEquals(66, expectedCount);
        assertEquals(expectedCount, manifest.path("signatureCount").asInt());

        Map<String, JsonNode> attestations = readJsonLines(attestationsPath);
        Map<String, JsonNode> signatures = readJsonLines(signaturesPath);
        assertEquals(expectedCount, attestations.size());
        assertEquals(expectedCount, signatures.size());

        byte[] signerRegistryBytes;
        try (InputStream input = getClass().getResourceAsStream(
                "/oddsharvester/football-data-uk-h2h-trusted-signers.json")) {
            assertNotNull(input, "application-pinned trusted signer registry must be on the test classpath");
            signerRegistryBytes = input.readAllBytes();
        }
        var signerLoader = TrustedH2HTestAccess.signerLoader(
                new ByteArrayInputStream(signerRegistryBytes), MAPPER);

        Set<String> seen = new HashSet<>();
        try (ZipFile archive = new ZipFile(archivePath.toFile())) {
            for (JsonNode record : manifest.path("records")) {
                String id = record.path("id").asText();
                assertFalse(id.isBlank());
                assertTrue(seen.add(id), "duplicate manifest record: " + id);

                JsonNode attestationRecord = attestations.get(id);
                JsonNode detachedSignature = signatures.get(id);
                assertNotNull(attestationRecord, "missing attestation record: " + id);
                assertNotNull(detachedSignature, "missing detached signature: " + id);
                for (String field : BOUND_FIELDS) {
                    assertEquals(record.path(field), attestationRecord.path(field),
                            id + " attestation mismatch: " + field);
                }
                assertEquals(record.path("payloadSha256"), detachedSignature.path("payloadSha256"),
                        id + " detached payload hash mismatch");
                assertEquals(record.path("signatureBase64"), detachedSignature.path("signatureBase64"),
                        id + " detached signature mismatch");

                String zipEntryName = record.path("rawZipEntry").asText();
                var zipEntry = archive.getEntry(zipEntryName);
                assertNotNull(zipEntry, id + " raw CSV is missing from the evidence ZIP");
                byte[] rawCsv;
                try (InputStream input = archive.getInputStream(zipEntry)) {
                    rawCsv = input.readAllBytes();
                }
                assertEquals(record.path("rawBytes").asLong(), rawCsv.length,
                        id + " raw CSV byte length mismatch");
                assertEquals(record.path("artifactSha256").asText(), sha256(rawCsv),
                        id + " raw CSV digest mismatch");

                Instant capturedAt = Instant.parse(record.path("capturedAt").asText());
                var attestation = new FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation(
                        record.path("sourceId").asText(),
                        record.path("sourceUrl").asText(),
                        record.path("seasonCode").asText(),
                        record.path("divisionCode").asText(),
                        record.path("sourceVersion").asText(),
                        capturedAt,
                        record.path("artifactSha256").asText(),
                        record.path("archiveReference").asText(),
                        record.path("signerId").asText(),
                        record.path("signatureBase64").asText());

                var verifier = signerLoader.verifierForAttestation(capturedAt, SOURCE_ID)
                        .orElseThrow(() -> new AssertionError(
                                "no application-pinned ARTIFACT_PROVENANCE signer for " + id));
                byte[] signingPayload = FootballDataUkH2HSourceEvidenceVerifier.signingPayload(attestation);
                assertEquals(record.path("payloadBytes").asInt(), signingPayload.length,
                        id + " signing payload byte length mismatch");
                assertEquals(record.path("payloadSha256").asText(), sha256(signingPayload),
                        id + " signing payload digest mismatch");

                var verified = verifier.verify(attestation, rawCsv);
                assertEquals(record.path("seasonCode").asText(), verified.seasonCode());
                assertEquals(record.path("artifactSha256").asText(), verified.artifactSha256());
                assertEquals(FootballDataUkH2HSourceEvidenceVerifier.VERIFICATION_KIND,
                        verified.verificationKind());
            }
        }
        assertEquals(expectedCount, seen.size());
        assertEquals(seen, attestations.keySet());
        assertEquals(seen, signatures.keySet());
    }

    private static void verifyPackageChecksums() throws Exception {
        Path checksumFile = PACKAGE.resolve("SHA256SUMS");
        for (String line : Files.readAllLines(checksumFile, StandardCharsets.UTF_8)) {
            if (line.isBlank()) continue;
            String[] fields = line.trim().split("\\s+", 2);
            assertEquals(2, fields.length, "invalid SHA256SUMS row: " + line);
            Path file = PACKAGE.resolve(fields[1]).normalize();
            assertTrue(file.startsWith(PACKAGE.normalize()), "checksum path escapes package");
            assertTrue(Files.isRegularFile(file), "missing checksummed package file: " + fields[1]);
            assertEquals(fields[0], sha256(Files.readAllBytes(file)),
                    "package checksum mismatch: " + fields[1]);
        }
    }

    private static Map<String, JsonNode> readJsonLines(Path file) throws Exception {
        Map<String, JsonNode> records = new HashMap<>();
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            if (line.isBlank()) continue;
            JsonNode record = MAPPER.readTree(line);
            String id = record.path("id").asText();
            if (id.isBlank()) {
                id = record.path("seasonCode").asText() + "-" + record.path("divisionCode").asText();
            }
            assertFalse(id.isBlank(), "JSONL record identity is required");
            assertNull(records.putIfAbsent(id, record), "duplicate JSONL record: " + id);
        }
        return records;
    }

    private static String sha256(byte[] bytes) throws Exception {
        return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
