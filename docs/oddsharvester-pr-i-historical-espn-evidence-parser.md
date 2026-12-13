# Historical ESPN identity evidence parser (PR I)

## Scope

Add an offline-only parser for archived ESPN scoreboard JSON. It extracts the exact ESPN event ID, event date, and the two competitor team IDs while preserving home/away orientation and a SHA-256 fingerprint of the complete source payload.

## Safety contract

- The ESPN event ID is fixture provenance only; it is never used as a team ID.
- Team IDs are read from `competitor.team.id`, falling back only to the ESPN competitor object's own `id`, matching the current ESPN adapter's provider-ID extraction contract.
- Team names, aliases, current schedules, and competition context are never used to infer IDs.
- Exactly one competition, exactly two competitors, explicit `homeAway` values, two distinct team IDs, and a parseable source date are required.
- Duplicate event IDs in one payload fail the entire parse; no last-write-wins behavior.
- The parser returns immutable evidence keyed by exact event ID and records the raw payload SHA-256.
- Empty event arrays are valid and return no evidence.
- This PR does not fetch ESPN, alter historical CSV files, write production caches, map evidence onto historical matches, or enable H2H eligibility.

## Follow-up boundary

A later association layer must match only an exact historical `ESPN-{eventId}` source identifier, verify the source date and home/away orientation, reject duplicate/conflicting evidence across payloads, and retain unresolved status when archived source evidence is absent. Provider-scoped IDs must remain separate from canonical application team IDs.
