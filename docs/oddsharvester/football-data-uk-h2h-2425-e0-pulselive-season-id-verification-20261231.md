# 2425-E0 PulseLive season-ID verification and fixture endpoint access result (2026-12-31)

## Verified result

The Premier League PulseLive competition-season endpoint was fetched directly and returned JSON:

Request:
`https://footballapi.pulselive.com/football/competitions/1/compseasons?page=0&pageSize=100`

Observed response metadata:
- page = 0
- numPages = 1
- pageSize = 100
- numEntries = 35

The response explicitly contains:
- label = `2024/25`
- id = `719`

It also contains adjacent seasons (2023/24 = 578; 2025/26 = 777), providing a useful cross-check that the season list is not a single hard-coded result.

Therefore:
- Premier League competition ID `1` is confirmed by the endpoint path.
- 2024/25 season ID `719` is confirmed by the returned official-site API JSON, not merely by a third-party scraper.

## Fixture-list endpoint attempt

Candidate request:
`https://footballapi.pulselive.com/football/fixtures?comps=1&compSeasons=719&page=0&pageSize=40&sort=asc`

A direct fetch attempt through the available read-only web retrieval interface did not return a fixture JSON payload. The API is documented as requiring Premier League request headers, including:
- `Origin: https://www.premierleague.com`
- `account: premierleague`

The current retrieval interface cannot set these request headers. This failure is a tooling/access limitation, **not evidence that the official endpoint is unavailable or empty**.

## Evidence state

| Evidence | Result |
|---|---|
| Official-site PulseLive competition-season JSON | Acquired |
| Competition ID 1 | Confirmed by request path |
| 2024/25 season ID 719 | Confirmed in response body |
| Fixture endpoint response | Not acquired |
| Complete pagination | Not tested |
| 380 completed fixtures | Not verified |
| Raw fixture response archive and SHA-256 | Not created |
| Bidirectional comparison against E0 | Not performed |

## Next required operation

Use an HTTP client capable of setting the documented request headers to fetch the fixture list from the PulseLive host. Preserve raw response bytes and SHA-256 before parsing. Confirm pagination metadata and all 380 completed fixtures, then perform bidirectional matching against the immutable E0 artifact. Fetch individual official match pages for any mismatches or ambiguous statuses.

Do not treat the season-list response as fixture evidence. Do not infer completeness from the known 2024/25 season ID. Do not synthesize or edit E0 rows.

## Safety boundary

Documentation only. No source archive bytes, manifest, production inventory, source identity mappings, trusted signer scopes, importer configuration, or production data were changed. Production remains fail-closed; PR #93 remains Draft and unmerged.
