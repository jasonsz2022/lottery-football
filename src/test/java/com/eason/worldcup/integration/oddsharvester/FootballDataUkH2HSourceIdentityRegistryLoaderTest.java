package com.eason.worldcup.integration.oddsharvester;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

class FootballDataUkH2HSourceIdentityRegistryLoaderTest {
    private static final String VALID = """
            {
              "schemaVersion": 1,
              "teamMappings": [
                {
                  "seasonCode": "2021",
                  "divisionCode": "E0",
                  "sourceTeamName": "Fulham",
                  "canonicalTeamId": "team:opaque-001",
                  "status": "VERIFIED",
                  "evidenceReference": "review:team-fulham-2021",
                  "evidenceCapturedAt": "2021-08-01T00:00:00Z",
                  "verifiedAt": "2021-08-02T00:00:00Z",
                  "verifier": "independent-reviewer",
                  "validFromInclusive": "2020-08-01",
                  "validToExclusive": "2021-08-01"
                }
              ],
              "competitionMappings": [
                {
                  "seasonCode": "2021",
                  "divisionCode": "E0",
                  "canonicalCompetitionId": "league:opaque-premier",
                  "status": "VERIFIED",
                  "evidenceReference": "review:competition-e0-2021",
                  "evidenceCapturedAt": "2021-08-01T00:00:00Z",
                  "verifiedAt": "2021-08-02T00:00:00Z",
                  "verifier": "independent-reviewer",
                  "validFromInclusive": "2020-08-01",
                  "validToExclusive": "2021-08-01"
                }
              ]
            }
            """;

    private FootballDataUkH2HSourceIdentityRegistryLoader load(String json) {
        return new FootballDataUkH2HSourceIdentityRegistryLoader(
                new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)),
                new ObjectMapper());
    }

    private void rejects(String code, String json) {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> load(json));
        assertEquals(code, error.getMessage());
    }

    @Test
    void loadsExactSeasonDivisionAndSourceNameMappings() {
        var registry = load(VALID).registry();
        var date = LocalDate.parse("2020-09-12");
        var team = registry.resolveTeam("2021", "E0", "Fulham", date).orElseThrow();
        var competition = registry.resolveCompetition("2021", "E0", date).orElseThrow();

        assertEquals("team:opaque-001", team.canonicalTeamId());
        assertEquals("league:opaque-premier", competition.canonicalCompetitionId());
        assertEquals(FootballDataUkH2HSourceIdentityRegistry.VerificationStatus.VERIFIED, team.status());
    }

    @Test
    void rejectsPendingTeamAndCompetitionMappingsAtLookupTime() {
        String pending = VALID.replaceFirst("\"status\": \"VERIFIED\"", "\"status\": \"PENDING\"");
        var registry = load(pending).registry();
        var date = LocalDate.parse("2020-09-12");

        assertEquals("SOURCE_IDENTITY_TEAM_MAPPING_NOT_VERIFIED",
                assertThrows(IllegalArgumentException.class,
                        () -> registry.resolveTeam("2021", "E0", "Fulham", date)).getMessage());
        assertEquals("SOURCE_IDENTITY_COMPETITION_MAPPING_NOT_VERIFIED",
                assertThrows(IllegalArgumentException.class,
                        () -> registry.resolveCompetition("2021", "E0", date)).getMessage());
    }

    @Test
    void doesNotInferNamesOrMappingsAcrossSeasonAndDivision() {
        var registry = load(VALID).registry();
        var date = LocalDate.parse("2020-09-12");

        assertTrue(registry.resolveTeam("2021", "E0", "fulham", date).isEmpty());
        assertTrue(registry.resolveTeam("2020", "E0", "Fulham", date).isEmpty());
        assertTrue(registry.resolveTeam("2021", "E1", "Fulham", date).isEmpty());
        assertTrue(registry.resolveCompetition("2021", "E1", date).isEmpty());
    }

    @Test
    void rejectsOverlappingDuplicateTeamIdentityScopes() {
        var first = new FootballDataUkH2HSourceIdentityRegistry.TeamMapping(
                "2021", "E0", "Fulham", "team:opaque-001",
                FootballDataUkH2HSourceIdentityRegistry.VerificationStatus.VERIFIED,
                "review:first", java.time.Instant.parse("2021-08-01T00:00:00Z"),
                java.time.Instant.parse("2021-08-02T00:00:00Z"), "reviewer",
                LocalDate.parse("2020-08-01"), LocalDate.parse("2021-08-01"));
        var overlapping = new FootballDataUkH2HSourceIdentityRegistry.TeamMapping(
                "2021", "E0", "Fulham", "team:opaque-002",
                FootballDataUkH2HSourceIdentityRegistry.VerificationStatus.VERIFIED,
                "review:second", java.time.Instant.parse("2021-08-01T00:00:00Z"),
                java.time.Instant.parse("2021-08-02T00:00:00Z"), "reviewer",
                LocalDate.parse("2020-09-01"), LocalDate.parse("2021-08-01"));

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> new FootballDataUkH2HSourceIdentityRegistry(
                        1, java.util.List.of(first, overlapping), java.util.List.of()));
        assertEquals("SOURCE_IDENTITY_TEAM_MAPPING_SCOPE_OVERLAP", error.getMessage());
    }

    @Test
    void rejectsVerificationTimestampBeforeEvidenceCapture() {
        String invalid = VALID.replaceFirst(
                "2021-08-02T00:00:00Z", "2021-07-31T00:00:00Z");
        rejects("SOURCE_IDENTITY_TEAM_EVIDENCE_TIME_INVALID", invalid);
    }

    @Test
    void rejectsInvalidDateRange() {
        String invalid = VALID.replaceFirst(
                "\"validToExclusive\": \"2021-08-01\"",
                "\"validToExclusive\": \"2020-08-01\"");
        rejects("SOURCE_IDENTITY_TEAM_DATE_RANGE_INVALID", invalid);
    }

    @Test
    void allowsAnEmptyProductionRegistryButLookupsFailClosed() {
        var registry = load("""
                {
                  "schemaVersion": 1,
                  "teamMappings": [],
                  "competitionMappings": []
                }
                """).registry();
        assertTrue(registry.isEmpty());
        assertTrue(registry.resolveTeam("2021", "E0", "Fulham",
                LocalDate.parse("2020-09-12")).isEmpty());
    }

    @Test
    void rejectsDuplicateJsonObjectKeysAndUnknownFields() {
        rejects("SOURCE_IDENTITY_REGISTRY_DOCUMENT_UNREADABLE", """
                {
                  "schemaVersion": 1,
                  "schemaVersion": 1,
                  "teamMappings": [],
                  "competitionMappings": []
                }
                """);
        rejects("SOURCE_IDENTITY_DOCUMENT_FIELDS_INVALID", """
                {
                  "schemaVersion": 1,
                  "teamMappings": [],
                  "competitionMappings": [],
                  "unexpected": true
                }
                """);
    }
}