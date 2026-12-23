package com.eason.worldcup.integration.oddsharvester.model;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.Set;

/** Normalizes historical timestamps only from reviewed historic-run provenance. */
public final class EuropeanOddsTimestampParser {
    private final Set<String> trustedZones;

    public EuropeanOddsTimestampParser(Set<String> trustedZones) {
        if (trustedZones == null || trustedZones.isEmpty())
            throw new IllegalArgumentException("trusted timezone allow-list is required");
        this.trustedZones = Set.copyOf(trustedZones);
        this.trustedZones.forEach(ZoneId::of);
    }

    /**
     * Compatibility entry point. A timezone string alone cannot prove which
     * timezone was used by the historic browser run, so it never normalizes.
     */
    @Deprecated
    public EuropeanOddsSourceTimestamp parse(String rawValue, String declaredZone) {
        if (rawValue == null || rawValue.isBlank())
            throw new IllegalArgumentException("raw timestamp is required");
        return EuropeanOddsSourceTimestamp.unresolved(rawValue, declaredZone);
    }

    /**
     * Normalizes only when a reviewed, historic-run provenance envelope is
     * supplied and its timezone is explicitly allow-listed.
     */
    public EuropeanOddsSourceTimestamp parse(
            String rawValue, EuropeanOddsBatchTimezoneProvenance provenance) {
        if (rawValue == null || rawValue.isBlank())
            throw new IllegalArgumentException("raw timestamp is required");
        if (provenance == null || !trustedZones.contains(provenance.timezoneId()))
            return EuropeanOddsSourceTimestamp.unresolved(rawValue,
                    provenance == null ? "" : provenance.timezoneId());

        String declaredZone = provenance.timezoneId();
        ZoneId zone = ZoneId.of(declaredZone);
        try {
            OffsetDateTime withOffset = OffsetDateTime.parse(rawValue);
            Instant instant = withOffset.toInstant();
            if (!zone.getRules().getOffset(instant).equals(withOffset.getOffset()))
                throw new IllegalArgumentException("raw timestamp offset conflicts with historic-run timezone provenance");
            return EuropeanOddsSourceTimestamp.normalized(rawValue, declaredZone, instant);
        } catch (DateTimeParseException noOffset) {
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
    }
}
