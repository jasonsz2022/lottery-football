package com.eason.worldcup.integration.oddsharvester;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Read-only adapter for OddsHarvester JSON. The original JSON node is retained
 * unchanged (as serialized JSON) so source fields are never silently discarded.
 */
@Component
public class OddsHarvesterJsonAdapter {
    private final ObjectMapper mapper;

    public OddsHarvesterJsonAdapter(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public List<MatchOdds> read(Path path) throws IOException {
        return parse(mapper.readTree(path.toFile()));
    }

    public List<MatchOdds> parse(JsonNode root) {
        if (root == null || !root.isArray()) {
            throw new IllegalArgumentException("OddsHarvester root must be a JSON array");
        }
        List<MatchOdds> matches = new ArrayList<>();
        for (JsonNode match : root) {
            if (!match.isObject()) {
                throw new IllegalArgumentException("Every OddsHarvester match must be an object");
            }
            String home = text(match, "home_team");
            String away = text(match, "away_team");
            String date = firstText(match, "match_date", "kickoff", "kickoff_utc");
            String league = firstText(match, "league_name", "league", "tournament");
            JsonNode market = match.has("1x2_market") ? match.get("1x2_market") : match.get("markets");
            List<BookmakerOdds> bookmakers = new ArrayList<>();
            if (market != null && market.isArray()) {
                for (JsonNode book : market) {
                    if (!book.isObject()) continue;
                    String name = firstText(book, "bookmaker_name", "name");
                    String homeOdds = firstText(book, "1", "home");
                    String drawOdds = firstText(book, "X", "draw");
                    String awayOdds = firstText(book, "2", "away");
                    bookmakers.add(new BookmakerOdds(name, homeOdds, drawOdds, awayOdds,
                            book.path("blocked_outcomes").toString(), book.toString()));
                }
            }
            matches.add(new MatchOdds(
                    text(match, "match_link"), text(match, "event_id"),
                    home, away, date, league, firstText(match, "scraped_at_utc", "scraped_at"),
                    bookmakers, match.toString()));
        }
        return List.copyOf(matches);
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

    public record MatchOdds(
            String matchLink, String eventId, String homeTeam, String awayTeam,
            String kickoff, String league, String collectedAt, List<BookmakerOdds> bookmakers, String rawJson) {
        public MatchOdds {
            bookmakers = List.copyOf(bookmakers);
        }
    }

    public record BookmakerOdds(
            String bookmaker, String home, String draw, String away,
            String blockedOutcomesJson, String rawJson) { }
}
