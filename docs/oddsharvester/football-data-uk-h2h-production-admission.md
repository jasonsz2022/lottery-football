# Football-Data UK H2H production admission

Status: **RESEARCH / NOT APPROVED FOR PRODUCTION**

This document defines the evidence needed before any Football-Data UK result artifact may be admitted to the trusted H2H history pipeline. It does not approve a season, division, team mapping, reviewer key, or data-use expansion.

## 1. Source and use boundary

Primary source: https://www.football-data.co.uk/data.php  
Field glossary: https://www.football-data.co.uk/notes.txt  
Main-league archive pattern: https://www.football-data.co.uk/mmz4281/{seasonCode}/{divisionCode}.csv

The source's data page limits the free files to private individuals and excludes commercial use and data-training products using automated bots/scrapers/AI. Its current fair-data usage notice further says access is intended for personal betting and/or academic research only, via manual download or at most light automated download (twice per week maximum). The project must therefore keep this source limited to the user's personal, non-commercial historical comparison/research use as separately confirmed by the user. Prefer manual capture; if a separately authorized light automated capture is ever introduced, enforce a maximum of two download runs per week and avoid high-volume requests. Do not use these source files to train models, build a commercial/data-training product, redistribute the raw CSVs, or represent the data as having a broader licence. This PR implements no source retrieval client. Re-check the source terms before any change in use or distribution. See the publisher's [data page](https://www.football-data.co.uk/data.php) and [fair data usage notice](https://football-data.co.uk/contact.php).

The source page describes up to 22 European league divisions and results back to 1993/94, but this is an overall coverage statement, not proof that every division exists in every season. Availability must be established per exact season/division link from the official country/division pages and recorded in the reviewed inventory. Do not generate a rectangular season-by-division matrix and assume every cell exists.

## 2. Archive identifiers and candidate scope

Main-league archive identifiers documented by the source ecosystem include:

| Country / competition group | Division identifiers |
|---|---|
| England | E0, E1, E2, E3, EC |
| Scotland | SC0, SC1, SC2, SC3 |
| Germany | D1, D2 |
| Italy | I1, I2 |
| Spain | SP1, SP2 |
| France | F1, F2 |
| Netherlands | N1 |
| Belgium | B1 |
| Portugal | P1 |
| Turkey | T1 |
| Greece | G1 |

These are candidate identifiers, not an approved list of available artifacts. Confirm each identifier and season against the current official country page and the exact CSV response before admission. Do not include the separate `/new/{country}.csv` extra-league files in this season/division pipeline unless a separate adapter, scope definition, and review explicitly approve them.

Season directory codes are four characters, for example `2526` for 2025/26. Treat the code as an opaque source directory identifier. The production registry must record explicit reviewed `seasonStartInclusive` and `seasonEndExclusive` dates; do not derive the trusted dates solely from the code. Current and historical season files may be incomplete or updated, so each captured artifact needs its own immutable SHA-256 and capture timestamp.

## 3. Rolling 24-month H2H coverage

The formal H2H observation window is the fixture date minus 24 calendar months through (but not including) the current fixture date, using the existing application contract.

For a given target fixture:
1. Identify its canonical competition and the source division(s) independently reviewed as equivalent.
2. From the signed source-identity registry, select only season/division pairs whose verified competition mapping binds the complete portion of that season intersecting the 24-month window to the target canonical competition. A global Inventory may contain other leagues; their artifacts must not be required for this fixture.
3. Prove continuous target-competition date coverage across the entire 24-month window. A missing mapping, a mapping gap, or an inventory season with no division mapped to the target competition is a hard failure; never silently narrow the window.
4. Verify each expected official CSV artifact independently; retain its exact bytes, SHA-256, URL, source version, archive reference, signer, and capture time.
5. Reject missing, duplicate, unexpected, or out-of-scope artifacts and any uncovered date interval.
6. Require verified canonical competition/team mappings for source rows and row-level canonical fixture bindings for every selected H2H row.
7. If any required season/division artifact or identity mapping is unavailable, return insufficient evidence/no recommendation. Never silently narrow the 24-month window.

A season archive is a complete season artifact, not a page. Do not represent an artifact count as a page count.

## 4. Production Inventory review worksheet

Create one row per season/division pair actually confirmed on the official source. Each row must have:

| Field | Required review evidence |
|---|---|
| `seasonCode` | Exact four-character directory code observed on the official source |
| `divisionCode` | Exact code in the official CSV's `Div` column and official country page |
| `seasonStartInclusive` | Independently checked date boundary |
| `seasonEndExclusive` | Independently checked date boundary |
| Official CSV URL | Exact HTTPS URL under the pinned official archive path |
| HTTP / retrieval observation | Retrieval date, status, content type, byte length; do not treat an HTML error/challenge page as CSV |
| Header and schema observation | Exact header, required fields, row count, parser/encoding result |
| Artifact SHA-256 | Hash of the exact downloaded bytes |
| Capture timestamp | UTC instant when those exact bytes were captured |
| Archive reference | Immutable retained artifact location/reference |
| Completeness assessment | Evidence that the official file covers the intended season/division and is not truncated |
| Reviewer / evidence reference | Independent reviewer and durable evidence reference |

The signed Inventory schema v4 stores season-level date bounds, division lists, an independently reviewed expected completed-match count, and an `expectedPlayedMatchSetSha256` for every season/division. The set digest is SHA-256 over the lexicographically sorted per-row SHA-256 values of the exact raw CSV records for all completed matches in that season/division. It detects a same-count row substitution as well as additions or removals. The digest is a commitment to the reviewed row set, not proof by itself that the publisher's file is complete: the reviewer must independently compare the exact fixture set against authoritative source evidence before signing. Keep HTTP/retrieval observations, raw artifact SHA-256, capture timestamps, and immutable archive references in the signed artifact provenance records.

Inventory approval must cover:
- exact official source page and CSV link for each included pair;
- all missing/unavailable pairs explicitly marked as not available, not silently omitted where required by target competition coverage;
- no duplicate season codes or overlapping season date ranges;
- non-empty division list for each season;
- an independently reviewed expected completed-match count and 64-hex `expectedPlayedMatchSetSha256` for every included division; both maps must cover exactly the same division set;
- the row-set digest must be calculated from the exact retained CSV bytes, with every completed fixture independently reconciled against authoritative source evidence;
- review evidence captured before the Inventory attestation is signed.

## 5. Identity review worksheet

Team mappings are scoped by exact `seasonCode`, `divisionCode`, source team name, and validity interval. Competition mappings are scoped by exact `seasonCode`, `divisionCode`, and validity interval.

For each mapping, independently record:
- source-native exact spelling (preserve punctuation/diacritics; no fuzzy matching);
- opaque canonical team/competition ID already established by the application;
- authoritative evidence reference and capture time;
- reviewer identity and verification time;
- `validFromInclusive` and `validToExclusive`;
- status `VERIFIED` only after review.

Do not create canonical IDs from names, transliterations, abbreviations, or string hashes. Do not assume a club with a similar name is the same legal/sporting entity across seasons, reserve teams, renamed clubs, or competitions. Conflicts and uncertain cases remain unverified and block import.

## 6. Trusted reviewer key admission

Each reviewer key requires an independently verified identity and approval record, public-key fingerprint checked out of band, key ID, signer ID, explicitly authorized source ID, narrowly scoped purpose(s), validity interval, status, and revocation/rotation evidence. Separate artifact provenance, row coverage, and Inventory coverage purposes. Never reuse test keys or private keys from CI fixtures in production resources.

The reviewer attestation authenticates the reviewer's statement about captured bytes and metadata; it is not a publisher signature from Football-Data UK. Do not describe it as source-publisher cryptographic authenticity.

## 7. Technical pre-admission checks

Before first production capture:
- Verify that the exact downloaded response is a CSV and matches the expected official URL; reject redirects to unrelated hosts, HTML challenge/error bodies, and truncated responses.
- Verify byte encoding on real official samples, including team names with non-ASCII characters. The current adapter rejects invalid UTF-8. Do not assume all source files are UTF-8 or silently replace undecodable bytes. If a source artifact uses a legacy encoding, implement an explicit, tested encoding policy that preserves exact original bytes and deterministic decoded field values before admission.
- Validate date formats and season boundaries against official fixtures; the current parser's supported two-digit-year interpretation must be tested against the oldest and newest files admitted.
- Validate CSV quoting, header drift, required columns, row count, duplicate semantic rows, blank/incomplete results, and source division consistency.
- Record whether each file is a current mutable-season snapshot or a completed-season snapshot. Re-capture and re-attest changed bytes; never overwrite an earlier retained artifact.
- Keep live collection and production import disabled until all review gates are complete.

## 8. Admission decision

A production Inventory may be populated only after independent review of the exact official source links, season/division coverage, date boundaries, and retrieval evidence. Production signer and identity registries must be populated only from independently approved evidence.

Current repository state (re-checked on 2026-12-27):
- Inventory: `REQUIRES_INDEPENDENT_REVIEW`, no seasons;
- trusted signers: one ACTIVE Ed25519 public key is pinned for `football-data.co.uk` and authorized for `ARTIFACT_PROVENANCE` only. `INVENTORY_COVERAGE` and `IDENTITY_MAPPING` are not authorized by this key and require separate explicit approval and a separately reviewed registry change. Its presence establishes the configured artifact-provenance trust-root entry, but does not by itself establish out-of-band reviewer identity approval, signed Inventory evidence, signed identity mappings, or production admission;
- source identity: no team or competition mappings.

The pinned public-key fingerprint must still be checked against the reviewer's independently retained approval record before relying on it for production attestations. Do not describe the trusted signer registry as empty while this key remains present.

A successful offline CI run proves the tested code paths against fixtures; it does not prove official archive completeness, source licensing beyond the stated personal-use boundary, real reviewer identity, or production data trust.

## 9. Source references

- Official data and terms / coverage statement: https://www.football-data.co.uk/data.php
- Official field glossary: https://www.football-data.co.uk/notes.txt
- Example completed-season archive path (verify availability at capture time): https://www.football-data.co.uk/mmz4281/2526/E0.csv
