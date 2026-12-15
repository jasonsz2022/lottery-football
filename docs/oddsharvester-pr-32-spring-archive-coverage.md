# PR #32 — Spring runtime read-only OddsHarvester archive coverage

## Scope
- Add the optional `oddsharvester.archive.directory` setting.
- Expose a read-only endpoint at `GET /api/football/oddsharvester/archive-coverage`.
- Rebuild archive observations through the existing `EuropeanOddsQuoteQueryService`.
- Expose the existing historical opening-odds adapter as a read-only service method accepting only a verified `HistoricalMatchIdentityProjection.Result`.
- Report batch, quote, distinct source-match and stable bookmaker counts.
- Distinguish `NO_ARCHIVE`, `EMPTY_ARCHIVE`, `ARCHIVE_READABLE`, and `ARCHIVE_READ_FAILED`; unreadable/corrupt archives fail closed without partial counts.

## Explicit boundary
The current repository has no configured runtime `TeamIdentityRegistry` source. Legacy team-alias CSV inventory is explicitly unverified and must not be promoted into verified identity assertions. Therefore this PR reports historical identity coverage as `NOT_CONFIGURED`, sets `realHistoricalCoverageAvailable=false`, and does not claim a historical match coverage percentage.

No archive directory is created by application startup or by the endpoint. No files are written or changed. No network requests, live OddsHarvester collection, Analyzer invocation, database writes, or agreed analysis-rule changes are included.

## Validation
Offline unit tests cover unconfigured archive, missing directory, empty archive, and corrupt archive fail-closed behavior. CI must pass before local Maven validation.
