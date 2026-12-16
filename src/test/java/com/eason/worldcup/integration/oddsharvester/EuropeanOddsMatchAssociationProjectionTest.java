package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.*;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsMatchAssociationProjection;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsQuoteQueryService;
import com.eason.worldcup.model.MatchSchedule;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class EuropeanOddsMatchAssociationProjectionTest {
    private final EuropeanOddsMatchAssociationProjection projection =
            new EuropeanOddsMatchAssociationProjection(new OddsHarvesterMatchMatcher(java.time.ZoneId.of("UTC")));
    private static final Instant CAPTURED = Instant.parse("2026-01-04T18:00:00Z");

    private static EuropeanOddsQuoteQueryService.Observation observation(String sourceId, String quoteId) {
        return observation("batch-1", sourceId, quoteId);
    }

    private static EuropeanOddsQuoteQueryService.Observation observation(
            String batchId, String sourceId, String quoteId) {
        var quote = new EuropeanOddsQuoteRecord(quoteId, "", sourceId,
                new EuropeanBookmakerIdentity("bookmaker:test", "Test", "Test", "", "registry-v1"),
                "1x2", OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "", "1",
                EuropeanOddsQuoteType.CURRENT, new BigDecimal("2.10"), null,
                CAPTURED, "payload.json", "{\"quote\":\"" + quoteId + "\"}");
        return new EuropeanOddsQuoteQueryService.Observation(batchId, quote);
    }

    private static EuropeanOddsMatch source(String id, String kickoff) {
        return new EuropeanOddsMatch(id, "", "Premier League", "2025-2026",
                "Manchester City", "Chelsea", kickoff, "", List.of(), "{\"event\":\"" + id + "\"}");
    }

    private static MatchSchedule schedule(String id, String date) {
        var schedule = new MatchSchedule();
        schedule.setMatchId(id);
        schedule.setMatchDate(LocalDate.parse(date));
        schedule.setHomeTeamEn("Manchester City");
        schedule.setAwayTeamEn("Chelsea");
        schedule.setKickoffTime(java.time.LocalTime.of(17, 30));
        return schedule;
    }

    @Test
    void associatesOnlyUniqueExactMatchAndPreservesEveryObservation() {
        var observations = List.of(
                observation("src-match", "q-matched"),
                observation("src-none", "q-none"),
                observation("src-ambiguous", "q-ambiguous"),
                observation("src-invalid", "q-invalid"),
                observation("src-missing", "q-missing"),
                observation("src-duplicate", "q-duplicate"));
        var sources = List.of(
                source("src-match", "2026-01-04 17:30:00 UTC"),
                source("src-none", "2026-01-06 17:30:00 UTC"),
                source("src-ambiguous", "2026-01-05 17:30:00 UTC"),
                source("src-invalid", "not-a-date"),
                source("src-duplicate", "2026-01-04 17:30:00 UTC"),
                source("src-duplicate", "2026-01-04 17:30:00 UTC"));
        var schedules = List.of(
                schedule("APP-MATCHED", "2026-01-04"),
                schedule("APP-AMBIGUOUS-1", "2026-01-05"),
                schedule("APP-AMBIGUOUS-2", "2026-01-05"));

        var result = projection.project(observations, sources, schedules);

        assertEquals(observations.size(), result.size());
        assertEquals(EuropeanOddsMatchAssociationProjection.Status.MATCHED, result.get(0).status());
        assertEquals("APP-MATCHED", result.get(0).applicationMatchId());
        assertEquals(EuropeanOddsMatchAssociationProjection.Status.NO_MATCH, result.get(1).status());
        assertEquals(EuropeanOddsMatchAssociationProjection.Status.AMBIGUOUS, result.get(2).status());
        assertEquals(EuropeanOddsMatchAssociationProjection.Status.INVALID_SOURCE_DATE, result.get(3).status());
        assertEquals(EuropeanOddsMatchAssociationProjection.Status.MISSING_SOURCE_EVENT, result.get(4).status());
        assertEquals(EuropeanOddsMatchAssociationProjection.Status.DUPLICATE_SOURCE_EVENT_ID, result.get(5).status());
        assertTrue(result.subList(1, result.size()).stream()
                .allMatch(row -> row.applicationMatchId().isBlank()));
        assertEquals("q-missing", result.get(4).observation().quote().quoteId());
        assertEquals("{\"quote\":\"q-missing\"}", result.get(4).observation().quote().rawQuoteJson());
    }

    @Test
    void doesNotTreatSourceEventIdAsApplicationMatchId() {
        var observation = observation("APP-LOOKING-ID", "q-1");
        var result = projection.project(List.of(observation),
                List.of(source("APP-LOOKING-ID", "2026-01-04 17:30:00 UTC")),
                List.of(schedule("REAL-APP-ID", "2026-01-04")));

        assertEquals(EuropeanOddsMatchAssociationProjection.Status.MATCHED, result.get(0).status());
        assertEquals("REAL-APP-ID", result.get(0).applicationMatchId());
        assertNotEquals(observation.quote().sourceMatchId(), result.get(0).applicationMatchId());
    }

    @Test
    void doesNotMatchReversedHomeAwayOrientation() {
        var reversed = new EuropeanOddsMatch("src", "", "Premier League", "2025-2026",
                "Chelsea", "Manchester City", "2026-01-04 17:30:00 UTC", "", List.of(), "{}");
        var result = projection.project(List.of(observation("src", "q-1")),
                List.of(reversed), List.of(schedule("APP-1", "2026-01-04")));

        assertEquals(EuropeanOddsMatchAssociationProjection.Status.NO_MATCH, result.get(0).status());
        assertTrue(result.get(0).applicationMatchId().isBlank());
    }

    @Test
    void preservesQuoteButDoesNotAssociateWhenSourceKickoffTimeIsMissing() {
        var observation = observation("src-date-only", "q-date-only");
        var result = projection.project(List.of(observation),
                List.of(source("src-date-only", "2026-01-04")),
                List.of(schedule("APP-1", "2026-01-04")));

        assertEquals(EuropeanOddsMatchAssociationProjection.Status.NO_MATCH, result.get(0).status());
        assertTrue(result.get(0).applicationMatchId().isBlank());
        assertEquals("SOURCE_KICKOFF_TIME_MISSING_OR_UNPARSEABLE", result.get(0).reason());
        assertSame(observation, result.get(0).observation());
        assertEquals("q-date-only", result.get(0).observation().quote().quoteId());
    }

    @Test
    void preservesQuoteButDoesNotAssociateWhenScheduleKickoffTimeIsMissing() {
        var observation = observation("src-schedule-time-missing", "q-schedule-time-missing");
        MatchSchedule schedule = schedule("APP-1", "2026-01-04");
        schedule.setKickoffTime(null);

        var result = projection.project(List.of(observation),
                List.of(source("src-schedule-time-missing", "2026-01-04 17:30:00 UTC")),
                List.of(schedule));

        assertEquals(EuropeanOddsMatchAssociationProjection.Status.NO_MATCH, result.get(0).status());
        assertTrue(result.get(0).applicationMatchId().isBlank());
        assertEquals("SCHEDULE_KICKOFF_TIME_MISSING", result.get(0).reason());
        assertSame(observation, result.get(0).observation());
    }

    @Test
    void acceptsSameSourceEventIdentityRepeatedAcrossDifferentArchiveBatches() {
        var observations = List.of(
                observation("batch-1", "src-repeated", "q-batch-1"),
                observation("batch-2", "src-repeated", "q-batch-2"));
        var sourceInBatchOne = source("src-repeated", "2026-01-04 17:30:00 UTC");
        var sourceInBatchTwo = source("src-repeated", "2026-01-04 17:30:00 UTC");

        var result = projection.projectByBatch(observations, Map.of(
                "batch-1", List.of(sourceInBatchOne),
                "batch-2", List.of(sourceInBatchTwo)),
                List.of(schedule("APP-1", "2026-01-04")));

        assertEquals(2, result.size());
        assertTrue(result.stream().allMatch(row ->
                row.status() == EuropeanOddsMatchAssociationProjection.Status.MATCHED));
        assertTrue(result.stream().allMatch(row -> row.applicationMatchId().equals("APP-1")));
        assertEquals(List.of("q-batch-1", "q-batch-2"),
                result.stream().map(row -> row.observation().quote().quoteId()).toList());
    }

    @Test
    void reusesOneFixtureAssociationForManyQuotesAcrossRepeatedBatches() {
        var observations = new java.util.ArrayList<EuropeanOddsQuoteQueryService.Observation>();
        for (int i = 0; i < 100; i++) {
            observations.add(observation("batch-1", "src-many-quotes", "q-one-" + i));
            observations.add(observation("batch-2", "src-many-quotes", "q-two-" + i));
        }

        var result = projection.projectByBatch(observations, Map.of(
                "batch-1", List.of(source("src-many-quotes", "2026-01-04 17:30:00 UTC")),
                "batch-2", List.of(source("src-many-quotes", "2026-01-04 17:30:00 UTC"))),
                List.of(schedule("APP-MANY", "2026-01-04")));

        assertEquals(200, result.size());
        assertTrue(result.stream().allMatch(row ->
                row.status() == EuropeanOddsMatchAssociationProjection.Status.MATCHED));
        assertTrue(result.stream().allMatch(row -> row.applicationMatchId().equals("APP-MANY")));
        assertEquals(200, result.stream()
                .map(row -> row.observation().quote().quoteId()).distinct().count());
    }

    @Test
    void acceptsEquivalentKickoffTimestampFormatsAcrossBatches() {
        var observations = List.of(
                observation("batch-1", "src-equivalent-time", "q-utc-export"),
                observation("batch-2", "src-equivalent-time", "q-iso-offset"));
        var result = projection.projectByBatch(observations, Map.of(
                "batch-1", List.of(source("src-equivalent-time", "2026-01-04 17:30:00 UTC")),
                "batch-2", List.of(source("src-equivalent-time", "2026-01-04T17:30:00Z"))),
                List.of(schedule("APP-1", "2026-01-04")));

        assertEquals(2, result.size());
        assertTrue(result.stream().allMatch(row ->
                row.status() == EuropeanOddsMatchAssociationProjection.Status.MATCHED));
        assertTrue(result.stream().allMatch(row -> row.applicationMatchId().equals("APP-1")));
    }

    @Test
    void quarantinesRepeatedSourceEventIdWithinOneBatch() {
        var observation = observation("batch-1", "src-duplicate", "q-duplicate");

        var result = projection.projectByBatch(List.of(observation), Map.of(
                "batch-1", List.of(
                        source("src-duplicate", "2026-01-04 17:30:00 UTC"),
                        source("src-duplicate", "2026-01-04 17:30:00 UTC"))),
                List.of(schedule("APP-1", "2026-01-04")));

        assertEquals(EuropeanOddsMatchAssociationProjection.Status.DUPLICATE_SOURCE_EVENT_ID,
                result.get(0).status());
        assertEquals("SOURCE_EVENT_ID_IS_NOT_UNIQUE_WITHIN_BATCH", result.get(0).reason());
        assertTrue(result.get(0).applicationMatchId().isBlank());
        assertEquals("q-duplicate", result.get(0).observation().quote().quoteId());
    }

    @Test
    void acceptsEquivalentNonZeroOffsetKickoffsAcrossBatches() {
        var observations = List.of(
                observation("batch-1", "src-offset-equivalent", "q-offset"),
                observation("batch-2", "src-offset-equivalent", "q-utc"));
        var result = projection.projectByBatch(observations, Map.of(
                "batch-1", List.of(source("src-offset-equivalent", "2026-01-04T18:30:00+01:00")),
                "batch-2", List.of(source("src-offset-equivalent", "2026-01-04T17:30:00Z"))),
                List.of(schedule("APP-1", "2026-01-04")));

        assertEquals(2, result.size());
        assertTrue(result.stream().allMatch(row ->
                row.status() == EuropeanOddsMatchAssociationProjection.Status.MATCHED));
        assertTrue(result.stream().allMatch(row -> row.applicationMatchId().equals("APP-1")));
    }

    @Test
    void quarantinesSameSourceEventIdWhenKickoffInstantsDifferAcrossBatches() {
        var observations = List.of(
                observation("batch-1", "src-time-conflict", "q-one"),
                observation("batch-2", "src-time-conflict", "q-two"));

        var result = projection.projectByBatch(observations, Map.of(
                "batch-1", List.of(source("src-time-conflict", "2026-01-04T18:30:00+01:00")),
                "batch-2", List.of(source("src-time-conflict", "2026-01-04T17:31:00Z"))),
                List.of(schedule("APP-1", "2026-01-04")));

        assertEquals(2, result.size());
        assertTrue(result.stream().allMatch(row ->
                row.status() == EuropeanOddsMatchAssociationProjection.Status.DUPLICATE_SOURCE_EVENT_ID));
        assertTrue(result.stream().allMatch(row ->
                row.reason().equals("SOURCE_EVENT_ID_HAS_CONFLICTING_FIXTURE_IDENTITIES")));
        assertTrue(result.stream().allMatch(row -> row.applicationMatchId().isBlank()));
    }

    @Test
    void quarantinesSameSourceEventIdWhenFixtureIdentityConflictsAcrossBatches() {
        var observations = List.of(
                observation("batch-1", "src-conflict", "q-one"),
                observation("batch-2", "src-conflict", "q-two"));

        var result = projection.projectByBatch(observations, Map.of(
                "batch-1", List.of(source("src-conflict", "2026-01-04 17:30:00 UTC")),
                "batch-2", List.of(new EuropeanOddsMatch("src-conflict", "", "Premier League", "2025-2026",
                        "Arsenal", "Chelsea", "2026-01-04 17:30:00 UTC", "", List.of(), "{}"))),
                List.of(schedule("APP-1", "2026-01-04")));

        assertEquals(2, result.size());
        assertTrue(result.stream().allMatch(row ->
                row.status() == EuropeanOddsMatchAssociationProjection.Status.DUPLICATE_SOURCE_EVENT_ID));
        assertTrue(result.stream().allMatch(row ->
                row.reason().equals("SOURCE_EVENT_ID_HAS_CONFLICTING_FIXTURE_IDENTITIES")));
        assertTrue(result.stream().allMatch(row -> row.applicationMatchId().isBlank()));
    }
}
