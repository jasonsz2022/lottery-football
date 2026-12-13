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


## 10. Verification evidence and legacy CSV import gate

The current `team_name_mappings.csv` is not a verified identity source, even where its `source` column contains labels such as `VERIFIED_ALIAS` or `VERIFIED_SPORTTERY`. The file currently has no stable team ID, provider entity ID, per-row evidence reference, verifier, or verification timestamp. Its `competition` value may also be the wildcard `*`. These labels and values are useful for candidate discovery only; they do not satisfy this contract's verification requirements.

Before a candidate alias can be promoted to `VERIFIED`, the registry record must retain, at minimum:

- a namespaced source/provider identifier and provider entity ID when the provider supplies one;
- the exact source record, URL, document, or other durable evidence reference used for the identity decision;
- the verification method (authoritative provider ID match, documented manual review, or another explicitly approved method);
- verifier identity or accountable process, and the verification timestamp;
- the applicable entity type and competition/territory scope;
- the alias text, locale where known, and validity interval where applicable.

A missing provider entity ID does not automatically make an alias unusable, but it requires independently reviewable evidence and an explicit manual verification decision. A source label alone, a matching translated name, a canonical display name, a recent `last_seen_date`, or a row's presence in the CSV is never sufficient evidence.

Import must be deny-by-default: legacy rows start as `UNVERIFIED`; no bulk promotion based only on `source` or `alias_type`. Preserve the original row and its provenance for audit. Rows with wildcard competition scope must remain non-global unless a reviewer records evidence that the alias is globally unique for that entity. Conflicting candidate assignments must be quarantined, not resolved by source priority or row order.

## 11. Registry integrity and acceptance matrix

The implementation should enforce these invariants at the persistence boundary, not only in resolver code:

- `teamId` is unique, immutable, opaque, and never reused after retirement.
- A verified alias assignment is unique within its declared namespace, locale, entity type, scope, and validity interval; overlapping assignments to different teams are rejected or surfaced as ambiguous.
- Provider IDs are unique only within their provider namespace and entity type; identical numeric/string IDs from different providers are not interchangeable.
- Verification evidence and audit metadata cannot be silently discarded when an alias is edited, superseded, or revoked.
- Revoked/rejected aliases never resolve; expired aliases do not resolve outside their validity interval.
- Resolver output is deterministic and includes diagnostic reason codes sufficient to explain a fail-closed result.

Minimum acceptance fixtures should include: (1) two providers using the same external ID for different teams; (2) one provider changing an entity's display name while retaining its entity ID; (3) a provider reusing or correcting an entity ID, which must trigger conflict review; (4) overlapping time-bounded aliases assigned to different teams; (5) wildcard-scope alias colliding across competitions; (6) a legacy row labelled `VERIFIED_ALIAS` but lacking evidence, which remains unresolved; and (7) a manually verified alias with durable evidence but no provider entity ID.

No legacy CSV row may become resolvable merely because it passes a string-normalization or source-priority rule.


## 12. Proposed registry structure (storage-neutral, not yet an implementation)

The first implementation slice should be a pure Java identity module with no Spring, network, database, or legacy-model dependency. Keep persistence undecided until the evidence and operational ownership policy is approved.

Proposed immutable domain records:

| Record | Required fields | Constraints |
|---|---|---|
| `TeamIdentity` | opaque `teamId`, `entityType`, lifecycle status, created-at | ID supplied by registry creation policy; never derived from names; identity fields immutable |
| `TeamAliasAssertion` | alias ID, team ID, namespace/provider, alias text, locale, scope, validity interval, verification state, evidence IDs | alias text is not globally unique; only verified assertions participate in resolution |
| `IdentityEvidence` | evidence ID, evidence type, durable reference or content digest, captured-at, verifier/process, decision note | append-only; evidence cannot be silently replaced |
| `IdentityAuditEvent` | event ID, subject ID, action, prior/new state reference, actor/process, timestamp, reason | append-only; corrections are new events, not destructive edits |

Use value objects for provider namespace, provider entity ID, competition scope, territory scope, locale, and validity interval. A provider entity ID must always be paired with its provider namespace. Do not overload `displayName` as an alias key or identity identifier.

The resolver input should include alias text plus any available provider namespace/entity ID, locale, competition, territory, entity type, and event date. Its result should contain the resolution outcome, optional team ID only for `MATCHED`, and stable diagnostic reason codes. Missing context must not be guessed.

This is a logical contract, not a committed database schema. SQL table names, indexes, ID generation technology, persistence engine, and production migration are deliberately deferred.

## 13. Isolated implementation and test sequence

After the identity evidence policy is approved, implement in this order:

1. Pure immutable value objects and validation; no application wiring.
2. In-memory registry backed only by explicit synthetic fixtures; no CSV loader.
3. Deterministic resolver implementing the four outcomes and fail-closed rules.
4. Append-only audit/evidence behavior and conflict detection.
5. Adapter contract tests using synthetic provider IDs and synthetic competition scopes.
6. Only after these pass, separately propose persistence and legacy read-only inventory tooling.

Suggested package boundary: `com.eason.worldcup.integration.teamidentity`. Tests should live under the matching `src/test/java` package and use the repository's Java 17 and Spring Boot 3.3.5/JUnit test stack, while keeping the identity unit tests independent of Spring context startup.

### Synthetic acceptance matrix

| Case | Synthetic setup | Expected result |
|---|---|---|
| Same entity, multiple verified aliases | two verified aliases point to one team ID | `MATCHED`, same ID |
| Unverified legacy-looking alias | alias has a familiar source label but no evidence | `UNRESOLVED` |
| Same alias, two verified teams in same context | overlapping assertions | `AMBIGUOUS` or registry rejection; never arbitrary selection |
| Provider namespace collision | provider A and B both use external ID `42` | distinct identities; no cross-provider match |
| Provider ID plus display rename | same provider namespace/entity ID, verified continuity | same team ID |
| Conflicting provider identity | same scoped provider ID asserted for incompatible entities | `CONFLICTING_EVIDENCE` |
| Scope isolation | alias verified only for competition A, query in B | `UNRESOLVED` |
| Wildcard alias collision | wildcard alias collides across two teams | no global match |
| Reserve versus senior | similar names, different entity types | distinct IDs |
| Validity interval | alias outside its effective dates | `UNRESOLVED` |
| Revoked evidence | previously verified assertion revoked | no match; audit retained |
| Input row permutation | same fixture records in different insertion orders | byte-for-byte equivalent result |
| Missing optional context | ambiguous alias without competition/territory | fail closed |
| Legacy compatibility | no team ID available to caller | existing name-based flow unchanged; identity module returns unresolved |

All tests must run offline and must assert zero HTTP calls, zero writes to application production data, and no construction or invocation of either Analyzer. No test fixture may be copied from the real legacy CSV until the verification policy is approved.

## 14. Gate before coding

This design can proceed to a pure in-memory implementation only after review confirms: (a) what constitutes authoritative evidence; (b) who or what process may verify/revoke aliases; (c) whether provider IDs are available and trusted per source; and (d) the required scope dimensions. Until then, the next deliverable is review of this schema-neutral contract, not production code or bulk data import.

## 15. Operational verification policy — proposed for owner confirmation

The following conservative defaults close the four policy questions in section 14 without promoting any existing data:

### 15.1 Acceptable evidence

Evidence is acceptable only when it is durable, attributable, and independently reviewable. Preferred order:

1. Official competition, federation, league, or club records that identify the entity.
2. An official provider entity record with a stable provider ID, corroborated against an official competition/club source where practical.
3. Documented manual verification using at least one durable primary source when no stable provider ID exists.

A provider ID is namespace-scoped evidence, not proof by itself that two providers' IDs refer to the same team. Names, translations, abbreviations, search snippets, CSV source labels, source priority, and recent observation alone are insufficient. If evidence is inaccessible, contradictory, or cannot distinguish senior/reserve/youth/women's entities, the alias remains UNVERIFIED or is quarantined.

For each decision retain the exact URL/document or immutable record reference, capture time, content digest where feasible, method, decision note, verifier/process, and the scope and validity interval assessed.

### 15.2 Verification and revocation authority

Only a repository owner-designated identity maintainer may approve, reject, or revoke a production alias assertion. Automated ingestion and provider adapters may propose candidates and report conflicts but may never self-promote an alias to VERIFIED. Every decision must create an append-only audit event. Revocation takes effect immediately for future resolution; historical evidence and prior audit events remain retained. A second-person review is recommended for high-impact bulk changes, but is not required for the isolated synthetic prototype.

### 15.3 Provider trust and identifier handling

Maintain an explicit source allowlist with per-provider status: NOT_ASSESSED, CANDIDATE, TRUSTED_FOR_ENTITY_IDS, or SUSPENDED. Trust is granted per namespace and use case, not to a provider's display names generally. Provider IDs are compared only within the same provider namespace and entity type. ID reuse, reassignment, unexpected disappearance, or contradictory official evidence triggers CONFLICTING_EVIDENCE/quarantine; never silently transfer an existing team ID. Providers without stable IDs may still supply candidate aliases, but require documented manual verification.

### 15.4 Required resolution scope

Every resolution request should supply all context available to the caller: provider namespace/entity ID, entity type, competition, territory, locale, and event date. Missing context must not be inferred. An alias is scoped to the narrowest evidence-supported combination. Competition- or territory-scoped aliases cannot resolve outside that scope. Wildcard/global scope is permitted only with explicit evidence of global uniqueness and a recorded maintainer decision. Validity intervals are evaluated against the match/event date; if that date is unavailable and the alias is time-bounded, resolution fails closed.

### 15.5 Legacy data and activation boundary

All existing `team_name_mappings.csv` rows begin UNVERIFIED, including rows labelled `VERIFIED_ALIAS` or `VERIFIED_SPORTTERY`. No bulk promotion is permitted. A future inventory/import must be read-only first, preserve original rows and provenance, and emit candidates only. Production IDs, alias assignments, model fields, persistence, H2H wiring, and Analyzer use require separate reviewed changes and explicit approval. The in-memory prototype remains synthetic-only.

### 15.6 Decision record

The repository owner has confirmed that they are the sole authorized identity maintainer for approving, rejecting, and revoking production alias assertions. Automated ingestion and provider adapters may propose candidates and report conflicts but may never self-promote an alias to VERIFIED. This approval adopts the conservative defaults in sections 15.1–15.5 as the project's initial operational policy. It does not approve any specific production team ID, alias assignment, legacy CSV promotion, persistence migration, H2H wiring, Analyzer change, or live OddsHarvester collection. All such work remains subject to separate implementation and explicit approval.
