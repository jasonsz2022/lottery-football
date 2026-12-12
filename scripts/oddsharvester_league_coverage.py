#!/usr/bin/env python3
"""Summarize observed pre-match 1X2 bookmaker coverage per league.

Zero observations mean "not observed in this sample", never "bookmaker unavailable".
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


def market_rows(match: dict) -> list[dict]:
    rows = match.get("1x2_market")
    if not isinstance(rows, list):
        rows = match.get("markets", [])
    return [row for row in rows if isinstance(row, dict)] if isinstance(rows, list) else []


def complete_1x2(row: dict) -> bool:
    try:
        return all(float(row[key]) > 1.0 for key in ("1", "X", "2"))
    except (KeyError, TypeError, ValueError):
        return False


def analyze(matches: list, min_matches: int = 5) -> dict:
    leagues: dict[str, list[dict]] = defaultdict(list)
    for match in matches:
        if not isinstance(match, dict):
            continue
        league = str(match.get("league_name") or match.get("league") or "").strip() or "UNKNOWN_LEAGUE"
        leagues[league].append(match)

    result = {}
    for league, fixtures in sorted(leagues.items(), key=lambda item: item[0].casefold()):
        stats = {
            target: {"matched_names": [], "matches_observed": set(), "rows": 0, "complete_1x2_rows": 0}
            for target in TARGETS
        }
        for match in fixtures:
            fixture_id = str(match.get("match_link") or "").strip()
            if not fixture_id:
                identity_parts = [str(match.get(k) or "").strip() for k in ("match_date", "home_team", "away_team")]
                fixture_id = "|".join(identity_parts) if any(identity_parts) else ""
            for row in market_rows(match):
                raw_name = str(row.get("bookmaker_name") or row.get("name") or "").strip()
                if not raw_name:
                    continue
                normalized = norm(raw_name)
                for target, aliases in TARGETS.items():
                    if normalized in aliases:
                        item = stats[target]
                        if raw_name not in item["matched_names"]:
                            item["matched_names"].append(raw_name)
                        item["rows"] += 1
                        if fixture_id:
                            item["matches_observed"].add(fixture_id)
                        if complete_1x2(row):
                            item["complete_1x2_rows"] += 1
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
                "match_coverage_pct": round(observed / len(fixtures) * 100, 1) if fixtures else 0.0,
                "rows": item["rows"],
                "complete_1x2_rows": item["complete_1x2_rows"],
            }
            target_report[target] = entry
            if observed:
                ranked.append((observed, item["complete_1x2_rows"], target))
        ranked.sort(key=lambda x: (-x[0], -x[1], x[2].casefold()))
        result[league] = {
            "sample_matches": len(fixtures),
            "sample_status": "SUFFICIENT_FOR_SCREENING" if len(fixtures) >= min_matches else "SMALL_SAMPLE",
            "minimum_matches_for_screening": min_matches,
            "target_bookmakers": target_report,
            "observed_target_ranking": [
                {"rank": index + 1, "bookmaker": name, "matches_observed": count, "complete_1x2_rows": rows}
                for index, (count, rows, name) in enumerate(ranked)
            ],
            "ranking_is_recommendation": len(fixtures) >= min_matches and bool(ranked),
        }
    return {
        "market": "pre-match 1X2",
        "match_count": sum(len(v) for v in leagues.values()),
        "league_count": len(leagues),
        "minimum_matches_for_screening": min_matches,
        "interpretation": "Counts describe only this collection. NOT_OBSERVED_IN_SAMPLE does not mean unavailable.",
        "leagues": result,
    }


def render_markdown(payload: dict) -> str:
    lines = [
        "# OddsHarvester bookmaker coverage by league",
        "",
        f"- Matches: {payload['match_count']}",
        f"- Leagues: {payload['league_count']}",
        f"- Market: {payload['market']}",
        f"- Minimum sample for screening: {payload['minimum_matches_for_screening']} matches per league",
        "- A zero count means not observed in this collection, not that the bookmaker does not offer the league.",
        "",
    ]
    for league, data in payload["leagues"].items():
        lines += [
            f"## {league}",
            "",
            f"- Sample: {data['sample_matches']} matches ({data['sample_status']})",
            "| Bookmaker | Status | Matches | Coverage | Complete 1X2 rows |",
            "|---|---|---:|---:|---:|",
        ]
        for name, item in data["target_bookmakers"].items():
            lines.append(
                f"| {name} | {item['status']} | {item['matches_observed']} | "
                f"{item['match_coverage_pct']:.1f}% | {item['complete_1x2_rows']} |"
            )
        if data["ranking_is_recommendation"]:
            lines += ["", "Observed ranking (screening only):"]
            for item in data["observed_target_ranking"]:
                lines.append(
                    f"{item['rank']}. {item['bookmaker']} — {item['matches_observed']} matches, "
                    f"{item['complete_1x2_rows']} complete rows"
                )
        else:
            lines += ["", "No bookmaker recommendation: sample is below the screening threshold or no target bookmaker was observed."]
        lines.append("")
    return "\n".join(lines)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("input_json")
    parser.add_argument("--min-matches", type=int, default=5)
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
