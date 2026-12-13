package com.eason.worldcup.integration.oddsharvester.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.time.Instant;

/** Preserves source time separately; unknown timezones must never be assumed UTC. */
public record EuropeanOddsSourceTimestamp(String rawValue, String sourceTimezone,
        Instant normalizedInstant, NormalizationStatus normalizationStatus) {
    public enum NormalizationStatus { UNRESOLVED, NORMALIZED }

    public EuropeanOddsSourceTimestamp {
        if (rawValue == null || rawValue.isBlank()) throw new IllegalArgumentException("rawValue must not be blank");
        sourceTimezone = sourceTimezone == null ? "" : sourceTimezone.trim();
        if (normalizationStatus == null) throw new IllegalArgumentException("normalizationStatus must not be null");
        if (normalizationStatus == NormalizationStatus.UNRESOLVED && normalizedInstant != null)
            throw new IllegalArgumentException("unresolved timestamp cannot contain normalizedInstant");
        if (normalizationStatus == NormalizationStatus.NORMALIZED) {
            if (normalizedInstant == null) throw new IllegalArgumentException("normalized timestamp requires normalizedInstant");
            if (sourceTimezone.isBlank()) throw new IllegalArgumentException("normalized timestamp requires explicit sourceTimezone");
        }
    }

    public static EuropeanOddsSourceTimestamp unresolved(String rawValue, String sourceTimezone) {
        return new EuropeanOddsSourceTimestamp(rawValue, sourceTimezone, null, NormalizationStatus.UNRESOLVED);
    }

    public static EuropeanOddsSourceTimestamp normalized(String rawValue, String sourceTimezone, Instant instant) {
        return new EuropeanOddsSourceTimestamp(rawValue, sourceTimezone, instant, NormalizationStatus.NORMALIZED);
    }

    @JsonIgnore
    public boolean isUsableForChronologicalAnalysis() {
        return normalizationStatus == NormalizationStatus.NORMALIZED && normalizedInstant != null;
    }
}
