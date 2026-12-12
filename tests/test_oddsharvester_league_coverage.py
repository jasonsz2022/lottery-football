import unittest

from scripts.oddsharvester_league_coverage import analyze, render_markdown


def fixture(league, match_id, rows):
    return {
        "league_name": league,
        "match_link": f"https://example.test/{match_id}" if match_id else "",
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
        self.assertTrue(result["ranking_is_recommendation"])

    def test_small_sample_uses_unique_fixtures_and_never_emits_recommendation(self):
        one = fixture("League B", "1", [
            {"bookmaker_name": "Winamax", "1": "2", "X": "3", "2": "4"}
        ])
        result = analyze([one, one.copy()], min_matches=2)["leagues"]["League B"]
        self.assertEqual(result["raw_match_records"], 2)
        self.assertEqual(result["unique_fixture_count"], 1)
        self.assertEqual(result["duplicate_fixture_records"], 1)
        self.assertEqual(result["sample_status"], "SMALL_SAMPLE")
        self.assertFalse(result["ranking_is_recommendation"])

    def test_invalid_prices_do_not_count_as_complete_1x2(self):
        result = analyze([fixture("League C", "1", [
            {"bookmaker_name": "Stake", "1": "2", "X": None, "2": "4"}
        ])], min_matches=1)["leagues"]["League C"]
        stake = result["target_bookmakers"]["Stake"]
        self.assertEqual(stake["matches_observed"], 1)
        self.assertEqual(stake["raw_odds_rows"], 1)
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
        self.assertEqual(result["raw_match_records"], 2)
        self.assertEqual(result["unique_fixture_count"], 0)
        self.assertEqual(result["missing_fixture_identity_records"], 2)
        self.assertEqual(bwin["matches_observed"], 0)
        self.assertEqual(bwin["raw_odds_rows"], 2)
        self.assertEqual(bwin["complete_1x2_rows"], 2)
        self.assertEqual(bwin["status"], "ROWS_OBSERVED_FIXTURE_ID_MISSING")
        self.assertFalse(result["ranking_is_recommendation"])

    def test_duplicate_fixture_does_not_inflate_coverage_but_raw_rows_remain_visible(self):
        first = fixture("League E", "same-match", [
            {"bookmaker_name": "Betclic", "1": "2.0", "X": "3.0", "2": "4.0"},
            {"bookmaker_name": "Betclic", "1": "2.1", "X": "3.1", "2": "4.1"},
        ])
        duplicate = fixture("League E", "same-match", [
            {"bookmaker_name": "Betclic", "1": "2.2", "X": "3.2", "2": "4.2"},
            {"bookmaker_name": "Betclic", "1": "2.2", "X": None, "2": "4.2"},
        ])
        other = fixture("League E", "other-match", [
            {"bookmaker_name": "Unibet", "1": "2.0", "X": "3.0", "2": "4.0"}
        ])
        result = analyze([first, duplicate, other], min_matches=2)
        league = result["leagues"]["League E"]
        betclic = league["target_bookmakers"]["Betclic"]

        self.assertEqual(league["raw_match_records"], 3)
        self.assertEqual(league["unique_fixture_count"], 2)
        self.assertEqual(league["duplicate_fixture_records"], 1)
        self.assertEqual(league["missing_fixture_identity_records"], 0)
        self.assertEqual(betclic["matches_observed"], 1)
        self.assertEqual(betclic["match_coverage_pct"], 50.0)
        self.assertEqual(betclic["raw_odds_rows"], 4)
        self.assertEqual(betclic["complete_1x2_rows"], 3)
        self.assertEqual(result["raw_match_records"], 3)
        self.assertEqual(result["unique_fixture_count"], 2)

    def test_identity_precedence_matches_java_adapter(self):
        matches = [
            {"league_name": "League F", "event_id": "event-1",
             "match_link": "https://example.test/path#fragment-1"},
            {"league_name": "League F", "event_id": "event-1",
             "match_link": "https://different.test/path#fragment-2"},
            {"league_name": "League F", "match_link": "https://example.test/path#fragment-3"},
            {"league_name": "League F", "match_link": "https://example.test/other#fragment-3"},
            {"league_name": "League F", "home_team": "Home", "away_team": "Away",
             "match_date": "2026-12-12 17:30:00 UTC"},
            {"league_name": "League F", "home_team": "Home", "away_team": "Away",
             "kickoff": "2026-12-12 17:30:00 UTC"},
            {"league_name": "League F", "home_team": "Home", "match_date": "2026-12-12"},
        ]
        result = analyze(matches, min_matches=1)["leagues"]["League F"]
        self.assertEqual(result["unique_fixture_count"], 3)
        self.assertEqual(result["duplicate_fixture_records"], 3)
        self.assertEqual(result["missing_fixture_identity_records"], 1)

    def test_missing_league_records_are_retained_in_unknown_league_and_counted(self):
        matches = [
            {"event_id": "no-league-1", "1x2_market": []},
            {"event_id": "no-league-2", "1x2_market": []},
            {"league_name": "League J", "event_id": "with-league", "1x2_market": []},
        ]
        payload = analyze(matches, min_matches=1)
        unknown = payload["leagues"]["UNKNOWN_LEAGUE"]
        self.assertEqual(payload["raw_match_records"], 3)
        self.assertEqual(payload["unique_fixture_count"], 3)
        self.assertEqual(payload["missing_league_records"], 2)
        self.assertEqual(unknown["raw_match_records"], 2)
        self.assertEqual(unknown["unique_fixture_count"], 2)
        self.assertEqual(unknown["missing_league_records"], 2)

    def test_blocked_outcomes_are_separate_from_price_completeness_and_availability(self):
        result = analyze([fixture("League G", "1", [
            {"bookmaker_name": "Betclic", "1": "2.0", "X": "3.0", "2": "4.0"},
            {"bookmaker_name": "Betclic", "1": "2.1", "X": "3.1", "2": "4.1",
             "blocked_outcomes": ["2"]},
            {"bookmaker_name": "Betclic", "1": "2.2", "X": "3.2", "2": "4.2",
             "blocked_outcomes": ["1", "X", "2"]},
        ])], min_matches=1)
        betclic = result["leagues"]["League G"]["target_bookmakers"]["Betclic"]

        self.assertEqual(betclic["raw_odds_rows"], 3)
        self.assertEqual(betclic["complete_1x2_rows"], 3)
        self.assertEqual(betclic["blocked_1x2_rows"], 2)
        self.assertEqual(betclic["available_complete_1x2_rows"], 1)

        markdown = render_markdown(result)
        self.assertIn("Blocked rows", markdown)
        self.assertIn("Available complete 1X2 rows", markdown)

    def test_blocked_marker_without_complete_prices_is_still_counted_as_blocked(self):
        result = analyze([fixture("League H", "1", [
            {"bookmaker_name": "Unibet", "1": "2.0", "X": None, "2": "4.0",
             "blocked_outcomes": ["X"]},
        ])], min_matches=1)
        unibet = result["leagues"]["League H"]["target_bookmakers"]["Unibet"]
        self.assertEqual(unibet["complete_1x2_rows"], 0)
        self.assertEqual(unibet["blocked_1x2_rows"], 1)
        self.assertEqual(unibet["available_complete_1x2_rows"], 0)

    def test_source_quality_totals_include_non_target_bookmakers(self):
        result = analyze([fixture("League I", "1", [
            {"bookmaker_name": "Betclic", "1": "2.0", "X": "3.0", "2": "4.0"},
            {"bookmaker_name": "OtherBook", "1": "2.1", "X": "3.1", "2": "4.1",
             "blocked_outcomes": ["2"]},
            {"bookmaker_name": "OtherBook", "1": "2.2", "X": None, "2": "4.2",
             "blocked_outcomes": ["X"]},
        ])], min_matches=1)
        league = result["leagues"]["League I"]

        self.assertEqual(result["source_odds_rows"], 3)
        self.assertEqual(result["complete_1x2_rows"], 2)
        self.assertEqual(result["blocked_1x2_rows"], 2)
        self.assertEqual(result["available_complete_1x2_rows"], 1)
        self.assertEqual(league["source_odds_rows"], 3)
        self.assertEqual(league["complete_1x2_rows"], 2)
        self.assertEqual(league["blocked_1x2_rows"], 2)
        self.assertEqual(league["available_complete_1x2_rows"], 1)


if __name__ == "__main__":
    unittest.main()
