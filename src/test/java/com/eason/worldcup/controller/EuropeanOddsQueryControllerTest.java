package com.eason.worldcup.controller;

import com.eason.worldcup.integration.oddsharvester.model.*;
import com.eason.worldcup.model.Competition;
import com.eason.worldcup.model.EuropeanOddsQuoteQueryResponse;
import com.eason.worldcup.service.EuropeanOddsApplicationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;

@WebMvcTest(EuropeanOddsQueryController.class)
class EuropeanOddsQueryControllerTest {
    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private EuropeanOddsApplicationService applicationService;

    @Test
    void serializesCompleteMatchQuoteTimestampAndAssociationContract() throws Exception {
        var match = new EuropeanOddsQuoteQueryResponse.MatchSummary(
                Competition.WORLD_CUP.name(), "APP-1", LocalDate.parse("2026-01-04"),
                LocalTime.parse("17:30:00"), "曼城", "切尔西",
                "Manchester City", "Chelsea", "Stadium");
        var quote = new EuropeanOddsQuoteQueryResponse.Quote(
                "batch-1", "quote-1", "SRC-1", "bookmaker:test", "Test Bookmaker",
                OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "", "1",
                EuropeanOddsQuoteType.CURRENT, new BigDecimal("2.10"),
                EuropeanOddsSourceTimestamp.unresolved("2026-01-04T17:30:00Z", "UTC"),
                Instant.parse("2026-01-04T18:00:00Z"), "MATCHED", "SOURCE_EVENT_MATCHED",
                List.of("APP-1"));
        when(applicationService.query(eq(Competition.WORLD_CUP), eq("APP-1"),
                isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull()))
                .thenReturn(new EuropeanOddsQuoteQueryResponse(match, List.of(quote)));

        mockMvc.perform(get("/api/football/odds-harvester/quotes").param("matchId", "APP-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.match.competition").value("WORLD_CUP"))
                .andExpect(jsonPath("$.match.matchId").value("APP-1"))
                .andExpect(jsonPath("$.match.matchDate").value("2026-01-04"))
                .andExpect(jsonPath("$.match.kickoffTime").value("17:30:00"))
                .andExpect(jsonPath("$.quotes[0].batchId").value("batch-1"))
                .andExpect(jsonPath("$.quotes[0].quoteId").value("quote-1"))
                .andExpect(jsonPath("$.quotes[0].bookmakerId").value("bookmaker:test"))
                .andExpect(jsonPath("$.quotes[0].marketType").value("ONE_X_TWO"))
                .andExpect(jsonPath("$.quotes[0].period").value("FULL_TIME"))
                .andExpect(jsonPath("$.quotes[0].odds").value(2.10))
                .andExpect(jsonPath("$.quotes[0].sourceTimestamp.rawValue")
                        .value("2026-01-04T17:30:00Z"))
                .andExpect(jsonPath("$.quotes[0].sourceTimestamp.sourceTimezone").value("UTC"))
                .andExpect(jsonPath("$.quotes[0].sourceTimestamp.normalizationStatus")
                        .value("UNRESOLVED"))
                .andExpect(jsonPath("$.quotes[0].capturedAt").value("2026-01-04T18:00:00Z"))
                .andExpect(jsonPath("$.quotes[0].associationStatus").value("MATCHED"))
                .andExpect(jsonPath("$.quotes[0].associationReason").value("SOURCE_EVENT_MATCHED"))
                .andExpect(jsonPath("$.quotes[0].candidateMatchIds[0]").value("APP-1"));
    }

    @Test
    void rejectsUnsupportedCompetition() throws Exception {
        mockMvc.perform(get("/api/football/odds-harvester/quotes")
                        .param("competition", "NOT_A_COMPETITION")
                        .param("matchId", "APP-1"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void propagatesMissingMatchAsNotFound() throws Exception {
        when(applicationService.query(eq(Competition.WORLD_CUP), eq("MISSING"),
                any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "missing"));

        mockMvc.perform(get("/api/football/odds-harvester/quotes").param("matchId", "MISSING"))
                .andExpect(status().isNotFound());
    }

    @Test
    void rejectsInvalidSourceTimeRangeAsBadRequest() throws Exception {
        when(applicationService.query(eq(Competition.WORLD_CUP), eq("APP-1"),
                isNull(), isNull(), isNull(), isNull(), isNull(), any(), any()))
                .thenThrow(new IllegalArgumentException("source time range must be increasing"));

        mockMvc.perform(get("/api/football/odds-harvester/quotes")
                        .param("matchId", "APP-1")
                        .param("sourceTimeFrom", "2026-01-02T00:00:00Z")
                        .param("sourceTimeTo", "2026-01-01T00:00:00Z"))
                .andExpect(status().isBadRequest());
    }
}
