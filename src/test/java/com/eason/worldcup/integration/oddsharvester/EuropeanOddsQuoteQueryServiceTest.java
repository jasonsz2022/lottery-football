package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.*;
import com.eason.worldcup.integration.oddsharvester.persistence.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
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
                "market-" + market.name(), market, period,
                (market == OddsMarketType.OVER_UNDER || market == OddsMarketType.ASIAN_HANDICAP) ? "2.5" : "",
                outcome, type,
                new BigDecimal("2.10"), timestamp, capturedAt, "payload.json", "{}");
    }

    private EuropeanOddsImportBatch batch(String id, Instant capturedAt, List<EuropeanOddsQuoteRecord> quotes) {
        return new EuropeanOddsImportBatch(id, "OddsHarvester", "test-version",
                capturedAt.plusSeconds(1), capturedAt, "payload-" + id + ".json", "",
                "{\"batch\":\"" + id + "\"}", quotes);
    }

    private EuropeanOddsBatchArchive archive() {
        return new EuropeanOddsBatchArchive(new ObjectMapper(), directory);
    }

    @Test
    void reconstructsQueryableQuotesAfterCreatingFreshArchiveAndService() throws Exception {
        Instant captured = Instant.parse("2026-01-01T11:00:00Z");
        archive().append(batch("batch-001", captured, List.of(quote(
                "quote-001", "APP-1", "SRC-1", "bookmaker:betclic",
                OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "1",
                EuropeanOddsQuoteType.OPENING, "2026-01-01T10:00:00Z", captured))));

        var restartedService = new EuropeanOddsQuoteQueryService(archive());
        var result = restartedService.query(EuropeanOddsQuoteQuery.forSourceMatch("SRC-1"));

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

        var result = service.query(new EuropeanOddsQuoteQuery(null, "SRC-1",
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

        assertEquals(1, service.query(EuropeanOddsQuoteQuery.forSourceMatch("SRC-1")).size());
        assertTrue(service.query(new EuropeanOddsQuoteQuery(null, "SRC-1", null, null, null,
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
                EuropeanOddsQuoteQuery.forSourceMatch("SRC-1"))
                .stream().map(o -> o.quote().quoteId()).toList());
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
                EuropeanOddsQuoteQuery.forSourceMatch("SRC-1")));
    }

    @Test
    void rejectsApplicationMatchFilteringWithoutScheduleEvidence() {
        var service = new EuropeanOddsQuoteQueryService(archive());
        assertThrows(IllegalArgumentException.class, () -> service.query(
                EuropeanOddsQuoteQuery.forApplicationMatch("APP-UNVERIFIED")));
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
    void scheduleAwareQueryAssociatesUnlinkedQuoteBeforeFilteringByApplicationMatch() throws Exception {
        Instant captured = Instant.parse("2026-01-04T18:00:00Z");
        var quote = quote("q-associated", "", "SRC-ASSOC", "bookmaker:betclic",
                OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "1",
                EuropeanOddsQuoteType.OPENING, "2026-01-04T09:30:00Z", captured);
        String rawPayload = "[{\"event_id\":\"SRC-ASSOC\","
                + "\"league_name\":\"Premier League\","
                + "\"season\":\"2025-2026\","
                + "\"home_team\":\"Manchester City\","
                + "\"away_team\":\"Chelsea\","
                + "\"match_date\":\"2026-01-04 09:30:00 UTC\","
                + "\"1x2_market\":[]}]";
        var batch = new EuropeanOddsImportBatch("batch-associated", "OddsHarvester", "test-version",
                captured.plusSeconds(1), captured, "payload-associated.json", "", rawPayload, List.of(quote));
        archive().append(batch);

        var schedule = new com.eason.worldcup.model.MatchSchedule();
        schedule.setMatchId("APP-ASSOC");
        schedule.setMatchDate(java.time.LocalDate.parse("2026-01-04"));
        schedule.setHomeTeamEn("Manchester City");
        schedule.setAwayTeamEn("Chelsea");
        schedule.setKickoffTime(java.time.LocalTime.of(17, 30));

        var service = new EuropeanOddsQuoteQueryService(archive());
        var result = service.query(EuropeanOddsQuoteQuery.forApplicationMatch("APP-ASSOC"),
                List.of(schedule));

        assertEquals(1, result.size());
        assertEquals("q-associated", result.get(0).quote().quoteId());
        var detailed = service.queryWithAssociations(
                EuropeanOddsQuoteQuery.forSourceMatch("SRC-ASSOC"), List.of(schedule));
        assertEquals(1, detailed.size());
        assertEquals(EuropeanOddsMatchAssociationProjection.Status.MATCHED, detailed.get(0).status());
        assertEquals("APP-ASSOC", detailed.get(0).applicationMatchId());
        assertEquals("EXACT_DATE_KICKOFF_AND_HOME_AWAY_TEAM_MATCH", detailed.get(0).reason());
        assertEquals("", result.get(0).quote().applicationMatchId(),
                "the query must not mutate the immutable archived quote");
    }

    @Test
    void scheduleAwareQueryDoesNotAssociateWhenKickoffDiffersAndKeepsSourceQueryable() throws Exception {
        Instant captured = Instant.parse("2026-01-04T18:00:00Z");
        var quote = quote("q-kickoff-mismatch", "", "SRC-MISMATCH", "bookmaker:betclic",
                OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "1",
                EuropeanOddsQuoteType.OPENING, "2026-01-04T09:31:00Z", captured);
        String rawPayload = "[{\"event_id\":\"SRC-MISMATCH\","
                + "\"home_team\":\"Manchester City\","
                + "\"away_team\":\"Chelsea\","
                + "\"match_date\":\"2026-01-04 09:31:00 UTC\","
                + "\"1x2_market\":[]}]";
        archive().append(new EuropeanOddsImportBatch("batch-mismatch", "OddsHarvester", "test-version",
                captured.plusSeconds(1), captured, "payload-mismatch.json", "", rawPayload, List.of(quote)));

        var schedule = new com.eason.worldcup.model.MatchSchedule();
        schedule.setMatchId("APP-MISMATCH");
        schedule.setMatchDate(java.time.LocalDate.parse("2026-01-04"));
        schedule.setHomeTeamEn("Manchester City");
        schedule.setAwayTeamEn("Chelsea");
        schedule.setKickoffTime(java.time.LocalTime.of(17, 30));

        var service = new EuropeanOddsQuoteQueryService(archive());
        assertTrue(service.query(EuropeanOddsQuoteQuery.forApplicationMatch("APP-MISMATCH"),
                List.of(schedule)).isEmpty());
        assertEquals(1, service.query(EuropeanOddsQuoteQuery.forSourceMatch("SRC-MISMATCH"),
                List.of(schedule)).size());
        var detailed = service.queryWithAssociations(
                EuropeanOddsQuoteQuery.forSourceMatch("SRC-MISMATCH"), List.of(schedule));
        assertEquals(EuropeanOddsMatchAssociationProjection.Status.NO_MATCH, detailed.get(0).status());
        assertEquals("KICKOFF_TIME_MISMATCH_FOR_DATE_AND_HOME_AWAY_TEAMS", detailed.get(0).reason());
    }


    @Test
    void pushesQuoteFiltersBeforeAssociationButStillDetectsCrossBatchFixtureConflicts() throws Exception {
        Instant captured = Instant.parse("2026-01-04T18:00:00Z");
        var selected = quote("q-selected", "", "SRC-CONFLICT", "bookmaker:target",
                OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "1",
                EuropeanOddsQuoteType.OPENING, "2026-01-04T17:00:00Z", captured);
        var filteredOut = quote("q-filtered", "", "SRC-OTHER", "bookmaker:other",
                OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "1",
                EuropeanOddsQuoteType.OPENING, "2026-01-04T17:00:00Z", captured);
        var conflictInOtherBatch = quote("q-conflict", "", "SRC-CONFLICT", "bookmaker:other",
                OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "1",
                EuropeanOddsQuoteType.OPENING, "2026-01-04T17:00:00Z", captured);

        String firstPayload = "[{\"event_id\":\"SRC-CONFLICT\","
                + "\"home_team\":\"Manchester City\",\"away_team\":\"Chelsea\","
                + "\"match_date\":\"2026-01-04 17:30:00 UTC\"},"
                + "{\"event_id\":\"SRC-OTHER\",\"home_team\":\"Arsenal\","
                + "\"away_team\":\"Liverpool\",\"match_date\":\"2026-01-04 17:30:00 UTC\"}]";
        String secondPayload = "[{\"event_id\":\"SRC-CONFLICT\","
                + "\"home_team\":\"Arsenal\",\"away_team\":\"Chelsea\","
                + "\"match_date\":\"2026-01-04 17:30:00 UTC\"}]";
        archive().append(new EuropeanOddsImportBatch("batch-filter-one", "OddsHarvester", "test-version",
                captured.plusSeconds(1), captured, "payload-one.json", "", firstPayload,
                List.of(selected, filteredOut)));
        archive().append(new EuropeanOddsImportBatch("batch-filter-two", "OddsHarvester", "test-version",
                captured.plusSeconds(1), captured, "payload-two.json", "", secondPayload,
                List.of(conflictInOtherBatch)));

        var schedule = new com.eason.worldcup.model.MatchSchedule();
        schedule.setMatchId("APP-CONFLICT");
        schedule.setMatchDate(java.time.LocalDate.parse("2026-01-04"));
        schedule.setHomeTeamEn("Manchester City");
        schedule.setAwayTeamEn("Chelsea");
        schedule.setKickoffTime(java.time.LocalTime.of(17, 30));

        var result = new EuropeanOddsQuoteQueryService(archive()).queryWithAssociations(
                new EuropeanOddsQuoteQuery(null, null, "bookmaker:target", null, null,
                        null, null, null, null), List.of(schedule));

        assertEquals(1, result.size(), "non-matching bookmaker quotes must be filtered before projection");
        assertEquals("q-selected", result.get(0).observation().quote().quoteId());
        assertEquals(EuropeanOddsMatchAssociationProjection.Status.DUPLICATE_SOURCE_EVENT_ID,
                result.get(0).status(),
                "the same source ID in another batch must still participate in conflict detection");
        assertEquals("SOURCE_EVENT_ID_HAS_CONFLICTING_FIXTURE_IDENTITIES", result.get(0).reason());
        assertEquals("{}", result.get(0).observation().quote().rawQuoteJson());
    }

    @Test
    void detailedScheduleAwareQueryReturnsEveryAssociationClassification() throws Exception {
        Instant captured = Instant.parse("2026-01-04T18:00:00Z");
        List<EuropeanOddsQuoteRecord> quotes = List.of(
                quote("q-ambiguous", "", "SRC-AMBIG", "bookmaker:test",
                        OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "1",
                        EuropeanOddsQuoteType.CURRENT, null, captured),
                quote("q-no-match", "", "SRC-NONE", "bookmaker:test",
                        OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "1",
                        EuropeanOddsQuoteType.CURRENT, null, captured),
                quote("q-invalid", "", "SRC-INVALID", "bookmaker:test",
                        OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "1",
                        EuropeanOddsQuoteType.CURRENT, null, captured),
                quote("q-missing", "", "SRC-MISSING", "bookmaker:test",
                        OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "1",
                        EuropeanOddsQuoteType.CURRENT, null, captured),
                quote("q-duplicate", "", "SRC-DUP", "bookmaker:test",
                        OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "1",
                        EuropeanOddsQuoteType.CURRENT, null, captured));
        String rawPayload = "["
                + "{\"event_id\":\"SRC-AMBIG\",\"home_team\":\"Manchester City\","
                + "\"away_team\":\"Chelsea\",\"match_date\":\"2026-01-05 09:30:00 UTC\"},"
                + "{\"event_id\":\"SRC-NONE\",\"home_team\":\"Manchester City\","
                + "\"away_team\":\"Chelsea\",\"match_date\":\"2026-01-06 17:30:00 UTC\"},"
                + "{\"event_id\":\"SRC-INVALID\",\"home_team\":\"Manchester City\","
                + "\"away_team\":\"Chelsea\",\"match_date\":\"not-a-date\"},"
                + "{\"event_id\":\"SRC-DUP\",\"home_team\":\"Manchester City\","
                + "\"away_team\":\"Chelsea\",\"match_date\":\"2026-01-04 17:30:00 UTC\"},"
                + "{\"event_id\":\"SRC-DUP\",\"home_team\":\"Manchester City\","
                + "\"away_team\":\"Chelsea\",\"match_date\":\"2026-01-04 17:30:00 UTC\"}"
                + "]";
        archive().append(new EuropeanOddsImportBatch("batch-classifications", "OddsHarvester",
                "test-version", captured.plusSeconds(1), captured, "payload-classifications.json",
                "", rawPayload, quotes));

        var ambiguousOne = new com.eason.worldcup.model.MatchSchedule();
        ambiguousOne.setMatchId("APP-AMBIG-1");
        ambiguousOne.setMatchDate(java.time.LocalDate.parse("2026-01-05"));
        ambiguousOne.setHomeTeamEn("Manchester City");
        ambiguousOne.setAwayTeamEn("Chelsea");
        ambiguousOne.setKickoffTime(java.time.LocalTime.of(17, 30));
        var ambiguousTwo = new com.eason.worldcup.model.MatchSchedule();
        ambiguousTwo.setMatchId("APP-AMBIG-2");
        ambiguousTwo.setMatchDate(java.time.LocalDate.parse("2026-01-05"));
        ambiguousTwo.setHomeTeamEn("Manchester City");
        ambiguousTwo.setAwayTeamEn("Chelsea");
        ambiguousTwo.setKickoffTime(java.time.LocalTime.of(17, 30));
        var schedules = List.of(ambiguousOne, ambiguousTwo);

        var service = new EuropeanOddsQuoteQueryService(archive());
        var result = service.queryWithAssociations(new EuropeanOddsQuoteQuery(
                null, null, "bookmaker:test", null, null, null, null, null, null), schedules);

        assertEquals(5, result.size());
        var byQuoteId = result.stream().collect(java.util.stream.Collectors.toMap(
                row -> row.observation().quote().quoteId(), row -> row));
        assertEquals(EuropeanOddsMatchAssociationProjection.Status.AMBIGUOUS,
                byQuoteId.get("q-ambiguous").status());
        assertEquals(2, byQuoteId.get("q-ambiguous").candidateMatchIds().size());
        assertEquals(EuropeanOddsMatchAssociationProjection.Status.NO_MATCH,
                byQuoteId.get("q-no-match").status());
        assertEquals(EuropeanOddsMatchAssociationProjection.Status.INVALID_SOURCE_DATE,
                byQuoteId.get("q-invalid").status());
        assertEquals(EuropeanOddsMatchAssociationProjection.Status.MISSING_SOURCE_EVENT,
                byQuoteId.get("q-missing").status());
        assertEquals(EuropeanOddsMatchAssociationProjection.Status.DUPLICATE_SOURCE_EVENT_ID,
                byQuoteId.get("q-duplicate").status());
        assertTrue(result.stream().allMatch(row ->
                row.applicationMatchId().isBlank() && row.observation().quote().rawQuoteJson().equals("{}")));
    }

}
