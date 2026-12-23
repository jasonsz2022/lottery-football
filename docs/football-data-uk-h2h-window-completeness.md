# Football-data.co.uk rolling H2H artifact-window validation

## Scope

This offline validator checks that a caller-supplied artifact set covers the full
Cartesian product of an explicitly reviewed division inventory and every football-data
season overlapping the requested half-open date window. It verifies each artifact
through the existing CSV adapter (official URL pinning, SHA-256, UTF-8, season/date,
division, row and duplicate checks), aggregates rows, and rejects cross-artifact
duplicate matches.

Season code `YYYY` denotes the season beginning on 1 August of `YYYY-1`.
The required season set is derived from the requested date interval; divisions are
provided by an explicit, independently reviewed inventory attestation.

## Important trust limitation

A successful result has status
`DECLARED_INVENTORY_COVERED_NOT_PUBLISHER_ATTESTED` and
`publisherCompletenessVerified=false`. This means every declared season/division
artifact was supplied and passed offline validation. It does **not** prove that the
division inventory lists every relevant competition, that the publisher archive has
no omissions, or that the files were authenticated by the publisher.

The inventory evidence reference and verifier are retained as review provenance, not
cryptographic publisher authentication. No result from this validator may by itself
be promoted to a production `WindowManifest` or trusted H2H evidence store.

## Fail-closed behavior

The validator rejects invalid windows, empty or duplicate division inventories,
missing, duplicate or unexpected artifacts, artifact SHA mismatch, malformed CSV,
and duplicate semantic matches across artifacts. The 24-month production window
remains `[D-24 months, D)`; this validator accepts explicit bounds and does not
change that contract.

## Explicitly out of scope

No network access, download, publisher authentication, season/division discovery,
canonical identity registration, historical backfill, archive writes, scheduler,
production EvidenceStore wiring, live collection or deployment is performed.
