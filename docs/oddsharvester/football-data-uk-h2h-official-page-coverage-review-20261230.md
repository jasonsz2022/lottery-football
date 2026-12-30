# Football-Data UK official country-page coverage worksheet (2026-12-30)

Status: **RESEARCH ONLY / NOT APPROVED FOR INVENTORY OR PRODUCTION**

This worksheet records what is visible on Football-Data UK's public country pages for the three source seasons represented by the PR #93 provenance manifests. It is a navigation/availability cross-check, not a publisher attestation, season-boundary determination, completeness approval, competition identity mapping, or production Inventory.

## 1. Evidence basis

- Official all-data index: https://football-data.co.uk/downloadm.php
- Official overview and country links: https://football-data.co.uk/data.php
- Main-league archive pattern: https://www.football-data.co.uk/mmz4281/{seasonCode}/{divisionCode}.csv
- Provenance manifest (2026-12-27): `evidence/football-data-uk/artifact-provenance/2026-12-27/registration/manifest.registration.json`
- Provenance manifest (2026-12-29): `evidence/football-data-uk/artifact-provenance/2026-12-29/registration/manifest.registration.json`

The 2026-12-27 manifest declares 66 records: all 22 division codes for each of `2425`, `2526`, and `2627`. The 2026-12-29 manifest declares 12 changed `2627` artifacts. Its README says the ten unchanged `2627` divisions (`D1,D2,F1,F2,G1,I1,N1,SP1,SP2,T1`) remain covered by the 2026-12-27 package. The 2026-12-29 source archive is described as retaining all 22 CSV files byte-for-byte.

These manifest facts establish what the repository's reviewer-signed evidence packages declare. The signatures are reviewer attestations, not Football-Data UK publisher signatures. They do not establish publisher-authenticated timestamps, completeness, or the correctness of competition identities.

## 2. Official country-page crosswalk

The official country pages currently list the seasons 2024/2025, 2025/2026, and 2026/2027 for the divisions shown below. The source page labels are copied as displayed; the code-to-label association is the archive convention represented by the pinned CSV paths and the official country-page ordering. These labels remain source labels, not canonical application IDs.

| Country | Division code | Official page label | Official country page | 2425 / 2526 / 2627 |
|---|---|---|---|---|
| England | E0 | Premier League | https://football-data.co.uk/englandm.php | Listed / Listed / Listed |
| England | E1 | Championship | https://football-data.co.uk/englandm.php | Listed / Listed / Listed |
| England | E2 | League 1 | https://football-data.co.uk/englandm.php | Listed / Listed / Listed |
| England | E3 | League 2 | https://football-data.co.uk/englandm.php | Listed / Listed / Listed |
| England | EC | Conference | https://football-data.co.uk/englandm.php | Listed / Listed / Listed |
| Scotland | SC0 | Premier League | https://football-data.co.uk/scotlandm.php | Listed / Listed / Listed |
| Scotland | SC1 | Division 1 | https://football-data.co.uk/scotlandm.php | Listed / Listed / Listed |
| Scotland | SC2 | Division 2 | https://football-data.co.uk/scotlandm.php | Listed / Listed / Listed |
| Scotland | SC3 | Division 3 | https://football-data.co.uk/scotlandm.php | Listed / Listed / Listed |
| Germany | D1 | Bundesliga 1 | https://football-data.co.uk/germanym.php | Listed / Listed / Listed |
| Germany | D2 | Bundesliga 2 | https://football-data.co.uk/germanym.php | Listed / Listed / Listed |
| Italy | I1 | Serie A | https://football-data.co.uk/italym.php | Listed / Listed / Listed |
| Italy | I2 | Serie B | https://football-data.co.uk/italym.php | Listed / Listed / Listed |
| Spain | SP1 | La Liga Primera Division | https://football-data.co.uk/spainm.php | Listed / Listed / Listed |
| Spain | SP2 | La Liga Segunda Division | https://football-data.co.uk/spainm.php | Listed / Listed / Listed |
| France | F1 | Le Championnat | https://football-data.co.uk/francem.php | Listed / Listed / Listed |
| France | F2 | Division 2 | https://football-data.co.uk/francem.php | Listed / Listed / Listed |
| Netherlands | N1 | Eredivisie | https://football-data.co.uk/netherlandsm.php | Listed / Listed / Listed |
| Belgium | B1 | Jupiler League | https://football-data.co.uk/belgiumm.php | Listed / Listed / Listed |
| Portugal | P1 | Liga I | https://football-data.co.uk/portugalm.php | Listed / Listed / Listed |
| Turkey | T1 | Futbol Ligi 1 | https://football-data.co.uk/turkeym.php | Listed / Listed / Listed |
| Greece | G1 | Ethniki Katigoria | https://football-data.co.uk/greecem.php | Listed / Listed / Listed |

Page-level observations were checked against the publisher's country pages on 2026-12-30. The pages are mutable and may be updated; preserve dated captures or archived response bytes if this worksheet is used in a later review.

## 3. Artifact-level qualifications

- The 66-record 2026-12-27 manifest is a declared evidence set, not proof that every artifact passed the strict adapter.
- The PR #93 offline audit reports 65 of 66 selected artifacts pass adapter parsing. `2526-E3` remains quarantined with `CSV_EMPTY_HEADER_COLUMN_NOT_EMPTY`; do not weaken the parser or treat its presence in a manifest as admission.
- The 2026-12-29 package adds 12 changed `2627` artifacts. The ten unchanged divisions are carried forward from the earlier package; do not double-count them as newly captured files.
- A country page listing a division proves only that the publisher page currently lists a downloadable file for that season. It does not prove that the exact captured bytes are complete, stable, correctly encoded, or semantically correct.
- The official pages do not provide a sufficiently explicit, authoritative `seasonStartInclusive` / `seasonEndExclusive` interval for the application Inventory contract. Those values remain **UNRESOLVED / REQUIRES INDEPENDENT REVIEW**. Do not infer them from the four-character season code, the first/last observed match date, or a typical football calendar.
- No row in this worksheet approves a canonical competition ID. In particular, the labels Premier League, Serie A, Bundesliga 1, La Liga Primera Division, Le Championnat, Eredivisie, and Liga I are descriptive source labels only. Existing application enum matches remain candidates pending separately reviewed identity evidence.
- No team aliases, promotion/relegation continuity, club renames, league reorganizations, or historical naming transitions are approved here.

## 4. Remaining review requirements

Before any Inventory or source-identity registry change, independently establish and retain:

1. Exact official country-page capture and exact CSV URL for every included season/division.
2. Exact response bytes, content type, byte length, encoding, header/schema result, SHA-256, capture timestamp, and immutable archive reference.
3. Explicit independently reviewed season date bounds, with evidence supporting both inclusive start and exclusive end.
4. Completed-match count and deterministic played-row-set digest computed from the exact retained CSV bytes, followed by independent reconciliation against authoritative fixture evidence.
5. Competition and team identity evidence scoped to exact season/division and validity intervals; unresolved cases remain unmapped.
6. Separate explicit approval for any additional signer purpose. The configured reviewer key's current scope remains `ARTIFACT_PROVENANCE` only.

The rolling H2H observation window remains 24 months. Missing evidence, ambiguous identity, incomplete archives, or any uncovered interval must continue to fail closed. Production import, live collection, archive writes, and production data writes remain disabled.
