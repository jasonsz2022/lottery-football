package com.eason.worldcup.controller;

import com.eason.worldcup.integration.oddsharvester.BookmakerCoverageEvaluator;
import com.eason.worldcup.integration.oddsharvester.HeadToHeadOpeningOddsAnalyzer;
import com.eason.worldcup.integration.oddsharvester.OddsHarvesterAnalysisService;
import com.eason.worldcup.integration.oddsharvester.OddsHarvesterProductionService;
import com.eason.worldcup.integration.oddsharvester.OddsMovementAnalyzer;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsQuoteQuery;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Spring TestContext MVC contract tests. Business services are mocked so this
 * slice cannot refresh schedules, access bookmaker APIs, or write archives.
 */
@WebMvcTest(OddsHarvesterController.class)
class OddsHarvesterControllerWebMvcTest {
    private static final String BASE = "/api/football/odds-harvester";

    @Autowired
    private MockMvc mvc;

    @MockBean
    private OddsHarvesterProductionService productionService;

    @MockBean
    private OddsHarvesterAnalysisService analysisService;

    @Test
    void batchesEndpointUsesSpringMvcAndJackson() throws Exception {
        when(productionService.listBatches()).thenReturn(List.of());

        mvc.perform(get(BASE + "/batches"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$").isEmpty());

        verify(productionService).listBatches();
    }

    @Test
    void quotesEndpointBindsQueryParametersAndReturnsJson() throws Exception {
        when(productionService.query(any(EuropeanOddsQuoteQuery.class))).thenReturn(List.of());

        mvc.perform(get(BASE + "/quotes")
                        .param("applicationMatchId", "match-1")
                        .param("marketType", "ONE_X_TWO")
                        .param("period", "FULL_TIME")
                        .param("sourceTimeFromInclusive", "2026-01-01T00:00:00Z")
                        .param("sourceTimeToExclusive", "2026-01-02T00:00:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray());

        verify(productionService).query(any(EuropeanOddsQuoteQuery.class));
    }

    @Test
    void coverageEndpointReturnsJsonAndRejectsInvalidInstant() throws Exception {
        var evaluation = new BookmakerCoverageEvaluator().evaluate(
                List.of(), Instant.parse("2026-01-01T00:00:00Z"));
        when(productionService.coverage(any(Instant.class)))
                .thenReturn(new OddsHarvesterProductionService.CoverageReport(evaluation, 0));

        mvc.perform(get(BASE + "/coverage")
                        .param("evaluatedAt", "2026-01-01T00:00:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.archivedBatchCount").value(0))
                .andExpect(jsonPath("$.evaluation.rawMatchRecords").value(0));

        mvc.perform(get(BASE + "/coverage").param("evaluatedAt", "not-an-instant"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void movementEndpointBindsRepeatedBookmakerParameters() throws Exception {
        var evaluation = new OddsMovementAnalyzer().analyze(List.of());
        when(analysisService.analyzeMovement(anyString(), anyList())).thenReturn(evaluation);

        mvc.perform(get(BASE + "/analysis/movement")
                        .param("applicationMatchId", "match-1")
                        .param("coreBookmakerIds", "book-a", "book-b", "book-c"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INSUFFICIENT_DATA"));

        verify(analysisService).analyzeMovement("match-1", List.of("book-a", "book-b", "book-c"));
    }

    @Test
    void headToHeadEndpointDeserializesRequestBodyAndReturnsJson() throws Exception {
        var evaluation = new HeadToHeadOpeningOddsAnalyzer().analyze(null, null);
        when(analysisService.analyzeHeadToHead(isNull(), isNull())).thenReturn(evaluation);

        mvc.perform(post(BASE + "/analysis/head-to-head")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"current\":null,\"verifiedHistory\":null}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INSUFFICIENT_HISTORICAL_DATA"));

        verify(analysisService).analyzeHeadToHead(null, null);
    }

    @Test
    void malformedHeadToHeadJsonIsRejectedBySpringMvc() throws Exception {
        mvc.perform(post(BASE + "/analysis/head-to-head")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{not-json"))
                .andExpect(status().isBadRequest());
    }
}
