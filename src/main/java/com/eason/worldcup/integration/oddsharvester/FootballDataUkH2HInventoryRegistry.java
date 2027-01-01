package com.eason.worldcup.integration.oddsharvester;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reviewed season/division inventory for football-data.co.uk H2H artifacts.
 *
 * <p>Season codes are directory identifiers and are retained verbatim.
 * Date ranges are explicitly reviewed and are never inferred from season
 * codes.</p>
 *
 * <p>Each season uses a half-open date interval:
 * [seasonStartInclusive, seasonEndExclusive).</p>
 */
public final class FootballDataUkH2HInventoryRegistry {

    public static final int CURRENT_SCHEMA_VERSION = 4;

    public record SeasonInventory(
            String seasonCode,
            LocalDate seasonStartInclusive,
            LocalDate seasonEndExclusive,
            List<String> divisions,
            Map<String, Integer> expectedPlayedMatchCounts,
            Map<String, String> expectedPlayedMatchSetSha256) {

        public SeasonInventory {
            if (seasonCode == null || !seasonCode.matches("[0-9]{4}")) {
                throw reject("INVENTORY_SEASON_CODE_INVALID");
            }

            if (seasonStartInclusive == null) {
                throw reject("INVENTORY_SEASON_START_REQUIRED");
            }

            if (seasonEndExclusive == null) {
                throw reject("INVENTORY_SEASON_END_REQUIRED");
            }

            if (!seasonStartInclusive.isBefore(seasonEndExclusive)) {
                throw reject("INVENTORY_SEASON_DATE_RANGE_INVALID");
            }

            if (divisions == null || divisions.isEmpty()) {
                throw reject("INVENTORY_SEASON_DIVISIONS_EMPTY");
            }

            // Validate elements before List.copyOf, which rejects null
            // elements with NullPointerException.
            if (divisions.stream().anyMatch(value ->
                    value == null || !value.matches("[A-Z][A-Z0-9]{0,2}"))) {
                throw reject("INVENTORY_DIVISION_CODE_INVALID");
            }

            if (new HashSet<>(divisions).size() != divisions.size()) {
                throw reject("INVENTORY_DIVISION_CODE_DUPLICATE");
            }

            // Defensive copy after validation.
            divisions = List.copyOf(divisions);
            if (expectedPlayedMatchCounts == null) {
                throw reject("INVENTORY_EXPECTED_PLAYED_MATCH_COUNTS_REQUIRED");
            }
            if (!expectedPlayedMatchCounts.isEmpty()
                    && !expectedPlayedMatchCounts.keySet().equals(new HashSet<>(divisions))) {
                throw reject("INVENTORY_EXPECTED_PLAYED_MATCH_COUNTS_DIVISION_SET_MISMATCH");
            }
            for (var entry : expectedPlayedMatchCounts.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null || entry.getValue() < 0) {
                    throw reject("INVENTORY_EXPECTED_PLAYED_MATCH_COUNT_INVALID");
                }
            }
            expectedPlayedMatchCounts = Map.copyOf(expectedPlayedMatchCounts);
            if (expectedPlayedMatchSetSha256 == null) {
                throw reject("INVENTORY_EXPECTED_PLAYED_MATCH_SET_DIGESTS_REQUIRED");
            }
            if (!expectedPlayedMatchSetSha256.isEmpty()
                    && !expectedPlayedMatchSetSha256.keySet().equals(new HashSet<>(divisions))) {
                throw reject("INVENTORY_EXPECTED_PLAYED_MATCH_SET_DIGEST_DIVISION_SET_MISMATCH");
            }
            for (var entry : expectedPlayedMatchSetSha256.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null
                        || !entry.getValue().matches("(?i)[0-9a-f]{64}")) {
                    throw reject("INVENTORY_EXPECTED_PLAYED_MATCH_SET_DIGEST_INVALID");
                }
            }
            expectedPlayedMatchSetSha256 = Map.copyOf(expectedPlayedMatchSetSha256);
        }

        /** Compatibility constructor for data-only fixtures; coordinator remains fail-closed. */
        public SeasonInventory(String seasonCode, LocalDate start, LocalDate end,
                List<String> divisions, Map<String, Integer> counts) {
            this(seasonCode, start, end, divisions, counts, Map.of());
        }

        /** Compatibility constructor for data-only fixtures; coordinator remains fail-closed. */
        public SeasonInventory(String seasonCode, LocalDate start,
                LocalDate end, List<String> divisions) {
            this(seasonCode, start, end, divisions, Map.of(), Map.of());
        }

        public Integer expectedPlayedMatchCount(String division) {
            return expectedPlayedMatchCounts.get(division);
        }

        public String expectedPlayedMatchSetSha256(String division) {
            return expectedPlayedMatchSetSha256.get(division);
        }
    }

    private final int schemaVersion;
    private final String inventoryVersion;
    private final String evidenceReference;
    private final String reviewer;
    private final List<SeasonInventory> seasons;

    FootballDataUkH2HInventoryRegistry(
            int schemaVersion,
            String inventoryVersion,
            String evidenceReference,
            String reviewer,
            List<SeasonInventory> seasons) {

        if (schemaVersion != CURRENT_SCHEMA_VERSION) {
            throw reject("INVENTORY_SCHEMA_VERSION_UNSUPPORTED");
        }

        this.inventoryVersion = requireText(
                inventoryVersion, "INVENTORY_VERSION_REQUIRED");
        this.evidenceReference = requireText(
                evidenceReference, "INVENTORY_EVIDENCE_REFERENCE_REQUIRED");
        this.reviewer = requireText(
                reviewer, "INVENTORY_REVIEWER_REQUIRED");

        if (seasons == null) {
            throw reject("INVENTORY_SEASONS_REQUIRED");
        }

        // Validate elements before List.copyOf to preserve the business
        // exception contract for null SeasonInventory entries.
        if (seasons.stream().anyMatch(season -> season == null)) {
            throw reject("INVENTORY_SEASON_REQUIRED");
        }

        // Defensive copy after validation.
        this.seasons = List.copyOf(seasons);

        Set<String> seasonCodes = new HashSet<>();

        for (SeasonInventory season : this.seasons) {
            if (!seasonCodes.add(season.seasonCode())) {
                throw reject("INVENTORY_SEASON_CODE_DUPLICATE");
            }
        }

        validateNonOverlappingDateRanges(this.seasons);

        this.schemaVersion = schemaVersion;
    }

    private static void validateNonOverlappingDateRanges(
            List<SeasonInventory> seasons) {

        List<SeasonInventory> ordered = new ArrayList<>(seasons);

        ordered.sort(Comparator.comparing(
                SeasonInventory::seasonStartInclusive));

        for (int i = 1; i < ordered.size(); i++) {
            SeasonInventory previous = ordered.get(i - 1);
            SeasonInventory current = ordered.get(i);

            if (current.seasonStartInclusive()
                    .isBefore(previous.seasonEndExclusive())) {
                throw reject("INVENTORY_SEASON_DATE_RANGES_OVERLAP");
            }
        }
    }

    public int schemaVersion() {
        return schemaVersion;
    }

    public String inventoryVersion() {
        return inventoryVersion;
    }

    public String evidenceReference() {
        return evidenceReference;
    }

    public String reviewer() {
        return reviewer;
    }

    public List<SeasonInventory> seasons() {
        return seasons;
    }

    public boolean isEmpty() {
        return seasons.isEmpty();
    }

    private static String requireText(String value, String error) {
        if (value == null || value.isBlank()) {
            throw reject(error);
        }
        return value;
    }

    private static IllegalArgumentException reject(String reason) {
        return new IllegalArgumentException(reason);
    }
}