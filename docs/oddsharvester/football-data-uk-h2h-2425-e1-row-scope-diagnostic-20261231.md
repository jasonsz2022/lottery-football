# 2425-E1 row-scope diagnostic (2026-12-31)

## Scope and authority

This is a read-only, non-authoritative diagnostic of the retained Football-Data.co.uk 2024/25 E1 CSV artifact. It is not an independent official fixture-by-fixture reconciliation, publisher authentication, an approved season inventory, a team/competition identity approval, or production authorization.

## Pinned retained artifact

- Record ID: `2425-E1`
- Source URL: https://www.football-data.co.uk/mmz4281/2425/E1.csv
- Retained artifact SHA-256: `f34c340446c916374be66bdc2fb25b87ee7f2662712ca009653d03ac705535f9`
- Raw bytes: 286,983
- Manifest audit rows: 552
- Captured at: 2026-12-26T23:44:38Z
- Diagnostic commit: `9a3d93e628dff41fc5839b631ce0fcd04a256ae9`

## CI evidence

All three workflows completed successfully for the diagnostic commit:

- Adapter/data foundation offline tests: run 52868352721
- Release acceptance (isolated; no live collection): run 52868352864
- Full Maven regression: run 52868352706

The full Maven suite reported 718 tests, 0 failures, 0 errors, 0 skipped, and BUILD SUCCESS. The E1 diagnostic test itself passed.

## Observed row scope

The retained artifact produced these results:

- CSV records including header: 553
- Data rows: 552
- Complete score rows: 552
- Both scores blank: 0
- Exactly one score blank: 0
- Provisional regular-calendar-window rows (through 2025-05-03): 552
- Provisional inter-window rows: 0
- Provisional playoff-window rows (from 2025-05-04): 0
- Duplicate date/home/away keys: 0
- Earliest date: 2024-08-09
- Latest date: 2025-05-03
- Manifest audit rows: 552
- Artifact digest matched the pinned manifest digest.

The diagnostic log contains 24 distinct source team labels. Each label occurs in 23 home rows and 23 away rows (46 appearances total). This is an internal structural consistency observation only; source labels have not been approved as canonical team identities.

## Limitations and next checks

The row count and 24 × (23 home + 23 away) balance are internally consistent with a 24-team, 46-match-per-team league format. They do not prove that every official fixture/result is present exactly once: a missing fixture and an unrelated extra fixture could theoretically preserve aggregate counts. The calendar bucket is a provisional date classifier, not an approved season boundary. An independent official fixture/result register comparison is still required before any completeness claim.

No archived CSV bytes, registration manifest, production inventory, identity mappings, signer scopes, importer settings, or production data were changed. Live collection and production writes remain disabled; fail-closed controls remain in place.
