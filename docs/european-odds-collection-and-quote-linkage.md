# European Odds Collection and Quote Linkage

Status: implementation design for Phase 1; not a production schema migration.

## Purpose

Keep the scheduled collection attempt, the bookmaker's quoted price, and the bookmaker's source timestamp as separate facts. A successful page scrape is not proof that every outcome has a usable quote, and a source-history timestamp is not the time at which our collector retrieved the page.

## Three distinct identities

### 1. Collection attempt / planned node

Identifies one expected collection operation for a match, bookmaker, and market.

Required identity:
- match ID
- bookmaker ID
- market ID
- planned collection time (for scheduled polling)
- stable collection-node ID

Execution facts:
- actual collector capture time
- collection state
- diagnostic detail / failure reason
- raw response or payload reference

The node's capturedAt is when our collector obtained the source response. It must not replace a bookmaker's historical quote timestamp.

A historic backfill is not a scheduled polling node. It must be represented as an ingestion/batch operation with no fabricated plannedAt; do not force historic records into a scheduled interval.

### 2. Outcome quote

One quote is one bookmaker, match, market, outcome, quote type, and source-time point.

Keep these facts independently:
- quote ID
- match / bookmaker / market IDs
- outcome (HOME, DRAW, AWAY, OVER, UNDER, etc.)
- quote type (OPENING, HISTORY, CURRENT)
- original decimal odds without rounding
- raw source timestamp string
- source timezone, if known
- normalized instant, only when timezone interpretation is justified
- source event ID and raw payload reference
- collection/ingestion attempt reference, when known

One 1X2 scrape can produce three outcome quotes. Each quote may have its own source timestamp. Never collapse those into one timestamped three-way snapshot if the source data do not establish a common timestamp.

### 3. Source-history point

A source-history point is the bookmaker's own historical odds observation. Its source timestamp describes when that price applied, not when our scraper retrieved it. Opening, intermediate history, and current prices remain distinct quote types.

## State semantics

Collection state describes the result of an attempted collection, not the existence or movement of a price.

- PLANNED: scheduled, not yet attempted.
- COLLECTED: collector obtained the relevant response; outcome completeness is audited separately.
- NO_SOURCE_DATA: the source does not publish the requested data.
- FAILED: an attempted request or parse failed.
- MISSED: a planned collection point was not obtained within its allowed window.
- SUSPENDED: source explicitly indicates the market is suspended.
- RESUMED: a new observed recovery event after suspension; it never backfills the suspended interval.

Do not infer SUSPENDED from an empty history array. Do not infer NO_SOURCE_DATA from a timeout. Do not infer FAILED merely because a source never publishes historical odds.

Where only one outcome is absent, preserve the available outcome quotes and record the missing outcome explicitly in outcome-level completeness diagnostics. Do not treat a market-level COLLECTED state as proof that every outcome exists.

## Time semantics

Keep three different times:
- plannedAt: our intended scheduled collection point.
- capturedAt: when our collector retrieved the response.
- sourceTimestamp / normalizedAt: when the bookmaker says a particular quote applied.

A naive timestamp with unknown timezone remains a raw string and has no normalized instant. Never assume UTC. Do not use collector capture time as a substitute for unknown source time.

The already-approved collection-time tolerance rule applies to plannedAt versus capturedAt for scheduled nodes. It does not rewrite the source quote timestamp.

## Integrity and skip rules

- No zero-filling, interpolation, cross-bookmaker substitution, or invented timestamps.
- A bookmaker missing required data for a particular rule stage is skipped for that stage; other eligible bookmakers continue independently.
- The existing minimum-company and qualification thresholds remain unchanged. Missing sources do not lower them.
- Preserve the exact missing/failed/suspended/missed distinction and the bookmaker/outcome/market affected.
- Duplicate source-history nodes are handled by the previously approved duplicate-node policy; this document does not redefine it.

## Required tests before rule-engine integration

1. One collection attempt can link to three distinct 1X2 outcome quotes.
2. Different outcome source timestamps remain different after ingestion.
3. Collector capturedAt never overwrites sourceTimestamp or normalizedAt.
4. A historical backfill can be represented without a fabricated scheduled plannedAt.
5. One missing outcome does not erase the other available outcome quotes.
6. Empty history caused by no source capability is distinguishable from a request timeout.
7. Suspension and resumed observation are separate events; no synthetic quote is created for the gap.
8. Unknown timezone preserves the raw timestamp and leaves normalized time null.
9. Scheduled-node time tolerance is evaluated from planned and actual collector times, not bookmaker history timestamps.
10. Rule-stage skip and minimum-company gates remain unchanged.

## Implementation boundary

This document is a data-model design checkpoint. The existing EuropeanOddsQuote, EuropeanOddsCollectionStatus, and EuropeanOddsSnapshot are not yet a complete persistence model. Do not describe Phase 1 as production-ready until the linkage, outcome completeness, rule calculations, and target-competition coverage audits are implemented and validated.