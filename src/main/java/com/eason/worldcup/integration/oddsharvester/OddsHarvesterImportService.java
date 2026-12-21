package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.*;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsBatchArchive;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Offline-capable, deterministic translator from raw OddsHarvester JSON to immutable archive batches. */
public final class OddsHarvesterImportService {
    private final OddsHarvesterJsonAdapter adapter;
    private final EuropeanBookmakerIdentityRegistry bookmakerRegistry;
    private final EuropeanOddsTimestampParser timestampParser;
    private final ObjectMapper mapper;
    private final EuropeanOddsBatchArchive archive;

    public OddsHarvesterImportService(OddsHarvesterJsonAdapter adapter,
            EuropeanBookmakerIdentityRegistry bookmakerRegistry,
            EuropeanOddsTimestampParser timestampParser, ObjectMapper mapper,
            EuropeanOddsBatchArchive archive) {
        if (adapter == null || bookmakerRegistry == null || timestampParser == null || mapper == null || archive == null)
            throw new IllegalArgumentException("adapter, registry, timestamp parser, mapper and archive are required");
        this.adapter = adapter;
        this.bookmakerRegistry = bookmakerRegistry;
        this.timestampParser = timestampParser;
        this.mapper = mapper;
        this.archive = archive;
    }

    /** Builds a batch without filesystem writes; callers may inspect/reject it before publication. */
    public EuropeanOddsImportBatch buildBatch(String batchId, String rawPayloadJson,
            String sourcePayloadReference, String sourceVersion, Instant capturedAt, Instant importedAt) {
        if (rawPayloadJson == null || rawPayloadJson.isBlank()) throw new IllegalArgumentException("raw payload JSON is required");
        if (capturedAt == null || importedAt == null) throw new IllegalArgumentException("capturedAt and importedAt are required");
        final List<EuropeanOddsMatch> matches;
        try {
            matches = adapter.parse(mapper.readTree(rawPayloadJson));
        } catch (IOException | RuntimeException invalidPayload) {
            throw new IllegalArgumentException("OddsHarvester payload cannot be parsed", invalidPayload);
        }

        List<EuropeanOddsImportIssue> issues = new ArrayList<>();
        Map<String, EuropeanOddsQuoteRecord> quotesById = new LinkedHashMap<>();
        Set<String> conflictedQuoteIds = new HashSet<>();
        for (EuropeanOddsMatch match : matches) {
            if (match.sourceMatchId() == null || match.sourceMatchId().isBlank()) {
                issues.add(issue("SOURCE_MATCH_ID_MISSING", "Source fixture has no event_id or link fragment; quotes were not imported.", "", ""));
                continue;
            }
            for (EuropeanBookmakerMarket market : match.markets()) {
                if (market.bookmakerRawName() == null || market.bookmakerRawName().isBlank()) {
                    issues.add(issue("BOOKMAKER_NAME_MISSING", "Bookmaker identity cannot be resolved because the source name is empty.", match.sourceMatchId(), ""));
                    continue;
                }
                var bookmaker = bookmakerRegistry.resolve(market.bookmakerRawName());
                if (bookmaker.isEmpty()) {
                    issues.add(issue("BOOKMAKER_IDENTITY_UNKNOWN", "No explicit bookmaker alias exists; this market was excluded rather than guessed.", match.sourceMatchId(), market.bookmakerRawName()));
                    continue;
                }
                if (market.sourceMarketKey() == null || market.sourceMarketKey().isBlank()) {
                    issues.add(issue("SOURCE_MARKET_KEY_MISSING", "Market has no stable source market key.", match.sourceMatchId(), market.bookmakerRawName()));
                    continue;
                }
                for (String validationIssue : market.validationIssues()) {
                    issues.add(issue("SOURCE_" + validationIssue.replace(':', '_'),
                            "Source market validation issue: " + validationIssue,
                            match.sourceMatchId(), market.bookmakerRawName()));
                }
                if (market.validationIssues().contains("BLOCKED_OUTCOMES_INVALID")) {
                    continue;
                }
                if (market.period() == null || market.period() == OddsPeriod.UNKNOWN) {
                    issues.add(issue("MARKET_PERIOD_UNKNOWN",
                            "Market period is missing or unrecognized; the entire market was excluded.",
                            match.sourceMatchId(), market.bookmakerRawName()));
                    continue;
                }
                if ((market.marketType() == OddsMarketType.OVER_UNDER
                        || market.marketType() == OddsMarketType.ASIAN_HANDICAP)
                        && market.lineValue() == null) {
                    issues.add(issue("MARKET_LINE_MISSING",
                            "Totals and Asian handicap markets require an explicit numeric line; the entire market was excluded.",
                            match.sourceMatchId(), market.bookmakerRawName()));
                    continue;
                }
                for (EuropeanOddsOutcome outcome : market.outcomes().values()) {
                    if (outcome.blocked()) {
                        issues.add(issue("SOURCE_OUTCOME_BLOCKED",
                                "The source marks this outcome as blocked; current and historical quotes were excluded.",
                                match.sourceMatchId(), market.bookmakerRawName()));
                        continue;
                    }
                    if (outcome.currentOdds() != null) {
                        addQuote(quotesById, conflictedQuoteIds, issues, quote(match, market, outcome, bookmaker.get(),
                                EuropeanOddsQuoteType.CURRENT, outcome.currentOdds(), null, capturedAt,
                                sourcePayloadReference));
                    }
                    if (outcome.openingPoint() != null) {
                        addQuote(quotesById, conflictedQuoteIds, issues, quote(match, market, outcome, bookmaker.get(),
                                EuropeanOddsQuoteType.OPENING, outcome.openingPoint().odds(),
                                sourceTimestamp(outcome.openingPoint()), capturedAt, sourcePayloadReference));
                    }
                    for (EuropeanOddsPoint point : outcome.historyPoints()) {
                        addQuote(quotesById, conflictedQuoteIds, issues, quote(match, market, outcome, bookmaker.get(),
                                EuropeanOddsQuoteType.HISTORY, point.odds(), sourceTimestamp(point),
                                capturedAt, sourcePayloadReference));
                    }
                }
            }
        }
        List<EuropeanOddsQuoteRecord> quotes = List.copyOf(quotesById.values());
        EuropeanOddsImportStatus status = quotes.isEmpty() ? EuropeanOddsImportStatus.REJECTED
                : issues.isEmpty() ? EuropeanOddsImportStatus.ACCEPTED : EuropeanOddsImportStatus.PARTIAL;
        if (status == EuropeanOddsImportStatus.REJECTED && issues.isEmpty()) {
            issues.add(issue("NO_IMPORTABLE_QUOTES", "Payload contained no importable bookmaker quotes.", "", ""));
        }
        return new EuropeanOddsImportBatch(batchId, "OddsHarvester", sourceVersion, importedAt,
                capturedAt, sourcePayloadReference, EuropeanOddsImportBatch.sha256Utf8(rawPayloadJson),
                rawPayloadJson, quotes, status, issues);
    }

    /** Publishes the immutable batch; archive semantics reject an existing batch ID without overwrite. */
    public java.nio.file.Path importAndArchive(String batchId, String rawPayloadJson,
            String sourcePayloadReference, String sourceVersion, Instant capturedAt, Instant importedAt) throws IOException {
        return archive.append(buildBatch(batchId, rawPayloadJson, sourcePayloadReference,
                sourceVersion, capturedAt, importedAt));
    }

    private EuropeanOddsSourceTimestamp sourceTimestamp(EuropeanOddsPoint point) {
        return timestampParser.parse(point.sourceTimestampRaw(), point.sourceTimezone());
    }

    private EuropeanOddsQuoteRecord quote(EuropeanOddsMatch match, EuropeanBookmakerMarket market,
            EuropeanOddsOutcome outcome, EuropeanBookmakerIdentity bookmaker, EuropeanOddsQuoteType type,
            BigDecimal odds, EuropeanOddsSourceTimestamp timestamp, Instant capturedAt,
            String sourcePayloadReference) {
        String identity = String.join("|", match.sourceMatchId(), bookmaker.bookmakerId(),
                market.sourceMarketKey(), market.marketType().name(), market.period().name(),
                market.lineValue() == null ? "" : market.lineValue().stripTrailingZeros().toPlainString(),
                outcome.outcomeKey(), type.name(), timestamp == null ? "CURRENT@" + capturedAt
                        : timestamp.rawValue() + "@" + timestamp.sourceTimezone(),
                timestamp == null || timestamp.normalizedInstant() == null ? "" : timestamp.normalizedInstant().toString());
        String quoteId = "oh-" + sha256(identity);
        return new EuropeanOddsQuoteRecord(quoteId, "", match.sourceMatchId(), bookmaker,
                market.sourceMarketKey(), market.marketType(), market.period(),
                market.lineValue() == null ? "" : market.lineValue().stripTrailingZeros().toPlainString(),
                outcome.outcomeKey(), type, odds, timestamp, capturedAt,
                sourcePayloadReference, market.rawJson());
    }

    private static void addQuote(Map<String, EuropeanOddsQuoteRecord> quotes,
            Set<String> conflictedQuoteIds, List<EuropeanOddsImportIssue> issues,
            EuropeanOddsQuoteRecord quote) {
        if (conflictedQuoteIds.contains(quote.quoteId())) {
            return;
        }
        EuropeanOddsQuoteRecord previous = quotes.putIfAbsent(quote.quoteId(), quote);
        if (previous != null && !previous.equals(quote)) {
            // A conflicted logical observation is poisoned for the rest of this batch:
            // remove the first value and never allow a later duplicate to re-enter.
            quotes.remove(quote.quoteId());
            conflictedQuoteIds.add(quote.quoteId());
            issues.add(issue("CONFLICTING_DUPLICATE_OBSERVATION",
                    "The same source observation key produced conflicting quote values; all values for this observation were excluded.",
                    quote.sourceMatchId(), quote.bookmaker().rawName()));
        }
    }

    private static EuropeanOddsImportIssue issue(String code, String message,
            String sourceMatchId, String bookmakerRawName) {
        return new EuropeanOddsImportIssue(code, message, sourceMatchId, bookmakerRawName,
                EuropeanOddsImportIssue.Severity.ERROR);
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(64);
            for (byte item : digest) result.append(String.format("%02x", item));
            return result.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is required by the Java platform", impossible);
        }
    }
}
