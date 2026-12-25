package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsBatchTimezoneProvenance;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsSourceTimestamp;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsTimestampParser;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import static org.junit.jupiter.api.Assertions.*;

class EuropeanOddsSourceTimestampTest {
    private EuropeanOddsBatchTimezoneProvenance provenance() {
        return new EuropeanOddsBatchTimezoneProvenance(
                EuropeanOddsBatchTimezoneProvenance.Command.HISTORIC,
                EuropeanOddsBatchTimezoneProvenance.TimezoneSource.ENVIRONMENT_VARIABLE,
                "UTC", "historic-run-1", "evidence/historic-run-1.json", "b".repeat(64),
                "reviewer", Instant.parse("2026-12-23T00:00:00Z"));
    }

    @Test void keepsTimezoneNaiveSourceTimestampUnresolvedWithoutProvenance() {
        var value = EuropeanOddsSourceTimestamp.unresolved("2025-12-27T17:08:00", "");
        assertEquals("2025-12-27T17:08:00", value.rawValue());
        assertEquals("", value.sourceTimezone());
        assertNull(value.normalizedInstant());
        assertFalse(value.isUsableForChronologicalAnalysis());
    }

    @Test void normalizesOnlyWithReviewedHistoricTimezoneProvenance() {
        var parser = new EuropeanOddsTimestampParser(java.util.Set.of("UTC"));
        var value = parser.parse("2026-01-04T16:58:00", provenance());
        assertTrue(value.isUsableForChronologicalAnalysis());
        assertEquals(Instant.parse("2026-01-04T16:58:00Z"), value.normalizedInstant());
    }

    @Test void untrustedZoneCannotProduceNormalizedInstant() {
        var parser = new EuropeanOddsTimestampParser(java.util.Set.of("UTC"));
        var value = parser.parse("2025-12-27T17:08:00", new EuropeanOddsBatchTimezoneProvenance(
                EuropeanOddsBatchTimezoneProvenance.Command.HISTORIC,
                EuropeanOddsBatchTimezoneProvenance.TimezoneSource.CLI_ARGUMENT,
                "Europe/Paris", "historic-run-2", "evidence/historic-run-2.json", "c".repeat(64),
                "reviewer", Instant.parse("2026-12-23T00:00:00Z")));
        assertNull(value.normalizedInstant());
        assertFalse(value.isUsableForChronologicalAnalysis());
    }

    @Test void rejectsBlankRawTimestamp() {
        assertThrows(IllegalArgumentException.class, () -> EuropeanOddsSourceTimestamp.unresolved(" ", "UTC"));
    }
}
