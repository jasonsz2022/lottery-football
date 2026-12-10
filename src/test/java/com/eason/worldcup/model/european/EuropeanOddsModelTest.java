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
    void collectionStatusPreservesMissingAndSuspendedNodesWithoutFabricatingOdds() {
        EuropeanOddsCollectionStatus suspended = new EuropeanOddsCollectionStatus(
                "match-1", "book-1", "market-1",
                Instant.parse("2026-12-10T10:05:00Z"), null, 60_000,
                EuropeanOddsCollectionStatus.State.SUSPENDED, "market suspended");

        assertEquals(EuropeanOddsCollectionStatus.State.SUSPENDED, suspended.state());
        assertNull(suspended.collectedAt());
    }

    @Test
    void europeanMatchRejectsSameHomeAndAwayTeam() {
        assertThrows(IllegalArgumentException.class, () -> new EuropeanMatch(
                "match-1", "League", "team-1", "team-1", Instant.now(), "scheduled"));
    }
}
