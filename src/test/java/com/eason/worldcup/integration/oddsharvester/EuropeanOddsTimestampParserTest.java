package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsBatchTimezoneProvenance;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsTimestampParser;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.Set;
import com.fasterxml.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;

class EuropeanOddsTimestampParserTest {
    private EuropeanOddsTimestampParser parser() { return new EuropeanOddsTimestampParser(Set.of("UTC", "Europe/Paris")); }
    private EuropeanOddsBatchTimezoneProvenance provenance(String zone) {
        return new EuropeanOddsBatchTimezoneProvenance(
                EuropeanOddsBatchTimezoneProvenance.Command.HISTORIC,
                EuropeanOddsBatchTimezoneProvenance.TimezoneSource.CLI_ARGUMENT,
                zone, "historic-run-1", "evidence/historic-run-1.json", "a".repeat(64),
                "reviewer", Instant.parse("2026-12-23T00:00:00Z"));
    }
    @Test void rejectsFixedOffsetIdsInTrustedTimezoneAllowList() {
        assertThrows(IllegalArgumentException.class,
                () -> new EuropeanOddsTimestampParser(Set.of("+01:00")));
        assertThrows(IllegalArgumentException.class,
                () -> new EuropeanOddsTimestampParser(Set.of("GMT+01:00")));
    }
    @Test void parsesExplicitOffsetWithReviewedHistoricProvenance() {
        var value = parser().parse("2026-01-04T16:58:00Z", provenance("UTC"));
        assertEquals(Instant.parse("2026-01-04T16:58:00Z"), value.normalizedInstant());
        assertTrue(value.isUsableForChronologicalAnalysis());
    }
    @Test void parsesExplicitOffsetWithoutBatchProvenanceBecauseOffsetIsSelfDescribing() {
        var value = parser().parse("2026-01-04T16:58:00Z", (String) null);
        assertEquals(Instant.parse("2026-01-04T16:58:00Z"), value.normalizedInstant());
        assertTrue(value.isUsableForChronologicalAnalysis());
    }
    @Test void legacyNonAllowListedTimezoneCannotInvalidateExplicitOffset() {
        var value = parser().parse("2026-01-04T16:58:00+01:00", "America/New_York");
        assertEquals(Instant.parse("2026-01-04T15:58:00Z"), value.normalizedInstant());
        assertTrue(value.isUsableForChronologicalAnalysis());
    }
    @Test void legacyTimezoneStringCannotNormalizeNaiveHistoricalTime() {
        var value = parser().parse("2026-01-04T16:58:00", "UTC");
        assertNull(value.normalizedInstant());
        assertFalse(value.isUsableForChronologicalAnalysis());
    }
    @Test void rejectsOffsetAndZoneConflict() {
        assertThrows(IllegalArgumentException.class,
                () -> parser().parse("2026-01-04T16:58:00Z", provenance("Europe/Paris")));
    }
    @Test void jsonReadBackRejectsForgedNormalizedInstant() {
        String forged = """
                {"rawValue":"2026-01-04T16:58:00","sourceTimezone":"UTC",
                 "normalizedInstant":"2026-01-04T18:58:00Z","normalizationStatus":"NORMALIZED"}
                """;
        assertThrows(Exception.class, () -> new ObjectMapper().findAndRegisterModules()
                .readValue(forged, com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsSourceTimestamp.class));
    }
    @Test void jsonReadBackPreservesConsistentNormalizedEvidence() throws Exception {
        var original = parser().parse("2026-01-04T16:58:00Z", provenance("UTC"));
        var mapper = new ObjectMapper().findAndRegisterModules();
        var restored = mapper.readValue(mapper.writeValueAsBytes(original),
                com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsSourceTimestamp.class);
        assertEquals(original, restored);
    }
    @Test void provenanceIsNotNeededForAnExplicitOffsetButIsNeededForNaiveTime() {
        var value = parser().parse("2025-12-27T17:08:00+01:00", (EuropeanOddsBatchTimezoneProvenance) null);
        assertEquals(Instant.parse("2025-12-27T16:08:00Z"), value.normalizedInstant());
        assertTrue(value.isUsableForChronologicalAnalysis());
    }
    @Test void timezoneStringAloneNeverNormalizes() {
        var value = parser().parse("2025-12-27T17:08:00", "UTC");
        assertNull(value.normalizedInstant());
        assertFalse(value.isUsableForChronologicalAnalysis());
    }
    @Test void unresolvedWhenTimezoneIsNotAllowListed() {
        var value = parser().parse("2025-12-27T17:08:00", provenance("America/New_York"));
        assertNull(value.normalizedInstant());
        assertFalse(value.isUsableForChronologicalAnalysis());
    }
    @Test void unresolvedWhenLocalTimeIsAmbiguousAtDstTransition() {
        var value = parser().parse("2026-10-25T02:30:00", provenance("Europe/Paris"));
        assertNull(value.normalizedInstant());
    }
    @Test void unresolvedWhenLocalTimeFallsInDstGap() {
        var value = parser().parse("2026-03-29T02:30:00", provenance("Europe/Paris"));
        assertNull(value.normalizedInstant());
    }
}
