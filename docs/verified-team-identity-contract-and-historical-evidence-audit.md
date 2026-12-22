# Verified team identity contract and historical evidence audit

## Purpose and current implementation boundary

This document consolidates the H2H team-identity contract and the historical-corpus evidence audit. It reflects the implementation on `main` after the historical ESPN identity work in PRs #61–#64.

The repository now preserves ESPN provider-scoped home/away team IDs on current `MatchSchedule` records and preserves the original historical CSV `match_id` as `HistoricalMatch.sourceMatchId`. These are distinct provenance fields. Neither is a canonical application team ID, and neither alone makes a fixture eligible for H2H analysis.

## Identity vocabulary

- **Provider namespace** identifies the upstream system, for example `ESPN`.
- **Provider team ID** is the exact ID supplied by that provider for one team. It is meaningful only within that provider namespace.
- **Provider event ID** identifies a provider fixture/event, not either participating team.
- **Historical source match ID** preserves the original CSV `match_id`, including its source prefix. It is provenance, not a canonical fixture ID.
- **Canonical team ID** is a future internal, stable identity that must be assigned only through independently verified evidence.

Display names, translated names, aliases, competition labels, and fuzzy matches are descriptive/search metadata. They are never identity evidence and must not be promoted into IDs by slugification, hashing, or name-based inference.

## Current schedule and historical model fields

### Current schedules

`MatchSchedule` has nullable `homeTeamProvider`, `homeTeamProviderId`, `awayTeamProvider`, and `awayTeamProviderId` fields. ESPN schedule parsing preserves the provider namespace and the original home/away IDs through the club, World Cup, and Champions League schedule conversion paths. An incomplete later payload without an ID must not erase an already retained ID.

These fields are provider provenance only. They do not establish a canonical team mapping or cross-provider equivalence.

### Historical rows

`HistoricalMatch.sourceMatchId` retains the original CSV `match_id`. This fixes the prior import loss of column zero, but it does not add historical provider team IDs or canonical team IDs to the CSV rows.

The source ID must remain intact as loaded. Prefix classification is descriptive and must not be treated as proof that an ID is valid or globally unique. In particular, repository-generated `EXCEL-` row identifiers are not provider event IDs.

## Historical corpus audit baseline

The earlier offline audit recorded 237,047 data rows and ten columns in `src/main/resources/data/historical_matches.csv`:

`match_id, match_date, competition, home_team_cn, away_team_cn, home_score, away_score, neutral, match_type, source_competition`

The audit recorded 1,604 `ESPN-`-prefixed rows. Those rows did not contain the original ESPN competitor objects or their home/away team IDs. The recorded prefix inventory also included `FOTMOB-`, `FUTBOL24-`, `EXCEL-`, `SOCCERWAY-`, `FOOTMERCATO-`, `ODDS-`, `PFL-`, `OPEN-`, `VIETNAMPLUS-`, `DIF-`, `UEFA-`, and `RUSG-` identifiers.

These counts are a documented audit baseline, not a claim that every prefix is validated or that the current working copy has been independently recounted in this documentation-only change. Prefixes alone do not prove provider ownership, fixture validity, uniqueness, or team identity.

## Exact ESPN historical association

Archived ESPN evidence may be associated with a historical row only when all required checks pass:

1. The historical row has an exact `ESPN-{eventId}` source match ID.
2. Exactly one matching archived ESPN event-evidence record exists for that event ID.
3. The provider namespace and event ID agree exactly.
4. The historical row date and archived event date are both present and exactly equal.
5. The evidence contains two distinct, nonblank provider team IDs with explicit home/away orientation and a payload SHA-256.

Duplicate historical source IDs, duplicate evidence, non-ESPN or malformed source IDs, missing evidence, identity mismatch, missing or mismatched dates, incomplete team IDs, and invalid rows fail closed. Unresolved association results must not expose provider team IDs.

Names, aliases, translated labels, competition context, and current schedules are not fallback association keys. The event ID must never be substituted for a team ID. Home/away orientation must come from the archived provider evidence, not from display-name matching.

## Future canonical identity contract

A future canonical team registry must use opaque, stable IDs independent of names, language, competition, season, and venue. Each provider mapping should retain at least:

- provider namespace and original provider team ID;
- canonical team ID;
- verification status (`VERIFIED`, `PENDING`, `REJECTED`, or `CONFLICT`);
- immutable evidence reference and capture timestamp;
- verification timestamp and verifier;
- validity interval where provider IDs or entities change.

A provider ID may map to a canonical team only after explicit evidence-based verification. Conflicting mappings, provider ID reuse, ambiguous entities, reserve/youth or women's sides, renamed/relocated clubs, and merged or dissolved entities require reconciliation. Unverified, pending, rejected, or conflicting mappings are never eligible for identity-dependent H2H use.

Before H2H assembly, a fixture must have independently verified competition identity, canonical home and away team IDs, exact home/away orientation, reliable fixture provenance, and usable match date/time evidence. Missing or conflicting identity evidence excludes the fixture and produces a diagnostic; it must not trigger a fuzzy or display-name fallback.

## Required offline acceptance coverage

Future identity-registry or H2H-adapter work must test at least:

- distinct teams with identical display names never collapse;
- aliases resolve only through a separately verified canonical mapping;
- provider namespaces cannot collide;
- pending, rejected, conflicting, and unverified mappings are ineligible;
- provider ID reuse and canonical reassignment are detected;
- name translation alone cannot create identity;
- home/away orientation and exact competition identity are preserved;
- provider event IDs are never treated as team IDs or canonical fixture IDs;
- missing, duplicate, corrupt, or conflicting evidence fails closed;
- legacy rows remain loadable with absent optional identity data;
- restart/rebuild produces deterministic results from persisted verified evidence.

## Explicit non-goals and safety boundary

This document does not establish a canonical team registry, certify cross-provider identity, infer historical team IDs, backfill the historical CSV, alter H2H classification thresholds or analyzer behavior, or claim H2H production readiness.

The associated implementation and tests remain offline. This documentation PR performs no live ESPN/API requests, historical CSV edits, production cache/database writes, H2H production wiring, OddsHarvester collection, scheduling, or deployment.
