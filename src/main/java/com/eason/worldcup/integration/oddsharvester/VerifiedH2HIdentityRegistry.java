package com.eason.worldcup.integration.oddsharvester;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/**
 * Read-only, evidence-backed identity registry for server-side H2H validation.
 *
 * Provider IDs are namespaced and never treated as canonical IDs. A source
 * fixture is eligible only when one verified fixture binding, one verified
 * competition mapping, and one verified mapping for each oriented team resolve.
 */
@Component
public final class VerifiedH2HIdentityRegistry {

    private static final String REGISTRY_RESOURCE =
            "classpath:oddsharvester/verified-h2h-identity-registry.json";

    public enum VerificationStatus { VERIFIED, PENDING, REJECTED, CONFLICT }

    public record TeamMapping(
            String provider,
            String providerTeamId,
            String canonicalTeamId,
            VerificationStatus status,
            String evidenceReference,
            Instant evidenceCapturedAt,
            Instant verifiedAt,
            String verifier,
            LocalDate validFromInclusive,
            LocalDate validToExclusive) { }

    public record CompetitionMapping(
            String provider,
            String providerCompetitionId,
            String canonicalCompetitionId,
            VerificationStatus status,
            String evidenceReference,
            Instant evidenceCapturedAt,
            Instant verifiedAt,
            String verifier,
            LocalDate validFromInclusive,
            LocalDate validToExclusive) { }

    /**
     * Binds the OddsHarvester source fixture ID to independently captured
     * provider event evidence, including exact competition and home/away IDs.
     */
    public record FixtureBinding(
            String sourceFixtureId,
            String canonicalFixtureId,
            String provider,
            String providerFixtureId,
            String providerCompetitionId,
            String homeTeamProviderId,
            String awayTeamProviderId,
            LocalDate matchDate,
            VerificationStatus status,
            String evidenceReference,
            Instant evidenceCapturedAt,
            Instant verifiedAt,
            String verifier) { }

    public record Validation(boolean verified, String reason) {
        private static Validation accepted() {
            return new Validation(true, "H2H_IDENTITY_VERIFIED");
        }

        private static Validation rejected(String reason) {
            return new Validation(false, reason);
        }
    }

    /**
     * Binds one exact source row in one exact artifact to independently reviewed,
     * oriented provider names and canonical team IDs. Row number alone is never trusted.
     */
    public record ArtifactRowBinding(
            String sourceFixtureId,
            String artifactSha256,
            String sourceRecordId,
            String rawRecordSha256,
            String sourceHomeTeamName,
            String sourceAwayTeamName,
            String canonicalHomeTeamId,
            String canonicalAwayTeamId) { }

    public record RegistryDocument(
            int schemaVersion,
            List<TeamMapping> teamMappings,
            List<CompetitionMapping> competitionMappings,
            List<FixtureBinding> fixtureBindings,
            List<ArtifactRowBinding> artifactRowBindings) { }

    private final List<TeamMapping> teamMappings;
    private final List<CompetitionMapping> competitionMappings;
    private final List<FixtureBinding> fixtureBindings;
    private final List<ArtifactRowBinding> artifactRowBindings;

    @Autowired
    private VerifiedH2HIdentityRegistry(ResourceLoader resourceLoader, ObjectMapper objectMapper) {
        Objects.requireNonNull(resourceLoader, "resourceLoader");
        Objects.requireNonNull(objectMapper, "objectMapper");
        Resource resource = resourceLoader.getResource(REGISTRY_RESOURCE);
        try (InputStream input = resource.getInputStream()) {
            RegistryDocument document = objectMapper.readValue(input, RegistryDocument.class);
            if (document == null || document.schemaVersion() != 1) {
                throw new IllegalStateException("Unsupported H2H identity registry schema version");
            }
            this.teamMappings = immutable(document.teamMappings());
            this.competitionMappings = immutable(document.competitionMappings());
            this.fixtureBindings = immutable(document.fixtureBindings());
            this.artifactRowBindings = immutable(document.artifactRowBindings());
        } catch (IOException exception) {
            throw new IllegalStateException("Unable to load trusted H2H identity registry", exception);
        }
    }

    /**
     * Returns an immutable empty registry for production compatibility paths that must fail closed.
     * This exposes no caller-controlled trust material.
     */
    static VerifiedH2HIdentityRegistry failClosedEmpty() {
        return new VerifiedH2HIdentityRegistry(List.of(), List.of(), List.of());
    }

    /** Constructor for isolated offline tests; production loads the reviewed resource. */
    private VerifiedH2HIdentityRegistry(
            List<TeamMapping> teamMappings,
            List<CompetitionMapping> competitionMappings,
            List<FixtureBinding> fixtureBindings) {
        this(teamMappings, competitionMappings, fixtureBindings, List.of());
    }

    /** Constructor for isolated offline tests with explicit artifact-row identity evidence. */
    private VerifiedH2HIdentityRegistry(
            List<TeamMapping> teamMappings,
            List<CompetitionMapping> competitionMappings,
            List<FixtureBinding> fixtureBindings,
            List<ArtifactRowBinding> artifactRowBindings) {
        this.teamMappings = immutable(teamMappings);
        this.competitionMappings = immutable(competitionMappings);
        this.fixtureBindings = immutable(fixtureBindings);
        this.artifactRowBindings = immutable(artifactRowBindings);
    }

    public Validation validate(
            HeadToHeadOpeningOddsAnalyzer.Fixture current,
            List<HeadToHeadOpeningOddsAnalyzer.Fixture> history) {
        if (current == null) return Validation.rejected("H2H_CURRENT_FIXTURE_MISSING");
        if (history == null) return Validation.rejected("H2H_HISTORY_MISSING");

        Validation currentResult = validateFixture(current, current.fixtureId());
        if (!currentResult.verified()) return currentResult;

        for (HeadToHeadOpeningOddsAnalyzer.Fixture fixture : history) {
            if (fixture == null) return Validation.rejected("H2H_HISTORY_FIXTURE_NULL");
            Validation result = validateFixture(fixture, fixture.fixtureId());
            if (!result.verified()) return result;
        }
        return Validation.accepted();
    }

    /** Validates a projected source row against the server-owned binding keyed by its source ID. */
    public Validation validateSourceResult(
            HeadToHeadOpeningOddsAnalyzer.Fixture current,
            String sourceFixtureId,
            TrustedH2HHistoryImporter.SourceResult result) {
        if (current == null) return Validation.rejected("H2H_CURRENT_FIXTURE_MISSING");
        if (result == null || blank(sourceFixtureId) || !sourceFixtureId.equals(result.sourceFixtureId())
                || blank(result.fixtureId()) || result.date() == null || blank(result.competitionId())
                || blank(result.homeTeamId()) || blank(result.awayTeamId())
                || result.homeScore() == null || result.awayScore() == null) {
            return Validation.rejected("H2H_SOURCE_RESULT_IDENTITY_INCOMPLETE");
        }
        Validation currentResult = validateFixture(current, current.fixtureId());
        if (!currentResult.verified()) return currentResult;
        var historical = new HeadToHeadOpeningOddsAnalyzer.Fixture(
                result.fixtureId(), result.competitionId(), result.date(),
                result.homeTeamId(), result.awayTeamId(),
                result.homeScore(), result.awayScore(), java.util.Map.of());
        Validation fixtureValidation = validateFixture(historical, sourceFixtureId);
        if (!fixtureValidation.verified()) return fixtureValidation;
        return validateArtifactRowBinding(result);
    }

    private Validation validateArtifactRowBinding(TrustedH2HHistoryImporter.SourceResult result) {
        final com.fasterxml.jackson.databind.JsonNode raw;
        try {
            raw = new ObjectMapper().readTree(result.rawRecordPayload());
        } catch (IOException | RuntimeException invalidPayload) {
            return Validation.rejected("H2H_IDENTITY_REGISTRY_ARTIFACT_ROW_PAYLOAD_INVALID");
        }
        if (raw == null || !raw.isObject()) {
            return Validation.rejected("H2H_IDENTITY_REGISTRY_ARTIFACT_ROW_PAYLOAD_INVALID");
        }
        List<ArtifactRowBinding> matches = artifactRowBindings.stream()
                .filter(binding -> binding != null
                        && equal(result.sourceFixtureId(), binding.sourceFixtureId())
                        && equal(result.sourceRecordId(), binding.sourceRecordId()))
                .toList();
        if (matches.isEmpty()) {
            return Validation.rejected("H2H_IDENTITY_REGISTRY_ARTIFACT_ROW_BINDING_MISSING");
        }
        if (matches.size() != 1) {
            return Validation.rejected("H2H_IDENTITY_REGISTRY_ARTIFACT_ROW_BINDING_AMBIGUOUS");
        }
        ArtifactRowBinding binding = matches.get(0);
        if (!isSha256(binding.artifactSha256()) || !isSha256(binding.rawRecordSha256())
                || !equal(raw.path("artifactSha256").asText(null), binding.artifactSha256())
                || !equal(raw.path("rawRecordSha256").asText(null), binding.rawRecordSha256())
                || !equal(raw.path("sourceRecordId").asText(null), binding.sourceRecordId())
                || !equal(raw.path("homeTeam").asText(null), binding.sourceHomeTeamName())
                || !equal(raw.path("awayTeam").asText(null), binding.sourceAwayTeamName())) {
            return Validation.rejected("H2H_IDENTITY_REGISTRY_ARTIFACT_ROW_SOURCE_MISMATCH");
        }
        if (!equal(result.homeTeamId(), binding.canonicalHomeTeamId())
                || !equal(result.awayTeamId(), binding.canonicalAwayTeamId())
                || blank(binding.canonicalHomeTeamId()) || blank(binding.canonicalAwayTeamId())
                || binding.canonicalHomeTeamId().equals(binding.canonicalAwayTeamId())) {
            return Validation.rejected("H2H_IDENTITY_REGISTRY_ARTIFACT_ROW_CANONICAL_IDENTITY_MISMATCH");
        }
        return Validation.accepted();
    }

    private static boolean isSha256(String value) {
        return value != null && value.matches("(?i)[0-9a-f]{64}");
    }

    private Validation validateFixture(
            HeadToHeadOpeningOddsAnalyzer.Fixture fixture, String sourceFixtureId) {
        if (blank(fixture.fixtureId()) || fixture.date() == null
                || blank(fixture.competitionId())
                || blank(fixture.homeTeamId()) || blank(fixture.awayTeamId())) {
            return Validation.rejected("H2H_FIXTURE_IDENTITY_INCOMPLETE");
        }

        List<FixtureBinding> bindings = fixtureBindings.stream()
                .filter(binding -> binding != null
                        && sourceFixtureId.equals(binding.sourceFixtureId()))
                .toList();
        if (bindings.isEmpty()) {
            return Validation.rejected("H2H_IDENTITY_REGISTRY_FIXTURE_BINDING_MISSING");
        }
        if (bindings.size() != 1) {
            return Validation.rejected("H2H_IDENTITY_REGISTRY_FIXTURE_BINDING_AMBIGUOUS");
        }

        FixtureBinding binding = bindings.get(0);
        if (blank(binding.canonicalFixtureId())
                || !fixture.fixtureId().equals(binding.canonicalFixtureId())) {
            return Validation.rejected("H2H_CANONICAL_FIXTURE_ID_MISMATCH");
        }
        if (binding.status() != VerificationStatus.VERIFIED) {
            return Validation.rejected("H2H_IDENTITY_REGISTRY_FIXTURE_NOT_VERIFIED");
        }
        if (!hasEvidence(binding.evidenceReference(), binding.evidenceCapturedAt(),
                binding.verifiedAt(), binding.verifier())) {
            return Validation.rejected("H2H_IDENTITY_REGISTRY_FIXTURE_EVIDENCE_INCOMPLETE");
        }
        if (blank(binding.provider()) || blank(binding.providerFixtureId())
                || blank(binding.providerCompetitionId())
                || blank(binding.homeTeamProviderId()) || blank(binding.awayTeamProviderId())
                || binding.homeTeamProviderId().equals(binding.awayTeamProviderId())) {
            return Validation.rejected("H2H_IDENTITY_REGISTRY_FIXTURE_PROVIDER_IDS_INVALID");
        }
        long providerEventBindings = fixtureBindings.stream()
                .filter(candidate -> candidate != null
                        && equal(binding.provider(), candidate.provider())
                        && equal(binding.providerFixtureId(), candidate.providerFixtureId()))
                .count();
        if (providerEventBindings != 1) {
            return Validation.rejected("H2H_IDENTITY_REGISTRY_PROVIDER_FIXTURE_ID_REUSED");
        }
        if (!fixture.date().equals(binding.matchDate())) {
            return Validation.rejected("H2H_IDENTITY_REGISTRY_FIXTURE_DATE_MISMATCH");
        }

        List<CompetitionMapping> competitions = competitionMappings.stream()
                .filter(mapping -> mapping != null
                        && equal(binding.provider(), mapping.provider())
                        && equal(binding.providerCompetitionId(), mapping.providerCompetitionId())
                        && validAt(mapping.validFromInclusive(), mapping.validToExclusive(), fixture.date()))
                .toList();
        if (competitions.isEmpty()) {
            return Validation.rejected("H2H_IDENTITY_REGISTRY_COMPETITION_MAPPING_MISSING_OR_OUT_OF_RANGE");
        }
        if (competitions.size() != 1) {
            return Validation.rejected("H2H_IDENTITY_REGISTRY_COMPETITION_MAPPING_AMBIGUOUS");
        }
        CompetitionMapping competition = competitions.get(0);
        if (competition.status() != VerificationStatus.VERIFIED) {
            return Validation.rejected("H2H_IDENTITY_REGISTRY_COMPETITION_NOT_VERIFIED");
        }
        if (!hasEvidence(competition.evidenceReference(), competition.evidenceCapturedAt(),
                competition.verifiedAt(), competition.verifier())) {
            return Validation.rejected("H2H_IDENTITY_REGISTRY_COMPETITION_EVIDENCE_INCOMPLETE");
        }
        if (!equal(fixture.competitionId(), competition.canonicalCompetitionId())) {
            return Validation.rejected("H2H_CANONICAL_COMPETITION_MISMATCH");
        }

        TeamMapping home = resolveTeam(binding.provider(), binding.homeTeamProviderId(), fixture.date());
        if (home == null) {
            return Validation.rejected("H2H_IDENTITY_REGISTRY_HOME_TEAM_MAPPING_MISSING_OR_AMBIGUOUS");
        }
        if (home.status() != VerificationStatus.VERIFIED) {
            return Validation.rejected("H2H_IDENTITY_REGISTRY_HOME_TEAM_NOT_VERIFIED");
        }
        if (!hasEvidence(home.evidenceReference(), home.evidenceCapturedAt(), home.verifiedAt(), home.verifier())) {
            return Validation.rejected("H2H_IDENTITY_REGISTRY_HOME_TEAM_EVIDENCE_INCOMPLETE");
        }

        TeamMapping away = resolveTeam(binding.provider(), binding.awayTeamProviderId(), fixture.date());
        if (away == null) {
            return Validation.rejected("H2H_IDENTITY_REGISTRY_AWAY_TEAM_MAPPING_MISSING_OR_AMBIGUOUS");
        }
        if (away.status() != VerificationStatus.VERIFIED) {
            return Validation.rejected("H2H_IDENTITY_REGISTRY_AWAY_TEAM_NOT_VERIFIED");
        }
        if (!hasEvidence(away.evidenceReference(), away.evidenceCapturedAt(), away.verifiedAt(), away.verifier())) {
            return Validation.rejected("H2H_IDENTITY_REGISTRY_AWAY_TEAM_EVIDENCE_INCOMPLETE");
        }

        if (blank(home.canonicalTeamId()) || blank(away.canonicalTeamId())
                || home.canonicalTeamId().equals(away.canonicalTeamId())) {
            return Validation.rejected("H2H_IDENTITY_REGISTRY_CANONICAL_TEAM_PAIR_INVALID");
        }
        if (!equal(fixture.homeTeamId(), home.canonicalTeamId())
                || !equal(fixture.awayTeamId(), away.canonicalTeamId())) {
            return Validation.rejected("H2H_CANONICAL_HOME_AWAY_IDENTITY_MISMATCH");
        }
        return Validation.accepted();
    }

    private TeamMapping resolveTeam(String provider, String providerTeamId, LocalDate date) {
        List<TeamMapping> matches = teamMappings.stream()
                .filter(mapping -> mapping != null
                        && equal(provider, mapping.provider())
                        && equal(providerTeamId, mapping.providerTeamId())
                        && validAt(mapping.validFromInclusive(), mapping.validToExclusive(), date))
                .toList();
        return matches.size() == 1 ? matches.get(0) : null;
    }

    private static boolean validAt(LocalDate fromInclusive, LocalDate toExclusive, LocalDate date) {
        return fromInclusive != null && date != null
                && !date.isBefore(fromInclusive)
                && (toExclusive == null || date.isBefore(toExclusive));
    }

    private static boolean hasEvidence(
            String reference, Instant capturedAt, Instant verifiedAt, String verifier) {
        return !blank(reference) && capturedAt != null && verifiedAt != null
                && !capturedAt.isAfter(verifiedAt) && !blank(verifier);
    }

    private static boolean equal(String left, String right) {
        return left != null && right != null && left.equals(right);
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static <T> List<T> immutable(List<T> values) {
        return values == null ? List.of() : List.copyOf(values);
    }
}
