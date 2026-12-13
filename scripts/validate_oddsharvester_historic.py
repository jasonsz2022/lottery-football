#!/usr/bin/env python3
"""Offline audit of OddsHarvester historic listing and 1X2 odds-history JSON.

This is a data-availability audit, not a production importer or a rule evaluator.
It deliberately keeps listing coverage separate from detailed match/odds coverage.
"""
from __future__ import annotations

import argparse
from datetime import date, datetime
import json
from pathlib import Path
import re
import sys
from typing import Any


def _match_id(link: Any) -> str | None:
    if not isinstance(link, str) or not link.strip():
        return None
    fragment = link.rsplit("#", 1)[-1].strip()
    return fragment if fragment and fragment != link else None


def _valid_date(value: Any) -> bool:
    if not isinstance(value, str) or not value.strip():
        return False
    try:
        date.fromisoformat(value[:10])
        return True
    except ValueError:
        return False


def audit_listing(rows: Any) -> dict[str, Any]:
    issues: list[str] = []
    if not isinstance(rows, list):
        return {"record_count": 0, "valid_records": 0, "unique_match_ids": 0,
                "duplicate_match_ids": [], "issues": ["listing_root_must_be_array"]}
    seen: set[str] = set()
    duplicates: set[str] = set()
    valid = 0
    for index, row in enumerate(rows):
        if not isinstance(row, dict):
            issues.append(f"listing[{index}]:record_must_be_object")
            continue
        required = ("match_link", "sport", "league", "season", "match_day")
        missing = [key for key in required if not row.get(key)]
        mid = _match_id(row.get("match_link"))
        if missing:
            issues.append(f"listing[{index}]:missing_{'_'.join(missing)}")
        if mid is None:
            issues.append(f"listing[{index}]:missing_oddsportal_match_id")
        elif mid in seen:
            duplicates.add(mid)
        else:
            seen.add(mid)
        if not _valid_date(row.get("match_day")):
            issues.append(f"listing[{index}]:invalid_match_day")
        if not missing and mid and _valid_date(row.get("match_day")):
            valid += 1
    if duplicates:
        issues.append("listing_contains_duplicate_match_ids")
    return {
        "record_count": len(rows), "valid_records": valid,
        "unique_match_ids": len(seen), "duplicate_match_ids": sorted(duplicates),
        "issues": issues,
    }


def _positive_number(value: Any) -> bool:
    try:
        return float(value) > 1.0
    except (TypeError, ValueError):
        return False


def _timestamp(value: Any) -> bool:
    if not isinstance(value, str) or not value.strip():
        return False
    try:
        datetime.fromisoformat(value.replace("Z", "+00:00"))
        return True
    except ValueError:
        return False


def audit_match_data(rows: Any) -> dict[str, Any]:
    issues: list[str] = []
    total_bookmakers = 0
    complete_bookmakers = 0
    opening_outcome_count = 0
    history_node_count = 0
    naive_timestamp_count = 0
    matches_with_scores = 0
    matches_with_identity = 0
    match_ids: set[str] = set()
    if not isinstance(rows, list):
        return {"record_count": 0, "matches_with_identity": 0, "matches_with_scores": 0,
                "bookmaker_count": 0, "bookmakers_with_complete_opening_1x2": 0,
                "opening_outcome_count": 0, "history_node_count": 0,
                "naive_timestamp_count": 0, "unique_match_ids": 0,
                "issues": ["match_data_root_must_be_array"]}
    for mi, match in enumerate(rows):
        if not isinstance(match, dict):
            issues.append(f"match[{mi}]:record_must_be_object")
            continue
        mid = _match_id(match.get("match_link"))
        identity_ok = bool(mid and match.get("match_date") and match.get("league_name")
                           and match.get("home_team") and match.get("away_team"))
        if identity_ok:
            matches_with_identity += 1
            match_ids.add(mid)
        else:
            issues.append(f"match[{mi}]:incomplete_match_identity")
        score_ok = (match.get("home_score") not in (None, "") and
                    match.get("away_score") not in (None, ""))
        if score_ok:
            matches_with_scores += 1
        else:
            issues.append(f"match[{mi}]:missing_final_score")
        markets = match.get("1x2_market")
        if not isinstance(markets, list) or not markets:
            issues.append(f"match[{mi}]:missing_1x2_market")
            continue
        bookmaker_names: set[str] = set()
        for bi, bookmaker in enumerate(markets):
            total_bookmakers += 1
            if not isinstance(bookmaker, dict):
                issues.append(f"match[{mi}].bookmaker[{bi}]:record_must_be_object")
                continue
            name = bookmaker.get("bookmaker_name")
            if not isinstance(name, str) or not name.strip():
                issues.append(f"match[{mi}].bookmaker[{bi}]:missing_bookmaker_name")
            elif name in bookmaker_names:
                issues.append(f"match[{mi}]:duplicate_bookmaker_{name}")
            else:
                bookmaker_names.add(name)
            # OddsHarvester preserves three positional history blocks (1, X, 2).
            blocks = bookmaker.get("odds_history_data")
            complete = isinstance(blocks, list) and len(blocks) == 3
            if not complete:
                issues.append(f"match[{mi}].bookmaker[{bi}]:expected_three_outcome_history_blocks")
                continue
            bookmaker_complete = True
            for oi, block in enumerate(blocks):
                if not isinstance(block, dict):
                    bookmaker_complete = False
                    issues.append(f"match[{mi}].bookmaker[{bi}].outcome[{oi}]:invalid_history_block")
                    continue
                opening = block.get("opening_odds")
                if not isinstance(opening, dict) or not _positive_number(opening.get("odds")):
                    bookmaker_complete = False
                    issues.append(f"match[{mi}].bookmaker[{bi}].outcome[{oi}]:missing_or_invalid_opening_odds")
                else:
                    opening_outcome_count += 1
                    if not _timestamp(opening.get("timestamp")):
                        bookmaker_complete = False
                        issues.append(f"match[{mi}].bookmaker[{bi}].outcome[{oi}]:invalid_opening_timestamp")
                    elif "T" in opening["timestamp"] and not re.search(r"(Z|[+-]\d\d:\d\d)$", opening["timestamp"]):
                        naive_timestamp_count += 1
                history = block.get("odds_history")
                if not isinstance(history, list) or not history:
                    bookmaker_complete = False
                    issues.append(f"match[{mi}].bookmaker[{bi}].outcome[{oi}]:empty_odds_history")
                    continue
                for hi, node in enumerate(history):
                    if not isinstance(node, dict) or not _positive_number(node.get("odds")) or not _timestamp(node.get("timestamp")):
                        bookmaker_complete = False
                        issues.append(f"match[{mi}].bookmaker[{bi}].outcome[{oi}].history[{hi}]:invalid_node")
                        continue
                    history_node_count += 1
                    if "T" in node["timestamp"] and not re.search(r"(Z|[+-]\d\d:\d\d)$", node["timestamp"]):
                        naive_timestamp_count += 1
            if bookmaker_complete:
                complete_bookmakers += 1
    if naive_timestamp_count:
        issues.append("timestamps_are_naive_local_time_timezone_must_be_preserved_from_scrape_configuration")
    return {
        "record_count": len(rows), "matches_with_identity": matches_with_identity,
        "matches_with_scores": matches_with_scores, "bookmaker_count": total_bookmakers,
        "bookmakers_with_complete_opening_1x2": complete_bookmakers,
        "opening_outcome_count": opening_outcome_count, "history_node_count": history_node_count,
        "naive_timestamp_count": naive_timestamp_count, "unique_match_ids": len(match_ids),
        "issues": issues,
    }


def audit_fixture_inventory(root: Path) -> dict[str, Any]:
    """Count pinned upstream JSON fixtures without treating fixture count as coverage."""
    if not root.is_dir():
        return {"available": False, "error": "fixture_root_not_found"}
    files = sorted(root.rglob("*.json"))
    names = [path.name for path in files]
    return {
        "available": True,
        "total_json_files": len(files),
        "historic_listing_files": sum(name == "historic_listing.json" for name in names),
        "odds_history_files": sum("odds_history" in name for name in names),
        "other_market_json_files": sum(
            name not in ("metadata.json", "historic_listing.json") and "odds_history" not in name
            for name in names
        ),
        "scope_note": "fixture inventory only; fixture counts do not establish league, season, bookmaker, or match coverage",
    }


def build_report(listing: Any, match_data: Any, fixture_root: Path | None = None) -> dict[str, Any]:
    listing_report = audit_listing(listing)
    match_report = audit_match_data(match_data)
    blockers = []
    if listing_report["issues"]:
        blockers.append("historic_listing_has_quality_issues")
    if match_report["issues"]:
        # Naive timestamps are a configuration requirement, not missing data;
        # retain as a warning separately below.
        hard_issues = [item for item in match_report["issues"] if not item.startswith("timestamps_are_naive")]
        if hard_issues:
            blockers.append("historic_match_or_odds_history_has_quality_issues")
    return {
        "schema_version": 1,
        "scope": "pinned OddsHarvester offline repository fixtures; not a live coverage claim",
        "source": "jordantete/OddsHarvester@9ce345646026a0c1f0fd2d71f4b2396c4b107aca",
        "listing": listing_report,
        "match_odds_history": match_report,
        "fixture_inventory": audit_fixture_inventory(fixture_root) if fixture_root else None,
        "blockers": blockers,
        "warnings": (["history timestamps are naive local times; persist the configured browser timezone and never assume UTC"]
                     if match_report["naive_timestamp_count"] else []),
        "production_ready": False,
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--listing", required=True, type=Path)
    parser.add_argument("--match-data", required=True, type=Path)
    parser.add_argument("--fixture-root", type=Path)
    parser.add_argument("--report", type=Path)
    args = parser.parse_args()
    report = build_report(json.loads(args.listing.read_text(encoding="utf-8")),
                          json.loads(args.match_data.read_text(encoding="utf-8")), args.fixture_root)
    rendered = json.dumps(report, ensure_ascii=False, indent=2) + "\n"
    if args.report:
        args.report.parent.mkdir(parents=True, exist_ok=True)
        args.report.write_text(rendered, encoding="utf-8")
    print(rendered, end="")
    return 1 if report["blockers"] else 0


if __name__ == "__main__":
    sys.exit(main())
