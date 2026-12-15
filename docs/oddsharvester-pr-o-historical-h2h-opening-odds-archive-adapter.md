# Historical H2H opening odds archive adapter (PR O)

## Purpose

Provide a read-only bridge from resolved historical match identity projections to the existing archived OddsHarvester opening-quote query service. The output is keyed by the exact historical source match ID and can be passed to the already-reviewed `HistoricalMatchH2hFixtureAdapter`.

## Association contract

- Query the append-only archive with `EuropeanOddsQuoteQuery.forSourceMatch(sourceMatchId)`; do not require or fabricate an application match ID.
- Only `RESOLVED` historical identity rows with one unique nonblank source match ID are eligible.
- Only explicit `OPENING`, full-time, unhandicapped 1X2 quote rows are considered for this H2H analyzer input.
- A bookmaker opening is eligible only when it has exactly one source market key, exactly one verified normalized source instant, and exactly one quote for each of 1/X/2.
- The bookmaker's stable internal ID is the map key. Canonical bookmaker name, quote IDs and verified source instant remain in diagnostics.
- Missing, incomplete, duplicate-outcome, multi-market, unresolved-time and conflicting opening evidence is reported, never repaired with collector capture time or another quote type.
- Other source match IDs, application match IDs, team names and match dates are never used as fallback association keys.

## Safety and scope

- Archive reads only; no archive writes, CSV changes, runtime wiring, Spring bean registration, network calls, or live OddsHarvester collection.
- No Analyzer changes and no changes to the agreed odds-analysis principles.
- The existing H2H fixture adapter remains responsible for mapping the verified historical fixture and consuming this adapter's explicit `openingOddsBySourceMatchId` map.

## Offline tests

Synthetic archive tests cover exact source-ID association, complete opening transfer, source-time verification without capture-time substitution, incomplete and conflicting bookmaker evidence, unresolved/duplicate historical identities, and missing opening evidence.
