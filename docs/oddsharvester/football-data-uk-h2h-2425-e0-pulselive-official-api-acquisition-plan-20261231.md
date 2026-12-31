# 2425-E0 official result-source acquisition plan (2026-12-31)

## Decision

A promising official data path has now been identified: the Premier League website's PulseLive-backed football API. The public Premier League match pages expose official match scores, matchweek, match date and match reports. A public technical reference describes the same PulseLive API host and the season fixtures endpoint used by the Premier League site.

**This is an acquisition plan, not yet a verified 380-row official data extract.** No API response bytes have been acquired or hashed in this review. Do not treat the third-party API description as proof that a complete, correct 2024/25 result set has been retrieved.

## Official evidence and API candidate

1. Premier League official match pages expose final scores and match information. Example:
   - https://www.premierleague.com/en/match/2444472/everton-brighton-and-hove-albion
   - The page identifies the match as Season 2024/2025, Matchweek 1, and displays Everton 0-3 Brighton.

2. The Premier League official 2024/25 fixture-release page enumerates all 380 original fixtures but explicitly says fixtures are subject to change:
   - https://www.premierleague.com/en/news/4040106
   - It remains an original-schedule source, not a final-results register.

3. The PulseLive API candidate, documented by a community-maintained scraper that says it queries the API powering premierleague.com:
   - API host: https://footballapi.pulselive.com
   - Competition ID candidate: `1`
   - 2024/25 season ID candidate: `719`
   - Fixture-list endpoint candidate: `/football/fixtures?comps=1&compSeasons=719&page=0&pageSize=40&sort=asc`
   - The scraper describes paging the fixture list and fetching individual fixture details. Its season ID and endpoint parameters are **unverified until checked against the official API response**.
   - Technical reference: https://apify.com/jungle_synthesizer/premier-league-pulselive-fixtures-results-scraper

4. A separate technical reference for the PulseLive API documents the fixture list and season gameweek endpoints:
   - https://premier-league.docs.cyberjake.xyz/_/downloads/en/stable/pdf/#page=40
   - This is secondary API documentation, not an official Premier League contract.

## Required acquisition protocol

1. Discover the 2024/25 season identifier from the API's competition-season endpoint; do not hard-code `719` without confirming the response.
2. Request the complete fixture list using the official API host and the required Premier League origin header. Record the exact request URL, headers (excluding secrets), retrieval timestamp in UTC, HTTP status, response headers, and raw response bytes.
3. Follow pagination until the API explicitly indicates there are no further pages. Do not assume a page size of 40 yields the full season.
4. Verify every returned fixture belongs to Premier League competition 1 and the confirmed 2024/25 season. Preserve fixture ID, status, actual kickoff date, home/away team IDs and names, and full-time score.
5. Fetch individual fixture details only where the list response omits fields required for reconciliation. Retain the raw bytes for each page/detail response and calculate SHA-256 before parsing.
6. Confirm the completed-fixture count is exactly 380, all 20 clubs appear in 19 home and 19 away fixtures, no fixture IDs or normalized date/home/away keys duplicate, and every completed match has both full-time scores.
7. Reconcile both directions against the immutable 2425-E0 artifact:
   - official API fixture missing from E0;
   - E0 row missing from official API;
   - actual played date mismatch;
   - home/away identity mismatch;
   - full-time score mismatch;
   - duplicate or exceptional fixture status.
8. Resolve all differences against official individual match pages and preserve the evidence. A result list alone must not silently override a contradictory official match page.
9. Keep source team-name aliases provisional. Do not populate the production identity registry from this diagnostic.

## Current state

| Item | State |
|---|---|
| Official individual match result page | Located; sample confirmed |
| Official original 380-fixture calendar | Located; subject to change |
| PulseLive official API host | Identified as candidate backend |
| 2024/25 season ID 719 | Secondary-source candidate; not yet verified |
| Complete paginated API response | Not acquired |
| Raw API response archive and SHA-256 | Not created |
| Exact 380-row bidirectional reconciliation | Not performed |
| Production identity mapping approval | Not approved |

## Safety boundary

This review changes documentation only. It does not modify the retained E0 CSV, source archive, manifest, production inventory, identity mappings, signer scopes, importer configuration, or production data. Do not synthesize or patch source rows. Production import, live collection, archive writes, and production writes remain disabled/fail-closed. PR #93 remains Draft and unmerged.
