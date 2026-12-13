package com.eason.worldcup.integration.oddsharvester.model;

import java.time.Instant;
import java.util.List;

/** Immutable ingestion envelope; batch capture time is distinct from quote source times. */
public record EuropeanOddsImportBatch(String batchId, String sourceSystem, String sourceVersion,
        Instant importedAt, Instant capturedAt, String sourcePayloadReference,
        String sourcePayloadSha256, String rawPayloadJson, List<EuropeanOddsQuoteRecord> quotes) {
    public EuropeanOddsImportBatch {
        if (batchId == null || !batchId.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}"))
            throw new IllegalArgumentException("batchId must be a safe 1-128 character identifier");
        requireText(sourceSystem, "sourceSystem");
        sourceVersion = sourceVersion == null ? "" : sourceVersion.trim();
        if (importedAt == null) throw new IllegalArgumentException("importedAt must not be null");
        if (capturedAt == null) throw new IllegalArgumentException("capturedAt must not be null");
        sourcePayloadReference = sourcePayloadReference == null ? "" : sourcePayloadReference.trim();
        sourcePayloadSha256 = sourcePayloadSha256 == null ? "" : sourcePayloadSha256.trim();
        if (!sourcePayloadSha256.isBlank() && !sourcePayloadSha256.matches("(?i)[0-9a-f]{64}"))
            throw new IllegalArgumentException("sourcePayloadSha256 must be a 64-character hexadecimal SHA-256");
        rawPayloadJson = rawPayloadJson == null ? "" : rawPayloadJson;
        if (sourcePayloadReference.isBlank() && rawPayloadJson.isBlank())
            throw new IllegalArgumentException("source payload reference or raw payload JSON is required");
        quotes = quotes == null ? List.of() : List.copyOf(quotes);
        if (quotes.stream().anyMatch(q -> q == null)) throw new IllegalArgumentException("quotes must not contain null entries");
    }
    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(field + " must not be blank");
    }
}
