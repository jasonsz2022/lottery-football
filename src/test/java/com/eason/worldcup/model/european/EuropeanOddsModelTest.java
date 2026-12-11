package com.eason.worldcup.model.european;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class EuropeanOddsModelTest {

    @Test
    void snapshotKeepsOriginalDecimalPrecisionAndSourceReferences() {
        EuropeanOddsSnapshot snapshot = new EuropeanOddsSnapshot(
                "snap-1", "match-1", "book-1", "market-1",
                Instant.parse("2026-12-10T10:00:00Z"),
                new BigDecimal("2.0317"), new BigDecimal("3.2451"), new BigDecimal("3.8019"),
                "source-event-9", "raw/2026-12-10/book-1/match-1.json");

        assertEquals(new BigDecimal("2.0317"), snapshot.homeOdds());
        assertEquals("source-event-9", snapshot.sourceEventId());
        assertEquals("raw/2026-12-10/book-1/match-1.json", snapshot.rawPayloadReference());
    }

    @Test
    void snapshotRejectsInvalidDecimalOdds() {
        assertThrows(IllegalArgumentException.class, () -> new EuropeanOddsSnapshot(
                "snap-1", "match-1", "book-1", "market-1", Instant.now(),
                new BigDecimal("0"), new BigDecimal("3.2"), new BigDecimal("4.1"),
                null, null));
    }

    @Test
    void collectionStatusDistinguishesNoSourceDataFromCollectionFailure() {
        Instant planned = Instant.parse("2026-12-10T10:05:00Z");
        EuropeanOddsCollectionStatus noSourceData = new EuropeanOddsCollectionStatus(
                "match-1", "book-1", "market-1", planned, null, 60_000,
                EuropeanOddsCollectionStatus.State.NO_SOURCE_DATA, "source_does_not_publish_history");
        EuropeanOddsCollectionStatus failed = new EuropeanOddsCollectionStatus(
                "match-1", "book-1", "market-1", planned, null, 60_000,
                EuropeanOddsCollectionStatus.State.FAILED, "request_timeout");

        assertNotEquals(noSourceData.state(), failed.state());
        assertNull(noSourceData.collectedAt());
        assertNull(failed.collectedAt());
        assertEquals("source_does_not_publish_history", noSourceData.detail());
        assertEquals("request_timeout", failed.detail());
    }

    @Test
    void collectionStatusRequiresReasonForMissingFailedMissedAndSuspendedStates() {
        Instant planned = Instant.parse("2026-12-10T10:05:00Z");
        for (EuropeanOddsCollectionStatus.State state : new EuropeanOddsCollectionStatus.State[]{
                EuropeanOddsCollectionStatus.State.NO_SOURCE_DATA,
                EuropeanOddsCollectionStatus.State.FAILED,
                EuropeanOddsCollectionStatus.State.MISSED,
                EuropeanOddsCollectionStatus.State.SUSPENDED}) {
            assertThrows(IllegalArgumentException.class, () -> new EuropeanOddsCollectionStatus(
                    "match-1", "book-1", "market-1", planned, null, 60_000, state, null));
        }
    }

    @Test
    void resumedStateIsAnExplicitEventAndDoesNotRewriteEarlierSuspension() {
        Instant planned = Instant.parse("2026-12-10T10:05:00Z");
        EuropeanOddsCollectionStatus suspended = new EuropeanOddsCollectionStatus(
                "match-1", "book-1", "market-1", planned, null, 60_000,
                EuropeanOddsCollectionStatus.State.SUSPENDED, "market_suspended");
        EuropeanOddsCollectionStatus resumed = new EuropeanOddsCollectionStatus(
                "match-1", "book-1", "market-1", planned.plusSeconds(60), planned.plusSeconds(61), 60_000,
                EuropeanOddsCollectionStatus.State.RESUMED, "market_resumed");

        assertEquals(EuropeanOddsCollectionStatus.State.SUSPENDED, suspended.state());
        assertEquals(EuropeanOddsCollectionStatus.State.RESUMED, resumed.state());
        assertNull(suspended.collectedAt());
        assertEquals(planned.plusSeconds(61), resumed.collectedAt());
    }

    @Test
    void collectedAndResumedStatesRequireAnActualCaptureTimestamp() {
        Instant planned = Instant.parse("2026-12-10T10:05:00Z");
        for (EuropeanOddsCollectionStatus.State state : new EuropeanOddsCollectionStatus.State[]{
                EuropeanOddsCollectionStatus.State.COLLECTED,
                EuropeanOddsCollectionStatus.State.RESUMED}) {
            assertThrows(IllegalArgumentException.class, () -> new EuropeanOddsCollectionStatus(
                    "match-1", "book-1", "market-1", planned, null, 60_000, state, null));
        }
    }

    @Test
    void europeanMatchRejectsSameHomeAndAwayTeam() {
        assertThrows(IllegalArgumentException.class, () -> new EuropeanMatch(
                "match-1", "League", "team-1", "team-1", Instant.now(), "scheduled"));
    }
}
