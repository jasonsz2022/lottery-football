package com.eason.worldcup.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Offline parser for already-archived ESPN scoreboard payloads.
 * It extracts provider evidence only; it never resolves canonical team identities.
 */
public final class HistoricalEspnIdentityEvidenceParser {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    public List<Evidence> parse(String rawPayload) throws IOException {
        if (rawPayload == null || rawPayload.isBlank()) {
            throw new IOException("ESPN payload is empty");
        }
        JsonNode root = MAPPER.readTree(rawPayload);
        JsonNode events = root == null ? null : root.get("events");
        if (events == null || !events.isArray()) {
            throw new IOException("ESPN payload must contain an events array");
        }

        String payloadSha256 = sha256(rawPayload);
        List<Evidence> result = new ArrayList<>();
        Set<String> eventIds = new HashSet<>();
        for (JsonNode event : events) {
            Evidence evidence = parseEvent(event, payloadSha256);
            if (!eventIds.add(evidence.eventId())) {
                throw new IOException("Duplicate ESPN event ID: " + evidence.eventId());
            }
            result.add(evidence);
        }
        return List.copyOf(result);
    }

    private Evidence parseEvent(JsonNode event, String payloadSha256) throws IOException {
        String eventId = requiredText(event, "id", "event ID");
        String dateText = requiredText(event, "date", "event date");
        final LocalDate eventDate;
        try {
            eventDate = OffsetDateTime.parse(dateText).toLocalDate();
        } catch (RuntimeException ex) {
            throw new IOException("Invalid ESPN event date for " + eventId, ex);
        }

        JsonNode competitions = event.path("competitions");
        if (!competitions.isArray() || competitions.size() != 1) {
            throw new IOException("Expected exactly one competition for ESPN event " + eventId);
        }
        JsonNode competitors = competitions.get(0).path("competitors");
        if (!competitors.isArray() || competitors.size() != 2) {
            throw new IOException("Expected exactly two competitors for ESPN event " + eventId);
        }

        String homeId = null;
        String awayId = null;
        for (JsonNode competitor : competitors) {
            String orientation = text(competitor, "homeAway");
            String providerId = text(competitor.path("team"), "id");
            if (providerId.isBlank()) {
                providerId = text(competitor, "id");
            }
            if (providerId.isBlank()) {
                throw new IOException("Missing ESPN competitor team ID for event " + eventId);
            }
            if ("home".equalsIgnoreCase(orientation)) {
                if (homeId != null) {
                    throw new IOException("Duplicate home competitor for ESPN event " + eventId);
                }
                homeId = providerId;
            } else if ("away".equalsIgnoreCase(orientation)) {
                if (awayId != null) {
                    throw new IOException("Duplicate away competitor for ESPN event " + eventId);
                }
                awayId = providerId;
            } else {
                throw new IOException("Missing or invalid homeAway orientation for ESPN event " + eventId);
            }
        }
        if (homeId == null || awayId == null || homeId.equals(awayId)) {
            throw new IOException("Ambiguous ESPN competitor identity for event " + eventId);
        }
        return new Evidence(eventId, eventDate, homeId, awayId, payloadSha256);
    }

    private String requiredText(JsonNode node, String field, String label) throws IOException {
        String value = text(node, field);
        if (value.isBlank()) {
            throw new IOException("Missing ESPN " + label);
        }
        return value;
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value == null || value.isNull() ? "" : value.asText("").trim();
    }

    private String sha256(String payload) throws IOException {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(payload.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte value : digest) {
                hex.append(String.format("%02x", value & 0xff));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IOException("SHA-256 is unavailable", ex);
        }
    }

    public record Evidence(
            String eventId,
            LocalDate eventDate,
            String homeTeamProviderId,
            String awayTeamProviderId,
            String payloadSha256) {
        public Evidence {
            if (eventId == null || eventId.isBlank()
                    || eventDate == null
                    || homeTeamProviderId == null || homeTeamProviderId.isBlank()
                    || awayTeamProviderId == null || awayTeamProviderId.isBlank()
                    || homeTeamProviderId.equals(awayTeamProviderId)
                    || payloadSha256 == null || !payloadSha256.matches("[0-9a-f]{64}")) {
                throw new IllegalArgumentException("Invalid ESPN identity evidence");
            }
        }
    }
}
