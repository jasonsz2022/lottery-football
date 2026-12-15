package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.*;
import com.eason.worldcup.integration.oddsharvester.persistence.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.eason.worldcup.model.MatchSchedule;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class EuropeanOddsQuoteQueryServiceTest {
    @TempDir Path directory;

    private EuropeanOddsQuoteRecord quote(
            String id, String applicationMatchId, String sourceMatchId, String bookmakerId,
            OddsMarketType market, OddsPeriod period, String outcome,
            EuropeanOddsQuoteType type, String rawTime, Instant capturedAt) {
        var bookmaker = new EuropeanBookmakerIdentity(bookmakerId, bookmakerId, bookmakerId, "", "registry-v1");
        EuropeanOddsSourceTimestamp timestamp = rawTime == null ? null
                : new EuropeanOddsTimestampParser(Set.of("UTC")).parse(rawTime, "UTC");
        return new EuropeanOddsQuoteRecord(id, applicationMatchId, sourceMatchId, bookmaker,
                "market-" + market.name(), market, period, "", outcome, type,
                new BigDecimal("2.10"), timestamp, capturedAt, "payload.json", "{}");
    }

    private EuropeanOddsImportBatch batch(String id, Instant capturedAt, List<EuropeanOddsQuoteRecord> quotes) {
        return batch(id, capturedAt, quotes, "{\"batch\":\"" + id + "\"}");
    }

    private EuropeanOddsImportBatch batch(
            String id, Instant capturedAt, List<EuropeanOddsQuoteRecord> quotes, String rawPayload) {
        return new EuropeanOddsImportBatch(id, "OddsHarvester", "test-version",
                capturedAt.plusSeconds(1), capturedAt, "payload-" + id + ".json", "",
                rawPayload, quotes);
    }

    private EuropeanOddsBatchArchive archive() {
        return new EuropeanOddsBatchArchive(new ObjectMapper(), directory);
    }


    private EuropeanOddsQuoteQueryService associatedService() {
        var projection = new EuropeanOddsMatchAssociationProjection(new OddsHarvesterMatchMatcher());
        return new EuropeanOddsQuoteQueryService(archive(),
                new OddsHarvesterJsonAdapter(new ObjectMapper()), projection);
    }

    private MatchSchedule schedule() {
        var schedule = new MatchSchedule();
        schedule.setMatchId("APP-1");
        schedule.setMatchDate(LocalDate.parse("2026-01-04"));
        schedule.setHomeTeamEn("Manchester City");
        schedule.setAwayTeamEn("Chelsea");
        return schedule;
    }

    private String sourcePayload(String homeTeam) {
        return """
                [{"event_id":"SRC-1","league_name":"Premier League","season":"2025-2026",
                  "home_team":"%s","away_team":"Chelsea","match_date":"2026-01-04 17:30:00 UTC"}]
                """.formatted(homeTeam);
    }
    @Test
    void reconstructsQueryableQuotesAfterCreatingFreshArchiveAndService() throws Exception {
        Instant captured = Instant.parse("2026-01-01T11:00:00Z");
        archive().append(batch("batch-001", captured, List.of(quote(
                "quote-001", "APP-1", "SRC-1", "bookmaker:betclic",
                OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "1",
                EuropeanOddsQuoteType.OPENING, "2026-01-01T10:00:00Z", captured))));

        var restartedService = new EuropeanOddsQuoteQueryService(archive());
        var result = restartedService.query(EuropeanOddsQuoteQuery.forApplicationMatch("APP-1"));

        assertEquals(1, result.size());
        assertEquals("batch-001", result.get(0).batchId());
        assertEquals("quote-001", result.get(0).quote().quoteId());
        assertEquals(Instant.parse("2026-01-01T10:00:00Z"), result.get(0).normalizedSourceTime());
    }

    @Test
    void filtersBySourceMatchBookmakerMarketPeriodOutcomeAndQuoteType() throws Exception {
        Instant captured = Instant.parse("2026-01-01T11:00:00Z");
        var quotes = List.of(
                quote("q1", "APP-1", "SRC-1", "bookmaker:betclic", OddsMarketType.ONE_X_TWO,
                        OddsPeriod.FULL_TIME, "1", EuropeanOddsQuoteType.OPENING,
                        "2026-01-01T10:00:00Z", captured),
                quote("q2", "APP-1", "SRC-1", "bookmaker:bwin", OddsMarketType.ONE_X_TWO,
                        OddsPeriod.FULL_TIME, "X", EuropeanOddsQuoteType.HISTORY,
                        "2026-01-01T10:01:00Z", captured),
                quote("q3", "APP-1", "SRC-2", "bookmaker:betclic", OddsMarketType.OVER_UNDER,
                        OddsPeriod.FIRST_HALF, "OVER", EuropeanOddsQuoteType.CURRENT,
                        null, captured));
        archive().append(batch("batch-002", captured, quotes));
        var service = new EuropeanOddsQuoteQueryService(archive());

        var result = service.query(new EuropeanOddsQuoteQuery("APP-1", "SRC-1",
                "bookmaker:betclic", OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME,
                "1", EuropeanOddsQuoteType.OPENING, null, null));

        assertEquals(List.of("q1"), result.stream().map(o -> o.quote().quoteId()).toList());
        assertEquals(1, service.query(EuropeanOddsQuoteQuery.forSourceMatch("SRC-2")).size());
    }

    @Test
    void retainsUnresolvedTimestampButExcludesItFromSourceTimeRangeQueries() throws Exception {
        Instant captured = Instant.parse("2026-01-01T11:00:00Z");
        var unresolved = new EuropeanOddsQuoteRecord("unresolved", "APP-1", "SRC-1",
                new EuropeanBookmakerIdentity("bookmaker:unibet", "Unibet", "Unibet", "", "registry-v1"),
                "1x2", OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "", "1",
                EuropeanOddsQuoteType.OPENING, new BigDecimal("2.10"),
                EuropeanOddsSourceTimestamp.unresolved("2026-01-01T10:00:00", ""),
                captured, "payload.json", "{}");
        archive().append(batch("batch-003", captured, List.of(unresolved)));
        var service = new EuropeanOddsQuoteQueryService(archive());

        assertEquals(1, service.query(EuropeanOddsQuoteQuery.forApplicationMatch("APP-1")).size());
        assertTrue(service.query(new EuropeanOddsQuoteQuery("APP-1", null, null, null, null,
                null, null, Instant.parse("2026-01-01T09:00:00Z"),
                Instant.parse("2026-01-01T12:00:00Z"))).isEmpty());
    }

    @Test
    void ordersByVerifiedSourceTimeThenCaptureTimeAndStableIdentity() throws Exception {
        Instant captured = Instant.parse("2026-01-01T11:00:00Z");
        archive().append(batch("batch-z", captured, List.of(quote(
                "q-late", "APP-1", "SRC-1", "bookmaker:a", OddsMarketType.ONE_X_TWO,
                OddsPeriod.FULL_TIME, "1", EuropeanOddsQuoteType.HISTORY,
                "2026-01-01T10:02:00Z", captured))));
        archive().append(batch("batch-a", captured, List.of(quote(
                "q-early", "APP-1", "SRC-1", "bookmaker:b", OddsMarketType.ONE_X_TWO,
                OddsPeriod.FULL_TIME, "1", EuropeanOddsQuoteType.HISTORY,
                "2026-01-01T10:01:00Z", captured))));
        var service = new EuropeanOddsQuoteQueryService(archive());

        assertEquals(List.of("q-early", "q-late"), service.query(
                EuropeanOddsQuoteQuery.forApplicationMatch("APP-1"))
                .stream().map(o -> o.quote().quoteId()).toList());
    }


    @Test
    void sourceTimeRangeIncludesFromBoundaryAndExcludesToBoundary() throws Exception {
        Instant captured = Instant.parse("2026-01-01T12:00:00Z");
        archive().append(batch("batch-time-boundaries", captured, List.of(
                quote("q-from", "APP-1", "SRC-1", "bookmaker:a", OddsMarketType.ONE_X_TWO,
                        OddsPeriod.FULL_TIME, "1", EuropeanOddsQuoteType.CURRENT,
                        "2026-01-01T10:00:00Z", captured),
                quote("q-middle", "APP-1", "SRC-1", "bookmaker:b", OddsMarketType.ONE_X_TWO,
                        OddsPeriod.FULL_TIME, "X", EuropeanOddsQuoteType.CURRENT,
                        "2026-01-01T10:30:00Z", captured),
                quote("q-to", "APP-1", "SRC-1", "bookmaker:c", OddsMarketType.ONE_X_TWO,
                        OddsPeriod.FULL_TIME, "2", EuropeanOddsQuoteType.CURRENT,
                        "2026-01-01T11:00:00Z", captured))));
        var service = new EuropeanOddsQuoteQueryService(archive());

        var result = service.query(new EuropeanOddsQuoteQuery(
                "APP-1", null, null, null, null, null, null,
                Instant.parse("2026-01-01T10:00:00Z"),
                Instant.parse("2026-01-01T11:00:00Z")));

        assertEquals(List.of("q-from", "q-middle"),
                result.stream().map(row -> row.quote().quoteId()).toList());
    }

    @Test
    void failsClosedWhenAnyArchiveBatchIsCorrupt() throws Exception {
        Instant captured = Instant.parse("2026-01-01T11:00:00Z");
        archive().append(batch("batch-good", captured, List.of(quote(
                "q-good", "APP-1", "SRC-1", "bookmaker:a", OddsMarketType.ONE_X_TWO,
                OddsPeriod.FULL_TIME, "1", EuropeanOddsQuoteType.CURRENT, null, captured))));
        Files.writeString(directory.resolve("batch-corrupt.json"), "{not-json");

        var service = new EuropeanOddsQuoteQueryService(archive());
        assertThrows(Exception.class, () -> service.query(
                EuropeanOddsQuoteQuery.forApplicationMatch("APP-1")));
    }

    @Test
    void rejectsEmptyAndInvalidTimeRangeQueries() {
        assertThrows(IllegalArgumentException.class, () -> new EuropeanOddsQuoteQuery(
                null, null, null, null, null, null, null, null, null));
        assertThrows(IllegalArgumentException.class, () -> new EuropeanOddsQuoteQuery(
                null, null, null, null, null, null, null,
                Instant.parse("2026-01-02T00:00:00Z"), Instant.parse("2026-01-01T00:00:00Z")));
    }

    @Test
    void queryAssociatedRebuildsSourceEventsFromEachArchivedBatchAndPreservesLegacyQuery() throws Exception {
        Instant captured = Instant.parse("2026-01-04T18:00:00Z");
        archive().append(batch("batch-associated", captured, List.of(quote(
                "q-associated", "", "SRC-1", "bookmaker:test", OddsMarketType.ONE_X_TWO,
                OddsPeriod.FULL_TIME, "1", EuropeanOddsQuoteType.CURRENT, null, captured)),
                sourcePayload("Manchester City")));

        var service = associatedService();
        var legacy = service.query(EuropeanOddsQuoteQuery.forSourceMatch("SRC-1"));
        var associated = service.queryAssociated(
                EuropeanOddsQuoteQuery.forSourceMatch("SRC-1"), List.of(schedule()));

        assertEquals(1, legacy.size());
        assertEquals("q-associated", legacy.get(0).quote().quoteId());
        assertEquals(1, associated.size());
        assertEquals(EuropeanOddsMatchAssociationProjection.Status.MATCHED, associated.get(0).status());
        assertEquals("APP-1", associated.get(0).applicationMatchId());
        assertEquals(legacy.get(0), associated.get(0).observation());
    }

    @Test
    void queryAssociatedFiltersByProjectedApplicationMatchIdWhenRawQuoteIdIsBlank() throws Exception {
        Instant captured = Instant.parse("2026-01-04T18:00:00Z");
        archive().append(batch("batch-projected-app-id", captured, List.of(quote(
                "q-projected-app-id", "", "SRC-1", "bookmaker:test", OddsMarketType.ONE_X_TWO,
                OddsPeriod.FULL_TIME, "1", EuropeanOddsQuoteType.CURRENT, null, captured)),
                sourcePayload("Manchester City")));

        var associated = associatedService().queryAssociated(
                EuropeanOddsQuoteQuery.forApplicationMatch("APP-1"), List.of(schedule()));

        assertEquals(1, associated.size());
        assertEquals(EuropeanOddsMatchAssociationProjection.Status.MATCHED, associated.get(0).status());
        assertEquals("APP-1", associated.get(0).applicationMatchId());
        assertEquals("", associated.get(0).observation().quote().applicationMatchId());
    }

    @Test
    void queryAssociatedAcceptsConsistentSourceIdentityRepeatedAcrossBatches() throws Exception {
        Instant captured = Instant.parse("2026-01-04T18:00:00Z");
        archive().append(batch("batch-associated-a", captured, List.of(quote(
                "q-associated-a", "", "SRC-1", "bookmaker:a", OddsMarketType.ONE_X_TWO,
                OddsPeriod.FULL_TIME, "1", EuropeanOddsQuoteType.CURRENT, null, captured)),
                sourcePayload("Manchester City")));
        archive().append(batch("batch-associated-b", captured, List.of(quote(
                "q-associated-b", "", "SRC-1", "bookmaker:b", OddsMarketType.ONE_X_TWO,
                OddsPeriod.FULL_TIME, "1", EuropeanOddsQuoteType.CURRENT, null, captured)),
                sourcePayload("Manchester City")));

        var associated = associatedService().queryAssociated(
                EuropeanOddsQuoteQuery.forSourceMatch("SRC-1"), List.of(schedule()));

        assertEquals(2, associated.size());
        assertTrue(associated.stream().allMatch(row ->
                row.status() == EuropeanOddsMatchAssociationProjection.Status.MATCHED));
        assertTrue(associated.stream().allMatch(row -> row.applicationMatchId().equals("APP-1")));
    }

    @Test
    void queryAssociatedQuarantinesConflictingIdentityFoundInAnotherBatch() throws Exception {
        Instant captured = Instant.parse("2026-01-04T18:00:00Z");
        archive().append(batch("batch-conflict-a", captured, List.of(quote(
                "q-conflict-a", "", "SRC-1", "bookmaker:a", OddsMarketType.ONE_X_TWO,
                OddsPeriod.FULL_TIME, "1", EuropeanOddsQuoteType.CURRENT, null, captured)),
                sourcePayload("Manchester City")));
        archive().append(batch("batch-conflict-b", captured, List.of(quote(
                "q-conflict-b", "", "SRC-1", "bookmaker:b", OddsMarketType.ONE_X_TWO,
                OddsPeriod.FULL_TIME, "1", EuropeanOddsQuoteType.CURRENT, null, captured)),
                sourcePayload("Arsenal")));

        var associated = associatedService().queryAssociated(
                EuropeanOddsQuoteQuery.forSourceMatch("SRC-1"), List.of(schedule()));

        assertEquals(2, associated.size());
        assertTrue(associated.stream().allMatch(row ->
                row.status() == EuropeanOddsMatchAssociationProjection.Status.DUPLICATE_SOURCE_EVENT_ID));
        assertTrue(associated.stream().allMatch(row -> row.applicationMatchId().isBlank()));
        assertTrue(associated.stream().allMatch(row ->
                row.reason().equals("SOURCE_EVENT_ID_HAS_CONFLICTING_FIXTURE_IDENTITIES")));
    }

    @Test
    void queryAssociatedKeepsReferenceOnlyBatchAsMissingSourceEvent() throws Exception {
        Instant captured = Instant.parse("2026-01-04T18:00:00Z");
        var referenceOnly = new EuropeanOddsImportBatch("batch-reference-only", "OddsHarvester",
                "test-version", captured.plusSeconds(1), captured, "external-payload.json", "",
                "", List.of(quote("q-reference-only", "", "SRC-1", "bookmaker:a",
                        OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "1",
                        EuropeanOddsQuoteType.CURRENT, null, captured)));
        archive().append(referenceOnly);

        var associated = associatedService().queryAssociated(
                EuropeanOddsQuoteQuery.forSourceMatch("SRC-1"), List.of(schedule()));

        assertEquals(1, associated.size());
        assertEquals(EuropeanOddsMatchAssociationProjection.Status.MISSING_SOURCE_EVENT,
                associated.get(0).status());
        assertTrue(associated.get(0).applicationMatchId().isBlank());
        assertEquals("q-reference-only", associated.get(0).observation().quote().quoteId());
    }

    @Test
    void queryAssociatedFailsClosedWhenStoredSourcePayloadIsMalformed() throws Exception {
        Instant captured = Instant.parse("2026-01-04T18:00:00Z");
        archive().append(batch("batch-malformed-source", captured, List.of(quote(
                "q-malformed-source", "", "SRC-1", "bookmaker:a", OddsMarketType.ONE_X_TWO,
                OddsPeriod.FULL_TIME, "1", EuropeanOddsQuoteType.CURRENT, null, captured)), "{not-json"));

        assertThrows(java.io.IOException.class, () -> associatedService().queryAssociated(
                EuropeanOddsQuoteQuery.forSourceMatch("SRC-1"), List.of(schedule())));
    }

    @Test
    void queryAssociatedRequiresAssociationDependenciesWithoutChangingLegacyConstructor() throws Exception {
        Instant captured = Instant.parse("2026-01-04T18:00:00Z");
        archive().append(batch("batch-no-dependencies", captured, List.of(quote(
                "q-no-dependencies", "", "SRC-1", "bookmaker:a", OddsMarketType.ONE_X_TWO,
                OddsPeriod.FULL_TIME, "1", EuropeanOddsQuoteType.CURRENT, null, captured))));
        var legacyService = new EuropeanOddsQuoteQueryService(archive());

        assertEquals(1, legacyService.query(EuropeanOddsQuoteQuery.forSourceMatch("SRC-1")).size());
        assertThrows(IllegalStateException.class, () -> legacyService.queryAssociated(
                EuropeanOddsQuoteQuery.forSourceMatch("SRC-1"), List.of(schedule())));
    }

}
