package com.eason.worldcup.controller;

import com.eason.worldcup.integration.oddsharvester.OddsHarvesterAnalysisService;
import com.eason.worldcup.integration.oddsharvester.OddsHarvesterJsonAdapter;
import com.eason.worldcup.integration.oddsharvester.OddsHarvesterProductionService;
import com.eason.worldcup.integration.oddsharvester.VerifiedH2HHistoryEvidence;
import com.eason.worldcup.integration.oddsharvester.VerifiedH2HIdentityRegistry;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanBookmakerIdentity;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsImportBatch;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsQuoteRecord;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsQuoteType;
import com.eason.worldcup.integration.oddsharvester.model.OddsMarketType;
import com.eason.worldcup.integration.oddsharvester.model.OddsPeriod;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsTimestampParser;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsBatchArchive;
import com.eason.worldcup.model.MatchSchedule;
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
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.Optional;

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
                .andExpect(jsonPath("$.evaluation.rawMatchRecords").value(1))
                .andExpect(jsonPath("$.evaluation.uniqueIdentifiableMatches").value(1))
                .andExpect(jsonPath("$.evaluation.rankedRows.length()").value(1))
                .andExpect(jsonPath("$.evaluation.rankedRows[0].bookmakerKey").value("betclic"))
                .andExpect(jsonPath("$.evaluation.rankedRows[0].marketCoverage").value(1.0))
                .andExpect(jsonPath("$.evaluation.rankedRows[0].currentOddsCoverage").value(1.0));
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

    @Test
    void headToHeadEndpointHydratesOpeningOddsFromTheRealJsonArchive() throws Exception {
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        EuropeanOddsBatchArchive h2hArchive =
                new EuropeanOddsBatchArchive(mapper, archiveDirectory.resolve("head-to-head"));
        h2hArchive.append(headToHeadBatch("h2h-current-batch", "current-event",
                Instant.parse("2026-01-04T08:00:00Z")));
        h2hArchive.append(headToHeadBatch("h2h-history-batch", "history-event",
                Instant.parse("2025-06-04T08:00:00Z")));
        EuropeanOddsQuoteQueryService h2hQuery = new EuropeanOddsQuoteQueryService(h2hArchive, mapper);
        DataRepository h2hRepository = mock(DataRepository.class);
        when(h2hRepository.getSchedules()).thenReturn(List.of());
        var productionService = new OddsHarvesterProductionService(
                h2hArchive, h2hQuery, new OddsHarvesterJsonAdapter(mapper), h2hRepository, mapper);
        var analysisService = new OddsHarvesterAnalysisService(
                h2hQuery, h2hRepository, verifiedHistoryIdentityRegistry(), verifiedHistoryEvidenceStore());
        MockMvc h2hMvc = standaloneSetup(new OddsHarvesterController(productionService, analysisService))
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper))
                .build();

        String request = "{\"current\":{" 
                + "\"fixtureId\":\"current-event\",\"competitionId\":\"league-1\","
                + "\"date\":\"2026-01-04\",\"homeTeamId\":\"team-a\","
                + "\"awayTeamId\":\"team-b\",\"homeScore\":null,\"awayScore\":null,"
                + "\"bookmakerOpenings\":{}},\"verifiedHistory\":[{"
                + "\"fixtureId\":\"history-event\",\"competitionId\":\"league-1\","
                + "\"date\":\"2025-06-04\",\"homeTeamId\":\"team-a\","
                + "\"awayTeamId\":\"team-b\",\"homeScore\":2,\"awayScore\":0,"
                + "\"bookmakerOpenings\":{}}]}";

        h2hMvc.perform(post(BASE + "/analysis/head-to-head")
                        .contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("QUALIFIED"))
                .andExpect(jsonPath("$.classification").value("H2"))
                .andExpect(jsonPath("$.direction").value("HOME"))
                .andExpect(jsonPath("$.comparisons.length()").value(3))
                .andExpect(jsonPath("$.votes.HOME").value(3));
    }

    @Test
    void qualifiedMovementEndpointUsesArchivedQuotesAndExactScheduleAssociation() throws Exception {
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        EuropeanOddsBatchArchive movementArchive =
                new EuropeanOddsBatchArchive(mapper, archiveDirectory.resolve("qualified-movement"));
        EuropeanOddsQuoteQueryService movementQuery =
                new EuropeanOddsQuoteQueryService(movementArchive, mapper);
        DataRepository movementRepository = mock(DataRepository.class);

        MatchSchedule schedule = new MatchSchedule();
        schedule.setMatchId("APP-1");
        schedule.setMatchDate(LocalDate.of(2026, 1, 4));
        schedule.setKickoffTime(LocalTime.of(18, 0));
        schedule.setHomeTeamEn("Manchester City");
        schedule.setAwayTeamEn("Chelsea");
        when(movementRepository.getSchedules()).thenReturn(List.of(schedule));

        movementArchive.append(qualifiedMovementBatch());
        var productionService = new OddsHarvesterProductionService(
                movementArchive, movementQuery, new OddsHarvesterJsonAdapter(mapper), movementRepository, mapper);
        var analysisService = new OddsHarvesterAnalysisService(movementQuery, movementRepository);
        MockMvc movementMvc = standaloneSetup(new OddsHarvesterController(productionService, analysisService))
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper))
                .build();

        movementMvc.perform(get(BASE + "/analysis/movement")
                        .param("applicationMatchId", "APP-1")
                        .param("coreBookmakerIds", "book-a", "book-b", "book-c"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("QUALIFIED"))
                .andExpect(jsonPath("$.direction").value("HOME"))
                .andExpect(jsonPath("$.earliestTwo[0]").value("book-a"))
                .andExpect(jsonPath("$.earliestTwo[1]").value("book-b"))
                .andExpect(jsonPath("$.votes.HOME").value(3))
                .andExpect(jsonPath("$.bookmakers.length()").value(3))
                .andExpect(jsonPath("$.bookmakers[0].valid").value(true))
                .andExpect(jsonPath("$.bookmakers[1].valid").value(true))
                .andExpect(jsonPath("$.bookmakers[2].valid").value(true));
    }

    private static EuropeanOddsImportBatch headToHeadBatch(
            String batchId, String sourceMatchId, Instant capturedAt) {
        EuropeanOddsTimestampParser timestamps = new EuropeanOddsTimestampParser(Set.of("UTC"));
        List<EuropeanOddsQuoteRecord> quotes = new ArrayList<>();
        String[] outcomes = {"1", "X", "2"};
        BigDecimal[] odds = {new BigDecimal("2.0"), new BigDecimal("3.2"), new BigDecimal("4.0")};
        for (String bookmakerId : List.of("book-a", "book-b", "book-c")) {
            var bookmaker = new EuropeanBookmakerIdentity(
                    bookmakerId, bookmakerId, bookmakerId, "integration-test", "registry-v1");
            for (int i = 0; i < outcomes.length; i++) {
                Instant sourceTime = capturedAt.minusSeconds(3600);
                quotes.add(new EuropeanOddsQuoteRecord(
                        batchId + "-" + bookmakerId + "-" + outcomes[i], "", sourceMatchId,
                        bookmaker, "1x2_market", OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME,
                        "", outcomes[i], EuropeanOddsQuoteType.OPENING, odds[i],
                        timestamps.parse(sourceTime.toString(), "UTC"), capturedAt,
                        batchId + ".json", "{\"odds\":\"" + odds[i].toPlainString() + "\"}"));
            }
        }
        return new EuropeanOddsImportBatch(batchId, "OddsHarvester", "integration-test",
                capturedAt.plusSeconds(1), capturedAt, batchId + ".json", "",
                "[{\"event_id\":\"" + sourceMatchId
                        + "\",\"league_name\":\"Integration League\",\"season\":\"2025-2026\","
                        + "\"home_team\":\"Home FC\",\"away_team\":\"Away FC\","
                        + "\"match_date\":\"" + capturedAt + "\",\"1x2_market\":[]}]",
                quotes);
    }

    private static EuropeanOddsImportBatch qualifiedMovementBatch() {
        String rawPayload = "[{"
                + "\"event_id\":\"source-event-1\","
                + "\"league_name\":\"Premier League\","
                + "\"season\":\"2025-2026\","
                + "\"home_team\":\"Manchester City\","
                + "\"away_team\":\"Chelsea\","
                + "\"match_date\":\"2026-01-04 10:00:00 UTC\","
                + "\"1x2_market\":[]"
                + "}]";
        EuropeanOddsTimestampParser timestamps = new EuropeanOddsTimestampParser(Set.of("UTC"));
        List<EuropeanOddsQuoteRecord> quotes = new ArrayList<>();
        List<String> bookmakers = List.of("book-a", "book-b", "book-c");
        String[] outcomes = {"1", "X", "2"};
        BigDecimal[] openingOdds = {
                new BigDecimal("2.0"), new BigDecimal("3.2"), new BigDecimal("4.0")};
        BigDecimal[] historyOdds = {
                new BigDecimal("1.5"), new BigDecimal("4.0"), new BigDecimal("6.0")};

        for (int bookIndex = 0; bookIndex < bookmakers.size(); bookIndex++) {
            String bookmakerId = bookmakers.get(bookIndex);
            var identity = new EuropeanBookmakerIdentity(
                    bookmakerId, "Book " + bookmakerId.substring(bookmakerId.length() - 1),
                    "Book " + bookmakerId, "integration-test", "registry-v1");
            Instant openingAt = Instant.parse("2026-01-04T10:0" + bookIndex + ":00Z");
            Instant historyAt = openingAt.plusSeconds(3600);
            for (int outcomeIndex = 0; outcomeIndex < outcomes.length; outcomeIndex++) {
                quotes.add(movementQuote(timestamps, identity, bookmakerId + "-open-" + outcomes[outcomeIndex],
                        outcomes[outcomeIndex], openingOdds[outcomeIndex],
                        EuropeanOddsQuoteType.OPENING, openingAt));
                quotes.add(movementQuote(timestamps, identity, bookmakerId + "-history-" + outcomes[outcomeIndex],
                        outcomes[outcomeIndex], historyOdds[outcomeIndex],
                        EuropeanOddsQuoteType.HISTORY, historyAt));
            }
        }

        Instant batchCapturedAt = Instant.parse("2026-01-04T12:00:00Z");
        return new EuropeanOddsImportBatch(
                "qualified-movement-batch", "OddsHarvester", "integration-test",
                batchCapturedAt.plusSeconds(1), batchCapturedAt, "qualified-movement.json", "",
                rawPayload, quotes);
    }

    private static EuropeanOddsQuoteRecord movementQuote(
            EuropeanOddsTimestampParser timestamps,
            EuropeanBookmakerIdentity bookmaker,
            String quoteId,
            String outcome,
            BigDecimal odds,
            EuropeanOddsQuoteType quoteType,
            Instant sourceTime) {
        var timestamp = timestamps.parse(sourceTime.toString(), "UTC");
        return new EuropeanOddsQuoteRecord(
                quoteId, "", "source-event-1", bookmaker, "1x2_market",
                OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "", outcome, quoteType,
                odds, timestamp, sourceTime.plusSeconds(300),
                "qualified-movement.json", "{\"odds\":\"" + odds.toPlainString() + "\"}");
    }

    private static EuropeanOddsImportBatch testBatch() {
        String rawPayload = "[{"
                + "\"event_id\":\"source-event-1\","
                + "\"league_name\":\"Premier League\","
                + "\"season\":\"2025-2026\","
                + "\"home_team\":\"Manchester City\","
                + "\"away_team\":\"Chelsea\","
                + "\"match_date\":\"2026-01-04 17:30:00 UTC\","
                + "\"1x2_market\":[{"
                + "\"1\":\"2.10\",\"X\":\"3.20\",\"2\":\"4.00\","
                + "\"bookmaker_name\":\"Betclic.fr\",\"period\":\"FullTime\","
                + "\"submarket_name\":\"1X2\",\"odds_history_data\":["
                + "{\"opening_odds\":{\"timestamp\":\"2026-01-03T10:00:00Z\",\"odds\":2.20},"
                + "\"odds_history\":[{\"timestamp\":\"2026-01-04T17:00:00Z\",\"odds\":2.10}]},"
                + "{\"opening_odds\":{\"timestamp\":\"2026-01-03T10:00:00Z\",\"odds\":3.30},"
                + "\"odds_history\":[{\"timestamp\":\"2026-01-04T17:00:00Z\",\"odds\":3.20}]},"
                + "{\"opening_odds\":{\"timestamp\":\"2026-01-03T10:00:00Z\",\"odds\":4.10},"
                + "\"odds_history\":[{\"timestamp\":\"2026-01-04T17:00:00Z\",\"odds\":4.00}]}]}]"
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

    private static VerifiedH2HIdentityRegistry verifiedHistoryIdentityRegistry() {
        Instant capturedAt = Instant.parse("2026-01-03T00:00:00Z");
        Instant verifiedAt = Instant.parse("2026-01-04T00:00:00Z");
        LocalDate validFrom = LocalDate.of(2000, 1, 1);
        var teams = List.of(
                new VerifiedH2HIdentityRegistry.TeamMapping(
                        "ESPN", "provider-home", "team-a",
                        VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED,
                        "offline-test:home", capturedAt, verifiedAt, "offline-test", validFrom, null),
                new VerifiedH2HIdentityRegistry.TeamMapping(
                        "ESPN", "provider-away", "team-b",
                        VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED,
                        "offline-test:away", capturedAt, verifiedAt, "offline-test", validFrom, null));
        var competitions = List.of(new VerifiedH2HIdentityRegistry.CompetitionMapping(
                "ESPN", "provider-league", "league-1",
                VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED,
                "offline-test:league", capturedAt, verifiedAt, "offline-test", validFrom, null));
        var bindings = List.of(
                new VerifiedH2HIdentityRegistry.FixtureBinding(
                        "current-event", "current-event", "ESPN", "provider-current-event", "provider-league",
                        "provider-home", "provider-away", LocalDate.of(2026, 1, 4),
                        VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED,
                        "offline-test:current-event", capturedAt, verifiedAt, "offline-test"),
                new VerifiedH2HIdentityRegistry.FixtureBinding(
                        "history-event", "history-event", "ESPN", "provider-history-event", "provider-league",
                        "provider-home", "provider-away", LocalDate.of(2025, 6, 4),
                        VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED,
                        "offline-test:history-event", capturedAt, verifiedAt, "offline-test"));
        try {
            var constructor = VerifiedH2HIdentityRegistry.class.getDeclaredConstructor(
                    List.class, List.class, List.class);
            constructor.setAccessible(true);
            return constructor.newInstance(teams, competitions, bindings);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Unable to construct isolated identity registry fixture", failure);
        }
    }

    private static VerifiedH2HHistoryEvidence.EvidenceStore verifiedHistoryEvidenceStore() {
        String hash = "b".repeat(64);
        var manifest = new VerifiedH2HHistoryEvidence.WindowManifest(
                "current-event", "league-1", "team-a", "team-b",
                LocalDate.of(2026, 1, 4).minusMonths(24), LocalDate.of(2026, 1, 4),
                List.of("history-event"), List.of("history-event"), hash,
                VerifiedH2HHistoryEvidence.VerificationStatus.VERIFIED,
                "offline-test-window-auditor", Instant.parse("2026-01-04T00:00:00Z"),
                new VerifiedH2HHistoryEvidence.WindowEnumerationProvenance(
                        "offline-test-results-feed", "offline-fixture-v1", "h2h-test-enumerator-v1",
                        "competition=league-1\n"
                                + "home=team-a\n"
                                + "away=team-b\nfromInclusive="
                                + LocalDate.of(2026, 1, 4).minusMonths(24)
                                + "\ntoExclusive=" + LocalDate.of(2026, 1, 4),
                        1, 1, true, hash,
                        Instant.parse("2026-01-04T00:00:00Z"),
                        Instant.parse("2026-01-04T00:01:00Z")));
        var result = new VerifiedH2HHistoryEvidence.FixtureResultEvidence(
                "history-event", "league-1", LocalDate.of(2025, 6, 4), "team-a", "team-b",
                2, 0, "offline-test-results-feed", "history-record-1", hash,
                VerifiedH2HHistoryEvidence.VerificationStatus.VERIFIED,
                "offline-test-curator", Instant.parse("2026-01-04T00:00:00Z"));
        return new VerifiedH2HHistoryEvidence.EvidenceStore() {
            @Override public Optional<VerifiedH2HHistoryEvidence.WindowManifest> findWindowManifest(
                    String currentFixtureId, String competitionId, String homeTeamId, String awayTeamId,
                    LocalDate windowStartInclusive, LocalDate windowEndExclusive) {
                return Optional.of(manifest);
            }
            @Override public Optional<VerifiedH2HHistoryEvidence.FixtureResultEvidence> findFixtureResult(
                    String fixtureId) {
                return "history-event".equals(fixtureId) ? Optional.of(result) : Optional.empty();
            }
        };
    }
}