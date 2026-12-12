# OddsHarvester bookmaker coverage evaluation

## Scope and safety boundary

This module is a read-only evaluation layer over already parsed OddsHarvester JSON. It does not fetch data, modify application records, select a betting outcome, place a bet, or alter the existing lottery/sports-lottery logic. It is not wired into production decision paths in this branch.

## Canonical bookmaker identities

The evaluator normalizes the seven candidate providers as follows:

| Source names | Canonical key |
| --- | --- |
| Betclic, Betclic.fr | betclic |
| Bets.io | bets-io |
| bwin, bwin.fr | bwin |
| Roobet | roobet |
| Stake, Stake.com | stake |
| Unibet, Unibet.fr | unibet |
| Winamax | winamax |

Unknown names are retained as `unknown-<normalized-name>`; they are never silently mapped to a known provider. The mapping is deliberately small and should only be expanded with fixture-backed evidence.

## Evaluation dimensions

Rows are grouped independently by league, market type, line and period. Thus Over/Under 1.5 and 2.5 are not combined, nor are full-time and first-half markets.

- Market coverage = bookmaker market rows / unique source matches that expose that exact market key.
- Current-odds coverage = valid current outcome prices / expected outcomes.
- History completeness = markets where every outcome has an opening price and at least one history point / bookmaker market rows.
- Freshness coverage = history points carrying a normalized timestamp / all history points for that bookmaker and market key.
- Freshness score = a seven-day linear age score, calculated only from `normalizedInstant`.

The ranking score is deterministic:

`0.55 × current-odds coverage + 0.30 × history completeness + 0.10 × market coverage + 0.05 × freshness score`

This is a transparent shortlist score, not a betting probability or a declaration that a bookmaker is intrinsically better.

## Timestamp policy

OddsHarvester history timestamps in the checked-in real fixtures are timezone-naive. The adapter intentionally leaves `normalizedInstant` null for those values. Such timestamps are retained for audit and history completeness, but are excluded from freshness ranking. The evaluator emits `TIMEZONE_NAIVE_HISTORY_NOT_USED_FOR_FRESHNESS_RANKING` when applicable.

Only upstream timestamps that have been authoritatively normalized to an `Instant` can contribute to freshness. Do not infer UTC from a timezone-naive string or from the host machine timezone.

## Duplicate and missing-data policy

- Repeated source match IDs are skipped with `DUPLICATE_SOURCE_MATCH_SKIPPED`.
- Repeated bookmaker/market/line/period rows within one source match are skipped with `DUPLICATE_BOOKMAKER_MARKET_SKIPPED`.
- Missing bookmaker names are skipped and reported.
- Invalid/missing current prices reduce current-odds coverage; they are not repaired or guessed.
- Missing opening/history points reduce history completeness; a missing history source is not fabricated.
- Unknown market types are excluded from ranking.

## Evidence and current limitations

Checked-in fixtures are copied from OddsHarvester source fixtures and cover real 1X2 and Over/Under football rows. The Manchester City–Chelsea fixture contains seven 1X2 bookmakers and history/opening points. The Leicester–Brentford fixture contains five bookmakers for each of two Over/Under lines but no history blocks.

No real football Asian Handicap fixture was present in the inspected upstream source snapshot. AH parsing remains schema/synthetic-test coverage only and must not be reported as real-sample validation.

## Next validation gate

Before production integration, run the evaluator over a representative, legally obtained multi-match export and inspect per-league/per-line rankings, duplicate warnings, missing-history behavior and timestamp provenance. Production wiring requires a separate explicit review and authorization.
