package com.eason.worldcup.service;

import com.eason.worldcup.integration.oddsharvester.OddsHarvesterJsonAdapter;
import com.eason.worldcup.integration.oddsharvester.OddsHarvesterMatchMatcher;
import com.eason.worldcup.integration.oddsharvester.model.*;
import com.eason.worldcup.integration.oddsharvester.persistence.*;
import com.eason.worldcup.model.Competition;
import com.eason.worldcup.model.MatchSchedule;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EuropeanOddsApplicationServiceTest {
    @TempDir Path directory;

    private MatchSchedule schedule() {
        MatchSchedule schedule = new MatchSchedule();
        schedule.setCompetition(Competition.WORLD_CUP);
        schedule.setMatchId("APP-1");
        schedule.setMatchDate(LocalDate.parse("2026-01-04"));
        schedule.setHomeTeamEn("Manchester City");
        schedule.setAwayTeamEn("Chelsea");
        return schedule;
    }

    private EuropeanOddsQuoteQueryService queryService() throws Exception {
        Instant captured = Instant.parse("2026-01-04T18:00:00Z");
        EuropeanBookmakerIdentity bookmaker = new EuropeanBookmakerIdentity(
                "bookmaker:test", "Test Bookmaker", "Test Bookmaker", "", "registry-v1");
        EuropeanOddsQuoteRecord quote = new EuropeanOddsQuoteRecord(
                "quote-1", "", "SRC-1", bookmaker, "1x2_market", OddsMarketType.ONE_X_TWO,
                OddsPeriod.FULL_TIME, "", "1", EuropeanOddsQuoteType.CURRENT,
                new BigDecimal("2.10"), null, captured, "payload.json", "{}");
        String payload = """
                [{"event_id":"SRC-1","league_name":"Premier League","season":"2025-2026",
                  "home_team":"Manchester City","away_team":"Chelsea",
                  "match_date":"2026-01-04 17:30:00 UTC"}]
                """;
        EuropeanOddsImportBatch batch = new EuropeanOddsImportBatch(
                "batch-1", "OddsHarvester", "test-version", captured.plusSeconds(1),
                captured, "payload.json", "", payload, List.of(quote));
        EuropeanOddsBatchArchive archive = new EuropeanOddsBatchArchive(new ObjectMapper(), directory);
        archive.append(batch);
        return new EuropeanOddsQuoteQueryService(archive,
                new OddsHarvesterJsonAdapter(new ObjectMapper()),
                new EuropeanOddsMatchAssociationProjection(new OddsHarvesterMatchMatcher()));
    }

    @Test
    void returnsQuotesAssociatedByProjectedApplicationId() throws Exception {
        DataRepository repository = mock(DataRepository.class);
        when(repository.getSchedules(Competition.WORLD_CUP)).thenReturn(List.of(schedule()));
        @SuppressWarnings("unchecked")
        ObjectProvider<EuropeanOddsQuoteQueryService> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(queryService());

        EuropeanOddsApplicationService service =
                new EuropeanOddsApplicationService(repository, provider, directory.toString());
        var response = service.query(Competition.WORLD_CUP, "APP-1", null, null, null,
                null, null, null, null);

        assertEquals("APP-1", response.match().matchId());
        assertEquals(1, response.quotes().size());
        assertEquals("quote-1", response.quotes().get(0).quoteId());
        assertEquals("MATCHED", response.quotes().get(0).associationStatus());
    }

    @Test
    void rejectsRelativeArchivePathAsServiceUnavailable() {
        DataRepository repository = mock(DataRepository.class);
        when(repository.getSchedules(Competition.WORLD_CUP)).thenReturn(List.of(schedule()));
        @SuppressWarnings("unchecked")
        ObjectProvider<EuropeanOddsQuoteQueryService> provider = mock(ObjectProvider.class);
        EuropeanOddsApplicationService service =
                new EuropeanOddsApplicationService(repository, provider, "relative/archive");

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.query(Competition.WORLD_CUP, "APP-1", null, null, null,
                        null, null, null, null));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, error.getStatusCode());
        assertTrue(error.getReason().contains("absolute path"));
    }

    @Test
    void returnsNotFoundWhenApplicationMatchDoesNotExist() {
        DataRepository repository = mock(DataRepository.class);
        when(repository.getSchedules(Competition.WORLD_CUP)).thenReturn(List.of());
        @SuppressWarnings("unchecked")
        ObjectProvider<EuropeanOddsQuoteQueryService> provider = mock(ObjectProvider.class);
        EuropeanOddsApplicationService service =
                new EuropeanOddsApplicationService(repository, provider, "");

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.query(Competition.WORLD_CUP, "MISSING", null, null, null,
                        null, null, null, null));
        assertEquals(HttpStatus.NOT_FOUND, error.getStatusCode());
    }

    @Test
    void returnsServiceUnavailableWhenArchivePathIsNotConfigured() {
        DataRepository repository = mock(DataRepository.class);
        when(repository.getSchedules(Competition.WORLD_CUP)).thenReturn(List.of(schedule()));
        @SuppressWarnings("unchecked")
        ObjectProvider<EuropeanOddsQuoteQueryService> provider = mock(ObjectProvider.class);
        EuropeanOddsApplicationService service =
                new EuropeanOddsApplicationService(repository, provider, "");

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.query(Competition.WORLD_CUP, "APP-1", null, null, null,
                        null, null, null, null));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, error.getStatusCode());
    }

    @Test
    void returnsServiceUnavailableWhenConfiguredArchiveDirectoryDoesNotExist() {
        DataRepository repository = mock(DataRepository.class);
        when(repository.getSchedules(Competition.WORLD_CUP)).thenReturn(List.of(schedule()));
        @SuppressWarnings("unchecked")
        ObjectProvider<EuropeanOddsQuoteQueryService> provider = mock(ObjectProvider.class);
        EuropeanOddsApplicationService service =
                new EuropeanOddsApplicationService(repository, provider, directory.resolve("missing").toString());

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.query(Competition.WORLD_CUP, "APP-1", null, null, null,
                        null, null, null, null));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, error.getStatusCode());
    }
}
