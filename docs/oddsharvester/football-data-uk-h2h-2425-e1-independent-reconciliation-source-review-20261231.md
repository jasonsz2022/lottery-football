# 2425-E1 independent reconciliation source review (2026-12-31)

## Decision

**Official fixture-by-fixture reconciliation remains BLOCKED.** The sources located in this review corroborate the season calendar and the expected 46-round Championship format, but the accessible official EFL pages do not expose a complete, machine-readable 552-match historical fixture/result register suitable for an exact set comparison.

This review does not upgrade the 2425-E1 artifact to authoritative or complete status. It does not approve season boundaries, canonical team identities, inventory values, signer purposes, or production use.

## Pinned artifact under review

- Record ID: `2425-E1`
- Source URL: https://www.football-data.co.uk/mmz4281/2425/E1.csv
- Retained artifact SHA-256: `f34c340446c916374be66bdc2fb25b87ee7f2662712ca009653d03ac705535f9`
- Raw bytes: 286,983
- Retained manifest audit rows: 552
- Existing row-scope diagnostic: `football-data-uk-h2h-2425-e1-row-scope-diagnostic-20261231.md`

## Official EFL evidence located

1. EFL's 24 January 2024 season-schedule announcement states that the 2024/25 regular League campaign would end on 3 May 2025 and that the Championship would have 46 rounds. It establishes the broad season format and end date, not the complete match/result set:
   https://www.efl.com/news/2024/january/24/efl-schedule-confirmed-for-2024-25-season/

2. EFL's 2 May 2025 final-day article states that all Championship matches on the final day would kick off on 3 May and lists the relevant broadcast selections. This is not a complete official 552-row results register:
   https://www.efl.com/news/2025/may/02/how-to-watch-every-efl-game-on-the-final-day-of-the-season/

3. EFL's 3 May 2025 play-off schedule announcement gives the Championship semi-final first and second legs and confirms the Championship play-off final date. It helps distinguish post-season play-offs from regular-league fixtures, but is not a full regular-season result archive:
   https://www.efl.com/news/2025/may/03/sky-bet-efl-play-offs--schedule-confirmed-/

4. EFL's official Championship play-off finals page records the 2024/25 final as Sheffield United 1-2 Sunderland:
   https://www.efl.com/competitions/sky-bet-play-offs/about-the-play-offs/championship-play-off-finals/

The official EFL Match Hub and competition pages discovered during this review did not provide an accessible static historical 2024/25 match list in the material examined. The EFL's current pages are not treated as a substitute for a retained historical official register.

## Secondary sources located — non-authoritative

- Extratime's 2024/25 Championship results page separately labels 552 regular-season results and lists the promotion play-offs in separate sections:
  https://www.extratime.com/results/2129/2302/202425-efl-championship/
- FixtureDownload provides a 2024/25 Championship fixture/results export preview:
  https://fixturedownload.com/results/championship-2024
- Look4Stats reports 557 finished matches across the season, which includes the five Championship promotion play-off matches in addition to the 552 regular-season matches:
  https://look4stats.com/en/competition/championship/championship/fixtures/2024

These secondary sources may be used to identify candidate row-level discrepancies for manual investigation. They must not be described as official EFL evidence, publisher-authenticated data, or independent proof of source completeness. Any machine comparison against them must preserve source provenance, retrieval timestamp, raw bytes and digest, and must be labelled secondary/non-authoritative.

## Current comparison status

| Check | Status | Meaning |
|---|---|---|
| EFL 46-round format | Corroborated by official EFL schedule announcement | Format-level evidence only |
| Regular-season end date 2025-05-03 | Corroborated by official EFL schedule announcement | Calendar boundary evidence only |
| Post-season play-off dates | Partially corroborated by official EFL schedule announcement | Not a regular-season fixture register |
| Official 552-row historical result register | Not located in accessible official material | Exact official set comparison cannot yet be performed |
| Secondary 552-row result list | Located | Candidate anomaly detection only |
| Exact 552-row set equality against official EFL data | NOT PERFORMED | No completeness claim |
| Team/competition canonical identity approval | NOT APPROVED | Mapping registry remains unchanged |

## Required next evidence

Before a completeness claim can be made, obtain and retain an official EFL/competition-authorized historical fixture and result export (or an independently authenticated official data feed) that covers every regular-season match. Preserve the original bytes, URL or delivery provenance, retrieval/capture timestamp, and SHA-256. Then compare normalized match identities and scores in both directions:

- official expected fixture absent from Football-Data UK;
- Football-Data UK row absent from official register;
- date or home/away identity mismatch;
- full-time score mismatch;
- duplicate official or source fixture key;
- postponed, abandoned, awarded, or otherwise exceptional match requiring an explicit disposition.

Do not patch, synthesize, or overwrite the retained Football-Data UK CSV. Any corrected upstream snapshot must be acquired as a new immutable artifact and separately registered.

## Safety boundary

This is documentation-only. No source archive bytes, manifest, production inventory, source identity mappings, trusted signer scopes, importer configuration, or production data were changed. Production import, live collection, archive writes, and production writes remain disabled/fail-closed. PR #93 must remain open and Draft until the evidence and signature gates are independently satisfied.
