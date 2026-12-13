package com.eason.worldcup.integration.oddsharvester.historical;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Parses archived ESPN scoreboard payloads into provider-scoped historical
 * fixture evidence. It deliberately does not infer identity from team names,
 * aliases, current schedules, or competition context.
 */
public final class HistoricalEspnIdentityEvidenceParser {

    private static final String PROVIDER = "ESPN";

    private final ObjectMapper objectMapper;

    public HistoricalEspnIdentityEvidenceParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * Returns evidence keyed by the exact ESPN event ID. The returned IDs are
     * provider-scoped team IDs, not canonical application team IDs.
     *
     * @throws IllegalArgumentException when the payload is malformed,
     *                                  incomplete, or contains duplicate events
     */
    public Map<String, Evidence> parse(String rawPayload) {
        if (rawPayload == null || rawPayload.isBlank()) {
            throw new IllegalArgumentException("ESPN evidence payload must not be blank");
        }

        final JsonNode root;
        try {
            root = objectMapper.readTree(rawPayload);
        } catch (Exception ex) {
            throw new IllegalArgumentException("Invalid ESPN evidence JSON", ex);
        }

        JsonNode events = root.path("events");
        if (!events.isArray()) {
            throw new IllegalArgumentException("ESPN evidence payload must contain an events array");
        }

        String payloadSha256 = sha256(rawPayload);
        Map<String, Evidence> evidenceByEventId = new LinkedHashMap<>();
        for (JsonNode event : events) {
            Evidence evidence = parseEvent(event, payloadSha256);
            if (evidenceByEventId.putIfAbsent(evidence.eventId(), evidence) != null) {
                throw new IllegalArgumentException("Duplicate ESPN event ID in evidence payload: "
                        + evidence.eventId());
            }
        }
        return Collections.unmodifiableMap(evidenceByEventId);
    }

    private Evidence parseEvent(JsonNode event, String payloadSha256) {
        String eventId = text(event, "id");
        if (eventId.isBlank()) {
            throw new IllegalArgumentException("ESPN event is missing its exact event ID");
        }

        String dateValue = text(event, "date");
        if (dateValue.isBlank()) {
            throw new IllegalArgumentException("ESPN event " + eventId + " is missing its date");
        }

        final LocalDate eventDate;
        try {
            eventDate = OffsetDateTime.parse(dateValue).toLocalDate();
        } catch (Exception ex) {
            throw new IllegalArgumentException("Invalid ESPN event date for event " + eventId, ex);
        }

        JsonNode competitions = event.path("competitions");
        if (!competitions.isArray() || competitions.size() != 1) {
            throw new IllegalArgumentException("ESPN event " + eventId
                    + " must contain exactly one competition for identity evidence");
        }
        JsonNode competitors = competitions.get(0).path("competitors");
        if (!competitors.isArray() || competitors.size() != 2) {
            throw new IllegalArgumentException("ESPN event " + eventId
                    + " must contain exactly two competitors");
        }

        String homeTeamId = null;
        String awayTeamId = null;
        for (JsonNode competitor : competitors) {
            String side = text(competitor, "homeAway");
            String teamId = text(competitor.path("team"), "id");
            if (teamId.isBlank()) {
                teamId = text(competitor, "id");
            }
            if (teamId.isBlank()) {
                throw new IllegalArgumentException("ESPN event " + eventId
                        + " contains a competitor without a team ID");
            }
            if ("home".equalsIgnoreCase(side)) {
                if (homeTeamId != null) {
                    throw new IllegalArgumentException("ESPN event " + eventId
                            + " contains duplicate home competitors");
                }
                homeTeamId = teamId;
            } else if ("away".equalsIgnoreCase(side)) {
                if (awayTeamId != null) {
                    throw new IllegalArgumentException("ESPN event " + eventId
                            + " contains duplicate away competitors");
                }
                awayTeamId = teamId;
            } else {
                throw new IllegalArgumentException("ESPN event " + eventId
                        + " contains a competitor without a valid homeAway value");
            }
        }

        if (homeTeamId == null || awayTeamId == null || homeTeamId.equals(awayTeamId)) {
            throw new IllegalArgumentException("ESPN event " + eventId
                    + " does not provide two distinct, oriented team IDs");
        }

        return new Evidence(
                PROVIDER,
                eventId,
                homeTeamId,
                awayTeamId,
                eventDate,
                payloadSha256);
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isMissingNode() || value.isNull() ? "" : value.asText("").trim();
    }

    private String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(digest.length * 2);
            for (byte item : digest) {
                result.append(String.format("%02x", item & 0xff));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }

    public record Evidence(
            String provider,
            String eventId,
            String homeTeamProviderId,
            String awayTeamProviderId,
            LocalDate eventDate,
            String sourcePayloadSha256) {
    }
}
