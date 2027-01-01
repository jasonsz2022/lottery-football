# football-data.co.uk H2H source provenance evidence (offline)

## Purpose

This increment adds an offline verification boundary for a signed provenance
attestation associated with one already-obtained football-data.co.uk season CSV.
It builds on the CSV adapter and rolling-window inventory validator. It does not
fetch the publisher archive, write an archive, or connect the result to production
H2H storage.

## What is authenticated

`FootballDataUkH2HSourceEvidenceVerifier` verifies an Ed25519 signature made
by an independently authorized reviewer over a deterministic, length-prefixed
payload containing:

- source ID and exact pinned official season/division CSV URL;
- season and division codes;
- reviewer-declared immutable source-version label;
- capture timestamp;
- SHA-256 of the complete artifact bytes;
- archive reference;
- signer ID.

The verifier recomputes SHA-256 from the supplied bytes and rejects a mismatch.
It then resolves the signer only from an injected trusted-signer registry, checks
the signer's source authorization and capture-time validity interval, and
verifies the signature. Key resolution is based on the attestation's capture
timestamp, not the later wall-clock verification time. A normally retired key
therefore remains eligible only for attestations captured inside its original
validity interval; it cannot validate captures at or after its validity end.
A revoked key is never eligible, including for historical captures, and
revocation fails closed. A replacement key may begin at the predecessor's
revocation timestamp, without waiting for the compromised key's former
validity end. Revocation timestamps outside the key's validity interval are
rejected. A public key embedded in or supplied alongside an attestation is
never trusted. Duplicate signer IDs, unknown signers, out-of-validity capture
times, altered metadata, invalid signatures, non-official URLs and digest
mismatches fail closed.

The signing payload is versioned (`football-data-h2h-attestation-v1`) and uses
UTF-8 fields prefixed with their byte lengths. This avoids delimiter ambiguity
and makes the exact signed representation deterministic.

## Critical trust boundary

This is **reviewer-attested provenance, not publisher authentication**.
football-data.co.uk does not provide a publisher signature in this workflow.
The Ed25519 signature proves that a key already trusted by application policy
approved the stated metadata and artifact digest; it does not prove that the
publisher created the bytes, that the publisher's archive is exhaustive, or
that the declared source version is an official publisher release.

The application-pinned signer registry contains one ACTIVE Ed25519 public key for `football-data.co.uk`, authorized for `ARTIFACT_PROVENANCE` only. `INVENTORY_COVERAGE` and `IDENTITY_MAPPING` are not authorized by this key and require separate explicit approval and a separately reviewed registry change. The configured key fingerprint is `773945508DB768674E82F89C047634268B79FE737238C427EC8CE6948BCC3B54`, with validity interval [2026-12-26T23:00:00Z, 2030-01-01T00:00:00Z). This repository entry records the configured trust root; it does not by itself prove out-of-band reviewer identity approval, custody verification, or approval of any Inventory or identity mapping. Those governance checks and signed evidence remain outstanding. Normal retirement preserves verification of already-captured evidence only until the retired key's exclusive validity end; revocation invalidates the key for all evidence.
Rotation lineage is checked against the predecessor's validity end for normal
retirement and against its explicit revocation timestamp for emergency
revocation. A caller must not be allowed to nominate its own signer key as
trusted. No private key is stored in the repository.

## Version pinning and archive evidence

The signed tuple binds the exact artifact digest to its URL, season/division,
capture time, source-version label and archive reference. Changing any one of
these fields invalidates the signature. The verifier returns an immutable
`VerifiedArtifactEvidence` value identifying the verification kind as
`INDEPENDENT_REVIEWER_SIGNATURE_NOT_PUBLISHER_SIGNATURE`.

The archive reference is an opaque identifier only. This PR does not create the
referenced object, prove that it is durable, enforce retention/immutability, or
provide read-after-write verification. A future archive implementation must
atomically retain the original bytes and signed attestation, verify the stored
bytes after writing, prevent silent replacement, and define access, retention,
backup, and audit controls.

## Intended offline sequence

1. Obtain a source artifact only through a separately authorized process that
   complies with the publisher's current terms.
2. Record its exact official URL, season/division, capture time, version label,
   complete-byte SHA-256 and intended immutable archive reference.
3. Have an authorized reviewer sign the canonical attestation with an
   independently controlled Ed25519 private key.
4. Verify the signature and exact bytes offline against the application-pinned
   trusted-signer registry.
5. Pass the same bytes through `FootballDataUkH2HArtifactAdapter` and the
   declared inventory/window validator. Preserve their existing fail-closed
   semantics and the rolling 24-month interval `[D-24 months, D)`.

Steps 1-3 are operational guidance only; this PR implements step 4 and tests
step 5's existing offline boundary separately. It does not automate source
retrieval, signer enrollment, signing, or archive persistence.

## Explicit exclusions

- No HTTP client, publisher login, scraping, download or live collection.
- No private keys committed. The repository contains one configured public-key trust-root entry; its out-of-band identity/authority approval and custody review remain outstanding.
- No filesystem/object-store archive writer or retention scheduler.
- No production EvidenceStore bean, identity-registry population, historical
  backfill, recommendation enablement or deployment.
- No claim of publisher authenticity or publisher-complete season/division
  inventory.

This stage supplies a cryptographic reviewer-attestation primitive. A later,
separately reviewed stage must establish the operational trust-root lifecycle
and durable archive implementation before this evidence can be considered
for production use.


## Application-pinned registry loading (offline)

The application now loads a versioned JSON trust-root document through
`FootballDataUkH2HTrustedSignerRegistryLoader`. The default location is
`classpath:oddsharvester/football-data-uk-h2h-trusted-signers.json`, and may
be overridden with
`football-data.h2h-trusted-signer-registry.location` to point at another
locally provisioned Spring resource. The committed default document contains schema version 2 and one ACTIVE Ed25519 public key for `football-data.co.uk`, authorized for `ARTIFACT_PROVENANCE` only. The configured fingerprint is `773945508DB768674E82F89C047634268B79FE737238C427EC8CE6948BCC3B54`; its only authorized purpose is `ARTIFACT_PROVENANCE`; `INVENTORY_COVERAGE` and `IDENTITY_MAPPING` remain unauthorized, with validity [2026-12-26T23:00:00Z, 2030-01-01T00:00:00Z). This configuration does not itself establish out-of-band reviewer identity approval or approve any evidence.

The loader accepts only the exact schema fields, parses timestamps as ISO-8601
instants, and delegates fingerprint, source authorization, key lifecycle and
rotation validation to `FootballDataUkH2HTrustedSignerRegistry`. Unknown or
missing fields, unsupported schema versions, malformed timestamps, invalid
key material, fingerprint mismatches and unauthorized sources fail closed.
Only X.509-encoded Ed25519 public keys are represented; private-key fields are
not part of the schema.

Callers may resolve eligible signers using the attestation capture timestamp.
The loader returns no verifier when the registry is empty or no key is eligible.
This loader is not wired to the production H2H EvidenceStore and does not
trigger downloads, archive writes, identity mapping, historical imports,
recommendations, scheduling or deployment. The configured trust-root entry is present in this PR. Its out-of-band identity approval record must still be independently checked before production attestations are relied upon. The PR does not contain signed Inventory coverage or signed identity mappings.
