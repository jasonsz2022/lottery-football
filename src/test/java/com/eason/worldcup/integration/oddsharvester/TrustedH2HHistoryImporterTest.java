package com.eason.worldcup.integration.oddsharvester;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TrustedH2HHistoryImporterTest {
    private static final LocalDate D = LocalDate.of(2026, 12, 24);
    private static final Instant START = Instant.parse("2026-12-24T00:00:00Z");
    private static final Instant END = Instant.parse("2026-12-24T00:00:03Z");
    private static final String SOURCE = "curated-history-feed";
    private static final String VERSION = "api-v3";
    private static final String SCOPE = "competition=league\nhome=team-a\naway=team-b\n"
            + "fromInclusive=2024-12-24\ntoExclusive=2026-12-24";
    private final HeadToHeadOpeningOddsAnalyzer.Fixture current =
            new HeadToHeadOpeningOddsAnalyzer.Fixture("current", "league", D,
                    "team-a", "team-b", null, null, Map.of());
    private final TrustedH2HHistoryImporter importer = new TrustedH2HHistoryImporter(
            new TrustedH2HHistoryImporter.SourcePolicy(SOURCE, VERSION, "enumerator-1", "h2h-curator"),
            TrustedH2HHistoryImporterTest::identityMatches);

    private TrustedH2HHistoryImporter.SourceResult result(String id, String recordId, LocalDate date) {
        return new TrustedH2HHistoryImporter.SourceResult("provider-" + id, id, recordId, "league", date,
                "team-a", "team-b", 2, 1, "{\"fixtureId\":\"" + id + "\",\"score\":[2,1]}");
    }

    private TrustedH2HHistoryImporter.SourcePage page(int number, String request, String next,
            boolean terminal, int total, List<TrustedH2HHistoryImporter.SourceResult> results) {
        String rawRecords = results == null ? "" : results.stream()
                .map(TrustedH2HHistoryImporter.SourceResult::rawRecordPayload)
                .filter(java.util.Objects::nonNull).collect(java.util.stream.Collectors.joining(","));
        String raw = "{\"page\":" + number + ",\"next\":"
                + (next == null ? "null" : "\"" + next + "\"")
                + ",\"results\":[" + rawRecords + "]}";
        return new TrustedH2HHistoryImporter.SourcePage(
                SOURCE, VERSION, SCOPE, number, request, next, terminal, total, results, raw);
    }

    private List<TrustedH2HHistoryImporter.SourcePage> validPages() {
        return List.of(
                page(1, null, "cursor-1", false, 2,
                        List.of(result("h1", "record-1", D.minusMonths(4)))),
                page(2, "cursor-1", null, true, 2,
                        List.of(result("h2", "record-2", D.minusMonths(9)))));
    }

    @Test
    void pageSequenceDigestSeparatesCursorFieldsContainingDelimiters() {
        String pageHash = "a".repeat(64);
        var first = new TrustedH2HHistoryImporter.RetainedPageEvidence(
                1, "a\nb", "c", true, 0, "raw", pageHash);
        var second = new TrustedH2HHistoryImporter.RetainedPageEvidence(
                1, "a", "b\nc", true, 0, "raw", pageHash);

        assertNotEquals(
                TrustedH2HHistoryImporter.pageSequenceSha256(List.of(first)),
                TrustedH2HHistoryImporter.pageSequenceSha256(List.of(second)));
    }

    @Test
    void completeEnumerationProducesRetainedTranscriptAndVerifiedEvidence() {
        var imported = importer.importWindow(current, validPages(), START, END);
        assertEquals(List.of("h1", "h2"), imported.manifest().expectedFixtureIds());
        assertEquals(imported.manifest().expectedFixtureIds(), imported.manifest().observedFixtureIds());
        assertEquals(2, imported.manifest().enumerationProvenance().pageCount());
        assertEquals(2, imported.manifest().enumerationProvenance().reportedTotalCount());
        assertTrue(imported.manifest().enumerationProvenance().terminalPageReached());
        assertEquals(2, imported.retainedPages().size());
        assertTrue(imported.retainedPages().get(0).rawPayload().contains(
                "{\"fixtureId\":\"h1\",\"score\":[2,1]}"));

        var supplied = imported.fixtureResults().values().stream().map(e ->
                new HeadToHeadOpeningOddsAnalyzer.Fixture(e.fixtureId(), e.competitionId(), e.date(),
                        e.homeTeamId(), e.awayTeamId(), 0, 0, Map.of())).toList();
        var verified = new VerifiedH2HHistoryEvidence(imported).validate(current, supplied);
        assertTrue(verified.valid(), verified.reason());
        assertEquals(2, verified.history().size());
        assertEquals(2, verified.history().get(0).homeScore());
    }

    @Test
    void importResultIsAnExactMatchEvidenceStoreAndDoesNotLeakOtherWindows() {
        var imported = importer.importWindow(current, validPages(), START, END);
        assertTrue(imported.findWindowManifest(
                current.fixtureId(), current.competitionId(), current.homeTeamId(), current.awayTeamId(),
                current.date().minusMonths(24), current.date()).isPresent());
        assertTrue(imported.findWindowManifest(
                current.fixtureId(), current.competitionId(), current.awayTeamId(), current.homeTeamId(),
                current.date().minusMonths(24), current.date()).isEmpty());
        assertTrue(imported.findWindowManifest(
                current.fixtureId(), current.competitionId(), current.homeTeamId(), current.awayTeamId(),
                current.date().minusMonths(12), current.date()).isEmpty());
        assertTrue(imported.findFixtureResult("h1").isPresent());
        assertTrue(imported.findFixtureResult("unknown").isEmpty());
        assertThrows(UnsupportedOperationException.class,
                () -> imported.fixtureResults().clear());
        assertThrows(UnsupportedOperationException.class,
                () -> imported.retainedPages().clear());
    }

    @Test
    void rejectsCursorGapRepeatedCursorAndMissingTerminalPage() {
        assertReason("CURSOR_CHAIN_GAP_OR_DUPLICATE", List.of(
                page(1, null, "c1", false, 0, List.of()),
                page(2, "other", null, true, 0, List.of())));
        assertReason("CURSOR_REPEATED", List.of(
                page(1, null, "c1", false, 0, List.of()),
                page(2, "c1", "c1", false, 0, List.of())));
        assertReason("CURSOR_REUSED_ACROSS_PAGES", List.of(
                page(1, null, "c1", false, 0, List.of()),
                page(2, "c1", "c2", false, 0, List.of()),
                page(3, "c2", "c1", false, 0, List.of()),
                page(4, "c1", null, true, 0, List.of())));
        assertReason("TERMINAL_PAGE_NOT_REACHED",
                List.of(page(1, null, "c1", false, 0, List.of())));
        assertReason("NON_TERMINAL_PAGE_MISSING_NEXT_CURSOR",
                List.of(page(1, null, null, false, 0, List.of())));
        assertReason("TERMINAL_PAGE_HAS_NEXT_CURSOR",
                List.of(page(1, null, "unexpected", true, 0, List.of())));
    }

    @Test
    void rejectsPageOrderTerminalFollowedByPageAndMissingPages() {
        assertReason("PAGE_ORDER_OR_NUMBER_GAP",
                List.of(page(2, null, null, true, 0, List.of())));
        assertReason("PAGE_AFTER_TERMINAL", List.of(
                page(1, null, null, true, 0, List.of()),
                page(2, null, null, true, 0, List.of())));
        assertReason("PAGES_MISSING", List.of());
    }

    @Test
    void rejectsChangedAndMismatchedSourceTotals() {
        assertReason("REPORTED_TOTAL_CHANGED", List.of(
                page(1, null, "c1", false, 2, List.of()),
                page(2, "c1", null, true, 3, List.of())));
        assertReason("SOURCE_TOTAL_COUNT_MISMATCH",
                List.of(page(1, null, null, true, 1, List.of())));
    }

    @Test
    void rejectsWrongSourceVersionAndQueryScope() {
        assertReason("SOURCE_ID_OR_VERSION_MISMATCH", List.of(
                new TrustedH2HHistoryImporter.SourcePage(SOURCE, "api-v2", SCOPE,
                        1, null, null, true, 0, List.of(), "{\"results\":[]}")));
        assertReason("QUERY_SCOPE_MISMATCH", List.of(
                new TrustedH2HHistoryImporter.SourcePage(SOURCE, VERSION, "competition=other",
                        1, null, null, true, 0, List.of(), "{\"results\":[]}")));
    }

    @Test
    void rejectsDuplicateFixtureAndSourceRecordIds() {
        assertReason("FIXTURE_ID_DUPLICATE", List.of(page(1, null, null, true, 2, List.of(
                result("h1", "r1", D.minusMonths(4)), result("h1", "r2", D.minusMonths(5))))));
        assertReason("SOURCE_RECORD_ID_DUPLICATE", List.of(page(1, null, null, true, 2, List.of(
                result("h1", "same", D.minusMonths(4)), result("h2", "same", D.minusMonths(5))))));
    }

    @Test
    void rejectsWrongPairOutOfWindowAndMalformedResults() {
        var wrongPair = new TrustedH2HHistoryImporter.SourceResult("provider-h1", "h1", "r1", "league",
                D.minusMonths(4), "team-a", "other-team", 1, 0, "{\"fixtureId\":\"h1\"}");
        assertReason("SOURCE_RESULT_OUTSIDE_QUERY_SCOPE",
                List.of(page(1, null, null, true, 1, List.of(wrongPair))));
        assertReason("SOURCE_RESULT_OUTSIDE_QUERY_SCOPE",
                List.of(page(1, null, null, true, 1,
                        List.of(result("h1", "r1", D.minusMonths(24).minusDays(1))))));
        var negative = new TrustedH2HHistoryImporter.SourceResult("provider-h1", "h1", "r1", "league",
                D.minusMonths(4), "team-a", "team-b", -1, 0, "{\"fixtureId\":\"h1\"}");
        assertReason("SOURCE_RESULT_MALFORMED",
                List.of(page(1, null, null, true, 1, List.of(negative))));
    }

    @Test
    void rejectsDetachedRawRecordAndIdentityResolverFailure() {
        var detached = new TrustedH2HHistoryImporter.SourcePage(SOURCE, VERSION, SCOPE,
                1, null, null, true, 1,
                List.of(result("h1", "r1", D.minusMonths(4))), "{\"page\":1,\"results\":[]}");
        assertReason("PAGE_RESULT_COUNT_MISMATCH", List.of(detached));

        var rejecting = new TrustedH2HHistoryImporter(
                new TrustedH2HHistoryImporter.SourcePolicy(SOURCE, VERSION, "enumerator-1", "h2h-curator"),
                (sourceFixtureId, record, fixture) -> false);
        var error = assertThrows(TrustedH2HHistoryImporter.ImportRejectedException.class,
                () -> rejecting.importWindow(current, validPages(), START, END));
        assertEquals("SOURCE_RESULT_IDENTITY_NOT_VERIFIED", error.getMessage());

        var wrongSourceFixture = new TrustedH2HHistoryImporter.SourceResult(
                "provider-for-a-different-fixture", "h1", "r1", "league",
                D.minusMonths(4), "team-a", "team-b", 2, 1,
                "{\"fixtureId\":\"h1\",\"score\":[2,1]}");
        assertReason("SOURCE_RESULT_IDENTITY_NOT_VERIFIED",
                List.of(page(1, null, null, true, 1, List.of(wrongSourceFixture))));
    }

    @Test
    void rejectsSubstringLookalikesMalformedJsonAndDuplicateObjectKeys() {
        var record = result("h1", "r1", D.minusMonths(4));
        var substringOnly = new TrustedH2HHistoryImporter.SourcePage(SOURCE, VERSION, SCOPE,
                1, null, null, true, 1, List.of(record),
                "{\"page\":1,\"results\":[],\"note\":\"{\\\"fixtureId\\\":\\\"h1\\\",\\\"score\\\":[2,1]}\"}");
        assertReason("PAGE_RESULT_COUNT_MISMATCH", List.of(substringOnly));

        var malformed = new TrustedH2HHistoryImporter.SourcePage(SOURCE, VERSION, SCOPE,
                1, null, null, true, 1, List.of(record), "{");
        assertReason("RAW_PAGE_JSON_INVALID", List.of(malformed));

        var duplicateKey = new TrustedH2HHistoryImporter.SourcePage(SOURCE, VERSION, SCOPE,
                1, null, null, true, 1, List.of(record),
                "{\"page\":1,\"results\":[{\"fixtureId\":\"h1\",\"fixtureId\":\"h1\",\"score\":[2,1]}]}");
        assertReason("RAW_PAGE_JSON_INVALID", List.of(duplicateKey));
    }

    @Test
    void requiresOneToOneStructuralMatchAndAcceptsJsonWhitespaceAndMemberOrder() {
        var record = result("h1", "r1", D.minusMonths(4));
        var differentRecord = new TrustedH2HHistoryImporter.SourcePage(SOURCE, VERSION, SCOPE,
                1, null, null, true, 1, List.of(record),
                "{\"page\":1,\"results\":[{\"fixtureId\":\"other\",\"score\":[2,1]}]}");
        assertReason("RESULT_PAYLOAD_NOT_STRUCTURALLY_BOUND", List.of(differentRecord));

        var extraRawRecord = new TrustedH2HHistoryImporter.SourcePage(SOURCE, VERSION, SCOPE,
                1, null, null, true, 1, List.of(record),
                "{\"page\":1,\"results\":[{\"fixtureId\":\"h1\",\"score\":[2,1]},"
                        + "{\"fixtureId\":\"h2\",\"score\":[1,0]}]}");
        assertReason("PAGE_RESULT_COUNT_MISMATCH", List.of(extraRawRecord));

        var reorderedJson = new TrustedH2HHistoryImporter.SourcePage(SOURCE, VERSION, SCOPE,
                1, null, null, true, 1, List.of(record),
                "{ \"page\": 1, \"results\": [ { \"score\": [2, 1], \"fixtureId\": \"h1\" } ] }");
        var imported = importer.importWindow(current, List.of(reorderedJson), START, END);
        assertEquals(List.of("h1"), imported.manifest().observedFixtureIds());
    }
    @Test
    void acceptsOnlyExplicitlyEnumeratedEmptyWindow() {
        var empty = importer.importWindow(current,
                List.of(page(1, null, null, true, 0, List.of())), START, END);
        assertTrue(empty.manifest().expectedFixtureIds().isEmpty());
        assertTrue(empty.manifest().observedFixtureIds().isEmpty());
        assertEquals(1, empty.manifest().enumerationProvenance().pageCount());
        assertEquals(0, empty.manifest().enumerationProvenance().reportedTotalCount());
        assertTrue(empty.manifest().enumerationProvenance().terminalPageReached());
        assertEquals(1, empty.retainedPages().size());
    }

    @Test
    void rejectsInvalidEnumerationTime() {
        assertThrows(TrustedH2HHistoryImporter.ImportRejectedException.class,
                () -> importer.importWindow(current, validPages(), END, START));
    }

    private static boolean identityMatches(String sourceFixtureId,
            TrustedH2HHistoryImporter.SourceResult result,
            HeadToHeadOpeningOddsAnalyzer.Fixture fixture) {
        return sourceFixtureId.equals("provider-" + result.fixtureId())
                && fixture.competitionId().equals(result.competitionId())
                && ((fixture.homeTeamId().equals(result.homeTeamId())
                        && fixture.awayTeamId().equals(result.awayTeamId()))
                    || (fixture.homeTeamId().equals(result.awayTeamId())
                        && fixture.awayTeamId().equals(result.homeTeamId())));
    }

    private void assertReason(String expected, List<TrustedH2HHistoryImporter.SourcePage> pages) {
        var error = assertThrows(TrustedH2HHistoryImporter.ImportRejectedException.class,
                () -> importer.importWindow(current, pages, START, END));
        assertEquals(expected, error.getMessage());
    }
}
