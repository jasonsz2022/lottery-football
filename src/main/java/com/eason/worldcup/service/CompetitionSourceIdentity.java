package com.eason.worldcup.service;

import java.util.Locale;
import java.util.Map;

/**
 * Canonical identity for source-provided club competition labels.
 *
 * Only reviewed aliases are merged. Unknown labels remain distinct; this
 * class intentionally does not infer competition equivalence from fuzzy text.
 */
public final class CompetitionSourceIdentity {

    private static final Map<String, String> VERIFIED_ALIASES = Map.ofEntries(
            Map.entry(normalizeRaw("英格兰足总杯"), normalizeRaw("英足总杯")),
            Map.entry(normalizeRaw("英足总杯"), normalizeRaw("英足总杯")),
            Map.entry(normalizeRaw("英格兰联赛杯"), normalizeRaw("英联赛杯")),
            Map.entry(normalizeRaw("英联赛杯"), normalizeRaw("英联赛杯")),
            Map.entry(normalizeRaw("英格兰社区盾"), normalizeRaw("英社区盾")),
            Map.entry(normalizeRaw("社区盾杯"), normalizeRaw("英社区盾")),
            Map.entry(normalizeRaw("英社区盾"), normalizeRaw("英社区盾")),
            Map.entry(normalizeRaw("法国超级杯"), normalizeRaw("法超杯")),
            Map.entry(normalizeRaw("法超杯"), normalizeRaw("法超杯"))
    );

    private CompetitionSourceIdentity() {
    }

    public static String canonicalKey(String sourceCompetition) {
        String normalized = normalizeRaw(stripRoundSuffix(sourceCompetition));
        if (normalized.isBlank()) {
            return "";
        }
        return VERIFIED_ALIASES.getOrDefault(normalized, normalized);
    }

    private static String stripRoundSuffix(String value) {
        return value == null ? "" : value.trim().replaceFirst(
                "(?i)\\s*第?\\s*(?:\\d+(?:/\\d+)?|FINAL|决赛).*$",
                "");
    }

    private static String normalizeRaw(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]", "");
    }
}
