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

    public enum ContextType {
        NAMED,
        GENERIC_QUALIFICATION,
        MISSING
    }

    /**
     * Classifies a source label without treating generic or absent labels as
     * interchangeable competition identities.
     */
    public static ContextType contextType(String sourceCompetition) {
        String key = canonicalKey(sourceCompetition);
        if (key.isBlank()) {
            return ContextType.MISSING;
        }
        if (key.matches("(?:资格赛|预选赛)(?:第?[一二三四五六七八九十百零0-9]+轮)?")) {
            return ContextType.GENERIC_QUALIFICATION;
        }
        return ContextType.NAMED;
    }

    /**
     * Only equal named identities are context-compatible. Generic qualification
     * labels and missing labels require a separate verified event identity,
     * which the current MatchSchedule model does not provide.
     */
    public static boolean contextsCompatible(String left, String right) {
        return contextType(left) == ContextType.NAMED
                && contextType(right) == ContextType.NAMED
                && canonicalKey(left).equals(canonicalKey(right));
    }

    /**
     * Context key for candidate indexes. Missing labels are isolated by the
     * provider event identifier rather than sharing a wildcard bucket.
     */
    public static String deduplicationKey(String sourceCompetition, String missingDiscriminator) {
        ContextType type = contextType(sourceCompetition);
        return switch (type) {
            case NAMED -> "NAMED|" + canonicalKey(sourceCompetition);
            case GENERIC_QUALIFICATION -> "GENERIC_QUALIFICATION|" + normalizeRaw(sourceCompetition);
            case MISSING -> "MISSING|" + (missingDiscriminator == null ? "" : missingDiscriminator);
        };
    }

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
                "(?i)(?:\\s+第?\\s*(?:\\d+(?:/\\d+)?|FINAL|决赛).*$|第\\s*(?:\\d+(?:/\\d+)?|FINAL|决赛).*$)",
                "");
    }

    private static String normalizeRaw(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]", "");
    }
}
