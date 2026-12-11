#!/usr/bin/env python3
"""Run a bounded live OddsHarvester history sample and preserve per-match outcomes.

Only the 20 pinned Premier League match URLs below are visited. Collection is
sequential, with no credentials, proxy, or retry loop. Missing bookmaker history
is reported as a source-level skip, not fabricated or treated as a test failure.
"""
from __future__ import annotations

from collections import Counter
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import subprocess
import sys
import time

ODDSHARVESTER = Path("vendor/oddsharvester")
PINNED_UPSTREAM = "9ce345646026a0c1f0fd2d71f4b2396c4b107aca"
SAMPLES = [
    ("hnqjYTeK", "2025-05-25", "https://www.oddsportal.com/football/h2h/arsenal-hA1Zm19f/southampton-WdKOwxDM/#hnqjYTeK"),
    ("Cj63AQ3D", "2025-05-25", "https://www.oddsportal.com/football/h2h/chelsea-4fGZN2oK/nottingham-UsushcZr/#Cj63AQ3D"),
    ("Wh8WLa6c", "2025-05-20", "https://www.oddsportal.com/football/h2h/bournemouth-OtpNdwrc/manchester-city-Wtn9Stg0/#Wh8WLa6c"),
    ("b7OC1VKr", "2025-05-18", "https://www.oddsportal.com/football/h2h/nottingham-UsushcZr/west-ham-Cxq57r8g/#b7OC1VKr"),
    ("8xG7dqwn", "2025-05-11", "https://www.oddsportal.com/football/h2h/crystal-palace-AovF1Mia/tottenham-UDg08Ohm/#8xG7dqwn"),
    ("Y9pOP28O", "2025-05-10", "https://www.oddsportal.com/football/h2h/brentford-xYe7DwID/ipswich-thqhB2MB/#Y9pOP28O"),
    ("tQUgk7EL", "2025-05-04", "https://www.oddsportal.com/football/h2h/chelsea-4fGZN2oK/liverpool-lId4TMwf/#tQUgk7EL"),
    ("YN9YsP6e", "2025-05-03", "https://www.oddsportal.com/football/h2h/everton-KluSTr9s/ipswich-thqhB2MB/#YN9YsP6e"),
    ("tWk3BiWG", "2025-04-27", "https://www.oddsportal.com/football/h2h/bournemouth-OtpNdwrc/manchester-united-ppjDR086/#tWk3BiWG"),
    ("vRHTRCGc", "2025-04-26", "https://www.oddsportal.com/football/h2h/chelsea-4fGZN2oK/everton-KluSTr9s/#vRHTRCGc"),
    ("pnoKB0Qa", "2025-04-20", "https://www.oddsportal.com/football/h2h/arsenal-hA1Zm19f/ipswich-thqhB2MB/#pnoKB0Qa"),
    ("6ubhc1B6", "2025-04-19", "https://www.oddsportal.com/football/h2h/brentford-xYe7DwID/brighton-2XrRecc3/#6ubhc1B6"),
    ("Wb1NgS4E", "2025-04-13", "https://www.oddsportal.com/football/h2h/chelsea-4fGZN2oK/ipswich-thqhB2MB/#Wb1NgS4E"),
    ("viaxWOC7", "2025-04-12", "https://www.oddsportal.com/football/h2h/brighton-2XrRecc3/leicester-KrrdAMyI/#viaxWOC7"),
    ("bDsnPGaN", "2025-04-06", "https://www.oddsportal.com/football/h2h/brentford-xYe7DwID/chelsea-4fGZN2oK/#bDsnPGaN"),
    ("IcOIJfNp", "2025-04-05", "https://www.oddsportal.com/football/h2h/brighton-2XrRecc3/crystal-palace-AovF1Mia/#IcOIJfNp"),
    ("zgoMLawP", "2025-04-02", "https://www.oddsportal.com/football/h2h/aston-villa-W00wmLO0/brighton-2XrRecc3/#zgoMLawP"),
    ("vRiDNL8C", "2025-04-01", "https://www.oddsportal.com/football/h2h/arsenal-hA1Zm19f/fulham-69ZiU2Om/#vRiDNL8C"),
    ("27BOGDeS", "2025-03-15", "https://www.oddsportal.com/football/h2h/bournemouth-OtpNdwrc/brentford-xYe7DwID/#27BOGDeS"),
    ("YRJ7Ked3", "2025-03-10", "https://www.oddsportal.com/football/h2h/newcastle-utd-p6ahwuwJ/west-ham-Cxq57r8g/#YRJ7Ked3"),
]


def inspect_output(path: Path) -> dict:
    if not path.is_file():
        return {"matches_in_file": 0, "bookmakers": 0, "bookmakers_with_history": 0,
                "bookmakers_without_history": 0, "history_nodes": 0, "opening_nodes": 0,
                "outcomes_with_history": 0, "parse_error": None}
    try:
        payload = json.loads(path.read_text(encoding="utf-8"))
    except Exception as exc:
        return {"matches_in_file": 0, "bookmakers": 0, "bookmakers_with_history": 0,
                "bookmakers_without_history": 0, "history_nodes": 0, "opening_nodes": 0,
                "outcomes_with_history": 0, "parse_error": str(exc)}
    if not isinstance(payload, list):
        payload = [payload]
    stats = Counter()
    for match in payload:
        if not isinstance(match, dict):
            continue
        markets = match.get("1x2_market")
        if not isinstance(markets, list):
            continue
        for bookmaker in markets:
            if not isinstance(bookmaker, dict):
                continue
            stats["bookmakers"] += 1
            blocks = bookmaker.get("odds_history_data")
            usable = False
            if isinstance(blocks, list):
                for block in blocks:
                    if not isinstance(block, dict):
                        continue
                    opening = block.get("opening_odds")
                    if isinstance(opening, dict) and opening.get("odds") not in (None, ""):
                        stats["opening_nodes"] += 1
                    nodes = block.get("odds_history")
                    if isinstance(nodes, list):
                        stats["history_nodes"] += sum(
                            1 for node in nodes
                            if isinstance(node, dict) and node.get("odds") not in (None, "")
                            and node.get("timestamp")
                        )
                        if nodes:
                            usable = True
                if usable:
                    stats["bookmakers_with_history"] += 1
                    stats["outcomes_with_history"] += sum(
                        1 for block in blocks if isinstance(block, dict)
                        and isinstance(block.get("odds_history"), list) and block["odds_history"]
                    )
                else:
                    stats["bookmakers_without_history"] += 1
            else:
                stats["bookmakers_without_history"] += 1
    return {"matches_in_file": len(payload), **{key: stats[key] for key in (
        "bookmakers", "bookmakers_with_history", "bookmakers_without_history",
        "history_nodes", "opening_nodes", "outcomes_with_history")}, "parse_error": None}


def main() -> int:
    if not (ODDSHARVESTER / "pyproject.toml").is_file():
        raise SystemExit("Pinned OddsHarvester checkout not found")
    output_dir = Path("target/oddsharvester-live-20-sample")
    output_dir.mkdir(parents=True, exist_ok=True)
    results = []
    started = datetime.now(timezone.utc).isoformat()
    for index, (event_id, match_day, url) in enumerate(SAMPLES, 1):
        output_path = (output_dir / f"{event_id}.json").resolve()
        log_path = output_dir / f"{event_id}.log"
        command = [
            "uv", "run", "oddsharvester", "historic",
            "--sport", "football",
            "--match-link", url,
            "--season", "2024-2025",
            "--market", "1x2",
            "--period", "full_time",
            "--odds-history",
            "--timezone", "Europe/London",
            "--locale", "en-GB",
            "--request-delay", "2",
            "--concurrency", "1",
            "--bookies-filter", "all",
            "--headless",
            "--output", str(output_path),
        ]
        print(f"[{index:02d}/20] {event_id} {match_day}", flush=True)
        start = time.monotonic()
        try:
            completed = subprocess.run(
                command, cwd=ODDSHARVESTER, capture_output=True, text=True,
                timeout=600, env={**os.environ, "PYTHONUNBUFFERED": "1"},
                check=False,
            )
            elapsed = round(time.monotonic() - start, 2)
            log_path.write_text(
                "COMMAND: " + json.dumps(command, ensure_ascii=False) + "\n"
                + "EXIT_CODE: " + str(completed.returncode) + "\n"
                + "STDOUT:\n" + completed.stdout[-12000:] + "\nSTDERR:\n"
                + completed.stderr[-20000:], encoding="utf-8"
            )
            metrics = inspect_output(output_path)
            if metrics["parse_error"]:
                status = "OUTPUT_PARSE_ERROR"
            elif metrics["bookmakers_with_history"] > 0:
                status = "COLLECTED_WITH_HISTORY" if completed.returncode == 0 else "PARTIAL_WITH_HISTORY"
            elif completed.returncode == 0:
                status = "NO_HISTORY_SKIP"
            else:
                status = "COLLECTION_ERROR"
            results.append({
                "sample": index, "event_id": event_id, "match_day": match_day,
                "url": url, "exit_code": completed.returncode, "status": status,
                "elapsed_seconds": elapsed, "output_file": str(output_path),
                "log_file": str(log_path), **metrics,
            })
        except subprocess.TimeoutExpired as exc:
            elapsed = round(time.monotonic() - start, 2)
            log_path.write_text(
                "TIMEOUT after 600 seconds\n"
                + str(exc.stdout or "")[-12000:] + "\n" + str(exc.stderr or "")[-20000:],
                encoding="utf-8",
            )
            results.append({
                "sample": index, "event_id": event_id, "match_day": match_day,
                "url": url, "exit_code": None, "status": "TIMEOUT",
                "elapsed_seconds": elapsed, "output_file": str(output_path),
                "log_file": str(log_path), **inspect_output(output_path),
            })
        if index < len(SAMPLES):
            time.sleep(3)
    summary = {
        "schema_version": 1,
        "started_at_utc": started,
        "finished_at_utc": datetime.now(timezone.utc).isoformat(),
        "upstream_repository": "jordantete/OddsHarvester",
        "upstream_commit": PINNED_UPSTREAM,
        "scope": "20 explicitly pinned 2024-2025 Premier League matches; live OddsPortal pages; sequential collection",
        "policy": "Missing bookmaker history is a source-level skip; no synthetic nodes, no retries, no production writes",
        "sample_count": len(SAMPLES),
        "status_counts": dict(Counter(item["status"] for item in results)),
        "totals": {
            key: sum(item.get(key, 0) for item in results)
            for key in ("bookmakers", "bookmakers_with_history", "bookmakers_without_history",
                        "history_nodes", "opening_nodes", "outcomes_with_history")
        },
        "results": results,
    }
    report_path = output_dir / "summary.json"
    report_path.write_text(json.dumps(summary, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({key: summary[key] for key in ("sample_count", "status_counts", "totals")}, ensure_ascii=False, indent=2))
    print(f"Full report: {report_path}")
    return 0 if len(results) == len(SAMPLES) else 1


if __name__ == "__main__":
    sys.exit(main())
