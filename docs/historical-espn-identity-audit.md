# Offline historical ESPN identity audit

This utility reads already archived ESPN scoreboard JSON files and the historical match CSV, then writes a new JSON audit report. It does not make network requests, modify the source archive, modify the historical CSV, update application caches/databases, or connect to H2H / odds production paths.

## Invocation

Run with the application's compiled classes and dependencies on the classpath:

```text
HistoricalEspnIdentityAuditBatchProcessor <archive-json-dir> <historical_matches.csv> <new-report.json>
```

Only top-level `*.json` files in the supplied archive directory are processed. Nested directories and non-JSON files are ignored. The report path must be new and must not be inside the archive directory or overwrite the CSV.

## Report semantics

Each accepted event produces an entry containing the source filename, ESPN event ID/date, home and away ESPN provider IDs, raw payload SHA-256, historical CSV source match ID (only when matched), status, and reason.

Statuses:
- `MATCHED`: exactly one `ESPN-{eventId}` historical row has the exact event date.
- `NO_EXACT_SOURCE_ID`: no exact ESPN-prefixed historical source ID exists.
- `AMBIGUOUS_SOURCE_ID`: multiple historical CSV rows share the exact source ID.
- `DATE_MISMATCH`: the exact source ID exists but its date is missing or differs.
- `DUPLICATE_ARCHIVE_EVENT_ID`: the same event ID occurs in more than one valid archived JSON file; all copies are quarantined.
- `FILE_REJECTED`: a JSON file cannot be decoded or its payload fails the strict ESPN evidence parser.

No team-name or alias fallback is performed. A rejected file is reported independently and does not prevent other files from being audited. Duplicate event IDs inside one JSON payload reject that whole file via the strict parser.

The CSV reader follows the repository's existing line-oriented `CsvUtils` convention; source CSV records are expected to occupy one physical line each.
