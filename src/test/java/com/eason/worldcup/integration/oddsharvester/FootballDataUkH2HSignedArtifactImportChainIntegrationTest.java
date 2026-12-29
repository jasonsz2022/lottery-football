package com.eason.worldcup.integration.oddsharvester;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class FootballDataUkH2HSignedArtifactImportChainIntegrationTest {
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final LocalDate CURRENT_DATE = LocalDate.of(2021, 9, 12);
    private static final LocalDate HISTORY_DATE = LocalDate.of(2020, 9, 12);
    private static final Instant KEY_START = Instant.parse("2020-01-01T00:00:00Z");
    private static final Instant CAPTURED_AT = Instant.parse("2021-09-13T00:00:00Z");
    private static final Instant KEY_END = Instant.parse("2022-01-01T00:00:00Z");
    private static final Instant VERIFIED_AT = Instant.parse("2021-09-14T00:00:00Z");
    private static final String SOURCE = FootballDataUkH2HArtifactAdapter.SOURCE_ID;
    private static final String SOURCE_URL =
            "https://www.football-data.co.uk/mmz4281/2021/E0.csv";
    private static final String SOURCE_VERSION = "football-data-csv-v1";
    private static final String COMPETITION = "competition:england-premier-league";
    private static final String HOME = "team:fulham";
    private static final String AWAY = "team:arsenal";
    private static final String CURRENT_FIXTURE_ID = "fixture:current";
    private static final String HISTORY_FIXTURE_ID = "fixture:fulham-arsenal-20200912";
    private static final String ARCHIVE_REFERENCE = "offline-test-archive:season-2021:E0";
    private static final byte[] CSV = ("Div,Date,HomeTeam,AwayTeam,FTHG,FTAG,FTR\r\n"
            + "E0,12/09/20,Fulham,Arsenal,0,3,A\r\n")
            .getBytes(StandardCharsets.UTF_8);

    @Test
    void coordinatorVerifiedArtifactWindowCreatesTrustedImportResultAndRetainsExactEvidence() throws Exception {
        KeyPair artifactPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        KeyPair inventoryPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        String artifactPublic = Base64.getEncoder().encodeToString(artifactPair.getPublic().getEncoded());
        String inventoryPublic = Base64.getEncoder().encodeToString(inventoryPair.getPublic().getEncoded());
        String artifactFingerprint = FootballDataUkH2HSourceEvidenceVerifier.sha256(
                artifactPair.getPublic().getEncoded());
        String inventoryFingerprint = FootballDataUkH2HSourceEvidenceVerifier.sha256(
                inventoryPair.getPublic().getEncoded());
        String signerJson = """
                {"schemaVersion":2,"keys":[
                  {"signerId":"reviewer-test","keyId":"artifact-key-1",
                   "publicKeyX509Base64":"%s","publicKeySha256":"%s",
                   "authorizedSourceIds":["%s"],"authorizedPurposes":["ARTIFACT_PROVENANCE"],
                   "validFromInclusive":"2020-01-01T00:00:00Z","validToExclusive":"2022-01-01T00:00:00Z",
                   "status":"ACTIVE","revokedAt":null,"supersedesKeyId":null},
                  {"signerId":"inventory-reviewer","keyId":"inventory-key-1",
                   "publicKeyX509Base64":"%s","publicKeySha256":"%s",
                   "authorizedSourceIds":["%s"],"authorizedPurposes":["INVENTORY_COVERAGE"],
                   "validFromInclusive":"2020-01-01T00:00:00Z","validToExclusive":"2022-01-01T00:00:00Z",
                   "status":"ACTIVE","revokedAt":null,"supersedesKeyId":null}
                ]}
                """.formatted(artifactPublic, artifactFingerprint, SOURCE,
                inventoryPublic, inventoryFingerprint, SOURCE);
        var signerLoader = load(signerJson);

        var artifactAttestation = signed(artifactPair, "reviewer-test", CSV);
        var artifactEvidence = signerLoader.verifierForAttestation(CAPTURED_AT, SOURCE)
                .orElseThrow().verify(artifactAttestation, CSV);
        var descriptor = new FootballDataUkH2HArtifactAdapter.ArtifactDescriptor(
                artifactEvidence.seasonCode(), artifactEvidence.divisionCode(), artifactEvidence.sourceUrl(),
                artifactEvidence.artifactSha256(), artifactEvidence.archiveReference(), artifactEvidence.sourceVersion());

        String expectedPlayedMatchSetDigest = new FootballDataUkH2HArtifactAdapter().playedMatchSetSha256(
                descriptor, CSV, LocalDate.of(2019, 8, 1), LocalDate.of(2022, 8, 1));
        String inventoryJson = """
                {
                  "schemaVersion": 4,
                  "inventoryVersion": "reviewed-inventory-v4",
                  "evidenceReference": "independent-review-2021-09",
                  "reviewer": "inventory-reviewer",
                  "seasons": [{
                    "seasonCode": "2021",
                    "seasonStartInclusive": "2019-08-01",
                    "seasonEndExclusive": "2022-08-01",
                    "divisions": ["E0"],
                    "expectedPlayedMatchCounts": {"E0": 1},
                    "expectedPlayedMatchSetSha256": {"E0": "%s"}
                  }]
                }
                """.formatted(expectedPlayedMatchSetDigest);
        byte[] inventoryBytes = inventoryJson.getBytes(StandardCharsets.UTF_8);
        var unsignedInventoryAttestation =
                new FootballDataUkH2HInventoryEvidenceVerifier.SignedInventoryAttestation(
                        SOURCE, 4, "reviewed-inventory-v4", CAPTURED_AT,
                        "independent-review-2021-09", "inventory-reviewer", "inventory-reviewer", "placeholder");
        Signature inventorySignature = Signature.getInstance("Ed25519");
        inventorySignature.initSign(inventoryPair.getPrivate());
        inventorySignature.update(FootballDataUkH2HInventoryEvidenceVerifier.signingPayload(
                unsignedInventoryAttestation,
                FootballDataUkH2HSourceEvidenceVerifier.sha256(inventoryBytes)));
        var inventoryAttestation = new FootballDataUkH2HInventoryEvidenceVerifier.SignedInventoryAttestation(
                unsignedInventoryAttestation.sourceId(), unsignedInventoryAttestation.schemaVersion(),
                unsignedInventoryAttestation.inventoryVersion(), unsignedInventoryAttestation.capturedAt(),
                unsignedInventoryAttestation.evidenceReference(), unsignedInventoryAttestation.reviewer(),
                unsignedInventoryAttestation.signerId(),
                Base64.getEncoder().encodeToString(inventorySignature.sign()));
        var inventoryLoader = TrustedH2HTestAccess.inventoryLoader(
                new ByteArrayInputStream(inventoryBytes), MAPPER);
        var inventoryEvidence = inventoryLoader.verifyEvidence(inventoryAttestation, signerLoader);

        var adapter = new FootballDataUkH2HArtifactAdapter();
        var source = adapter.parse(descriptor, CSV, CURRENT_DATE.minusMonths(24), CURRENT_DATE).get(0);
        var canonicalBinding = new FootballDataUkH2HArtifactAdapter.CanonicalFixtureBinding(
                source.sourceFixtureId(), source.homeTeamName(), source.awayTeamName(), source.date(),
                source.homeScore(), source.awayScore(), HISTORY_FIXTURE_ID, COMPETITION, HOME, AWAY,
                "offline-identity-review:fixture-row-2", "offline-identity-reviewer");
        var importer = new TrustedH2HHistoryImporter(
                new TrustedH2HHistoryImporter.SourcePolicy(
                        SOURCE, SOURCE_VERSION, "football-data-uk-season-division-inventory-v1",
                        artifactEvidence.verificationKind() + ":" + artifactEvidence.signerId()),
                verifiedIdentityRegistry(), signerLoader);
        var bridge = new FootballDataUkTrustedH2HImportBridge(adapter, importer, sourceIdentityRegistry());
        var coordinator = new FootballDataUkH2HWindowCoordinator(inventoryLoader, bridge);
        var artifactInput = new FootballDataUkH2HWindowCoordinator.ArtifactInput(
                artifactEvidence, descriptor, CSV, List.of(canonicalBinding));
        var missingArtifact = assertThrows(IllegalArgumentException.class,
                () -> coordinator.verifyAndProjectWindow(
                        inventoryEvidence, currentFixture(), List.of()));
        assertEquals("INVENTORY_ARTIFACT_MISSING", missingArtifact.getMessage());
        var duplicateArtifact = assertThrows(IllegalArgumentException.class,
                () -> coordinator.verifyAndProjectWindow(
                        inventoryEvidence, currentFixture(), List.of(artifactInput, artifactInput)));
        assertEquals("INVENTORY_ARTIFACT_DUPLICATE", duplicateArtifact.getMessage());

        var projection = coordinator.verifyAndProjectWindow(
                inventoryEvidence, currentFixture(), List.of(artifactInput));

        var imported = importer.importVerifiedArtifactWindow(
                coordinator, projection, currentFixture(), VERIFIED_AT, VERIFIED_AT);

        assertEquals(List.of(HISTORY_FIXTURE_ID), imported.manifest().expectedFixtureIds());
        assertNotNull(imported.manifest().artifactEnumerationProvenance());
        assertEquals(1, imported.manifest().artifactEnumerationProvenance().artifactCount());
        assertEquals(1, imported.manifest().artifactEnumerationProvenance().reportedFixtureCount());
        assertTrue(imported.retainedPages().isEmpty());
        assertArrayEquals(inventoryBytes, imported.retainedInventoryDocumentBytes());
        assertEquals("inventory-reviewer", imported.retainedInventoryDocument().signerId());
        assertEquals(1, imported.retainedArtifacts().size());
        assertArrayEquals(CSV, imported.retainedArtifacts().get(0).artifactBytes());
        byte[] exposedArtifactBytes = imported.retainedArtifacts().get(0).artifactBytes();
        exposedArtifactBytes[0] ^= 0x01;
        assertArrayEquals(CSV, imported.retainedArtifacts().get(0).artifactBytes());

        var historyFixture = new HeadToHeadOpeningOddsAnalyzer.Fixture(
                HISTORY_FIXTURE_ID, COMPETITION, HISTORY_DATE, HOME, AWAY, null, null, Map.of());
        var validation = new VerifiedH2HHistoryEvidence(imported).validate(
                currentFixture(), List.of(historyFixture));
        assertTrue(validation.valid(), validation.reason());
        assertEquals(0, validation.history().get(0).homeScore());
        assertEquals(3, validation.history().get(0).awayScore());
    }


    @Test
    void signedArtifactsAcrossThreeSeasonsAreAggregatedThroughOneVerifiedImportChain() throws Exception {
        record SeasonArtifact(
                String season, String start, String end, String date,
                String historyFixtureId, byte[] bytes) { }

        List<SeasonArtifact> seasons = List.of(
                new SeasonArtifact("2020", "2019-08-01", "2020-08-01", "13/09/19",
                        "fixture:fulham-arsenal-20190913",
                        (HEADER_CSV + "E0,13/09/19,Fulham,Arsenal,1,0,H\\r\\n").getBytes(StandardCharsets.UTF_8)),
                new SeasonArtifact("2021", "2020-08-01", "2021-08-01", "12/09/20",
                        "fixture:fulham-arsenal-20200912",
                        (HEADER_CSV + "E0,12/09/20,Fulham,Arsenal,0,3,A\\r\\n").getBytes(StandardCharsets.UTF_8)),
                new SeasonArtifact("2122", "2021-08-01", "2022-08-01", "11/09/21",
                        "fixture:fulham-arsenal-20210911",
                        (HEADER_CSV + "E0,11/09/21,Fulham,Arsenal,2,1,H\\r\\n").getBytes(StandardCharsets.UTF_8)));

        KeyPair artifactPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        KeyPair inventoryPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        String artifactPublic = Base64.getEncoder().encodeToString(artifactPair.getPublic().getEncoded());
        String inventoryPublic = Base64.getEncoder().encodeToString(inventoryPair.getPublic().getEncoded());
        String artifactFingerprint = FootballDataUkH2HSourceEvidenceVerifier.sha256(
                artifactPair.getPublic().getEncoded());
        String inventoryFingerprint = FootballDataUkH2HSourceEvidenceVerifier.sha256(
                inventoryPair.getPublic().getEncoded());
        String signerJson = """
                {"schemaVersion":2,"keys":[
                  {"signerId":"reviewer-test","keyId":"artifact-key-1",
                   "publicKeyX509Base64":"%s","publicKeySha256":"%s",
                   "authorizedSourceIds":["%s"],"authorizedPurposes":["ARTIFACT_PROVENANCE"],
                   "validFromInclusive":"2020-01-01T00:00:00Z","validToExclusive":"2022-01-01T00:00:00Z",
                   "status":"ACTIVE","revokedAt":null,"supersedesKeyId":null},
                  {"signerId":"inventory-reviewer","keyId":"inventory-key-1",
                   "publicKeyX509Base64":"%s","publicKeySha256":"%s",
                   "authorizedSourceIds":["%s"],"authorizedPurposes":["INVENTORY_COVERAGE"],
                   "validFromInclusive":"2020-01-01T00:00:00Z","validToExclusive":"2022-01-01T00:00:00Z",
                   "status":"ACTIVE","revokedAt":null,"supersedesKeyId":null}
                ]}
                """.formatted(artifactPublic, artifactFingerprint, SOURCE,
                inventoryPublic, inventoryFingerprint, SOURCE);
        var signerLoader = load(signerJson);
        var adapter = new FootballDataUkH2HArtifactAdapter();
        List<FootballDataUkH2HWindowCoordinator.ArtifactInput> inputs = new java.util.ArrayList<>();
        List<VerifiedH2HIdentityRegistry.FixtureBinding> fixtureBindings = new java.util.ArrayList<>();
        List<VerifiedH2HIdentityRegistry.ArtifactRowBinding> rowBindings = new java.util.ArrayList<>();
        List<FootballDataUkH2HSourceIdentityRegistry.TeamMapping> sourceTeamMappings =
                new java.util.ArrayList<>();
        List<FootballDataUkH2HSourceIdentityRegistry.CompetitionMapping> sourceCompetitionMappings =
                new java.util.ArrayList<>();
        List<String> expectedFixtureIds = new java.util.ArrayList<>();
        StringBuilder seasonJson = new StringBuilder();
        int index = 0;

        for (SeasonArtifact season : seasons) {
            String sourceUrl = "https://www.football-data.co.uk/mmz4281/" + season.season() + "/E0.csv";
            String archiveReference = "offline-test-archive:season-" + season.season() + ":E0";
            var attestation = signed(artifactPair, "reviewer-test", season.bytes(),
                    season.season(), sourceUrl, archiveReference);
            var evidence = signerLoader.verifierForAttestation(CAPTURED_AT, SOURCE)
                    .orElseThrow().verify(attestation, season.bytes());
            var descriptor = new FootballDataUkH2HArtifactAdapter.ArtifactDescriptor(
                    evidence.seasonCode(), evidence.divisionCode(), evidence.sourceUrl(),
                    evidence.artifactSha256(), evidence.archiveReference(), evidence.sourceVersion());
            LocalDate seasonStart = LocalDate.parse(season.start());
            LocalDate seasonEnd = LocalDate.parse(season.end());
            String rowSetDigest = adapter.playedMatchSetSha256(
                    descriptor, season.bytes(), seasonStart, seasonEnd);
            if (index > 0) seasonJson.append(",");
            seasonJson.append("""
                    {"seasonCode":"%s","seasonStartInclusive":"%s","seasonEndExclusive":"%s",
                     "divisions":["E0"],"expectedPlayedMatchCounts":{"E0":1},
                     "expectedPlayedMatchSetSha256":{"E0":"%s"}}
                    """.formatted(season.season(), season.start(), season.end(), rowSetDigest));

            var source = adapter.parse(descriptor, season.bytes(),
                    CURRENT_DATE.minusMonths(24), CURRENT_DATE).get(0);
            String sourceFixtureId = source.sourceFixtureId();
            String historyFixtureId = season.historyFixtureId();
            expectedFixtureIds.add(historyFixtureId);
            var canonicalBinding = new FootballDataUkH2HArtifactAdapter.CanonicalFixtureBinding(
                    sourceFixtureId, source.homeTeamName(), source.awayTeamName(), source.date(),
                    source.homeScore(), source.awayScore(), historyFixtureId, COMPETITION, HOME, AWAY,
                    "offline-identity-review:fixture-row-" + season.season(), "offline-identity-reviewer");
            inputs.add(new FootballDataUkH2HWindowCoordinator.ArtifactInput(
                    evidence, descriptor, season.bytes(), List.of(canonicalBinding)));

            fixtureBindings.add(fixtureBinding(sourceFixtureId, historyFixtureId,
                    "provider-event-" + season.season(), source.date()));
            rowBindings.add(new VerifiedH2HIdentityRegistry.ArtifactRowBinding(
                    sourceFixtureId, source.artifactSha256(), source.sourceRecordId(),
                    source.rawRecordSha256(), source.homeTeamName(), source.awayTeamName(), HOME, AWAY));
            sourceTeamMappings.add(new FootballDataUkH2HSourceIdentityRegistry.TeamMapping(
                    season.season(), "E0", "Fulham", HOME,
                    FootballDataUkH2HSourceIdentityRegistry.VerificationStatus.VERIFIED,
                    "offline-source-identity-review:fulham:" + season.season(), CAPTURED_AT, VERIFIED_AT,
                    "offline-source-identity-reviewer", seasonStart, seasonEnd));
            sourceTeamMappings.add(new FootballDataUkH2HSourceIdentityRegistry.TeamMapping(
                    season.season(), "E0", "Arsenal", AWAY,
                    FootballDataUkH2HSourceIdentityRegistry.VerificationStatus.VERIFIED,
                    "offline-source-identity-review:arsenal:" + season.season(), CAPTURED_AT, VERIFIED_AT,
                    "offline-source-identity-reviewer", seasonStart, seasonEnd));
            sourceCompetitionMappings.add(new FootballDataUkH2HSourceIdentityRegistry.CompetitionMapping(
                    season.season(), "E0", COMPETITION,
                    FootballDataUkH2HSourceIdentityRegistry.VerificationStatus.VERIFIED,
                    "offline-source-identity-review:competition:" + season.season(), CAPTURED_AT, VERIFIED_AT,
                    "offline-source-identity-reviewer", seasonStart, seasonEnd));
            index++;
        }

        String inventoryJson = """
                {"schemaVersion":4,"inventoryVersion":"reviewed-multi-season-inventory-v4",
                 "evidenceReference":"independent-review-multi-season-offline-fixture",
                 "reviewer":"inventory-reviewer","seasons":[%s]}
                """.formatted(seasonJson);
        byte[] inventoryBytes = inventoryJson.getBytes(StandardCharsets.UTF_8);
        var unsignedInventoryAttestation =
                new FootballDataUkH2HInventoryEvidenceVerifier.SignedInventoryAttestation(
                        SOURCE, 4, "reviewed-multi-season-inventory-v4", CAPTURED_AT,
                        "independent-review-multi-season-offline-fixture", "inventory-reviewer",
                        "inventory-reviewer", "placeholder");
        Signature inventorySignature = Signature.getInstance("Ed25519");
        inventorySignature.initSign(inventoryPair.getPrivate());
        inventorySignature.update(FootballDataUkH2HInventoryEvidenceVerifier.signingPayload(
                unsignedInventoryAttestation,
                FootballDataUkH2HSourceEvidenceVerifier.sha256(inventoryBytes)));
        var inventoryAttestation = new FootballDataUkH2HInventoryEvidenceVerifier.SignedInventoryAttestation(
                unsignedInventoryAttestation.sourceId(), unsignedInventoryAttestation.schemaVersion(),
                unsignedInventoryAttestation.inventoryVersion(), unsignedInventoryAttestation.capturedAt(),
                unsignedInventoryAttestation.evidenceReference(), unsignedInventoryAttestation.reviewer(),
                unsignedInventoryAttestation.signerId(),
                Base64.getEncoder().encodeToString(inventorySignature.sign()));
        var inventoryLoader = TrustedH2HTestAccess.inventoryLoader(
                new ByteArrayInputStream(inventoryBytes), MAPPER);
        var inventoryEvidence = inventoryLoader.verifyEvidence(inventoryAttestation, signerLoader);

        var sourceIdentityRegistry = new FootballDataUkH2HSourceIdentityRegistry(
                FootballDataUkH2HSourceIdentityRegistry.CURRENT_SCHEMA_VERSION,
                sourceTeamMappings, sourceCompetitionMappings);
        fixtureBindings.add(fixtureBinding(CURRENT_FIXTURE_ID, CURRENT_FIXTURE_ID,
                "provider-current-event", CURRENT_DATE));
        var identityTeams = List.of(team("provider-home", HOME), team("provider-away", AWAY));
        var identityCompetition = new VerifiedH2HIdentityRegistry.CompetitionMapping(
                "REVIEWED_FIXTURE_CATALOG", "provider-competition", COMPETITION,
                VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED,
                "offline-identity-review:competition", CAPTURED_AT, VERIFIED_AT,
                "offline-identity-reviewer", LocalDate.of(2000, 1, 1), null);
        var identityRegistry = TrustedH2HTestAccess.identityRegistry(
                identityTeams, List.of(identityCompetition), fixtureBindings, rowBindings);
        var importer = new TrustedH2HHistoryImporter(
                new TrustedH2HHistoryImporter.SourcePolicy(
                        SOURCE, SOURCE_VERSION, "football-data-uk-season-division-inventory-v1",
                        inputs.get(0).evidence().verificationKind() + ":reviewer-test"),
                identityRegistry, signerLoader);
        var bridge = new FootballDataUkTrustedH2HImportBridge(adapter, importer, sourceIdentityRegistry);
        var coordinator = new FootballDataUkH2HWindowCoordinator(inventoryLoader, bridge);


        var secondInput = inputs.get(1);
        var secondBinding = secondInput.canonicalBindings().get(0);
        var conflictingBinding = new FootballDataUkH2HArtifactAdapter.CanonicalFixtureBinding(
                secondBinding.sourceFixtureId(), secondBinding.sourceHomeTeamName(),
                secondBinding.sourceAwayTeamName(), secondBinding.sourceDate(),
                secondBinding.sourceHomeScore(), secondBinding.sourceAwayScore(), expectedFixtureIds.get(0),
                secondBinding.canonicalCompetitionId(), secondBinding.canonicalHomeTeamId(),
                secondBinding.canonicalAwayTeamId(), secondBinding.evidenceReference(),
                secondBinding.reviewer());
        var conflictingSecondInput = new FootballDataUkH2HWindowCoordinator.ArtifactInput(
                secondInput.evidence(), secondInput.descriptor(), secondInput.artifactBytes(),
                List.of(conflictingBinding));
        List<FootballDataUkH2HWindowCoordinator.ArtifactInput> duplicateFixtureInputs =
                new java.util.ArrayList<>(inputs);
        duplicateFixtureInputs.set(1, conflictingSecondInput);
        var duplicateAcrossArtifacts = assertThrows(IllegalArgumentException.class,
                () -> coordinator.verifyAndProjectWindow(
                        inventoryEvidence, currentFixture(), duplicateFixtureInputs));
        assertEquals("INVENTORY_WINDOW_RESULT_DUPLICATE", duplicateAcrossArtifacts.getMessage());

        var projection = coordinator.verifyAndProjectWindow(inventoryEvidence, currentFixture(), inputs);
        assertEquals(3, projection.artifacts().size());
        assertEquals(3, projection.results().size());
        assertEquals(expectedFixtureIds,
                projection.results().stream().map(TrustedH2HHistoryImporter.SourceResult::fixtureId).toList());

        var imported = importer.importVerifiedArtifactWindow(
                coordinator, projection, currentFixture(), VERIFIED_AT, VERIFIED_AT);
        assertEquals(expectedFixtureIds, imported.manifest().expectedFixtureIds());
        assertEquals(3, imported.manifest().artifactEnumerationProvenance().artifactCount());
        assertEquals(3, imported.manifest().artifactEnumerationProvenance().reportedFixtureCount());
        assertEquals(3, imported.retainedArtifacts().size());
        assertEquals(3, imported.fixtureResults().size());
        assertArrayEquals(inventoryBytes, imported.retainedInventoryDocumentBytes());
        for (int i = 0; i < seasons.size(); i++) {
            assertArrayEquals(seasons.get(i).bytes(), imported.retainedArtifacts().get(i).artifactBytes());
        }

        List<HeadToHeadOpeningOddsAnalyzer.Fixture> historyFixtures = List.of(
                new HeadToHeadOpeningOddsAnalyzer.Fixture(
                        expectedFixtureIds.get(0), COMPETITION, LocalDate.parse("2019-09-13"),
                        HOME, AWAY, 1, 0, Map.of()),
                new HeadToHeadOpeningOddsAnalyzer.Fixture(
                        expectedFixtureIds.get(1), COMPETITION, LocalDate.parse("2020-09-12"),
                        HOME, AWAY, 0, 3, Map.of()),
                new HeadToHeadOpeningOddsAnalyzer.Fixture(
                        expectedFixtureIds.get(2), COMPETITION, LocalDate.parse("2021-09-11"),
                        HOME, AWAY, 2, 1, Map.of()));
        var validation = new VerifiedH2HHistoryEvidence(imported).validate(currentFixture(), historyFixtures);
        assertTrue(validation.valid(), validation.reason());
        assertEquals(3, validation.history().size());
    }

    @Test
    void callerCannotConstructTrustedRegistryLoaderFromCallerSelectedResourceLoader() throws Exception {
        var constructor = FootballDataUkH2HTrustedSignerRegistryLoader.class.getDeclaredConstructor(
                org.springframework.core.io.ResourceLoader.class, ObjectMapper.class, String.class);
        assertTrue(Modifier.isPrivate(constructor.getModifiers()),
                "trusted signer registry construction must be private");
        var inputConstructor = FootballDataUkH2HTrustedSignerRegistryLoader.class.getDeclaredConstructor(
                java.io.InputStream.class, ObjectMapper.class);
        assertTrue(Modifier.isPrivate(inputConstructor.getModifiers()),
                "caller-supplied signer registry streams must not be constructible");
    }

    @Test
    void callerCannotConstructIdentityRegistryFromCallerSelectedMappings() throws Exception {
        var constructor = VerifiedH2HIdentityRegistry.class.getDeclaredConstructor(
                List.class, List.class, List.class);
        assertTrue(Modifier.isPrivate(constructor.getModifiers()),
                "identity registry construction must be private");
    }

    @Test
    void signedArtifactImportRejectsCallerSuppliedAlwaysTrueIdentityVerifier() throws Exception {
        KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        var attestation = signed(pair, "reviewer-test", CSV);
        var trustedRegistry = load(document(activeEntry(pair)));
        var evidence = trustedRegistry.verifierForAttestation(CAPTURED_AT, SOURCE)
                .orElseThrow().verify(attestation, CSV);
        var descriptor = new FootballDataUkH2HArtifactAdapter.ArtifactDescriptor(
                evidence.seasonCode(), evidence.divisionCode(), evidence.sourceUrl(),
                evidence.artifactSha256(), evidence.archiveReference(), evidence.sourceVersion());
        var callerControlledImporter = new TrustedH2HHistoryImporter(
                new TrustedH2HHistoryImporter.SourcePolicy(
                        SOURCE, SOURCE_VERSION, "offline-single-artifact-enumerator-v1",
                        evidence.verificationKind() + ":" + evidence.signerId()),
                (sourceFixtureId, result, current) -> true, trustedRegistry);

        var rejected = assertThrows(TrustedH2HHistoryImporter.ImportRejectedException.class,
                () -> callerControlledImporter.importVerifiedArtifactWindow(
                        evidence, descriptor, CSV, currentFixture(), List.of(), VERIFIED_AT, VERIFIED_AT));
        assertEquals("VERIFIED_IDENTITY_REGISTRY_REQUIRED", rejected.getMessage());
    }

    @Test
    void signedArtifactIsVerifiedAndProjectedWithoutCreatingWindowManifest() throws Exception {
        KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        var attestation = signed(pair, "reviewer-test", CSV);
        var trustedRegistry = load(document(activeEntry(pair)));
        var evidence = trustedRegistry.verifierForAttestation(CAPTURED_AT, SOURCE)
                .orElseThrow().verify(attestation, CSV);
        var descriptor = new FootballDataUkH2HArtifactAdapter.ArtifactDescriptor(
                evidence.seasonCode(), evidence.divisionCode(), evidence.sourceUrl(),
                evidence.artifactSha256(), evidence.archiveReference(), evidence.sourceVersion());
        var importer = new TrustedH2HHistoryImporter(
                new TrustedH2HHistoryImporter.SourcePolicy(
                        SOURCE, SOURCE_VERSION, "offline-single-artifact-enumerator-v1",
                        evidence.verificationKind() + ":" + evidence.signerId()),
                verifiedIdentityRegistry(), trustedRegistry);
        var bridge = new FootballDataUkTrustedH2HImportBridge(
                new FootballDataUkH2HArtifactAdapter(), importer, sourceIdentityRegistry());
        var source = new FootballDataUkH2HArtifactAdapter().parse(
                descriptor, CSV, CURRENT_DATE.minusMonths(24), CURRENT_DATE).get(0);
        var binding = new FootballDataUkH2HArtifactAdapter.CanonicalFixtureBinding(
                source.sourceFixtureId(), source.homeTeamName(), source.awayTeamName(), source.date(),
                source.homeScore(), source.awayScore(), HISTORY_FIXTURE_ID, COMPETITION, HOME, AWAY,
                "offline-identity-review:fixture-row-2", "offline-identity-reviewer");

        var projection = bridge.verifyAndProjectArtifact(
                evidence, descriptor, CSV, currentFixture(), List.of(binding));

        assertEquals(List.of(HISTORY_FIXTURE_ID),
                projection.results().stream().map(TrustedH2HHistoryImporter.SourceResult::fixtureId).toList());
        assertEquals(evidence.artifactSha256(), projection.artifactSha256());
        assertTrue(projection.retainedArtifactPayload().contains(
                Base64.getEncoder().encodeToString(CSV)));
        assertEquals(0, projection.results().get(0).homeScore());
        assertEquals(3, projection.results().get(0).awayScore());
    }
    @Test
    void signedArtifactSourceIdentityProjectionDoesNotCreateWindowManifest() throws Exception {
        KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        var attestation = signed(pair, "reviewer-test", CSV);
        var trustedRegistry = load(document(activeEntry(pair)));
        var evidence = trustedRegistry.verifierForAttestation(CAPTURED_AT, SOURCE)
                .orElseThrow().verify(attestation, CSV);
        var descriptor = new FootballDataUkH2HArtifactAdapter.ArtifactDescriptor(
                evidence.seasonCode(), evidence.divisionCode(), evidence.sourceUrl(),
                evidence.artifactSha256(), evidence.archiveReference(), evidence.sourceVersion());
        var adapter = new FootballDataUkH2HArtifactAdapter();
        var source = adapter.parse(descriptor, CSV, CURRENT_DATE.minusMonths(24), CURRENT_DATE).get(0);
        var binding = new FootballDataUkH2HArtifactAdapter.CanonicalFixtureBinding(
                source.sourceFixtureId(), source.homeTeamName(), source.awayTeamName(), source.date(),
                source.homeScore(), source.awayScore(), HISTORY_FIXTURE_ID, COMPETITION, HOME, AWAY,
                "offline-identity-review:fixture-row-2", "offline-identity-reviewer");
        var importer = new TrustedH2HHistoryImporter(
                new TrustedH2HHistoryImporter.SourcePolicy(
                        SOURCE, SOURCE_VERSION, "offline-single-artifact-enumerator-v1",
                        evidence.verificationKind() + ":" + evidence.signerId()),
                verifiedIdentityRegistry(), trustedRegistry);
        var bridge = new FootballDataUkTrustedH2HImportBridge(
                adapter, importer, sourceIdentityRegistry());

        var projection = bridge.verifyAndProjectArtifact(
                evidence, descriptor, CSV, currentFixture(), List.of(binding));

        assertEquals(List.of(HISTORY_FIXTURE_ID),
                projection.results().stream().map(TrustedH2HHistoryImporter.SourceResult::fixtureId).toList());
        assertEquals(0, projection.results().get(0).homeScore());
        assertEquals(3, projection.results().get(0).awayScore());
        assertFalse(projection.retainedArtifactPayload().isBlank());
    }
    @Test
    void legacySingleArtifactWindowImportRejectsCallerForgedPageWithoutInventoryCoverage() throws Exception {
        KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        var attestation = signed(pair, "reviewer-test", CSV);
        var trustedRegistry = load(document(activeEntry(pair)));
        var evidence = trustedRegistry.verifierForAttestation(CAPTURED_AT, SOURCE)
                .orElseThrow().verify(attestation, CSV);
        var descriptor = new FootballDataUkH2HArtifactAdapter.ArtifactDescriptor(
                evidence.seasonCode(), evidence.divisionCode(), evidence.sourceUrl(),
                evidence.artifactSha256(), evidence.archiveReference(), evidence.sourceVersion());
        var adapter = new FootballDataUkH2HArtifactAdapter();
        var source = adapter.parse(descriptor, CSV, CURRENT_DATE.minusMonths(24), CURRENT_DATE).get(0);
        var binding = new FootballDataUkH2HArtifactAdapter.CanonicalFixtureBinding(
                source.sourceFixtureId(), source.homeTeamName(), source.awayTeamName(), source.date(),
                source.homeScore(), source.awayScore(), HISTORY_FIXTURE_ID, COMPETITION, HOME, AWAY,
                "offline-identity-review:fixture-row-2", "offline-identity-reviewer");
        var genuine = adapter.project(source, binding, COMPETITION);
        String genuinePayload = adapter.retainedPagePayload(
                descriptor, CSV, CURRENT_DATE.minusMonths(24), CURRENT_DATE, List.of(genuine));

        var pageJson = (com.fasterxml.jackson.databind.node.ObjectNode) MAPPER.readTree(genuinePayload);
        var forgedRecord = (com.fasterxml.jackson.databind.node.ObjectNode) pageJson.path("results").get(0);
        forgedRecord.put("FTHG", 9);
        String forgedRecordPayload = MAPPER.writeValueAsString(forgedRecord);
        var forgedResult = new TrustedH2HHistoryImporter.SourceResult(
                genuine.sourceFixtureId(), genuine.fixtureId(), genuine.sourceRecordId(),
                genuine.competitionId(), genuine.date(), genuine.homeTeamId(), genuine.awayTeamId(),
                9, genuine.awayScore(), forgedRecordPayload);
        String scope = "competition=" + COMPETITION + "\n"
                + "home=" + HOME + "\n"
                + "away=" + AWAY + "\n"
                + "fromInclusive=" + CURRENT_DATE.minusMonths(24) + "\n"
                + "toExclusive=" + CURRENT_DATE;
        var page = new TrustedH2HHistoryImporter.SourcePage(
                SOURCE, SOURCE_VERSION, scope, 1, null, null, true, 1,
                List.of(forgedResult), MAPPER.writeValueAsString(pageJson));
        var importer = new TrustedH2HHistoryImporter(
                new TrustedH2HHistoryImporter.SourcePolicy(
                        SOURCE, SOURCE_VERSION, "offline-single-artifact-enumerator-v1",
                        evidence.verificationKind() + ":" + evidence.signerId()),
                verifiedIdentityRegistry(), trustedRegistry);

        var rejected = assertThrows(TrustedH2HHistoryImporter.ImportRejectedException.class,
                () -> importer.importVerifiedArtifactWindow(evidence, descriptor, CSV,
                        currentFixture(), List.of(page), VERIFIED_AT, VERIFIED_AT));
        assertEquals("VERIFIED_INVENTORY_COVERAGE_REQUIRED", rejected.getMessage());
    }

    @Test
    void rejectsArtifactBytesChangedAfterReviewerAttestation() throws Exception {
        KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        var attestation = signed(pair, "reviewer-test", CSV);
        var verifier = verifier(activeEntry(pair));

        var error = assertThrows(IllegalArgumentException.class,
                () -> verifier.verify(attestation, "tampered".getBytes(StandardCharsets.UTF_8)));
        assertEquals("ARTIFACT_BYTES_DIGEST_MISMATCH", error.getMessage());
    }

    @Test
    void importerRejectsArtifactBytesDifferentFromVerifiedCapability() throws Exception {
        KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        var attestation = signed(pair, "reviewer-test", CSV);
        var trustedRegistry = load(document(activeEntry(pair)));
        var evidence = trustedRegistry.verifierForAttestation(CAPTURED_AT, SOURCE)
                .orElseThrow().verify(attestation, CSV);
        var descriptor = new FootballDataUkH2HArtifactAdapter.ArtifactDescriptor(
                evidence.seasonCode(), evidence.divisionCode(), evidence.sourceUrl(),
                evidence.artifactSha256(), evidence.archiveReference(), evidence.sourceVersion());
        var importer = new TrustedH2HHistoryImporter(
                new TrustedH2HHistoryImporter.SourcePolicy(
                        SOURCE, SOURCE_VERSION, "offline-single-artifact-enumerator-v1",
                        evidence.verificationKind() + ":" + evidence.signerId()),
                verifiedIdentityRegistry(), trustedRegistry);

        var rejected = assertThrows(TrustedH2HHistoryImporter.ImportRejectedException.class,
                () -> importer.importVerifiedArtifactWindow(
                        evidence, descriptor, "tampered".getBytes(StandardCharsets.UTF_8),
                        null, null, null, null));
        assertEquals("VERIFIED_ARTIFACT_EVIDENCE_MISMATCH", rejected.getMessage());
    }

    @Test
    void rejectsSignedMetadataChangedAfterAttestation() throws Exception {
        KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        var attestation = signed(pair, "reviewer-test", CSV);
        var altered = new FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation(
                attestation.sourceId(), attestation.sourceUrl(), attestation.seasonCode(),
                attestation.divisionCode(), "different-source-version", attestation.capturedAt(),
                attestation.artifactSha256(), attestation.archiveReference(), attestation.signerId(),
                attestation.signatureBase64());

        var error = assertThrows(IllegalArgumentException.class,
                () -> verifier(activeEntry(pair)).verify(altered, CSV));
        assertEquals("ATTESTATION_SIGNATURE_INVALID", error.getMessage());
    }

    @Test
    void revokedSignerCannotCreateVerifiedArtifactOrReachImporter() throws Exception {
        KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        var attestation = signed(pair, "reviewer-test", CSV);
        var revoked = FootballDataUkH2HTrustedSignerRegistry.keyEntry(
                "reviewer-test", "key-revoked",
                Base64.getEncoder().encodeToString(pair.getPublic().getEncoded()),
                Set.of(SOURCE), Set.of(FootballDataUkH2HTrustedSignerRegistry.SignerPurpose.ARTIFACT_PROVENANCE), KEY_START, KEY_END,
                FootballDataUkH2HTrustedSignerRegistry.KeyStatus.REVOKED,
                Instant.parse("2021-09-15T00:00:00Z"), null);
        var loader = load(document(revoked));

        assertTrue(loader.verifierForAttestation(CAPTURED_AT, SOURCE).isEmpty());
        var importer = new TrustedH2HHistoryImporter(
                new TrustedH2HHistoryImporter.SourcePolicy(
                        SOURCE, SOURCE_VERSION, "offline-single-artifact-enumerator-v1",
                        FootballDataUkH2HSourceEvidenceVerifier.VERIFICATION_KIND + ":reviewer-test"),
                (sourceFixtureId, result, current) -> true, loader);
        var rejected = assertThrows(TrustedH2HHistoryImporter.ImportRejectedException.class,
                () -> importer.importWindow(null, null, null, null));
        assertEquals("VERIFIED_ARTIFACT_EVIDENCE_REQUIRED", rejected.getMessage());
    }

    @Test
    void callerSuppliedRegistryAndSelfSignedAttestationCannotPassTrustedImporter() throws Exception {
        KeyPair attackerPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        var attackerRegistry = load(document(activeEntry(attackerPair)));
        var attestation = signed(attackerPair, "reviewer-test", CSV);
        var attackerEvidence = attackerRegistry.verifierForAttestation(CAPTURED_AT, SOURCE)
                .orElseThrow().verify(attestation, CSV);

        var applicationRegistry = load("{\"schemaVersion\":2,\"keys\":[]}");
        var importer = new TrustedH2HHistoryImporter(
                new TrustedH2HHistoryImporter.SourcePolicy(
                        SOURCE, SOURCE_VERSION, "offline-single-artifact-enumerator-v1",
                        attackerEvidence.verificationKind() + ":" + attackerEvidence.signerId()),
                verifiedIdentityRegistry(), applicationRegistry);
        var descriptor = new FootballDataUkH2HArtifactAdapter.ArtifactDescriptor(
                attackerEvidence.seasonCode(), attackerEvidence.divisionCode(), attackerEvidence.sourceUrl(),
                attackerEvidence.artifactSha256(), attackerEvidence.archiveReference(), attackerEvidence.sourceVersion());

        var rejected = assertThrows(TrustedH2HHistoryImporter.ImportRejectedException.class,
                () -> importer.importVerifiedArtifactWindow(attackerEvidence, descriptor, CSV,
                        currentFixture(), List.of(), VERIFIED_AT, VERIFIED_AT));
        assertEquals("VERIFIED_ARTIFACT_TRUST_ROOT_MISMATCH", rejected.getMessage());
    }

    @Test
    void adapterHonorsTheRollingTwentyFourMonthHalfOpenDateBoundaries() {
        LocalDate from = LocalDate.of(2019, 9, 1);
        LocalDate to = LocalDate.of(2021, 9, 1);
        var adapter = new FootballDataUkH2HArtifactAdapter();

        byte[] firstSeasonCsv = ("Div,Date,HomeTeam,AwayTeam,FTHG,FTAG\r\n"
                + "E0,31/08/19,Before,Arsenal,1,0\r\n"
                + "E0,01/09/19,Fulham,Arsenal,0,3\r\n")
                .getBytes(StandardCharsets.UTF_8);
        var firstSeason = new FootballDataUkH2HArtifactAdapter.ArtifactDescriptor(
                "2020", "E0", "https://www.football-data.co.uk/mmz4281/2020/E0.csv",
                FootballDataUkH2HSourceEvidenceVerifier.sha256(firstSeasonCsv),
                ARCHIVE_REFERENCE, SOURCE_VERSION);
        var startMatches = adapter.parse(firstSeason, firstSeasonCsv, from, to);
        assertEquals(List.of(from),
                startMatches.stream().map(FootballDataUkH2HArtifactAdapter.SourceMatch::date).toList());

        byte[] lastSeasonCsv = ("Div,Date,HomeTeam,AwayTeam,FTHG,FTAG\r\n"
                + "E0,31/08/21,Fulham,Arsenal,1,2\r\n"
                + "E0,01/09/21,After,Arsenal,2,0\r\n")
                .getBytes(StandardCharsets.UTF_8);
        var lastSeason = new FootballDataUkH2HArtifactAdapter.ArtifactDescriptor(
                "2122", "E0", "https://www.football-data.co.uk/mmz4281/2122/E0.csv",
                FootballDataUkH2HSourceEvidenceVerifier.sha256(lastSeasonCsv),
                ARCHIVE_REFERENCE, SOURCE_VERSION);
        var endMatches = adapter.parse(lastSeason, lastSeasonCsv, from, to);
        assertEquals(List.of(LocalDate.of(2021, 8, 31)),
                endMatches.stream().map(FootballDataUkH2HArtifactAdapter.SourceMatch::date).toList());
        assertFalse(endMatches.stream().anyMatch(match -> match.date().equals(to)));
    }


    @Test
    void legacyWindowImportRejectsHomeAwayReversalWithoutInventoryCoverage() throws Exception {
        byte[] reversed = (HEADER_CSV + "E0,12/09/20,Arsenal,Fulham,3,0,H\r\n")
                .getBytes(StandardCharsets.UTF_8);
        assertArtifactRowIdentityRejected(reversed);
    }

    @Test
    void legacyWindowImportRejectsUnreviewedTeamNamesWithoutInventoryCoverage() throws Exception {
        byte[] renamed = (HEADER_CSV + "E0,12/09/20,Fakeham,Arsenal,0,3,A\r\n")
                .getBytes(StandardCharsets.UTF_8);
        assertArtifactRowIdentityRejected(renamed);
    }

    @Test
    void legacyWindowImportRejectsChangedArtifactWithoutInventoryCoverage() throws Exception {
        byte[] changedArtifact = (HEADER_CSV + "E0,12/09/20,Fulham,Arsenal,1,3,A\r\n")
                .getBytes(StandardCharsets.UTF_8);
        assertArtifactRowIdentityRejected(changedArtifact);
    }

    private static final String HEADER_CSV = "Div,Date,HomeTeam,AwayTeam,FTHG,FTAG,FTR\r\n";

    private static void assertArtifactRowIdentityRejected(byte[] artifact) throws Exception {
        KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        var attestation = signed(pair, "reviewer-test", artifact);
        var trustedRegistry = load(document(activeEntry(pair)));
        var evidence = trustedRegistry.verifierForAttestation(CAPTURED_AT, SOURCE)
                .orElseThrow().verify(attestation, artifact);
        var rejected = assertThrows(TrustedH2HHistoryImporter.ImportRejectedException.class,
                () -> importVerifiedArtifact(evidence, trustedRegistry, artifact, verifiedIdentityRegistry()));
        assertEquals("VERIFIED_INVENTORY_COVERAGE_REQUIRED", rejected.getMessage());
    }

    @Test
    void legacyWindowImportRejectsMissingInventoryCoverageEvenWhenCanonicalIdentityIsMissing() throws Exception {
        KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        var attestation = signed(pair, "reviewer-test", CSV);
        var trustedRegistry = load(document(activeEntry(pair)));
        var verifiedArtifact = trustedRegistry.verifierForAttestation(CAPTURED_AT, SOURCE)
                .orElseThrow().verify(attestation, CSV);
        var rejected = assertThrows(TrustedH2HHistoryImporter.ImportRejectedException.class,
                () -> importVerifiedArtifact(verifiedArtifact, trustedRegistry, CSV,
                        TrustedH2HTestAccess.identityRegistry(List.of(), List.of(), List.of())));
        assertEquals("VERIFIED_INVENTORY_COVERAGE_REQUIRED", rejected.getMessage());
    }

    private static FootballDataUkH2HSourceEvidenceVerifier verifier(
            FootballDataUkH2HTrustedSignerRegistry.KeyEntry entry) {
        return load(document(entry)).verifierForAttestation(CAPTURED_AT, SOURCE).orElseThrow();
    }

    private static TrustedH2HHistoryImporter.ImportResult importVerifiedArtifact(
            FootballDataUkH2HSourceEvidenceVerifier.VerifiedArtifactEvidence evidence,
            FootballDataUkH2HTrustedSignerRegistryLoader trustedRegistry,
            byte[] artifact,
            VerifiedH2HIdentityRegistry identityRegistry) {
        assertEquals(SOURCE, evidence.sourceId());
        assertEquals(SOURCE_URL, evidence.sourceUrl());
        assertEquals("2021", evidence.seasonCode());
        assertEquals("E0", evidence.divisionCode());
        assertEquals(SOURCE_VERSION, evidence.sourceVersion());

        var descriptor = new FootballDataUkH2HArtifactAdapter.ArtifactDescriptor(
                evidence.seasonCode(), evidence.divisionCode(), evidence.sourceUrl(),
                evidence.artifactSha256(), evidence.archiveReference(), evidence.sourceVersion());
        var adapter = new FootballDataUkH2HArtifactAdapter();
        var source = adapter.parse(descriptor, artifact,
                CURRENT_DATE.minusMonths(24), CURRENT_DATE).get(0);
        var binding = new FootballDataUkH2HArtifactAdapter.CanonicalFixtureBinding(
                source.sourceFixtureId(), source.homeTeamName(), source.awayTeamName(), source.date(),
                source.homeScore(), source.awayScore(), HISTORY_FIXTURE_ID, COMPETITION, HOME, AWAY,
                "offline-identity-review:fixture-row-2", "offline-identity-reviewer");
        var projected = adapter.project(source, binding, COMPETITION);
        String pagePayload = adapter.retainedPagePayload(
                descriptor, artifact, CURRENT_DATE.minusMonths(24), CURRENT_DATE, List.of(projected));
        String scope = "competition=" + COMPETITION + "\n"
                + "home=" + HOME + "\n"
                + "away=" + AWAY + "\n"
                + "fromInclusive=" + CURRENT_DATE.minusMonths(24) + "\n"
                + "toExclusive=" + CURRENT_DATE;
        var page = new TrustedH2HHistoryImporter.SourcePage(
                evidence.sourceId(), evidence.sourceVersion(), scope,
                1, null, null, true, 1, List.of(projected), pagePayload);
        var importer = new TrustedH2HHistoryImporter(
                new TrustedH2HHistoryImporter.SourcePolicy(
                        evidence.sourceId(), evidence.sourceVersion(),
                        "offline-single-artifact-enumerator-v1",
                        evidence.verificationKind() + ":" + evidence.signerId()),
                identityRegistry, trustedRegistry);
        return importer.importVerifiedArtifactWindow(evidence, descriptor, artifact,
                currentFixture(), List.of(page),
                Instant.parse("2021-09-14T00:00:00Z"),
                Instant.parse("2021-09-14T00:01:00Z"));
    }

    private static FootballDataUkH2HSourceIdentityRegistry sourceIdentityRegistry() {
        var teams = List.of(
                new FootballDataUkH2HSourceIdentityRegistry.TeamMapping(
                        "2021", "E0", "Fulham", HOME,
                        FootballDataUkH2HSourceIdentityRegistry.VerificationStatus.VERIFIED,
                        "offline-source-identity-review:fulham", CAPTURED_AT, VERIFIED_AT,
                        "offline-source-identity-reviewer", LocalDate.of(2000, 1, 1), null),
                new FootballDataUkH2HSourceIdentityRegistry.TeamMapping(
                        "2021", "E0", "Arsenal", AWAY,
                        FootballDataUkH2HSourceIdentityRegistry.VerificationStatus.VERIFIED,
                        "offline-source-identity-review:arsenal", CAPTURED_AT, VERIFIED_AT,
                        "offline-source-identity-reviewer", LocalDate.of(2000, 1, 1), null));
        var competitions = List.of(new FootballDataUkH2HSourceIdentityRegistry.CompetitionMapping(
                "2021", "E0", COMPETITION,
                FootballDataUkH2HSourceIdentityRegistry.VerificationStatus.VERIFIED,
                "offline-source-identity-review:competition", CAPTURED_AT, VERIFIED_AT,
                "offline-source-identity-reviewer", LocalDate.of(2000, 1, 1), null));
        return new FootballDataUkH2HSourceIdentityRegistry(
                FootballDataUkH2HSourceIdentityRegistry.CURRENT_SCHEMA_VERSION, teams, competitions);
    }

    private static VerifiedH2HIdentityRegistry verifiedIdentityRegistry() {
        var teams = List.of(
                team("provider-home", HOME),
                team("provider-away", AWAY));
        var competition = new VerifiedH2HIdentityRegistry.CompetitionMapping(
                "REVIEWED_FIXTURE_CATALOG", "provider-competition", COMPETITION,
                VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED,
                "offline-identity-review:competition", CAPTURED_AT, VERIFIED_AT,
                "offline-identity-reviewer", LocalDate.of(2000, 1, 1), null);
        var bindings = List.of(
                fixtureBinding(CURRENT_FIXTURE_ID, CURRENT_FIXTURE_ID, "provider-current-event", CURRENT_DATE),
                fixtureBinding(SOURCE + ":2021:E0:row:2", HISTORY_FIXTURE_ID,
                        "provider-historical-event", HISTORY_DATE));
        var source = new FootballDataUkH2HArtifactAdapter().parse(
                new FootballDataUkH2HArtifactAdapter.ArtifactDescriptor(
                        "2021", "E0", SOURCE_URL, FootballDataUkH2HSourceEvidenceVerifier.sha256(CSV),
                        ARCHIVE_REFERENCE, SOURCE_VERSION),
                CSV, CURRENT_DATE.minusMonths(24), CURRENT_DATE).get(0);
        var rowBinding = new VerifiedH2HIdentityRegistry.ArtifactRowBinding(
                source.sourceFixtureId(), source.artifactSha256(), source.sourceRecordId(),
                source.rawRecordSha256(), source.homeTeamName(), source.awayTeamName(), HOME, AWAY);
        return TrustedH2HTestAccess.identityRegistry(
                teams, List.of(competition), bindings, List.of(rowBinding));
    }

    private static VerifiedH2HIdentityRegistry.TeamMapping team(String providerId, String canonicalId) {
        return new VerifiedH2HIdentityRegistry.TeamMapping(
                "REVIEWED_FIXTURE_CATALOG", providerId, canonicalId,
                VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED,
                "offline-identity-review:" + providerId, CAPTURED_AT, VERIFIED_AT,
                "offline-identity-reviewer", LocalDate.of(2000, 1, 1), null);
    }

    private static VerifiedH2HIdentityRegistry.FixtureBinding fixtureBinding(
            String sourceFixtureId, String canonicalFixtureId, String providerFixtureId, LocalDate date) {
        return new VerifiedH2HIdentityRegistry.FixtureBinding(
                sourceFixtureId, canonicalFixtureId, "REVIEWED_FIXTURE_CATALOG", providerFixtureId, "provider-competition",
                "provider-home", "provider-away", date,
                VerifiedH2HIdentityRegistry.VerificationStatus.VERIFIED,
                "offline-identity-review:" + providerFixtureId, CAPTURED_AT, VERIFIED_AT,
                "offline-identity-reviewer");
    }

    private static HeadToHeadOpeningOddsAnalyzer.Fixture currentFixture() {
        return new HeadToHeadOpeningOddsAnalyzer.Fixture(
                CURRENT_FIXTURE_ID, COMPETITION, CURRENT_DATE, HOME, AWAY,
                null, null, Map.of());
    }

    private static FootballDataUkH2HTrustedSignerRegistry.KeyEntry activeEntry(KeyPair pair) {
        return FootballDataUkH2HTrustedSignerRegistry.keyEntry(
                "reviewer-test", "key-active",
                Base64.getEncoder().encodeToString(pair.getPublic().getEncoded()),
                Set.of(SOURCE), Set.of(FootballDataUkH2HTrustedSignerRegistry.SignerPurpose.ARTIFACT_PROVENANCE), KEY_START, KEY_END,
                FootballDataUkH2HTrustedSignerRegistry.KeyStatus.ACTIVE, null, null);
    }


    private static FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation signed(
            KeyPair pair, String signerId, byte[] artifact,
            String seasonCode, String sourceUrl, String archiveReference) throws Exception {
        var unsigned = new FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation(
                SOURCE, sourceUrl, seasonCode, "E0", SOURCE_VERSION, CAPTURED_AT,
                FootballDataUkH2HSourceEvidenceVerifier.sha256(artifact),
                archiveReference, signerId, Base64.getEncoder().encodeToString(new byte[]{1}));
        Signature signature = Signature.getInstance("Ed25519");
        signature.initSign(pair.getPrivate());
        signature.update(FootballDataUkH2HSourceEvidenceVerifier.signingPayload(unsigned));
        return new FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation(
                unsigned.sourceId(), unsigned.sourceUrl(), unsigned.seasonCode(), unsigned.divisionCode(),
                unsigned.sourceVersion(), unsigned.capturedAt(), unsigned.artifactSha256(),
                unsigned.archiveReference(), unsigned.signerId(),
                Base64.getEncoder().encodeToString(signature.sign()));
    }

    private static FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation signed(
            KeyPair pair, String signerId, byte[] artifact) throws Exception {
        var unsigned = new FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation(
                SOURCE, SOURCE_URL, "2021", "E0", SOURCE_VERSION, CAPTURED_AT,
                FootballDataUkH2HSourceEvidenceVerifier.sha256(artifact),
                ARCHIVE_REFERENCE, signerId, Base64.getEncoder().encodeToString(new byte[]{1}));
        Signature signature = Signature.getInstance("Ed25519");
        signature.initSign(pair.getPrivate());
        signature.update(FootballDataUkH2HSourceEvidenceVerifier.signingPayload(unsigned));
        return new FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation(
                unsigned.sourceId(), unsigned.sourceUrl(), unsigned.seasonCode(), unsigned.divisionCode(),
                unsigned.sourceVersion(), unsigned.capturedAt(), unsigned.artifactSha256(),
                unsigned.archiveReference(), unsigned.signerId(),
                Base64.getEncoder().encodeToString(signature.sign()));
    }

    private static FootballDataUkH2HTrustedSignerRegistryLoader load(String json) {
        return TrustedH2HTestAccess.signerLoader(
                new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)), MAPPER);
    }

    private static String document(FootballDataUkH2HTrustedSignerRegistry.KeyEntry entry) {
        return """
                {"schemaVersion":2,"keys":[{
                  "signerId":"%s",
                  "keyId":"%s",
                  "publicKeyX509Base64":"%s",
                  "publicKeySha256":"%s",
                  "authorizedSourceIds":["%s"],\n  "authorizedPurposes":["ARTIFACT_PROVENANCE"],
                  "validFromInclusive":"%s",
                  "validToExclusive":"%s",
                  "status":"%s",
                  "revokedAt":%s,
                  "supersedesKeyId":null
                }]}
                """.formatted(entry.signerId(), entry.keyId(), entry.publicKeyX509Base64(),
                entry.publicKeySha256(), SOURCE, entry.validFromInclusive(), entry.validToExclusive(),
                entry.status(), entry.revokedAt() == null ? "null" : "\"" + entry.revokedAt() + "\"");
    }
}