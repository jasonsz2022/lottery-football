#!/usr/bin/env python3
"""Summarize observed pre-match 1X2 bookmaker coverage per league.

Raw record/odds-row counts are preserved. Fixture coverage and screening
thresholds use unique fixtures with an identifiable match identity.
"""
from __future__ import annotations

import argparse
import json
import re
from collections import defaultdict
from pathlib import Path

TARGETS = {
    "Betclic": {"betclic", "betclicfr"},
    "Bets.io": {"betsio"},
    "bwin": {"bwin", "bwinfr"},
    "Roobet": {"roobet"},
    "Stake": {"stake", "stakecom"},
    "Unibet": {"unibet", "unibetfr"},
    "Winamax": {"winamax"},
}


def norm(value: object) -> str:
    return re.sub(r"[^a-z0-9]", "", str(value or "").lower())


def fixture_identity(match: dict) -> str:
    """Mirror OddsHarvesterJsonAdapter + BookmakerCoverageEvaluator identity precedence."""
    source_id = str(match.get("event_id") or "").strip()
    if source_id:
        return source_id
    link = str(match.get("match_link") or "").strip()
    if link:
        fragment = link.rsplit("#", 1)[-1].strip() if "#" in link else ""
        return fragment or link
    home = str(match.get("home_team") or "").strip()
    away = str(match.get("away_team") or "").strip()
    kickoff = str(match.get("match_date") or match.get("kickoff") or match.get("kickoff_utc") or "").strip()
    return "|".join((home, away, kickoff)) if home and away and kickoff else ""


def market_rows(match: dict) -> list[dict]:
    rows = match.get("1x2_market")
    if not isinstance(rows, list):
        rows = match.get("markets", [])
    return [row for row in rows if isinstance(row, dict)] if isinstance(rows, list) else []


def complete_1x2(row: dict) -> bool:
    """True when all three 1X2 prices are numeric and greater than 1.0."""
    try:
        return all(float(row[key]) > 1.0 for key in ("1", "X", "2"))
    except (KeyError, TypeError, ValueError):
        return False


def blocked_outcomes(row: dict) -> list[str]:
    """Return source-marked unavailable outcomes without interpreting prices."""
    value = row.get("blocked_outcomes")
    if isinstance(value, (list, tuple, set)):
        return sorted({str(item).strip() for item in value if str(item).strip()})
    if isinstance(value, str) and value.strip():
        return [value.strip()]
    return []


def analyze(matches: list, min_matches: int = 5) -> dict:
    leagues: dict[str, list[dict]] = defaultdict(list)
    for match in matches:
        if not isinstance(match, dict):
            continue
        league = str(match.get("league_name") or match.get("league") or "").strip() or "UNKNOWN_LEAGUE"
        leagues[league].append(match)

    result = {}
    for league, records in sorted(leagues.items(), key=lambda item: item[0].casefold()):
        identities = [fixture_identity(match) for match in records]
        unique_fixture_ids = {identity for identity in identities if identity}
        missing_identity_records = sum(not identity for identity in identities)
        duplicate_fixture_records = len(records) - missing_identity_records - len(unique_fixture_ids)

        source_quality = {
            "source_odds_rows": 0, "complete_1x2_rows": 0,
            "blocked_1x2_rows": 0, "available_complete_1x2_rows": 0,
        }
        stats = {
            target: {
                "matched_names": [], "matches_observed": set(), "rows": 0,
                "complete_1x2_rows": 0, "blocked_1x2_rows": 0,
                "available_complete_1x2_rows": 0,
            }
            for target in TARGETS
        }
        for match, fixture_id in zip(records, identities):
            for row in market_rows(match):
                is_complete = complete_1x2(row)
                blocked = bool(blocked_outcomes(row))
                source_quality["source_odds_rows"] += 1
                if is_complete:
                    source_quality["complete_1x2_rows"] += 1
                if blocked:
                    source_quality["blocked_1x2_rows"] += 1
                if is_complete and not blocked:
                    source_quality["available_complete_1x2_rows"] += 1

                raw_name = str(row.get("bookmaker_name") or row.get("name") or "").strip()
                if not raw_name:
                    continue
                normalized = norm(raw_name)
                for target, aliases in TARGETS.items():
                    if normalized in aliases:
                        item = stats[target]
                        if raw_name not in item["matched_names"]:
                            item["matched_names"].append(raw_name)
                        # These are intentionally raw source-row counts, including duplicates.
                        item["rows"] += 1
                        if fixture_id:
                            item["matches_observed"].add(fixture_id)
                        if is_complete:
                            item["complete_1x2_rows"] += 1
                        if blocked:
                            item["blocked_1x2_rows"] += 1
                        if is_complete and not blocked:
                            item["available_complete_1x2_rows"] += 1
                        break

        target_report = {}
        ranked = []
        for target, item in stats.items():
            observed = len(item["matches_observed"])
            if observed:
                status = "OBSERVED_IN_SAMPLE"
            elif item["rows"]:
                status = "ROWS_OBSERVED_FIXTURE_ID_MISSING"
            else:
                status = "NOT_OBSERVED_IN_SAMPLE"
            entry = {
                "status": status,
                "matched_names": sorted(item["matched_names"], key=str.casefold),
                "matches_observed": observed,
                "match_coverage_pct": round(observed / len(unique_fixture_ids) * 100, 1)
                if unique_fixture_ids else 0.0,
                "raw_odds_rows": item["rows"],
                "complete_1x2_rows": item["complete_1x2_rows"],
                "blocked_1x2_rows": item["blocked_1x2_rows"],
                "available_complete_1x2_rows": item["available_complete_1x2_rows"],
            }
            target_report[target] = entry
            if observed:
                ranked.append((observed, item["complete_1x2_rows"], target))
        ranked.sort(key=lambda x: (-x[0], -x[1], x[2].casefold()))
        missing_league_records = sum(
            not str(match.get("league_name") or match.get("league") or "").strip()
            for match in records
        )
        result[league] = {
            "raw_match_records": len(records),
            "missing_league_records": missing_league_records,
            **source_quality,
            "unique_fixture_count": len(unique_fixture_ids),
            "duplicate_fixture_records": duplicate_fixture_records,
            "missing_fixture_identity_records": missing_identity_records,
            "sample_status": "SUFFICIENT_FOR_SCREENING"
            if len(unique_fixture_ids) >= min_matches else "SMALL_SAMPLE",
            "minimum_unique_fixtures_for_screening": min_matches,
            "target_bookmakers": target_report,
            "observed_target_ranking": [
                {"rank": index + 1, "bookmaker": name, "matches_observed": count,
                 "raw_odds_rows": stats[name]["rows"], "complete_1x2_rows": rows,
                 "blocked_1x2_rows": stats[name]["blocked_1x2_rows"],
                 "available_complete_1x2_rows": stats[name]["available_complete_1x2_rows"]}
                for index, (count, rows, name) in enumerate(ranked)
            ],
            "ranking_is_recommendation": len(unique_fixture_ids) >= min_matches and bool(ranked),
        }
    total_source_quality = {
        "source_odds_rows": sum(data["source_odds_rows"] for data in result.values()),
        "complete_1x2_rows": sum(data["complete_1x2_rows"] for data in result.values()),
        "blocked_1x2_rows": sum(data["blocked_1x2_rows"] for data in result.values()),
        "available_complete_1x2_rows": sum(data["available_complete_1x2_rows"] for data in result.values()),
    }
    return {
        "market": "pre-match 1X2",
        **total_source_quality,
        "raw_match_records": sum(len(v) for v in leagues.values()),
        "unique_fixture_count": sum(len({fixture_identity(m) for m in v if fixture_identity(m)}) for v in leagues.values()),
        "missing_fixture_identity_records": sum(
            1 for records in leagues.values() for match in records if not fixture_identity(match)
        ),
        "missing_league_records": sum(
            1 for records in leagues.values()
            for match in records
            if not str(match.get("league_name") or match.get("league") or "").strip()
        ),
        "league_count": len(leagues),
        "minimum_unique_fixtures_for_screening": min_matches,
        "counting_rules": {
            "fixture_coverage": "event_id; otherwise match_link fragment; otherwise full match_link; otherwise home_team + away_team + kickoff (match_date, then kickoff, then kickoff_utc). Identity is counted within each league, with blank leagues grouped as UNKNOWN_LEAGUE.",
            "missing_identity": "Records without any identity form are excluded from unique fixture counts and coverage denominator.",
            "missing_league": "Records without league_name or league are retained in UNKNOWN_LEAGUE and counted separately; they are not silently dropped.",
            "raw_odds_rows": "Counts source bookmaker rows as received, including rows from duplicate fixture records.",
            "complete_1x2_rows": "Counts source rows with numeric 1, X and 2 prices, each greater than 1.0; includes duplicate records, regardless of blocked_outcomes.",
            "blocked_1x2_rows": "Counts source rows with a non-empty blocked_outcomes marker; includes partial or fully blocked rows.",
            "available_complete_1x2_rows": "Counts rows with complete numeric 1X2 prices and no blocked_outcomes marker; this is the strict fully-available 1X2 row count.",
            "source_quality_scope": "Top-level and per-league source quality counts include every source market row, not only the seven target bookmakers.",
        },
        "interpretation": "Counts describe only this collection. NOT_OBSERVED_IN_SAMPLE does not mean unavailable.",
        "leagues": result,
    }


def render_markdown(payload: dict) -> str:
    lines = [
        "# OddsHarvester bookmaker coverage by league",
        "",
        f"- Raw match records: {payload['raw_match_records']}",
        f"- Unique identifiable fixtures: {payload['unique_fixture_count']}",
        f"- Records missing fixture identity: {payload['missing_fixture_identity_records']}",
        f"- Records missing league: {payload['missing_league_records']}",
        f"- Leagues (including UNKNOWN_LEAGUE when needed): {payload['league_count']}",
        f"- Source odds rows: {payload['source_odds_rows']}",
        f"- Price-complete 1X2 rows: {payload['complete_1x2_rows']}",
        f"- Rows with blocked outcomes: {payload['blocked_1x2_rows']}",
        f"- Fully available complete 1X2 rows: {payload['available_complete_1x2_rows']}",
        f"- Market: {payload['market']}",
        f"- Minimum sample for screening: {payload['minimum_unique_fixtures_for_screening']} unique fixtures per league",
        "- Raw odds-row and complete 1X2-row counts include duplicate source records; fixture coverage is deduplicated.",
        "- A zero count means not observed in this collection, not that the bookmaker does not offer the league.",
        "",
    ]
    for league, data in payload["leagues"].items():
        lines += [
            f"## {league}",
            "",
            f"- Raw match records: {data['raw_match_records']}",
            f"- Unique identifiable fixtures: {data['unique_fixture_count']}",
            f"- Duplicate fixture records: {data['duplicate_fixture_records']}",
            f"- Records missing fixture identity: {data['missing_fixture_identity_records']}",
            f"- Records missing league: {data['missing_league_records']}",
            f"- Sample status: {data['sample_status']}",
            f"- Source odds rows: {data['source_odds_rows']}",
            f"- Price-complete 1X2 rows: {data['complete_1x2_rows']}",
            f"- Rows with blocked outcomes: {data['blocked_1x2_rows']}",
            f"- Fully available complete 1X2 rows: {data['available_complete_1x2_rows']}",
            "| Bookmaker | Status | Unique matches | Coverage | Raw odds rows | Complete 1X2 rows | Blocked rows | Available complete 1X2 rows |",
            "|---|---|---:|---:|---:|---:|---:|---:|",
        ]
        for name, item in data["target_bookmakers"].items():
            lines.append(
                f"| {name} | {item['status']} | {item['matches_observed']} | "
                f"{item['match_coverage_pct']:.1f}% | {item['raw_odds_rows']} | {item['complete_1x2_rows']} | "
                f"{item['blocked_1x2_rows']} | {item['available_complete_1x2_rows']} |"
            )
        if data["ranking_is_recommendation"]:
            lines += ["", "Observed ranking (screening only):"]
            for item in data["observed_target_ranking"]:
                lines.append(
                    f"{item['rank']}. {item['bookmaker']} — {item['matches_observed']} unique matches, "
                    f"{item['raw_odds_rows']} raw rows, {item['complete_1x2_rows']} price-complete rows, "
                    f"{item['available_complete_1x2_rows']} fully available rows"
                )
        else:
            lines += ["", "No bookmaker recommendation: unique-fixture sample is below the screening threshold or no target bookmaker was observed."]
        lines.append("")
    return "\n".join(lines)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("input_json")
    parser.add_argument("--min-matches", type=int, default=5,
                        help="minimum unique identifiable fixtures per league")
    parser.add_argument("--output-json", required=True)
    parser.add_argument("--output-md", required=True)
    args = parser.parse_args()
    if args.min_matches < 1:
        parser.error("--min-matches must be at least 1")
    source = Path(args.input_json)
    matches = json.loads(source.read_text(encoding="utf-8-sig"))
    if not isinstance(matches, list):
        raise SystemExit("OddsHarvester input must be a JSON array")
    payload = analyze(matches, args.min_matches)
    Path(args.output_json).write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8")
    Path(args.output_md).write_text(render_markdown(payload), encoding="utf-8")
    print(render_markdown(payload))


if __name__ == "__main__":
    main()
