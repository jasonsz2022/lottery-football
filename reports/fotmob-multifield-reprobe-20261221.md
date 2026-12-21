# FotMob multi-field match-page re-probe report — 2026-12-21

## Scope and provenance

This report records the post-PR-49 rerun of the bounded, read-only FotMob public match-page HTML probe.

- Workflow: [Read-only FotMob match-page HTML probe](https://github.com/jasonsz2022/lottery-football/actions/runs/50780853092)
- Run ID: `50780853092` (run number 4)
- Workflow event: `workflow_dispatch`
- Tested commit on `main`: `c25561e7f122ea2486d11be26d51f5c36b679a50`
- Artifact ID: `17427773977`
- Artifact name: `fotmob-match-page-probe`
- Artifact SHA-256: `4b598d43442455150817ccc2905955c4796bda7bcb673d31e22488f8b5bb80fe`
- Generated at: `2026-12-21T10:31:10.063Z`
- Requests: five sequential public HTML GETs, one per fixed candidate
- Pause: 3,000 ms; timeout: 15,000 ms; maximum HTML size: 5 MiB
- API requests: 0; retries: 0

The workflow completed successfully, including script syntax validation, offline unit tests, the five public page requests, and artifact upload.

## Classification counts

| Classification | Count |
|---|---:|
| `EXACT_ID_AND_CANDIDATE_LEAGUE_ID_MATCHED_ROW_FIELDS_REVIEW` | 2 |
| `EXACT_ID_CONTRADICTS_CANDIDATE_LEAGUE_ID_REVIEW` | 2 |
| `HTTP_UNAVAILABLE_UNKNOWN` | 1 |

No candidate reached `FULL_CANDIDATE_FIELDS_MATCHED`.

## Candidate-by-candidate observations

### FOTMOB-1861033

Manifest candidate: 2014-11-07, Örgryte vs Assyriska FF, 1-1, candidate leagueId `172`.

Page response:
- HTTP 200; returned match ID `1861033`
- returned league ID `0`; league name `Superettan Qualification`
- teams: Örgryte vs Assyriska FF
- page UTC timestamp: `2014-11-06T18:00:00.000Z`
- structured score: null

Field checks: Match ID MATCH; league ID MISMATCH_REVIEW; both teams MATCH; UTC date UTC_DATE_DIFFERS_REVIEW; score UNKNOWN.

Overall: `EXACT_ID_CONTRADICTS_CANDIDATE_LEAGUE_ID_REVIEW`. The league name is not treated as proof that league ID 172 applies.

### FOTMOB-1861034

Manifest candidate: 2014-11-07, Hammarby TFF vs Östers IF, 3-0, candidate leagueId `172`.

Page response:
- HTTP 200; returned match ID `1861034`
- returned league ID `0`; league name `Superettan Qualification`
- teams: IK Frej Täby vs Östers IF
- page UTC timestamp: `2014-11-06T18:00:00.000Z`
- structured score: null

Field checks: Match ID MATCH; league ID MISMATCH_REVIEW; home team MISMATCH_REVIEW; away team MATCH; UTC date UTC_DATE_DIFFERS_REVIEW; score UNKNOWN.

Overall: `EXACT_ID_CONTRADICTS_CANDIDATE_LEAGUE_ID_REVIEW`.

### FOTMOB-1870064

Manifest candidate: 2014-12-03, Gwangju FC vs Gyeongnam FC, 3-1, candidate leagueId `9422`.

Page response: HTTP 404, no page identity extracted.

Overall: `HTTP_UNAVAILABLE_UNKNOWN`. HTTP 404 is not evidence that the historical fixture did not occur and does not establish or refute the candidate league attribution.

### FOTMOB-3214142

Manifest candidate: 2019-11-08, Landskrona BoIS vs Östers IF, 1-1, candidate leagueId `172`.

Page response:
- HTTP 200; returned match ID `3214142`
- returned league ID `172`; league name `Superettan Qualification`
- teams: Landskrona BoIS vs Östers IF
- page UTC timestamp: `2019-11-07T18:05:00.000Z`
- structured score: null

Field checks: Match ID MATCH; league ID MATCH; both teams MATCH; UTC date UTC_DATE_DIFFERS_REVIEW; score UNKNOWN.

Identity status: `EXACT_ID_AND_CANDIDATE_LEAGUE_ID_MATCHED`.
Row status: `ROW_FIELDS_CONFLICT_REVIEW`.
Overall: `EXACT_ID_AND_CANDIDATE_LEAGUE_ID_MATCHED_ROW_FIELDS_REVIEW`.

### FOTMOB-3214144

Manifest candidate: 2019-11-08, Umeå vs Hammarby TFF, 1-1, candidate leagueId `172`.

Page response:
- HTTP 200; returned match ID `3214144`
- returned league ID `172`; league name `Superettan Qualification`
- teams: Umeå vs IK Frej Täby
- page UTC timestamp: `2019-11-07T18:00:00.000Z`
- structured score: null

Field checks: Match ID MATCH; league ID MATCH; home team MATCH; away team MISMATCH_REVIEW; UTC date UTC_DATE_DIFFERS_REVIEW; score UNKNOWN.

Identity status: `EXACT_ID_AND_CANDIDATE_LEAGUE_ID_MATCHED`.
Row status: `ROW_FIELDS_CONFLICT_REVIEW`.
Overall: `EXACT_ID_AND_CANDIDATE_LEAGUE_ID_MATCHED_ROW_FIELDS_REVIEW`.

## Comparison with the earlier page probe

The earlier probe (workflow run [50755504912](https://github.com/jasonsz2022/lottery-football/actions/runs/50755504912)) used the pre-multifield classification and reported two exact-ID/candidate-league confirmations, two league-ID contradictions, and one HTTP-unavailable UNKNOWN.

The post-PR-49 rerun separates identity attribution from full-row validation:
- The two 2019 candidates still pass the narrow Match ID + candidate league ID identity check.
- Neither 2019 row passes full-row validation: 3214142 has a UTC calendar-date difference and missing score; 3214144 additionally has an away-team mismatch.
- The two 2014 candidates still contradict candidate league ID 172 because the page returns league ID 0; 1861034 also has a home-team mismatch.
- 1870064 remains UNKNOWN after HTTP 404.

The improved classification therefore does not promote any candidate to a fully verified row. It makes the remaining field-level conflicts and unknowns explicit rather than treating the narrow identity check as whole-row confirmation.

## Interpretation and data-safety limits

- Match ID + league ID is an identity/attribution check, not proof that every manifest field is correct.
- A missing structured score remains UNKNOWN; this probe does not independently verify the manifest score.
- UTC calendar dates are compared literally. A one-day difference is recorded for review; no local-time conversion or automatic date adjustment is inferred.
- Team-name comparisons are conservative exact normalized comparisons, not fuzzy alias matching.
- HTTP errors and missing page data do not imply event absence.
- No league ID is inferred from a league name, team names, score, season, or external competition knowledge.
- All five original manifest candidates remain unchanged.
- No CSV, manifest, database, cache, model, or deployed service was modified.
- This report is documentation only; it does not authorize any data correction.

## Reproduction artifact

The JSON artifact for this run is available from the Actions run above as `fotmob-match-page-probe` (artifact ID `17427773977`). Its SHA-256 is recorded in the provenance section.
