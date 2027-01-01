package com.eason.worldcup.integration.oddsharvester;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Server-side trust boundary for H2H historical results and rolling 24-month
 * history completeness. EvidenceStore is server-owned: request data is never
 * accepted as proof of a result or of a complete fixture set.
 */
public final class VerifiedH2HHistoryEvidence {
    public enum VerificationStatus { VERIFIED, PENDING, REJECTED }

    public record FixtureResultEvidence(
            String fixtureId,
            String competitionId,
            LocalDate date,
            String homeTeamId,
            String awayTeamId,
            Integer homeScore,
            Integer awayScore,
            String sourceId,
            String sourceRecordId,
            String sourcePayloadSha256,
            VerificationStatus status,
            String verifiedBy,
            java.time.Instant verifiedAt) { }

    /**
     * An attestation created by the trusted server-side evidence importer.
     * expectedFixtureIds is the independently enumerated set for the pair and
     * window; observedFixtureIds is the set actually materialized and verified.
     */
    /**
     * Independently retained proof of how the complete source window was enumerated.
     * The page-sequence digest binds ordered page/cursor evidence; it is not a
     * publisher signature and must be authenticated by the trusted importer.
     */
    public record WindowEnumerationProvenance(
            String sourceId,
            String sourceVersion,
            String enumeratorVersion,
            String queryScope,
            int pageCount,
            int reportedTotalCount,
            boolean terminalPageReached,
            String pageSequenceSha256,
            java.time.Instant enumerationStartedAt,
            java.time.Instant enumerationCompletedAt) { }

    public record WindowManifest(
            String currentFixtureId,
            String competitionId,
            String homeTeamId,
            String awayTeamId,
            LocalDate windowStartInclusive,
            LocalDate windowEndExclusive,
            List<String> expectedFixtureIds,
            List<String> observedFixtureIds,
            String sourceSnapshotSha256,
            VerificationStatus status,
            String attestedBy,
            java.time.Instant attestedAt,
            WindowEnumerationProvenance enumerationProvenance,
            ArtifactWindowEnumerationProvenance artifactEnumerationProvenance) {
        public WindowManifest {
            expectedFixtureIds = immutableCopyAllowingNulls(expectedFixtureIds);
            observedFixtureIds = immutableCopyAllowingNulls(observedFixtureIds);
        }

        /** Backward-compatible page-enumerated manifest constructor. */
        public WindowManifest(String currentFixtureId, String competitionId, String homeTeamId, String awayTeamId,
                LocalDate windowStartInclusive, LocalDate windowEndExclusive, List<String> expectedFixtureIds,
                List<String> observedFixtureIds, String sourceSnapshotSha256, VerificationStatus status,
                String attestedBy, java.time.Instant attestedAt,
                WindowEnumerationProvenance enumerationProvenance) {
            this(currentFixtureId, competitionId, homeTeamId, awayTeamId, windowStartInclusive, windowEndExclusive,
                    expectedFixtureIds, observedFixtureIds, sourceSnapshotSha256, status, attestedBy, attestedAt,
                    enumerationProvenance, null);
        }

        /** Legacy manifests remain readable but are rejected by the trust validator. */
        @Deprecated
        public WindowManifest(String currentFixtureId, String competitionId, String homeTeamId, String awayTeamId,
                LocalDate windowStartInclusive, LocalDate windowEndExclusive, List<String> expectedFixtureIds,
                List<String> observedFixtureIds, String sourceSnapshotSha256, VerificationStatus status,
                String attestedBy, java.time.Instant attestedAt) {
            this(currentFixtureId, competitionId, homeTeamId, awayTeamId, windowStartInclusive, windowEndExclusive,
                    expectedFixtureIds, observedFixtureIds, sourceSnapshotSha256, status, attestedBy, attestedAt,
                    null, null);
        }
    }

    public interface EvidenceStore {
        Optional<WindowManifest> findWindowManifest(
                String currentFixtureId, String competitionId, String homeTeamId, String awayTeamId,
                LocalDate windowStartInclusive, LocalDate windowEndExclusive);

        Optional<FixtureResultEvidence> findFixtureResult(String fixtureId);
    }

    public record Validation(boolean valid, String reason, List<HeadToHeadOpeningOddsAnalyzer.Fixture> history) {
        public Validation {
            history = history == null ? List.of() : List.copyOf(history);
        }
        static Validation reject(String reason) { return new Validation(false, reason, List.of()); }
        static Validation accept(List<HeadToHeadOpeningOddsAnalyzer.Fixture> history) {
            return new Validation(true, "VERIFIED_COMPLETE_24_MONTH_HISTORY", history);
        }
    }

    private final EvidenceStore store;

    public VerifiedH2HHistoryEvidence(EvidenceStore store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    public Validation validate(
            HeadToHeadOpeningOddsAnalyzer.Fixture current,
            List<HeadToHeadOpeningOddsAnalyzer.Fixture> callerHistory) {
        if (current == null || current.fixtureId() == null || current.fixtureId().isBlank()
                || current.competitionId() == null || current.competitionId().isBlank()
                || current.date() == null || blank(current.homeTeamId()) || blank(current.awayTeamId())) {
            return Validation.reject("H2H_CURRENT_FIXTURE_IDENTITY_INCOMPLETE");
        }
        if (callerHistory == null) return Validation.reject("H2H_HISTORY_NOT_SUPPLIED");

        LocalDate from = current.date().minusMonths(24);
        LocalDate to = current.date();
        Optional<WindowManifest> manifestResult;
        try {
            manifestResult = store.findWindowManifest(
                    current.fixtureId(), current.competitionId(), current.homeTeamId(), current.awayTeamId(), from, to);
        } catch (RuntimeException storeFailure) {
            return Validation.reject("H2H_EVIDENCE_STORE_UNAVAILABLE");
        }
        if (manifestResult == null) return Validation.reject("H2H_EVIDENCE_STORE_UNAVAILABLE");
        if (manifestResult.isEmpty()) return Validation.reject("H2H_WINDOW_MANIFEST_MISSING");
        WindowManifest manifest = manifestResult.get();
        if (manifest.status() != VerificationStatus.VERIFIED
                || blank(manifest.attestedBy()) || manifest.attestedAt() == null
                || !isSha256(manifest.sourceSnapshotSha256())) {
            return Validation.reject("H2H_WINDOW_MANIFEST_NOT_TRUSTED");
        }
        if (!current.fixtureId().equals(manifest.currentFixtureId())
                || !current.competitionId().equals(manifest.competitionId())
                || !current.homeTeamId().equals(manifest.homeTeamId())
                || !current.awayTeamId().equals(manifest.awayTeamId())
                || !from.equals(manifest.windowStartInclusive())
                || !to.equals(manifest.windowEndExclusive())) {
            return Validation.reject("H2H_WINDOW_MANIFEST_SCOPE_MISMATCH");
        }

        Set<String> expected = uniqueIds(manifest.expectedFixtureIds());
        Set<String> observed = uniqueIds(manifest.observedFixtureIds());
        if (expected == null || observed == null || !expected.equals(observed)) {
            return Validation.reject("H2H_WINDOW_FIXTURE_SET_INCOMPLETE_OR_AMBIGUOUS");
        }

        boolean pageProvenancePresent = manifest.enumerationProvenance() != null;
        boolean artifactProvenancePresent = manifest.artifactEnumerationProvenance() != null;
        if (pageProvenancePresent == artifactProvenancePresent
                || (pageProvenancePresent && !validEnumerationProvenance(
                        manifest.enumerationProvenance(), current.competitionId(),
                        current.homeTeamId(), current.awayTeamId(), from, to, expected.size()))
                || (artifactProvenancePresent && !validArtifactEnumerationProvenance(
                        manifest.artifactEnumerationProvenance(), current.competitionId(),
                        current.homeTeamId(), current.awayTeamId(), from, to, expected.size()))) {
            return Validation.reject("H2H_WINDOW_ENUMERATION_PROVENANCE_INVALID");
        }

        Map<String, HeadToHeadOpeningOddsAnalyzer.Fixture> supplied = new LinkedHashMap<>();
        for (HeadToHeadOpeningOddsAnalyzer.Fixture fixture : callerHistory) {
            if (fixture == null || blank(fixture.fixtureId())
                    || supplied.putIfAbsent(fixture.fixtureId(), fixture) != null) {
                return Validation.reject("H2H_CALLER_HISTORY_HAS_NULL_OR_DUPLICATE_FIXTURE");
            }
        }
        if (!expected.equals(supplied.keySet())) {
            return Validation.reject("H2H_CALLER_HISTORY_DOES_NOT_MATCH_VERIFIED_WINDOW_SET");
        }

        List<HeadToHeadOpeningOddsAnalyzer.Fixture> trusted = new ArrayList<>();
        for (String fixtureId : expected) {
            Optional<FixtureResultEvidence> evidenceResult;
            try {
                evidenceResult = store.findFixtureResult(fixtureId);
            } catch (RuntimeException storeFailure) {
                return Validation.reject("H2H_EVIDENCE_STORE_UNAVAILABLE");
            }
            if (evidenceResult == null) return Validation.reject("H2H_EVIDENCE_STORE_UNAVAILABLE");
            if (evidenceResult.isEmpty()) return Validation.reject("H2H_RESULT_EVIDENCE_MISSING");
            FixtureResultEvidence evidence = evidenceResult.get();
            if (evidence.status() != VerificationStatus.VERIFIED
                    || blank(evidence.verifiedBy()) || evidence.verifiedAt() == null
                    || blank(evidence.sourceId()) || blank(evidence.sourceRecordId())
                    || !isSha256(evidence.sourcePayloadSha256())
                    || evidence.homeScore() == null || evidence.awayScore() == null
                    || evidence.homeScore() < 0 || evidence.awayScore() < 0) {
                return Validation.reject("H2H_RESULT_EVIDENCE_NOT_TRUSTED");
            }
            if (!fixtureId.equals(evidence.fixtureId())
                    || !current.competitionId().equals(evidence.competitionId())
                    || evidence.date() == null || evidence.date().isBefore(from) || !evidence.date().isBefore(to)
                    || !samePair(current.homeTeamId(), current.awayTeamId(),
                            evidence.homeTeamId(), evidence.awayTeamId())) {
                return Validation.reject("H2H_RESULT_EVIDENCE_FIXTURE_SCOPE_MISMATCH");
            }
            HeadToHeadOpeningOddsAnalyzer.Fixture suppliedFixture = supplied.get(fixtureId);
            if (!evidence.date().equals(suppliedFixture.date())
                    || !evidence.competitionId().equals(suppliedFixture.competitionId())
                    || !evidence.homeTeamId().equals(suppliedFixture.homeTeamId())
                    || !evidence.awayTeamId().equals(suppliedFixture.awayTeamId())) {
                return Validation.reject("H2H_CALLER_FIXTURE_IDENTITY_CONFLICTS_WITH_EVIDENCE");
            }
            // Caller scores are deliberately discarded. Only server-verified scores
            // enter the classifier; opening prices are hydrated later from the odds archive.
            trusted.add(new HeadToHeadOpeningOddsAnalyzer.Fixture(
                    evidence.fixtureId(), evidence.competitionId(), evidence.date(),
                    evidence.homeTeamId(), evidence.awayTeamId(),
                    evidence.homeScore(), evidence.awayScore(), suppliedFixture.bookmakerOpenings()));
        }
        return Validation.accept(trusted);
    }

    private static boolean validEnumerationProvenance(
            WindowEnumerationProvenance provenance, String competitionId, String homeTeamId, String awayTeamId,
            LocalDate from, LocalDate to, int expectedCount) {
        if (provenance == null || blank(provenance.sourceId()) || blank(provenance.sourceVersion())
                || blank(provenance.enumeratorVersion()) || provenance.pageCount() < 1
                || provenance.reportedTotalCount() != expectedCount || !provenance.terminalPageReached()
                || !isSha256(provenance.pageSequenceSha256())
                || provenance.enumerationStartedAt() == null || provenance.enumerationCompletedAt() == null
                || provenance.enumerationCompletedAt().isBefore(provenance.enumerationStartedAt())) {
            return false;
        }
        String expectedScope = "competition=" + competitionId + "\n"
                + "home=" + homeTeamId + "\n"
                + "away=" + awayTeamId + "\n"
                + "fromInclusive=" + from + "\n"
                + "toExclusive=" + to;
        return expectedScope.equals(provenance.queryScope());
    }

    private static boolean validArtifactEnumerationProvenance(
            ArtifactWindowEnumerationProvenance provenance, String competitionId,
            String homeTeamId, String awayTeamId, LocalDate from, LocalDate to, int expectedCount) {
        if (provenance == null || blank(provenance.sourceId()) || blank(provenance.sourceVersion())
                || blank(provenance.enumeratorVersion()) || provenance.artifactCount() < 1
                || provenance.reportedFixtureCount() != expectedCount
                || !provenance.inventoryCoverageComplete()
                || !isSha256(provenance.artifactSequenceSha256())
                || provenance.enumerationStartedAt() == null || provenance.enumerationCompletedAt() == null
                || provenance.enumerationCompletedAt().isBefore(provenance.enumerationStartedAt())) {
            return false;
        }
        String expectedScope = "competition=" + competitionId + "\n"
                + "home=" + homeTeamId + "\n"
                + "away=" + awayTeamId + "\n"
                + "fromInclusive=" + from + "\n"
                + "toExclusive=" + to;
        return FootballDataUkH2HArtifactAdapter.SOURCE_ID.equals(provenance.sourceId())
                && expectedScope.equals(provenance.queryScope());
    }

    private static List<String> immutableCopyAllowingNulls(List<String> values) {
        return values == null ? null : Collections.unmodifiableList(new ArrayList<>(values));
    }

    private static Set<String> uniqueIds(List<String> ids) {
        if (ids == null) return null;
        Set<String> result = new LinkedHashSet<>();
        for (String id : ids) if (blank(id) || !result.add(id)) return null;
        return result;
    }

    private static boolean samePair(String home, String away, String evidenceHome, String evidenceAway) {
        return (home.equals(evidenceHome) && away.equals(evidenceAway))
                || (home.equals(evidenceAway) && away.equals(evidenceHome));
    }

    private static boolean isSha256(String value) {
        return value != null && value.matches("(?i)[0-9a-f]{64}");
    }

    private static boolean blank(String value) { return value == null || value.isBlank(); }
}
