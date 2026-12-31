# 2024/25 England E0: retained-artifact row-scope diagnostic (2026-12-31)

## Scope and status

This is a read-only diagnostic of the pinned Football-Data UK artifact retained in the 2026-12-27 evidence package. It is explicitly `NON_AUTHORITATIVE_DIAGNOSTIC_ONLY`. It is not publisher authentication, independent official fixture-by-fixture reconciliation, Inventory approval, identity-mapping approval, signer-scope authorization, or production import authorization.

## Pinned artifact

- Manifest record ID: `2425-E0`
- Source URL: `https://www.football-data.co.uk/mmz4281/2425/E0.csv`
- SHA-256: `d0c8ce4a96d886cf60cf101f570f4a3893844226f91c7bd769eb568c49edbfa4`
- Raw bytes: `197110`
- Manifest audit rows: `380`
- Archive package: `fduk-audit-20261227`

The CI diagnostic verified the retained raw artifact against the pinned SHA-256 and manifest audit-row count.

## CI results

The read-only test was added in commit `a0f78022ea39c231fd2b28e129fe9c4690b2de55`. All three workflows for that exact commit completed successfully:

- Adapter and data foundation tests (offline fixtures): run [52866699184](https://github.com/jasonsz2022/lottery-football/actions/runs/52866699184)
- Release acceptance (isolated; no live collection): run [52866699224](https://github.com/jasonsz2022/lottery-football/actions/runs/52866699224)
- Full Maven regression: run [52866699206](https://github.com/jasonsz2022/lottery-football/actions/runs/52866699206)

The full Maven suite reports 717 tests, 0 failures, 0 errors, 0 skipped, and `BUILD SUCCESS`. The focused adapter/data-foundation workflow also completed successfully (235 tests, 0 failures/errors/skips, `BUILD SUCCESS`).

## Row-scope findings

The full Maven diagnostic emitted all 380 data rows and reported:

- 381 raw CSV records including the header; 380 data rows;
- 380 rows with both full-time score fields populated;
- 0 rows with both score fields blank; 0 rows with only one score field blank;
- 0 duplicate date/home/away keys;
- date range: 2024-08-16 through 2025-05-25;
- provisional calendar-window classification: 380 regular-window rows, 0 inter-window rows, 0 playoff-window rows;
- manifest audit rows: 380, matching the CSV data-row count;
- artifact SHA-256: matches the pinned manifest digest.

The 380 emitted rows aggregate to 20 distinct team labels. Every label has 38 appearances, comprising 19 home and 19 away matches. This is consistent with a 20-team double round-robin structure (380 fixtures).

The date bucket is only a provisional calendar classifier used by this diagnostic; it is not a separately approved official season-boundary assertion. Team-count consistency is internal structural evidence, not an independent comparison against the Premier League's official fixture and result register.

## Production boundary

This finding is limited to the retained bytes and the checks described above. It does not establish publisher authorship or prove the publisher archive is exhaustive. It does not approve the 2425-E0 expected completed-match count or played-match-set digest for production, and it does not authorize team/competition identity mappings.

No archived bytes, manifest values, production Inventory, source identity registry, signer purposes, import settings, live collection, archive writes, or production data writes were changed. Production admission remains fail-closed pending independent review and separately authorized signed evidence.
