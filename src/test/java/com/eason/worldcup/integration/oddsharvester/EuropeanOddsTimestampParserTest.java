package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsTimestampParser;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class EuropeanOddsTimestampParserTest {
    private EuropeanOddsTimestampParser parser() { return new EuropeanOddsTimestampParser(Set.of("UTC", "Europe/Paris")); }
    @Test void parsesExplicitOffsetOnlyWhenItAgreesWithTrustedZone() {
        var value = parser().parse("2026-01-04T16:58:00Z", "UTC");
        assertEquals(Instant.parse("2026-01-04T16:58:00Z"), value.normalizedInstant());
        assertTrue(value.isUsableForChronologicalAnalysis());
    }
    @Test void rejectsOffsetAndZoneConflict() {
        assertThrows(IllegalArgumentException.class, () -> parser().parse("2026-01-04T16:58:00Z", "Europe/Paris"));
    }
    @Test void unresolvedWhenZoneIsNotAllowListed() {
        var value = parser().parse("2025-12-27T17:08:00", "Unknown/Zone");
        assertNull(value.normalizedInstant());
        assertFalse(value.isUsableForChronologicalAnalysis());
    }
    @Test void unresolvedWhenLocalTimeIsAmbiguousAtDstTransition() {
        var value = parser().parse("2026-10-25T02:30:00", "Europe/Paris");
        assertNull(value.normalizedInstant());
    }
}
