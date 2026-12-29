package com.eason.worldcup.integration.oddsharvester;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Fail-closed coordinator for complete rolling 24-month football-data.co.uk
 * H2H source windows. It proves reviewed inventory coverage and verifies every
 * expected season/division artifact before exposing an aggregate projection.
 *
 * <p>This stage intentionally does not create an ImportResult or window
 * manifest. The importer integration must consume this capability in a
 * separate, audited step.</p>
 */
public final class FootballDataUkH2HWindowCoordinator {
    public record ArtifactInput(
            FootballDataUkH2HSourceEvidenceVerifier.VerifiedArtifactEvidence evidence,
            FootballDataUkH2HArtifactAdapter.ArtifactDescriptor descriptor,
            byte[] artifactBytes,
            List<FootballDataUkH2HArtifactAdapter.CanonicalFixtureBinding> canonicalBindings) {
        public ArtifactInput {
            Objects.requireNonNull(evidence, "evidence");
            Objects.requireNonNull(descriptor, "descriptor");
            Objects.requireNonNull(artifactBytes, "artifactBytes");
            Objects.requireNonNull(canonicalBindings, "canonicalBindings");
            artifactBytes = artifactBytes.clone();
            canonicalBindings = List.copyOf(canonicalBindings);
        }
        @Override public byte[] artifactBytes() { return artifactBytes.clone(); }
    }

    /** Unforgeable aggregate capability minted only after full inventory coverage succeeds. */
    public static final class VerifiedWindowProjection {
        private final Object trustAnchor;
        private final FootballDataUkH2HInventoryRegistryLoader.VerifiedInventoryEvidence inventoryEvidence;
        private final LocalDate windowStartInclusive;
        private final LocalDate windowEndExclusive;
        private final String currentFixtureId;
        private final String competitionId;
        private final String homeTeamId;
        private final String awayTeamId;
        private final List<FootballDataUkTrustedH2HImportBridge.VerifiedArtifactProjection> artifacts;
        private final List<TrustedH2HHistoryImporter.SourceResult> results;

        private VerifiedWindowProjection(
                Object trustAnchor,
                FootballDataUkH2HInventoryRegistryLoader.VerifiedInventoryEvidence inventoryEvidence,
                LocalDate windowStartInclusive,
                LocalDate windowEndExclusive,
                String currentFixtureId,
                String competitionId,
                String homeTeamId,
                String awayTeamId,
                List<FootballDataUkTrustedH2HImportBridge.VerifiedArtifactProjection> artifacts,
                List<TrustedH2HHistoryImporter.SourceResult> results) {
            this.trustAnchor = trustAnchor;
            this.inventoryEvidence = inventoryEvidence;
            this.windowStartInclusive = windowStartInclusive;
            this.windowEndExclusive = windowEndExclusive;
            this.currentFixtureId = currentFixtureId;
            this.competitionId = competitionId;
            this.homeTeamId = homeTeamId;
            this.awayTeamId = awayTeamId;
            this.artifacts = List.copyOf(artifacts);
            this.results = List.copyOf(results);
        }

        public FootballDataUkH2HInventoryRegistryLoader.VerifiedInventoryEvidence inventoryEvidence() {
            return inventoryEvidence;
        }
        public LocalDate windowStartInclusive() { return windowStartInclusive; }
        public LocalDate windowEndExclusive() { return windowEndExclusive; }
        boolean matchesFixture(HeadToHeadOpeningOddsAnalyzer.Fixture fixture) {
            return fixture != null && currentFixtureId.equals(fixture.fixtureId())
                    && competitionId.equals(fixture.competitionId())
                    && homeTeamId.equals(fixture.homeTeamId()) && awayTeamId.equals(fixture.awayTeamId());
        }
        public List<FootballDataUkTrustedH2HImportBridge.VerifiedArtifactProjection> artifacts() {
            return artifacts;
        }
        public List<TrustedH2HHistoryImporter.SourceResult> results() { return results; }
        private boolean wasMintedBy(Object expectedTrustAnchor) {
            return trustAnchor == expectedTrustAnchor;
        }
    }

    private final Object trustAnchor = new Object();
    private final FootballDataUkH2HInventoryRegistryLoader inventoryLoader;
    private final FootballDataUkTrustedH2HImportBridge bridge;

    public FootballDataUkH2HWindowCoordinator(
            FootballDataUkH2HInventoryRegistryLoader inventoryLoader,
            FootballDataUkTrustedH2HImportBridge bridge) {
        this.inventoryLoader = Objects.requireNonNull(inventoryLoader, "inventoryLoader");
        this.bridge = Objects.requireNonNull(bridge, "bridge");
    }

    public VerifiedWindowProjection verifyAndProjectWindow(
            FootballDataUkH2HInventoryRegistryLoader.VerifiedInventoryEvidence inventoryEvidence,
            HeadToHeadOpeningOddsAnalyzer.Fixture current,
            List<ArtifactInput> artifactInputs) {
        if (!inventoryLoader.owns(inventoryEvidence)) {
            throw reject("VERIFIED_INVENTORY_TRUST_ROOT_MISMATCH");
        }
        if (current == null || current.date() == null || blank(current.fixtureId())
                || blank(current.competitionId()) || blank(current.homeTeamId())
                || blank(current.awayTeamId()) || current.homeTeamId().equals(current.awayTeamId())) {
            throw reject("CURRENT_FIXTURE_IDENTITY_INVALID");
        }
        if (artifactInputs == null) throw reject("INVENTORY_ARTIFACT_INPUTS_REQUIRED");

        LocalDate from = current.date().minusMonths(24);
        LocalDate to = current.date();
        List<String> expectedKeys = expectedArtifactKeys(
                inventoryEvidence.registry(), bridge.sourceIdentityRegistry(), current.competitionId(), from, to);
        if (expectedKeys.isEmpty()) throw reject("INVENTORY_WINDOW_COVERAGE_MISSING");

        Map<String, ArtifactInput> supplied = new HashMap<>();
        for (ArtifactInput input : artifactInputs) {
            if (input == null) throw reject("INVENTORY_ARTIFACT_INPUT_NULL");
            var descriptor = input.descriptor();
            String key = key(descriptor.seasonCode(), descriptor.divisionCode());
            if (!expectedKeys.contains(key)) throw reject("INVENTORY_ARTIFACT_NOT_EXPECTED");
            if (supplied.putIfAbsent(key, input) != null) throw reject("INVENTORY_ARTIFACT_DUPLICATE");
        }
        for (String key : expectedKeys) {
            if (!supplied.containsKey(key)) throw reject("INVENTORY_ARTIFACT_MISSING");
        }
        if (supplied.size() != expectedKeys.size()) throw reject("INVENTORY_ARTIFACT_SET_MISMATCH");

        List<FootballDataUkTrustedH2HImportBridge.VerifiedArtifactProjection> projections =
                new ArrayList<>();
        List<TrustedH2HHistoryImporter.SourceResult> aggregateResults = new ArrayList<>();
        Set<String> sourceRecordIds = new HashSet<>();
        Set<String> fixtureIds = new HashSet<>();

        for (String key : expectedKeys) {
            ArtifactInput input = supplied.get(key);
            var seasonInventory = inventoryEvidence.registry().seasons().stream()
                    .filter(season -> season.seasonCode().equals(input.descriptor().seasonCode()))
                    .findFirst()
                    .orElseThrow(() -> reject("INVENTORY_ARTIFACT_SEASON_MISSING"));
            if (!seasonInventory.divisions().contains(input.descriptor().divisionCode())) {
                throw reject("INVENTORY_ARTIFACT_DIVISION_MISSING");
            }
            var projection = bridge.verifyAndProjectArtifact(
                    input.evidence(), input.descriptor(), input.artifactBytes(), current,
                    input.canonicalBindings(), seasonInventory.seasonStartInclusive(),
                    seasonInventory.seasonEndExclusive());
            if (!bridge.owns(projection)) throw reject("ARTIFACT_PROJECTION_TRUST_ROOT_MISMATCH");
            int expectedCount = requiredExpectedPlayedMatchCount(seasonInventory, input.descriptor().divisionCode());
            int actualCount = bridge.countPlayedMatches(input.descriptor(), input.artifactBytes(),
                    seasonInventory.seasonStartInclusive(), seasonInventory.seasonEndExclusive());
            validateExpectedPlayedMatchCount(expectedCount, actualCount);
            String expectedSetDigest = requiredExpectedPlayedMatchSetSha256(
                    seasonInventory, input.descriptor().divisionCode());
            String actualSetDigest = bridge.playedMatchSetSha256(input.descriptor(), input.artifactBytes(),
                    seasonInventory.seasonStartInclusive(), seasonInventory.seasonEndExclusive());
            validateExpectedPlayedMatchSetSha256(expectedSetDigest, actualSetDigest);
            for (var result : projection.results()) {
                if (result == null || !sourceRecordIds.add(result.sourceRecordId())
                        || !fixtureIds.add(result.fixtureId())) {
                    throw reject("INVENTORY_WINDOW_RESULT_DUPLICATE");
                }
                aggregateResults.add(result);
            }
            projections.add(projection);
        }

        return new VerifiedWindowProjection(
                trustAnchor, inventoryEvidence, from, to, current.fixtureId(), current.competitionId(),
                current.homeTeamId(), current.awayTeamId(), projections, aggregateResults);
    }

    public boolean owns(VerifiedWindowProjection projection) {
        return projection != null && projection.wasMintedBy(trustAnchor);
    }

    boolean ownsAllArtifactProjections(VerifiedWindowProjection projection) {
        return owns(projection) && !projection.artifacts().isEmpty()
                && projection.artifacts().stream().allMatch(bridge::owns);
    }

    /**
     * Generic season-calendar coverage helper. Runtime window coordination uses
     * the competition-scoped overload below, which also requires verified
     * source-identity mappings for the target competition.
     */
    static List<String> expectedArtifactKeys(
            FootballDataUkH2HInventoryRegistry registry,
            LocalDate windowStartInclusive,
            LocalDate windowEndExclusive) {
        Objects.requireNonNull(registry, "registry");
        if (registry.isEmpty()) throw reject("INVENTORY_SEASONS_EMPTY");
        if (windowStartInclusive == null || windowEndExclusive == null
                || !windowStartInclusive.isBefore(windowEndExclusive)) {
            throw reject("HISTORY_WINDOW_INVALID");
        }

        List<FootballDataUkH2HInventoryRegistry.SeasonInventory> seasons =
                new ArrayList<>(registry.seasons());
        seasons.sort(Comparator.comparing(
                FootballDataUkH2HInventoryRegistry.SeasonInventory::seasonStartInclusive));

        LocalDate coveredUntil = windowStartInclusive;
        List<String> expected = new ArrayList<>();
        for (var season : seasons) {
            if (!season.seasonStartInclusive().isBefore(windowEndExclusive)
                    || !windowStartInclusive.isBefore(season.seasonEndExclusive())) {
                continue;
            }
            if (season.seasonStartInclusive().isAfter(coveredUntil)) {
                // An uncovered prefix means the reviewed inventory starts too late;
                // a gap after coverage has begun is an internal calendar discontinuity.
                throw reject(expected.isEmpty()
                        ? "INVENTORY_WINDOW_COVERAGE_INCOMPLETE"
                        : "INVENTORY_WINDOW_DATE_GAP");
            }
            if (season.seasonEndExclusive().isAfter(coveredUntil)) {
                coveredUntil = season.seasonEndExclusive();
            }
            for (String division : season.divisions()) {
                expected.add(key(season.seasonCode(), division));
            }
        }
        if (expected.isEmpty() || coveredUntil.isBefore(windowEndExclusive)) {
            throw reject("INVENTORY_WINDOW_COVERAGE_INCOMPLETE");
        }
        return List.copyOf(expected);
    }

    /**
     * Enumerates only artifacts whose independently reviewed competition mapping
     * covers the complete portion of the rolling window intersecting that season.
     * Other divisions in a global Inventory are not incorrectly required for this
     * fixture, while any date without target-competition coverage still fails closed.
     */
    static List<String> expectedArtifactKeys(
            FootballDataUkH2HInventoryRegistry registry,
            FootballDataUkH2HSourceIdentityRegistry sourceIdentityRegistry,
            String canonicalCompetitionId,
            LocalDate windowStartInclusive,
            LocalDate windowEndExclusive) {
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(sourceIdentityRegistry, "sourceIdentityRegistry");
        if (registry.isEmpty()) throw reject("INVENTORY_SEASONS_EMPTY");
        if (blank(canonicalCompetitionId) || windowStartInclusive == null || windowEndExclusive == null
                || !windowStartInclusive.isBefore(windowEndExclusive)) {
            throw reject("HISTORY_WINDOW_INVALID");
        }

        List<FootballDataUkH2HInventoryRegistry.SeasonInventory> seasons =
                new ArrayList<>(registry.seasons());
        seasons.sort(Comparator.comparing(
                FootballDataUkH2HInventoryRegistry.SeasonInventory::seasonStartInclusive));

        LocalDate coveredUntil = windowStartInclusive;
        List<String> expected = new ArrayList<>();
        for (var season : seasons) {
            if (!season.seasonStartInclusive().isBefore(windowEndExclusive)
                    || !windowStartInclusive.isBefore(season.seasonEndExclusive())) {
                continue;
            }
            LocalDate overlapStart = season.seasonStartInclusive().isAfter(windowStartInclusive)
                    ? season.seasonStartInclusive() : windowStartInclusive;
            LocalDate overlapEnd = season.seasonEndExclusive().isBefore(windowEndExclusive)
                    ? season.seasonEndExclusive() : windowEndExclusive;
            List<String> matchingDivisions = season.divisions().stream()
                    .filter(division -> sourceIdentityRegistry.mapsCompetitionForWindow(
                            season.seasonCode(), division, canonicalCompetitionId, overlapStart, overlapEnd))
                    .toList();
            if (matchingDivisions.isEmpty()) {
                throw reject(expected.isEmpty()
                        ? "INVENTORY_WINDOW_COMPETITION_COVERAGE_INCOMPLETE"
                        : "INVENTORY_WINDOW_COMPETITION_DATE_GAP");
            }
            if (overlapStart.isAfter(coveredUntil)) {
                throw reject(expected.isEmpty()
                        ? "INVENTORY_WINDOW_COMPETITION_COVERAGE_INCOMPLETE"
                        : "INVENTORY_WINDOW_COMPETITION_DATE_GAP");
            }
            for (String division : matchingDivisions) {
                expected.add(key(season.seasonCode(), division));
            }
            if (overlapEnd.isAfter(coveredUntil)) coveredUntil = overlapEnd;
        }
        if (expected.isEmpty() || coveredUntil.isBefore(windowEndExclusive)) {
            throw reject("INVENTORY_WINDOW_COMPETITION_COVERAGE_INCOMPLETE");
        }
        return List.copyOf(expected);
    }

    static int requiredExpectedPlayedMatchCount(
            FootballDataUkH2HInventoryRegistry.SeasonInventory season, String division) {
        Integer count = season.expectedPlayedMatchCount(division);
        if (count == null) throw reject("INVENTORY_EXPECTED_PLAYED_MATCH_COUNT_MISSING");
        return count;
    }

    static void validateExpectedPlayedMatchCount(int expected, int actual) {
        if (expected < 0 || actual < 0 || expected != actual) {
            throw reject("INVENTORY_PLAYED_MATCH_COUNT_MISMATCH");
        }
    }

    static String requiredExpectedPlayedMatchSetSha256(
            FootballDataUkH2HInventoryRegistry.SeasonInventory season, String division) {
        String digest = season.expectedPlayedMatchSetSha256(division);
        if (digest == null) throw reject("INVENTORY_EXPECTED_PLAYED_MATCH_SET_DIGEST_MISSING");
        return digest;
    }

    static void validateExpectedPlayedMatchSetSha256(String expected, String actual) {
        if (expected == null || !expected.matches("(?i)[0-9a-f]{64}")) {
            throw reject("INVENTORY_EXPECTED_PLAYED_MATCH_SET_DIGEST_INVALID");
        }
        if (actual == null || !actual.matches("(?i)[0-9a-f]{64}")
                || !expected.equalsIgnoreCase(actual)) {
            throw reject("INVENTORY_PLAYED_MATCH_SET_DIGEST_MISMATCH");
        }
    }

    private static String key(String seasonCode, String divisionCode) {
        return seasonCode + "/" + divisionCode;
    }
    private static boolean blank(String value) { return value == null || value.isBlank(); }
    private static IllegalArgumentException reject(String reason) {
        return new IllegalArgumentException(reason);
    }
}
