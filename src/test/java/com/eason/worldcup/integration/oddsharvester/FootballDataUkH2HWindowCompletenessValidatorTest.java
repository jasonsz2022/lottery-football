package com.eason.worldcup.integration.oddsharvester;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FootballDataUkH2HWindowCompletenessValidatorTest {
    private static final LocalDate FROM = LocalDate.of(2020, 7, 1);
    private static final LocalDate TO = LocalDate.of(2021, 7, 1);
    private static final String INVENTORY_VERSION = "reviewed-season-division-inventory-v1";

    @Test
    void requiresEverySeasonDivisionArtifactAcrossTheRollingWindow() {
        var result = validator().validate(FROM, TO, inventory("E0", "E1"),
                List.of(input("2020", "E0", csv("E0", "01/07/20", "A", "B")),
                        input("2020", "E1", csv("E1", "02/07/20", "C", "D")),
                        input("2021", "E0", csv("E0", "01/08/20", "E", "F")),
                        input("2021", "E1", csv("E1", "02/08/20", "G", "H"))));

        assertEquals(List.of("2020", "2021"), result.expectedSeasonCodes());
        assertEquals(4, result.artifacts().size());
        assertEquals(4, result.matches().size());
        assertFalse(result.publisherCompletenessVerified());
        assertEquals("DECLARED_INVENTORY_COVERED_NOT_PUBLISHER_ATTESTED", result.status());
    }

    @Test
    void rejectsMissingSeasonArtifact() {
        var error = assertThrows(IllegalArgumentException.class, () -> validator().validate(
                FROM, TO, inventory("E0"),
                List.of(input("2020", "E0", csv("E0", "01/07/20", "A", "B")))));
        assertTrue(error.getMessage().startsWith("REQUIRED_ARTIFACTS_MISSING:2021/E0"));
    }

    @Test
    void rejectsMissingDivisionEvenWhenAllSeasonsArePresent() {
        var error = assertThrows(IllegalArgumentException.class, () -> validator().validate(
                FROM, TO, inventory("E0", "E1"),
                List.of(input("2020", "E0", csv("E0", "01/07/20", "A", "B")),
                        input("2021", "E0", csv("E0", "01/08/20", "C", "D")))));
        assertTrue(error.getMessage().contains("2020/E1"));
        assertTrue(error.getMessage().contains("2021/E1"));
    }

    @Test
    void rejectsDuplicateFilesAndUnexpectedSeasonDivision() {
        var duplicate = assertThrows(IllegalArgumentException.class, () -> validator().validate(
                FROM, TO, inventory("E0"),
                List.of(input("2020", "E0", csv("E0", "01/07/20", "A", "B")),
                        input("2020", "E0", csv("E0", "01/07/20", "C", "D")),
                        input("2021", "E0", csv("E0", "01/08/20", "E", "F")))));
        assertEquals("DUPLICATE_SEASON_DIVISION_ARTIFACT", duplicate.getMessage());

        var unexpected = assertThrows(IllegalArgumentException.class, () -> validator().validate(
                FROM, TO, inventory("E0"),
                List.of(input("2019", "E0", csv("E0", "01/07/20", "A", "B")))));
        assertEquals("UNEXPECTED_SEASON_DIVISION_ARTIFACT", unexpected.getMessage());
    }

    @Test
    void rejectsDuplicateMatchesAcrossDifferentArtifacts() {
        var error = assertThrows(IllegalArgumentException.class, () -> validator().validate(
                FROM, TO, inventory("E0", "E1"),
                List.of(input("2020", "E0", csv("E0", "01/07/20", "Same Home", "Same Away")),
                        input("2020", "E1", csv("E1", "01/07/20", "Same Home", "Same Away")),
                        input("2021", "E0", csv("E0", "01/08/20", "C", "D")),
                        input("2021", "E1", csv("E1", "01/08/20", "E", "F")))));
        assertEquals("DUPLICATE_MATCH_ACROSS_ARTIFACTS", error.getMessage());
    }

    @Test
    void rejectsArtifactHashMismatchAndDoesNotCallItPublisherCompleteness() {
        byte[] bytes = csv("E0", "01/07/20", "A", "B");
        var descriptor = new FootballDataUkH2HArtifactAdapter.ArtifactDescriptor(
                "2020", "E0", "https://www.football-data.co.uk/mmz4281/2020/E0.csv",
                "0".repeat(64), "archive:test", "v1");
        var error = assertThrows(IllegalArgumentException.class, () -> validator().validate(
                FROM, TO, inventory("E0"),
                List.of(new FootballDataUkH2HWindowCompletenessValidator.ArtifactInput(descriptor, bytes))));
        assertEquals("ARTIFACT_SHA256_MISMATCH", error.getMessage());
    }

    private static FootballDataUkH2HWindowCompletenessValidator validator() {
        return new FootballDataUkH2HWindowCompletenessValidator();
    }

    private static FootballDataUkH2HWindowCompletenessValidator.InventoryAttestation inventory(String... divisions) {
        return new FootballDataUkH2HWindowCompletenessValidator.InventoryAttestation(
                INVENTORY_VERSION, "review:evidence:season-division-matrix", "independent-reviewer-v1",
                List.of(divisions));
    }

    private static FootballDataUkH2HWindowCompletenessValidator.ArtifactInput input(
            String season, String division, byte[] bytes) {
        var descriptor = new FootballDataUkH2HArtifactAdapter.ArtifactDescriptor(
                season, division,
                "https://www.football-data.co.uk/mmz4281/" + season + "/" + division + ".csv",
                sha256(bytes), "archive:offline-fixture:" + season + ":" + division, "football-data-csv-v1");
        return new FootballDataUkH2HWindowCompletenessValidator.ArtifactInput(descriptor, bytes);
    }

    private static byte[] csv(String division, String date, String home, String away) {
        return ("Div,Date,HomeTeam,AwayTeam,FTHG,FTAG,FTR\\r\\n"
                + division + "," + date + "," + home + "," + away + ",1,0,H\\r\\n")
                .getBytes(StandardCharsets.UTF_8);
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
