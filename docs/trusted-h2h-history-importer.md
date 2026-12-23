# Trusted H2H history importer (offline contract)

## Scope

`TrustedH2HHistoryImporter` is a pure, offline-capable boundary that turns a fully retained source-page transcript into a `WindowManifest`, per-fixture result evidence, and the retained page evidence referenced by the transcript digest. It does not fetch a source, write an EvidenceStore, populate the identity registry, backfill production history, schedule collection, or deploy anything.

The required interval for a current fixture dated D is the rolling 24-calendar-month interval `[D minus 24 months, D)`. The competition and oriented home/away IDs are part of the exact query scope.

## Trust inputs

- `SourcePolicy` is an allow-list entry owned by a reviewed source adapter. Its source ID, immutable/API version, enumerator version, and verifier identity must not be derived from the import request.
- `SourceResult.sourceFixtureId` and `sourceRecordId` preserve source-native fixture and record identifiers; `fixtureId` and its competition/team fields are canonical application IDs. `FixtureIdentityVerifier` receives the source fixture ID explicitly and must resolve source/provider fixture, competition, and team identities to those canonical IDs. The importer rejects a result unless this injected verifier approves the exact fixture binding and competition/team identity.
- Each page carries its exact request cursor, next cursor, page number, terminal marker, reported total, parsed records, and original raw response payload.
- Each parsed result carries its raw JSON record payload. The importer parses both the retained page and each record with strict duplicate-key detection, then requires a one-to-one structural match against the page's top-level `results` array. A substring elsewhere in the page is not sufficient.

The structural binding proves that each retained raw record is an actual, unique member of the exact page's `results` array; it does not independently interpret source-specific field semantics. The reviewed adapter remains responsible for faithfully mapping every parsed field (including fixture identity, date, and score) from that matched JSON object, and its source-specific parser must have dedicated fixtures and regression tests.

The verifier callback and source policy are trusted dependencies, not cryptographic proof supplied by the caller. A production adapter must authenticate the source, pin its API/schema version, validate provider IDs against independently curated identity evidence, and construct the policy only after those checks. This PR intentionally does not provide that live adapter.

## Enumeration checks

Import is rejected unless all of the following hold:

- Pages are numbered consecutively from one and arrive in page order.
- The first request cursor is null; each subsequent request cursor exactly equals the preceding page's next cursor.
- A non-terminal page has a non-blank next cursor different from its request cursor; a next cursor may not be reused anywhere earlier in the same enumeration.
- Exactly the final page is terminal and a terminal page has no next cursor.
- Source ID, source version, exact competition/team/window query scope, and reported total remain constant across pages.
- The number of unique fixture IDs equals the source-reported total; duplicate fixture IDs and duplicate source record IDs are rejected.
- The retained response is valid JSON with a top-level `results` array; its array length exactly equals the adapter's parsed-result count, and every parsed record matches one previously unconsumed array element structurally. Unparsed page records, detached records, malformed JSON, duplicate object keys, and non-object result payloads are rejected. JSON whitespace and object-member order do not affect structural equality.
- Every result has a complete identity, a non-negative score, belongs to the exact competition and unordered team pair, and falls inside the 24-month half-open window.
- The enumeration start/completion timestamps are present and non-decreasing.

The importer retains the raw page payloads and their individual SHA-256 values. The ordered page-sequence digest binds a versioned transcript in which every field (including nullable cursors) is UTF-8 byte-length-prefixed, so delimiter characters inside cursor values cannot create field-boundary ambiguity. It binds page count, page number, request/next cursor, terminal flag, reported total, and raw page digest. The snapshot digest binds the length-delimited ordered raw page payloads. These hashes provide integrity binding only; they do not authenticate the publisher or prove that the publisher's own total is truthful.

## Fail-closed behavior and limits

Missing pages, cursor gaps/repeats (including cross-page cycles), incorrect page order, absent terminal page, a page after terminal, source/version/scope changes, total mismatches, duplicate IDs, invalid or ambiguous JSON, parsed/page result-count mismatches, structurally detached or unparsed result payloads, unresolved identities, malformed results, and invalid times all reject the entire import. No partial manifest is returned.

An empty result set is valid only when at least one source page explicitly terminates, reports total zero, and the source adapter has authenticated the source and query. The retained terminal page is still required.

The returned manifest is suitable for the existing `VerifiedH2HHistoryEvidence` validator, but it is not persisted. A separately reviewed store implementation must atomically retain the manifest, all result evidence, and every raw page payload addressed by the digest. It must also provide an independent reviewer procedure and source-specific pagination semantics. Do not treat the returned `VERIFIED` marker as permission to write production data without those controls.


## Offline EvidenceStore bridge

A successful `TrustedH2HHistoryImporter.importWindow(...)` now returns an immutable
`ImportResult` that directly implements
`VerifiedH2HHistoryEvidence.EvidenceStore`. This removes the need for callers
to manually copy the manifest and fixture-result map into an anonymous store,
which could otherwise accidentally detach the validated transcript from the
records consumed by the validator.

The `ImportResult` constructor is private to the importer. A caller cannot
construct this trusted store from arbitrary request-supplied manifests or
fixture records. Its lookup methods return the manifest only for an exact
current-fixture, competition, oriented home/away pair, and half-open date-window
match; fixture lookups return only records in the immutable imported result.
Unknown fixture IDs and mismatched windows return empty.

Offline verification can therefore pass the import result directly to
`new VerifiedH2HHistoryEvidence(importResult)`. The regression test exercises
that full path and confirms that the verified validator returns the imported
scores rather than caller-supplied scores, while mismatched windows and
identities do not resolve.

This is an in-memory bridge for isolated tests and controlled offline workflows.
It is not a durable EvidenceStore, does not register a Spring production bean,
does not change the fail-closed default store, and does not enable live source
collection, historical backfill, archive writes, scheduling, or deployment.
A production implementation still requires separately reviewed source
authentication/version pinning, durable retention, operational access controls,
and identity evidence before it can replace the safe default.
