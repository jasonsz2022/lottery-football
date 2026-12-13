package com.eason.worldcup.integration.oddsharvester.model;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.Objects;

/**
 * Source timestamp evidence. Application code can create normalized values only
 * through EuropeanOddsTimestampParser; the private JSON creator is for archive read-back.
 */
public final class EuropeanOddsSourceTimestamp {
    public enum NormalizationStatus { UNRESOLVED, NORMALIZED }

    private final String rawValue;
    private final String sourceTimezone;
    private final Instant normalizedInstant;
    private final NormalizationStatus normalizationStatus;

    @JsonCreator
    private EuropeanOddsSourceTimestamp(
            @JsonProperty("rawValue") String rawValue,
            @JsonProperty("sourceTimezone") String sourceTimezone,
            @JsonProperty("normalizedInstant") Instant normalizedInstant,
            @JsonProperty("normalizationStatus") NormalizationStatus normalizationStatus) {
        if (rawValue == null || rawValue.isBlank()) throw new IllegalArgumentException("rawValue must not be blank");
        this.rawValue = rawValue;
        this.sourceTimezone = sourceTimezone == null ? "" : sourceTimezone.trim();
        this.normalizedInstant = normalizedInstant;
        if (normalizationStatus == null) throw new IllegalArgumentException("normalizationStatus must not be null");
        this.normalizationStatus = normalizationStatus;
        if (normalizationStatus == NormalizationStatus.UNRESOLVED && normalizedInstant != null)
            throw new IllegalArgumentException("unresolved timestamp cannot contain normalizedInstant");
        if (normalizationStatus == NormalizationStatus.NORMALIZED) {
            if (normalizedInstant == null) throw new IllegalArgumentException("normalized timestamp requires normalizedInstant");
            if (this.sourceTimezone.isBlank()) throw new IllegalArgumentException("normalized timestamp requires explicit sourceTimezone");
        }
    }

    public static EuropeanOddsSourceTimestamp unresolved(String rawValue, String sourceTimezone) {
        return new EuropeanOddsSourceTimestamp(rawValue, sourceTimezone, null, NormalizationStatus.UNRESOLVED);
    }

    static EuropeanOddsSourceTimestamp normalized(String rawValue, String sourceTimezone, Instant instant) {
        return new EuropeanOddsSourceTimestamp(rawValue, sourceTimezone, instant, NormalizationStatus.NORMALIZED);
    }

    @JsonProperty("rawValue")
    public String rawValue() { return rawValue; }
    @JsonProperty("sourceTimezone")
    public String sourceTimezone() { return sourceTimezone; }
    @JsonProperty("normalizedInstant")
    public Instant normalizedInstant() { return normalizedInstant; }
    @JsonProperty("normalizationStatus")
    public NormalizationStatus normalizationStatus() { return normalizationStatus; }

    @JsonIgnore
    public boolean isUsableForChronologicalAnalysis() {
        return normalizationStatus == NormalizationStatus.NORMALIZED && normalizedInstant != null;
    }

    @Override public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof EuropeanOddsSourceTimestamp that)) return false;
        return rawValue.equals(that.rawValue) && sourceTimezone.equals(that.sourceTimezone)
                && Objects.equals(normalizedInstant, that.normalizedInstant)
                && normalizationStatus == that.normalizationStatus;
    }
    @Override public int hashCode() {
        return Objects.hash(rawValue, sourceTimezone, normalizedInstant, normalizationStatus);
    }
    @Override public String toString() {
        return "EuropeanOddsSourceTimestamp[rawValue=" + rawValue + ", sourceTimezone=" + sourceTimezone
                + ", normalizedInstant=" + normalizedInstant + ", normalizationStatus=" + normalizationStatus + "]";
    }
}
