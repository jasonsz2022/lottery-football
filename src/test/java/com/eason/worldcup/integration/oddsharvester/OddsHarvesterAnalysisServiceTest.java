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
    private final VerifiedH2HIdentityRegistry identityRegistry = testRegistry(
            VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED);
    private final OddsHarvesterAnalysisService service =
            new OddsHarvesterAnalysisService(queryService, dataRepository, identityRegistry);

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
                service.analyzeHeadToHead(currentFixture, List.of(priorFixture));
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
                service.analyzeHeadToHead(currentFixture, List.of(priorFixture));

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
                service.analyzeHeadToHead(currentFixture, List.of(priorFixture));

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
                service.analyzeHeadToHead(currentFixture, List.of(priorFixture));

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
                service.analyzeHeadToHead(currentFixture, List.of(priorFixture));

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
                service.analyzeHeadToHead(currentFixture, List.of(priorFixture));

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
                service.analyzeHeadToHead(currentFixture, List.of(priorFixture));

        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.INSUFFICIENT_BOOKMAKER_ODDS, result.status());
    }

    @Test
    void movementRequiresExplicitThreeOrFourCoreBookmakers() {
        assertThrows(IllegalArgumentException.class,
                () -> service.analyzeMovement("app-match-1", List.of("book-a", "book-b")));
    }

    @Test
    void headToHeadDelegatesOnlyCallerSuppliedVerifiedIdentityEvidence() throws Exception {
        HeadToHeadOpeningOddsAnalyzer.Evaluation result =
                service.analyzeHeadToHead(null, null);
        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.INSUFFICIENT_HISTORICAL_DATA, result.status());
    }

    @Test
    void headToHeadRejectsCallerForgedCanonicalTeamIdentityBeforeArchiveLookup() throws Exception {
        var forgedCurrent = new HeadToHeadOpeningOddsAnalyzer.Fixture(
                "current-fixture", "competition", LocalDate.of(2026, 1, 10),
                "caller-invented-team", "team:away", null, null, Map.of());
        var priorFixture = new HeadToHeadOpeningOddsAnalyzer.Fixture(
                "history-fixture", "competition", LocalDate.of(2025, 12, 10),
                "team:home", "team:away", 2, 0, Map.of());

        var result = service.analyzeHeadToHead(forgedCurrent, List.of(priorFixture));

        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.INSUFFICIENT_HISTORICAL_DATA, result.status());
        assertEquals("H2H_CANONICAL_HOME_AWAY_IDENTITY_MISMATCH", result.reason());
        org.mockito.Mockito.verifyNoInteractions(queryService);
    }

    @Test
    void headToHeadRejectsPendingTeamMappingBeforeArchiveLookup() throws Exception {
        var pendingRegistry = testRegistry(VerifiedH2HIdentityRegistry.VerificationStatus.PENDING);
        var pendingService = new OddsHarvesterAnalysisService(queryService, dataRepository, pendingRegistry);
        var currentFixture = new HeadToHeadOpeningOddsAnalyzer.Fixture(
                "current-fixture", "competition", LocalDate.of(2026, 1, 10),
                "team:home", "team:away", null, null, Map.of());

        var result = pendingService.analyzeHeadToHead(currentFixture, List.of());

        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.INSUFFICIENT_HISTORICAL_DATA, result.status());
        assertEquals("H2H_IDENTITY_REGISTRY_HOME_TEAM_NOT_VERIFIED", result.reason());
        org.mockito.Mockito.verifyNoInteractions(queryService);
    }

    @Test
    void headToHeadRejectsMissingServerRegistryBindingBeforeArchiveLookup() throws Exception {
        var emptyRegistryService = new OddsHarvesterAnalysisService(
                queryService, dataRepository,
                new VerifiedH2HIdentityRegistry(List.of(), List.of(), List.of()));
        var currentFixture = new HeadToHeadOpeningOddsAnalyzer.Fixture(
                "unregistered-source-fixture", "competition", LocalDate.of(2026, 1, 10),
                "team:home", "team:away", null, null, Map.of());

        var result = emptyRegistryService.analyzeHeadToHead(currentFixture, List.of());

        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.INSUFFICIENT_HISTORICAL_DATA, result.status());
        assertEquals("H2H_IDENTITY_REGISTRY_FIXTURE_BINDING_MISSING", result.reason());
        org.mockito.Mockito.verifyNoInteractions(queryService);
    }

    @Test
    void headToHeadRejectsDuplicateActiveTeamMappingsAsAmbiguous() throws Exception {
        var valid = testRegistry(VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED);
        var duplicateHome = new VerifiedH2HIdentityRegistry.TeamMapping(
                "ESPN", "espn-home", "team:home",
                VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED,
                "evidence:team-home-duplicate", Instant.parse("2026-01-01T00:00:00Z"),
                Instant.parse("2026-01-02T00:00:00Z"), "offline-review",
                LocalDate.of(2000, 1, 1), null);
        var ambiguousRegistry = new VerifiedH2HIdentityRegistry(
                List.of(
                        new VerifiedH2HIdentityRegistry.TeamMapping(
                                "ESPN", "espn-home", "team:home",
                                VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED,
                                "evidence:team-home", Instant.parse("2026-01-01T00:00:00Z"),
                                Instant.parse("2026-01-02T00:00:00Z"), "offline-review",
                                LocalDate.of(2000, 1, 1), null),
                        duplicateHome,
                        new VerifiedH2HIdentityRegistry.TeamMapping(
                                "ESPN", "espn-away", "team:away",
                                VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED,
                                "evidence:team-away", Instant.parse("2026-01-01T00:00:00Z"),
                                Instant.parse("2026-01-02T00:00:00Z"), "offline-review",
                                LocalDate.of(2000, 1, 1), null)),
                List.of(new VerifiedH2HIdentityRegistry.CompetitionMapping(
                        "ESPN", "espn-competition", "competition",
                        VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED,
                        "evidence:competition", Instant.parse("2026-01-01T00:00:00Z"),
                        Instant.parse("2026-01-02T00:00:00Z"), "offline-review",
                        LocalDate.of(2000, 1, 1), null)),
                List.of(new VerifiedH2HIdentityRegistry.FixtureBinding(
                        "current-fixture", "ESPN", "espn-event-current", "espn-competition",
                        "espn-home", "espn-away", LocalDate.of(2026, 1, 10),
                        VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED,
                        "evidence:fixture-current", Instant.parse("2026-01-01T00:00:00Z"),
                        Instant.parse("2026-01-02T00:00:00Z"), "offline-review")));
        var ambiguousService = new OddsHarvesterAnalysisService(
                queryService, dataRepository, ambiguousRegistry);
        var currentFixture = new HeadToHeadOpeningOddsAnalyzer.Fixture(
                "current-fixture", "competition", LocalDate.of(2026, 1, 10),
                "team:home", "team:away", null, null, Map.of());

        var result = ambiguousService.analyzeHeadToHead(currentFixture, List.of());

        assertEquals(HeadToHeadOpeningOddsAnalyzer.Status.INSUFFICIENT_HISTORICAL_DATA, result.status());
        assertEquals("H2H_IDENTITY_REGISTRY_HOME_TEAM_MAPPING_MISSING_OR_AMBIGUOUS", result.reason());
        org.mockito.Mockito.verifyNoInteractions(queryService);
    }

    private static VerifiedH2HIdentityRegistry testRegistry(
            VerifiedH2HIdentityRegistry.VerificationStatus teamStatus) {
        Instant capturedAt = Instant.parse("2026-01-01T00:00:00Z");
        Instant verifiedAt = Instant.parse("2026-01-02T00:00:00Z");
        LocalDate validFrom = LocalDate.of(2000, 1, 1);
        var home = new VerifiedH2HIdentityRegistry.TeamMapping(
                "ESPN", "espn-home", "team:home", teamStatus,
                "evidence:team-home", capturedAt, verifiedAt, "offline-review", validFrom, null);
        var away = new VerifiedH2HIdentityRegistry.TeamMapping(
                "ESPN", "espn-away", "team:away",
                VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED,
                "evidence:team-away", capturedAt, verifiedAt, "offline-review", validFrom, null);
        var competition = new VerifiedH2HIdentityRegistry.CompetitionMapping(
                "ESPN", "espn-competition", "competition",
                VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED,
                "evidence:competition", capturedAt, verifiedAt, "offline-review", validFrom, null);
        var current = new VerifiedH2HIdentityRegistry.FixtureBinding(
                "current-fixture", "ESPN", "espn-event-current", "espn-competition",
                "espn-home", "espn-away", LocalDate.of(2026, 1, 10),
                VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED,
                "evidence:fixture-current", capturedAt, verifiedAt, "offline-review");
        var history = new VerifiedH2HIdentityRegistry.FixtureBinding(
                "history-fixture", "ESPN", "espn-event-history", "espn-competition",
                "espn-home", "espn-away", LocalDate.of(2025, 12, 10),
                VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED,
                "evidence:fixture-history", capturedAt, verifiedAt, "offline-review");
        return new VerifiedH2HIdentityRegistry(List.of(home, away), List.of(competition),
                List.of(current, history));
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
        String rawTime = at.toString().replace("Z", "");
        var sourceTime = parser.parse(rawTime, "UTC");
        return new EuropeanOddsQuoteRecord(
                id, "app-match-1", "source-match-1", identity, "1x2_market",
                OddsMarketType.ONE_X_TWO, OddsPeriod.FULL_TIME, "", outcome, type,
                odds, sourceTime, at.plusSeconds(7200), "test-fixture", "{}");
    }
}
