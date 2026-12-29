# Football-Data UK 2026-12-29 reviewer-signed artifact provenance evidence

Status: signed reviewer attestations prepared for repository registration. This package contains 12 detached Ed25519 reviewer signatures and the corresponding source artifacts.

## Scope
- Full source archive: `source-archive/fduk-audit-20261229.zip` (22 CSV divisions, retained byte-for-byte).
- Newly signed artifacts: 12 changed CSV artifacts for season `2627`.
- Unchanged divisions excluded from re-signing: `D1, D2, F1, F2, G1, I1, N1, SP1, SP2, T1`; these remain covered by the previous signed evidence package for `2026-12-27`.
- Payloads: `payloads/2627-*.bin`.
- Registration material: `registration/manifest.registration.json`, `registration/attestations.jsonl`, and `registration/signatures.jsonl`.

## Capture-time interpretation
The reviewer confirmed that the source CSV files' original last-modified timestamps were preserved when the source archive was packaged. The ZIP entry timestamps were interpreted as Asia/Shanghai local time (UTC+08:00) and normalized to UTC for `capturedAt` and Java `Instant.toString()` signing compatibility. This records the reviewer's timestamp interpretation; it is not an independent timestamp authority or publisher-signed timestamp.

## Signature protocol and trust scope
Each `.bin` file is the exact `football-data-h2h-attestation-v1` length-prefixed UTF-8 payload expected by `FootballDataUkH2HSourceEvidenceVerifier.signingPayload`. Field order: version, sourceId, sourceUrl, seasonCode, divisionCode, sourceVersion, capturedAt, artifactSha256, archiveReference, signerId.

All 12 detached Ed25519 signatures were independently verified against the public key provisioned in the PR #93 trusted signer registry for signer `project-owner-reviewer` (key ID `project-owner-ed25519-20261227`). The authorized purpose remains `ARTIFACT_PROVENANCE` only.

These signatures authenticate the reviewer's attestation over the listed metadata and artifact digest. They are not football-data.co.uk publisher signatures and do not establish publisher identity, official provenance, correctness, or completeness beyond the reviewed byte/digest binding. They do not authorize inventory coverage, identity mapping, or production import.

## Private-key handling
The reviewer's private key is not included. It remained on the reviewer's workstation; only detached signatures and public evidence are present.

## Integrity
`SHA256SUMS` contains SHA-256 digests for every package file except `SHA256SUMS` itself. The source archive and each signed CSV artifact are retained as supplied.
