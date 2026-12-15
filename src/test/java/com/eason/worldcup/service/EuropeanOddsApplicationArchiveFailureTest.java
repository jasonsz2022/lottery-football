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

class EuropeanOddsApplicationArchiveFailureTest {
    @TempDir Path directory;

    @Test
    void mapsStructurallyInvalidArchivedSourceJsonToServiceUnavailable() throws Exception {
        Instant captured = Instant.parse("2026-01-04T18:00:00Z");
        var bookmaker = new EuropeanBookmakerIdentity(
                "bookmaker:test", "Test", "Test", "", "registry-v1");
        var quote = new EuropeanOddsQuoteRecord(
                "quote-1", "", "SRC-1", bookmaker, "1x2_market", OddsMarketType.ONE_X_TWO,
                OddsPeriod.FULL_TIME, "", "1", EuropeanOddsQuoteType.CURRENT,
                new BigDecimal("2.10"), null, captured, "payload.json", "{}");
        var batch = new EuropeanOddsImportBatch("batch-1", "OddsHarvester", "test-version",
                captured.plusSeconds(1), captured, "payload.json", "", "{}", List.of(quote));
        var archive = new EuropeanOddsBatchArchive(new ObjectMapper(), directory);
        archive.append(batch);
        var queryService = new EuropeanOddsQuoteQueryService(archive,
                new OddsHarvesterJsonAdapter(new ObjectMapper()),
                new EuropeanOddsMatchAssociationProjection(new OddsHarvesterMatchMatcher()));

        MatchSchedule schedule = new MatchSchedule();
        schedule.setCompetition(Competition.WORLD_CUP);
        schedule.setMatchId("APP-1");
        schedule.setMatchDate(LocalDate.parse("2026-01-04"));
        schedule.setHomeTeamEn("Manchester City");
        schedule.setAwayTeamEn("Chelsea");
        DataRepository repository = mock(DataRepository.class);
        when(repository.getSchedules(Competition.WORLD_CUP)).thenReturn(List.of(schedule));
        @SuppressWarnings("unchecked")
        ObjectProvider<EuropeanOddsQuoteQueryService> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(queryService);

        var applicationService = new EuropeanOddsApplicationService(
                repository, provider, directory.toString());

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> applicationService.query(Competition.WORLD_CUP, "APP-1",
                        null, null, null, null, null, null, null));

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, error.getStatusCode());
        assertTrue(error.getReason().contains("archive could not be read completely"));
    }
}
