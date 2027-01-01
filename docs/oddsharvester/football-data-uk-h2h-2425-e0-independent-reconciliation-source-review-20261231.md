# 2425-E0 independent reconciliation source review (2026-12-31)

## Decision

**An official fixture calendar is available, but an official complete final-results register has not yet been established.** The Premier League published all 380 scheduled fixtures for 2024/25. That official schedule is a strong source for expected fixture identities and original calendar structure, but the announcement is not itself a final played-date/result register: fixtures were explicitly subject to change and the page is framed as the release of dates.

Accordingly, the retained Football-Data UK E0 artifact cannot yet be certified complete or correct from this evidence alone. This review is a source-availability assessment, not a fixture-by-fixture reconciliation.

## Pinned artifact under review

- Record ID: `2425-E0`
- Source URL: https://www.football-data.co.uk/mmz4281/2425/E0.csv
- Retained artifact SHA-256: `d0c8ce4a96d886cf60cf101f570f4a3893844226f91c7bd769eb568c49edbfa4`
- Retained raw rows: 380 (per existing row-scope diagnostic)
- Existing diagnostic: `football-data-uk-h2h-2425-e0-row-scope-diagnostic-20261231.md`

## Official Premier League evidence located

1. The Premier League's official article, published 28 June 2024, is titled "All 380 fixtures for 2024/25 Premier League season". It enumerates all scheduled matchweeks and fixtures, and explicitly notes that fixtures are subject to change:
   https://www.premierleague.com/en/news/4040106

This is suitable as official evidence for the originally announced 380-fixture schedule, subject to later changes. It is not a final played-date and full-time-score register. To reconcile final results, the original schedule must be supplemented with official postponement/rescheduling records and authoritative match result records (for example, official match pages or an official results export).

2. The article also points users to the Premier League digital calendar. A calendar export may preserve schedule metadata, but it must not be assumed to contain final scores or prove every match was played.

## Secondary results sources located — non-authoritative

The following sources expose broad full-season results and can help generate candidate comparisons, but they are not official Premier League records:

- Look4Stats reports 380 finished matches from 16 August 2024 to 25 May 2025:
  https://look4stats.com/en/competition/premier-league/premier-league/fixtures/2024
- TNT Sports publishes a 2024/25 Premier League calendar/results page organized by matchday:
  https://www.tntsports.co.uk/football/premier-league/2024-2025/calendar-results.shtml
- FixtureDownload exposes a 380-match fixture/results preview and downloadable formats:
  https://fixturedownload.com/results/epl-2024
- FBref exposes a season scores-and-fixtures table:
  https://fbref.com/en/comps/9/2024-2025/schedule/

These sources are suitable only for non-authoritative anomaly discovery unless their provenance and authority are independently established. They must not be represented as Premier League official evidence.

## Current comparison status

| Check | Status | Meaning |
|---|---|---|
| Official original 380-fixture schedule | Located | Expected schedule source; subject to later changes |
| Official final played-date register | Not established | Postponements/rescheduling not fully reconciled |
| Official 380-match final-score register | Not established | No exact official result-set comparison yet |
| Secondary full-season results | Located | Candidate anomaly detection only |
| Exact bidirectional E0 fixture/result set comparison | NOT PERFORMED | No completeness claim |
| Canonical club identity approval | NOT APPROVED | Identity mapping registry remains unchanged |

## Required next evidence and comparison

Acquire official Premier League match/result records for all 380 league fixtures, including rescheduled dates and any exceptional dispositions. Preserve each official source's URL, retrieval timestamp, raw response bytes, and SHA-256. Then compare both directions against the retained E0 CSV:

- official fixture absent from E0;
- E0 row absent from official fixture/result set;
- original scheduled date versus actual played date;
- home/away identity mismatch;
- full-time score mismatch;
- duplicate fixture identity;
- postponed, abandoned, awarded, or otherwise exceptional match requiring explicit treatment.

Do not modify the retained CSV or synthesize missing rows. A corrected upstream snapshot must be acquired as a new immutable artifact and separately registered.

## Safety boundary

Documentation-only review. No source archive bytes, manifest, production inventory, source identity mappings, trusted signer scopes, importer configuration, or production data were changed. Production import, live collection, archive writes, and production writes remain disabled/fail-closed. PR #93 remains open and Draft pending independent evidence and signature gates.
