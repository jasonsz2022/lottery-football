package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.EuropeanBookmakerIdentity;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsQuoteRecord;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsQuoteType;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsTimestampParser;
import com.eason.worldcup.integration.oddsharvester.model.OddsMarketType;
import com.eason.worldcup.integration.oddsharvester.model.OddsPeriod;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsBatchArchive;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsMatchAssociationProjection;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsQuoteQueryService;
import com.eason.worldcup.model.MatchSchedule;
import com.eason.worldcup.service.DataRepository;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OddsHarvesterAnalysisServiceTest {

    private final EuropeanOddsBatchArchive archive = mock(EuropeanOddsBatchArchive.class);
    private final EuropeanOddsQuoteQueryService queryService = mock(EuropeanOddsQuoteQueryService.class);
    private final DataRepository dataRepository = mock(DataRepository.class);
    private final OddsHarvesterAnalysisService service =
            new OddsHarvesterAnalysisService(archive, queryService, dataRepository);

    @Test
    void movementUsesOnlyMatchedQuotesAndVerifiedSourceTimes() throws Exception {
        EuropeanOddsTimestampParser timestamps = new EuropeanOddsTimestampParser(Set.of("UTC"));
        List<EuropeanOddsMatchAssociationProjection.AssociatedObservation> rows = new ArrayList<>();
        List<String> bookmakerIds = List.of("book-a", "book-b", "book-c");
        String[] outcomes = {"1", "X", "2"};
        BigDecimal[] openingOdds = {new BigDecimal("2.0"), new BigDecimal("3.2"), new BigDecimal("4.0")};
        BigDecimal[] historyOdds = {new BigDecimal("1.5"), new BigDecimal("4.0"), new BigDecimal("6.0")};

        for (int bookIndex = 0; bookIndex < bookmakerIds.size(); bookIndex++) {
            String bookmakerId = bookmakerIds.get(bookIndex);
            EuropeanBookmakerIdentity identity = new EuropeanBookmakerIdentity(
                    bookmakerId, bookmakerId, bookmakerId, "provider", "test-v1");
            Instant openingAt = Instant.parse("2026-01-01T10:0" + bookIndex + ":00Z");
            Instant historyAt = openingAt.plusSeconds(3600);
            for (int outcomeIndex = 0; outcomeIndex < outcomes.length; outcomeIndex++) {
                rows.add(matched(openingQuote(
                        timestamps, identity, bookmakerId + "-open-" + outcomes[outcomeIndex],
                        outcomes[outcomeIndex], openingOdds[outcomeIndex], openingAt)));
                rows.add(matched(historyQuote(
                        timestamps, identity, bookmakerId + "-history-" + outcomes[outcomeIndex],
                        outcomes[outcomeIndex], historyOdds[outcomeIndex], historyAt)));
            }
        }

        when(dataRepository.getSchedules()).thenReturn(List.<MatchSchedule>of());
        when(queryService.queryWithAssociations(any(), anyList())).thenReturn(rows);

        OddsMovementAnalyzer.Evaluation result = service.analyzeMovement("app-match-1", bookmakerIds);

        assertEquals(OddsMovementAnalyzer.Status.QUALIFIED, result.status());
        assertEquals(OddsMovementAnalyzer.Direction.HOME, result.direction());
    }

    @Test
    void movementRequiresExplicitThreeOrFourCoreBookmakers() {
        assertThrows(IllegalArgumentException.class,
                () -> service.analyzeMovement("app-match-1", List.of("book-a", "book-b")));
    }

    @Test
    void headToHeadDelegatesOnlyCallerSuppliedVerifiedIdentityEvidence() {
        HeadToHeadOpeningOddsAnalyzer.Evaluation result =
                service.analyzeHeadToHead(null, null);
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.INSUFFICIENT_HISTORICAL_DATA, result.status());
    }

    private static EuropeanOddsMatchAssociationProjection.AssociatedObservation matched(
            EuropeanOddsQuoteRecord quote) {
        var observation = new EuropeanOddsQuoteQueryService.Observation("batch-1", quote);
        return new EuropeanOddsMatchAssociationProjection.AssociatedObservation(
                observation, EuropeanOddsMatchAssociationProjection.Status.MATCHED,
                "app-match-1", List.of("app-match-1"), "EXACT_FIXTURE_MATCH");
    }

    private static EuropeanOddsQuoteRecord openingQuote(
            EuropeanOddsTimestampParser parser, EuropeanBookmakerIdentity identity, String id,
            String outcome, BigDecimal odds, Instant at) {
        return quote(parser, identity, id, outcome, odds, EuropeanOddsQuoteType.OPENING, at);
    }

    private static EuropeanOddsQuoteRecord historyQuote(
            EuropeanOddsTimestampParser parser, EuropeanBookmakerIdentity identity, String id,
            String outcome, BigDecimal odds, Instant at) {
        return quote(parser, identity, id, outcome, odds, EuropeanOddsQuoteType.HISTORY, at);
    }

    private static EuropeanOddsQuoteRecord quote(
            EuropeanOddsTimestampParser parser, EuropeanBookmakerIdentity identity, String id,
            String outcome, BigDecimal odds, EuropeanOddsQuoteType type, Instant at) {
        String rawTime = at.toString().replace("Z", "");
        var sourceTime = parser.parse(rawTime, "UTC");
        return new EuropeanOddsQuoteRecord(
                id, "app-match-1", "source-match-1", identity, "1x2_market",
                OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "", outcome, type,
                odds, sourceTime, at.plusSeconds(7200), "test-fixture", "{}");
    }
}
