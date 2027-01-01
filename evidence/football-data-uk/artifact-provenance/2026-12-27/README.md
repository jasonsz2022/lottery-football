# Football-Data UK Artifact Provenance — signed evidence registration package

Status: 66 reviewer-signed Artifact Provenance attestations assembled for repository evidence registration. This package does not change the trusted signer registry and does not activate production import.

## Contents
- `registration/attestations.jsonl`: 66 records matching `FootballDataUkH2HSourceEvidenceVerifier.SignedArtifactAttestation` fields.
- `registration/signatures.jsonl`: original detached signature output from the reviewer workstation.
- `registration/manifest.registration.json`: source manifest with signatureBase64 attached per record; retains payload hashes and raw CSV audit metadata.
- `source-archive/fduk-audit-20261227.zip`: supplied archive containing the 66 raw CSV entries and audit CSV.

## Binding
Each attestation signs the exact `football-data-h2h-attestation-v1` length-prefixed UTF-8 payload: sourceId, sourceUrl, seasonCode, divisionCode, sourceVersion, capturedAt, artifactSha256, archiveReference, signerId (after the protocol version field). The `archiveReference` is an opaque path within the supplied source ZIP. The ZIP is included here so the referenced raw entries can be retained together with these attestations.

## Trust and safety boundaries
- The reviewer signature authenticates the reviewer's attestation, not football-data.co.uk publisher authorship or data truth/completeness.
- The public key must be resolved only from the separately reviewed Trusted Signers Registry. No public key is accepted from this package.
- The private key is not included.
- This package is an evidence registration artifact only. Inventory Coverage and Identity Mapping remain separate signed evidence gates. Production ingestion and production writes remain disabled/fail-closed.
