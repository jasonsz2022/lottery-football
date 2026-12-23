package com.eason.worldcup.integration.oddsharvester.model;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.Set;

/**
 * Normalizes self-describing offset timestamps directly, and timezone-naive
 * historical timestamps only from reviewed historic-run provenance.
 */
public final class EuropeanOddsTimestampParser {
    private final Set<String> trustedZones;

    public EuropeanOddsTimestampParser(Set<String> trustedZones) {
        if (trustedZones == null || trustedZones.isEmpty())
            throw new IllegalArgumentException("trusted timezone allow-list is required");
        this.trustedZones = Set.copyOf(trustedZones);
        this.trustedZones.forEach(zone -> {
            if (!"UTC".equals(zone) && !ZoneId.getAvailableZoneIds().contains(zone))
                throw new IllegalArgumentException("trusted timezone must be an IANA timezone ID or UTC: " + zone);
            ZoneId.of(zone);
        });
    }

    /**
     * Compatibility entry point. An explicit ISO offset is sufficient to
     * identify an instant. A timezone string alone is never used to interpret
     * a timezone-naive historical timestamp.
     */
    @Deprecated
    public EuropeanOddsSourceTimestamp parse(String rawValue, String declaredZone) {
        if (rawValue == null || rawValue.isBlank())
            throw new IllegalArgumentException("raw timestamp is required");
        EuropeanOddsSourceTimestamp offsetValue = parseExplicitOffset(
                rawValue, declaredZone != null && trustedZones.contains(declaredZone) ? declaredZone : null);
        return offsetValue != null ? offsetValue
                : EuropeanOddsSourceTimestamp.unresolved(rawValue, declaredZone);
    }

    /**
     * Explicit offsets remain independently usable. Naive local values require
     * reviewed historic-run provenance and an allow-listed effective timezone.
     */
    public EuropeanOddsSourceTimestamp parse(
            String rawValue, EuropeanOddsBatchTimezoneProvenance provenance) {
        if (rawValue == null || rawValue.isBlank())
            throw new IllegalArgumentException("raw timestamp is required");

        String declaredZone = provenance == null ? "" : provenance.timezoneId();
        EuropeanOddsSourceTimestamp offsetValue = parseExplicitOffset(
                rawValue, provenance != null && trustedZones.contains(declaredZone) ? declaredZone : null);
        if (offsetValue != null) return offsetValue;

        if (provenance == null || !trustedZones.contains(declaredZone))
            return EuropeanOddsSourceTimestamp.unresolved(rawValue, declaredZone);

        ZoneId zone = ZoneId.of(declaredZone);
        try {
            LocalDateTime local = LocalDateTime.parse(rawValue);
            var offsets = zone.getRules().getValidOffsets(local);
            if (offsets.size() != 1)
                return EuropeanOddsSourceTimestamp.unresolved(rawValue, declaredZone);
            Instant instant = local.toInstant(offsets.get(0));
            return EuropeanOddsSourceTimestamp.normalized(rawValue, declaredZone, instant);
        } catch (DateTimeParseException invalid) {
            return EuropeanOddsSourceTimestamp.unresolved(rawValue, declaredZone);
        }
    }

    /**
     * Returns null when rawValue is not an offset timestamp. If a trusted,
     * valid declared zone accompanies it, that zone must agree with the offset.
     */
    private static EuropeanOddsSourceTimestamp parseExplicitOffset(
            String rawValue, String declaredZone) {
        final OffsetDateTime withOffset;
        try {
            withOffset = OffsetDateTime.parse(rawValue);
        } catch (DateTimeParseException noOffset) {
            return null;
        }

        Instant instant = withOffset.toInstant();
        String sourceZone = withOffset.getOffset().getId();
        if (declaredZone != null && !declaredZone.isBlank()) {
            ZoneId zone = null;
            try {
                zone = ZoneId.of(declaredZone);
            } catch (java.time.DateTimeException invalidZone) {
                // The explicit numeric offset remains sufficient evidence.
            }
            if (zone != null) {
                if (!zone.getRules().getOffset(instant).equals(withOffset.getOffset()))
                    throw new IllegalArgumentException(
                            "raw timestamp offset conflicts with historic timezone declaration");
                sourceZone = declaredZone;
            }
        }
        return EuropeanOddsSourceTimestamp.normalized(rawValue, sourceZone, instant);
    }
}
