# OddsHarvester PR D — movement analyzer input assembly

## Purpose

Build a deterministic, read-only adapter from the append-only quote archive and PR C's verified application-match association into the existing `OddsMovementAnalyzer.BookmakerSeries` contract. The Analyzer itself and its agreed decision rules remain unchanged.

## Input contract

- Caller explicitly supplies the selected core bookmaker IDs; the list must contain 1–4 unique stable registry IDs. Selection/ranking by coverage remains the caller's responsibility.
- Only uniquely `MATCHED` application-match observations are queried.
- Only full-time 1X2 quotes with an empty market line are eligible.
- Opening odds require an explicit `OPENING` quote for all three outcomes at one verified normalized source instant.
- Movement nodes may come from `HISTORY` and `CURRENT` quotes. A node is admitted only when all three outcomes share the same verified normalized source instant.
- The Analyzer's `Observation.capturedAt` field receives the normalized source instant as its timeline coordinate. Collector capture time is never substituted.
- Incomplete nodes are excluded; conflicting values for the same bookmaker/outcome/source instant fail closed for that bookmaker.
- Stable bookmaker IDs, not raw display labels, are passed to the Analyzer.

## Evidence and diagnostics

The assembly result contains one Analyzer series per requested core bookmaker, including explicit invalid series for missing or unusable evidence, plus per-bookmaker status/count/reason diagnostics. This prevents missing suppliers from disappearing silently before the Analyzer's minimum-three-valid-bookmaker gate.

## H2H identity blocker discovered during design

The existing `MatchSchedule` and `HistoricalMatch` models expose match IDs, competition enums/names, team names, and results, but no stable home/away team IDs. `ClubTeamNameTranslator` resolves names to canonical display names; it is not a stable team-ID registry. PR D therefore does not fabricate H2H team IDs from names. A separate verified team-identity contract is required before a safe H2H historical-fixture assembler can be written.

## Scope exclusions

- No changes to either Analyzer or either agreed rule.
- No Spring wiring, DataRepository/PredictionService integration, live collection, network calls, database changes, or production activation.
- No inferred source timestamp and no collector-capture-time fallback.
- No H2H team ID fabrication.

## Acceptance

Focused offline tests cover application-match association, stable bookmaker IDs, explicit selected-provider bounds, verified opening time, complete three-outcome snapshots, HISTORY/CURRENT source-time nodes, unresolved timestamps, missing providers, and conflicting evidence. GitHub Actions must pass both focused tests and full Maven regression.
