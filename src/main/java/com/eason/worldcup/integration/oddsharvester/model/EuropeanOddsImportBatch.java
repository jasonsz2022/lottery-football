package com.eason.worldcup.integration.oddsharvester.model;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Immutable import envelope. Payload SHA-256 is over the exact rawPayloadJson UTF-8 bytes. */
public record EuropeanOddsImportBatch(String batchId, String sourceSystem, String sourceVersion,
        Instant importedAt, Instant capturedAt, String sourcePayloadReference,
        String sourcePayloadSha256, String rawPayloadJson, List<EuropeanOddsQuoteRecord> quotes,
        EuropeanOddsImportStatus status, List<EuropeanOddsImportIssue> issues) {
    private record LogicalQuoteKey(String sourceMatchId, String bookmakerId, String sourceMarketKey,
            OddsMarketType marketType, OddsPeriod period, String marketLine, String outcomeKey,
            EuropeanOddsQuoteType quoteType, String rawSourceTime, String sourceTimezone, Instant normalizedInstant,
            Instant capturedAtForCurrent) {}

    /** Backward-compatible constructor for archives written before status/issues were introduced. */
    public EuropeanOddsImportBatch(String batchId, String sourceSystem, String sourceVersion,
            Instant importedAt, Instant capturedAt, String sourcePayloadReference,
            String sourcePayloadSha256, String rawPayloadJson, List<EuropeanOddsQuoteRecord> quotes) {
        this(batchId, sourceSystem, sourceVersion, importedAt, capturedAt, sourcePayloadReference,
                sourcePayloadSha256, rawPayloadJson, quotes, EuropeanOddsImportStatus.ACCEPTED, List.of());
    }

    public EuropeanOddsImportBatch {
        if (batchId == null || !batchId.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}"))
            throw new IllegalArgumentException("batchId must be a safe 1-128 character identifier");
        requireText(sourceSystem, "sourceSystem");
        sourceVersion = sourceVersion == null ? "" : sourceVersion.trim();
        if (importedAt == null || capturedAt == null) throw new IllegalArgumentException("importedAt and capturedAt must not be null");
        if (importedAt.isBefore(capturedAt)) throw new IllegalArgumentException("importedAt cannot precede batch capturedAt");
        sourcePayloadReference = sourcePayloadReference == null ? "" : sourcePayloadReference.trim();
        sourcePayloadSha256 = sourcePayloadSha256 == null ? "" : sourcePayloadSha256.trim().toLowerCase();
        rawPayloadJson = rawPayloadJson == null ? "" : rawPayloadJson;
        if (sourcePayloadReference.isBlank() && rawPayloadJson.isBlank())
            throw new IllegalArgumentException("source payload reference or raw payload JSON is required");
        if (!sourcePayloadSha256.isBlank() && !sourcePayloadSha256.matches("[0-9a-f]{64}"))
            throw new IllegalArgumentException("sourcePayloadSha256 must be a 64-character hexadecimal SHA-256");
        if (!rawPayloadJson.isBlank()) {
            String actual = sha256Utf8(rawPayloadJson);
            if (!sourcePayloadSha256.isBlank() && !MessageDigest.isEqual(
                    sourcePayloadSha256.getBytes(StandardCharsets.US_ASCII), actual.getBytes(StandardCharsets.US_ASCII)))
                throw new IllegalArgumentException("sourcePayloadSha256 does not match rawPayloadJson UTF-8 bytes");
            sourcePayloadSha256 = actual;
        } else if (!sourcePayloadSha256.isBlank()) {
            throw new IllegalArgumentException("sourcePayloadSha256 cannot be verified without rawPayloadJson; omit it for reference-only imports");
        }
        quotes = quotes == null ? List.of() : List.copyOf(quotes);
        status = status == null ? EuropeanOddsImportStatus.ACCEPTED : status;
        issues = issues == null ? List.of() : List.copyOf(issues);
        if (status == EuropeanOddsImportStatus.ACCEPTED && !issues.isEmpty())
            throw new IllegalArgumentException("accepted batch cannot contain import issues");
        if (status == EuropeanOddsImportStatus.PARTIAL && (quotes.isEmpty() || issues.isEmpty()))
            throw new IllegalArgumentException("partial batch requires both accepted quotes and import issues");
        if (status == EuropeanOddsImportStatus.REJECTED && issues.isEmpty())
            throw new IllegalArgumentException("rejected batch requires at least one import issue");
        if (status == EuropeanOddsImportStatus.REJECTED && !quotes.isEmpty())
            throw new IllegalArgumentException("rejected batch cannot contain imported quotes");
        if (status != EuropeanOddsImportStatus.REJECTED && quotes.isEmpty())
            throw new IllegalArgumentException("accepted or partial batch must contain at least one quote");
        Set<String> ids = new HashSet<>();
        Set<LogicalQuoteKey> logicalQuotes = new HashSet<>();
        for (EuropeanOddsQuoteRecord quote : quotes) {
            if (quote == null) throw new IllegalArgumentException("quotes must not contain null entries");
            if (!ids.add(quote.quoteId())) throw new IllegalArgumentException("duplicate quoteId in batch: " + quote.quoteId());
            if (quote.capturedAt().isAfter(capturedAt))
                throw new IllegalArgumentException("quote capturedAt cannot be after batch capturedAt");
            var timestamp = quote.sourceTimestamp();
            LogicalQuoteKey key = new LogicalQuoteKey(quote.sourceMatchId(), quote.bookmaker().bookmakerId(),
                    quote.sourceMarketKey(), quote.marketType(), quote.period(), quote.marketLine(), quote.outcomeKey(),
                    quote.quoteType(), timestamp == null ? null : timestamp.rawValue(),
                    timestamp == null ? null : timestamp.sourceTimezone(),
                    timestamp == null ? null : timestamp.normalizedInstant(), timestamp == null ? quote.capturedAt() : null);
            if (!logicalQuotes.add(key))
                throw new IllegalArgumentException("duplicate logical quote observation in batch: " + quote.quoteId());
        }
    }

    public static String sha256Utf8(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(64);
            for (byte b : digest) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is required by the Java platform", impossible);
        }
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(field + " must not be blank");
    }
}
