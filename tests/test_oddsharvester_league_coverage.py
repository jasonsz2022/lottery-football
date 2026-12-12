import unittest

from scripts.oddsharvester_league_coverage import analyze


def fixture(league, match_id, rows):
    return {
        "league_name": league,
        "match_link": f"https://example.test/{match_id}",
        "1x2_market": rows,
    }


class LeagueCoverageTests(unittest.TestCase):
    def test_ranks_only_observed_targets_by_fixture_coverage_then_complete_rows(self):
        matches = [
            fixture("League A", "1", [
                {"bookmaker_name": "Betclic", "1": "2.0", "X": "3.0", "2": "4.0"},
                {"bookmaker_name": "Unibet", "1": "2.1", "X": "3.1", "2": "4.1"},
            ]),
            fixture("League A", "2", [
                {"bookmaker_name": "Betclic", "1": "2.0", "X": "3.0", "2": "4.0"},
            ]),
            fixture("League A", "3", [
                {"bookmaker_name": "Unibet", "1": "2.1", "X": "3.1", "2": "4.1"},
            ]),
        ]
        result = analyze(matches, min_matches=3)["leagues"]["League A"]
        ranking = result["observed_target_ranking"]
        self.assertEqual([x["bookmaker"] for x in ranking], ["Betclic", "Unibet"])
        self.assertEqual(ranking[0]["matches_observed"], 2)
        self.assertEqual(result["target_bookmakers"]["bwin"]["status"], "NOT_OBSERVED_IN_SAMPLE")
        self.assertFalse(result["ranking_is_recommendation"] is False)

    def test_small_sample_never_emits_recommendation(self):
        result = analyze([fixture("League B", "1", [
            {"bookmaker_name": "Winamax", "1": "2", "X": "3", "2": "4"}
        ])], min_matches=5)["leagues"]["League B"]
        self.assertEqual(result["sample_status"], "SMALL_SAMPLE")
        self.assertFalse(result["ranking_is_recommendation"])

    def test_invalid_prices_do_not_count_as_complete_1x2(self):
        result = analyze([fixture("League C", "1", [
            {"bookmaker_name": "Stake", "1": "2", "X": None, "2": "4"}
        ])], min_matches=1)["leagues"]["League C"]
        stake = result["target_bookmakers"]["Stake"]
        self.assertEqual(stake["matches_observed"], 1)
        self.assertEqual(stake["complete_1x2_rows"], 0)

    def test_no_match_identity_does_not_inflate_fixture_count(self):
        matches = [
            {"league_name": "League D", "1x2_market": [
                {"bookmaker_name": "bwin", "1": "2", "X": "3", "2": "4"}
            ]},
            {"league_name": "League D", "1x2_market": [
                {"bookmaker_name": "bwin", "1": "2", "X": "3", "2": "4"}
            ]},
        ]
        result = analyze(matches, min_matches=1)["leagues"]["League D"]
        bwin = result["target_bookmakers"]["bwin"]
        self.assertEqual(bwin["matches_observed"], 0)
        self.assertEqual(bwin["rows"], 2)
        self.assertEqual(bwin["status"], "ROWS_OBSERVED_FIXTURE_ID_MISSING")
        self.assertFalse(result["ranking_is_recommendation"])


if __name__ == "__main__":
    unittest.main()
