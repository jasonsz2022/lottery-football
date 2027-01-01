package com.eason.worldcup.integration.oddsharvester;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Independently reviewed Football-Data UK source-name identity mappings.
 *
 * <p>Source names are scoped by season and division. Canonical IDs are opaque
 * reviewed identifiers: this registry never derives them from names.</p>
 */
public final class FootballDataUkH2HSourceIdentityRegistry {
    public static final int CURRENT_SCHEMA_VERSION = 1;

    public enum VerificationStatus { VERIFIED, PENDING, REJECTED, CONFLICT }

    public record TeamMapping(
            String seasonCode,
            String divisionCode,
            String sourceTeamName,
            String canonicalTeamId,
            VerificationStatus status,
            String evidenceReference,
            Instant evidenceCapturedAt,
            Instant verifiedAt,
            String verifier,
            LocalDate validFromInclusive,
            LocalDate validToExclusive) { }

    public record CompetitionMapping(
            String seasonCode,
            String divisionCode,
            String canonicalCompetitionId,
            VerificationStatus status,
            String evidenceReference,
            Instant evidenceCapturedAt,
            Instant verifiedAt,
            String verifier,
            LocalDate validFromInclusive,
            LocalDate validToExclusive) { }

    public record RegistryDocument(
            int schemaVersion,
            List<TeamMapping> teamMappings,
            List<CompetitionMapping> competitionMappings) { }

    private final int schemaVersion;
    private final List<TeamMapping> teamMappings;
    private final List<CompetitionMapping> competitionMappings;

    FootballDataUkH2HSourceIdentityRegistry(
            int schemaVersion,
            List<TeamMapping> teamMappings,
            List<CompetitionMapping> competitionMappings) {
        if (schemaVersion != CURRENT_SCHEMA_VERSION) {
            throw reject("SOURCE_IDENTITY_SCHEMA_VERSION_UNSUPPORTED");
        }
        if (teamMappings == null || competitionMappings == null) {
            throw reject("SOURCE_IDENTITY_MAPPING_ARRAY_REQUIRED");
        }
        if (teamMappings.stream().anyMatch(Objects::isNull)) {
            throw reject("SOURCE_IDENTITY_TEAM_MAPPING_REQUIRED");
        }
        if (competitionMappings.stream().anyMatch(Objects::isNull)) {
            throw reject("SOURCE_IDENTITY_COMPETITION_MAPPING_REQUIRED");
        }
        this.schemaVersion = schemaVersion;
        this.teamMappings = List.copyOf(teamMappings);
        this.competitionMappings = List.copyOf(competitionMappings);
        validateTeams(this.teamMappings);
        validateCompetitions(this.competitionMappings);
    }

    public int schemaVersion() { return schemaVersion; }
    public List<TeamMapping> teamMappings() { return teamMappings; }
    public List<CompetitionMapping> competitionMappings() { return competitionMappings; }
    public boolean isEmpty() { return teamMappings.isEmpty() && competitionMappings.isEmpty(); }

    public Optional<TeamMapping> resolveTeam(
            String seasonCode, String divisionCode, String sourceTeamName, LocalDate date) {
        requireLookup(seasonCode, divisionCode, date);
        if (sourceTeamName == null || sourceTeamName.isBlank()) {
            throw reject("SOURCE_IDENTITY_TEAM_NAME_REQUIRED");
        }
        List<TeamMapping> matches = teamMappings.stream()
                .filter(m -> m.seasonCode().equals(seasonCode)
                        && m.divisionCode().equals(divisionCode)
                        && m.sourceTeamName().equals(sourceTeamName)
                        && validAt(m.validFromInclusive(), m.validToExclusive(), date))
                .toList();
        if (matches.size() > 1) throw reject("SOURCE_IDENTITY_TEAM_MAPPING_AMBIGUOUS");
        if (!matches.isEmpty() && matches.get(0).status() != VerificationStatus.VERIFIED) {
            throw reject("SOURCE_IDENTITY_TEAM_MAPPING_NOT_VERIFIED");
        }
        return matches.stream().findFirst();
    }

    public Optional<CompetitionMapping> resolveCompetition(
            String seasonCode, String divisionCode, LocalDate date) {
        requireLookup(seasonCode, divisionCode, date);
        List<CompetitionMapping> matches = competitionMappings.stream()
                .filter(m -> m.seasonCode().equals(seasonCode)
                        && m.divisionCode().equals(divisionCode)
                        && validAt(m.validFromInclusive(), m.validToExclusive(), date))
                .toList();
        if (matches.size() > 1) throw reject("SOURCE_IDENTITY_COMPETITION_MAPPING_AMBIGUOUS");
        if (!matches.isEmpty() && matches.get(0).status() != VerificationStatus.VERIFIED) {
            throw reject("SOURCE_IDENTITY_COMPETITION_MAPPING_NOT_VERIFIED");
        }
        return matches.stream().findFirst();
    }

    /**
     * Returns true only when verified mappings for this exact season/division
     * continuously bind the complete requested interval to the target canonical
     * competition. A different competition or an uncovered interval is not
     * silently treated as part of the target competition.
     */
    public boolean mapsCompetitionForWindow(
            String seasonCode, String divisionCode, String canonicalCompetitionId,
            LocalDate windowStartInclusive, LocalDate windowEndExclusive) {
        requireLookup(seasonCode, divisionCode, windowStartInclusive);
        if (windowEndExclusive == null || !windowStartInclusive.isBefore(windowEndExclusive)
                || canonicalCompetitionId == null || canonicalCompetitionId.isBlank()) {
            throw reject("SOURCE_IDENTITY_COMPETITION_WINDOW_INVALID");
        }
        List<CompetitionMapping> matches = competitionMappings.stream()
                .filter(m -> m.seasonCode().equals(seasonCode)
                        && m.divisionCode().equals(divisionCode))
                .sorted(Comparator.comparing(CompetitionMapping::validFromInclusive))
                .toList();
        LocalDate coveredUntil = windowStartInclusive;
        for (CompetitionMapping mapping : matches) {
            if (mapping.status() != VerificationStatus.VERIFIED) {
                if (mapping.canonicalCompetitionId().equals(canonicalCompetitionId)
                        && (mapping.validToExclusive() == null
                            || windowStartInclusive.isBefore(mapping.validToExclusive()))
                        && mapping.validFromInclusive().isBefore(windowEndExclusive)) {
                    throw reject("SOURCE_IDENTITY_COMPETITION_MAPPING_NOT_VERIFIED");
                }
                continue;
            }
            if (!mapping.canonicalCompetitionId().equals(canonicalCompetitionId)) continue;
            LocalDate start = mapping.validFromInclusive().isAfter(windowStartInclusive)
                    ? mapping.validFromInclusive() : windowStartInclusive;
            LocalDate end = mapping.validToExclusive() == null
                    || mapping.validToExclusive().isAfter(windowEndExclusive)
                    ? windowEndExclusive : mapping.validToExclusive();
            if (!start.isBefore(end)) continue;
            if (start.isAfter(coveredUntil)) return false;
            if (end.isAfter(coveredUntil)) coveredUntil = end;
            if (!coveredUntil.isBefore(windowEndExclusive)) return true;
        }
        return !coveredUntil.isBefore(windowEndExclusive);
    }

    static boolean hasEvidence(
            String reference, Instant capturedAt, Instant verifiedAt, String verifier) {
        return !blank(reference) && capturedAt != null && verifiedAt != null
                && !verifiedAt.isBefore(capturedAt) && !blank(verifier);
    }

    static boolean validAt(LocalDate from, LocalDate to, LocalDate date) {
        return from != null && date != null && !date.isBefore(from)
                && (to == null || date.isBefore(to));
    }

    private static void requireLookup(String season, String division, LocalDate date) {
        if (season == null || !season.matches("[0-9]{4}")) {
            throw reject("SOURCE_IDENTITY_SEASON_CODE_INVALID");
        }
        if (division == null || !division.matches("[A-Z][A-Z0-9]{0,2}")) {
            throw reject("SOURCE_IDENTITY_DIVISION_CODE_INVALID");
        }
        if (date == null) throw reject("SOURCE_IDENTITY_LOOKUP_DATE_REQUIRED");
    }

    private static void validateTeams(List<TeamMapping> mappings) {
        for (TeamMapping m : mappings) {
            if (m == null || m.seasonCode() == null || !m.seasonCode().matches("[0-9]{4}")) {
                throw reject("SOURCE_IDENTITY_TEAM_SEASON_INVALID");
            }
            if (m.divisionCode() == null || !m.divisionCode().matches("[A-Z][A-Z0-9]{0,2}")) {
                throw reject("SOURCE_IDENTITY_TEAM_DIVISION_INVALID");
            }
            if (blank(m.sourceTeamName()) || blank(m.canonicalTeamId())) {
                throw reject("SOURCE_IDENTITY_TEAM_FIELDS_REQUIRED");
            }
            if (m.status() == null) throw reject("SOURCE_IDENTITY_TEAM_STATUS_REQUIRED");
            validateEvidence(m.evidenceReference(), m.evidenceCapturedAt(), m.verifiedAt(), m.verifier(),
                    m.validFromInclusive(), m.validToExclusive(), "TEAM");
        }
        rejectOverlaps(mappings.stream().sorted(Comparator
                .comparing(TeamMapping::seasonCode).thenComparing(TeamMapping::divisionCode)
                .thenComparing(TeamMapping::sourceTeamName)
                .thenComparing(TeamMapping::validFromInclusive)).toList(),
                m -> m.seasonCode() + "|" + m.divisionCode() + "|" + m.sourceTeamName(),
                TeamMapping::validFromInclusive, TeamMapping::validToExclusive,
                "SOURCE_IDENTITY_TEAM_MAPPING_SCOPE_OVERLAP");
    }

    private static void validateCompetitions(List<CompetitionMapping> mappings) {
        for (CompetitionMapping m : mappings) {
            if (m == null || m.seasonCode() == null || !m.seasonCode().matches("[0-9]{4}")) {
                throw reject("SOURCE_IDENTITY_COMPETITION_SEASON_INVALID");
            }
            if (m.divisionCode() == null || !m.divisionCode().matches("[A-Z][A-Z0-9]{0,2}")) {
                throw reject("SOURCE_IDENTITY_COMPETITION_DIVISION_INVALID");
            }
            if (blank(m.canonicalCompetitionId())) {
                throw reject("SOURCE_IDENTITY_COMPETITION_ID_REQUIRED");
            }
            if (m.status() == null) throw reject("SOURCE_IDENTITY_COMPETITION_STATUS_REQUIRED");
            validateEvidence(m.evidenceReference(), m.evidenceCapturedAt(), m.verifiedAt(), m.verifier(),
                    m.validFromInclusive(), m.validToExclusive(), "COMPETITION");
        }
        rejectOverlaps(mappings.stream().sorted(Comparator
                .comparing(CompetitionMapping::seasonCode).thenComparing(CompetitionMapping::divisionCode)
                .thenComparing(CompetitionMapping::validFromInclusive)).toList(),
                m -> m.seasonCode() + "|" + m.divisionCode(),
                CompetitionMapping::validFromInclusive, CompetitionMapping::validToExclusive,
                "SOURCE_IDENTITY_COMPETITION_MAPPING_SCOPE_OVERLAP");
    }

    private static void validateEvidence(
            String reference, Instant captured, Instant verified, String verifier,
            LocalDate from, LocalDate to, String kind) {
        if (blank(reference) || captured == null || verified == null || blank(verifier)) {
            throw reject("SOURCE_IDENTITY_" + kind + "_EVIDENCE_INCOMPLETE");
        }
        if (verified.isBefore(captured)) throw reject("SOURCE_IDENTITY_" + kind + "_EVIDENCE_TIME_INVALID");
        if (from == null) throw reject("SOURCE_IDENTITY_" + kind + "_VALID_FROM_REQUIRED");
        if (to != null && !from.isBefore(to)) throw reject("SOURCE_IDENTITY_" + kind + "_DATE_RANGE_INVALID");
    }

    private interface Key<T> { String get(T value); }
    private interface Date<T> { LocalDate get(T value); }

    private static <T> void rejectOverlaps(
            List<T> sorted, Key<T> key, Date<T> from, Date<T> to, String reason) {
        Set<String> seenKeys = new HashSet<>();
        T previous = null;
        for (T current : sorted) {
            String currentKey = key.get(current);
            if (!seenKeys.add(currentKey + "|" + from.get(current))) {
                throw reject(reason);
            }
            if (previous != null && key.get(previous).equals(currentKey)) {
                LocalDate previousEnd = to.get(previous);
                if (previousEnd == null || from.get(current).isBefore(previousEnd)) {
                    throw reject(reason);
                }
            }
            previous = current;
        }
    }

    private static boolean blank(String value) { return value == null || value.isBlank(); }
    private static IllegalArgumentException reject(String reason) {
        return new IllegalArgumentException(reason);
    }
}