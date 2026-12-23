# Trusted H2H history importer (offline contract)

## Scope

`TrustedH2HHistoryImporter` is a pure, offline-capable boundary that turns a fully retained source-page transcript into a `WindowManifest`, per-fixture result evidence, and the retained page evidence referenced by the transcript digest. It does not fetch a source, write an EvidenceStore, populate the identity registry, backfill production history, schedule collection, or deploy anything.

The required interval for a current fixture dated D is the rolling 24-calendar-month interval `[D minus 24 months, D)`. The competition and oriented home/away IDs are part of the exact query scope.

## Trust inputs

- `SourcePolicy` is an allow-list entry owned by a reviewed source adapter. Its source ID, immutable/API version, enumerator version, and verifier identity must not be derived from the import request.
- `SourceResult.sourceFixtureId` and `sourceRecordId` preserve source-native fixture and record identifiers; `fixtureId` and its competition/team fields are canonical application IDs. `FixtureIdentityVerifier` receives the source fixture ID explicitly and must resolve source/provider fixture, competition, and team identities to those canonical IDs. The importer rejects a result unless this injected verifier approves the exact fixture binding and competition/team identity.
- Each page carries its exact request cursor, next cursor, page number, terminal marker, reported total, parsed records, and original raw response payload.
- Each parsed result carries the exact raw record payload. The importer requires that raw record payload to occur in the retained page payload before hashing it as result evidence.

The verifier callback and source policy are trusted dependencies, not cryptographic proof supplied by the caller. A production adapter must authenticate the source, pin its API/schema version, validate provider IDs against independently curated identity evidence, and construct the policy only after those checks. This PR intentionally does not provide that live adapter.

## Enumeration checks

Import is rejected unless all of the following hold:

- Pages are numbered consecutively from one and arrive in page order.
- The first request cursor is null; each subsequent request cursor exactly equals the preceding page's next cursor.
- A non-terminal page has a non-blank next cursor different from its request cursor; a next cursor may not be reused anywhere earlier in the same enumeration.
- Exactly the final page is terminal and a terminal page has no next cursor.
- Source ID, source version, exact competition/team/window query scope, and reported total remain constant across pages.
- The number of unique fixture IDs equals the source-reported total; duplicate fixture IDs and duplicate source record IDs are rejected.
- Every result has a complete identity, a non-negative score, belongs to the exact competition and unordered team pair, and falls inside the 24-month half-open window.
- The enumeration start/completion timestamps are present and non-decreasing.

The importer retains the raw page payloads and their individual SHA-256 values. The ordered page-sequence digest binds a versioned transcript in which every field (including nullable cursors) is UTF-8 byte-length-prefixed, so delimiter characters inside cursor values cannot create field-boundary ambiguity. It binds page count, page number, request/next cursor, terminal flag, reported total, and raw page digest. The snapshot digest binds the length-delimited ordered raw page payloads. These hashes provide integrity binding only; they do not authenticate the publisher or prove that the publisher's own total is truthful.

## Fail-closed behavior and limits

Missing pages, cursor gaps/repeats (including cross-page cycles), incorrect page order, absent terminal page, a page after terminal, source/version/scope changes, total mismatches, duplicate IDs, detached result payloads, unresolved identities, malformed results, and invalid times all reject the entire import. No partial manifest is returned.

An empty result set is valid only when at least one source page explicitly terminates, reports total zero, and the source adapter has authenticated the source and query. The retained terminal page is still required.

The returned manifest is suitable for the existing `VerifiedH2HHistoryEvidence` validator, but it is not persisted. A separately reviewed store implementation must atomically retain the manifest, all result evidence, and every raw page payload addressed by the digest. It must also provide an independent reviewer procedure and source-specific pagination semantics. Do not treat the returned `VERIFIED` marker as permission to write production data without those controls.
