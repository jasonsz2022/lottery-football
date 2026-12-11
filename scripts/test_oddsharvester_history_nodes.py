import importlib.util
import unittest
from pathlib import Path

MODULE_PATH = Path(__file__).with_name("audit_oddsharvester_history_nodes.py")
SPEC = importlib.util.spec_from_file_location("history_nodes_audit", MODULE_PATH)
AUDIT = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(AUDIT)


def block(opening="2025-12-27T17:08:00", history=None):
    return {
        "opening_odds": {"timestamp": opening, "odds": 2.0},
        "odds_history": history if history is not None else [
            {"timestamp": "2026-01-04T16:58:00", "odds": 1.9}
        ],
    }


class HistoryNodeAuditTest(unittest.TestCase):
    def test_maps_three_blocks_by_documented_position(self):
        match = {"1x2_market": [{
            "bookmaker_name": "ExampleBook", "submarket_name": "1X2",
            "period": "FullTime", "odds_history_data": [
                block(), block(), block()
            ]
        }]}
        result = AUDIT.audit_history_nodes([match])
        self.assertEqual({"1": 1, "X": 1, "2": 1}, result["outcome_block_counts"])
        self.assertEqual(3, result["history_nodes"])

    def test_rejects_wrong_block_count(self):
        result = AUDIT.audit_history_nodes([{"1x2_market": [{
            "odds_history_data": [block(), block()]
        }]}])
        self.assertTrue(any("expected_positional_1_X_2_blocks" in x for x in result["issues"]))

    def test_counts_exact_duplicates_without_deleting_them(self):
        node = {"timestamp": "2026-01-04T16:58:00", "odds": 1.9}
        result = AUDIT.audit_history_nodes([{"1x2_market": [{
            "odds_history_data": [block(history=[node, node]), block(), block()]
        }]}])
        self.assertEqual(4, result["history_nodes"])
        self.assertEqual(1, result["exact_duplicate_nodes"])

    def test_detects_non_monotonic_order_and_history_before_opening(self):
        result = AUDIT.audit_history_nodes([{"1x2_market": [{
            "odds_history_data": [
                block(history=[
                    {"timestamp": "2026-01-04T17:00:00", "odds": 1.8},
                    {"timestamp": "2025-12-20T16:00:00", "odds": 1.6},
                    {"timestamp": "2026-01-04T16:00:00", "odds": 1.7},
                ]),
                block(), block()
            ]
        }]}])
        self.assertEqual(1, result["non_monotonic_histories"])
        self.assertEqual(1, result["history_before_opening"])

    def test_naive_timestamps_are_reported_not_assumed_utc(self):
        result = AUDIT.audit_history_nodes([{"1x2_market": [{
            "odds_history_data": [block(), block(), block()]
        }]}])
        self.assertGreater(result["naive_timestamps"], 0)
        self.assertTrue(any("do_not_assume_utc" in x for x in result["issues"]))

    def test_invalid_and_missing_odds_are_not_zero_filled(self):
        result = AUDIT.audit_history_nodes([{"1x2_market": [{
            "odds_history_data": [
                {"opening_odds": None, "odds_history": [{"timestamp": "bad", "odds": None}]},
                block(), block()
            ]
        }]}])
        self.assertGreater(result["invalid_nodes"], 0)
        self.assertTrue(any("invalid_or_missing_opening" in x for x in result["issues"]))


if __name__ == "__main__":
    unittest.main()
