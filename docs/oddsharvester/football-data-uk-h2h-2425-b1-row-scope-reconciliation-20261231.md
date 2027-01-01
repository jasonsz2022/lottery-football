# 2024/25 Belgium B1: playoff row-scope reconciliation (2026-12-31)

## Scope and status

This is a read-only diagnostic finding for the pinned Football-Data UK artifact retained in the 2026-12-27 evidence package. It is not an inventory approval, identity-mapping approval, signer-scope authorization, publisher authentication, or production import authorization.

Pinned artifact:
- URL: `https://www.football-data.co.uk/mmz4281/2425/B1.csv`
- SHA-256: `fcc3ec3a7bdd57ec42df76bb03aa1858ee18be88886a379f42b4c7b2e7f5d0eb`
- Raw bytes: `158659`
- Manifest audit rows: `312`
- Captured at: `2026-12-26T23:44:36Z`
- Archive entry: `fduk-audit-20261227/raw/2425-B1.csv`

The read-only CI diagnostic at commit `4528640ef051575c89b2c892ed8cc0b4adaa23c0` verified the retained raw bytes against the manifest SHA-256 and byte length. Its full Maven log reported:
- 312 data rows; all 312 have both full-time score fields populated;
- 240 rows in the regular-season calendar window (through 2025-03-16);
- 0 rows between the regular-season and playoff calendar windows;
- 72 rows in the playoff calendar window (from 2025-03-28);
- 0 partial-score rows, 0 fully blank-score rows, and 0 duplicate date/home/away keys;
- minimum date 2024-07-26 and maximum date 2025-05-25;
- manifest audit row count equals the 312 CSV data rows.

## Playoff-group reconciliation

The 72 playoff-window rows were partitioned using the official 2024/25 Pro League playoff format and final group membership:
- Champions' Play-offs: 30 rows (six clubs, ten matchdays);
- Europe Play-offs: 30 rows (six clubs, ten matchdays);
- Relegation Play-offs: 12 rows (four clubs, six matchdays);
- unclassified cross-group rows: 0.

This reconciles exactly to the official structure: 240 regular-season fixtures plus 30 Champions' Play-offs, 30 Europe Play-offs, and 12 Relegation Play-offs = 312 rows.

The official Pro League calendar states that the regular season ran through 16 March 2025, the play-offs began on 28 March and concluded by 25 May, and the separate relegation barrage was played on 16 and 23 May. The official format article states that the Champions' and Europe groups each contain six clubs and play ten matchdays, while the four-club Relegation Play-offs run for six matchdays. The official final-round summary identifies the six clubs in each of the Champions' and Europe groups and the four Relegation Play-offs clubs.

Primary official sources:
1. 2024/25 season calendar and dates: https://www.proleague.be/nieuws/jupiler-pro-league-start-volgend-seizoen-op-26-juli
2. Official 2024/25 playoff format: https://www.proleague.be/nieuws/hoe-verlopen-de-play-offs-in-het-seizoen-2024-25
3. Official Relegation Play-offs six-matchday calendar: https://www.proleague.be/nieuws/ontdek-het-schema-van-de-relegation-play-offs
4. Official final regular-season split and club group membership: https://www.proleague.be/nieuws/stvv-en-cercle-brugge-veroordeeld-tot-relegation-play-offs

## Acceptance implications

- No row-count or playoff-group coverage discrepancy was found in this specific 2425-B1 snapshot under the stated calendar windows and official group membership.
- This diagnostic is limited to this artifact and does not independently prove that every historical fixture is present, that the CSV publisher authenticated the bytes, or that the artifact is suitable for production expected-count/digest values.
- Do not infer that the 2425 season/division is production-approved from this result. Independent review of the complete source artifact, competition identity, team identity mappings, exact official coverage rules, and separately signed evidence remains required.
- The diagnostic is explicitly `NON_AUTHORITATIVE_DIAGNOSTIC_ONLY`. It does not modify archived bytes, manifest metadata, production Inventory, source identity mappings, signer scopes, or any production import/write path.
- PR #93 remains Draft and unmerged. No merge, ready-for-review transition, production activation, or production write is authorized by this finding.
