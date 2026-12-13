# Team identity persistence and legacy CSV read-only inventory design

## Status and safety boundary

Design and implementation proposal only. This document does not select or introduce a production persistence engine, import CSV rows, create production team IDs, verify aliases, change either Analyzer, wire H2H, or activate live OddsHarvester collection.

The only authorized first implementation slice is a deterministic, offline, read-only inventory of the legacy mapping CSV. The inventory may read the input and write a separate report to an explicitly supplied destination. It must never rewrite, normalize in place, sort, truncate, or otherwise mutate the source file. All imported rows remain `UNVERIFIED`, including rows whose legacy `source` value says `VERIFIED_ALIAS` or `VERIFIED_SPORTTERY`.

The repository owner remains the sole identity maintainer for any later production verification, rejection, or revocation decision.

## 1. Read-only baseline captured from the PR D branch

Source: `src/main/resources/data/team_name_mappings.csv` at the PR D development branch, blob SHA `e5a82caf6642d25922efb380be92d6d8924e648a`. The test fixture was inspected separately at `src/test/resources/data/team_name_mappings.csv`, blob SHA `62784331cc2d138ab0fab31e1f9298a5ee94ec18`.

| Metric | Production resource | Test fixture |
|---|---:|---:|
| Data rows | 24,564 | 762 |
| Distinct competition values | 23 | 3 |
| Distinct standard names | 8,578 | 442 |
| Distinct alias names (raw exact values) | 10,235 | 747 |
| Wildcard competition rows (`*`) | 10,204 | 756 |
| Rows with blank `last_seen_date` | 144 | 0 |
| Rows labelled `VERIFIED_*` in `source` | 3,654 | 96 |
| Exact duplicate groups by competition + NFKC/lowercase alias | 0 | 11 |
| Alias groups mapping to multiple standard names across all scopes | 507 | 7 |

Production `source` counts: HISTORICAL_MATCHES 18,305; HISTORICAL_ODDS 1,437; INFERRED_DUPLICATE 326; MANUAL 842; VERIFIED_ALIAS 1,436; VERIFIED_SPORTTERY 2,218.

Production `alias_type` counts: STANDARD 20,553; EN 3,558; ZH 405; ABBREVIATION 48.

These are structural inventory metrics, not identity conclusions. In particular:
- The 3,654 legacy VERIFIED-labelled rows are still all UNVERIFIED under the approved evidence policy.
- A wildcard competition is not evidence of global uniqueness.
- A normalized alias mapping to multiple standard names is a review signal, not permission to choose one.
- Zero exact duplicate groups in the production file does not mean the file is collision-free; cross-scope and semantic collisions need separate evidence-based review.
- The test fixture intentionally contains duplicate/collision examples and must remain a test fixture, not an import source.

## 2. Read-only inventory tool contract

### Inputs

- Required explicit path to one CSV input; no implicit production default.
- Optional explicit report destination outside the input path.
- UTF-8 input with optional BOM; RFC 4180 quoting; preserve original field text.
- Expected header columns: `competition,standard_team_name,alias_team_name,alias_type,source,last_seen_date`.
- Reject malformed CSV, duplicate/missing required headers, invalid row widths, and unreadable input with a non-zero result. Never silently skip malformed rows.

### Per-row output

Each row receives a deterministic row fingerprint computed from the original logical CSV record bytes (SHA-256), plus:
- original row number and all six original field values;
- `importDisposition=UNVERIFIED_CANDIDATE` for every row;
- flags for blank fields, wildcard scope, legacy VERIFIED-labelled source, inferred source, and invalid/unparseable date;
- normalized comparison keys used for diagnostics only (NFKC + trim + locale-independent lowercase); these keys are not identity keys and are never written back to the source;
- duplicate/collision group identifiers and diagnostic reason codes.

The report must not create a team ID, alias assertion ID, evidence record, verification event, or resolver-ready registry row.

### Deterministic diagnostics

At minimum emit separate counts and row references for:
1. Exact duplicate records.
2. Same competition + normalized alias associated with multiple standard names.
3. Same normalized alias associated with multiple standard names across competitions.
4. Same normalized alias associated with multiple competitions or wildcard and specific scopes.
5. Legacy source labels containing `VERIFIED` but lacking the required per-row evidence/verifier/decision metadata (all such legacy rows).
6. `INFERRED_DUPLICATE` candidates.
7. Blank or invalid `last_seen_date`.
8. Blank required fields, malformed rows, and unknown source/alias-type values.

Do not collapse or auto-resolve any group. A group is a diagnostic work item only. Preserve all row references so a maintainer can inspect the original records.

### Output and exit behavior

- Machine-readable UTF-8 JSON report with schema version, input path label, input SHA-256, input byte count, row count, tool version, deterministic diagnostics, and row-level findings.
- Optional CSV findings export for spreadsheet review; JSON remains the canonical complete report.
- Stable ordering by diagnostic code, source row number, and row fingerprint.
- Exit code 0 when the file is structurally valid, even if conflicts exist; a distinct non-zero code for invalid input or report-write failure. Findings must never be mistaken for verification success.
- Report destination must not equal, alias, or resolve to the input path. Refuse symlink/hardlink aliases where the runtime can establish them. Never overwrite an existing report unless an explicit future overwrite option is separately approved.

## 3. Proposed persistence-neutral registry model

Keep the domain contract independent of a chosen database. A later persistence implementation should map these logical aggregates to relational storage or another reviewed durable store without changing resolver semantics.

| Logical entity | Required data | Write and integrity rules |
|---|---|---|
| Team identity | opaque team ID, entity type, lifecycle status, creation metadata | Unique immutable ID; never derive from names; retired IDs never reused |
| Alias assertion | opaque assertion ID, team ID, alias text, provider namespace/entity ID pair, locale, competition/territory scope, validity interval, verification state | Only explicit maintainer decisions may set VERIFIED; overlapping conflicting assignments are rejected or quarantined |
| Identity evidence | evidence ID/type, durable reference, captured-at, digest where feasible, verifier/process, method, decision note | Append-only; evidence referenced by a verified assertion must remain available |
| Identity audit event | event ID, subject, action, prior/new state reference, actor, timestamp, reason | Append-only; revocation is a new event and immediately excludes the assertion from future resolution |
| Provider namespace policy | namespace, entity-type scope, trust status, effective interval, decision evidence | Trust is per namespace/use case; provider IDs never compare across namespaces |

Required persistence invariants:
- Unique opaque IDs and foreign-key integrity.
- Provider namespace and provider entity ID are either both present or both absent.
- Provider ID uniqueness is scoped by provider namespace and entity type, with overlapping reuse/reassignment surfaced for review.
- Verified assertions require durable evidence and an attributable maintainer decision.
- Revoked/rejected assertions cannot resolve; expired assertions cannot resolve outside their interval.
- Evidence and audit history cannot be silently updated or deleted through normal application operations.
- Registry reads and writes must be transactional at the decision boundary; audit event and state transition commit atomically.
- No wildcard/global alias may resolve unless the evidence and explicit maintainer decision support global uniqueness.

No SQL dialect, database engine, table DDL, migration, repository interface, Spring wiring, or production storage location is selected in this design. Those require a separate implementation proposal and approval.

## 4. Implementation sequence and acceptance gates

1. Add a pure Java 17 CSV inventory parser/validator and deterministic diagnostic model. No Spring context, network, database, Analyzer, or registry write dependency.
2. Add synthetic-only tests for BOM/UTF-8, quoted commas/quotes/newlines, stable row fingerprints, exact duplicates, cross-standard collisions, wildcard scope, legacy VERIFIED labels, malformed rows, and source-file immutability.
3. Add an offline fixture test against a copied/synthetic fixture, not the production resource as an import target. A report-only integration test may read the checked-in CSV and assert structural counts, but must never write beside or modify it.
4. Run focused identity tests and the full Maven regression in GitHub Actions.
5. Only after CI succeeds, request the user to pull the branch for local validation.
6. Review the generated report with the owner. No candidate becomes VERIFIED by passing inventory.
7. Propose persistence implementation separately; no production migration until explicitly approved.

## 5. Explicitly excluded

- No production team ID assignment or alias verification/rejection/revocation.
- No CSV promotion, rewrite, sort, cleanup, or replacement.
- No persistence engine selection or production schema migration.
- No model fields, MatchSchedule/HistoricalMatch changes, H2H adapter, Spring/runtime wiring, or Analyzer changes.
- No live API/provider access and no real OddsHarvester collection.
- No changes to the two agreed bookmaker movement decision principles.

## 6. Acceptance checklist for the inventory slice

- [ ] Input is explicit and opened read-only.
- [ ] Source SHA-256 and byte count are recorded.
- [ ] Every valid input row is represented exactly once in row-level output.
- [ ] Every row is labelled UNVERIFIED candidate; no resolver-ready record is emitted.
- [ ] Duplicate and collision diagnostics are deterministic and never auto-resolved.
- [ ] Malformed input fails closed without partial-success reporting.
- [ ] Report path cannot overwrite or alias the source.
- [ ] Tests prove the source bytes are unchanged.
- [ ] Focused and full Maven GitHub Actions pass.


## 7. Initial implementation slice (PR #23)

The first implementation commit adds `TeamIdentityCsvInventory`, an explicit-input Java 17 command-line inventory. It reads UTF-8/BOM CSV, validates the six-column header and record widths, handles quoted commas/quotes/embedded newlines, computes input and row SHA-256 fingerprints, and writes a new JSON report with `CREATE_NEW` semantics. Existing report files and input/report path aliases are rejected. Every row is labelled `UNVERIFIED_CANDIDATE`; no registry entities or verification decisions are created.

The initial JUnit suite covers BOM and quoted fields, embedded newlines, legacy VERIFIED labels remaining unverified, wildcard scope diagnostics, duplicate and cross-competition collision groups, malformed widths/quotes, report overwrite and input-alias protection, input digest reporting, and invalid UTF-8.

The focused and full Maven workflows are configured to run for pull requests targeting the PR D development branch. CI results, not local assumptions, determine acceptance.
