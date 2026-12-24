package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.EuropeanBookmakerIdentity;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsQuoteRecord;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsQuoteType;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsSourceTimestamp;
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
import java.time.LocalDate;
import java.util.Map;
import java.util.ArrayList;
import java.util.List;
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
            new OddsHarvesterAnalysisService(queryService, dataRepository);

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
            EuropeanBookmakerIdentity identity = identity(bookmakerId);
            Instant openingAt = Instant.parse("2026-01-01T10:0" + bookIndex + ":00Z");
            Instant historyAt = openingAt.plusSeconds(3600);
            for (int outcomeIndex = 0; outcomeIndex < outcomes.length; outcomeIndex++) {
                rows.add(matched(quote(timestamps, identity, bookmakerId + "-open-" + outcomes[outcomeIndex],
                        outcomes[outcomeIndex], openingOdds[outcomeIndex], EuropeanOddsQuoteType.OPENING, openingAt)));
                rows.add(matched(quote(timestamps, identity, bookmakerId + "-history-" + outcomes[outcomeIndex],
                        outcomes[outcomeIndex], historyOdds[outcomeIndex], EuropeanOddsQuoteType.HISTORY, historyAt)));
            }
        }

        when(dataRepository.getSchedules()).thenReturn(List.<MatchSchedule>of());
        when(queryService.query(any(), anyList())).thenReturn(observations(rows));

        OddsMovementAnalyzer.Evaluation result = service.analyzeMovement("app-match-1", bookmakerIds);

        assertEquals(OddsMovementAnalyzer.Status.QUALIFIED, result.status());
        assertEquals(OddsMovementAnalyzer.Direction.HOME, result.direction());
    }

    @Test
    void movementNeverCombinesPartialOpeningSnapshotsAcrossBatches() throws Exception {
        EuropeanOddsTimestampParser timestamps = new EuropeanOddsTimestampParser(Set.of("UTC"));
        List<EuropeanOddsMatchAssociationProjection.AssociatedObservation> rows = new ArrayList<>();
        List<String> books = List.of("book-a", "book-b", "book-c");
        String[] outcomes = {"1", "X", "2"};
        for (String book : books) {
            EuropeanBookmakerIdentity identity = identity(book);
            Instant at = Instant.parse("2026-01-01T10:00:00Z");
            rows.add(matched("batch-a", quote(timestamps, identity, book+"-a-1", "1",
                    new BigDecimal("2.0"), EuropeanOddsQuoteType.OPENING, at)));
            rows.add(matched("batch-a", quote(timestamps, identity, book+"-a-x", "X",
                    new BigDecimal("3.2"), EuropeanOddsQuoteType.OPENING, at)));
            rows.add(matched("batch-b", quote(timestamps, identity, book+"-b-x", "X",
                    new BigDecimal("3.2"), EuropeanOddsQuoteType.OPENING, at)));
            rows.add(matched("batch-b", quote(timestamps, identity, book+"-b-2", "2",
                    new BigDecimal("4.0"), EuropeanOddsQuoteType.OPENING, at)));
            Instant historyAt = at.plusSeconds(3600);
            for (int i = 0; i < outcomes.length; i++) {
                rows.add(matched("batch-c", quote(timestamps, identity, book+"-h-"+outcomes[i],
                        outcomes[i], new BigDecimal[] {new BigDecimal("1.5"), new BigDecimal("4.0"),
                                new BigDecimal("6.0")}[i], EuropeanOddsQuoteType.HISTORY, historyAt)));
            }
        }
        when(dataRepository.getSchedules()).thenReturn(List.<MatchSchedule>of());
        when(queryService.query(any(), anyList())).thenReturn(observations(rows));
        OddsMovementAnalyzer.Evaluation result = service.analyzeMovement("app-match-1", books);
        assertEquals(false, result.status() == OddsMovementAnalyzer.Status.QUALIFIED);
    }

    @Test
    void movementRejectsConflictingOutcomeInsideOneSnapshot() throws Exception {
        EuropeanOddsTimestampParser timestamps = new EuropeanOddsTimestampParser(Set.of("UTC"));
        List<EuropeanOddsMatchAssociationProjection.AssociatedObservation> rows = new ArrayList<>();
        List<String> books = List.of("book-a", "book-b", "book-c");
        String[] outcomes = {"1", "X", "2"};
        for (String book : books) {
            EuropeanBookmakerIdentity identity = identity(book);
            Instant at = Instant.parse("2026-01-01T10:00:00Z");
            rows.add(matched("batch-a", quote(timestamps, identity, book+"-1", "1",
                    new BigDecimal("2.0"), EuropeanOddsQuoteType.OPENING, at)));
            rows.add(matched("batch-a", quote(timestamps, identity, book+"-1-conflict", "1",
                    new BigDecimal("2.2"), EuropeanOddsQuoteType.OPENING, at)));
            rows.add(matched("batch-a", quote(timestamps, identity, book+"-x", "X",
                    new BigDecimal("3.2"), EuropeanOddsQuoteType.OPENING, at)));
            rows.add(matched("batch-a", quote(timestamps, identity, book+"-2", "2",
                    new BigDecimal("4.0"), EuropeanOddsQuoteType.OPENING, at)));
        }
        when(dataRepository.getSchedules()).thenReturn(List.<MatchSchedule>of());
        when(queryService.query(any(), anyList())).thenReturn(observations(rows));
        OddsMovementAnalyzer.Evaluation result = service.analyzeMovement("app-match-1", books);
        assertEquals(false, result.status() == OddsMovementAnalyzer.Status.QUALIFIED);
    }

    @Test
    void timezoneNaiveOpeningQuotesNeverEnterChronologicalAnalysis() throws Exception {
        EuropeanOddsTimestampParser timestamps = new EuropeanOddsTimestampParser(Set.of("UTC"));
        List<EuropeanOddsMatchAssociationProjection.AssociatedObservation> rows = new ArrayList<>();
        List<String> bookmakerIds = List.of("book-a", "book-b", "book-c");
        String[] outcomes = {"1", "X", "2"};
        BigDecimal[] openingOdds = {new BigDecimal("2.0"), new BigDecimal("3.2"), new BigDecimal("4.0")};
        BigDecimal[] historyOdds = {new BigDecimal("1.5"), new BigDecimal("4.0"), new BigDecimal("6.0")};

        for (int bookIndex = 0; bookIndex < bookmakerIds.size(); bookIndex++) {
            String bookmakerId = bookmakerIds.get(bookIndex);
            EuropeanBookmakerIdentity identity = identity(bookmakerId);
            Instant openingAt = Instant.parse("2026-01-01T10:0" + bookIndex + ":00Z");
            Instant historyAt = openingAt.plusSeconds(3600);
            for (int outcomeIndex = 0; outcomeIndex < outcomes.length; outcomeIndex++) {
                rows.add(matched(unresolvedOpeningQuote(identity,
                        bookmakerId + "-open-" + outcomes[outcomeIndex], outcomes[outcomeIndex],
                        openingOdds[outcomeIndex], "2026-01-01T10:00:00")));
                rows.add(matched(quote(timestamps, identity, bookmakerId + "-history-" + outcomes[outcomeIndex],
                        outcomes[outcomeIndex], historyOdds[outcomeIndex], EuropeanOddsQuoteType.HISTORY, historyAt)));
            }
        }

        when(dataRepository.getSchedules()).thenReturn(List.<MatchSchedule>of());
        when(queryService.query(any(), anyList())).thenReturn(observations(rows));

        OddsMovementAnalyzer.Evaluation result = service.analyzeMovement("app-match-1", bookmakerIds);

        assertEquals(OddsMovementAnalyzer.Status.OPENING_TIME_UNVERIFIED, result.status());
        assertEquals(null, result.direction());
    }

    @Test
    void headToHeadNeverCombinesOpeningOutcomesAcrossBatches() throws Exception {
        EuropeanOddsTimestampParser timestamps = new EuropeanOddsTimestampParser(Set.of("UTC"));
        List<EuropeanOddsQuoteQueryService.Observation> current = new ArrayList<>();
        List<EuropeanOddsQuoteQueryService.Observation> historical = new ArrayList<>();
        List<String> books = List.of("book-a", "book-b", "book-c");
        for (String book : books) {
            EuropeanBookmakerIdentity identity = identity(book);
            Instant currentAt = Instant.parse("2026-01-10T10:00:00Z");
            Instant historicalAt = Instant.parse("2025-12-10T10:00:00Z");
            for (String outcome : List.of("1", "X")) {
                current.add(new EuropeanOddsQuoteQueryService.Observation("batch-a",
                        quote(timestamps, identity, book+"-current-a-"+outcome, outcome,
                                new BigDecimal("2.0"), EuropeanOddsQuoteType.OPENING, currentAt)));
                historical.add(new EuropeanOddsQuoteQueryService.Observation("batch-a",
                        quote(timestamps, identity, book+"-history-a-"+outcome, outcome,
                                new BigDecimal("2.0"), EuropeanOddsQuoteType.OPENING, historicalAt)));
            }
            for (String outcome : List.of("X", "2")) {
                current.add(new EuropeanOddsQuoteQueryService.Observation("batch-b",
                        quote(timestamps, identity, book+"-current-b-"+outcome, outcome,
                                new BigDecimal("3.0"), EuropeanOddsQuoteType.OPENING, currentAt)));
                historical.add(new EuropeanOddsQuoteQueryService.Observation("batch-b",
                        quote(timestamps, identity, book+"-history-b-"+outcome, outcome,
                                new BigDecimal("3.0"), EuropeanOddsQuoteType.OPENING, historicalAt)));
            }
        }
        when(queryService.queryWithAssociations(any(), anyList())).thenReturn(
                associated(current, EuropeanOddsMatchAssociationProjection.Status.NO_MATCH),
                associated(historical, EuropeanOddsMatchAssociationProjection.Status.NO_MATCH));
        var currentFixture = new HeadToHeadOpeningOddsAnalyzer.Fixture(
                "current-fixture", "competition", LocalDate.of(2026, 1, 10),
                "home", "away", null, null, Map.of());
        var priorFixture = new HeadToHeadOpeningOddsAnalyzer.Fixture(
                "history-fixture", "competition", LocalDate.of(2025, 12, 10),
                "home", "away", 2, 0, Map.of());
        HeadToHeadOpeningOddsAnalyzer.Evaluation result =
                serviceWithEvidence(currentFixture, priorFixture).analyzeHeadToHead(currentFixture, List.of(priorFixture));
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.INSUFFICIENT_BOOKMAKER_ODDS, result.status());
    }

    @Test
    void headToHeadRejectsConflictingSourceFixtureIdentityAcrossBatches() throws Exception {
        EuropeanOddsTimestampParser timestamps = new EuropeanOddsTimestampParser(Set.of("UTC"));
        List<EuropeanOddsQuoteQueryService.Observation> current = new ArrayList<>();
        List<EuropeanOddsQuoteQueryService.Observation> historical = new ArrayList<>();
        List<String> books = List.of("book-a", "book-b", "book-c");
        String[] outcomes = {"1", "X", "2"};
        BigDecimal[] odds = {new BigDecimal("2.0"), new BigDecimal("3.2"), new BigDecimal("4.0")};
        Instant currentAt = Instant.parse("2026-01-10T10:00:00Z");
        Instant historicalAt = Instant.parse("2025-12-10T10:00:00Z");
        for (String book : books) {
            EuropeanBookmakerIdentity identity = identity(book);
            for (int i = 0; i < outcomes.length; i++) {
                current.add(new EuropeanOddsQuoteQueryService.Observation("batch-current",
                        quote(timestamps, identity, book + "-current-" + outcomes[i], outcomes[i],
                                odds[i], EuropeanOddsQuoteType.OPENING, currentAt)));
                historical.add(new EuropeanOddsQuoteQueryService.Observation("batch-history",
                        quote(timestamps, identity, book + "-history-" + outcomes[i], outcomes[i],
                                odds[i], EuropeanOddsQuoteType.OPENING, historicalAt)));
            }
        }
        when(queryService.queryWithAssociations(any(), anyList())).thenReturn(
                associated(current, EuropeanOddsMatchAssociationProjection.Status.DUPLICATE_SOURCE_EVENT_ID),
                associated(historical, EuropeanOddsMatchAssociationProjection.Status.NO_MATCH));

        var currentFixture = new HeadToHeadOpeningOddsAnalyzer.Fixture(
                "current-fixture", "competition", LocalDate.of(2026, 1, 10),
                "home", "away", null, null, Map.of());
        var priorFixture = new HeadToHeadOpeningOddsAnalyzer.Fixture(
                "history-fixture", "competition", LocalDate.of(2025, 12, 10),
                "home", "away", 2, 0, Map.of());

        HeadToHeadOpeningOddsAnalyzer.Evaluation result =
                serviceWithEvidence(currentFixture, priorFixture).analyzeHeadToHead(currentFixture, List.of(priorFixture));

        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.INSUFFICIENT_BOOKMAKER_ODDS, result.status());
    }

    @Test
    void headToHeadRejectsDifferentCompleteOpeningSnapshotsForOneBookmaker() throws Exception {
        EuropeanOddsTimestampParser timestamps = new EuropeanOddsTimestampParser(Set.of("UTC"));
        List<EuropeanOddsQuoteQueryService.Observation> current = new ArrayList<>();
        List<EuropeanOddsQuoteQueryService.Observation> historical = new ArrayList<>();
        List<String> books = List.of("book-a", "book-b", "book-c");
        String[] outcomes = {"1", "X", "2"};
        BigDecimal[] firstOdds = {new BigDecimal("2.0"), new BigDecimal("3.2"), new BigDecimal("4.0")};
        BigDecimal[] secondOdds = {new BigDecimal("2.2"), new BigDecimal("3.0"), new BigDecimal("4.0")};
        Instant currentAt = Instant.parse("2026-01-10T10:00:00Z");
        Instant secondCurrentAt = currentAt.plusSeconds(60);
        Instant historicalAt = Instant.parse("2025-12-10T10:00:00Z");
        for (String book : books) {
            EuropeanBookmakerIdentity identity = identity(book);
            for (int i = 0; i < outcomes.length; i++) {
                current.add(new EuropeanOddsQuoteQueryService.Observation("batch-current-a",
                        quote(timestamps, identity, book + "-current-a-" + outcomes[i], outcomes[i],
                                firstOdds[i], EuropeanOddsQuoteType.OPENING, currentAt)));
                current.add(new EuropeanOddsQuoteQueryService.Observation("batch-current-b",
                        quote(timestamps, identity, book + "-current-b-" + outcomes[i], outcomes[i],
                                secondOdds[i], EuropeanOddsQuoteType.OPENING, secondCurrentAt)));
                historical.add(new EuropeanOddsQuoteQueryService.Observation("batch-history",
                        quote(timestamps, identity, book + "-history-" + outcomes[i], outcomes[i],
                                firstOdds[i], EuropeanOddsQuoteType.OPENING, historicalAt)));
            }
        }
        when(queryService.queryWithAssociations(any(), anyList())).thenReturn(
                associated(current, EuropeanOddsMatchAssociationProjection.Status.NO_MATCH),
                associated(historical, EuropeanOddsMatchAssociationProjection.Status.NO_MATCH));

        var currentFixture = new HeadToHeadOpeningOddsAnalyzer.Fixture(
                "current-fixture", "competition", LocalDate.of(2026, 1, 10),
                "home", "away", null, null, Map.of());
        var priorFixture = new HeadToHeadOpeningOddsAnalyzer.Fixture(
                "history-fixture", "competition", LocalDate.of(2025, 12, 10),
                "home", "away", 2, 0, Map.of());

        HeadToHeadOpeningOddsAnalyzer.Evaluation result =
                serviceWithEvidence(currentFixture, priorFixture).analyzeHeadToHead(currentFixture, List.of(priorFixture));

        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.INSUFFICIENT_BOOKMAKER_ODDS, result.status());
    }

    @Test
    void headToHeadRejectsIncompleteOpeningSnapshotAlongsideCompleteSnapshot() throws Exception {
        EuropeanOddsTimestampParser timestamps = new EuropeanOddsTimestampParser(Set.of("UTC"));
        List<EuropeanOddsQuoteQueryService.Observation> current = new ArrayList<>();
        List<EuropeanOddsQuoteQueryService.Observation> historical = new ArrayList<>();
        List<String> books = List.of("book-a", "book-b", "book-c");
        String[] outcomes = {"1", "X", "2"};
        BigDecimal[] odds = {new BigDecimal("2.0"), new BigDecimal("3.2"), new BigDecimal("4.0")};
        Instant currentAt = Instant.parse("2026-01-10T10:00:00Z");
        Instant partialCurrentAt = currentAt.plusSeconds(60);
        Instant historicalAt = Instant.parse("2025-12-10T10:00:00Z");
        for (String book : books) {
            EuropeanBookmakerIdentity identity = identity(book);
            for (int i = 0; i < outcomes.length; i++) {
                current.add(new EuropeanOddsQuoteQueryService.Observation("batch-current-complete",
                        quote(timestamps, identity, book + "-current-complete-" + outcomes[i], outcomes[i],
                                odds[i], EuropeanOddsQuoteType.OPENING, currentAt)));
                historical.add(new EuropeanOddsQuoteQueryService.Observation("batch-history",
                        quote(timestamps, identity, book + "-history-" + outcomes[i], outcomes[i],
                                odds[i], EuropeanOddsQuoteType.OPENING, historicalAt)));
            }
            // A second opening snapshot for this bookmaker contains only one
            // outcome. Its presence must invalidate the otherwise complete snapshot.
            current.add(new EuropeanOddsQuoteQueryService.Observation("batch-current-partial",
                    quote(timestamps, identity, book + "-current-partial-1", "1",
                            odds[0], EuropeanOddsQuoteType.OPENING, partialCurrentAt)));
        }
        when(queryService.queryWithAssociations(any(), anyList())).thenReturn(
                associated(current, EuropeanOddsMatchAssociationProjection.Status.NO_MATCH),
                associated(historical, EuropeanOddsMatchAssociationProjection.Status.NO_MATCH));

        var currentFixture = new HeadToHeadOpeningOddsAnalyzer.Fixture(
                "current-fixture", "competition", LocalDate.of(2026, 1, 10),
                "home", "away", null, null, Map.of());
        var priorFixture = new HeadToHeadOpeningOddsAnalyzer.Fixture(
                "history-fixture", "competition", LocalDate.of(2025, 12, 10),
                "home", "away", 2, 0, Map.of());

        HeadToHeadOpeningOddsAnalyzer.Evaluation result =
                serviceWithEvidence(currentFixture, priorFixture).analyzeHeadToHead(currentFixture, List.of(priorFixture));

        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.INSUFFICIENT_BOOKMAKER_ODDS, result.status());
    }

    @Test
    void headToHeadRejectsConflictingOutcomesInsideOneOpeningSnapshot() throws Exception {
        EuropeanOddsTimestampParser timestamps = new EuropeanOddsTimestampParser(Set.of("UTC"));
        List<EuropeanOddsQuoteQueryService.Observation> current = new ArrayList<>();
        List<EuropeanOddsQuoteQueryService.Observation> historical = new ArrayList<>();
        List<String> books = List.of("book-a", "book-b", "book-c");
        String[] outcomes = {"1", "X", "2"};
        BigDecimal[] odds = {new BigDecimal("2.0"), new BigDecimal("3.2"), new BigDecimal("4.0")};
        Instant currentAt = Instant.parse("2026-01-10T10:00:00Z");
        Instant historicalAt = Instant.parse("2025-12-10T10:00:00Z");
        for (String book : books) {
            EuropeanBookmakerIdentity identity = identity(book);
            current.add(new EuropeanOddsQuoteQueryService.Observation("batch-current",
                    quote(timestamps, identity, book + "-current-1-a", "1",
                            new BigDecimal("2.0"), EuropeanOddsQuoteType.OPENING, currentAt)));
            current.add(new EuropeanOddsQuoteQueryService.Observation("batch-current",
                    quote(timestamps, identity, book + "-current-1-b", "1",
                            new BigDecimal("2.2"), EuropeanOddsQuoteType.OPENING, currentAt)));
            current.add(new EuropeanOddsQuoteQueryService.Observation("batch-current",
                    quote(timestamps, identity, book + "-current-X", "X",
                            odds[1], EuropeanOddsQuoteType.OPENING, currentAt)));
            current.add(new EuropeanOddsQuoteQueryService.Observation("batch-current",
                    quote(timestamps, identity, book + "-current-2", "2",
                            odds[2], EuropeanOddsQuoteType.OPENING, currentAt)));
            for (int i = 0; i < outcomes.length; i++) {
                historical.add(new EuropeanOddsQuoteQueryService.Observation("batch-history",
                        quote(timestamps, identity, book + "-history-" + outcomes[i], outcomes[i],
                                odds[i], EuropeanOddsQuoteType.OPENING, historicalAt)));
            }
        }
        when(queryService.queryWithAssociations(any(), anyList())).thenReturn(
                associated(current, EuropeanOddsMatchAssociationProjection.Status.NO_MATCH),
                associated(historical, EuropeanOddsMatchAssociationProjection.Status.NO_MATCH));

        var currentFixture = new HeadToHeadOpeningOddsAnalyzer.Fixture(
                "current-fixture", "competition", LocalDate.of(2026, 1, 10),
                "home", "away", null, null, Map.of());
        var priorFixture = new HeadToHeadOpeningOddsAnalyzer.Fixture(
                "history-fixture", "competition", LocalDate.of(2025, 12, 10),
                "home", "away", 2, 0, Map.of());

        HeadToHeadOpeningOddsAnalyzer.Evaluation result =
                serviceWithEvidence(currentFixture, priorFixture).analyzeHeadToHead(currentFixture, List.of(priorFixture));

        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.INSUFFICIENT_BOOKMAKER_ODDS, result.status());
    }

    @Test
    void headToHeadAcceptsEquivalentCompleteOpeningSnapshotsForOneBookmaker() throws Exception {
        EuropeanOddsTimestampParser timestamps = new EuropeanOddsTimestampParser(Set.of("UTC"));
        List<EuropeanOddsQuoteQueryService.Observation> current = new ArrayList<>();
        List<EuropeanOddsQuoteQueryService.Observation> historical = new ArrayList<>();
        List<String> books = List.of("book-a", "book-b", "book-c");
        String[] outcomes = {"1", "X", "2"};
        BigDecimal[] odds = {new BigDecimal("2.0"), new BigDecimal("3.2"), new BigDecimal("4.0")};
        Instant currentAt = Instant.parse("2026-01-10T10:00:00Z");
        Instant equivalentCurrentAt = currentAt.plusSeconds(60);
        Instant historicalAt = Instant.parse("2025-12-10T10:00:00Z");
        for (String book : books) {
            EuropeanBookmakerIdentity identity = identity(book);
            for (int i = 0; i < outcomes.length; i++) {
                current.add(new EuropeanOddsQuoteQueryService.Observation("batch-current-a",
                        quote(timestamps, identity, book + "-current-a-" + outcomes[i], outcomes[i],
                                odds[i], EuropeanOddsQuoteType.OPENING, currentAt)));
                current.add(new EuropeanOddsQuoteQueryService.Observation("batch-current-b",
                        quote(timestamps, identity, book + "-current-b-" + outcomes[i], outcomes[i],
                                new BigDecimal(odds[i].toPlainString() + (i == 0 ? "0" : "")),
                                EuropeanOddsQuoteType.OPENING, equivalentCurrentAt)));
                historical.add(new EuropeanOddsQuoteQueryService.Observation("batch-history",
                        quote(timestamps, identity, book + "-history-" + outcomes[i], outcomes[i],
                                odds[i], EuropeanOddsQuoteType.OPENING, historicalAt)));
            }
        }
        when(queryService.queryWithAssociations(any(), anyList())).thenReturn(
                associated(current, EuropeanOddsMatchAssociationProjection.Status.NO_MATCH),
                associated(historical, EuropeanOddsMatchAssociationProjection.Status.NO_MATCH));

        var currentFixture = new HeadToHeadOpeningOddsAnalyzer.Fixture(
                "current-fixture", "competition", LocalDate.of(2026, 1, 10),
                "home", "away", null, null, Map.of());
        var priorFixture = new HeadToHeadOpeningOddsAnalyzer.Fixture(
                "history-fixture", "competition", LocalDate.of(2025, 12, 10),
                "home", "away", 2, 0, Map.of());

        HeadToHeadOpeningOddsAnalyzer.Evaluation result =
                serviceWithEvidence(currentFixture, priorFixture).analyzeHeadToHead(currentFixture, List.of(priorFixture));

        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.QUALIFIED, result.status());
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Direction.HOME, result.direction());
    }

    @Test
    void headToHeadRejectsNoMatchRowsWithMissingSourceTeamEvidence() throws Exception {
        EuropeanOddsTimestampParser timestamps = new EuropeanOddsTimestampParser(Set.of("UTC"));
        List<EuropeanOddsQuoteQueryService.Observation> current = new ArrayList<>();
        List<EuropeanOddsQuoteQueryService.Observation> historical = new ArrayList<>();
        List<String> books = List.of("book-a", "book-b", "book-c");
        String[] outcomes = {"1", "X", "2"};
        BigDecimal[] odds = {new BigDecimal("2.0"), new BigDecimal("3.2"), new BigDecimal("4.0")};
        Instant currentAt = Instant.parse("2026-01-10T10:00:00Z");
        Instant historicalAt = Instant.parse("2025-12-10T10:00:00Z");
        for (String book : books) {
            EuropeanBookmakerIdentity identity = identity(book);
            for (int i = 0; i < outcomes.length; i++) {
                current.add(new EuropeanOddsQuoteQueryService.Observation("batch-current",
                        quote(timestamps, identity, book + "-current-" + outcomes[i], outcomes[i],
                                odds[i], EuropeanOddsQuoteType.OPENING, currentAt)));
                historical.add(new EuropeanOddsQuoteQueryService.Observation("batch-history",
                        quote(timestamps, identity, book + "-history-" + outcomes[i], outcomes[i],
                                odds[i], EuropeanOddsQuoteType.OPENING, historicalAt)));
            }
        }
        when(queryService.queryWithAssociations(any(), anyList())).thenReturn(
                associated(current, EuropeanOddsMatchAssociationProjection.Status.NO_MATCH,
                        "SOURCE_TEAM_NAME_MISSING"),
                associated(historical, EuropeanOddsMatchAssociationProjection.Status.NO_MATCH));

        var currentFixture = new HeadToHeadOpeningOddsAnalyzer.Fixture(
                "current-fixture", "competition", LocalDate.of(2026, 1, 10),
                "home", "away", null, null, Map.of());
        var priorFixture = new HeadToHeadOpeningOddsAnalyzer.Fixture(
                "history-fixture", "competition", LocalDate.of(2025, 12, 10),
                "home", "away", 2, 0, Map.of());

        HeadToHeadOpeningOddsAnalyzer.Evaluation result =
                serviceWithEvidence(currentFixture, priorFixture).analyzeHeadToHead(currentFixture, List.of(priorFixture));

        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.INSUFFICIENT_BOOKMAKER_ODDS, result.status());
    }

    @Test
    void movementRequiresExplicitThreeOrFourCoreBookmakers() {
        assertThrows(IllegalArgumentException.class,
                () -> service.analyzeMovement("app-match-1", List.of("book-a", "book-b")));
    }

    @Test
    void headToHeadFailsClosedBeforeArchiveLookupWhenServerEvidenceIsUnavailable() throws Exception {
        var current = new HeadToHeadOpeningOddsAnalyzer.Fixture(
                "current-fixture", "competition", LocalDate.of(2026, 12, 23),
                "home", "away", null, null, Map.of());
        var callerHistory = new HeadToHeadOpeningOddsAnalyzer.Fixture(
                "history-fixture", "competition", LocalDate.of(2026, 10, 1),
                "home", "away", 8, 0, Map.of());

        HeadToHeadOpeningOddsAnalyzer.Evaluation result =
                service.analyzeHeadToHead(current, List.of(callerHistory));

        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.INSUFFICIENT_HISTORICAL_DATA, result.status());
        assertEquals("H2H_IDENTITY_REGISTRY_FIXTURE_BINDING_MISSING", result.reason());
        org.mockito.Mockito.verifyNoInteractions(queryService);
    }

    @Test
    void identityRegistryRejectsBeforeHistoryEvidenceStoreAndArchiveLookup() throws Exception {
        var current = new HeadToHeadOpeningOddsAnalyzer.Fixture(
                "current-fixture", "competition", LocalDate.of(2026, 12, 23),
                "home", "away", null, null, Map.of());
        var callerHistory = new HeadToHeadOpeningOddsAnalyzer.Fixture(
                "history-fixture", "competition", LocalDate.of(2026, 10, 1),
                "home", "away", 8, 0, Map.of());
        var evidenceStore = mock(VerifiedH2HHistoryEvidence.EvidenceStore.class);
        var isolatedService = new OddsHarvesterAnalysisService(
                queryService, dataRepository,
                TrustedH2HTestAccess.identityRegistry(List.of(), List.of(), List.of()), evidenceStore);

        var result = isolatedService.analyzeHeadToHead(current, List.of(callerHistory));

        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.INSUFFICIENT_HISTORICAL_DATA, result.status());
        assertEquals("H2H_IDENTITY_REGISTRY_FIXTURE_BINDING_MISSING", result.reason());
        org.mockito.Mockito.verifyNoInteractions(evidenceStore, queryService);
    }

    @Test
    void verifiedIdentityMustPassBeforeMissingHistoryEvidenceIsReported() throws Exception {
        var current = new HeadToHeadOpeningOddsAnalyzer.Fixture(
                "current-fixture", "competition", LocalDate.of(2026, 12, 23),
                "home", "away", null, null, Map.of());
        var callerHistory = new HeadToHeadOpeningOddsAnalyzer.Fixture(
                "history-fixture", "competition", LocalDate.of(2026, 10, 1),
                "home", "away", 8, 0, Map.of());
        var isolatedService = new OddsHarvesterAnalysisService(
                queryService, dataRepository, identityRegistryFor(current, callerHistory),
                new FailClosedH2HHistoryEvidenceStore());

        var result = isolatedService.analyzeHeadToHead(current, List.of(callerHistory));

        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.INSUFFICIENT_HISTORICAL_DATA, result.status());
        assertEquals("H2H_WINDOW_MANIFEST_MISSING", result.reason());
        org.mockito.Mockito.verifyNoInteractions(queryService);
    }

    @Test
    void headToHeadDelegatesOnlyCallerSuppliedVerifiedIdentityEvidence() throws Exception {
        HeadToHeadOpeningOddsAnalyzer.Evaluation result =
                service.analyzeHeadToHead(null, null);
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.INSUFFICIENT_HISTORICAL_DATA, result.status());
    }


    private static List<EuropeanOddsMatchAssociationProjection.AssociatedObservation> associated(
            List<EuropeanOddsQuoteQueryService.Observation> observations,
            EuropeanOddsMatchAssociationProjection.Status status) {
        String reason = status == EuropeanOddsMatchAssociationProjection.Status.NO_MATCH
                ? "NO_EXACT_DATE_AND_HOME_AWAY_TEAM_MATCH" : "TEST_SOURCE_EVENT_CLASSIFICATION";
        return associated(observations, status, reason);
    }

    private static List<EuropeanOddsMatchAssociationProjection.AssociatedObservation> associated(
            List<EuropeanOddsQuoteQueryService.Observation> observations,
            EuropeanOddsMatchAssociationProjection.Status status,
            String reason) {
        return observations.stream().map(observation ->
                new EuropeanOddsMatchAssociationProjection.AssociatedObservation(
                        observation, status, "", List.of(), reason)).toList();
    }

    private static List<EuropeanOddsQuoteQueryService.Observation> observations(
            List<EuropeanOddsMatchAssociationProjection.AssociatedObservation> rows) {
        return rows.stream()
                .filter(row -> row.status() == EuropeanOddsMatchAssociationProjection.Status.MATCHED)
                .map(EuropeanOddsMatchAssociationProjection.AssociatedObservation::observation)
                .toList();
    }

    private static EuropeanBookmakerIdentity identity(String id) {
        return new EuropeanBookmakerIdentity(id, id, id, "provider", "test-v1");
    }

    private static EuropeanOddsMatchAssociationProjection.AssociatedObservation matched(
            EuropeanOddsQuoteRecord quote) {
        return matched("batch-1", quote);
    }

    private static EuropeanOddsMatchAssociationProjection.AssociatedObservation matched(
            String batchId, EuropeanOddsQuoteRecord quote) {
        var observation = new EuropeanOddsQuoteQueryService.Observation(batchId, quote);
        return new EuropeanOddsMatchAssociationProjection.AssociatedObservation(
                observation, EuropeanOddsMatchAssociationProjection.Status.MATCHED,
                "app-match-1", List.of("app-match-1"), "EXACT_FIXTURE_MATCH");
    }

    private static EuropeanOddsQuoteRecord unresolvedOpeningQuote(
            EuropeanBookmakerIdentity identity, String id, String outcome, BigDecimal odds, String rawTime) {
        return new EuropeanOddsQuoteRecord(
                id, "app-match-1", "source-match-1", identity, "1x2_market",
                OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "", outcome, EuropeanOddsQuoteType.OPENING,
                odds, EuropeanOddsSourceTimestamp.unresolved(rawTime, ""), Instant.parse("2026-01-01T13:00:00Z"),
                "test-fixture", "{}");
    }

    private static EuropeanOddsQuoteRecord quote(
            EuropeanOddsTimestampParser parser, EuropeanBookmakerIdentity identity, String id,
            String outcome, BigDecimal odds, EuropeanOddsQuoteType type, Instant at) {
        String rawTime = at.toString();
        var sourceTime = parser.parse(rawTime, "UTC");
        return new EuropeanOddsQuoteRecord(
                id, "app-match-1", "source-match-1", identity, "1x2_market",
                OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "", outcome, type,
                odds, sourceTime, at.plusSeconds(7200), "test-fixture", "{}");
    }

    private OddsHarvesterAnalysisService serviceWithEvidence(
            HeadToHeadOpeningOddsAnalyzer.Fixture current,
            HeadToHeadOpeningOddsAnalyzer.Fixture prior) {
        String hash = "a".repeat(64);
        var resultEvidence = new VerifiedH2HHistoryEvidence.FixtureResultEvidence(
                prior.fixtureId(), prior.competitionId(), prior.date(), prior.homeTeamId(), prior.awayTeamId(),
                prior.homeScore(), prior.awayScore(), "trusted-test-feed", "record-" + prior.fixtureId(),
                hash, VerifiedH2HHistoryEvidence.VerificationStatus.VERIFIED,
                "test-curator", Instant.parse("2026-12-01T00:00:00Z"));
        var manifest = new VerifiedH2HHistoryEvidence.WindowManifest(
                current.fixtureId(), current.competitionId(), current.homeTeamId(), current.awayTeamId(),
                current.date().minusMonths(24), current.date(),
                List.of(prior.fixtureId()), List.of(prior.fixtureId()), hash,
                VerifiedH2HHistoryEvidence.VerificationStatus.VERIFIED,
                "test-window-auditor", Instant.parse("2026-12-01T00:00:00Z"),
                new VerifiedH2HHistoryEvidence.WindowEnumerationProvenance(
                        "trusted-test-feed", "test-source-v1", "test-enumerator-v1",
                        "competition=" + current.competitionId() + "\n"
                                + "home=" + current.homeTeamId() + "\n"
                                + "away=" + current.awayTeamId() + "\nfromInclusive="
                                + current.date().minusMonths(24) + "\ntoExclusive=" + current.date(),
                        1, 1, true, hash,
                        Instant.parse("2026-12-01T00:00:00Z"),
                        Instant.parse("2026-12-01T00:01:00Z")));
        VerifiedH2HHistoryEvidence.EvidenceStore store = new VerifiedH2HHistoryEvidence.EvidenceStore() {
            @Override public java.util.Optional<VerifiedH2HHistoryEvidence.WindowManifest> findWindowManifest(
                    String fixtureId, String competitionId, String homeTeamId, String awayTeamId,
                    LocalDate from, LocalDate to) {
                return java.util.Optional.of(manifest);
            }
            @Override public java.util.Optional<VerifiedH2HHistoryEvidence.FixtureResultEvidence> findFixtureResult(
                    String fixtureId) {
                return prior.fixtureId().equals(fixtureId)
                        ? java.util.Optional.of(resultEvidence) : java.util.Optional.empty();
            }
        };
        return new OddsHarvesterAnalysisService(
                queryService, dataRepository, identityRegistryFor(current, prior), store);
    }

    private static VerifiedH2HIdentityRegistry identityRegistryFor(
            HeadToHeadOpeningOddsAnalyzer.Fixture current,
            HeadToHeadOpeningOddsAnalyzer.Fixture prior) {
        List<HeadToHeadOpeningOddsAnalyzer.Fixture> fixtures = List.of(current, prior);
        java.util.Map<String, String> providerTeamIds = new java.util.LinkedHashMap<>();
        List<VerifiedH2HIdentityRegistry.TeamMapping> teams = new ArrayList<>();
        List<VerifiedH2HIdentityRegistry.FixtureBinding> bindings = new ArrayList<>();
        Instant capturedAt = Instant.parse("2025-12-01T00:00:00Z");
        Instant verifiedAt = Instant.parse("2025-12-02T00:00:00Z");
        LocalDate validFrom = LocalDate.of(1900, 1, 1);
        for (var fixture : fixtures) {
            for (String canonicalTeamId : List.of(fixture.homeTeamId(), fixture.awayTeamId())) {
                String providerTeamId = providerTeamIds.computeIfAbsent(
                        canonicalTeamId, id -> "provider-" + id);
                if (teams.stream().noneMatch(mapping -> mapping.providerTeamId().equals(providerTeamId))) {
                    teams.add(new VerifiedH2HIdentityRegistry.TeamMapping(
                            "ESPN", providerTeamId, canonicalTeamId,
                            VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED,
                            "test-evidence:" + providerTeamId, capturedAt, verifiedAt,
                            "offline-test", validFrom, null));
                }
            }
            bindings.add(new VerifiedH2HIdentityRegistry.FixtureBinding(
                    fixture.fixtureId(), fixture.fixtureId(), "ESPN", "event-" + fixture.fixtureId(),
                    "provider-competition",
                    providerTeamIds.get(fixture.homeTeamId()), providerTeamIds.get(fixture.awayTeamId()),
                    fixture.date(), VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED,
                    "test-evidence:event-" + fixture.fixtureId(), capturedAt, verifiedAt, "offline-test"));
        }
        List<VerifiedH2HIdentityRegistry.CompetitionMapping> competitions = List.of(
                new VerifiedH2HIdentityRegistry.CompetitionMapping(
                        "ESPN", "provider-competition", current.competitionId(),
                        VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED,
                        "test-evidence:competition", capturedAt, verifiedAt, "offline-test",
                        validFrom, null));
        return TrustedH2HTestAccess.identityRegistry(teams, competitions, bindings);
    }
}
