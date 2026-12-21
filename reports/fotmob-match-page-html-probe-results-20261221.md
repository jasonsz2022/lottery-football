# FotMob match-page HTML probe results

Audit date: 2026-12-21  
Workflow run: https://github.com/jasonsz2022/lottery-football/actions/runs/50755504912  
Workflow: `Read-only FotMob match-page HTML probe` (`workflow_id=462188722`)  
Base commit: `2b605c9ebfd15c5ab26b67026eb958e5447bb37f`  
Artifact: https://github.com/jasonsz2022/lottery-football/actions/runs/50755504912/artifacts/17418306897  
Artifact file: `fotmob-match-page-probe.json`  
Artifact SHA-256: `aff41a01da8e5c8f09a45fa0380962dfd400a5da09ce4b5fe2a509987cf4344a`

## Executive summary

The manually dispatched workflow completed successfully. It made exactly five sequential public FotMob match-page HTML GET requests, one per fixed candidate, with a 3,000 ms pause. It made no `/api/*` requests, used no retries, and retained identity fields only.

The returned page identities provide:
- Two rows where the exact candidate match ID and candidate league ID both match the page identity.
- Two rows where the exact match ID is returned but the page league ID (`0`) differs from the candidate league ID (`172`).
- One row with HTTP 404 and no returned identity.

**These are provider-page observations, not permission to rewrite the source manifest.** In particular, the identity gate used by the probe checks match ID and league ID; it does not validate every original team/date/score field. The 2019 Umeå row passes that narrow ID+league gate while still having a material away-team conflict.

## Per-candidate observations

| Match ID | Original manifest fields (preserved) | FotMob page response | Probe classification | Review note |
|---|---|---|---|---|
| `1861033` | 2014-11-07; Örgryte–Assyriska FF; 1-1; candidate leagueId `172` | HTTP 200; matchId `1861033`; leagueId `0`; league name “Superettan Qualification”; Örgryte–Assyriska FF; UTC `2014-11-06T18:00:00.000Z` | `EXACT_ID_CONTRADICTS_CANDIDATE_LEAGUE_ID_REVIEW` | Exact match ID, but returned leagueId does not equal candidate `172`. |
| `1861034` | 2014-11-07; Hammarby TFF–Östers IF; 3-0; candidate leagueId `172` | HTTP 200; matchId `1861034`; leagueId `0`; league name “Superettan Qualification”; IK Frej Täby–Östers IF; UTC `2014-11-06T18:00:00.000Z` | `EXACT_ID_CONTRADICTS_CANDIDATE_LEAGUE_ID_REVIEW` | Candidate leagueId mismatch and home-team conflict. Do not replace Hammarby TFF with IK Frej automatically. |
| `1870064` | 2014-12-03; Gwangju FC–Gyeongnam FC; 3-1; candidate leagueId `9422` | HTTP 404; no returned identity | `HTTP_UNAVAILABLE_UNKNOWN` | HTTP 404 is not evidence that the historical fixture did not exist and does not validate or invalidate candidate leagueId `9422`. |
| `3214142` | 2019-11-08; Landskrona BoIS–Östers IF; 1-1; candidate leagueId `172` | HTTP 200; matchId `3214142`; leagueId `172`; league name “Superettan Qualification”; Landskrona BoIS–Östers IF; UTC `2019-11-07T18:05:00.000Z` | `EXACT_ID_AND_CANDIDATE_LEAGUE_ID_CONFIRMED` | Exact match ID and candidate leagueId match; returned teams also match. UTC date is one calendar day earlier than the manifest date. |
| `3214144` | 2019-11-08; Umeå–Hammarby TFF; 1-1; candidate leagueId `172` | HTTP 200; matchId `3214144`; leagueId `172`; league name “Superettan Qualification”; Umeå–IK Frej Täby; UTC `2019-11-07T18:00:00.000Z` | `EXACT_ID_AND_CANDIDATE_LEAGUE_ID_CONFIRMED` | Exact match ID and candidate leagueId match, but the returned away team conflicts with original Hammarby TFF. This is not a full-row confirmation. Do not replace the team automatically. |

## Interpretation and disposition

1. `3214142` is the only row in this run whose returned match ID, candidate league ID, and displayed teams all agree with the original candidate fields. The returned UTC timestamp is 7 November, while the manifest date is 8 November; this report records the discrepancy without inferring its cause.
2. `3214144` passes the probe's narrow exact-match-ID plus candidate-league-ID check, but the returned away team is IK Frej Täby rather than Hammarby TFF. Preserve the conflict as a review item; do not treat the row as fully reconciled.
3. `1861033` and `1861034` have exact match IDs, but the page returns leagueId `0`, not candidate `172`. The displayed league name is retained as page text only; it is not converted into a numeric league ID or used to infer one.
4. `1870064` remains unresolved because the page request returned HTTP 404 with no identity payload. The independent external fixture evidence documented in the prior reconciliation report remains separate from this provider-page result.

The probe's `EXACT_ID_AND_CANDIDATE_LEAGUE_ID_CONFIRMED` label is deliberately interpreted narrowly: it establishes only that those two returned identifiers match the two candidate identifiers. It does not establish that every manifest field is correct.

## Relationship to prior reconciliation

This report supplements, and does not replace, [Historical fixture evidence reconciliation](historical-fixture-evidence-reconciliation-20261221.md). The prior report documents independent football-association, competition, club, and media evidence. Those sources and the FotMob page observations are separate evidence layers; neither is silently substituted for the other.

## Required handling

- Preserve all five original manifest rows exactly as supplied.
- Keep unresolved or conflicting fields visible; do not auto-correct dates, teams, scores, match IDs, or league IDs.
- Do not treat HTTP 404, HTTP errors, missing page data, or search zero-results as proof that a fixture does not exist.
- Do not infer numeric FotMob league IDs from league names, external competition facts, or team names.
- Do not change formal CSV, manifest, database, cache, model, or deployed service.
- Any future correction requires independent traceable evidence and separate authorization.

## Reproducibility and safety

The artifact records:
- `generated_at`: `2026-12-21T07:57:05.779Z`
- `requests_made`: 5
- `pause_ms`: 3000
- `timeout_ms`: 15000
- `max_html_bytes`: 5242880
- `retries`: 0
- `api_requests`: 0

Only identity fields parsed from the public page's pre-rendered data were retained. Full HTML was not saved. No credentials, browser automation, proxy, retry, or cache-busting were used. This PR adds this report only; it does not change production data, source code, runtime configuration, databases, caches, models, or services.
