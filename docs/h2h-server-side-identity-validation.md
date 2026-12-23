# H2H server-side identity validation

## Scope

The H2H analysis request is untrusted input. The legacy `verifiedHistory` property name is retained for API compatibility, but it does not certify identity and is not accepted as proof by the server.

Before archive quote hydration or H2H analysis, the service validates the current fixture and every supplied historical fixture against the reviewed registry at `src/main/resources/oddsharvester/verified-h2h-identity-registry.json`.

This change does not modify the 24-calendar-month H2H window, analyzer classification order, historical CSV, or OddsHarvester archive. It does not perform live provider requests, production writes, scheduling, deployment, or production activation.

## Trusted identity chain

A fixture is eligible only when all of the following resolve uniquely:

1. One `VERIFIED` fixture binding connects the exact OddsHarvester `sourceFixtureId` to an independently captured provider fixture ID.
2. The fixture binding records the exact provider namespace, provider competition ID, provider home team ID, provider away team ID, match date, evidence reference, capture time, verification time, and verifier.
3. Exactly one `VERIFIED` competition mapping resolves the provider-scoped competition ID to the canonical competition ID for the fixture date.
4. Exactly one `VERIFIED` home-team mapping and one `VERIFIED` away-team mapping resolve the provider-scoped team IDs to canonical team IDs for the fixture date.
5. The request's competition, home-team, away-team, and date values exactly match the independently verified registry result. Home/away orientation is not interchangeable.

Provider event IDs, provider team IDs, canonical team IDs, and OddsHarvester source fixture IDs occupy separate fields and namespaces. A provider event ID is never interpreted as a team ID.

## Registry schema

The JSON resource is versioned with `schemaVersion: 1` and contains three arrays:

- `fixtureBindings`: exact source-fixture-to-provider-event evidence and oriented provider team/competition IDs.
- `competitionMappings`: provider namespace + provider competition ID to canonical competition ID.
- `teamMappings`: provider namespace + provider team ID to canonical team ID.

Every mapping must have status `VERIFIED`, a nonblank immutable evidence reference, evidence capture timestamp, verification timestamp, verifier, and an explicit inclusive `validFromInclusive` date. `validToExclusive` is optional. Mapping validity is evaluated against the fixture date. Overlapping or duplicate active mappings are ambiguous and fail closed.

Supported statuses are `VERIFIED`, `PENDING`, `REJECTED`, and `CONFLICT`. Only `VERIFIED` entries are eligible. A malformed or unsupported registry document prevents application startup rather than silently disabling validation.

## Current registry state

The initial registry intentionally contains no mappings. The reviewed repository evidence establishes that current ESPN provider IDs are retained on schedules, but they are not canonical IDs; the audited historical CSV does not contain original ESPN home/away competitor IDs. No independently verified source-fixture-to-provider-event mapping set was available to seed this registry.

Consequently, H2H requests remain fail-closed until evidence-backed records are curated and reviewed. This is deliberate: the implementation does not manufacture initial mappings from team names, translated names, aliases, competition labels, fuzzy matching, hashes, slugs, or caller-supplied claims.

## Fail-closed cases

The server rejects analysis before querying archived odds when any fixture binding is missing, duplicated, non-verified, incomplete, or date-mismatched; when competition/team mappings are missing, duplicated, conflicting, unverified, or outside their validity interval; when provider namespaces differ; or when canonical competition/team/orientation values do not exactly match.

The offline regression suite covers valid exact resolution, missing fixture binding, caller-forged canonical IDs, pending mappings, duplicate active mappings, provider event-ID reuse, invalid evidence metadata, provider namespace isolation, and exclusive validity-boundary behavior. Pure analyzer tests remain responsible for the analyzer's independent fixture/result and 24-month contract.

## Future curation requirements

Registry additions require independent provider evidence and an immutable evidence reference. Each proposed mapping must be reviewed for provider ID reuse, canonical reassignment, entity mergers/splits, reserve/youth/women's teams, and home/away orientation. Historical rows without original provider team IDs remain unresolved; they are not backfilled by names.
