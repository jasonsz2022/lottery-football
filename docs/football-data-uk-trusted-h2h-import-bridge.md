# Offline football-data.co.uk to trusted H2H importer bridge

This bridge is an offline integration test boundary between
`FootballDataUkH2HArtifactAdapter` and `TrustedH2HHistoryImporter`. It does not
make football-data.co.uk an authenticated, complete-window production source.

## Flow exercised

1. Supply one explicitly pinned season/division CSV artifact and its independently
   recorded SHA-256 to the existing adapter.
2. Parse only rows in the importer's rolling 24-month half-open window
   `[currentFixtureDate.minusMonths(24), currentFixtureDate)`.
3. Project a parsed row only through an explicit canonical fixture/competition/team
   binding that repeats the source date, oriented team names and score.
4. Retain the complete original CSV bytes, artifact digest, source metadata and exact
   source row projection in the page payload.
5. Pass that payload and the exact projected `SourceResult` through a single terminal
   `SourcePage` to `TrustedH2HHistoryImporter`.
6. Use a test-only identity verifier to demonstrate that the importer invokes an
   independent canonical identity decision before issuing an `ImportResult`.

## Trust boundary and limitations

- The test-only `SourcePolicy`, canonical binding and identity verifier are fixtures,
  not production trust configuration.
- A successful `ImportResult` proves only that this supplied artifact and its projected
  rows passed the existing importer contract. It does not prove that all relevant
  seasons or divisions were enumerated.
- The CSV adapter does not download files, authenticate a publisher, discover seasons
  or divisions, schedule refreshes, write an archive, or register production identities.
- A single season CSV cannot establish complete coverage of a rolling 24-month window.
  Multi-season/division enumeration, authenticated artifact acquisition, independent
  completeness evidence and production identity review remain separate work.
- The production `FailClosedH2HHistoryEvidenceStore` remains unchanged and empty.
  No production evidence store bean is replaced or populated.

## Regression coverage

The bridge test covers a successful adapter-to-importer path, rejection when retained
page content is changed independently of its parsed row, rejection by the independent
identity verifier, preservation of the exact retained artifact digest, and the
half-open end boundary. Existing adapter tests continue to cover CSV parsing, artifact
digest validation, exact raw-row binding and explicit date-window filtering.
