import importlib.util
import unittest
from pathlib import Path

MODULE_PATH = Path(__file__).with_name("validate_oddsharvester_historic.py")
SPEC = importlib.util.spec_from_file_location("historic_audit", MODULE_PATH)
AUDIT = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(AUDIT)


class HistoricAuditTest(unittest.TestCase):
    def test_listing_requires_stable_event_id_and_match_day(self):
        good = [{"match_link": "https://x.test/h2h/a-b/#event1", "sport": "football",
                 "league": "england-premier-league", "season": "2024-2025", "match_day": "2025-05-25"}]
        result = AUDIT.audit_listing(good)
        self.assertEqual(1, result["valid_records"])
        bad = AUDIT.audit_listing([{"match_link": "https://x.test/no-fragment", "sport": "football"}])
        self.assertEqual(0, bad["valid_records"])
        self.assertTrue(any("missing_oddsportal_match_id" in item for item in bad["issues"]))

    def test_three_outcomes_require_opening_and_nonempty_history_each(self):
        block = {"opening_odds": {"timestamp": "2025-12-27T17:08:00", "odds": 1.6},
                 "odds_history": [{"timestamp": "2026-01-04T16:58:00", "odds": 1.46}]}
        match = {"match_link": "https://x.test/#event2", "match_date": "2026-01-04 17:30:00 UTC",
                 "league_name": "Premier League", "home_team": "A", "away_team": "B",
                 "home_score": "1", "away_score": "1",
                 "1x2_market": [{"bookmaker_name": "Book", "odds_history_data": [block, block, block]}]}
        result = AUDIT.audit_match_data([match])
        self.assertEqual(1, result["bookmakers_with_complete_opening_1x2"])
        self.assertEqual(3, result["opening_outcome_count"])
        self.assertEqual(3, result["history_node_count"])
        self.assertEqual(6, result["naive_timestamp_count"])

    def test_missing_one_outcome_opening_is_not_treated_as_complete(self):
        block = {"opening_odds": {"timestamp": "2025-12-27T17:08:00", "odds": 1.6},
                 "odds_history": [{"timestamp": "2026-01-04T16:58:00", "odds": 1.46}]}
        missing = {"opening_odds": None, "odds_history": []}
        match = {"match_link": "https://x.test/#event3", "match_date": "2026-01-04 17:30:00 UTC",
                 "league_name": "Premier League", "home_team": "A", "away_team": "B",
                 "home_score": "1", "away_score": "1",
                 "1x2_market": [{"bookmaker_name": "Book", "odds_history_data": [block, missing, block]}]}
        result = AUDIT.audit_match_data([match])
        self.assertEqual(0, result["bookmakers_with_complete_opening_1x2"])
        self.assertTrue(any("missing_or_invalid_opening_odds" in item for item in result["issues"]))

    def test_fixture_inventory_counts_history_separately(self):
        import tempfile
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / "historic-listing").mkdir()
            (root / "match-a").mkdir()
            (root / "historic-listing" / "historic_listing.json").write_text("[]", encoding="utf-8")
            (root / "match-a" / "1x2_odds_history.json").write_text("[]", encoding="utf-8")
            (root / "match-a" / "1x2_full_time_all.json").write_text("[]", encoding="utf-8")
            result = AUDIT.audit_fixture_inventory(root)
        self.assertEqual(3, result["total_json_files"])
        self.assertEqual(1, result["historic_listing_files"])
        self.assertEqual(1, result["odds_history_files"])
        self.assertEqual(1, result["other_market_json_files"])

    def test_report_never_claims_production_readiness(self):
        report = AUDIT.build_report([], [])
        self.assertFalse(report["production_ready"])
        self.assertIn("not a live coverage claim", report["scope"])


if __name__ == "__main__":
    unittest.main()
