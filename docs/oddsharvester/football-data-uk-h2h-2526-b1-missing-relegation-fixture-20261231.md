# 2025/26 Belgium B1: confirmed missing Relegation Play-offs fixture (2026-12-31)

## Scope and status

This is a read-only source-coverage finding for the pinned Football-Data UK artifact in the 2026-12-27 evidence package. It is **not** an inventory approval, identity-mapping approval, signer-scope authorization, or production import authorization.

Pinned artifact:
- URL: `https://www.football-data.co.uk/mmz4281/2526/B1.csv`
- SHA-256: `7ba1d75b2f23ab6bf36952fa61b62e80905e2d38fa059ad389106772aebaf481`
- Raw bytes: `158888`
- Manifest audit rows: `311`
- Captured at: `2026-12-26T23:44:56Z`

The read-only CI diagnostic at commit `a1ac94add996949abaf655b67a79910caf75fc3b` verified the artifact hash and byte length and reported:
- 311 data rows, all 311 with complete full-time scores;
- 240 rows in the regular-season calendar window;
- 71 rows in the playoffs calendar window;
- 0 rows in the interval between the regular-season and playoff windows;
- 0 partial-score rows and 0 duplicate date/home/away keys.

The 71 playoff rows partition by the official 2025/26 group membership as 30 Champions' Play-offs, 30 Europe Play-offs, and **11 Relegation Play-offs**. The 2025/26 Relegation Play-offs format has four clubs playing six rounds (12 fixtures). Therefore one completed Relegation Play-offs fixture is absent from this B1 CSV snapshot.

## Identified missing fixture

- Competition: 2025/26 Belgian Pro League — Relegation Play-offs, Matchday 5
- Date: 2026-05-03
- Home: FCV Dender EH
- Away: RAAL La Louvière
- Full-time score: 2-1
- Missing from pinned B1 CSV: no matching date/home/away row appears in the 311-row diagnostic output.

Primary evidence:
1. FCV Dender's official match report is dated 2026-05-03 and titled “FC Dender - La Louvière, 2-1”. It explicitly identifies the fixture as the penultimate Relegation Play-offs matchday and records the 2-1 result: https://fcvdendereh.be/nl/nieuws/nieuws/2026/fc-dender-la-louviere-2-1-tanken-vertrouwen/
2. RAAL La Louvière's official club calendar lists “PlayOffs MD05 | Dender – RAAL” on 2026-05-03 and records FCV Dender EH 2-1 RAAL La Louvière: https://www.raal.be/calendrier/categorie/game/liste/?eventDisplay=past&tribe-bar-date=2026-08-01
3. The Pro League's official season calendar identifies the four Relegation Play-offs clubs and shows each with 36 matches played (30 regular-season matches plus six playoff matches): https://www.proleague.be/jupiler-pro-league-20252026-kalender
4. The Pro League's official explanation confirms Dender's opening Relegation Play-offs victory against RAAL and describes the separate promotion/relegation barrage: https://www.proleague.be/fr/informations/dender-en-barrages-pour-eviter-la-relegation

The official fixture and result evidence establishes that the missing match was played and completed. This is therefore a source-snapshot coverage omission, not an unplayed/abandoned fixture or a permissible empty-score row. Do not synthesize a CSV row, alter the archived bytes, change the artifact digest, or silently increase manifest counts. Any corrected source snapshot must be acquired and independently registered as a new artifact with its own exact bytes, hash, capture metadata, and reviewer attestation.

## Acceptance implications

- B1 2526 coverage is **incomplete** for the official 2025/26 Relegation Play-offs.
- The artifact must not be used to claim complete 2025/26 B1 H2H coverage or satisfy an expected completed-match count.
- Keep B1 excluded from production inventory/rolling-window readiness until a separately acquired and reviewed artifact resolves this discrepancy.
- Keep the production inventory and identity mappings fail-closed; do not authorize any production writes or imports based on this diagnostic.
- The CI diagnostic remains diagnostic-only. Its date buckets are not approved competition boundaries.
