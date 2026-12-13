package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsSourceTimestamp;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import static org.junit.jupiter.api.Assertions.*;

class EuropeanOddsSourceTimestampTest {
    @Test void keepsTimezoneNaiveSourceTimestampUnresolved() {
        var value = EuropeanOddsSourceTimestamp.unresolved("2025-12-27T17:08:00", "");
        assertEquals("2025-12-27T17:08:00", value.rawValue());
        assertEquals("", value.sourceTimezone());
        assertNull(value.normalizedInstant());
        assertFalse(value.isUsableForChronologicalAnalysis());
    }

    @Test void normalizesOnlyWithExplicitTimezoneEvidence() {
        var value = EuropeanOddsSourceTimestamp.normalized(
                "2026-01-04T16:58:00Z", "UTC", Instant.parse("2026-01-04T16:58:00Z"));
        assertTrue(value.isUsableForChronologicalAnalysis());
        assertEquals(Instant.parse("2026-01-04T16:58:00Z"), value.normalizedInstant());
    }

    @Test void rejectsNormalizedInstantWithoutTimezoneEvidence() {
        assertThrows(IllegalArgumentException.class, () -> new EuropeanOddsSourceTimestamp(
                "2025-12-27T17:08:00", "", Instant.parse("2025-12-27T17:08:00Z"),
                EuropeanOddsSourceTimestamp.NormalizationStatus.NORMALIZED));
    }

    @Test void rejectsContradictoryNormalizationState() {
        assertThrows(IllegalArgumentException.class, () -> new EuropeanOddsSourceTimestamp(
                "2025-12-27T17:08:00", "Europe/Paris", Instant.parse("2025-12-27T16:08:00Z"),
                EuropeanOddsSourceTimestamp.NormalizationStatus.UNRESOLVED));
    }
}
