package com.eason.worldcup.integration.oddsharvester;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FootballDataUkH2HArtifactAdapterTest {
    private final FootballDataUkH2HArtifactAdapter adapter = new FootballDataUkH2HArtifactAdapter();

    private static final String HEADER = "Div,Date,HomeTeam,AwayTeam,FTHG,FTAG,FTR\r\n";
    private static final String CSV = HEADER
            + "E0,12/09/20,Fulham,Arsenal,0,3,A\r\n"
            + "E0,13/09/2020,\"West Brom\",Leicester,0,3,A\r\n";
    private static final byte[] BYTES = CSV.getBytes(StandardCharsets.UTF_8);

    @Test
    void parsesTwoAndFourDigitDatesAndRetainsExactRowsAndArtifactDigest() {
        var descriptor = descriptor(BYTES);
        List<FootballDataUkH2HArtifactAdapter.SourceMatch> matches = parse(descriptor, BYTES);

        assertEquals(2, matches.size());
        var first = matches.get(0);
        assertEquals(LocalDate.of(2020, 9, 12), first.date());
        assertEquals("Fulham", first.homeTeamName());
        assertEquals("Arsenal", first.awayTeamName());
        assertEquals(0, first.homeScore());
        assertEquals(3, first.awayScore());
        assertEquals("football-data.co.uk:2021:E0:row:2", first.sourceFixtureId());
        assertEquals("E0,12/09/20,Fulham,Arsenal,0,3,A", first.rawCsvRecord());
        assertEquals(sha256(BYTES), first.artifactSha256());
        assertEquals(sha256(first.rawCsvRecord().getBytes(StandardCharsets.UTF_8)), first.rawRecordSha256());

        assertEquals(LocalDate.of(2020, 9, 13), matches.get(1).date());
        assertEquals("West Brom", matches.get(1).homeTeamName());
        assertEquals(3, matches.get(1).awayScore());
        assertEquals("E0,13/09/2020,\"West Brom\",Leicester,0,3,A", matches.get(1).rawCsvRecord());
        assertNotEquals(first.sourceRecordId(), matches.get(1).sourceRecordId());
    }

    @Test
    void playedMatchSetDigestDetectsSameCountSourceRowReplacement() {
        byte[] original = (HEADER
                + "E0,12/09/20,Fulham,Arsenal,0,3,A\r\n"
                + "E0,13/09/20,West Brom,Leicester,0,3,A\r\n")
                .getBytes(StandardCharsets.UTF_8);
        byte[] substituted = (HEADER
                + "E0,12/09/20,Fulham,Arsenal,0,3,A\r\n"
                + "E0,13/09/20,West Ham,Leicester,0,3,A\r\n")
                .getBytes(StandardCharsets.UTF_8);
        var originalDescriptor = descriptor("2021", "E0", original);
        var substitutedDescriptor = descriptor("2021", "E0", substituted);
        LocalDate seasonStart = LocalDate.of(2019, 8, 1);
        LocalDate seasonEnd = LocalDate.of(2021, 8, 1);

        assertEquals(2, adapter.parse(originalDescriptor, original, seasonStart, seasonEnd).size());
        assertEquals(2, adapter.parse(substitutedDescriptor, substituted, seasonStart, seasonEnd).size());
        assertNotEquals(
                adapter.playedMatchSetSha256(originalDescriptor, original, seasonStart, seasonEnd),
                adapter.playedMatchSetSha256(substitutedDescriptor, substituted, seasonStart, seasonEnd));
    }

    @Test
    void stripsUtf8BomAndPreservesNonAsciiTeamNames() {
        String csv = HEADER + "E0,12/09/20,Atlético Madrid,Ñublense,2,1,H\r\n";
        byte[] body = csv.getBytes(StandardCharsets.UTF_8);
        byte[] withBom = new byte[body.length + 3];
        withBom[0] = (byte) 0xEF;
        withBom[1] = (byte) 0xBB;
        withBom[2] = (byte) 0xBF;
        System.arraycopy(body, 0, withBom, 3, body.length);

        var parsed = adapter.parse(descriptor("2021", "E0", withBom), withBom,
                LocalDate.of(2020, 1, 1), LocalDate.of(2021, 1, 1));

        assertEquals(1, parsed.size());
        assertEquals("Atlético Madrid", parsed.get(0).homeTeamName());
        assertEquals("Ñublense", parsed.get(0).awayTeamName());
    }

    @Test
    void parsesHistoricalTwoDigitYearsUsingExplicitPivot() {
        byte[] csv = (HEADER + "E0,14/08/93,Arsenal,Newcastle,2,0,H\r\n")
                .getBytes(StandardCharsets.UTF_8);
        var descriptor = descriptor("9394", "E0", csv);
        assertEquals(LocalDate.of(1993, 8, 14), adapter.parse(descriptor, csv, LocalDate.of(1993, 1, 1), LocalDate.of(1994, 1, 1)).get(0).date());
    }

    @Test
    void rejectsArtifactHashMismatchAndUnpinnedUrls() {
        var descriptor = descriptor(BYTES);
        assertEquals("ARTIFACT_SHA256_MISMATCH",
                assertThrows(IllegalArgumentException.class,
                        () -> adapter.parse(descriptor, "tampered".getBytes(StandardCharsets.UTF_8), LocalDate.of(2020, 1, 1), LocalDate.of(2021, 1, 1))).getMessage());
        assertThrows(IllegalArgumentException.class, () -> new FootballDataUkH2HArtifactAdapter.ArtifactDescriptor(
                "2021", "E0", "https://example.com/2021/E0.csv", sha256(BYTES), "archive:1", "v1"));
    }

    @Test
    void rejectsDuplicateOrMissingHeadersAndRowShapeMismatch() {
        byte[] duplicate = "Div,Date,HomeTeam,AwayTeam,FTHG,FTAG,FTHG\n".getBytes(StandardCharsets.UTF_8);
        assertReason("CSV_HEADER_INVALID_OR_DUPLICATE", descriptor(duplicate), duplicate);

        byte[] missing = "Div,Date,HomeTeam,AwayTeam,FTHG\n".getBytes(StandardCharsets.UTF_8);
        assertReason("CSV_REQUIRED_COLUMN_MISSING", descriptor(missing), missing);

        byte[] malformedRow = (HEADER + "E0,12/09/20,Fulham,Arsenal,0\n").getBytes(StandardCharsets.UTF_8);
        assertReason("CSV_ROW_COLUMN_COUNT_MISMATCH", descriptor(malformedRow), malformedRow);
    }

    @Test
    void acceptsB1AndSc0HeadersWithTrailingEmptyColumnsButRejectsPopulatedUnnamedColumns() {
        for (String division : List.of("B1", "SC0")) {
            byte[] valid = ("Div,Date,HomeTeam,AwayTeam,FTHG,FTAG,FTR,,\r\n"
                    + division + ",12/09/20,Home,Opponent,2,1,H,,\r\n")
                    .getBytes(StandardCharsets.UTF_8);
            var parsed = adapter.parse(descriptor("2021", division, valid), valid,
                    LocalDate.of(2020, 1, 1), LocalDate.of(2021, 1, 1));
            assertEquals(1, parsed.size());
            assertEquals(2, parsed.get(0).homeScore());
            assertEquals(2, parsed.get(0).rowNumber());

            byte[] invalid = ("Div,Date,HomeTeam,AwayTeam,FTHG,FTAG,FTR,,\r\n"
                    + division + ",12/09/20,Home,Opponent,2,1,H,,unexpected\r\n")
                    .getBytes(StandardCharsets.UTF_8);
            assertReason("CSV_EMPTY_HEADER_COLUMN_NOT_EMPTY", descriptor("2021", division, invalid), invalid);
        }
    }

    @Test
    void rejectsNonEmptyValuesInUnnamedHeaderColumns() {
        byte[] csv = ("Div,Date,HomeTeam,AwayTeam,FTHG,FTAG,FTR,,\r\n"
                + "E0,12/09/20,Fulham,Arsenal,0,3,A,,unexpected\r\n")
                .getBytes(StandardCharsets.UTF_8);
        assertReason("CSV_EMPTY_HEADER_COLUMN_NOT_EMPTY", descriptor(csv), csv);
    }

    @Test
    void excludesUnplayedRowsWithoutChangingSourceRowNumbersOrRetainedArtifactBytes() throws Exception {
        byte[] csv = (HEADER
                + "E0,12/09/20,Fulham,Arsenal,0,3,A\r\n"
                + "E0,10/01/21,Postponed Home,Postponed Away,,,\r\n"
                + "E0,13/09/20,Arsenal,Fulham,2,1,H\r\n").getBytes(StandardCharsets.UTF_8);
        var descriptor = descriptor("2021", "E0", csv);
        var parsed = adapter.parse(descriptor, csv,
                LocalDate.of(2020, 9, 1), LocalDate.of(2021, 2, 1));

        assertEquals(2, parsed.size());
        assertEquals(2, parsed.get(0).rowNumber());
        assertEquals(4, parsed.get(1).rowNumber());
        assertTrue(parsed.get(0).sourceFixtureId().endsWith(":row:2"));
        assertTrue(parsed.get(1).sourceFixtureId().endsWith(":row:4"));

        var first = adapter.project(parsed.get(0), binding(parsed.get(0)), "league:england-premier-league");
        var secondBinding = targetBinding(parsed.get(1),
                "fixture:arsenal-fulham-20200913", "team:arsenal", "team:fulham");
        var second = adapter.project(parsed.get(1), secondBinding, "league:england-premier-league");
        String payload = adapter.retainedPagePayload(descriptor, csv,
                LocalDate.of(2020, 9, 1), LocalDate.of(2021, 2, 1), List.of(first, second));
        var page = new ObjectMapper().readTree(payload);
        assertArrayEquals(csv, java.util.Base64.getDecoder().decode(page.get("rawArtifactBase64").asText()));
        assertEquals(sha256(csv), page.get("artifactSha256").asText());
        assertEquals(2, page.get("results").size());
    }

    @Test
    void rejectsRowsWithOnlyOneMissingFullTimeScore() {
        byte[] csv = (HEADER + "E0,12/09/20,Fulham,Arsenal,,3,A\r\n")
                .getBytes(StandardCharsets.UTF_8);
        assertReason("CSV_SCORE_INVALID_OR_MISSING", descriptor(csv), csv);
    }

    @Test
    void rejectsInvalidDatesScoresDivisionSeasonAndDuplicateMatches() {
        byte[] invalidDate = (HEADER + "E0,31/02/2021,Fulham,Arsenal,0,3,A\n").getBytes(StandardCharsets.UTF_8);
        assertReason("CSV_DATE_INVALID", descriptor(invalidDate), invalidDate);

        byte[] invalidScore = (HEADER + "E0,12/09/20,Fulham,Arsenal,,3,A\n").getBytes(StandardCharsets.UTF_8);
        assertReason("CSV_SCORE_INVALID_OR_MISSING", descriptor(invalidScore), invalidScore);

        byte[] wrongDivision = (HEADER + "SP1,12/09/20,Fulham,Arsenal,0,3,A\n").getBytes(StandardCharsets.UTF_8);
        assertReason("CSV_DIVISION_MISMATCH", descriptor(wrongDivision), wrongDivision);

        byte[] wrongSeason = (HEADER + "E0,12/09/19,Fulham,Arsenal,0,3,A\n").getBytes(StandardCharsets.UTF_8);
        assertReason("CSV_DATE_OUTSIDE_SEASON", descriptor(wrongSeason), wrongSeason);

        byte[] duplicate = (HEADER
                + "E0,12/09/20,Fulham,Arsenal,0,3,A\n"
                + "E0,12/09/2020,Fulham,Arsenal,1,3,A\n").getBytes(StandardCharsets.UTF_8);
        assertReason("CSV_DUPLICATE_MATCH_ROW", descriptor(duplicate), duplicate);
    }

    @Test
    void excludesUnplayedRowsBothInsideAndOutsideTheRequestedWindow() {
        byte[] csv = (HEADER
                + "E0,12/09/20,Fulham,Arsenal,0,3,A\r\n"
                + "E0,10/01/21,Future Home,Future Away,,,\r\n").getBytes(StandardCharsets.UTF_8);
        var descriptor = descriptor("2021", "E0", csv);

        var beforeUnplayedDate = adapter.parse(descriptor, csv,
                LocalDate.of(2020, 9, 1), LocalDate.of(2020, 12, 1));
        var includingUnplayedDate = adapter.parse(descriptor, csv,
                LocalDate.of(2020, 9, 1), LocalDate.of(2021, 2, 1));

        assertEquals(1, beforeUnplayedDate.size());
        assertEquals(1, includingUnplayedDate.size());
        assertEquals("Fulham", includingUnplayedDate.get(0).homeTeamName());
        assertEquals(2, includingUnplayedDate.get(0).rowNumber());
    }

    @Test
    void rejectsMalformedCsvAndInvalidUtf8() {
        byte[] unclosed = (HEADER + "E0,12/09/20,\"Fulham,Arsenal,0,3,A\n").getBytes(StandardCharsets.UTF_8);
        assertReason("CSV_UNTERMINATED_QUOTED_FIELD", descriptor(unclosed), unclosed);

        byte[] quoteInUnquotedField = (HEADER + "E0,12/09/20,Ful\"ham,Arsenal,0,3,A\n")
                .getBytes(StandardCharsets.UTF_8);
        assertReason("CSV_QUOTE_IN_UNQUOTED_FIELD", descriptor(quoteInUnquotedField), quoteInUnquotedField);

        assertReason("CSV_INVALID_UTF8", descriptor(new byte[]{(byte) 0xC3, (byte) 0x28}),
                new byte[]{(byte) 0xC3, (byte) 0x28});
    }

    @Test
    void canonicalProjectionMustMatchExactSourceDateTeamsAndScore() {
        var source = parse(descriptor(BYTES), BYTES).get(0);
        var valid = binding(source);
        var projected = adapter.project(source, valid, "league:england-premier-league");
        assertEquals("fixture:fulham-arsenal-20200912", projected.fixtureId());
        assertEquals("league:england-premier-league", projected.competitionId());
        assertEquals("team:fulham", projected.homeTeamId());
        assertEquals("team:arsenal", projected.awayTeamId());
        assertEquals(0, projected.homeScore());
        assertEquals(3, projected.awayScore());

        var wrongScore = new FootballDataUkH2HArtifactAdapter.CanonicalFixtureBinding(
                valid.sourceFixtureId(), valid.sourceHomeTeamName(), valid.sourceAwayTeamName(),
                valid.sourceDate(), 1, valid.sourceAwayScore(), valid.canonicalFixtureId(),
                valid.canonicalCompetitionId(), valid.canonicalHomeTeamId(), valid.canonicalAwayTeamId(),
                valid.evidenceReference(), valid.verifier());
        assertEquals("CANONICAL_BINDING_SOURCE_FIELDS_MISMATCH",
                assertThrows(IllegalArgumentException.class,
                        () -> adapter.project(source, wrongScore, "league:england-premier-league")).getMessage());
    }

    @Test
    void retainedPagePayloadBindsProjectedRecordAndContainsExactOriginalArtifact() throws Exception {
        var source = parse(descriptor(BYTES), BYTES).get(0);
        var projected = adapter.project(source, binding(source), "league:england-premier-league");
        String pagePayload = adapter.retainedPagePayload(
                descriptor(BYTES), BYTES,
                LocalDate.of(2020, 9, 12), LocalDate.of(2020, 9, 13), List.of(projected));

        assertNull(H2HPagePayloadBinding.rejectionReason(pagePayload, List.of(projected), descriptor(BYTES), BYTES));
        var page = new ObjectMapper().readTree(pagePayload);
        byte[] retained = java.util.Base64.getDecoder().decode(page.get("rawArtifactBase64").asText());
        assertArrayEquals(BYTES, retained);
        assertEquals(sha256(BYTES), page.get("artifactSha256").asText());
        assertEquals(1, page.get("results").size());
    }
    @Test
    void retainedPagePayloadAllowsTargetH2hSubsetWhileBindingEveryProjectedRow() throws Exception {
        var descriptor = descriptor(BYTES);
        var matches = parse(descriptor, BYTES);

        assertEquals(2, matches.size());

        var projected = adapter.project(
                matches.get(0),
                binding(matches.get(0)),
                "league:england-premier-league");

        String payload = adapter.retainedPagePayload(
                descriptor, BYTES,
                LocalDate.of(2020, 1, 1), LocalDate.of(2021, 1, 1), List.of(projected));

        assertNull(H2HPagePayloadBinding.rejectionReason(payload, List.of(projected), descriptor, BYTES));
        var page = new ObjectMapper().readTree(payload);
        assertEquals(1, page.get("results").size());
        assertEquals(sha256(BYTES), page.get("artifactSha256").asText());
    }
    @Test
    void retainedPageRejectsProjectedSourceFieldThatDoesNotMatchCsvColumn() {
        var source = parse(descriptor(BYTES), BYTES).get(0);
        var projected = adapter.project(source, binding(source), "league:england-premier-league");
        String tamperedPayload = projected.rawRecordPayload().replace("\"homeTeam\":\"Fulham\"", "\"homeTeam\":\"Fakeham\"");
        var tampered = new TrustedH2HHistoryImporter.SourceResult(
                projected.sourceFixtureId(), projected.fixtureId(), projected.sourceRecordId(),
                projected.competitionId(), projected.date(), projected.homeTeamId(), projected.awayTeamId(),
                projected.homeScore(), projected.awayScore(), tamperedPayload);
        assertEquals("PROJECTED_RESULT_SOURCE_FIELD_MAPPING_MISMATCH",
                assertThrows(IllegalArgumentException.class, () ->
                        adapter.retainedPagePayload(descriptor(BYTES), BYTES, List.of(tampered))).getMessage());
    }

    @Test
    void rejectsIncompleteCanonicalBinding() {
        var source = parse(descriptor(BYTES), BYTES).get(0);
        var binding = binding(source);
        var incomplete = new FootballDataUkH2HArtifactAdapter.CanonicalFixtureBinding(
                binding.sourceFixtureId(), binding.sourceHomeTeamName(), binding.sourceAwayTeamName(),
                binding.sourceDate(), binding.sourceHomeScore(), binding.sourceAwayScore(),
                binding.canonicalFixtureId(), binding.canonicalCompetitionId(), binding.canonicalHomeTeamId(),
                binding.canonicalAwayTeamId(), "", binding.verifier());
        assertEquals("CANONICAL_BINDING_INCOMPLETE",
                assertThrows(IllegalArgumentException.class,
                        () -> adapter.project(source, incomplete, "league:england-premier-league")).getMessage());
    }


    @Test
    void projectsOnlyCanonicalTargetPairAndAcceptsReversedHistoricalOrientation() {
        byte[] csv = (HEADER
                + "E0,12/09/20,Fulham,Arsenal,0,3,A\r\n"
                + "E0,13/09/20,Arsenal,Fulham,2,1,H\r\n"
                + "E0,14/09/20,West Brom,Leicester,0,3,A\r\n")
                .getBytes(StandardCharsets.UTF_8);
        var descriptor = descriptor("2021", "E0", csv);
        var rows = adapter.parse(descriptor, csv, LocalDate.of(2019, 9, 12), LocalDate.of(2021, 9, 12));
        var bindings = List.of(
                targetBinding(rows.get(0), "fixture:fulham-arsenal-20200912", "team:fulham", "team:arsenal"),
                targetBinding(rows.get(1), "fixture:arsenal-fulham-20200913", "team:arsenal", "team:fulham"));
        var result = adapter.projectHeadToHead(
                descriptor, csv, currentFixture(), sourceRegistry(true), bindings);

        assertEquals(2, result.results().size());
        assertEquals(List.of(rows.get(0).sourceFixtureId(), rows.get(1).sourceFixtureId()),
                result.results().stream().map(TrustedH2HHistoryImporter.SourceResult::sourceFixtureId).toList());
        assertTrue(result.retainedPagePayload().contains(
                java.util.Base64.getEncoder().encodeToString(csv)));
        var page = assertDoesNotThrow(() -> new ObjectMapper().readTree(result.retainedPagePayload()));
        assertEquals(2, page.get("results").size());
        assertEquals("team:arsenal", result.results().get(1).homeTeamId());
        assertEquals("team:fulham", result.results().get(1).awayTeamId());
    }

    @Test
    void requiresIdentityMappingsForUnrelatedRowsInsideTheObservationWindow() {
        byte[] csv = (HEADER
                + "E0,12/09/20,Fulham,Arsenal,0,3,A\r\n"
                + "E0,13/09/20,West Brom,Leicester,0,3,A\r\n")
                .getBytes(StandardCharsets.UTF_8);
        var descriptor = descriptor("2021", "E0", csv);
        var rows = adapter.parse(descriptor, csv, LocalDate.of(2019, 9, 12), LocalDate.of(2021, 9, 12));
        var binding = targetBinding(rows.get(0),
                "fixture:fulham-arsenal-20200912", "team:fulham", "team:arsenal");

        var error = assertThrows(IllegalArgumentException.class, () ->
                adapter.projectHeadToHead(
                        descriptor, csv, currentFixture(), sourceRegistry(false), List.of(binding)));
        assertEquals("SOURCE_IDENTITY_HOME_TEAM_MAPPING_MISSING", error.getMessage());
    }

    private static HeadToHeadOpeningOddsAnalyzer.Fixture currentFixture() {
        return new HeadToHeadOpeningOddsAnalyzer.Fixture(
                "fixture:current", "league:england-premier-league",
                LocalDate.of(2021, 9, 12), "team:fulham", "team:arsenal",
                null, null, java.util.Map.of());
    }

    private static FootballDataUkH2HArtifactAdapter.CanonicalFixtureBinding targetBinding(
            FootballDataUkH2HArtifactAdapter.SourceMatch source,
            String fixtureId, String homeId, String awayId) {
        return new FootballDataUkH2HArtifactAdapter.CanonicalFixtureBinding(
                source.sourceFixtureId(), source.homeTeamName(), source.awayTeamName(), source.date(),
                source.homeScore(), source.awayScore(), fixtureId,
                "league:england-premier-league", homeId, awayId,
                "review:fixture:" + source.sourceFixtureId(), "offline-reviewer-v1");
    }

    private static FootballDataUkH2HSourceIdentityRegistry sourceRegistry(boolean includeUnrelated) {
        Instant captured = Instant.parse("2021-01-01T00:00:00Z");
        Instant verified = Instant.parse("2021-01-02T00:00:00Z");
        LocalDate validFrom = LocalDate.of(2019, 8, 1);
        List<FootballDataUkH2HSourceIdentityRegistry.TeamMapping> teams = new java.util.ArrayList<>();
        teams.add(teamMapping("Fulham", "team:fulham", captured, verified, validFrom));
        teams.add(teamMapping("Arsenal", "team:arsenal", captured, verified, validFrom));
        if (includeUnrelated) {
            teams.add(teamMapping("West Brom", "team:west-brom", captured, verified, validFrom));
            teams.add(teamMapping("Leicester", "team:leicester", captured, verified, validFrom));
        }
        var competition = new FootballDataUkH2HSourceIdentityRegistry.CompetitionMapping(
                "2021", "E0", "league:england-premier-league",
                FootballDataUkH2HSourceIdentityRegistry.VerificationStatus.VERIFIED,
                "review:competition:E0", captured, verified, "offline-reviewer-v1",
                validFrom, null);
        return new FootballDataUkH2HSourceIdentityRegistry(1, teams, List.of(competition));
    }

    private static FootballDataUkH2HSourceIdentityRegistry.TeamMapping teamMapping(
            String sourceName, String canonicalId, Instant captured, Instant verified, LocalDate validFrom) {
        return new FootballDataUkH2HSourceIdentityRegistry.TeamMapping(
                "2021", "E0", sourceName, canonicalId,
                FootballDataUkH2HSourceIdentityRegistry.VerificationStatus.VERIFIED,
                "review:team:" + sourceName, captured, verified, "offline-reviewer-v1",
                validFrom, null);
    }

    @Test
    void parsesAgainstExplicitReviewedInventorySeasonBoundaries() {
        byte[] csv = (HEADER + "E0,31/07/19,Boundary Home,Boundary Away,1,0,H\r\n")
                .getBytes(StandardCharsets.UTF_8);
        var descriptor = descriptor("2020", "E0", csv);

        assertReason("CSV_DATE_OUTSIDE_SEASON", descriptor, csv);
        var parsed = adapter.parse(descriptor, csv,
                LocalDate.of(2019, 1, 1), LocalDate.of(2020, 1, 1),
                LocalDate.of(2019, 7, 1), LocalDate.of(2020, 7, 1));

        assertEquals(1, parsed.size());
        assertEquals(LocalDate.of(2019, 7, 31), parsed.get(0).date());
    }

    @Test
    void headToHeadProjectionRetainsRowsUsingTheSameReviewedSeasonBoundaries() {
        byte[] csv = (HEADER + "E0,31/07/20,Fulham,Arsenal,0,3,A\\r\\n")
                .getBytes(StandardCharsets.UTF_8);
        var descriptor = descriptor("2021", "E0", csv);
        var reviewedStart = LocalDate.of(2020, 7, 1);
        var reviewedEnd = LocalDate.of(2021, 7, 1);
        var source = adapter.parse(descriptor, csv,
                currentFixture().date().minusMonths(24), currentFixture().date(),
                reviewedStart, reviewedEnd).get(0);
        var binding = targetBinding(
                source, "fixture:fulham-arsenal-20200731", "team:fulham", "team:arsenal");

        var projection = adapter.projectHeadToHead(
                descriptor, csv, currentFixture(), sourceRegistry(true), List.of(binding),
                reviewedStart, reviewedEnd);

        assertEquals(List.of(source.sourceFixtureId()),
                projection.results().stream()
                        .map(TrustedH2HHistoryImporter.SourceResult::sourceFixtureId).toList());
        assertTrue(projection.retainedPagePayload().contains(
                java.util.Base64.getEncoder().encodeToString(csv)));
    }

    @Test
    void enforcesExactAugustFirstSeasonBoundaries() {
        byte[] beforeStart = (HEADER + "E0,31/07/19,Before Start,Opponent,1,0,H\r\n")
                .getBytes(StandardCharsets.UTF_8);
        assertReason("CSV_DATE_OUTSIDE_SEASON", descriptor("2020", "E0", beforeStart), beforeStart);

        byte[] atStart = (HEADER + "E0,01/08/19,Season Start,Opponent,1,0,H\r\n")
                .getBytes(StandardCharsets.UTF_8);
        var startMatch = adapter.parse(descriptor("2020", "E0", atStart), atStart,
                LocalDate.of(2019, 8, 1), LocalDate.of(2020, 8, 1));
        assertEquals(LocalDate.of(2019, 8, 1), startMatch.get(0).date());

        byte[] beforeEnd = (HEADER + "E0,31/07/20,Before End,Opponent,1,0,H\r\n")
                .getBytes(StandardCharsets.UTF_8);
        var endMatch = adapter.parse(descriptor("2020", "E0", beforeEnd), beforeEnd,
                LocalDate.of(2019, 8, 1), LocalDate.of(2020, 8, 1));
        assertEquals(LocalDate.of(2020, 7, 31), endMatch.get(0).date());

        byte[] atEnd = (HEADER + "E0,01/08/20,Next Season,Opponent,1,0,H\r\n")
                .getBytes(StandardCharsets.UTF_8);
        assertReason("CSV_DATE_OUTSIDE_SEASON", descriptor("2020", "E0", atEnd), atEnd);
    }

    private List<FootballDataUkH2HArtifactAdapter.SourceMatch> parse(
            FootballDataUkH2HArtifactAdapter.ArtifactDescriptor descriptor, byte[] bytes) {
        return adapter.parse(descriptor, bytes, LocalDate.of(2020, 1, 1), LocalDate.of(2021, 1, 1));
    }

    private static FootballDataUkH2HArtifactAdapter.CanonicalFixtureBinding binding(
            FootballDataUkH2HArtifactAdapter.SourceMatch source) {
        return new FootballDataUkH2HArtifactAdapter.CanonicalFixtureBinding(
                source.sourceFixtureId(), source.homeTeamName(), source.awayTeamName(), source.date(),
                source.homeScore(), source.awayScore(), "fixture:fulham-arsenal-20200912",
                "league:england-premier-league", "team:fulham", "team:arsenal",
                "review:evidence-2020-09-12", "offline-reviewer-v1");
    }

    private static FootballDataUkH2HArtifactAdapter.ArtifactDescriptor descriptor(byte[] bytes) {
        return descriptor("2021", "E0", bytes);
    }

    private static FootballDataUkH2HArtifactAdapter.ArtifactDescriptor descriptor(
            String season, String division, byte[] bytes) {
        return new FootballDataUkH2HArtifactAdapter.ArtifactDescriptor(
                season, division,
                "https://www.football-data.co.uk/mmz4281/" + season + "/" + division + ".csv",
                sha256(bytes), "archive:test-fixture", "artifact-v1");
    }

    private static void assertReason(String expected,
            FootballDataUkH2HArtifactAdapter.ArtifactDescriptor descriptor, byte[] bytes) {
        assertEquals(expected, assertThrows(IllegalArgumentException.class,
                () -> new FootballDataUkH2HArtifactAdapter().parse(descriptor, bytes, LocalDate.of(2020, 1, 1), LocalDate.of(2021, 1, 1))).getMessage());
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
