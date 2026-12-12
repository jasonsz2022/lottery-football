#!/usr/bin/env python3
"""Prepare identical match URLs and compare OddsHarvester bookmaker coverage by regional mirror."""
from __future__ import annotations

import argparse
import json
import re
from collections import defaultdict
from pathlib import Path
from urllib.parse import urlsplit, urlunsplit

TARGETS = {
    "Betclic": {"betclic", "betclicfr"},
    "Bets.io": {"betsio"},
    "bwin": {"bwin", "bwinfr"},
    "Roobet": {"roobet"},
    "Stake": {"stake", "stakecom"},
    "Unibet": {"unibet", "unibetfr"},
    "Winamax": {"winamax"},
}
REGIONAL_HOST = "www.centroquote.it"


def norm(value: object) -> str:
    return re.sub(r"[^a-z0-9]", "", str(value or "").lower())


def bookmaker_name(row: dict) -> str:
    return str(row.get("bookmaker_name") or row.get("name") or "").strip()


def match_key(match: dict) -> str:
    link = str(match.get("match_link") or match.get("match_url") or "").strip()
    if link:
        parsed = urlsplit(link)
        return (parsed.path.rstrip("/") + "#" + parsed.fragment).lower()
    parts = [
        match.get("league_name") or match.get("league") or "",
        match.get("home_team") or "",
        match.get("away_team") or "",
        match.get("match_date") or match.get("kickoff") or match.get("kickoff_utc") or "",
    ]
    return "|".join(norm(part) for part in parts)


def load_array(path: Path | str) -> list:
    path = Path(path)
    if not path.is_file():
        return []
    payload = json.loads(path.read_text(encoding="utf-8-sig"))
    if not isinstance(payload, list):
        raise ValueError(f"{path} must contain a JSON array")
    return payload


def prepare(args: argparse.Namespace) -> None:
    rows = load_array(args.links)
    urls = []
    seen = set()
    for row in rows:
        if not isinstance(row, dict):
            continue
        link = str(row.get("match_link") or row.get("match_url") or "").strip()
        if not link:
            continue
        parsed = urlsplit(link)
        if parsed.scheme not in {"http", "https"} or not parsed.netloc:
            continue
        key = (parsed.path.rstrip("/") + "#" + parsed.fragment).lower()
        if key in seen:
            continue
        seen.add(key)
        urls.append(link)
        if len(urls) >= args.max_matches:
            break
    if not urls:
        raise SystemExit("The default-region links-only listing returned no usable match URLs.")

    default_path = Path(args.default_links)
    regional_path = Path(args.regional_links)
    default_path.parent.mkdir(parents=True, exist_ok=True)
    regional_path.parent.mkdir(parents=True, exist_ok=True)
    default_path.write_text("\n".join(urls) + "\n", encoding="utf-8")
    # Keep canonical OddsPortal URLs in both files. The pinned CLI validates
    # --match-links-file against www.oddsportal.com, then --base-url rebases
    # the host to the regional mirror inside OddsHarvester.
    regional_path.write_text("\n".join(urls) + "\n", encoding="utf-8")
    print(json.dumps({
        "status": "PASS",
        "selected_matches": len(urls),
        "default_match_links": str(default_path),
        "regional_match_links": str(regional_path),
        "regional_host": REGIONAL_HOST,
    }, ensure_ascii=False, indent=2))


def summarize(path: Path, include_match_keys: set[str] | None = None) -> dict:
    matches = load_array(path)
    bookies = defaultdict(lambda: {"rows": 0, "complete_1x2_rows": 0, "matches": set()})
    valid_match_keys = set()
    included_matches = 0
    for match in matches:
        if not isinstance(match, dict):
            continue
        key = match_key(match)
        if include_match_keys is not None and key not in include_match_keys:
            continue
        included_matches += 1
        if key:
            valid_match_keys.add(key)
        market = match.get("1x2_market")
        if not isinstance(market, list):
            market = match.get("markets", [])
        if not isinstance(market, list):
            continue
        for row in market:
            if not isinstance(row, dict):
                continue
            name = bookmaker_name(row)
            if not name:
                continue
            item = bookies[name]
            item["rows"] += 1
            if key:
                item["matches"].add(key)
            try:
                prices = [float(row.get(k)) for k in ("1", "X", "2")]
                if all(price > 1.0 for price in prices):
                    item["complete_1x2_rows"] += 1
            except (TypeError, ValueError):
                pass
    serialized = []
    for name, item in bookies.items():
        serialized.append({
            "bookmaker": name,
            "match_count": len(item["matches"]),
            "rows": item["rows"],
            "complete_1x2_rows": item["complete_1x2_rows"],
        })
    serialized.sort(key=lambda x: (-x["match_count"], -x["complete_1x2_rows"], x["bookmaker"].lower()))
    target_results = {}
    for target, aliases in TARGETS.items():
        found = [b for b in serialized if norm(b["bookmaker"]) in aliases]
        target_results[target] = {
            "matched_names": [b["bookmaker"] for b in found],
            "match_count": max((b["match_count"] for b in found), default=0),
            "complete_1x2_rows": sum(b["complete_1x2_rows"] for b in found),
            "rows": sum(b["rows"] for b in found),
        }
    return {
        "matches_returned": len(matches),
        "matches_in_comparison": included_matches,
        "matches_with_identity": len(valid_match_keys),
        "bookmaker_rows": sum(b["rows"] for b in serialized),
        "complete_1x2_rows": sum(b["complete_1x2_rows"] for b in serialized),
        "bookmakers": serialized,
        "target_seven": target_results,
        "match_keys": sorted(valid_match_keys),
    }


def report(args: argparse.Namespace) -> None:
    default_raw = summarize(Path(args.default_json))
    regional_raw = summarize(Path(args.regional_json))
    common = sorted(set(default_raw["match_keys"]) & set(regional_raw["match_keys"]))
    common_set = set(common)
    # Compare bookmaker rows only on fixtures that succeeded on BOTH hosts.
    default = summarize(Path(args.default_json), common_set)
    regional = summarize(Path(args.regional_json), common_set)
    comparison_status = "COMPARABLE" if common else "INCONCLUSIVE_NO_COMMON_FIXTURES"
    all_names = sorted(
        {b["bookmaker"] for b in default["bookmakers"]}
        | {b["bookmaker"] for b in regional["bookmakers"]},
        key=str.lower,
    )
    dmap = {b["bookmaker"]: b for b in default["bookmakers"]}
    rmap = {b["bookmaker"]: b for b in regional["bookmakers"]}
    lines = [
        "# OddsHarvester regional bookmaker coverage comparison",
        "",
        f"- Fixture date: {args.date}",
        f"- Identical match URLs selected: {args.selected_matches}",
        f"- Same fixtures present in both result sets: {len(common)}",
        f"- Comparison status: {comparison_status}",
        "- All bookmaker coverage counts below are restricted to common fixtures only.",
        "- Default: www.oddsportal.com (en-US / Europe-London)",
        "- Regional: www.centroquote.it (it-IT / Europe-Rome)",
        "- Market: pre-match 1X2 only; bookmaker filter: all",
        "- Historical odds: not requested",
        "",
        "> Scope limitation: GitHub-hosted runners use their own public network egress. No France/Italy residential proxy is configured. This experiment compares the documented regional mirror plus locale/timezone settings; it does not isolate IP-geolocation effects or claim to simulate a French IP.",
        "",
        "## Overall",
        "",
        "| Metric | Default | Regional mirror |",
        "|---|---:|---:|",
        f"| Matches returned (raw) | {default_raw['matches_returned']} | {regional_raw['matches_returned']} |",
        f"| Matches in common-fixture comparison | {default['matches_in_comparison']} | {regional['matches_in_comparison']} |",
        f"| Matches with identity in comparison | {default['matches_with_identity']} | {regional['matches_with_identity']} |",
        f"| Bookmaker rows | {default['bookmaker_rows']} | {regional['bookmaker_rows']} |",
        f"| Complete valid 1X2 rows | {default['complete_1x2_rows']} | {regional['complete_1x2_rows']} |",
        f"| Unique bookmakers | {len(default['bookmakers'])} | {len(regional['bookmakers'])} |",
        "",
        "## Target seven",
        "",
        "| Target bookmaker | Default matches / rows | Regional matches / rows |",
        "|---|---:|---:|",
    ]
    for target in TARGETS:
        d = default["target_seven"][target]
        r = regional["target_seven"][target]
        lines.append(f"| {target} | {d['match_count']} / {d['rows']} | {r['match_count']} / {r['rows']} |")
    lines += [
        "",
        "## All observed bookmakers",
        "",
        "| Bookmaker | Default matches / complete rows | Regional matches / complete rows |",
        "|---|---:|---:|",
    ]
    for name in all_names:
        d = dmap.get(name, {})
        r = rmap.get(name, {})
        lines.append(
            f"| {name} | {d.get('match_count', 0)} / {d.get('complete_1x2_rows', 0)} "
            f"| {r.get('match_count', 0)} / {r.get('complete_1x2_rows', 0)} |"
        )
    lines += [
        "",
        "## Interpretation",
        "",
        "- Counts are descriptive for this small fixture sample, not season-level bookmaker rankings.",
        "- A complete 1X2 row requires valid decimal prices for 1, X and 2, each greater than 1.00.",
        "- If common-fixture count is zero, no regional coverage conclusion is possible; all comparison counts are intentionally zeroed.",
        "- No bookmaker is treated as absent from a market beyond this sample.",
        "- If the two runs return different fixtures, compare only the common-fixture count before attributing coverage differences to the mirror.",
        "",
    ]
    markdown = "\n".join(lines)
    Path(args.output_md).write_text(markdown, encoding="utf-8")
    payload = {
        "date": args.date,
        "selected_matches": args.selected_matches,
        "comparison_status": comparison_status,
        "common_matches": len(common),
        "default_raw_matches": default_raw["matches_returned"],
        "regional_raw_matches": regional_raw["matches_returned"],
        "default": {k: v for k, v in default.items() if k != "match_keys"},
        "regional": {k: v for k, v in regional.items() if k != "match_keys"},
    }
    Path(args.output_json).write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8")
    print(markdown)
    summary_path = Path(args.github_summary) if args.github_summary else None
    if summary_path:
        with summary_path.open("a", encoding="utf-8") as handle:
            handle.write(markdown + "\n")
    if not default["matches_returned"] or not regional["matches_returned"]:
        raise SystemExit("One or both regional scrape outputs contain no matches; report was written for diagnosis.")


def main() -> None:
    parser = argparse.ArgumentParser()
    sub = parser.add_subparsers(dest="command", required=True)
    p = sub.add_parser("prepare")
    p.add_argument("--links", required=True)
    p.add_argument("--default-links", required=True)
    p.add_argument("--regional-links", required=True)
    p.add_argument("--max-matches", type=int, default=5)
    p.set_defaults(func=prepare)
    r = sub.add_parser("report")
    r.add_argument("--default-json", required=True)
    r.add_argument("--regional-json", required=True)
    r.add_argument("--date", required=True)
    r.add_argument("--selected-matches", type=int, required=True)
    r.add_argument("--output-md", required=True)
    r.add_argument("--output-json", required=True)
    r.add_argument("--github-summary")
    r.set_defaults(func=report)
    args = parser.parse_args()
    args.func(args)


if __name__ == "__main__":
    main()
