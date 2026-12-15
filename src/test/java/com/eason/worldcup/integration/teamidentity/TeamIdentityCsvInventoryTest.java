package com.eason.worldcup.integration.teamidentity;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TeamIdentityCsvInventoryTest {
    @TempDir Path temp;

    private Path write(String name, String content) throws Exception {
        Path path = temp.resolve(name);
        Files.writeString(path, content, StandardCharsets.UTF_8);
        return path;
    }

    private Map<String, Object> run(String csv) throws Exception {
        Path input = write("input-" + System.nanoTime() + ".csv", csv);
        Path report = temp.resolve("report-" + System.nanoTime() + ".json");
        return TeamIdentityCsvInventory.inventory(input, report);
    }

    @Test
    void readsBomAndQuotedCommasQuotesAndEmbeddedNewlinesWithoutChangingSource() throws Exception {
        String csv = "\uFEFFcompetition,standard_team_name,alias_team_name,alias_type,source,last_seen_date\r\n" +
                "\"League, One\",\"Team \"\"North\"\"\",\"Alias\nUnited\",EN,MANUAL,2026-12-14\r\n";
        Path input = write("quoted.csv", csv);
        byte[] before = Files.readAllBytes(input);
        Path report = temp.resolve("quoted-report.json");
        Map<String, Object> result = TeamIdentityCsvInventory.inventory(input, report);
        assertEquals(1, result.get("rowCount"));
        assertArrayEquals(before, Files.readAllBytes(input));
        Map<?, ?> row = (Map<?, ?>) ((List<?>) result.get("rows")).get(0);
        Map<?, ?> original = (Map<?, ?>) row.get("original");
        assertEquals("League, One", original.get("competition"));
        assertEquals("Team \"North\"", original.get("standard_team_name"));
        assertEquals("Alias\nUnited", original.get("alias_team_name"));
        assertEquals("UNVERIFIED_CANDIDATE", row.get("importDisposition"));
        assertEquals(0, result.get("registryRecordsCreated"));
    }

    @Test
    void legacyVerifiedLabelsRemainUnverifiedAndAreFlagged() throws Exception {
        Map<String, Object> result = run(header() +
                "*,Example FC,Example,EN,VERIFIED_ALIAS,2026-12-14\n");
        Map<?, ?> row = (Map<?, ?>) ((List<?>) result.get("rows")).get(0);
        assertEquals("UNVERIFIED_CANDIDATE", row.get("importDisposition"));
        Map<?, ?> flags = (Map<?, ?>) row.get("flags");
        assertEquals(Boolean.TRUE, flags.get("legacyVerifiedLabel"));
        assertTrue(codes(result).contains("LEGACY_VERIFIED_LABEL_WITHOUT_EVIDENCE"));
        assertTrue(codes(result).contains("WILDCARD_COMPETITION_SCOPE"));
    }

    @Test
    void emitsDeterministicDuplicateAndCrossStandardCollisionGroups() throws Exception {
        String data = header() +
                "league-a,Alpha FC,United,EN,MANUAL,2026-12-14\n" +
                "league-a,Alpha FC,United,EN,MANUAL,2026-12-14\n" +
                "league-b,Beta FC,United,EN,MANUAL,2026-12-14\n";
        Map<String, Object> first = run(data);
        Map<String, Object> second = run(data);
        assertEquals(first.get("diagnostics"), second.get("diagnostics"));
        assertTrue(codes(first).contains("EXACT_DUPLICATE_RECORD"));
        assertTrue(codes(first).contains("SAME_COMPETITION_ALIAS_MULTIPLE_STANDARD_NAMES") == false);
        assertTrue(codes(first).contains("ALIAS_MULTIPLE_STANDARD_NAMES_ACROSS_COMPETITIONS"));
        assertTrue(codes(first).contains("ALIAS_MULTIPLE_COMPETITION_SCOPES"));
    }

    @Test
    void malformedWidthFailsWithoutCreatingReport() throws Exception {
        Path input = write("bad-width.csv", header() + "league,team,alias,EN,MANUAL\n");
        Path report = temp.resolve("must-not-exist.json");
        assertThrows(java.io.IOException.class, () -> TeamIdentityCsvInventory.inventory(input, report));
        assertFalse(Files.exists(report));
    }

    @Test
    void malformedQuotesFailClosed() throws Exception {
        Path input = write("bad-quotes.csv", header() + "league,\"unterminated,alias,EN,MANUAL,2026-12-14\n");
        assertThrows(java.io.IOException.class, () ->
                TeamIdentityCsvInventory.inventory(input, temp.resolve("bad-report.json")));
        assertFalse(Files.exists(temp.resolve("bad-report.json")));
    }

    @Test
    void refusesExistingReportAndInputAlias() throws Exception {
        Path input = write("same.csv", header() + "league,team,alias,EN,MANUAL,2026-12-14\n");
        assertThrows(java.io.IOException.class, () -> TeamIdentityCsvInventory.inventory(input, input));
        Path existing = write("existing.json", "do-not-overwrite");
        byte[] before = Files.readAllBytes(existing);
        assertThrows(java.io.IOException.class, () -> TeamIdentityCsvInventory.inventory(input, existing));
        assertArrayEquals(before, Files.readAllBytes(existing));
    }

    @Test
    void reportContainsInputDigestAndOneCandidatePerRow() throws Exception {
        String csv = header() +
                "league-a,Alpha,Alpha,STANDARD,HISTORICAL_MATCHES,2026-12-14\n" +
                "league-b,Beta,Beta,STANDARD,HISTORICAL_MATCHES,2026-12-13\n";
        Path input = write("digest.csv", csv);
        Path report = temp.resolve("digest-report.json");
        Map<String, Object> result = TeamIdentityCsvInventory.inventory(input, report);
        assertEquals(2, result.get("rowCount"));
        assertEquals(64, ((String) result.get("inputSha256")).length());
        assertEquals(2, ((List<?>) result.get("rows")).size());
        assertEquals(Boolean.FALSE, result.get("verificationPerformed"));
        assertTrue(Files.size(report) > 0);
    }

    @Test
    void rejectsInvalidUtf8() throws Exception {
        Path input = temp.resolve("invalid-utf8.csv");
        Files.write(input, new byte[]{(byte) 0xC3, (byte) 0x28});
        assertThrows(java.io.IOException.class, () ->
                TeamIdentityCsvInventory.inventory(input, temp.resolve("invalid-report.json")));
    }

    private static String header() {
        return "competition,standard_team_name,alias_team_name,alias_type,source,last_seen_date\n";
    }

    private static List<String> codes(Map<String, Object> result) {
        return ((List<Map<String, Object>>) result.get("diagnostics")).stream()
                .map(d -> (String) d.get("code")).toList();
    }
}
