package com.eason.worldcup.controller;

import com.eason.worldcup.integration.oddsharvester.OddsHarvesterAnalysisService;
import com.eason.worldcup.integration.oddsharvester.OddsHarvesterJsonAdapter;
import com.eason.worldcup.integration.oddsharvester.OddsHarvesterProductionService;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanBookmakerIdentity;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsImportBatch;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsQuoteRecord;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsQuoteType;
import com.eason.worldcup.integration.oddsharvester.model.OddsMarketType;
import com.eason.worldcup.integration.oddsharvester.model.OddsPeriod;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsBatchArchive;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsQuoteQueryService;
import com.eason.worldcup.service.DataRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

/**
 * Exercises the HTTP controller with the real read-only archive, query and analysis services.
 * Only DataRepository is isolated so the test never starts schedule refreshes or network sources.
 */
class OddsHarvesterControllerArchiveIntegrationTest {
    private static final String BASE = "/api/football/odds-harvester";
    private static final Instant CAPTURED_AT = Instant.parse("2026-01-04T18:00:00Z");

    @TempDir
    Path archiveDirectory;

    private MockMvc mvc;

    @BeforeEach
    void setUp() throws Exception {
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        EuropeanOddsBatchArchive archive = new EuropeanOddsBatchArchive(mapper, archiveDirectory);
        EuropeanOddsQuoteQueryService queryService = new EuropeanOddsQuoteQueryService(archive, mapper);
        DataRepository dataRepository = mock(DataRepository.class);
        when(dataRepository.getSchedules()).thenReturn(List.of());

        archive.append(testBatch());
        var productionService = new OddsHarvesterProductionService(
                archive, queryService, new OddsHarvesterJsonAdapter(mapper), dataRepository, mapper);
        var analysisService = new OddsHarvesterAnalysisService(queryService, dataRepository);

        mvc = standaloneSetup(new OddsHarvesterController(productionService, analysisService))
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper))
                .build();
    }

    @Test
    void batchesAndQuotesEndpointsReadTheRealTemporaryJsonArchive() throws Exception {
        mvc.perform(get(BASE + "/batches"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].batchId").value("integration-batch"))
                .andExpect(jsonPath("$[0].quoteCount").value(1));

        mvc.perform(get(BASE + "/quotes").param("sourceMatchId", "source-event-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].observation.batchId").value("integration-batch"))
                .andExpect(jsonPath("$[0].observation.quote.quoteId").value("integration-quote"));
    }

    @Test
    void coverageEndpointRebuildsCoverageFromTheRealArchivedRawPayload() throws Exception {
        mvc.perform(get(BASE + "/coverage")
                        .param("evaluatedAt", "2026-01-04T18:00:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.archivedBatchCount").value(1))
                .andExpect(jsonPath("$.evaluation.rawMatchRecords").value(1));
    }

    @Test
    void movementAndHeadToHeadEndpointsUseTheRealReadOnlyAnalysisService() throws Exception {
        mvc.perform(get(BASE + "/analysis/movement")
                        .param("applicationMatchId", "APP-1")
                        .param("coreBookmakerIds", "book-a", "book-b", "book-c"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OPENING_TIME_UNVERIFIED"));

        mvc.perform(post(BASE + "/analysis/head-to-head")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"current\":null,\"verifiedHistory\":null}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INSUFFICIENT_HISTORICAL_DATA"));
    }

    private static EuropeanOddsImportBatch testBatch() {
        String rawPayload = "[{"
                + "\"event_id\":\"source-event-1\","
                + "\"league_name\":\"Premier League\","
                + "\"season\":\"2025-2026\","
                + "\"home_team\":\"Manchester City\","
                + "\"away_team\":\"Chelsea\","
                + "\"match_date\":\"2026-01-04 17:30:00 UTC\","
                + "\"1x2_market\":[]"
                + "}]";
        var bookmaker = new EuropeanBookmakerIdentity(
                "bookmaker:betclic", "Betclic", "Betclic.fr", "", "registry-v1");
        var quote = new EuropeanOddsQuoteRecord(
                "integration-quote", "APP-1", "source-event-1", bookmaker,
                "1x2_market", OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "", "1",
                EuropeanOddsQuoteType.CURRENT, new BigDecimal("2.10"), null,
                CAPTURED_AT, "integration-payload.json", "{\"odds\":\"2.10\"}");
        return new EuropeanOddsImportBatch(
                "integration-batch", "OddsHarvester", "integration-test",
                CAPTURED_AT.plusSeconds(1), CAPTURED_AT, "integration-payload.json", "",
                rawPayload, List.of(quote));
    }
}