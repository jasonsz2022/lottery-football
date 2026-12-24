# Trusted signer registry governance (offline, schema v1)

## Purpose and safe default

`FootballDataUkH2HTrustedSignerRegistry` defines the application-pinned trust-root contract for the independent reviewer signatures verified by `FootballDataUkH2HSourceEvidenceVerifier`. The registry schema version is explicitly `1`. The only bundled/default registry is empty: it contains no signer, public key, or private key and therefore cannot verify any attestation. An empty registry must fail closed when passed to the verifier.

This PR defines validation and lifecycle semantics only. It does not enroll a real signer, populate a production registry, or change the current production EvidenceStore configuration.

## Entry contract

Each key entry binds:

- stable reviewer `signerId` and unique key-version `keyId`;
- Ed25519 X.509 SubjectPublicKeyInfo bytes in Base64;
- SHA-256 fingerprint recomputed from those decoded DER bytes;
- an explicit set of authorized source IDs;
- a half-open key validity interval `[validFromInclusive, validToExclusive)`;
- lifecycle status `ACTIVE`, `RETIRED`, or `REVOKED`;
- mandatory `revokedAt` for revoked keys and no revocation timestamp for other states;
- optional `supersedesKeyId` lineage for key rotation.

The verifier continues to trust only keys injected from application policy. An attestation cannot nominate a key, alter authorization, or change registry state.

## Validation and fail-closed rules

- Unsupported schema versions are rejected.
- Key IDs must be unique; a reviewer may have at most one active key.
- Public-key fingerprints must match the actual decoded X.509 DER bytes.
- The only permitted source authorization in this H2H registry is `football-data.co.uk`. Unknown/other source IDs are rejected rather than ignored.
- A key interval must be non-empty. Non-revoked key versions for the same reviewer cannot overlap.
- A revoked key requires a revocation timestamp and is never emitted as a trusted signer, even for a historical capture timestamp.
- A retired key cannot validate captures at or after its exclusive `validToExclusive` boundary, but it remains eligible for attestations captured inside its original validity interval. The retirement boundary is represented by that exclusive end timestamp.
- Rotation lineage must point to a different key version for the same reviewer. Non-revoked predecessor/successor validity intervals must not overlap; an emergency successor to a revoked predecessor may begin at or after the predecessor's `revokedAt` timestamp.
- Projection is resolved against the attestation's `capturedAt`, not the later wall-clock verification time. Only source-authorized, non-revoked keys whose validity interval contains `capturedAt` are projected to the existing verifier trust input. This permits historical verification after normal retirement while preserving fail-closed revocation.
- Empty, expired, revoked, retired-out-of-window, unauthorized, malformed, or ambiguous trust state never degrades into permissive verification.

The capture-time signer projection is intentionally narrow and is not an enrollment or registry mutation API.

## Rotation and revocation operations

A future separately reviewed trust-root change should:
1. identify the reviewer through an independently verified administrative process;
2. assign a new immutable key ID and verify the new public-key fingerprint out of band;
3. add the successor key with the exact source authorization, starting at or after the retired predecessor's exclusive validity end or, for emergency revocation, at or after the predecessor's `revokedAt`;
4. mark the predecessor retired and link the successor through `supersedesKeyId`;
5. review the resulting registry diff and test the old/new boundary before deployment.

For compromise or loss, a separate reviewed change must mark the affected key `REVOKED` with a revocation timestamp. Revocation is fail-closed: a revoked key is not trusted for any attestation, including one whose capture timestamp predates revocation. Reinstatement requires a new key ID and a new independent review, not editing the old key back to active.

No real signer identity, public key, private key, enrollment procedure, or operational secret is included in this PR.

## Scope boundary

This registry authenticates only the independent reviewer's attestation over the exact artifact digest and metadata. It is not a football-data.co.uk publisher signature and does not establish publisher authenticity, source completeness, archive durability, or correctness of the reviewed data.

The existing rolling H2H interval remains `[D-24 months, D)`. This PR does not download or scrape source files, write or retain archives, populate canonical fixture/team identity mappings, create a production EvidenceStore, import history, enable recommendations, activate schedulers, or deploy anything.
