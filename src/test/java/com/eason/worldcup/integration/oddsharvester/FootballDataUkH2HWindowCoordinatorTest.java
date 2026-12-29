package com.eason.worldcup.integration.oddsharvester;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FootballDataUkH2HWindowCoordinatorTest {

    @Test
    void enumeratesEveryDivisionInEverySeasonIntersectingTheRollingWindow() {
        var registry = registry(List.of(
                season("2223", "2022-08-01", "2023-08-01", "E0"),
                season("2324", "2023-08-01", "2024-08-01", "E0", "E1"),
                season("2425", "2024-08-01", "2025-08-01", "E0", "E1"),
                season("2526", "2025-08-01", "2026-08-01", "E0", "E1"),
                season("2627", "2026-08-01", "2027-08-01", "E0")));

        assertEquals(List.of(
                        "2223/E0",
                        "2324/E0", "2324/E1",
                        "2425/E0", "2425/E1",
                        "2526/E0", "2526/E1"),
                FootballDataUkH2HWindowCoordinator.expectedArtifactKeys(
                        registry, LocalDate.parse("2023-06-15"), LocalDate.parse("2026-06-15")));
    }

    @Test
    void filtersGlobalInventoryToDivisionsMappedToTheTargetCompetition() {
        var inventory = registry(List.of(
                season("2526", "2025-08-01", "2026-08-01", "E0", "E1")));
        var mappings = sourceIdentityRegistry(List.of(
                competition("2526", "E0", "league:england-premier-league",
                        "2025-08-01", "2026-08-01"),
                competition("2526", "E1", "league:england-championship",
                        "2025-08-01", "2026-08-01")));

        assertEquals(List.of("2526/E0"),
                FootballDataUkH2HWindowCoordinator.expectedArtifactKeys(
                        inventory, mappings, "league:england-premier-league",
                        LocalDate.parse("2025-09-01"), LocalDate.parse("2026-06-01")));
    }

    @Test
    void enumeratesTargetCompetitionArtifactsAcrossEverySeasonInTheRollingWindow() {
        var inventory = registry(List.of(
                season("2223", "2022-08-01", "2023-08-01", "E0", "E1"),
                season("2324", "2023-08-01", "2024-08-01", "E0", "E1"),
                season("2425", "2024-08-01", "2025-08-01", "E0", "E1"),
                season("2526", "2025-08-01", "2026-08-01", "E0", "E1")));
        var mappings = sourceIdentityRegistry(List.of(
                competition("2223", "E0", "league:england-premier-league",
                        "2022-08-01", "2023-08-01"),
                competition("2324", "E0", "league:england-premier-league",
                        "2023-08-01", "2024-08-01"),
                competition("2425", "E0", "league:england-premier-league",
                        "2024-08-01", "2025-08-01"),
                competition("2526", "E0", "league:england-premier-league",
                        "2025-08-01", "2026-08-01")));

        assertEquals(List.of("2223/E0", "2324/E0", "2425/E0", "2526/E0"),
                FootballDataUkH2HWindowCoordinator.expectedArtifactKeys(
                        inventory, mappings, "league:england-premier-league",
                        LocalDate.parse("2023-06-15"), LocalDate.parse("2026-06-15")));
    }

    @Test
    void rejectsDateGapBetweenMappedCompetitionSeasons() {
        var inventory = registry(List.of(
                season("2324", "2023-08-01", "2024-06-01", "E0"),
                season("2425", "2024-07-01", "2025-08-01", "E0")));
        var mappings = sourceIdentityRegistry(List.of(
                competition("2324", "E0", "league:england-premier-league",
                        "2023-08-01", "2024-06-01"),
                competition("2425", "E0", "league:england-premier-league",
                        "2024-07-01", "2025-08-01")));

        var error = assertThrows(IllegalArgumentException.class,
                () -> FootballDataUkH2HWindowCoordinator.expectedArtifactKeys(
                        inventory, mappings, "league:england-premier-league",
                        LocalDate.parse("2024-01-01"), LocalDate.parse("2025-01-01")));
        assertEquals("INVENTORY_WINDOW_COMPETITION_DATE_GAP", error.getMessage());
    }

    @Test
    void rejectsTargetCompetitionMappingThatStartsAfterItsSeasonWindowOverlap() {
        var inventory = registry(List.of(
                season("2526", "2025-08-01", "2026-08-01", "E0")));
        var mappings = sourceIdentityRegistry(List.of(
                competition("2526", "E0", "league:england-premier-league",
                        "2025-10-01", "2026-08-01")));

        var error = assertThrows(IllegalArgumentException.class,
                () -> FootballDataUkH2HWindowCoordinator.expectedArtifactKeys(
                        inventory, mappings, "league:england-premier-league",
                        LocalDate.parse("2025-09-01"), LocalDate.parse("2026-06-01")));
        assertEquals("INVENTORY_WINDOW_COMPETITION_COVERAGE_INCOMPLETE", error.getMessage());
    }

    @Test
    void rejectsTargetCompetitionCoverageGapInsteadOfSilentlyNarrowingWindow() {
        var inventory = registry(List.of(
                season("2526", "2025-08-01", "2026-08-01", "E0", "E1")));
        var mappings = sourceIdentityRegistry(List.of(
                competition("2526", "E1", "league:england-championship",
                        "2025-08-01", "2026-08-01")));

        var error = assertThrows(IllegalArgumentException.class,
                () -> FootballDataUkH2HWindowCoordinator.expectedArtifactKeys(
                        inventory, mappings, "league:england-premier-league",
                        LocalDate.parse("2025-09-01"), LocalDate.parse("2026-06-01")));
        assertEquals("INVENTORY_WINDOW_COMPETITION_COVERAGE_INCOMPLETE", error.getMessage());
    }

    @Test
    void rejectsAnyUncoveredDateIntervalInTheRollingWindow() {
        var registry = registry(List.of(
                season("2324", "2023-08-01", "2024-06-01", "E0"),
                season("2425", "2024-07-01", "2025-08-01", "E0")));

        var error = assertThrows(IllegalArgumentException.class,
                () -> FootballDataUkH2HWindowCoordinator.expectedArtifactKeys(
                        registry, LocalDate.parse("2024-01-01"), LocalDate.parse("2025-01-01")));
        assertEquals("INVENTORY_WINDOW_DATE_GAP", error.getMessage());
    }

    @Test
    void rejectsInventoryThatEndsBeforeTheRequestedWindow() {
        var registry = registry(List.of(
                season("2324", "2023-08-01", "2024-08-01", "E0")));

        var error = assertThrows(IllegalArgumentException.class,
                () -> FootballDataUkH2HWindowCoordinator.expectedArtifactKeys(
                        registry, LocalDate.parse("2023-06-01"), LocalDate.parse("2025-01-01")));
        assertEquals("INVENTORY_WINDOW_COVERAGE_INCOMPLETE", error.getMessage());
    }

    @Test
    void rejectsEmptyReviewedInventory() {
        var registry = registry(List.of());
        var error = assertThrows(IllegalArgumentException.class,
                () -> FootballDataUkH2HWindowCoordinator.expectedArtifactKeys(
                        registry, LocalDate.parse("2024-01-01"), LocalDate.parse("2025-01-01")));
        assertEquals("INVENTORY_SEASONS_EMPTY", error.getMessage());
    }

    @Test
    void requiresIndependentlyReviewedPlayedMatchCountForEveryDivision() {
        var missing = assertThrows(IllegalArgumentException.class,
                () -> FootballDataUkH2HWindowCoordinator.requiredExpectedPlayedMatchCount(
                        season("2526", "2025-08-01", "2026-08-01", "E0"), "E0"));
        assertEquals("INVENTORY_EXPECTED_PLAYED_MATCH_COUNT_MISSING", missing.getMessage());
        var mismatch = assertThrows(IllegalArgumentException.class,
                () -> FootballDataUkH2HWindowCoordinator.validateExpectedPlayedMatchCount(380, 379));
        assertEquals("INVENTORY_PLAYED_MATCH_COUNT_MISMATCH", mismatch.getMessage());
        assertDoesNotThrow(() ->
                FootballDataUkH2HWindowCoordinator.validateExpectedPlayedMatchCount(380, 380));
    }

    @Test
    void requiresAndComparesIndependentPlayedRowSetDigest() {
        var season = season("2526", "2025-08-01", "2026-08-01", "E0");
        var missing = assertThrows(IllegalArgumentException.class,
                () -> FootballDataUkH2HWindowCoordinator.requiredExpectedPlayedMatchSetSha256(season, "E0"));
        assertEquals("INVENTORY_EXPECTED_PLAYED_MATCH_SET_DIGEST_MISSING", missing.getMessage());

        String expected = "a".repeat(64);
        String actual = "b".repeat(64);
        var mismatch = assertThrows(IllegalArgumentException.class,
                () -> FootballDataUkH2HWindowCoordinator.validateExpectedPlayedMatchSetSha256(expected, actual));
        assertEquals("INVENTORY_PLAYED_MATCH_SET_DIGEST_MISMATCH", mismatch.getMessage());
        assertDoesNotThrow(() ->
                FootballDataUkH2HWindowCoordinator.validateExpectedPlayedMatchSetSha256(expected, expected));
    }

    private static FootballDataUkH2HSourceIdentityRegistry sourceIdentityRegistry(
            List<FootballDataUkH2HSourceIdentityRegistry.CompetitionMapping> competitions) {
        return new FootballDataUkH2HSourceIdentityRegistry(
                FootballDataUkH2HSourceIdentityRegistry.CURRENT_SCHEMA_VERSION, List.of(), competitions);
    }

    private static FootballDataUkH2HSourceIdentityRegistry.CompetitionMapping competition(
            String season, String division, String canonicalId, String from, String to) {
        var captured = java.time.Instant.parse("2025-07-01T00:00:00Z");
        var verified = java.time.Instant.parse("2025-07-02T00:00:00Z");
        return new FootballDataUkH2HSourceIdentityRegistry.CompetitionMapping(
                season, division, canonicalId,
                FootballDataUkH2HSourceIdentityRegistry.VerificationStatus.VERIFIED,
                "review:competition:" + season + ":" + division,
                captured, verified, "offline-reviewer",
                LocalDate.parse(from), LocalDate.parse(to));
    }

    private static FootballDataUkH2HInventoryRegistry registry(
            List<FootballDataUkH2HInventoryRegistry.SeasonInventory> seasons) {
        return new FootballDataUkH2HInventoryRegistry(
                FootballDataUkH2HInventoryRegistry.CURRENT_SCHEMA_VERSION,
                "test-inventory-v1", "review:offline-fixture", "test-reviewer", seasons);
    }

    private static FootballDataUkH2HInventoryRegistry.SeasonInventory season(
            String code, String start, String end, String... divisions) {
        return new FootballDataUkH2HInventoryRegistry.SeasonInventory(
                code, LocalDate.parse(start), LocalDate.parse(end), List.of(divisions));
    }
}
