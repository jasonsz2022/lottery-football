# OddsHarvester PR B — Persistent quote query layer

## Status

Design baseline for PR B. This document is intentionally limited to the European bookmaker data path. It does not authorize production collection, analyzer wiring, or changes to Sporttery.

## Current mainline facts

The current `main` already contains:

- Immutable `EuropeanOddsImportBatch` and `EuropeanOddsQuoteRecord` models.
- Stable `EuropeanBookmakerIdentity` values and an identity registry.
- Explicit source timestamp evidence and a parser that distinguishes unresolved from normalized timestamps.
- `EuropeanOddsBatchArchive`, an append-only JSON batch archive with atomic publication, duplicate-ID rejection, and read-back.
- `OddsHarvesterJsonAdapter` and `OddsHarvesterMatchMatcher`.
- Pure/offline movement and H2H analyzers. They do not own persistence or network access.

PR B must extend these capabilities rather than introduce the older in-memory `EuropeanBookmakerOddsRepository` design from PR #3.

## Architectural decision

1. **Archive is the durable source of truth.** Keep complete immutable import batches and their raw payload evidence in `EuropeanOddsBatchArchive`. Do not overwrite a prior batch or silently replace history with a latest-only snapshot.
2. **Query is a read-only projection.** Add a dedicated quote query component over archived batches. It must be reconstructible after process restart from the archive; any in-memory index is a cache, never the authoritative store.
3. **Match association is conservative.** Use `OddsHarvesterMatchMatcher` and the existing `MatchSchedule` identity/name mechanisms. A source event ID is not an application match ID. Only a unique exact home/away + date/time match may receive an application match ID. No-match, ambiguous, and invalid-date cases remain explicitly unassociated and queryable for audit.
4. **Time evidence is not guessed.** Preserve raw source time, source timezone, normalization status, normalized instant, and capture time separately. A scrape/capture timestamp must never be substituted for a bookmaker opening/history timestamp. Unresolved timestamps remain in storage but are excluded from chronological rule inputs.
5. **No destructive ingestion.** Duplicate batch IDs are rejected. Re-imports must not silently mutate prior batches. Quote identity conflicts must be reported as import failures or explicit quarantines, not silently deduplicated.
6. **No rule-engine coupling in this PR.** The query layer exposes typed records only. It does not call either analyzer, schedule production jobs, trigger OddsHarvester network collection, or modify Sporttery models/services.

## Proposed query contract

The public query API should support:

- All quote observations for one application match ID.
- All quote observations for one source match ID when no safe application association exists.
- Filters for bookmaker ID, market type, period, outcome, quote type, and source-time range.
- Stable ordering by normalized source instant when available, then capture instant, then batch/quote identity.
- An explicit result classification for matched, unmatched, ambiguous, invalid-source-date, and unresolved-time evidence.

Queries must not merge different bookmakers, markets, periods, lines, outcomes, or source observations into a synthetic quote.

## Implemented association projection\n\n`EuropeanOddsMatchAssociationProjection` rebuilds a read-only association view from archived quote observations plus the source fixtures parsed from retained OddsHarvester payloads. It delegates exact home/away, date, and kickoff matching to the existing `OddsHarvesterMatchMatcher`. It never treats a source event ID as an application match ID. The projection emits explicit `MATCHED`, `NO_MATCH`, `AMBIGUOUS`, `INVALID_SOURCE_DATE`, `MISSING_SOURCE_EVENT`, and `DUPLICATE_SOURCE_EVENT_ID` states. Only `MATCHED` rows carry an application match ID; all other rows retain the original observation and raw quote evidence for audit/reprocessing. The projection is derived, not separately persisted, so it can be reconstructed without mutating the append-only archive.\n\n## PR B implementation boundaries

- Reuse existing batch, quote, bookmaker identity, timestamp, archive, adapter, and matcher classes.
- Do not add a second batch/quote model or a second bookmaker alias registry.
- Do not add a database dependency before proving the file archive cannot meet the first production scale/retention requirement. The archive interface should permit a future indexed backend without changing the quote model.
- Keep archive I/O and query projection isolated from `DataRepository` and `PredictionService` until the query contract and tests are accepted.
- No live collection or production activation in CI or PR validation.

## Required automated tests

1. Append a batch, construct a fresh archive/query object, and prove the batch and quotes are still queryable after restart.
2. Reject duplicate batch IDs and preserve the original archived bytes.
3. Query by application match ID, source match ID, bookmaker, market, period, outcome, and quote type without cross-contamination.
4. Preserve multiple observations for the same bookmaker/outcome at different verified source times.
5. Preserve unresolved timestamps and exclude them from chronological ordering/rule-ready views rather than assuming UTC.
6. Keep capture time separate from source opening/history time.
7. Associate only a unique exact match; explicitly classify missing source events, duplicate source IDs, ambiguous, unmatched, and invalid-date fixtures without dropping quote/raw payload evidence.
8. Treat malformed/corrupt archive entries as explicit read failures; never silently skip them and report a successful complete query.
9. Verify deterministic query ordering across repeated reads and archive reconstruction.
10. Verify no calls to network clients, production schedulers, analyzers, or Sporttery services are introduced by the query component.

## Acceptance gates

- Focused unit tests pass in GitHub Actions.
- Full Maven test suite passes in GitHub Actions.
- No existing Sporttery regression.
- PR diff contains no analyzer rule changes and no production collection activation.
- CI evidence is reported separately from real European bookmaker coverage and production acceptance; neither is implied by these tests.
