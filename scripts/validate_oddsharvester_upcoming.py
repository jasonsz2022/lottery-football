#!/usr/bin/env python3
"""Validate real OddsHarvester upcoming 1X2 output without rewriting source data."""
import json
from pathlib import Path
import sys

path = Path(sys.argv[1])
if not path.is_file():
    raise SystemExit(f"missing OddsHarvester output: {path}")
payload = json.loads(path.read_text(encoding="utf-8-sig"))
if not isinstance(payload, list) or not payload:
    raise SystemExit("OddsHarvester returned no upcoming candidate matches")

valid_matches = 0
bookmaker_rows = 0
complete_1x2 = 0
for match in payload:
    if not isinstance(match, dict):
        continue
    if not match.get("home_team") or not match.get("away_team"):
        continue
    valid_matches += 1
    market = match.get("1x2_market")
    if not isinstance(market, list):
        market = match.get("markets", [])
    if not isinstance(market, list):
        continue
    for bookmaker in market:
        if not isinstance(bookmaker, dict):
            continue
        bookmaker_rows += 1
        prices = [bookmaker.get(key) for key in ("1", "X", "2")]
        try:
            if all(value not in (None, "", "-") and float(value) > 1.0 for value in prices):
                complete_1x2 += 1
        except (TypeError, ValueError):
            pass

if valid_matches == 0:
    raise SystemExit("no candidate match has both home_team and away_team")
if bookmaker_rows == 0 or complete_1x2 == 0:
    raise SystemExit("candidate matches found, but no bookmaker has a complete valid 1X2 quote")

print(json.dumps({
    "status": "PASS",
    "candidate_matches": len(payload),
    "matches_with_identity": valid_matches,
    "bookmaker_rows": bookmaker_rows,
    "bookmakers_with_complete_1x2": complete_1x2,
    "raw_output": str(path),
}, ensure_ascii=False, indent=2))
