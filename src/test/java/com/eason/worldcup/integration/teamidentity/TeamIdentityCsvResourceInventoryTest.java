package com.eason.worldcup.integration.teamidentity;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TeamIdentityCsvResourceInventoryTest {
    @TempDir
    Path temp;

    @Test
    void inventoriesFullCheckedInMappingResourceWithoutVerificationOrSourceMutation() throws Exception {
        Path input = temp.resolve("team_name_mappings.csv");
        Path report = temp.resolve("team-identity-inventory.json");

        Path checkedInResource = Path.of("src/main/resources/data/team_name_mappings.csv");
        assertTrue(Files.isRegularFile(checkedInResource),
                "checked-in production team_name_mappings.csv resource must be available");
        Files.copy(checkedInResource, input);

        byte[] sourceBefore = Files.readAllBytes(input);
        Map<String, Object> result = TeamIdentityCsvInventory.inventory(input, report);
        byte[] sourceAfter = Files.readAllBytes(input);

        assertArrayEquals(sourceBefore, sourceAfter, "inventory must not modify its input");
        assertTrue(Files.isRegularFile(report), "a separate report must be created");
        assertTrue(Files.size(report) > 0, "the report must not be empty");
        assertTrue(((Number) result.get("rowCount")).intValue() > 20_000,
                "the full checked-in mapping resource, not a small fixture, must be processed");
        assertEquals(((Number) result.get("rowCount")).intValue(),
                ((List<?>) result.get("rows")).size(),
                "every logical data row must have exactly one candidate finding");
        assertEquals(Boolean.FALSE, result.get("verificationPerformed"));
        assertEquals(0, ((Number) result.get("registryRecordsCreated")).intValue());
        assertEquals(64, ((String) result.get("inputSha256")).length());

        for (Object item : (List<?>) result.get("rows")) {
            assertInstanceOf(Map.class, item);
            Map<?, ?> row = (Map<?, ?>) item;
            assertEquals("UNVERIFIED_CANDIDATE", row.get("importDisposition"));
        }
    }
}
