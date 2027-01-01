# H2H trusted signer governance (configured trust root; production admission pending)

## Status and scope

This document defines the minimum governance controls for the football-data.co.uk H2H reviewer-signer registry. The application currently pins one ACTIVE Ed25519 public key for `ARTIFACT_PROVENANCE` only, with `INVENTORY_COVERAGE` and `IDENTITY_MAPPING` deliberately not authorized, and with fingerprint `773945508DB768674E82F89C047634268B79FE737238C427EC8CE6948BCC3B54` and validity interval [2026-12-26T23:00:00Z, 2030-01-01T00:00:00Z). This is a configured trust-root entry, not proof that out-of-band identity/authority approval, key-custody review, or evidence review has been completed. Those external checks remain outstanding, and no production Inventory or identity mappings are approved by this entry. This document does not authorize production evidence ingestion.

The signature being governed is an independent reviewer attestation over an
artifact digest and provenance metadata. It is not a football-data.co.uk
publisher signature and must never be described as publisher authentication.

## Separation of duties

The configured key is limited to artifact-provenance verification. The user's stated designation does not authorize this key for Inventory Coverage or Identity Mapping. Those purposes remain unavailable until separately approved and evidenced. The configured key must have its enrollment evidence checked against the reviewer's independently retained approval record before production use. Any future key addition, replacement, scope change, or validity change must identify and evidence these distinct responsibilities:

1. Requester / source operator — supplies the artifact and proposed provenance
   record. This role cannot nominate its own key as trusted.
2. Reviewer — independently checks the artifact bytes, exact official source
   URL, season/division, capture timestamp, source-version label and archive
   reference, then signs the canonical attestation.
3. Trust-root approver — verifies the reviewer's identity and authority,
   checks the public-key fingerprint through an independent channel, approves
   source scope and validity dates, and authorizes the registry change.
4. Repository reviewer — reviews the registry diff and evidence before the
   change can be merged. The requester must not self-approve the trust-root
   change.

For a small personal-use project where full organizational separation is not
available, the evidence must explicitly disclose the role overlap. A key
cannot become trusted merely because the repository owner added it.

## Enrollment evidence required for each key

A proposed registry entry must be accompanied by a review record retained
outside the public repository, containing at least:

- reviewer identity and a verifiable basis for authorization;
- the Ed25519 public-key fingerprint (SHA-256 of DER-encoded X.509 bytes),
  confirmed out-of-band with the reviewer;
- key ID, signer ID, exact authorized source IDs and the narrowly approved purpose(s); each additional purpose (`INVENTORY_COVERAGE`, `IDENTITY_MAPPING`, or `ROW_COVERAGE`) requires separate explicit approval and a separately reviewed registry change;
- inclusive start and exclusive end of the key validity interval;
- key generation date, generation method and custody location;
- confirmation that the private key is not present in source control, CI
  variables, logs, artifacts or shared project folders;
- the approving party, approval date and repository change reference;
- emergency contact / revocation owner and a documented response path.

Only public X.509 Ed25519 material and its fingerprint belong in the registry.
Never commit private keys, seed phrases, passwords, recovery material or
unredacted custody instructions.

## Private-key custody

The reviewer retains exclusive control of the signing private key. Store it in
an encrypted, access-controlled location appropriate to the reviewer's
environment, protect backups to the same standard, and avoid exporting it to
the application host or CI. Signing should occur in a controlled offline
review step. Do not put private key material in GitHub Actions secrets merely
to make automated signing convenient. If the private key is suspected exposed,
treat it as compromised and revoke it; do not merely retire it.

## Lifecycle rules

- ACTIVE: may sign attestations captured within
  [validFromInclusive, validToExclusive) and within its authorized source scope.
- RETIRED: no longer signs new evidence, but may verify historical attestations
  whose capture time is inside its original validity interval.
- REVOKED: never verifies any evidence, including historical evidence.
  Revocation is fail-closed and must not be represented as normal retirement.
- Rotation: a successor must use the same signer identity, name the predecessor
  key ID, and begin no earlier than the predecessor's exclusive validity end
  (normal retirement) or explicit revocation timestamp (emergency revocation).
  Do not overlap validity intervals.
- Expiry: validity end is exclusive. An attestation captured exactly at
  validToExclusive is not eligible for the predecessor key.
- Scope: grant only the exact source IDs required. Never use wildcard or
  caller-selected source authorization.

The registry loader and trusted-signer registry enforce structural and
cryptographic boundaries. Governance evidence and human approval remain
external controls; passing code validation does not prove that a reviewer is
legitimate or that the approval process occurred.

## Emergency revocation procedure

1. Stop accepting new attestations from the suspected key.
2. Preserve the incident record and relevant audit evidence without exposing
   private material.
3. Have the trust-root approver confirm the key ID and effective revocation
   timestamp through an independent channel.
4. Propose a separately reviewed registry change marking the key REVOKED and,
   where appropriate, adding a successor whose validity begins at the
   revocation boundary.
5. Re-run offline tests and inspect the exact registry diff. Do not silently
   rewrite historical evidence or downgrade the key to RETIRED.
6. Keep production ingestion disabled until the separate production-readiness
   review is complete.

## Required pre-merge review checklist for a future trust-root change

- [ ] Identity and authority evidence reviewed; no self-enrollment.
- [ ] Public-key fingerprint independently confirmed.
- [ ] Exact source allowlist and validity interval justified.
- [ ] Private-key custody and recovery/revocation owner documented.
- [ ] Rotation predecessor and handoff boundary verified, if applicable.
- [ ] No private key or secret material in the diff or CI output.
- [ ] Offline tests cover capture-time boundaries, retirement, revocation and
      rotation using generated test-only keys.
- [ ] Default empty-registry behavior remains covered.
- [ ] Review confirms the change does not enable collection, archive writes,
      identity mapping, historical backfill, scheduling, recommendations or
      deployment.

## Explicitly out of scope

This governance document does not independently establish reviewer identity or authority, complete out-of-band fingerprint approval, or approve any signed evidence. The application already contains the configured public-key entry described above, but this document does not complete its external enrollment checks. It does not download source data, write an archive, instantiate a production EvidenceStore, populate the Inventory or identity registry, run historical backfill, activate a scheduler, enable recommendations or deploy anything.
The formal H2H observation interval remains the rolling 24-month half-open
window [D-24 months, D).
