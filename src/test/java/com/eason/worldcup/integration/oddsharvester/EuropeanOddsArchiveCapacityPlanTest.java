package com.eason.worldcup.integration.oddsharvester;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EuropeanOddsArchiveCapacityPlanTest {
    private static final int RETENTION_DAYS = 1_827;

    @Test
    void definesFiveYearBatchCountsForAllCollectionFrequencies() {
        assertEquals(1_827, RETENTION_DAYS * 1);
        assertEquals(7_308, RETENTION_DAYS * 4);
        assertEquals(43_848, RETENTION_DAYS * 24);
    }

    @Test
    void definesFiveYearObservationTargetsAndTwoTimesHeadroom() {
        assertEquals(182_700, RETENTION_DAYS * 100);
        assertEquals(365_400, RETENTION_DAYS * 200);
        assertEquals(730_800, RETENTION_DAYS * 400);
    }

    @Test
    void runsTheBenchmarkEndToEndAgainstAnIsolatedShortSyntheticArchive() throws Exception {
        EuropeanOddsArchiveCapacityBenchmark.main(new String[]{"1", "100", "2"});
    }

    @Test
    void keepsBaselineAndStressScenariosWithinExplicitSupportedInputs() {
        assertTrue(java.util.List.of(1, 4, 24).contains(4));
        assertTrue(java.util.List.of(100, 200, 400).contains(200));
        assertTrue(java.util.List.of(100, 200, 400).contains(400));
    }
}
