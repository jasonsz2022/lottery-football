package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.*;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsBatchArchive;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class OddsHarvesterImportServiceTest {
    @TempDir Path temporaryDirectory;

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final EuropeanBookmakerIdentityRegistry registry = new EuropeanBookmakerIdentityRegistry("registry-test-v1",
            Map.of("Known Book", new EuropeanBookmakerIdentityRegistry.Entry("bookmaker:known", "Known Book", "provider-known")));

    private OddsHarvesterImportService service() {
        return new OddsHarvesterImportService(new OddsHarvesterJsonAdapter(mapper), registry,
                new EuropeanOddsTimestampParser(Set.of("UTC", "Europe/London")), mapper,
                new EuropeanOddsBatchArchive(mapper, temporaryDirectory));
    }

    private static final Instant CAPTURED = Instant.parse("2026-12-22T10:00:00Z");
    private static final Instant IMPORTED = Instant.parse("2026-12-22T10:01:00Z");

    private String payload(String bookmakerName, boolean includeIdentity) {
        String identity = includeIdentity ? "\"event_id\":\"source-77\"," : "";
        return """
                [{%s
                  "home_team":"Alpha","away_team":"Beta",
                  "1x2_market":[{
                    "bookmaker_name":"%s","period":"FullTime",
                    "1":"2.10","X":"3.20","2":"3.60",
                    "odds_history_data":[
                      {"opening_odds":{"timestamp":"2026-12-20T10:00:00","odds":2.30},
                       "odds_history":[{"timestamp":"2026-12-21T10:00:00","odds":2.20}]},
                      {},{}
                    ]
                  }]
                }]
                """.formatted(identity, bookmakerName);
    }

    @Test void mapsCurrentOpeningAndHistoryWithoutGuessingTimezoneOrApplicationFixture() {
        String raw = payload("Known Book", true);
        var batch = service().buildBatch("batch-import-01", raw, "artifact:collection-01.json",
                "odds-harvester-test", CAPTURED, IMPORTED);
        assertEquals(EuropeanOddsImportStatus.ACCEPTED, batch.status());
        assertTrue(batch.issues().isEmpty());
        assertEquals(5, batch.quotes().size());
        assertTrue(batch.quotes().stream().allMatch(q -> q.applicationMatchId().isBlank()));
        assertTrue(batch.quotes().stream().allMatch(q -> q.sourceMatchId().equals("source-77")));
        var current = batch.quotes().stream().filter(q -> q.quoteType() == EuropeanOddsQuoteType.CURRENT
                && q.outcomeKey().equals("1")).findFirst().orElseThrow();
        assertEquals("2.10", current.odds().toPlainString());
        var opening = batch.quotes().stream().filter(q -> q.quoteType() == EuropeanOddsQuoteType.OPENING).findFirst().orElseThrow();
        assertEquals("2026-12-20T10:00:00", opening.sourceTimestamp().rawValue());
        assertEquals(EuropeanOddsSourceTimestamp.NormalizationStatus.UNRESOLVED,
                opening.sourceTimestamp().normalizationStatus());
        var history = batch.quotes().stream().filter(q -> q.quoteType() == EuropeanOddsQuoteType.HISTORY).findFirst().orElseThrow();
        assertEquals("2026-12-21T10:00:00", history.sourceTimestamp().rawValue());
        assertEquals(EuropeanOddsImportBatch.sha256Utf8(raw), batch.sourcePayloadSha256());
        assertEquals(raw, batch.rawPayloadJson());
    }

    @Test void unknownBookmakerIsPersistedAsIssueAndKnownMarketCanBePartial() {
        String raw = payload("Unmapped Book", true);
        var batch = service().buildBatch("batch-import-02", raw, "artifact:02", "v1", CAPTURED, IMPORTED);
        assertEquals(EuropeanOddsImportStatus.REJECTED, batch.status());
        assertTrue(batch.quotes().isEmpty());
        assertTrue(batch.issues().stream().anyMatch(i -> i.code().equals("BOOKMAKER_IDENTITY_UNKNOWN")));
    }

    @Test void missingSourceMatchIdRejectsRatherThanGuessingFromTeamNames() {
        String raw = payload("Known Book", false);
        var batch = service().buildBatch("batch-import-03", raw, "artifact:03", "v1", CAPTURED, IMPORTED);
        assertEquals(EuropeanOddsImportStatus.REJECTED, batch.status());
        assertTrue(batch.quotes().isEmpty());
        assertTrue(batch.issues().stream().anyMatch(i -> i.code().equals("SOURCE_MATCH_ID_MISSING")));
    }

    @Test void archivePublicationIsAppendOnlyAndPersistsStatusAndIssues() throws Exception {
        String raw = payload("Unmapped Book", true);
        var archive = new EuropeanOddsBatchArchive(mapper, temporaryDirectory);
        var service = new OddsHarvesterImportService(new OddsHarvesterJsonAdapter(mapper), registry,
                new EuropeanOddsTimestampParser(Set.of("UTC")), mapper, archive);
        service.importAndArchive("batch-import-04", raw, "artifact:04", "v1", CAPTURED, IMPORTED);
        var restored = archive.read("batch-import-04").orElseThrow();
        assertEquals(EuropeanOddsImportStatus.REJECTED, restored.status());
        assertEquals("BOOKMAKER_IDENTITY_UNKNOWN", restored.issues().get(0).code());
        assertThrows(FileAlreadyExistsException.class, () -> service.importAndArchive(
                "batch-import-04", raw, "artifact:04", "v1", CAPTURED, IMPORTED));
        assertEquals(1, archive.readAll().size());
    }

    @Test void blockedOutcomeIsExcludedFromCurrentAndHistoricalQuotes() {
        String raw = payload("Known Book", true)
                .replace("\"period\":\"FullTime\",", "\"period\":\"FullTime\",\"blocked_outcomes\":[\"1\"],");
        var batch = service().buildBatch("batch-import-blocked", raw, "artifact:blocked", "v1", CAPTURED, IMPORTED);
        assertEquals(EuropeanOddsImportStatus.PARTIAL, batch.status());
        assertTrue(batch.quotes().stream().noneMatch(q -> q.outcomeKey().equals("1")));
        assertTrue(batch.issues().stream().anyMatch(i -> i.code().equals("SOURCE_OUTCOME_BLOCKED")
                && i.sourceMatchId().equals("source-77")));
    }

    @Test void legacyArchiveJsonWithoutStatusAndIssuesUsesBackwardCompatibleDefaults() throws Exception {
        String raw = payload("Known Book", true);
        var batch = service().buildBatch("batch-legacy-source", raw, "artifact:legacy", "v1", CAPTURED, IMPORTED);
        ObjectNode legacyJson = mapper.valueToTree(batch);
        legacyJson.remove("status");
        legacyJson.remove("issues");

        var restored = mapper.treeToValue(legacyJson, EuropeanOddsImportBatch.class);
        assertEquals(EuropeanOddsImportStatus.ACCEPTED, restored.status());
        assertTrue(restored.issues().isEmpty());
        assertEquals(batch.quotes().stream().map(EuropeanOddsQuoteRecord::quoteId).toList(),
                restored.quotes().stream().map(EuropeanOddsQuoteRecord::quoteId).toList());
        assertEquals(batch.quotes().size(), restored.quotes().size());
        for (int i = 0; i < batch.quotes().size(); i++) {
            assertEquals(0, batch.quotes().get(i).odds().compareTo(restored.quotes().get(i).odds()),
                    "legacy JSON round-trip must preserve the numeric odds value");
            assertEquals(batch.quotes().get(i).quoteType(), restored.quotes().get(i).quoteType());
            assertEquals(batch.quotes().get(i).outcomeKey(), restored.quotes().get(i).outcomeKey());
        }
        assertEquals(batch.sourcePayloadSha256(), restored.sourcePayloadSha256());
        assertEquals(batch.rawPayloadJson(), restored.rawPayloadJson());
    }

    @Test void rejectedBatchCannotContainQuotes() {
        var issue = new EuropeanOddsImportIssue("REJECTED", "Rejected fixture", "", "",
                EuropeanOddsImportIssue.Severity.ERROR);
        String raw = payload("Known Book", true);
        var accepted = service().buildBatch("batch-rejected-guard-source", raw, "artifact:guard", "v1", CAPTURED, IMPORTED);
        assertThrows(IllegalArgumentException.class, () -> new EuropeanOddsImportBatch(
                "batch-rejected-guard", "OddsHarvester", "v1", IMPORTED, CAPTURED,
                "artifact:guard", accepted.sourcePayloadSha256(), raw, accepted.quotes(),
                EuropeanOddsImportStatus.REJECTED, java.util.List.of(issue)));
    }

    @Test void identicalInputProducesStableQuoteIds() {
        String raw = payload("Known Book", true);
        var first = service().buildBatch("batch-stable-a", raw, "artifact", "v1", CAPTURED, IMPORTED);
        var second = service().buildBatch("batch-stable-b", raw, "artifact", "v1", CAPTURED, IMPORTED);
        assertEquals(first.quotes().stream().map(EuropeanOddsQuoteRecord::quoteId).toList(),
                second.quotes().stream().map(EuropeanOddsQuoteRecord::quoteId).toList());
    }

    @Test void knownBookmakerWithOneInvalidOutcomeIsPersistedAsPartial() {
        String raw = payload("Known Book", true).replace("\"X\":\"3.20\"", "\"X\":\"invalid\"");
        var batch = service().buildBatch("batch-import-partial", raw, "artifact:partial", "v1", CAPTURED, IMPORTED);
        assertEquals(EuropeanOddsImportStatus.PARTIAL, batch.status());
        assertFalse(batch.quotes().isEmpty());
        assertTrue(batch.issues().stream().anyMatch(i -> i.code().equals("SOURCE_INVALID_CURRENT_ODDS_X")));
        assertTrue(batch.quotes().stream().noneMatch(q -> q.quoteType() == EuropeanOddsQuoteType.CURRENT
                && q.outcomeKey().equals("X")));
    }


    @Test void conflictingDuplicateObservationsAreAllExcludedIncludingLaterMatchingRows() {
        String raw = """
                [{
                  "event_id":"source-77",
                  "1x2_market":[
                    {"bookmaker_name":"Known Book","period":"FullTime","1":"2.10","X":"3.20","2":"3.60"},
                    {"bookmaker_name":"Known Book","period":"FullTime","1":"2.20","X":"3.30","2":"3.70"},
                    {"bookmaker_name":"Known Book","period":"FullTime","1":"2.10","X":"3.20","2":"3.60"}
                  ]
                }]
                """;
        var batch = service().buildBatch("batch-conflicting-observations", raw,
                "artifact:conflicts", "v1", CAPTURED, IMPORTED);
        assertEquals(EuropeanOddsImportStatus.REJECTED, batch.status());
        assertTrue(batch.quotes().isEmpty(),
                "neither the first value nor a later matching duplicate may survive a conflict");
        assertEquals(3, batch.issues().stream()
                .filter(i -> i.code().equals("CONFLICTING_DUPLICATE_OBSERVATION")).count());
    }

    @Test void unknownMarketPeriodIsExcluded() {
        String raw = payload("Known Book", true).replace("\"period\":\"FullTime\"",
                "\"period\":\"UnrecognizedPeriod\"");
        var batch = service().buildBatch("batch-unknown-period", raw,
                "artifact:unknown-period", "v1", CAPTURED, IMPORTED);
        assertEquals(EuropeanOddsImportStatus.REJECTED, batch.status());
        assertTrue(batch.quotes().isEmpty());
        assertTrue(batch.issues().stream().anyMatch(i -> i.code().equals("MARKET_PERIOD_UNKNOWN")));
    }

    @Test void totalsMarketWithoutExplicitLineIsExcluded() {
        String raw = """
                [{
                  "event_id":"source-77",
                  "over_under_market":[{
                    "bookmaker_name":"Known Book","period":"FullTime",
                    "submarket_name":"Total Goals",
                    "odds_over":"1.90","odds_under":"1.90"
                  }]
                }]
                """;
        var batch = service().buildBatch("batch-missing-line", raw,
                "artifact:missing-line", "v1", CAPTURED, IMPORTED);
        assertEquals(EuropeanOddsImportStatus.REJECTED, batch.status());
        assertTrue(batch.quotes().isEmpty());
        assertTrue(batch.issues().stream().anyMatch(i -> i.code().equals("MARKET_LINE_MISSING")));
    }

    @Test void malformedBlockedOutcomesExcludeTheEntireMarket() {
        String raw = payload("Known Book", true)
                .replace("\"period\":\"FullTime\",",
                        "\"period\":\"FullTime\",\"blocked_outcomes\":{\"1\":true},");
        var batch = service().buildBatch("batch-malformed-blocked", raw,
                "artifact:malformed-blocked", "v1", CAPTURED, IMPORTED);
        assertEquals(EuropeanOddsImportStatus.REJECTED, batch.status());
        assertTrue(batch.quotes().isEmpty());
        assertTrue(batch.issues().stream().anyMatch(i -> i.code().equals("SOURCE_BLOCKED_OUTCOMES_INVALID")));
    }

    @Test void bookmakerMarketNormalizesOutcomeIterationOrderAcrossInputMapOrders() {
        Map<String, EuropeanOddsOutcome> firstOrder = new LinkedHashMap<>();
        firstOrder.put("X", new EuropeanOddsOutcome("X", "X", null, null, java.util.List.of(), false));
        firstOrder.put("2", new EuropeanOddsOutcome("2", "2", null, null, java.util.List.of(), false));
        firstOrder.put("1", new EuropeanOddsOutcome("1", "1", null, null, java.util.List.of(), false));

        Map<String, EuropeanOddsOutcome> secondOrder = new LinkedHashMap<>();
        secondOrder.put("1", firstOrder.get("1"));
        secondOrder.put("2", firstOrder.get("2"));
        secondOrder.put("X", firstOrder.get("X"));

        var first = new EuropeanBookmakerMarket("1x2_market", "Known Book", "known-book",
                OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "", null,
                firstOrder, java.util.List.of(), "{}");
        var second = new EuropeanBookmakerMarket("1x2_market", "Known Book", "known-book",
                OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "", null,
                secondOrder, java.util.List.of(), "{}");

        assertEquals(java.util.List.of("1", "2", "X"), first.outcomes().keySet().stream().toList());
        assertEquals(first.outcomes().keySet().stream().toList(),
                second.outcomes().keySet().stream().toList());
    }

}
