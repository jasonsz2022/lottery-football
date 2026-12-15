# OddsHarvester PR C — Match-aware persistent quote query

## Purpose

PR C closes the offline data-layer gap between the PR B append-only quote archive and its rebuildable match-association projection. It provides a read-only query facade that can return archived bookmaker observations by an application `MatchSchedule.matchId`, even when the quote record's original `applicationMatchId` was empty at ingestion.

## Data flow

1. Read complete immutable batches from `EuropeanOddsBatchArchive`.
2. Reconstruct each batch's source events from its retained `rawPayloadJson` using the existing `OddsHarvesterJsonAdapter`.
3. Associate only events that pass the existing conservative `OddsHarvesterMatchMatcher` against the caller-supplied application schedules.
4. Return the original quote observation with its derived association status and application match ID.
5. Apply bookmaker, market, period, outcome, quote-type, source-event, and verified source-time filters without mutating or coalescing observations.

The source event ID is never copied into the application match ID. Only `MATCHED` observations can be returned from an application-match query. `NO_MATCH`, `AMBIGUOUS`, `INVALID_SOURCE_DATE`, `MISSING_SOURCE_EVENT`, and `DUPLICATE_SOURCE_EVENT_ID` remain visible through the audit projection and retain their quote/raw evidence.

## Rebuild and failure semantics

- No association is written back to the append-only archive.
- A fresh service instance reconstructs the same association from the archived payload and supplied schedules.
- A batch that retains only an external payload reference cannot be fetched by this offline layer; its quote observations remain classified as `MISSING_SOURCE_EVENT`.
- A malformed archive entry or malformed retained payload fails the complete projection/query. It is not silently skipped.
- Historical timestamps remain governed by the existing verified timestamp model; capture time is never substituted for source time.

## Scope exclusions

- No Spring bean registration or production service wiring.
- No `DataRepository` or `PredictionService` integration.
- No live OddsHarvester network requests, schedulers, or production collection.
- No database, analyzer, movement-rule, H2H-rule, or Sporttery changes.
- No archive mutation, latest-only replacement, or in-memory authoritative state.

## Acceptance

- Focused offline unit tests cover application-match query, restart reconstruction, source-ID/application-ID separation, non-match and ambiguous exclusion, missing source events, raw evidence retention, post-association filters, and fail-closed behavior.
- The full Maven test suite must pass in GitHub Actions.
- CI success does not establish real bookmaker coverage or production acceptance.
