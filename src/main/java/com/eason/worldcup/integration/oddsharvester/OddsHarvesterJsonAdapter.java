package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.EuropeanBookmakerMarket;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsMatch;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsOutcome;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsPoint;
import com.eason.worldcup.integration.oddsharvester.model.OddsMarketType;
import com.eason.worldcup.integration.oddsharvester.model.OddsPeriod;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Read-only parser for OddsHarvester football JSON. Source JSON is retained
 * verbatim in each parsed match/market for traceability.
 */
@Component
public class OddsHarvesterJsonAdapter {
    private static final Pattern LINE_PATTERN = Pattern.compile("([+-]?\\d+(?:[._]\\d+)?)");
    private final ObjectMapper mapper;

    public OddsHarvesterJsonAdapter(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public List<EuropeanOddsMatch> read(Path path) throws IOException {
        return parse(mapper.readTree(path.toFile()));
    }

    public List<EuropeanOddsMatch> parse(JsonNode root) {
        return parse(root, null);
    }

    /**
     * Parses only requested source fixtures while still validating the complete
     * top-level payload shape. A null filter preserves the full-parse contract;
     * an empty filter returns no fixtures.
     */
    public List<EuropeanOddsMatch> parse(JsonNode root, java.util.Set<String> sourceMatchIds) {
        if (root == null || !root.isArray()) {
            throw new IllegalArgumentException("OddsHarvester root must be a JSON array");
        }
        List<EuropeanOddsMatch> matches = new ArrayList<>();
        for (JsonNode match : root) {
            if (!match.isObject()) {
                throw new IllegalArgumentException("Every OddsHarvester match must be an object");
            }
            String link = text(match, "match_link");
            String sourceId = firstText(match, "event_id");
            if (sourceId.isBlank()) sourceId = fragmentId(link);
            if (sourceMatchIds != null && !sourceMatchIds.contains(sourceId)) continue;
            List<EuropeanBookmakerMarket> markets = new ArrayList<>();
            JsonNode marketContainer = match.get("1x2_market");
            if (marketContainer == null || marketContainer.isNull()) {
                marketContainer = match.get("markets");
            }
            if (marketContainer != null && marketContainer.isArray()) {
                for (JsonNode book : marketContainer) {
                    markets.add(parseBookmakerMarket("1x2_market", book, OddsMarketType.ONE_X_TWO));
                }
            }
            var fields = match.fields();
            while (fields.hasNext()) {
                var field = fields.next();
                String key = field.getKey();
                if (!key.endsWith("_market") || key.equals("1x2_market") || key.equals("markets")) continue;
                OddsMarketType type = marketType(key);
                if (type == OddsMarketType.UNKNOWN) continue;
                JsonNode rows = field.getValue();
                if (rows != null && rows.isArray()) {
                    for (JsonNode book : rows) markets.add(parseBookmakerMarket(key, book, type));
                }
            }
            matches.add(new EuropeanOddsMatch(
                    sourceId, link, firstText(match, "league_name", "league", "tournament"),
                    text(match, "season"), text(match, "home_team"), text(match, "away_team"),
                    firstText(match, "match_date", "kickoff", "kickoff_utc"),
                    text(match, "scraped_date"), markets, match.toString()));
        }
        return List.copyOf(matches);
    }

    private EuropeanBookmakerMarket parseBookmakerMarket(
            String marketKey, JsonNode book, OddsMarketType type) {
        if (book == null || !book.isObject()) {
            return new EuropeanBookmakerMarket(marketKey, "", "", type, OddsPeriod.UNKNOWN,
                    "", null, Map.of(), List.of("BOOKMAKER_ROW_NOT_OBJECT"),
                    book == null ? "null" : book.toString());
        }
        String name = firstText(book, "bookmaker_name", "name");
        String submarket = text(book, "submarket_name");
        OddsPeriod period = period(text(book, "period"));
        List<String> expected = outcomeKeys(type);
        Map<String, String> rawKeys = rawOutcomeKeys(type);
        Map<String, EuropeanOddsOutcome> outcomes = new LinkedHashMap<>();
        List<String> issues = new ArrayList<>();
        if (name.isBlank()) issues.add("BOOKMAKER_NAME_MISSING");

        JsonNode historyBlocks = book.get("odds_history_data");
        boolean historyAligned = historyBlocks != null && !historyBlocks.isNull();
        if (historyAligned && (!historyBlocks.isArray() || historyBlocks.size() != expected.size())) {
            issues.add("HISTORY_OUTCOME_COUNT_MISMATCH");
            historyAligned = false;
        }

        JsonNode blockedNode = book.get("blocked_outcomes");
        boolean blockedOutcomesMalformed = blockedNode != null && !blockedNode.isNull()
                && !validBlockedOutcomes(blockedNode, expected, rawKeys);
        if (blockedOutcomesMalformed) issues.add("BLOCKED_OUTCOMES_INVALID");
        for (int i = 0; i < expected.size(); i++) {
            String outcomeKey = expected.get(i);
            String rawKey = rawKeys.get(outcomeKey);
            BigDecimal current = decimal(book.get(rawKey));
            if (current == null || current.compareTo(BigDecimal.ONE) <= 0) {
                issues.add("INVALID_CURRENT_ODDS:" + outcomeKey);
                current = null;
            }
            boolean blocked = !blockedOutcomesMalformed
                    && (containsText(blockedNode, outcomeKey) || containsText(blockedNode, rawKey));
            EuropeanOddsPoint opening = null;
            List<EuropeanOddsPoint> history = new ArrayList<>();
            if (historyAligned) {
                JsonNode block = historyBlocks.get(i);
                if (!block.isObject()) {
                    issues.add("HISTORY_BLOCK_NOT_OBJECT:" + outcomeKey);
                } else {
                    JsonNode openingNode = block.get("opening_odds");
                    opening = point(openingNode, true);
                    if (openingNode != null && !openingNode.isNull() && opening == null) {
                        issues.add("INVALID_OPENING_POINT:" + outcomeKey);
                    }
                    JsonNode points = block.get("odds_history");
                    if (points != null && points.isArray()) {
                        for (JsonNode historyPoint : points) {
                            EuropeanOddsPoint parsed = point(historyPoint, false);
                            if (parsed != null) {
                                history.add(parsed);
                            } else {
                                issues.add("INVALID_HISTORY_POINT:" + outcomeKey);
                            }
                        }
                    } else if (points != null && !points.isNull()) {
                        issues.add("HISTORY_POINTS_NOT_ARRAY:" + outcomeKey);
                    }
                }
            }
            outcomes.put(outcomeKey, new EuropeanOddsOutcome(
                    outcomeKey, rawKey, current, opening, history, blocked));
        }
        return new EuropeanBookmakerMarket(
                marketKey, name, bookmakerKey(name), type, period, submarket,
                type == OddsMarketType.ONE_X_TWO ? null : lineValue(marketKey, submarket),
                outcomes, issues, book.toString());
    }

    private static EuropeanOddsPoint point(JsonNode node, boolean opening) {
        if (node == null || !node.isObject()) return null;
        BigDecimal odds = decimal(node.get("odds"));
        String timestamp = text(node, "timestamp");
        if (odds == null || odds.compareTo(BigDecimal.ONE) <= 0 || timestamp.isBlank()) return null;
        // Historical timestamps have no offset in the source JSON. Do not assume UTC.
        return new EuropeanOddsPoint(odds, timestamp, "", null, opening, false);
    }

    private static List<String> outcomeKeys(OddsMarketType type) {
        return switch (type) {
            case ONE_X_TWO -> List.of("1", "X", "2");
            case OVER_UNDER -> List.of("OVER", "UNDER");
            case ASIAN_HANDICAP -> List.of("TEAM1_HANDICAP", "TEAM2_HANDICAP");
            default -> List.of();
        };
    }

    private static Map<String, String> rawOutcomeKeys(OddsMarketType type) {
        return switch (type) {
            case ONE_X_TWO -> Map.of("1", "1", "X", "X", "2", "2");
            case OVER_UNDER -> Map.of("OVER", "odds_over", "UNDER", "odds_under");
            case ASIAN_HANDICAP -> Map.of(
                    "TEAM1_HANDICAP", "team1_handicap", "TEAM2_HANDICAP", "team2_handicap");
            default -> Map.of();
        };
    }

    private static OddsMarketType marketType(String key) {
        String normalized = key.toLowerCase(Locale.ROOT);
        if (normalized.startsWith("over_under")) return OddsMarketType.OVER_UNDER;
        if (normalized.startsWith("asian_handicap")) return OddsMarketType.ASIAN_HANDICAP;
        if (normalized.startsWith("1x2")) return OddsMarketType.ONE_X_TWO;
        return OddsMarketType.UNKNOWN;
    }

    private static OddsPeriod period(String value) {
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "fulltime", "full_time", "full time" -> OddsPeriod.FULL_TIME;
            case "firsthalf", "first_half", "1st half", "first half" -> OddsPeriod.FIRST_HALF;
            default -> OddsPeriod.UNKNOWN;
        };
    }

    private static BigDecimal lineValue(String marketKey, String submarket) {
        Matcher matcher = LINE_PATTERN.matcher(submarket == null || submarket.isBlank()
                ? marketKey : submarket);
        if (!matcher.find()) return null;
        try {
            return new BigDecimal(matcher.group(1).replace('_', '.'));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static BigDecimal decimal(JsonNode node) {
        if (node == null || node.isNull()) return null;
        String value = node.asText("").trim();
        if (value.isBlank()) return null;
        try {
            return new BigDecimal(value);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static boolean validBlockedOutcomes(JsonNode node, List<String> expected,
            Map<String, String> rawKeys) {
        if (!node.isArray()) return false;
        for (JsonNode value : node) {
            if (!value.isTextual() || value.asText().isBlank()) return false;
            String key = value.asText();
            boolean recognized = expected.stream().anyMatch(item -> item.equalsIgnoreCase(key))
                    || rawKeys.values().stream().anyMatch(item -> item.equalsIgnoreCase(key));
            if (!recognized) return false;
        }
        return true;
    }

    private static boolean containsText(JsonNode node, String expected) {
        if (node == null || !node.isArray()) return false;
        for (JsonNode value : node) if (expected.equalsIgnoreCase(value.asText())) return true;
        return false;
    }

    private static String bookmakerKey(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
    }

    private static String fragmentId(String link) {
        if (link == null) return "";
        int hash = link.lastIndexOf('#');
        return hash < 0 || hash == link.length() - 1 ? "" : link.substring(hash + 1);
    }

    private static String text(JsonNode node, String key) {
        JsonNode value = node.get(key);
        return value == null || value.isNull() ? "" : value.asText("");
    }

    private static String firstText(JsonNode node, String... keys) {
        for (String key : keys) {
            String value = text(node, key);
            if (!value.isBlank()) return value;
        }
        return "";
    }
}
