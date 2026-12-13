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

import static org.junit.jupiter.api.Assertions.*;

class EuropeanOddsMatchAssociationProjectionTest {
    private final EuropeanOddsMatchAssociationProjection projection =
            new EuropeanOddsMatchAssociationProjection(new OddsHarvesterMatchMatcher());
    private static final Instant CAPTURED = Instant.parse("2026-01-04T18:00:00Z");

    private static EuropeanOddsQuoteQueryService.Observation observation(String sourceId, String quoteId) {
        var quote = new EuropeanOddsQuoteRecord(quoteId, "", sourceId,
                new EuropeanBookmakerIdentity("bookmaker:test", "Test", "Test", "", "registry-v1"),
                "1x2", OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "", "1",
                EuropeanOddsQuoteType.CURRENT, new BigDecimal("2.10"), null,
                CAPTURED, "payload.json", "{\"quote\":\""+quoteId+"\"}");
        return new EuropeanOddsQuoteQueryService.Observation("batch-1", quote);
    }

    private static EuropeanOddsMatch source(String id, String kickoff) {
        return new EuropeanOddsMatch(id, "", "Premier League", "2025-2026",
                "Manchester City", "Chelsea", kickoff, "", List.of(), "{\"event\":\""+id+"\"}");
    }

    private static MatchSchedule schedule(String id, String date) {
        var schedule = new MatchSchedule();
        schedule.setMatchId(id);
        schedule.setMatchDate(LocalDate.parse(date));
        schedule.setHomeTeamEn("Manchester City");
        schedule.setAwayTeamEn("Chelsea");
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
}
