# ESPN provider-scoped identity retention and historical association

## Current schedule identity fields

MatchSchedule retains the ESPN provider namespace and the original home/away provider team IDs when an ESPN schedule parser supplies them. These fields are provenance only; they are not canonical application team IDs. Legacy cached schedules remain compatible because the fields are nullable.

The club schedule parser and World Cup / Champions League ESPN schedule updater preserve the IDs without deriving them from names. If a later update has no provider ID, an already-present ID is not erased by an incomplete payload.

## Historical association boundary

Archived ESPN scoreboard evidence is associated to a historical CSV row only by exact ESPN-{eventId} source match ID and exact event date. Home/away provider IDs and source payload SHA-256 are retained as evidence. Names, aliases, translated labels, competition context, and current schedules are never association keys.

Duplicate historical source IDs, duplicate evidence, invalid provider/event identity, missing or mismatched dates, incomplete team IDs, and invalid rows fail closed. Unresolved outcomes expose no team IDs.

## Canonical identity remains separate

An ESPN provider team ID is not a canonical team ID. This change does not create a canonical team registry, verify cross-provider identity, infer aliases, backfill historical CSV data, or make H2H fixtures production-eligible.

## Offline-only scope

Tests use local JSON fixtures. No live ESPN requests, historical CSV edits, production cache/database writes, H2H analyzer wiring, odds collection, scheduling, or deployment are performed.
