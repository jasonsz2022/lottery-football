package com.eason.worldcup.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class HistoricalEspnIdentityAuditBatchProcessorTest {
    @TempDir
    Path temp;

    private final HistoricalEspnIdentityAuditBatchProcessor processor =
            new HistoricalEspnIdentityAuditBatchProcessor();

    @Test
    void writesAuditableReportWithoutChangingInputsAndFailsClosedForDuplicateAndInvalidFiles() throws Exception {
        Path archive = Files.createDirectory(temp.resolve("archive"));
        Path csv = temp.resolve("historical_matches.csv");
        Path report = temp.resolve("audit.json");
        String csvContent = """
                match_id,date,competition,home,away,home_score,away_score,neutral,match_type,source_competition
                ESPN-401,2024-05-01,INTL,主队,客队,1,0,false,OFFICIAL,World Cup
                ESPN-402,2024-05-02,INTL,主队,客队,1,0,false,OFFICIAL,World Cup
                ESPN-402,2024-05-02,INTL,主队,客队,1,0,false,OFFICIAL,World Cup
                ESPN-403,2024-05-09,INTL,主队,客队,1,0,false,OFFICIAL,World Cup
ESPN-404,2024-05-04,INTL,主队,客队,1,0,false,OFFICIAL,World Cup
ESPN-402,2024-05-02,INTL,主队,客队,1,0,false,OFFICIAL,World Cup
                """;
        Files.writeString(csv, csvContent);
        String valid401 = payload("401", "2024-05-01T18:00:00Z");
        String valid403 = payload("403", "2024-05-03T18:00:00Z");
        String valid404 = payload("404", "2024-05-04T18:00:00Z");
        String valid402 = payload("402", "2024-05-02T18:00:00Z");
        String valid405 = payload("405", "2024-05-05T18:00:00Z");
        Files.writeString(archive.resolve("a.json"), valid401);
        Files.writeString(archive.resolve("b.json"), valid403);
        Files.writeString(archive.resolve("c.json"), payload("401", "2024-05-01T18:00:00Z"));
        Files.writeString(archive.resolve("d.json"), valid404);
        Files.writeString(archive.resolve("e.json"), valid402);
        Files.writeString(archive.resolve("f.json"), valid405);
        Files.writeString(archive.resolve("invalid.json"), "{not-json");

        byte[] csvBefore = Files.readAllBytes(csv);
        byte[] aBefore = Files.readAllBytes(archive.resolve("a.json"));
        var result = processor.process(archive, csv, report);

        assertEquals(7, result.sourceFileCount());
        assertEquals(1, result.matchedCount());
        assertEquals(2, result.duplicateArchiveEventCount());
        assertEquals(1, result.dateMismatchCount());
        assertEquals(1, result.ambiguousCount());
        assertEquals(1, result.noMatchCount());
        assertEquals(1, result.rejectedFileCount());
        assertEquals(7, result.entries().size());
        assertArrayEquals(csvBefore, Files.readAllBytes(csv));
        assertArrayEquals(aBefore, Files.readAllBytes(archive.resolve("a.json")));

        JsonNode json = new ObjectMapper().readTree(report.toFile());
        assertEquals(1, json.path("schemaVersion").asInt());
        assertEquals("MATCHED", findEntry(json, "404", "MATCHED").path("status").asText());
        assertEquals(64, findEntry(json, "404", "MATCHED").path("payloadSha256").asText().length());
        assertEquals("DUPLICATE_ARCHIVE_EVENT_ID", findEntry(json, "401", "DUPLICATE_ARCHIVE_EVENT_ID").path("status").asText());
        assertEquals("DATE_MISMATCH", findEntry(json, "403", "DATE_MISMATCH").path("status").asText());
        assertEquals("ESPN-403", findEntry(json, "403", "DATE_MISMATCH").path("historicalSourceMatchId").asText());
        assertEquals("ESPN-404", findEntry(json, "404", "MATCHED").path("historicalSourceMatchId").asText());
        assertEquals("AMBIGUOUS_SOURCE_ID", findEntry(json, "402", "AMBIGUOUS_SOURCE_ID").path("status").asText());
        assertEquals("ESPN-402", findEntry(json, "402", "AMBIGUOUS_SOURCE_ID").path("historicalSourceMatchId").asText());
        assertEquals("NO_EXACT_SOURCE_ID", findEntry(json, "405", "NO_EXACT_SOURCE_ID").path("status").asText());
        assertEquals("FILE_REJECTED", findEntry(json, "", "FILE_REJECTED").path("status").asText());
        assertThrows(java.io.IOException.class, () -> processor.process(archive, csv, report));
    }

    @Test
    void refusesReportInsideArchiveOrOverHistoricalCsv() throws Exception {
        Path archive = Files.createDirectory(temp.resolve("archive"));
        Path csv = temp.resolve("historical_matches.csv");
        Files.writeString(csv, "match_id,date\n");
        assertThrows(java.io.IOException.class,
                () -> processor.process(archive, csv, archive.resolve("audit.json")));
        assertThrows(java.io.IOException.class,
                () -> processor.process(archive, csv, csv));
    }

    @Test
    void refusesReportThroughSymbolicLinkIntoArchiveDirectory() throws Exception {
        Path archive = Files.createDirectory(temp.resolve("archive"));
        Path archiveAlias = temp.resolve("archive-output-alias");
        Files.createSymbolicLink(archiveAlias, archive);
        Path csv = temp.resolve("historical_matches.csv");
        Files.writeString(csv, "match_id,date\\n");

        Path reportThroughAlias = archiveAlias.resolve("audit.json");
        assertThrows(java.io.IOException.class,
                () -> processor.process(archive, csv, reportThroughAlias));
        assertFalse(Files.exists(archive.resolve("audit.json")));
    }

    @Test
    void refusesNestedReportParentThroughSymbolicLinkWithoutCreatingArchiveDirectories() throws Exception {
        Path archive = Files.createDirectory(temp.resolve("archive"));
        Path archiveAlias = temp.resolve("archive-output-alias");
        Files.createSymbolicLink(archiveAlias, archive);
        Path csv = temp.resolve("historical_matches.csv");
        Files.writeString(csv, "match_id,date\\n");

        Path reportThroughMissingNestedParent = archiveAlias.resolve("newdir").resolve("audit.json");
        assertThrows(java.io.IOException.class,
                () -> processor.process(archive, csv, reportThroughMissingNestedParent));
        assertFalse(Files.exists(archive.resolve("newdir")),
                "rejected output path must not create directories inside the source archive");
    }

    @Test
    void ignoresNestedFilesAndNonJsonFiles() throws Exception {
        Path archive = Files.createDirectory(temp.resolve("archive"));
        Files.createDirectory(archive.resolve("nested"));
        Files.writeString(archive.resolve("nested").resolve("ignored.json"), payload("9", "2024-01-01T00:00:00Z"));
        Files.writeString(archive.resolve("ignored.txt"), payload("8", "2024-01-01T00:00:00Z"));
        Path csv = temp.resolve("historical_matches.csv");
        Files.writeString(csv, "match_id,date\n");
        var report = processor.process(archive, csv, temp.resolve("audit.json"));
        assertEquals(0, report.sourceFileCount());
        assertTrue(report.entries().isEmpty());
    }

    private JsonNode findEntry(JsonNode report, String eventId, String status) {
        for (JsonNode entry : report.path("entries")) {
            if (eventId.equals(entry.path("eventId").asText())
                    && status.equals(entry.path("status").asText())) return entry;
        }
        fail("Missing audit entry " + eventId + " / " + status);
        return null;
    }

    private String payload(String id, String date) {
        return """
                {"events":[{"id":"%s","date":"%s","competitions":[{"competitors":[
                {"homeAway":"away","team":{"id":"200"}},
                {"homeAway":"home","team":{"id":"100"}}
                ]}]}]}
                """.formatted(id, date);
    }
}
