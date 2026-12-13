package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsSourceTimestamp;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsTimestampParser;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class EuropeanOddsSourceTimestampTest {
    @Test void keepsTimezoneNaiveSourceTimestampUnresolved() {
        var value = EuropeanOddsSourceTimestamp.unresolved("2025-12-27T17:08:00", "");
        assertEquals("2025-12-27T17:08:00", value.rawValue());
        assertEquals("", value.sourceTimezone());
        assertNull(value.normalizedInstant());
        assertFalse(value.isUsableForChronologicalAnalysis());
    }

    @Test void normalizesOnlyWithTrustedTimezoneParser() {
        var parser = new EuropeanOddsTimestampParser(Set.of("UTC"));
        var value = parser.parse("2026-01-04T16:58:00Z", "UTC");
        assertTrue(value.isUsableForChronologicalAnalysis());
        assertEquals(Instant.parse("2026-01-04T16:58:00Z"), value.normalizedInstant());
    }

    @Test void untrustedZoneCannotProduceNormalizedInstant() {
        var parser = new EuropeanOddsTimestampParser(Set.of("UTC"));
        var value = parser.parse("2025-12-27T17:08:00", "Europe/Paris");
        assertNull(value.normalizedInstant());
        assertFalse(value.isUsableForChronologicalAnalysis());
    }

    @Test void rejectsContradictoryNormalizationState() {
        assertThrows(IllegalArgumentException.class, () -> new EuropeanOddsSourceTimestamp(
                "2025-12-27T17:08:00", "Europe/Paris", Instant.parse("2025-12-27T16:08:00Z"),
                EuropeanOddsSourceTimestamp.NormalizationStatus.UNRESOLVED));
    }
}
