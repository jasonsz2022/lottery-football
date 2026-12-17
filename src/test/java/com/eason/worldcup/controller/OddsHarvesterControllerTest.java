package com.eason.worldcup.controller;

import com.eason.worldcup.integration.oddsharvester.BookmakerCoverageEvaluator;
import com.eason.worldcup.integration.oddsharvester.HeadToHeadOpeningOddsAnalyzer;
import com.eason.worldcup.integration.oddsharvester.OddsHarvesterAnalysisService;
import com.eason.worldcup.integration.oddsharvester.OddsHarvesterProductionService;
import com.eason.worldcup.integration.oddsharvester.OddsMovementAnalyzer;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsQuoteQuery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

class OddsHarvesterControllerTest {
    private static final String BASE = "/api/football/odds-harvester";

    private final OddsHarvesterProductionService productionService = mock(OddsHarvesterProductionService.class);
    private final OddsHarvesterAnalysisService analysisService = mock(OddsHarvesterAnalysisService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = standaloneSetup(new OddsHarvesterController(productionService, analysisService)).build();
    }

    @Test
    void batchesEndpointReturnsArchivedBatchSummaries() throws Exception {
        when(productionService.listBatches()).thenReturn(List.of(new OddsHarvesterProductionService.BatchSummary(
                "batch-1", "odds-harvester", "v1",
                Instant.parse("2026-01-01T10:00:00Z"), Instant.parse("2026-01-01T09:55:00Z"),
                "a".repeat(64), 18)));

        mvc.perform(get(BASE + "/batches"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].batchId").value("batch-1"))
                .andExpect(jsonPath("$[0].quoteCount").value(18));
        verify(productionService).listBatches();
    }

    @Test
    void quotesEndpointAcceptsExplicitFiltersAndTimeRange() throws Exception {
        when(productionService.query(any(EuropeanOddsQuoteQuery.class))).thenReturn(List.of());

        mvc.perform(get(BASE + "/quotes")
                        .param("applicationMatchId", "match-1")
                        .param("marketType", "ONE_X_TWO")
                        .param("period", "FULL_TIME")
                        .param("sourceTimeFromInclusive", "2026-01-01T00:00:00Z")
                        .param("sourceTimeToExclusive", "2026-01-02T00:00:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray());

        var captor = org.mockito.ArgumentCaptor.forClass(EuropeanOddsQuoteQuery.class);
        verify(productionService).query(captor.capture());
        assertEquals("match-1", captor.getValue().applicationMatchId());
        assertEquals(Instant.parse("2026-01-01T00:00:00Z"), captor.getValue().sourceTimeFromInclusive());
        assertEquals(Instant.parse("2026-01-02T00:00:00Z"), captor.getValue().sourceTimeToExclusive());
    }

    @Test
    void quotesEndpointRejectsMissingFiltersAndNonIncreasingTimeRange() throws Exception {
        mvc.perform(get(BASE + "/quotes"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Invalid OddsHarvester request"));

        mvc.perform(get(BASE + "/quotes")
                        .param("sourceMatchId", "source-1")
                        .param("sourceTimeFromInclusive", "2026-01-02T00:00:00Z")
                        .param("sourceTimeToExclusive", "2026-01-01T00:00:00Z"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void quotesEndpointRejectsUnknownEnumAndMalformedInstant() throws Exception {
        mvc.perform(get(BASE + "/quotes")
                        .param("sourceMatchId", "source-1")
                        .param("marketType", "NOT_A_MARKET"))
                .andExpect(status().isBadRequest());

        mvc.perform(get(BASE + "/quotes")
                        .param("sourceMatchId", "source-1")
                        .param("sourceTimeFromInclusive", "not-an-instant"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void coverageEndpointUsesCurrentInstantWhenEvaluationTimeIsOmitted() throws Exception {
        var evaluation = new BookmakerCoverageEvaluator().evaluate(List.of(), Instant.parse("2026-01-01T00:00:00Z"));
        when(productionService.coverage(any(Instant.class)))
                .thenReturn(new OddsHarvesterProductionService.CoverageReport(evaluation, 0));

        mvc.perform(get(BASE + "/coverage"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.archivedBatchCount").value(0))
                .andExpect(jsonPath("$.evaluation.rawMatchRecords").value(0));

        var captor = org.mockito.ArgumentCaptor.forClass(Instant.class);
        verify(productionService).coverage(captor.capture());
        org.junit.jupiter.api.Assertions.assertNotNull(captor.getValue());
    }

    @Test
    void coverageEndpointRejectsMalformedEvaluationTime() throws Exception {
        mvc.perform(get(BASE + "/coverage").param("evaluatedAt", "yesterday"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void movementEndpointRequiresMatchAndExplicitBookmakerParameters() throws Exception {
        mvc.perform(get(BASE + "/analysis/movement"))
                .andExpect(status().isBadRequest());

        mvc.perform(get(BASE + "/analysis/movement")
                        .param("applicationMatchId", "match-1"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void movementEndpointReturnsAnalyzerEvaluationForExplicitBookmakerSelection() throws Exception {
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
    void movementEndpointMapsInvalidBookmakerSelectionToBadRequest() throws Exception {
        when(analysisService.analyzeMovement(anyString(), anyList()))
                .thenThrow(new IllegalArgumentException("between three and four explicit coreBookmakerIds are required"));

        mvc.perform(get(BASE + "/analysis/movement")
                        .param("applicationMatchId", "match-1")
                        .param("coreBookmakerIds", "book-a", "book-b"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    void headToHeadEndpointAcceptsExplicitEvidenceAndReturnsConservativeEvaluation() throws Exception {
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
    void headToHeadEndpointRejectsMalformedJson() throws Exception {
        mvc.perform(post(BASE + "/analysis/head-to-head")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{not-json"))
                .andExpect(status().isBadRequest());
    }
}
