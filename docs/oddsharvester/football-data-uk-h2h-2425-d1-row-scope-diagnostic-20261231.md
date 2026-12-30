# 2024/25 Germany D1 row-scope diagnostic (2026-12-31)

**Status:** `NON_AUTHORITATIVE_DIAGNOSTIC_ONLY`. This report records a read-only inspection of the retained Football-Data UK artifact. It does not authenticate the publisher, certify official fixture completeness, approve a production expected-row count, or authorize production import.

## Retained artifact

- Source: `https://www.football-data.co.uk/mmz4281/2425/D1.csv`
- Manifest record: `2425-D1`
- SHA-256: `a295c58033cfe6393cbbc28f7db85671839b960c5f1153fd3678e20ad2adb92e`
- Raw bytes: `156414`
- Manifest audit rows: `306`
- Archive: `evidence/football-data-uk/artifact-provenance/2026-12-27/source-archive/fduk-audit-20261227.zip`

## Read-only row findings

The CI diagnostic re-opened the retained ZIP entry, checked its byte count and SHA-256 against the manifest, parsed the CSV and emitted a digest for each raw data record.

- CSV records including header: 307
- Data rows: 306
- Complete full-time score rows: 306
- Both scores blank: 0
- Exactly one score blank: 0
- Duplicate date/home/away keys: 0
- Earliest match date: 2024-08-23
- Latest match date: 2025-05-17
- Provisional calendar window through 2025-05-18: 306 rows
- Inter-window rows: 0
- Provisional playoff window from 2025-05-19: 0 rows

A separate aggregation of the 306 emitted row records found 18 distinct team labels; every team appeared 34 times, with 17 home and 17 away appearances. The set therefore reconciles internally to a double round-robin league shape (18 teams × 34 appearances / 2 = 306 fixtures). This is an internal consistency check, not an independent comparison against the official DFL fixture register.

## CI evidence

Commit: `b2e3da3a0061709a60b379cd992766905014153b`

- Adapter / data foundation offline tests: [run 52863533081](https://github.com/jasonsz2022/lottery-football/actions/runs/52863533081) — success
- Release acceptance, isolated: [run 52863533076](https://github.com/jasonsz2022/lottery-football/actions/runs/52863533076) — success
- Full Maven regression: [run 52863533091](https://github.com/jasonsz2022/lottery-football/actions/runs/52863533091) — success; 715 tests, 0 failures, 0 errors, 0 skipped; BUILD SUCCESS

## Limits and next review

The calendar buckets are provisional classifiers. This diagnostic does not prove that the source snapshot contains every officially played fixture, nor does it establish publisher provenance or source-team/competition identity mappings. An independent comparison against the official 2024/25 Bundesliga fixture/result register and signed review evidence remain necessary before this artifact can be considered for trusted inventory coverage.

Do not modify the archived CSV or its digest to manufacture missing rows. Any corrected source snapshot must be separately acquired, hashed, retained and independently reviewed. Production import, live collection, archive writes and production writes remain disabled; fail-closed inventory and identity governance remain unchanged.
