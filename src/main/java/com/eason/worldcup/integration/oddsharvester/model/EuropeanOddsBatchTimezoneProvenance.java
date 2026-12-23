package com.eason.worldcup.integration.oddsharvester.model;

import java.time.Instant;
import java.time.ZoneId;

/**
 * Reviewable provenance for the timezone used by one OddsHarvester historic run.
 * This is an attestation envelope, not proof by itself: the referenced immutable
 * run manifest must be independently retained and reviewed before construction.
 */
public record EuropeanOddsBatchTimezoneProvenance(
        Command command,
        TimezoneSource timezoneSource,
        String timezoneId,
        String runId,
        String configurationReference,
        String configurationSha256,
        String verifiedBy,
        Instant verifiedAt) {

    public enum Command { HISTORIC, UPCOMING, LIVE, COMMUNITY }
    public enum TimezoneSource { CLI_ARGUMENT, ENVIRONMENT_VARIABLE, HOST_TIMEZONE, UNKNOWN }

    public EuropeanOddsBatchTimezoneProvenance {
        if (command != Command.HISTORIC)
            throw new IllegalArgumentException("only historic runs can attest historical odds timestamps");
        if (timezoneSource == null || timezoneSource == TimezoneSource.UNKNOWN)
            throw new IllegalArgumentException("historic timezone source must be explicit");
        requireText(timezoneId, "timezoneId");
        if (!"UTC".equals(timezoneId) && !ZoneId.getAvailableZoneIds().contains(timezoneId))
            throw new IllegalArgumentException("timezoneId must be an IANA timezone ID or UTC");
        try {
            ZoneId.of(timezoneId);
        } catch (RuntimeException invalidZone) {
            throw new IllegalArgumentException("timezoneId must be a valid IANA timezone or UTC", invalidZone);
        }
        requireText(runId, "runId");
        if (!runId.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}"))
            throw new IllegalArgumentException("runId must be a safe 1-128 character identifier");
        requireText(configurationReference, "configurationReference");
        if (configurationSha256 == null || !configurationSha256.matches("(?i)[0-9a-f]{64}"))
            throw new IllegalArgumentException("configurationSha256 must be a 64-character SHA-256");
        configurationSha256 = configurationSha256.toLowerCase(java.util.Locale.ROOT);
        requireText(verifiedBy, "verifiedBy");
        if (verifiedAt == null) throw new IllegalArgumentException("verifiedAt is required");
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank())
            throw new IllegalArgumentException(field + " must not be blank");
    }
}
