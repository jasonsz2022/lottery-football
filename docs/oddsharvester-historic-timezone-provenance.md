# OddsHarvester historic timestamp timezone provenance

## Scope

This contract applies only to timestamps inside OddsHarvester historical odds
(`odds_history_data` and `opening_odds`). It does not infer a historic timezone
from an upcoming collection workflow, a deployment default, or a later import
process.

The pinned upstream OddsHarvester contract documents that historical odds
timestamps are timezone-naive browser-local values. The browser timezone is
selected by `--timezone` / `OH_TIMEZONE`; when neither is set, the host
timezone is used. Consequently, an upcoming workflow configured with
`Europe/London` is not evidence that a separate historic run used that zone.

## Required run provenance

A batch may be normalized only when an independently retained and reviewed
historic-run manifest establishes all of the following:

- command mode is exactly `historic`;
- the effective timezone source is identified as `CLI_ARGUMENT`,
  `ENVIRONMENT_VARIABLE`, or `HOST_TIMEZONE`;
- the effective IANA timezone ID is recorded;
- a stable run ID and immutable evidence reference are present;
- the manifest SHA-256 is recorded and verified against the retained bytes;
- the manifest records the actual invocation/configuration, the effective
  `--timezone` / `OH_TIMEZONE` value (without exposing unrelated secrets),
  the host timezone when it was the fallback, the OddsHarvester version, and
  the source payload SHA-256;
- an independent reviewer and review timestamp attest that the manifest
  describes that exact historic batch.

The Java `EuropeanOddsBatchTimezoneProvenance` value object enforces the
shape of this attestation, historic-only command mode, explicit timezone
source, valid zone, evidence reference, digest, and reviewer metadata. It is
not a cryptographic signature or a substitute for checking the referenced
manifest. A digest alone proves byte integrity, not source authenticity.

## Normalization rules

- The legacy parser overload accepting only a timezone string may parse an
  explicit ISO-8601 offset because that offset identifies an instant by itself.
  It never uses the timezone string alone to interpret a timezone-naive value;
  naive values remain `UNRESOLVED` without reviewed historic-run provenance.
- The provenance-aware parser overload also accepts self-describing explicit
  offsets without batch provenance. A timezone-naive local value requires a
  reviewed historic-run provenance object and an allow-listed effective zone.
- When an explicit offset is accompanied by a valid, allow-listed declared
  timezone, the offset must agree with that zone at the represented instant.
  An invalid or non-allow-listed zone declaration is not used to reinterpret
  or invalidate an otherwise self-describing explicit offset.
- A naive local timestamp is normalized only when its local time maps to
  exactly one offset in that zone. DST gaps and overlaps remain unresolved.
- Missing, malformed, unreviewed, non-historic, or non-allow-listed provenance
  never falls back to UTC, the current JVM timezone, the upcoming workflow
  timezone, or a guessed regional timezone.
- The raw timestamp and original payload remain available for later review.
  Existing archive rows are not rewritten by this contract.

## Offline acceptance boundary

Tests must demonstrate that a timezone string alone cannot normalize a
historic timestamp; an upcoming-run attestation is rejected; unknown timezone
source, missing run evidence, invalid digest, and invalid timezone are rejected;
a reviewed historic provenance can normalize an unambiguous local time; and
DST ambiguous/nonexistent local times remain unresolved.

No live OddsHarvester collection, historical backfill, archive rewrite,
scheduler activation, or production import is part of this change.
