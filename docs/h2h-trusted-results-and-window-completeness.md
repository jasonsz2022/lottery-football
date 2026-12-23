# H2H trusted historical results and 24-month completeness boundary

## Purpose

This change introduces a server-side evidence contract for historical H2H results and for proving that the rolling 24-month direct-meeting set is complete. It does not declare the existing historical CSV or a caller-supplied request list trusted.

## Result evidence contract

Each historical fixture result must be backed by a server-owned `FixtureResultEvidence` record containing:

- exact source fixture ID, competition ID, date and oriented home/away team IDs;
- non-negative home and away scores;
- source ID and source record ID;
- SHA-256 of the retained source payload;
- explicit VERIFIED status, verifier identity and verification timestamp.

The service discards request-supplied scores and constructs classifier inputs from the verified server-side scores. The caller's fixture identity must agree with the evidence, including home/away orientation.

A SHA-256 digest proves payload integrity only; it does not prove publisher authenticity. A production EvidenceStore must independently authenticate/curate its source records and preserve the referenced payload. It must never promote a caller-supplied value to VERIFIED.

## Rolling 24-month completeness contract

For current fixture date D, the required interval is [D minus 24 calendar months, D). The server-side `WindowManifest` binds current fixture, competition, oriented team pair, exact interval, independently enumerated expected fixture IDs, observed fixture IDs, source snapshot SHA-256, VERIFIED status, attestor and attestation time.

Validation fails closed if:
- manifest is missing, pending, untrusted or scoped to another fixture/window;
- expected and observed fixture ID sets differ, contain blanks or duplicates; an independently attested empty/empty set is valid and represents a verified absence of direct meetings;
- request history does not exactly equal the attested fixture set;
- any result evidence is missing, unverified, malformed, outside the interval, or has conflicting identity/orientation;
- the evidence store throws or returns a null Optional; these provider failures return `H2H_EVIDENCE_STORE_UNAVAILABLE` and do not proceed to archive quote lookup.

The manifest is an attestation contract, not an algorithm that can discover omitted matches by itself. The future production EvidenceStore must document how the upstream source enumerates all direct meetings and how the snapshot is independently verified.

## Safe default and rollout boundary

`FailClosedH2HHistoryEvidenceStore` intentionally returns no evidence. Consequently H2H historical analysis remains unavailable until a separately reviewed server-owned store is supplied. This is safer than treating the legacy CSV or request body as authoritative.

No production source is seeded, no historical data is backfilled, and no collection, scheduler, archive write, deployment or production integration is enabled by this change.
