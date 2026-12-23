package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsBatchTimezoneProvenance;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class EuropeanOddsBatchTimezoneProvenanceTest {
    private static final String SHA = "a".repeat(64);

    private EuropeanOddsBatchTimezoneProvenance valid() {
        return new EuropeanOddsBatchTimezoneProvenance(
                EuropeanOddsBatchTimezoneProvenance.Command.HISTORIC,
                EuropeanOddsBatchTimezoneProvenance.TimezoneSource.ENVIRONMENT_VARIABLE,
                "Europe/London", "historic-run-2026-01-04",
                "evidence/historic-run-2026-01-04.json", SHA,
                "independent-reviewer", Instant.parse("2026-12-23T00:00:00Z"));
    }

    @Test void acceptsExplicitReviewedHistoricRunProvenance() {
        assertEquals("Europe/London", valid().timezoneId());
        assertEquals(SHA, valid().configurationSha256());
    }

    @Test void rejectsUpcomingRunTimezoneAsHistoricalEvidence() {
        assertThrows(IllegalArgumentException.class, () ->
                new EuropeanOddsBatchTimezoneProvenance(
                        EuropeanOddsBatchTimezoneProvenance.Command.UPCOMING,
                        EuropeanOddsBatchTimezoneProvenance.TimezoneSource.CLI_ARGUMENT,
                        "Europe/London", "run-1", "evidence/run.json", SHA,
                        "reviewer", Instant.parse("2026-12-23T00:00:00Z")));
    }

    @Test void rejectsImplicitOrUnknownTimezoneSource() {
        assertThrows(IllegalArgumentException.class, () ->
                new EuropeanOddsBatchTimezoneProvenance(
                        EuropeanOddsBatchTimezoneProvenance.Command.HISTORIC,
                        EuropeanOddsBatchTimezoneProvenance.TimezoneSource.UNKNOWN,
                        "UTC", "run-1", "evidence/run.json", SHA,
                        "reviewer", Instant.parse("2026-12-23T00:00:00Z")));
    }

    @Test void rejectsInvalidTimezoneId() {
        assertThrows(IllegalArgumentException.class, () ->
                new EuropeanOddsBatchTimezoneProvenance(
                        EuropeanOddsBatchTimezoneProvenance.Command.HISTORIC,
                        EuropeanOddsBatchTimezoneProvenance.TimezoneSource.CLI_ARGUMENT,
                        "Not/A_Real_Zone", "run-1", "evidence/run.json", SHA,
                        "reviewer", Instant.parse("2026-12-23T00:00:00Z")));
    }

    @Test void rejectsMissingRunEvidenceAndInvalidDigest() {
        assertThrows(IllegalArgumentException.class, () ->
                new EuropeanOddsBatchTimezoneProvenance(
                        EuropeanOddsBatchTimezoneProvenance.Command.HISTORIC,
                        EuropeanOddsBatchTimezoneProvenance.TimezoneSource.HOST_TIMEZONE,
                        "UTC", "run-1", "", SHA, "reviewer",
                        Instant.parse("2026-12-23T00:00:00Z")));
        assertThrows(IllegalArgumentException.class, () ->
                new EuropeanOddsBatchTimezoneProvenance(
                        EuropeanOddsBatchTimezoneProvenance.Command.HISTORIC,
                        EuropeanOddsBatchTimezoneProvenance.TimezoneSource.HOST_TIMEZONE,
                        "UTC", "run-1", "evidence/run.json", "not-a-digest", "reviewer",
                        Instant.parse("2026-12-23T00:00:00Z")));
    }
    @Test void rejectsFixedOffsetAsHistoricTimezoneId() {
        assertThrows(IllegalArgumentException.class, () ->
                new EuropeanOddsBatchTimezoneProvenance(
                        EuropeanOddsBatchTimezoneProvenance.Command.HISTORIC,
                        EuropeanOddsBatchTimezoneProvenance.TimezoneSource.CLI_ARGUMENT,
                        "+01:00", "run-fixed-offset", "evidence/run-fixed-offset.json", SHA,
                        "reviewer", Instant.parse("2026-12-23T00:00:00Z")));
    }

    @Test void rejectsGmtFixedOffsetAliasAsHistoricTimezoneId() {
        assertThrows(IllegalArgumentException.class, () ->
                new EuropeanOddsBatchTimezoneProvenance(
                        EuropeanOddsBatchTimezoneProvenance.Command.HISTORIC,
                        EuropeanOddsBatchTimezoneProvenance.TimezoneSource.CLI_ARGUMENT,
                        "GMT+01:00", "run-gmt-offset", "evidence/run-gmt-offset.json", SHA,
                        "reviewer", Instant.parse("2026-12-23T00:00:00Z")));
    }

    @Test void acceptsUtcAndIanaRegionTimezoneIds() {
        assertDoesNotThrow(() -> new EuropeanOddsBatchTimezoneProvenance(
                EuropeanOddsBatchTimezoneProvenance.Command.HISTORIC,
                EuropeanOddsBatchTimezoneProvenance.TimezoneSource.CLI_ARGUMENT,
                "UTC", "run-utc", "evidence/run-utc.json", SHA,
                "reviewer", Instant.parse("2026-12-23T00:00:00Z")));
        assertDoesNotThrow(this::valid);
    }

}
