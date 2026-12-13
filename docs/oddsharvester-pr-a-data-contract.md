# PR A — OddsHarvester data foundation

Status: isolated data-foundation implementation. This PR does not activate collection or prediction use.

## Scope

- Preserve raw source timestamps separately from trusted normalized instants.
- Keep stable bookmaker identity separate from the source display name, using an explicit versioned alias registry.
- Represent each bookmaker/outcome/market/time point as an independent quote.
- Keep source quote time separate from collector capture time.
- Wrap imported quotes in an immutable batch envelope with source version, import/capture times, raw payload reference, SHA-256 and raw payload.
- Archive batches as append-only JSON files with atomic publication and no overwrite.
- Add focused model, integrity, concurrency and archive tests.

## Time contract

Timezone-naive source timestamps remain unresolved and retain their exact raw value. Collector capture time never substitutes for source time. Only `EuropeanOddsTimestampParser` can create normalized values from a configured allow-list of trusted ZoneIds. A timestamp carrying an explicit offset must agree with the declared zone at that instant; conflicts are rejected. Local times in daylight-saving gaps/overlaps remain unresolved. A zone not in the allow-list remains unresolved. JSON archive read-back additionally verifies that any NORMALIZED instant is mathematically consistent with the raw timestamp and declared zone; this consistency check does not itself establish that the zone was trusted at ingestion. Production callers must populate the parser allow-list only from verified source documentation/configuration; OddsHarvester timezone-naive history must not be assumed UTC.

## Identity contract

`EuropeanBookmakerIdentityRegistry` is immutable and versioned. Aliases are explicit entries; unknown names return unresolved and are never fuzzy-matched. A normalized alias cannot point to two identities, and one stable bookmaker ID cannot map to conflicting canonical names within one registry version. Registry upgrades create a new version; quote records retain the version used at resolution time. Raw source names are always retained.

## Batch integrity contract

When raw payload JSON is present, SHA-256 is computed over its exact UTF-8 bytes. A supplied digest must match; a missing digest is populated from the payload. Reference-only imports must omit the digest because no payload bytes are available to verify it; a supplied digest without raw payload JSON is rejected. A batch must contain at least one quote, quote IDs must be unique, and duplicate logical observations for the same source match/bookmaker/market/period/line/outcome/type/source timestamp are rejected. The logical key is a typed tuple rather than delimiter-concatenated text, so field contents cannot create accidental key collisions. For CURRENT quotes without source timestamps, collector capturedAt distinguishes separate observations. Batch capturedAt is the collector's batch-completion time; every quote capturedAt must be at or before it. importedAt must be at or after batch capturedAt.

## Storage contract

`EuropeanOddsBatchArchive` is an isolated append-only JSON archive. Each batch is stored under a validated batch ID; existing IDs cannot be overwritten; a per-ID JVM monitor plus OS file lock serializes competing archive instances; complete JSON is published with atomic rename. Failed serialization must leave no published JSON or temporary file. Lock files are coordination artifacts and are not read as batches.

It is not wired into Spring, DataRepository, scheduled jobs, controllers, prediction or backtesting. No database migration or new persistence framework is introduced.

## Explicit non-goals

- Do not modify `OddsMovementAnalyzer` or `HeadToHeadOpeningOddsAnalyzer`.
- Do not change the agreed loose direction-voting rule.
- Do not modify Sporttery models or fields.
- Do not connect live OddsHarvester collection.
- Do not wire this archive into prediction or recommendation logic.

## Acceptance tests

- timezone-naive and untrusted-zone timestamps remain unresolved;
- normalized instants require trusted zone configuration and explicit offset consistency;
- ambiguous DST local timestamps remain unresolved;
- JSON read-back rejects normalized instants inconsistent with their raw timestamp and declared zone;
- unknown bookmaker aliases remain unresolved; alias, ID and version conflicts are rejected;
- raw payload SHA-256 is computed from UTF-8 and mismatches are rejected; reference-only imports cannot claim an unverifiable digest;
- duplicate quote IDs and duplicate logical observations for the same source match are rejected, while otherwise identical quotes for different matches or distinct CURRENT capture times remain distinct;
- batch/quote capture-time ordering is enforced;
- append is non-overwriting across separate archive instances under concurrent writes;
- serialization failure leaves no JSON or temporary artifact;
- batch JSON round-trips without decimal precision loss.
