# PR A — OddsHarvester data foundation

Status: isolated data-foundation implementation. This PR does not activate collection or prediction use.

## Scope

- Preserve source timestamps as raw values with explicit timezone and normalization status.
- Keep stable bookmaker identity separate from the source display name.
- Represent each bookmaker/outcome/market/time point as an independent quote.
- Keep source quote time separate from collector capture time.
- Wrap imported quotes in an immutable batch envelope with source version, import/capture times, raw payload reference, SHA-256 and raw payload.
- Archive batches as append-only JSON files with atomic publication and no overwrite.
- Add focused model and archive tests.

## Time contract

A source timestamp without a confirmed timezone remains unresolved: preserve its exact raw value, keep normalized instant null, and do not use it for chronological analysis. Collector capture time must never substitute for missing source time.

## Identity contract

bookmakerId is the stable internal identity. rawName is retained as received. A normalized display name alone is not proof that two source names identify the same provider. Identity mapping must be explicit and versioned.

## Storage contract

EuropeanOddsBatchArchive is an isolated append-only archive. Each batch is stored under a validated batch ID; existing IDs cannot be overwritten; complete JSON is published with atomic rename; raw payload and quote provenance survive read-back.

It is not wired into Spring, DataRepository, scheduled jobs, controllers, prediction or backtesting. No database migration or new persistence framework is introduced.

## Explicit non-goals

- Do not modify OddsMovementAnalyzer or HeadToHeadOpeningOddsAnalyzer.
- Do not change the agreed loose direction-voting rule.
- Do not modify Sporttery models or fields.
- Do not connect live OddsHarvester collection.
- Do not wire this archive into prediction or recommendation logic.

## Acceptance tests

- timezone-naive timestamps remain unresolved and retain their exact raw value;
- normalized instants require explicit timezone evidence;
- opening/history quotes require source timestamps;
- each outcome can retain its own source timestamp;
- collector capture time remains independent;
- bookmaker identity and raw source name both survive;
- invalid odds and untraceable quotes are rejected;
- batch JSON round-trips without decimal precision loss;
- archive append is non-overwriting and read order is deterministic.
