"""Audit OddsHarvester 1X2 history block mapping and node integrity.

The pinned upstream schema stores outcome blocks positionally: 1, X, 2.
This module validates that contract without modifying or normalizing source data.
"""
from __future__ import annotations

from datetime import datetime
from typing import Any

OUTCOMES = ("1", "X", "2")


def _parse_timestamp(value: Any) -> datetime | None:
    if not isinstance(value, str) or not value.strip():
        return None
    raw = value.strip()
    if raw.endswith(" UTC"):
        raw = raw[:-4] + "+00:00"
    try:
        return datetime.fromisoformat(raw.replace("Z", "+00:00"))
    except ValueError:
        return None


def _positive_odds(value: Any) -> bool:
    try:
        return float(value) > 1.0
    except (TypeError, ValueError):
        return False


def audit_history_nodes(matches: Any) -> dict[str, Any]:
    result: dict[str, Any] = {
        "matches": 0, "bookmakers": 0, "outcome_blocks": 0,
        "outcome_block_counts": {outcome: 0 for outcome in OUTCOMES},
        "history_nodes": 0, "exact_duplicate_nodes": 0,
        "non_monotonic_histories": 0, "history_before_opening": 0,
        "invalid_nodes": 0, "naive_timestamps": 0, "issues": [],
    }
    issues: list[str] = result["issues"]
    if not isinstance(matches, list):
        issues.append("matches_root_must_be_array")
        return result

    for mi, match in enumerate(matches):
        if not isinstance(match, dict):
            issues.append(f"match[{mi}]:not_object")
            continue
        result["matches"] += 1
        markets = match.get("1x2_market")
        if not isinstance(markets, list):
            issues.append(f"match[{mi}]:missing_1x2_market")
            continue
        for bi, bookmaker in enumerate(markets):
            if not isinstance(bookmaker, dict):
                issues.append(f"match[{mi}].bookmaker[{bi}]:not_object")
                continue
            result["bookmakers"] += 1
            if bookmaker.get("submarket_name") not in (None, "1X2"):
                issues.append(f"match[{mi}].bookmaker[{bi}]:unexpected_submarket")
            if bookmaker.get("period") not in (None, "FullTime"):
                issues.append(f"match[{mi}].bookmaker[{bi}]:unexpected_period")
            blocks = bookmaker.get("odds_history_data")
            if not isinstance(blocks, list) or len(blocks) != 3:
                issues.append(f"match[{mi}].bookmaker[{bi}]:expected_positional_1_X_2_blocks")
                continue

            for oi, (outcome, block) in enumerate(zip(OUTCOMES, blocks)):
                result["outcome_blocks"] += 1
                result["outcome_block_counts"][outcome] += 1
                prefix = f"match[{mi}].bookmaker[{bi}].outcome[{outcome}]"
                if not isinstance(block, dict):
                    result["invalid_nodes"] += 1
                    issues.append(f"{prefix}:block_not_object")
                    continue

                opening = block.get("opening_odds")
                opening_time = _parse_timestamp(opening.get("timestamp")) if isinstance(opening, dict) else None
                opening_price = opening.get("odds") if isinstance(opening, dict) else None
                if opening_time is None or not _positive_odds(opening_price):
                    issues.append(f"{prefix}:invalid_or_missing_opening")
                elif opening_time.tzinfo is None:
                    result["naive_timestamps"] += 1

                history = block.get("odds_history")
                if not isinstance(history, list) or not history:
                    issues.append(f"{prefix}:empty_history")
                    continue

                parsed: list[datetime] = []
                seen: set[tuple[str, str]] = set()
                for ni, node in enumerate(history):
                    node_prefix = f"{prefix}.history[{ni}]"
                    if not isinstance(node, dict):
                        result["invalid_nodes"] += 1
                        issues.append(f"{node_prefix}:not_object")
                        continue
                    timestamp = _parse_timestamp(node.get("timestamp"))
                    odds = node.get("odds")
                    if timestamp is None or not _positive_odds(odds):
                        result["invalid_nodes"] += 1
                        issues.append(f"{node_prefix}:invalid_timestamp_or_odds")
                        continue
                    result["history_nodes"] += 1
                    if timestamp.tzinfo is None:
                        result["naive_timestamps"] += 1
                    if opening_time is not None and timestamp < opening_time:
                        result["history_before_opening"] += 1
                        issues.append(f"{node_prefix}:history_before_opening")
                    key = (str(node.get("timestamp")), str(odds))
                    if key in seen:
                        result["exact_duplicate_nodes"] += 1
                    seen.add(key)
                    parsed.append(timestamp)

                if len(parsed) > 1:
                    ascending = all(a <= b for a, b in zip(parsed, parsed[1:]))
                    descending = all(a >= b for a, b in zip(parsed, parsed[1:]))
                    if not (ascending or descending):
                        result["non_monotonic_histories"] += 1
                        issues.append(f"{prefix}:non_monotonic_timestamp_order")

    if result["naive_timestamps"]:
        issues.append("naive_timestamps_require_explicit_source_timezone;_do_not_assume_utc")
    return result
