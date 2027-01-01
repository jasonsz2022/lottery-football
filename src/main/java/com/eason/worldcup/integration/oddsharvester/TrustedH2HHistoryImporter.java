package com.eason.worldcup.integration.oddsharvester;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Offline-capable, fail-closed importer for a fully enumerated H2H source window.
 *
 * <p>The configured SourcePolicy is an allow-list populated only by a separately
 * reviewed source adapter after source authentication/version pinning. This class
 * validates the adapter's complete page transcript; it does not authenticate a
 * remote publisher or make an untrusted caller-supplied SourcePolicy trustworthy.</p>
 */
public final class TrustedH2HHistoryImporter {
    public record SourcePolicy(String sourceId, String sourceVersion, String enumeratorVersion, String verifier) {
        public SourcePolicy {
            requireText(sourceId, "sourceId");
            requireText(sourceVersion, "sourceVersion");
            requireText(enumeratorVersion, "enumeratorVersion");
            requireText(verifier, "verifier");
        }
    }

    public record SourceResult(
            String sourceFixtureId, String fixtureId, String sourceRecordId, String competitionId, LocalDate date,
            String homeTeamId, String awayTeamId, Integer homeScore, Integer awayScore,
            String rawRecordPayload) { }

    /**
     * requestCursor is the cursor used to obtain this page; nextCursor is the
     * exact cursor required for the following page. A terminal page has no next cursor.
     * rawPayload is the exact retained source response body, not a reconstructed JSON value.
     */
    public record SourcePage(
            String sourceId, String sourceVersion, String queryScope,
            int pageNumber, String requestCursor, String nextCursor,
            boolean terminal, int reportedTotalCount,
            List<SourceResult> results, String rawPayload) {
        public SourcePage {
            results = results == null ? null : Collections.unmodifiableList(new ArrayList<>(results));
        }
    }

    /** Retained page transcript. Keep these exact payloads alongside the manifest. */
    public record RetainedPageEvidence(
            int pageNumber, String requestCursor, String nextCursor,
            boolean terminal, int reportedTotalCount, String rawPayload, String rawPayloadSha256) { }

    /** Retained original bytes and reviewer provenance for one verified season/division artifact. */
    public record RetainedArtifactEvidence(
            String sourceId, String seasonCode, String divisionCode, String sourceUrl,
            String sourceVersion, Instant capturedAt, String artifactSha256,
            String archiveReference, String signerId, String verificationKind, byte[] artifactBytes) {
        public RetainedArtifactEvidence {
            Objects.requireNonNull(artifactBytes, "artifactBytes");
            artifactBytes = artifactBytes.clone();
        }
        @Override public byte[] artifactBytes() { return artifactBytes.clone(); }
    }

    /**
     * Immutable, importer-created evidence store. Its constructor is private so
     * callers cannot manufacture a trusted store from request-supplied records.
     * The importer exposes only fully validated results through this type.
     */
    public static final class ImportResult implements VerifiedH2HHistoryEvidence.EvidenceStore {
        private final VerifiedH2HHistoryEvidence.WindowManifest manifest;
        private final Map<String, VerifiedH2HHistoryEvidence.FixtureResultEvidence> fixtureResults;
        private final List<RetainedPageEvidence> retainedPages;
        private final byte[] retainedInventoryDocumentBytes;
        private final FootballDataUkH2HInventoryEvidenceVerifier.VerifiedInventoryDocument retainedInventoryDocument;
        private final List<RetainedArtifactEvidence> retainedArtifacts;

        private ImportResult(
                VerifiedH2HHistoryEvidence.WindowManifest manifest,
                Map<String, VerifiedH2HHistoryEvidence.FixtureResultEvidence> fixtureResults,
                List<RetainedPageEvidence> retainedPages) {
            this(manifest, fixtureResults, retainedPages, null, null, List.of());
        }

        private ImportResult(
                VerifiedH2HHistoryEvidence.WindowManifest manifest,
                Map<String, VerifiedH2HHistoryEvidence.FixtureResultEvidence> fixtureResults,
                List<RetainedPageEvidence> retainedPages,
                byte[] retainedInventoryDocumentBytes,
                FootballDataUkH2HInventoryEvidenceVerifier.VerifiedInventoryDocument retainedInventoryDocument,
                List<RetainedArtifactEvidence> retainedArtifacts) {
            this.manifest = Objects.requireNonNull(manifest, "manifest");
            this.fixtureResults = Map.copyOf(fixtureResults);
            this.retainedPages = List.copyOf(retainedPages);
            this.retainedInventoryDocumentBytes = retainedInventoryDocumentBytes == null
                    ? null : retainedInventoryDocumentBytes.clone();
            this.retainedInventoryDocument = retainedInventoryDocument;
            this.retainedArtifacts = List.copyOf(retainedArtifacts);
        }

        public VerifiedH2HHistoryEvidence.WindowManifest manifest() { return manifest; }
        public Map<String, VerifiedH2HHistoryEvidence.FixtureResultEvidence> fixtureResults() {
            return fixtureResults;
        }
        public List<RetainedPageEvidence> retainedPages() { return retainedPages; }
        /** Exact inventory bytes covered by the independent reviewer's signature; null for page sources. */
        public byte[] retainedInventoryDocumentBytes() {
            return retainedInventoryDocumentBytes == null ? null : retainedInventoryDocumentBytes.clone();
        }
        public FootballDataUkH2HInventoryEvidenceVerifier.VerifiedInventoryDocument retainedInventoryDocument() {
            return retainedInventoryDocument;
        }
        public List<RetainedArtifactEvidence> retainedArtifacts() { return retainedArtifacts; }

        @Override
        public java.util.Optional<VerifiedH2HHistoryEvidence.WindowManifest> findWindowManifest(
                String currentFixtureId, String competitionId, String homeTeamId, String awayTeamId,
                LocalDate windowStartInclusive, LocalDate windowEndExclusive) {
            if (manifest.currentFixtureId().equals(currentFixtureId)
                    && manifest.competitionId().equals(competitionId)
                    && manifest.homeTeamId().equals(homeTeamId)
                    && manifest.awayTeamId().equals(awayTeamId)
                    && manifest.windowStartInclusive().equals(windowStartInclusive)
                    && manifest.windowEndExclusive().equals(windowEndExclusive)) {
                return java.util.Optional.of(manifest);
            }
            return java.util.Optional.empty();
        }

        @Override
        public java.util.Optional<VerifiedH2HHistoryEvidence.FixtureResultEvidence> findFixtureResult(
                String fixtureId) {
            return java.util.Optional.ofNullable(fixtureResults.get(fixtureId));
        }
    }

    public static final class ImportRejectedException extends IllegalArgumentException {
        public ImportRejectedException(String reason) { super(reason); }
    }

    @FunctionalInterface
    public interface FixtureIdentityVerifier {
        /** Must resolve the source fixture, competition, and team IDs to the exact canonical fixture binding, and the reviewed adapter must ensure every parsed field (including date and score) is faithfully projected from the bound raw source record. */
        boolean verifies(String sourceFixtureId, SourceResult result,
                HeadToHeadOpeningOddsAnalyzer.Fixture current);
    }

    private final SourcePolicy policy;
    private final FixtureIdentityVerifier identityVerifier;
    private final VerifiedH2HIdentityRegistry identityRegistry;
    private final FootballDataUkH2HTrustedSignerRegistryLoader trustedSignerRegistry;

    public TrustedH2HHistoryImporter(SourcePolicy policy, FixtureIdentityVerifier identityVerifier) {
        this(policy, identityVerifier, null);
    }

    public TrustedH2HHistoryImporter(SourcePolicy policy, FixtureIdentityVerifier identityVerifier,
            FootballDataUkH2HTrustedSignerRegistryLoader trustedSignerRegistry) {
        this.policy = Objects.requireNonNull(policy, "policy");
        this.identityVerifier = Objects.requireNonNull(identityVerifier, "identityVerifier");
        this.identityRegistry = null;
        this.trustedSignerRegistry = trustedSignerRegistry;
    }

    /**
     * Signed football-data.co.uk imports use only the application-owned identity registry.
     * Callers cannot inject an arbitrary predicate in place of reviewed identity evidence.
     */
    public TrustedH2HHistoryImporter(
            SourcePolicy policy,
            VerifiedH2HIdentityRegistry identityRegistry,
            FootballDataUkH2HTrustedSignerRegistryLoader trustedSignerRegistry) {
        this.policy = Objects.requireNonNull(policy, "policy");
        this.identityVerifier = null;
        this.identityRegistry = Objects.requireNonNull(identityRegistry, "identityRegistry");
        this.trustedSignerRegistry = Objects.requireNonNull(trustedSignerRegistry, "trustedSignerRegistry");
    }

    /**
     * Generic import path for sources other than football-data.co.uk. The latter
     * must enter through the signed-artifact capability overload below.
     */
    public ImportResult importWindow(
            HeadToHeadOpeningOddsAnalyzer.Fixture current,
            List<SourcePage> pages,
            Instant enumerationStartedAt,
            Instant enumerationCompletedAt) {
        if (FootballDataUkH2HArtifactAdapter.SOURCE_ID.equals(policy.sourceId())) {
            reject("VERIFIED_ARTIFACT_EVIDENCE_REQUIRED");
        }
        return importWindowValidated(current, pages, enumerationStartedAt, enumerationCompletedAt, null, null);
    }

    /**
     * Trusted entry point for football-data.co.uk. The unforgeable verifier
     * capability, descriptor, bytes and importer policy must all describe the
     * same signed artifact before any source page is accepted.
     */
    public ImportResult importVerifiedArtifactWindow(
            FootballDataUkH2HSourceEvidenceVerifier.VerifiedArtifactEvidence evidence,
            FootballDataUkH2HArtifactAdapter.ArtifactDescriptor descriptor,
            byte[] artifactBytes,
            HeadToHeadOpeningOddsAnalyzer.Fixture current,
            List<SourcePage> pages,
            Instant enumerationStartedAt,
            Instant enumerationCompletedAt) {
        validateVerifiedArtifactEvidence(evidence, descriptor, artifactBytes);
        // A valid signature authenticates one artifact only. It cannot prove that
        // every season/division required for the rolling 24-month window was
        // enumerated. Keep this legacy single-artifact overload fail-closed until
        // a reviewed inventory-coverage capability is supplied to a window-level
        // coordinator.
        reject("VERIFIED_INVENTORY_COVERAGE_REQUIRED");
        throw new IllegalStateException("unreachable");
    }

    /**
     * Validates that the signed evidence belongs to this importer's configured trust root
     * and exactly describes the supplied artifact. This does not establish season-inventory
     * completeness and deliberately does not create a 24-month window manifest.
     */
    public void validateVerifiedArtifactEvidence(
            FootballDataUkH2HSourceEvidenceVerifier.VerifiedArtifactEvidence evidence,
            FootballDataUkH2HArtifactAdapter.ArtifactDescriptor descriptor,
            byte[] artifactBytes) {
        Objects.requireNonNull(evidence, "evidence");
        Objects.requireNonNull(descriptor, "descriptor");
        Objects.requireNonNull(artifactBytes, "artifactBytes");
        if (trustedSignerRegistry == null || !trustedSignerRegistry.owns(evidence)) {
            reject("VERIFIED_ARTIFACT_TRUST_ROOT_MISMATCH");
        }
        if (identityRegistry == null) {
            reject("VERIFIED_IDENTITY_REGISTRY_REQUIRED");
        }
        if (!FootballDataUkH2HArtifactAdapter.SOURCE_ID.equals(evidence.sourceId())
                || !FootballDataUkH2HSourceEvidenceVerifier.VERIFICATION_KIND.equals(evidence.verificationKind())
                || !evidence.sourceId().equals(policy.sourceId())
                || !evidence.sourceVersion().equals(policy.sourceVersion())
                || !(evidence.verificationKind() + ":" + evidence.signerId()).equals(policy.verifier())
                || !evidence.sourceUrl().equals(descriptor.sourceUrl())
                || !evidence.seasonCode().equals(descriptor.seasonCode())
                || !evidence.divisionCode().equals(descriptor.divisionCode())
                || !evidence.sourceVersion().equals(descriptor.sourceVersion())
                || !evidence.archiveReference().equals(descriptor.archiveReference())
                || !evidence.artifactSha256().equalsIgnoreCase(descriptor.expectedSha256())
                || !evidence.artifactSha256().equalsIgnoreCase(
                        FootballDataUkH2HSourceEvidenceVerifier.sha256(artifactBytes))) {
            reject("VERIFIED_ARTIFACT_EVIDENCE_MISMATCH");
        }
    }

    /**
     * Trusted entry point for a complete football-data.co.uk artifact window.
     * Only a projection minted by the supplied coordinator (and its exact
     * bridge) can reach this path; page-oriented provenance is never fabricated.
     */
    public ImportResult importVerifiedArtifactWindow(
            FootballDataUkH2HWindowCoordinator coordinator,
            FootballDataUkH2HWindowCoordinator.VerifiedWindowProjection projection,
            HeadToHeadOpeningOddsAnalyzer.Fixture current,
            Instant enumerationStartedAt,
            Instant enumerationCompletedAt) {
        if (coordinator == null || projection == null
                || !coordinator.ownsAllArtifactProjections(projection)) {
            reject("VERIFIED_ARTIFACT_WINDOW_COORDINATOR_MISMATCH");
        }
        if (!FootballDataUkH2HArtifactAdapter.SOURCE_ID.equals(policy.sourceId())
                || identityRegistry == null || trustedSignerRegistry == null) {
            reject("VERIFIED_ARTIFACT_IMPORT_CONFIGURATION_REQUIRED");
        }
        if (current == null || blank(current.fixtureId()) || blank(current.competitionId())
                || current.date() == null || blank(current.homeTeamId()) || blank(current.awayTeamId())
                || current.homeTeamId().equals(current.awayTeamId())) {
            reject("CURRENT_FIXTURE_IDENTITY_INVALID");
        }
        if (enumerationStartedAt == null || enumerationCompletedAt == null
                || enumerationCompletedAt.isBefore(enumerationStartedAt)) {
            reject("ENUMERATION_TIME_INVALID");
        }
        if (!projection.matchesFixture(current)) {
            reject("VERIFIED_ARTIFACT_WINDOW_FIXTURE_BINDING_MISMATCH");
        }

        LocalDate from = current.date().minusMonths(24);
        LocalDate to = current.date();
        if (!from.equals(projection.windowStartInclusive())
                || !to.equals(projection.windowEndExclusive())) {
            reject("VERIFIED_ARTIFACT_WINDOW_SCOPE_MISMATCH");
        }
        var inventoryEvidence = projection.inventoryEvidence();
        if (inventoryEvidence == null || inventoryEvidence.verifiedDocument() == null) {
            reject("VERIFIED_INVENTORY_EVIDENCE_REQUIRED");
        }
        byte[] inventoryBytes = inventoryEvidence.rawDocumentBytes();
        var inventoryDocument = inventoryEvidence.verifiedDocument();
        if (inventoryBytes.length == 0
                || !inventoryDocument.rawDocumentSha256().equalsIgnoreCase(
                        FootballDataUkH2HSourceEvidenceVerifier.sha256(inventoryBytes))) {
            reject("VERIFIED_INVENTORY_BYTES_MISMATCH");
        }
        if (projection.artifacts() == null || projection.artifacts().isEmpty()) {
            reject("VERIFIED_ARTIFACT_WINDOW_EMPTY");
        }

        Map<String, VerifiedH2HHistoryEvidence.FixtureResultEvidence> records = new LinkedHashMap<>();
        Set<String> sourceRecordIds = new java.util.HashSet<>();
        List<RetainedArtifactEvidence> retainedArtifacts = new ArrayList<>();
        String scope = queryScope(current.competitionId(), current.homeTeamId(), current.awayTeamId(), from, to);

        StringBuilder artifactTranscript = new StringBuilder();
        appendLengthPrefixed(artifactTranscript, "football-data-h2h-artifact-window-v1");
        appendLengthPrefixed(artifactTranscript, inventoryDocument.rawDocumentSha256());
        appendLengthPrefixed(artifactTranscript, inventoryDocument.inventoryVersion());
        appendLengthPrefixed(artifactTranscript, inventoryDocument.signerId());
        appendLengthPrefixed(artifactTranscript, Integer.toString(projection.artifacts().size()));

        for (FootballDataUkTrustedH2HImportBridge.VerifiedArtifactProjection artifact : projection.artifacts()) {
            if (artifact == null) reject("VERIFIED_ARTIFACT_PROJECTION_NULL");
            var descriptor = artifact.descriptor();
            var evidence = artifact.evidence();
            byte[] artifactBytes = artifact.artifactBytes();
            validateVerifiedArtifactEvidence(evidence, descriptor, artifactBytes);
            if (!artifact.artifactSha256().equalsIgnoreCase(
                    FootballDataUkH2HSourceEvidenceVerifier.sha256(artifactBytes))) {
                reject("VERIFIED_ARTIFACT_RETAINED_BYTES_MISMATCH");
            }

            String artifactKey = descriptor.seasonCode() + "/" + descriptor.divisionCode();
            appendLengthPrefixed(artifactTranscript, artifactKey);
            appendLengthPrefixed(artifactTranscript, evidence.sourceUrl());
            appendLengthPrefixed(artifactTranscript, evidence.sourceVersion());
            appendLengthPrefixed(artifactTranscript, evidence.capturedAt().toString());
            appendLengthPrefixed(artifactTranscript, evidence.artifactSha256());
            appendLengthPrefixed(artifactTranscript, evidence.archiveReference());
            appendLengthPrefixed(artifactTranscript, evidence.signerId());
            appendLengthPrefixed(artifactTranscript, evidence.verificationKind());

            retainedArtifacts.add(new RetainedArtifactEvidence(
                    evidence.sourceId(), evidence.seasonCode(), evidence.divisionCode(),
                    evidence.sourceUrl(), evidence.sourceVersion(), evidence.capturedAt(),
                    evidence.artifactSha256(), evidence.archiveReference(), evidence.signerId(),
                    evidence.verificationKind(), artifactBytes));

            for (SourceResult result : artifact.results()) {
                if (result == null || blank(result.sourceFixtureId()) || blank(result.fixtureId())
                        || blank(result.sourceRecordId()) || blank(result.competitionId()) || result.date() == null
                        || blank(result.homeTeamId()) || blank(result.awayTeamId())
                        || result.homeTeamId().equals(result.awayTeamId())
                        || result.homeScore() == null || result.awayScore() == null
                        || result.homeScore() < 0 || result.awayScore() < 0
                        || blank(result.rawRecordPayload())) {
                    reject("SOURCE_RESULT_MALFORMED");
                }
                if (!current.competitionId().equals(result.competitionId())
                        || result.date().isBefore(from) || !result.date().isBefore(to)
                        || !samePair(current.homeTeamId(), current.awayTeamId(),
                                result.homeTeamId(), result.awayTeamId())) {
                    reject("SOURCE_RESULT_OUTSIDE_QUERY_SCOPE");
                }
                if (!identityRegistry.validateSourceResult(current, result.sourceFixtureId(), result).verified()) {
                    reject("SOURCE_RESULT_IDENTITY_NOT_VERIFIED");
                }
                if (!sourceRecordIds.add(result.sourceRecordId())) reject("SOURCE_RECORD_ID_DUPLICATE");
                String payloadHash = sha256(result.rawRecordPayload());
                var resultEvidence = new VerifiedH2HHistoryEvidence.FixtureResultEvidence(
                        result.fixtureId(), result.competitionId(), result.date(), result.homeTeamId(),
                        result.awayTeamId(), result.homeScore(), result.awayScore(), policy.sourceId(),
                        result.sourceRecordId(), payloadHash,
                        VerifiedH2HHistoryEvidence.VerificationStatus.VERIFIED,
                        policy.verifier(), enumerationCompletedAt);
                if (records.putIfAbsent(result.fixtureId(), resultEvidence) != null) {
                    reject("FIXTURE_ID_DUPLICATE");
                }
            }
        }

        List<String> fixtureIds = List.copyOf(records.keySet());
        String artifactSequenceHash = sha256(artifactTranscript.toString());
        String snapshotHash = sha256(artifactTranscript.toString()
                + FootballDataUkH2HSourceEvidenceVerifier.sha256(inventoryBytes));
        var provenance = new ArtifactWindowEnumerationProvenance(
                policy.sourceId(), policy.sourceVersion(), "football-data-uk-season-division-inventory-v1",
                scope, retainedArtifacts.size(), records.size(), true, artifactSequenceHash,
                enumerationStartedAt, enumerationCompletedAt);
        var manifest = new VerifiedH2HHistoryEvidence.WindowManifest(
                current.fixtureId(), current.competitionId(), current.homeTeamId(), current.awayTeamId(),
                from, to, fixtureIds, fixtureIds, snapshotHash,
                VerifiedH2HHistoryEvidence.VerificationStatus.VERIFIED,
                policy.verifier(), enumerationCompletedAt, null, provenance);
        return new ImportResult(manifest, records, List.of(), inventoryBytes, inventoryDocument, retainedArtifacts);
    }

    private ImportResult importWindowValidated(
            HeadToHeadOpeningOddsAnalyzer.Fixture current,
            List<SourcePage> pages,
            Instant enumerationStartedAt,
            Instant enumerationCompletedAt,
            FootballDataUkH2HArtifactAdapter.ArtifactDescriptor verifiedArtifactDescriptor,
            byte[] verifiedArtifactBytes) {
        if (current == null || blank(current.fixtureId()) || blank(current.competitionId())
                || current.date() == null || blank(current.homeTeamId()) || blank(current.awayTeamId())
                || current.homeTeamId().equals(current.awayTeamId())) reject("CURRENT_FIXTURE_IDENTITY_INVALID");
        if (pages == null || pages.isEmpty()) reject("PAGES_MISSING");
        if (enumerationStartedAt == null || enumerationCompletedAt == null
                || enumerationCompletedAt.isBefore(enumerationStartedAt)) reject("ENUMERATION_TIME_INVALID");

        LocalDate from = current.date().minusMonths(24);
        LocalDate to = current.date();
        String scope = queryScope(current.competitionId(), current.homeTeamId(), current.awayTeamId(), from, to);
        Map<String, VerifiedH2HHistoryEvidence.FixtureResultEvidence> records = new LinkedHashMap<>();
        Set<String> sourceRecordIds = new java.util.HashSet<>();
        Set<String> issuedCursors = new java.util.HashSet<>();
        List<RetainedPageEvidence> retained = new ArrayList<>();
        String expectedRequestCursor = null;
        Integer expectedTotal = null;
        boolean terminalSeen = false;

        for (int i = 0; i < pages.size(); i++) {
            SourcePage page = pages.get(i);
            int expectedPageNumber = i + 1;
            if (page == null) reject("PAGE_NULL");
            if (!policy.sourceId().equals(page.sourceId())
                    || !policy.sourceVersion().equals(page.sourceVersion())) reject("SOURCE_ID_OR_VERSION_MISMATCH");
            if (!scope.equals(page.queryScope())) reject("QUERY_SCOPE_MISMATCH");
            if (page.pageNumber() != expectedPageNumber) reject("PAGE_ORDER_OR_NUMBER_GAP");
            if (!Objects.equals(expectedRequestCursor, page.requestCursor())) reject("CURSOR_CHAIN_GAP_OR_DUPLICATE");
            if (page.reportedTotalCount() < 0) reject("REPORTED_TOTAL_INVALID");
            if (expectedTotal == null) expectedTotal = page.reportedTotalCount();
            else if (expectedTotal != page.reportedTotalCount()) reject("REPORTED_TOTAL_CHANGED");
            if (page.results() == null || blank(page.rawPayload())) reject("PAGE_PAYLOAD_OR_RESULTS_MISSING");
            if (terminalSeen) reject("PAGE_AFTER_TERMINAL");
            if (page.terminal()) {
                if (page.nextCursor() != null && !page.nextCursor().isBlank()) reject("TERMINAL_PAGE_HAS_NEXT_CURSOR");
                terminalSeen = true;
            } else {
                if (blank(page.nextCursor())) reject("NON_TERMINAL_PAGE_MISSING_NEXT_CURSOR");
                if (page.nextCursor().equals(page.requestCursor())) reject("CURSOR_REPEATED");
                if (!issuedCursors.add(page.nextCursor())) reject("CURSOR_REUSED_ACROSS_PAGES");
                if (i == pages.size() - 1) reject("TERMINAL_PAGE_NOT_REACHED");
            }

            // Validate the complete page/result correspondence once before trusting any record.
            String payloadBindingFailure = H2HPagePayloadBinding.rejectionReason(
                    page.rawPayload(), page.results(), verifiedArtifactDescriptor, verifiedArtifactBytes);
            if (payloadBindingFailure != null) reject(payloadBindingFailure);

            for (SourceResult result : page.results()) {
                if (result == null || blank(result.sourceFixtureId()) || blank(result.fixtureId()) || blank(result.sourceRecordId())
                        || blank(result.competitionId()) || result.date() == null
                        || blank(result.homeTeamId()) || blank(result.awayTeamId())
                        || result.homeTeamId().equals(result.awayTeamId())
                        || result.homeScore() == null || result.awayScore() == null
                        || result.homeScore() < 0 || result.awayScore() < 0
                        || blank(result.rawRecordPayload())) reject("SOURCE_RESULT_MALFORMED");
                if (!current.competitionId().equals(result.competitionId())
                        || result.date().isBefore(from) || !result.date().isBefore(to)
                        || !samePair(current.homeTeamId(), current.awayTeamId(),
                                result.homeTeamId(), result.awayTeamId())) reject("SOURCE_RESULT_OUTSIDE_QUERY_SCOPE");
                boolean identityVerified = verifiedArtifactDescriptor != null
                        ? identityRegistry.validateSourceResult(current, result.sourceFixtureId(), result).verified()
                        : identityVerifier != null && identityVerifier.verifies(result.sourceFixtureId(), result, current);
                if (!identityVerified) reject("SOURCE_RESULT_IDENTITY_NOT_VERIFIED");
                if (!sourceRecordIds.add(result.sourceRecordId())) reject("SOURCE_RECORD_ID_DUPLICATE");
                String payloadHash = sha256(result.rawRecordPayload());
                var evidence = new VerifiedH2HHistoryEvidence.FixtureResultEvidence(
                        result.fixtureId(), result.competitionId(), result.date(), result.homeTeamId(),
                        result.awayTeamId(), result.homeScore(), result.awayScore(), policy.sourceId(),
                        result.sourceRecordId(), payloadHash,
                        VerifiedH2HHistoryEvidence.VerificationStatus.VERIFIED,
                        policy.verifier(), enumerationCompletedAt);
                if (records.putIfAbsent(result.fixtureId(), evidence) != null) reject("FIXTURE_ID_DUPLICATE");
            }
            String pageHash = sha256(page.rawPayload());
            retained.add(new RetainedPageEvidence(page.pageNumber(), page.requestCursor(), page.nextCursor(),
                    page.terminal(), page.reportedTotalCount(), page.rawPayload(), pageHash));
            expectedRequestCursor = page.nextCursor();
        }

        if (!terminalSeen) reject("TERMINAL_PAGE_NOT_REACHED");
        if (expectedTotal == null || expectedTotal != records.size()) reject("SOURCE_TOTAL_COUNT_MISMATCH");
        List<String> fixtureIds = List.copyOf(records.keySet());
        String pageSequenceHash = pageSequenceSha256(retained);
        StringBuilder snapshotTranscript = new StringBuilder();
        for (RetainedPageEvidence page : retained) {
            snapshotTranscript.append(page.rawPayload().length()).append(':').append(page.rawPayload());
        }
        String snapshotHash = sha256(snapshotTranscript.toString());
        var provenance = new VerifiedH2HHistoryEvidence.WindowEnumerationProvenance(
                policy.sourceId(), policy.sourceVersion(), policy.enumeratorVersion(), scope,
                retained.size(), expectedTotal, true, pageSequenceHash,
                enumerationStartedAt, enumerationCompletedAt);
        var manifest = new VerifiedH2HHistoryEvidence.WindowManifest(
                current.fixtureId(), current.competitionId(), current.homeTeamId(), current.awayTeamId(),
                from, to, fixtureIds, fixtureIds, snapshotHash,
                VerifiedH2HHistoryEvidence.VerificationStatus.VERIFIED,
                policy.verifier(), enumerationCompletedAt, provenance);
        return new ImportResult(manifest, records, retained);
    }

    static String pageSequenceSha256(List<RetainedPageEvidence> pages) {
        StringBuilder transcript = new StringBuilder();
        appendLengthPrefixed(transcript, "trusted-h2h-page-sequence-v1");
        appendLengthPrefixed(transcript, Integer.toString(pages.size()));
        for (RetainedPageEvidence page : pages) {
            appendLengthPrefixed(transcript, Integer.toString(page.pageNumber()));
            appendLengthPrefixed(transcript, page.requestCursor());
            appendLengthPrefixed(transcript, page.nextCursor());
            appendLengthPrefixed(transcript, Boolean.toString(page.terminal()));
            appendLengthPrefixed(transcript, Integer.toString(page.reportedTotalCount()));
            appendLengthPrefixed(transcript, page.rawPayloadSha256());
        }
        return sha256(transcript.toString());
    }

    private static void appendLengthPrefixed(StringBuilder transcript, String value) {
        if (value == null) {
            transcript.append("-1:");
            return;
        }
        int utf8Length = value.getBytes(StandardCharsets.UTF_8).length;
        transcript.append(utf8Length).append(':').append(value);
    }

    private static String queryScope(String competition, String home, String away, LocalDate from, LocalDate to) {
        return "competition=" + competition + "\n" + "home=" + home + "\n" + "away=" + away + "\n"
                + "fromInclusive=" + from + "\n" + "toExclusive=" + to;
    }

    private static boolean samePair(String home, String away, String otherHome, String otherAway) {
        return (home.equals(otherHome) && away.equals(otherAway))
                || (home.equals(otherAway) && away.equals(otherHome));
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    private static void requireText(String value, String field) {
        if (blank(value)) throw new IllegalArgumentException(field + " must not be blank");
    }
    private static boolean blank(String value) { return value == null || value.isBlank(); }
    private static void reject(String reason) { throw new ImportRejectedException(reason); }
}
