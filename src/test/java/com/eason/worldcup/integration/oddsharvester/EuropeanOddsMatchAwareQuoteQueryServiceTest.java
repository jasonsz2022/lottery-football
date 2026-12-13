package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.*;
import com.eason.worldcup.integration.oddsharvester.persistence.*;
import com.eason.worldcup.model.MatchSchedule;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class EuropeanOddsMatchAwareQuoteQueryServiceTest {
    @TempDir java.nio.file.Path directory;

    private static final Instant CAPTURED = Instant.parse("2026-01-04T18:00:00Z");
    private final ObjectMapper mapper = new ObjectMapper();

    private EuropeanOddsBatchArchive archive() {
        return new EuropeanOddsBatchArchive(mapper, directory);
    }

    private EuropeanOddsMatchAwareQuoteQueryService service(EuropeanOddsBatchArchive archive) {
        return new EuropeanOddsMatchAwareQuoteQueryService(
                archive, new EuropeanOddsQuoteQueryService(archive),
                new OddsHarvesterJsonAdapter(mapper), mapper, new OddsHarvesterMatchMatcher());
    }

    private MatchSchedule schedule(String id, String date, String home, String away) {
        MatchSchedule schedule = new MatchSchedule();
        schedule.setMatchId(id);
        schedule.setMatchDate(LocalDate.parse(date));
        schedule.setHomeTeamEn(home);
        schedule.setAwayTeamEn(away);
        return schedule;
    }

    private String payload(String sourceId, String date, String home, String away) {
        return """
                [{
                  "event_id":"%s",
                  "league_name":"Premier League",
                  "season":"2025-2026",
                  "home_team":"%s",
                  "away_team":"%s",
                  "match_date":"%s 17:30:00 UTC",
                  "1x2_market":[{
                    "bookmaker_name":"Betclic",
                    "period":"fulltime",
                    "1":"2.10",
                    "X":"3.20",
                    "2":"3.50"
                  }]
                }]
                """.formatted(sourceId, home, away, date);
    }

    private EuropeanOddsImportBatch batch(String batchId, String sourceId, String payload) {
        var quote = new EuropeanOddsQuoteRecord(
                "quote-" + batchId, "", sourceId,
                new EuropeanBookmakerIdentity("bookmaker:betclic", "Betclic", "Betclic.fr", "", "registry-v1"),
                "1x2_market", OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "", "1",
                EuropeanOddsQuoteType.CURRENT, new BigDecimal("2.10"), null,
                CAPTURED, "payload:" + batchId, "{\"rawQuote\":\"preserved\"}");
        return new EuropeanOddsImportBatch(batchId, "OddsHarvester", "test",
                CAPTURED.plusSeconds(1), CAPTURED, "payload:" + batchId, "",
                payload, List.of(quote));
    }

    @Test
    void queriesByApplicationMatchIdUsingRebuiltAssociationAndPreservesSourceEvidence() throws Exception {
        var archive = archive();
        archive.append(batch("batch-match", "SRC-1",
                payload("SRC-1", "2026-01-04", "Manchester City", "Chelsea")));

        var freshService = service(archive());
        var result = freshService.query(EuropeanOddsQuoteQuery.forApplicationMatch("APP-1"),
                List.of(schedule("APP-1", "2026-01-04", "Manchester City", "Chelsea")));

        assertEquals(1, result.size());
        var row = result.get(0);
        assertEquals(EuropeanOddsMatchAssociationProjection.Status.MATCHED, row.status());
        assertEquals("APP-1", row.applicationMatchId());
        assertEquals("SRC-1", row.observation().quote().sourceMatchId());
        assertEquals("{\"rawQuote\":\"preserved\"}", row.observation().quote().rawQuoteJson());
        assertEquals("SRC-1", row.observation().quote().sourceMatchId());
    }

    @Test
    void excludesUnmatchedAmbiguousAndMissingSourceEventsFromApplicationMatchQuery() throws Exception {
        var archive = archive();
        archive.append(batch("batch-unmatched", "SRC-NO",
                payload("SRC-NO", "2026-01-07", "Manchester City", "Chelsea")));
        archive.append(batch("batch-ambiguous", "SRC-AMB",
                payload("SRC-AMB", "2026-01-05", "Manchester City", "Chelsea")));
        archive.append(batch("batch-missing", "SRC-MISSING",
                payload("DIFFERENT-SOURCE-ID", "2026-01-04", "Manchester City", "Chelsea")));

        var schedules = List.of(
                schedule("APP-1", "2026-01-04", "Manchester City", "Chelsea"),
                schedule("APP-AMB-1", "2026-01-05", "Manchester City", "Chelsea"),
                schedule("APP-AMB-2", "2026-01-05", "Manchester City", "Chelsea"));
        var service = service(archive());

        assertTrue(service.query(EuropeanOddsQuoteQuery.forApplicationMatch("APP-1"), schedules).isEmpty());

        var projected = service.projectAll(schedules);
        assertEquals(3, projected.size());
        assertTrue(projected.stream().anyMatch(row ->
                row.status() == EuropeanOddsMatchAssociationProjection.Status.NO_MATCH));
        assertTrue(projected.stream().anyMatch(row ->
                row.status() == EuropeanOddsMatchAssociationProjection.Status.AMBIGUOUS));
        assertTrue(projected.stream().anyMatch(row ->
                row.status() == EuropeanOddsMatchAssociationProjection.Status.MISSING_SOURCE_EVENT));
        assertTrue(projected.stream().allMatch(row -> row.observation().quote().rawQuoteJson()
                .equals("{\"rawQuote\":\"preserved\"}")));
    }

    @Test
    void neverUsesSourceEventIdAsApplicationMatchIdAndCanRebuildAfterRestart() throws Exception {
        var archive = archive();
        archive.append(batch("batch-restart", "APP-LOOKING-ID",
                payload("APP-LOOKING-ID", "2026-01-04", "Manchester City", "Chelsea")));

        var restarted = service(archive());
        var result = restarted.query(EuropeanOddsQuoteQuery.forApplicationMatch("REAL-APP-ID"),
                List.of(schedule("REAL-APP-ID", "2026-01-04", "Manchester City", "Chelsea")));

        assertEquals(1, result.size());
        assertNotEquals(result.get(0).observation().quote().sourceMatchId(), result.get(0).applicationMatchId());
    }

    @Test
    void failsClosedWhenAnArchivedRawPayloadCannotBeParsed() throws Exception {
        var archive = archive();
        archive.append(batch("batch-valid", "SRC-1",
                payload("SRC-1", "2026-01-04", "Manchester City", "Chelsea")));
        Files.writeString(directory.resolve("batch-corrupt.json"), "{not-json");

        assertThrows(Exception.class, () -> service(archive()).projectAll(
                List.of(schedule("APP-1", "2026-01-04", "Manchester City", "Chelsea"))));
    }

    @Test
    void appliesBookmakerAndMarketFiltersAfterAssociation() throws Exception {
        var archive = archive();
        archive.append(batch("batch-filter", "SRC-1",
                payload("SRC-1", "2026-01-04", "Manchester City", "Chelsea")));

        var query = new EuropeanOddsQuoteQuery("APP-1", null, "bookmaker:other",
                OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "1",
                EuropeanOddsQuoteType.CURRENT, null, null);
        assertTrue(service(archive()).query(query,
                List.of(schedule("APP-1", "2026-01-04", "Manchester City", "Chelsea"))).isEmpty());
    }

    @Test
    void rejectsMatchAwareQueryWithoutApplicationMatchId() {
        assertThrows(IllegalArgumentException.class, () -> service(archive()).query(
                EuropeanOddsQuoteQuery.forSourceMatch("SRC-1"), List.of()));
    }
}
