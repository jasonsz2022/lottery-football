# PR J: exact historical ESPN fixture association

## Scope
Associate archived ESPN competitor evidence with historical CSV rows using retained source fixture ID and date only.

## Contract
- Only the exact `ESPN-` source namespace is eligible.
- The suffix must exactly equal the archived ESPN event ID; no normalization, fuzzy matching, or name lookup.
- Historical date must exactly equal the source event date.
- Explicit ESPN competitor `homeAway` orientation is preserved as separate home/away provider team IDs.
- Provider IDs are never promoted to canonical application team IDs.
- Display names, aliases, translations, competition labels, and current schedules do not participate.

## Fail-closed statuses
Missing/non-ESPN/malformed source IDs, duplicate historical IDs, missing or duplicate evidence, provider/event mismatch, missing/mismatched dates, incomplete team IDs, and invalid rows remain unresolved. Unresolved results expose no team IDs.

## Identity boundary
The CSV stores display names but no provider team IDs. This layer does not claim that translated names independently verify ESPN IDs. The exact source event ID and date bind the archived ESPN event evidence to the historical fixture; the source payload provides the authoritative home/away orientation. A later canonical-team registry must separately map provider-scoped IDs to application canonical IDs. These results are not canonical identity mappings.

## Tests and exclusions
Offline tests cover exact match, date mismatch, missing/duplicate evidence, duplicate historical IDs, generated EXCEL IDs, malformed IDs, missing dates, orientation preservation, and immutable results. No live ESPN requests, CSV edits, production writes, H2H wiring, or Analyzer changes.
