package com.eason.worldcup.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HistoricalMatchTypeTest {

    @Test
    void shouldOverrideStaleFriendlyOrOfficialCsvValuesForGenericClubLabels() {
        assertEquals(HistoricalMatchType.UNCLASSIFIED,
                HistoricalMatchType.fromCode("CLUB_FRIENDLY", "杯赛"));
        assertEquals(HistoricalMatchType.UNCLASSIFIED,
                HistoricalMatchType.fromCode("CLUB_FRIENDLY", "俱乐部赛"));
        assertEquals(HistoricalMatchType.UNCLASSIFIED,
                HistoricalMatchType.fromCode("OFFICIAL", "俱乐部杯"));
        assertEquals(HistoricalMatchType.UNCLASSIFIED,
                HistoricalMatchType.fromCode("OFFICIAL", "公开赛杯"));
        assertEquals(HistoricalMatchType.UNCLASSIFIED,
                HistoricalMatchType.fromCode("OFFICIAL", "联赛杯"));
    }

    @Test
    void shouldPreserveExplicitOfficialSourceCompetitionValues() {
        assertEquals(HistoricalMatchType.OFFICIAL,
                HistoricalMatchType.fromCode("OFFICIAL", "英甲"));
        assertEquals(HistoricalMatchType.OFFICIAL,
                HistoricalMatchType.fromCode("OFFICIAL", "英足总杯"));
        assertEquals(HistoricalMatchType.OFFICIAL,
                HistoricalMatchType.fromCode("OFFICIAL", "欧协联资格赛"));
    }
}
