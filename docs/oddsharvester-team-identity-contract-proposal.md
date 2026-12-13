# OddsHarvester — verified stable team identity contract

## Status

Design proposal only. This document does not add team IDs, alter existing match models, build an H2H adapter, or change either Analyzer.

## 1. Problem statement

The current application models do not expose stable team identifiers:

- `MatchSchedule` contains a match ID, competition, and home/away team names.
- `HistoricalMatch` contains competition/tournament context, home/away team names, date, and score.
- `ClubTeamNameTranslator` resolves aliases to canonical display names from `team_name_mappings.csv`.

A canonical display name is not an identity key. Name normalization, translation, club-token removal, and inferred aliases can collapse distinct clubs. Therefore none of these values may be promoted to a stable team ID without explicit verification.

## 2. Identity model

The proposed identity layer should use an opaque, immutable internal identifier:

- `teamId`: stable internal key; never derived at runtime from a name, abbreviation, country, league, or normalized string.
- `displayName`: presentation value only; mutable and localizable.
- `entityType`: distinguishes senior club, reserve team, youth team, national team, women's team, and other separately identifiable entities.
- `status`: active, renamed, merged, dissolved, or otherwise lifecycle-managed.

The ID should remain unchanged across verified name changes. A successor, merger, reserve side, or youth side receives a distinct ID unless authoritative evidence explicitly establishes continuity.

## 3. Alias evidence contract

Each alias record should carry:

- source system and source entity identifier, where available;
- source competition/territory context when relevant;
- original alias and language/locale, when known;
- verification state (`VERIFIED`, `UNVERIFIED`, `REJECTED`);
- evidence reference and verification timestamp;
- validity interval where historical naming matters.

Only `VERIFIED` aliases may resolve to a team ID. The existing team-name CSV can be used as candidate discovery input, not as an identity registry. Existing `source` priority values are not sufficient proof of identity by themselves.

## 4. Resolution outcomes

Resolution must return one of these explicit outcomes:

- `MATCHED`: exactly one verified team ID.
- `UNRESOLVED`: no verified alias.
- `AMBIGUOUS`: more than one plausible verified identity remains.
- `CONFLICTING_EVIDENCE`: sources disagree or identity constraints are violated.

No fallback may silently convert unresolved or ambiguous names into a match. Competition-specific aliases must not leak into unrelated competitions. A global alias is allowed only when its evidence supports global uniqueness.

## 5. Collision and lifecycle rules

The resolver must not merge teams solely because they share a normalized name or differ only by common club tokens (FC, AFC, United, City, etc.). It must keep distinct:

- senior and reserve teams;
- senior and youth teams;
- men's and women's teams;
- clubs with similar or translated names;
- clubs in different countries or competitions when identity is not established.

Renames preserve an ID only with verified continuity evidence. Mergers, dissolutions, relocations, and successor clubs require explicit lifecycle decisions; they must not be inferred from name similarity.

## 6. Compatibility and migration plan

1. Add the identity layer as a separate component; do not change existing model semantics in the first step.
2. Build a candidate alias inventory from existing mappings and source data, retaining provenance and current verification labels.
3. Manually or authoritatively verify identity assignments; leave all other rows unresolved.
4. Add optional `homeTeamId` / `awayTeamId` fields only after the registry and migration behavior are reviewed.
5. Backfill only exact, uniquely verified assignments. Preserve names and source fields unchanged.
6. Keep existing schedule, prediction, and historical flows operational when IDs are absent.
7. Gate any H2H adapter on both sides having verified IDs; otherwise exclude the fixture with diagnostics.

## 7. Required tests before implementation is accepted

- verified aliases for the same entity resolve to the same ID;
- unverified aliases do not resolve;
- ambiguous aliases return `AMBIGUOUS`;
- source conflicts return `CONFLICTING_EVIDENCE`;
- competition-scoped collisions do not resolve globally;
- reserve/youth/senior and men's/women's entities remain distinct;
- normalized-name collisions never merge entities;
- verified renames preserve identity only with continuity evidence;
- missing IDs preserve all legacy behavior;
- deterministic results independent of alias row order.

## 8. Explicit non-goals

- No automatic IDs generated from canonical names or normalized strings.
- No H2H quote/history assembler in this design-only step.
- No changes to `OddsMovementAnalyzer`, `HeadToHeadOpeningOddsAnalyzer`, or the two agreed decision principles.
- No live OddsHarvester requests, production writes, or runtime activation.

## 9. Review gate

Implementation may begin only after the identity sources, verification policy, collision rules, and compatibility approach are reviewed. This document is a proposal, not evidence that stable team IDs already exist.
