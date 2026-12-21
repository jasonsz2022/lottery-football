package com.eason.worldcup.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class CompetitionSourceIdentityTest {

    @Test
    void shouldCanonicalizeReviewedEnglishCupAliases() {
        assertEquals(
                CompetitionSourceIdentity.canonicalKey("英足总杯"),
                CompetitionSourceIdentity.canonicalKey("英格兰足总杯"));
        assertEquals(
                CompetitionSourceIdentity.canonicalKey("英联赛杯"),
                CompetitionSourceIdentity.canonicalKey("英格兰联赛杯"));
    }

    @Test
    void shouldCanonicalizeReviewedShieldAndFrenchSuperCupAliases() {
        assertEquals(
                CompetitionSourceIdentity.canonicalKey("英社区盾"),
                CompetitionSourceIdentity.canonicalKey("社区盾杯"));
        assertEquals(
                CompetitionSourceIdentity.canonicalKey("法超杯"),
                CompetitionSourceIdentity.canonicalKey("法国超级杯"));
    }

    @Test
    void shouldIgnoreRoundSuffixWithoutMergingDifferentCompetitions() {
        assertEquals(
                CompetitionSourceIdentity.canonicalKey("英足总杯"),
                CompetitionSourceIdentity.canonicalKey("英格兰足总杯 第1轮"));
        assertNotEquals(
                CompetitionSourceIdentity.canonicalKey("英足总杯"),
                CompetitionSourceIdentity.canonicalKey("英联赛杯"));
    }

    @Test
    void shouldKeepUnknownLabelsDistinctAndFailClosedOnBlank() {
        assertNotEquals(
                CompetitionSourceIdentity.canonicalKey("未知杯赛甲"),
                CompetitionSourceIdentity.canonicalKey("未知杯赛乙"));
        assertEquals("", CompetitionSourceIdentity.canonicalKey(null));
        assertEquals("", CompetitionSourceIdentity.canonicalKey("  "));
    }
}
