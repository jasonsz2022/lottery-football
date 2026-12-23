# football-data.co.uk H2H artifact adapter (offline)

## Source selection

The first source-specific H2H result adapter is **football-data.co.uk season CSV**. The source publishes downloadable season/division CSV files and season ZIP archives. Its results fields document the following meanings:

- `Div`: league division
- `Date`: match date (historical files commonly use `dd/mm/yy`)
- `HomeTeam`, `AwayTeam`: source team names
- `FTHG`, `FTAG`: full-time home and away goals

References:
- Source data and downloadable season files: https://www.football-data.co.uk/data.php
- Source column notes: https://www.football-data.co.uk/notes.txt
- Season/division CSV URL pattern used by this adapter: `https://www.football-data.co.uk/mmz4281/{season}/{division}.csv`

The publisher describes the free data as intended for private individuals and explicitly excludes commercial or data-training products using automated bots/scrapers/AI. This adapter therefore performs no download, scraping, scheduled access, or model training. The caller supplies an already obtained artifact. Any future use must remain within the publisher's current terms.

## Artifact contract

`FootballDataUkH2HArtifactAdapter` is a pure offline parser. The caller must provide:

- four-digit season code, e.g. `2425`;
- division code, e.g. `E0` or `SP1`;
- exact official season/division CSV URL;
- independently recorded expected SHA-256 of the complete byte array;
- archive reference and immutable source-version label;
- the explicit half-open history window `[fromInclusive, toExclusive)`.

Only the exact official URL forms with or without `www` are accepted. The parser verifies the complete artifact bytes against the expected SHA-256 before decoding strict UTF-8. It does not claim that a URL string or digest authenticates the publisher; the artifact reference and expected digest must be independently captured and reviewed.

The parser requires unique CSV headers and the six result fields `Div, Date, HomeTeam, AwayTeam, FTHG, FTAG`. It handles quoted CSV fields and escaped quotes, rejects malformed UTF-8, malformed CSV, duplicate match rows, wrong division, invalid dates, invalid scores, and rows with a column-count mismatch. It supports strict `dd/MM/yy` and `dd/MM/yyyy` dates. Two-digit years use an explicit 1940–2039 pivot, so `93` resolves to 1993 and `20` resolves to 2020. Dates must belong to one of the two calendar years named by the season code.

Rows outside the requested half-open history window are excluded before score validation. This is deliberate: an in-progress season CSV can contain future fixtures with blank result cells. A blank score inside the requested historical window is rejected rather than silently omitted. The caller must enumerate all relevant season/division artifacts needed to cover the entire 24-month window; one season file alone is not a complete history manifest.

## Source identity and field mapping

football-data.co.uk result rows do not expose a stable provider fixture ID in the documented result columns. The adapter therefore does **not** invent one and pretend it is publisher-issued. It derives a namespaced row locator from the immutable artifact identity:

- `sourceFixtureId = football-data.co.uk:{season}:{division}:row:{CSV record number}`
- `sourceRecordId = football-data.co.uk:sha256:{artifact SHA-256}:row:{CSV record number}`

These are artifact-scoped locators, not globally stable event IDs. The exact source row text, row digest, complete artifact digest, source date, source team names, division, and full-time goals are retained in the projected JSON result payload.

Canonical IDs are never inferred from team names. Projection requires a separately curated `CanonicalFixtureBinding` that repeats the exact source row locator, oriented source home/away names, date and score, and supplies canonical fixture, competition, and oriented team IDs plus an evidence reference and verifier. Any mismatch rejects the projection. This check is a field-consistency guard, not proof that the binding's evidence reference is genuine; the existing server-owned `VerifiedH2HIdentityRegistry` remains the authority for production identity validation.

`retainedPagePayload(...)` creates the JSON envelope expected by `H2HPagePayloadBinding`. It retains the entire original CSV artifact as base64, its digest and source metadata, and the projected result objects. The existing page-binding validator can then enforce one-to-one structural correspondence between each parsed `SourceResult.rawRecordPayload` and a unique object in the envelope's `results` array. The original CSV bytes are recoverable exactly from the retained base64 field.

## Limits and fail-closed boundaries

- No network client, download, scheduler, archive writer, Spring production bean, or production EvidenceStore is added.
- No canonical identity registry entries are populated.
- The parser does not authenticate the publisher, independently validate the archive reference, or certify the correctness of the publisher's compiled results.
- Row locators are specific to one immutable file digest and record position; a revised CSV artifact produces different row locators.
- Team aliases, historical club renames, competition equivalence, neutral venues, abandoned/replayed fixtures, and source corrections require independently reviewed bindings. No fuzzy matching is performed.
- The adapter does not establish completeness across seasons or divisions. A later reviewed enumerator must retain every relevant artifact, prove that all required divisions/seasons were enumerated, and build the complete rolling 24-month window `[D−24 months, D)`.
- Until durable retention, source authentication/version pinning, complete-window enumeration, independently verified canonical mappings, and an operational review process exist, this adapter output is offline evidence only and cannot authorize production H2H recommendations.
