package com.eason.worldcup.integration.oddsharvester;

import org.junit.jupiter.api.Test;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.ByteArrayInputStream;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class FootballDataUkTrustedH2HImportBridgeTest {
    private static final LocalDate CURRENT_DATE = LocalDate.of(2021, 9, 12);
    private static final String COMPETITION = "league:england-premier-league";
    private static final String HOME = "team:fulham";
    private static final String AWAY = "team:arsenal";
    private static final String CSV = "Div,Date,HomeTeam,AwayTeam,FTHG,FTAG,FTR\r\n"
            + "E0,12/09/20,Fulham,Arsenal,0,3,A\r\n";
    private static final byte[] ARTIFACT = CSV.getBytes(StandardCharsets.UTF_8);

    @Test
    void verifiedOfflineArtifactProducesOnlyPerArtifactProjection() {
        var result = importArtifact(verifiedIdentityRegistry());

        assertEquals("2021", result.descriptor().seasonCode());
        assertEquals(sha256(ARTIFACT), result.artifactSha256());
        assertArrayEquals(ARTIFACT, result.artifactBytes());
        byte[] defensiveCopy = result.artifactBytes();
        defensiveCopy[0] ^= 0x01;
        assertArrayEquals(ARTIFACT, result.artifactBytes(), "artifact bytes must be defensively copied");
        assertEquals(List.of("fixture:fulham-arsenal-20200912"),
                result.results().stream().map(TrustedH2HHistoryImporter.SourceResult::fixtureId).toList());
        assertTrue(result.retainedArtifactPayload().contains(sha256(ARTIFACT)));
        assertEquals("bridge-test-signer", result.evidence().signerId());
    }

    @Test
    void projectionRetainsAnImmutableCopyOfTheBytesThatWereVerified() {
        var setup = setup(verifiedIdentityRegistry());
        var bridge = new FootballDataUkTrustedH2HImportBridge(
                new FootballDataUkH2HArtifactAdapter(), setup.importer(), sourceIdentityRegistry());
        byte[] callerOwnedBytes = ARTIFACT.clone();

        var projection = bridge.verifyAndProjectArtifact(
                setup.evidence(), descriptor(), callerOwnedBytes, currentFixture(),
                List.of(canonicalBindingForArtifact()));
        callerOwnedBytes[0] ^= 0x01;

        assertArrayEquals(ARTIFACT, projection.artifactBytes());
    }

    @Test
    void projectionCapabilityIsOwnedOnlyByTheBridgeInstanceThatVerifiedIt() {
        var adapter = new FootballDataUkH2HArtifactAdapter();
        var setup = setup(verifiedIdentityRegistry());
        var identityRegistry = sourceIdentityRegistry();
        var verifyingBridge = new FootballDataUkTrustedH2HImportBridge(
                adapter, setup.importer(), identityRegistry);
        var otherBridge = new FootballDataUkTrustedH2HImportBridge(
                adapter, setup.importer(), identityRegistry);

        var projection = verifyingBridge.verifyAndProjectArtifact(
                setup.evidence(), descriptor(), ARTIFACT, currentFixture(),
                List.of(canonicalBindingForArtifact()));

        // A separately constructed bridge cannot accept a projection minted
        // by another bridge, even when both use equivalent adapters and registries.
        assertTrue(verifyingBridge.owns(projection));
        assertFalse(otherBridge.owns(projection));
    }

    @Test
    void legacySingleArtifactWindowImportRequiresIndependentInventoryCoverage() {
        var prepared = prepare();
        String tampered = prepared.pagePayload().replace("\"homeTeam\":\"Fulham\"",
                "\"homeTeam\":\"Fakeham\"");
        var page = sourcePage(prepared.projected(), tampered);
        var setup = setup(verifiedIdentityRegistry());
        var rejected = assertThrows(TrustedH2HHistoryImporter.ImportRejectedException.class,
                () -> setup.importer().importVerifiedArtifactWindow(setup.evidence(), descriptor(), ARTIFACT,
                        currentFixture(), List.of(page),
                        Instant.parse("2021-09-13T00:00:00Z"), Instant.parse("2021-09-13T00:01:00Z")));
        assertEquals("VERIFIED_INVENTORY_COVERAGE_REQUIRED", rejected.getMessage());
    }

    @Test
    void bridgeRejectsEvidenceForDifferentArtifactDescriptor() {
        var setup = setup(verifiedIdentityRegistry());
        var bridge = new FootballDataUkTrustedH2HImportBridge(
                new FootballDataUkH2HArtifactAdapter(), setup.importer(), sourceIdentityRegistry());
        var mismatchedDescriptor = new FootballDataUkH2HArtifactAdapter.ArtifactDescriptor(
                "2021", "E0", descriptor().sourceUrl(), sha256(new byte[]{1}),
                descriptor().archiveReference(), descriptor().sourceVersion());

        var rejected = assertThrows(TrustedH2HHistoryImporter.ImportRejectedException.class,
                () -> bridge.verifyAndProjectArtifact(setup.evidence(), mismatchedDescriptor,
                        ARTIFACT, currentFixture(), List.of()));
        assertEquals("VERIFIED_ARTIFACT_EVIDENCE_MISMATCH", rejected.getMessage());
    }

    @Test
    void legacySingleArtifactWindowImportCannotUseSelfReportedPageTotals() {
        var prepared = prepare();
        var completePage = sourcePage(prepared.projected(), prepared.pagePayload());
        var incomplete = new TrustedH2HHistoryImporter.SourcePage(
                completePage.sourceId(), completePage.sourceVersion(), completePage.queryScope(),
                completePage.pageNumber(), completePage.requestCursor(), completePage.nextCursor(),
                completePage.terminal(), 2, completePage.results(), completePage.rawPayload());
        var setup = setup(verifiedIdentityRegistry());
        var rejected = assertThrows(TrustedH2HHistoryImporter.ImportRejectedException.class,
                () -> setup.importer().importVerifiedArtifactWindow(setup.evidence(), descriptor(), ARTIFACT,
                        currentFixture(), List.of(incomplete),
                        Instant.parse("2021-09-13T00:00:00Z"), Instant.parse("2021-09-13T00:01:00Z")));
        assertEquals("VERIFIED_INVENTORY_COVERAGE_REQUIRED", rejected.getMessage());
    }

    @Test
    void adapterEnforcesTheHalfOpenWindowEndForRowsWithinThePinnedSeason() {
        var adapter = new FootballDataUkH2HArtifactAdapter();
        byte[] csv = ("Div,Date,HomeTeam,AwayTeam,FTHG,FTAG,FTR\r\n"
                + "E0,29/05/20,Included Home,Included Away,1,0,H\r\n"
                + "E0,30/05/20,Current Home,Current Away,1,0,H\r\n")
                .getBytes(StandardCharsets.UTF_8);
        var descriptor = new FootballDataUkH2HArtifactAdapter.ArtifactDescriptor(
                "2020", "E0", "https://www.football-data.co.uk/mmz4281/2020/E0.csv",
                sha256(csv), "archive:offline-test", "football-data-csv-v1");
        var rows = adapter.parse(descriptor, csv,
                LocalDate.of(2018, 5, 30), LocalDate.of(2020, 5, 30));
        assertEquals(1, rows.size());
        assertEquals(LocalDate.of(2020, 5, 29), rows.get(0).date());
    }

    private static FootballDataUkTrustedH2HImportBridge.VerifiedArtifactProjection importArtifact(
            VerifiedH2HIdentityRegistry identityRegistry) {
        var adapter = new FootballDataUkH2HArtifactAdapter();
        var source = adapter.parse(descriptor(), ARTIFACT,
                CURRENT_DATE.minusMonths(24), CURRENT_DATE).get(0);
        var binding = new FootballDataUkH2HArtifactAdapter.CanonicalFixtureBinding(
                source.sourceFixtureId(), source.homeTeamName(), source.awayTeamName(), source.date(),
                source.homeScore(), source.awayScore(), "fixture:fulham-arsenal-20200912",
                COMPETITION, HOME, AWAY, "review:offline-fixture-2020-09-12", "test-reviewer-v1");
        var setup = setup(identityRegistry);
        var bridge = new FootballDataUkTrustedH2HImportBridge(
                adapter, setup.importer(), sourceIdentityRegistry());
        return bridge.verifyAndProjectArtifact(setup.evidence(), descriptor(), ARTIFACT, currentFixture(),
                List.of(binding));
    }

    private static FootballDataUkH2HArtifactAdapter.CanonicalFixtureBinding canonicalBindingForArtifact() {
        var source = new FootballDataUkH2HArtifactAdapter().parse(
                descriptor(), ARTIFACT, CURRENT_DATE.minusMonths(24), CURRENT_DATE).get(0);
        return new FootballDataUkH2HArtifactAdapter.CanonicalFixtureBinding(
                source.sourceFixtureId(), source.homeTeamName(), source.awayTeamName(), source.date(),
                source.homeScore(), source.awayScore(), "fixture:fulham-arsenal-20200912",
                COMPETITION, HOME, AWAY, "review:offline-fixture-2020-09-12", "test-reviewer-v1");
    }

    private static FootballDataUkH2HSourceIdentityRegistry sourceIdentityRegistry() {
        Instant capturedAt = Instant.parse("2021-09-13T00:00:00Z");
        Instant verifiedAt = Instant.parse("2021-09-14T00:00:00Z");
        LocalDate validFrom = LocalDate.of(2000, 1, 1);
        var teams = List.of(
                new FootballDataUkH2HSourceIdentityRegistry.TeamMapping(
                        "2021", "E0", "Fulham", HOME,
                        FootballDataUkH2HSourceIdentityRegistry.VerificationStatus.VERIFIED,
                        "review:source-fulham", capturedAt, verifiedAt, "offline-review", validFrom, null),
                new FootballDataUkH2HSourceIdentityRegistry.TeamMapping(
                        "2021", "E0", "Arsenal", AWAY,
                        FootballDataUkH2HSourceIdentityRegistry.VerificationStatus.VERIFIED,
                        "review:source-arsenal", capturedAt, verifiedAt, "offline-review", validFrom, null));
        var competitions = List.of(new FootballDataUkH2HSourceIdentityRegistry.CompetitionMapping(
                "2021", "E0", COMPETITION,
                FootballDataUkH2HSourceIdentityRegistry.VerificationStatus.VERIFIED,
                "review:source-competition", capturedAt, verifiedAt, "offline-review", validFrom, null));
        return new FootballDataUkH2HSourceIdentityRegistry(
                FootballDataUkH2HSourceIdentityRegistry.CURRENT_SCHEMA_VERSION, teams, competitions);
    }

    private static Prepared prepare() {
        var adapter = new FootballDataUkH2HArtifactAdapter();
        var descriptor = descriptor();
        var source = adapter.parse(descriptor, ARTIFACT,
                CURRENT_DATE.minusMonths(24), CURRENT_DATE).get(0);
        var binding = new FootballDataUkH2HArtifactAdapter.CanonicalFixtureBinding(
                source.sourceFixtureId(), source.homeTeamName(), source.awayTeamName(), source.date(),
                source.homeScore(), source.awayScore(), "fixture:fulham-arsenal-20200912",
                COMPETITION, HOME, AWAY, "review:offline-fixture-2020-09-12", "test-reviewer-v1");
        var projected = adapter.project(source, binding, COMPETITION);
        String payload = adapter.retainedPagePayload(
                descriptor, ARTIFACT, CURRENT_DATE.minusMonths(24), CURRENT_DATE, List.of(projected));
        return new Prepared(projected, payload);
    }

    private static ImportSetup setup(VerifiedH2HIdentityRegistry identityRegistry) {
        try {
            KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
            Instant capturedAt = Instant.parse("2021-09-13T00:00:00Z");
            var unsigned = new FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation(
                    FootballDataUkH2HArtifactAdapter.SOURCE_ID, descriptor().sourceUrl(), "2021", "E0",
                    "football-data-csv-v1", capturedAt,
                    FootballDataUkH2HSourceEvidenceVerifier.sha256(ARTIFACT),
                    "archive:offline-test", "bridge-test-signer", Base64.getEncoder().encodeToString(new byte[]{1}));
            Signature signature = Signature.getInstance("Ed25519");
            signature.initSign(pair.getPrivate());
            signature.update(FootballDataUkH2HSourceEvidenceVerifier.signingPayload(unsigned));
            var attestation = new FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation(
                    unsigned.sourceId(), unsigned.sourceUrl(), unsigned.seasonCode(), unsigned.divisionCode(),
                    unsigned.sourceVersion(), unsigned.capturedAt(), unsigned.artifactSha256(),
                    unsigned.archiveReference(), unsigned.signerId(), Base64.getEncoder().encodeToString(signature.sign()));
            var signer = new FootballDataUkH2HSourceEvidenceVerifier.TrustedSigner(
                    "bridge-test-signer", Base64.getEncoder().encodeToString(pair.getPublic().getEncoded()),
                    FootballDataUkH2HArtifactAdapter.SOURCE_ID,
                    Instant.parse("2021-01-01T00:00:00Z"), Instant.parse("2022-01-01T00:00:00Z"));
            String registryJson = """
                    {"schemaVersion":2,"keys":[{
                      "signerId":"bridge-test-signer","keyId":"bridge-test-key",
                      "publicKeyX509Base64":"%s","publicKeySha256":"%s",
                      "authorizedSourceIds":["%s"],
                      "authorizedPurposes":["ARTIFACT_PROVENANCE"],
                      "validFromInclusive":"2021-01-01T00:00:00Z",
                      "validToExclusive":"2022-01-01T00:00:00Z",
                      "status":"ACTIVE","revokedAt":null,"supersedesKeyId":null
                    }]}
                    """.formatted(Base64.getEncoder().encodeToString(pair.getPublic().getEncoded()),
                    HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(pair.getPublic().getEncoded())),
                    FootballDataUkH2HArtifactAdapter.SOURCE_ID);
            var trustedRegistry = TrustedH2HTestAccess.signerLoader(
                    new ByteArrayInputStream(registryJson.getBytes(StandardCharsets.UTF_8)),
                    new ObjectMapper().findAndRegisterModules());
            var evidence = trustedRegistry.verifierForAttestation(capturedAt,
                    FootballDataUkH2HArtifactAdapter.SOURCE_ID).orElseThrow().verify(attestation, ARTIFACT);
            var importer = new TrustedH2HHistoryImporter(
                    new TrustedH2HHistoryImporter.SourcePolicy(
                            FootballDataUkH2HArtifactAdapter.SOURCE_ID, "football-data-csv-v1",
                            "offline-single-artifact-enumerator-v1",
                            evidence.verificationKind() + ":" + evidence.signerId()),
                    identityRegistry, trustedRegistry);
            return new ImportSetup(importer, evidence);
        } catch (Exception failure) {
            throw new IllegalStateException("Unable to create offline signed H2H fixture", failure);
        }
    }

    private record ImportSetup(TrustedH2HHistoryImporter importer,
            FootballDataUkH2HSourceEvidenceVerifier.VerifiedArtifactEvidence evidence) { }

    private static TrustedH2HHistoryImporter.SourcePage sourcePage(
            TrustedH2HHistoryImporter.SourceResult result, String rawPayload) {
        String scope = "competition=" + COMPETITION + "\n"
                + "home=" + HOME + "\n"
                + "away=" + AWAY + "\n"
                + "fromInclusive=" + CURRENT_DATE.minusMonths(24) + "\n"
                + "toExclusive=" + CURRENT_DATE;
        return new TrustedH2HHistoryImporter.SourcePage(
                FootballDataUkH2HArtifactAdapter.SOURCE_ID, "football-data-csv-v1", scope,
                1, null, null, true, 1, List.of(result), rawPayload);
    }

    private static VerifiedH2HIdentityRegistry verifiedIdentityRegistry() {
        Instant capturedAt = Instant.parse("2021-09-13T00:00:00Z");
        Instant verifiedAt = Instant.parse("2021-09-14T00:00:00Z");
        var teams = List.of(
                new VerifiedH2HIdentityRegistry.TeamMapping(
                        "REVIEWED_FIXTURE_CATALOG", "provider-home", HOME,
                        VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED,
                        "review:home", capturedAt, verifiedAt, "offline-review",
                        LocalDate.of(2000, 1, 1), null),
                new VerifiedH2HIdentityRegistry.TeamMapping(
                        "REVIEWED_FIXTURE_CATALOG", "provider-away", AWAY,
                        VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED,
                        "review:away", capturedAt, verifiedAt, "offline-review",
                        LocalDate.of(2000, 1, 1), null));
        var competitions = List.of(new VerifiedH2HIdentityRegistry.CompetitionMapping(
                "REVIEWED_FIXTURE_CATALOG", "provider-competition", COMPETITION,
                VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED,
                "review:competition", capturedAt, verifiedAt, "offline-review",
                LocalDate.of(2000, 1, 1), null));
        var bindings = List.of(
                fixtureBinding("fixture:current", "fixture:current", "provider-current-event", CURRENT_DATE, capturedAt, verifiedAt),
                fixtureBinding("football-data.co.uk:2021:E0:row:2",
                        "fixture:fulham-arsenal-20200912", "provider-historical-event", CURRENT_DATE.minusMonths(12), capturedAt, verifiedAt));
        var source = new FootballDataUkH2HArtifactAdapter().parse(
                descriptor(), ARTIFACT, CURRENT_DATE.minusMonths(24), CURRENT_DATE).get(0);
        var artifactRowBinding = new VerifiedH2HIdentityRegistry.ArtifactRowBinding(
                source.sourceFixtureId(), source.artifactSha256(), source.sourceRecordId(),
                source.rawRecordSha256(), source.homeTeamName(), source.awayTeamName(), HOME, AWAY);
        return TrustedH2HTestAccess.identityRegistry(
                teams, competitions, bindings, List.of(artifactRowBinding));
    }

    private static VerifiedH2HIdentityRegistry emptyIdentityRegistry() {
        return TrustedH2HTestAccess.identityRegistry(List.of(), List.of(), List.of());
    }

    private static VerifiedH2HIdentityRegistry.FixtureBinding fixtureBinding(
            String sourceFixtureId, String canonicalFixtureId, String providerFixtureId, LocalDate matchDate,
            Instant capturedAt, Instant verifiedAt) {
        return new VerifiedH2HIdentityRegistry.FixtureBinding(
                sourceFixtureId, canonicalFixtureId, "REVIEWED_FIXTURE_CATALOG", providerFixtureId,
                "provider-competition", "provider-home", "provider-away", matchDate,
                VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED,
                "review:" + providerFixtureId, capturedAt, verifiedAt, "offline-review");
    }

    private static HeadToHeadOpeningOddsAnalyzer.Fixture currentFixture() {
        return new HeadToHeadOpeningOddsAnalyzer.Fixture(
                "fixture:current", COMPETITION, CURRENT_DATE, HOME, AWAY, null, null, Map.of());
    }

    private static FootballDataUkH2HArtifactAdapter.ArtifactDescriptor descriptor() {
        return new FootballDataUkH2HArtifactAdapter.ArtifactDescriptor(
                "2021", "E0", "https://www.football-data.co.uk/mmz4281/2021/E0.csv",
                sha256(ARTIFACT), "archive:offline-test", "football-data-csv-v1");
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private record Prepared(TrustedH2HHistoryImporter.SourceResult projected, String pagePayload) { }
}
