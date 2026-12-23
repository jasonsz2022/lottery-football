package com.eason.worldcup.integration.oddsharvester;

import java.time.LocalDate;
import java.time.Month;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Offline validator for a declared football-data.co.uk rolling-window artifact inventory.
 *
 * <p>This proves that every artifact in an independently reviewed season/division
 * inventory was supplied, hash-checked and parsed. It deliberately does NOT claim
 * that the publisher's public archive is complete or that the inventory itself is
 * publisher-authenticated. Such proof requires a separate source-of-truth review.</p>
 */
public final class FootballDataUkH2HWindowCompletenessValidator {
    private final FootballDataUkH2HArtifactAdapter adapter;

    public FootballDataUkH2HWindowCompletenessValidator() {
        this(new FootballDataUkH2HArtifactAdapter());
    }

    FootballDataUkH2HWindowCompletenessValidator(FootballDataUkH2HArtifactAdapter adapter) {
        this.adapter = Objects.requireNonNull(adapter, "adapter");
    }

    public record InventoryAttestation(
            String inventoryVersion,
            String evidenceReference,
            String verifier,
            List<String> requiredDivisions) {
        public InventoryAttestation {
            requireText(inventoryVersion, "inventoryVersion");
            requireText(evidenceReference, "evidenceReference");
            requireText(verifier, "verifier");
            if (requiredDivisions == null || requiredDivisions.isEmpty()) {
                throw reject("REQUIRED_DIVISION_INVENTORY_EMPTY");
            }
            requiredDivisions = List.copyOf(requiredDivisions);
            if (requiredDivisions.stream().anyMatch(v -> v == null || !v.matches("[A-Z][A-Z0-9]{0,2}"))
                    || new HashSet<>(requiredDivisions).size() != requiredDivisions.size()) {
                throw reject("REQUIRED_DIVISION_INVENTORY_INVALID_OR_DUPLICATE");
            }
        }
    }

    public record ArtifactInput(
            FootballDataUkH2HArtifactAdapter.ArtifactDescriptor descriptor,
            byte[] bytes) {
        public ArtifactInput {
            Objects.requireNonNull(descriptor, "descriptor");
            bytes = bytes == null ? null : bytes.clone();
            if (bytes == null) throw reject("REQUIRED_ARTIFACT_BYTES_MISSING");
        }
        @Override public byte[] bytes() { return bytes.clone(); }
    }

    public record ArtifactCoverage(String seasonCode, String divisionCode, String sha256,
            String archiveReference, int parsedMatchCount) { }

    public record WindowResult(
            LocalDate windowStartInclusive,
            LocalDate windowEndExclusive,
            List<String> expectedSeasonCodes,
            List<String> requiredDivisions,
            List<ArtifactCoverage> artifacts,
            List<FootballDataUkH2HArtifactAdapter.SourceMatch> matches,
            String inventoryVersion,
            String inventoryEvidenceReference,
            String inventoryVerifier,
            boolean publisherCompletenessVerified,
            String status) {
        public WindowResult {
            expectedSeasonCodes = List.copyOf(expectedSeasonCodes);
            requiredDivisions = List.copyOf(requiredDivisions);
            artifacts = List.copyOf(artifacts);
            matches = List.copyOf(matches);
        }
    }

    public WindowResult validate(
            LocalDate windowStartInclusive,
            LocalDate windowEndExclusive,
            InventoryAttestation inventory,
            List<ArtifactInput> suppliedArtifacts) {
        Objects.requireNonNull(windowStartInclusive, "windowStartInclusive");
        Objects.requireNonNull(windowEndExclusive, "windowEndExclusive");
        Objects.requireNonNull(inventory, "inventory");
        if (!windowStartInclusive.isBefore(windowEndExclusive)) throw reject("HISTORY_WINDOW_INVALID");
        if (suppliedArtifacts == null) throw reject("ARTIFACT_INVENTORY_MISSING");

        List<String> seasons = expectedSeasonCodes(windowStartInclusive, windowEndExclusive);
        Set<String> expected = new LinkedHashSet<>();
        for (String season : seasons) {
            for (String division : inventory.requiredDivisions()) expected.add(key(season, division));
        }

        Set<String> seen = new HashSet<>();
        List<ArtifactCoverage> coverage = new ArrayList<>();
        List<FootballDataUkH2HArtifactAdapter.SourceMatch> matches = new ArrayList<>();
        Set<String> semanticMatches = new HashSet<>();

        for (ArtifactInput input : suppliedArtifacts) {
            if (input == null) throw reject("ARTIFACT_INVENTORY_CONTAINS_NULL");
            var descriptor = input.descriptor();
            String artifactKey = key(descriptor.seasonCode(), descriptor.divisionCode());
            if (!expected.contains(artifactKey)) throw reject("UNEXPECTED_SEASON_DIVISION_ARTIFACT");
            if (!seen.add(artifactKey)) throw reject("DUPLICATE_SEASON_DIVISION_ARTIFACT");
            List<FootballDataUkH2HArtifactAdapter.SourceMatch> parsed = adapter.parse(
                    descriptor, input.bytes(), windowStartInclusive, windowEndExclusive);
            for (var match : parsed) {
                String semantic = match.date() + "|" + normalize(match.homeTeamName())
                        + "|" + normalize(match.awayTeamName());
                if (!semanticMatches.add(semantic)) throw reject("DUPLICATE_MATCH_ACROSS_ARTIFACTS");
                matches.add(match);
            }
            coverage.add(new ArtifactCoverage(descriptor.seasonCode(), descriptor.divisionCode(),
                    descriptor.expectedSha256().toLowerCase(java.util.Locale.ROOT),
                    descriptor.archiveReference(), parsed.size()));
        }

        if (!seen.equals(expected)) {
            Set<String> missing = new LinkedHashSet<>(expected);
            missing.removeAll(seen);
            throw reject("REQUIRED_ARTIFACTS_MISSING:" + String.join(",", missing));
        }

        coverage.sort(Comparator.comparing(ArtifactCoverage::seasonCode)
                .thenComparing(ArtifactCoverage::divisionCode));
        matches.sort(Comparator.comparing(FootballDataUkH2HArtifactAdapter.SourceMatch::date)
                .thenComparing(FootballDataUkH2HArtifactAdapter.SourceMatch::sourceFixtureId));
        return new WindowResult(windowStartInclusive, windowEndExclusive, seasons,
                inventory.requiredDivisions(), coverage, matches, inventory.inventoryVersion(),
                inventory.evidenceReference(), inventory.verifier(), false,
                "DECLARED_INVENTORY_COVERED_NOT_PUBLISHER_ATTESTED");
    }

    /** Season code YYYY denotes the season beginning 1 August of YYYY-1. */
    static List<String> expectedSeasonCodes(LocalDate from, LocalDate toExclusive) {
        List<String> result = new ArrayList<>();
        int endYear = from.getMonth().compareTo(Month.AUGUST) >= 0
                ? from.getYear() + 1 : from.getYear();
        while (LocalDate.of(endYear - 1, Month.AUGUST, 1).isBefore(toExclusive)) {
            LocalDate seasonEnd = LocalDate.of(endYear, Month.AUGUST, 1);
            if (seasonEnd.isAfter(from)) result.add(String.format(java.util.Locale.ROOT, "%04d", endYear));
            endYear++;
        }
        if (result.isEmpty()) throw reject("NO_SEASON_INTERSECTS_WINDOW");
        return List.copyOf(result);
    }

    private static String key(String season, String division) { return season + "/" + division; }
    private static String normalize(String value) {
        return value.trim().toLowerCase(java.util.Locale.ROOT).replaceAll("\\s+", " ");
    }
    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(field + " must not be blank");
    }
    private static IllegalArgumentException reject(String reason) { return new IllegalArgumentException(reason); }
}
