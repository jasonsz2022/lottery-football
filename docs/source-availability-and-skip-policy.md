# Source availability and skip policy for both analysis principles

Status: implementation requirement approved by the project owner on 2026-12-11.
Scope: Phase 1 OddsHarvester data integration and the two Java rule principles.

## Shared rule

A bookmaker is evaluated independently. If that bookmaker lacks a required source datum for the current stage, mark that bookmaker/stage as unavailable, record the reason, and skip the remaining dependent checks for that bookmaker. Do not fail the entire match merely because one source is incomplete. Continue with other bookmakers whose required inputs are available.

Never replace missing values with zero, infer an odds value, carry forward another bookmaker's value, or silently substitute a different timestamp. Preserve the raw source payload and collection state where available.

Missing data is not itself proof of a market suspension, a collection failure, or an unchanged price. Keep those states distinct.

## Principle 1: bookmaker movement and direction

- A bookmaker without the required opening/history nodes for a calculation is excluded from that calculation and from dependent qualification/vote checks for that bookmaker.
- At least three usable bookmakers are required to continue toward a recommendation. Fewer than three means NO_RECOMMENDATION.
- The existing qualification rule remains: at least two of the four configured bookmakers must pass the 20% movement and persistence checks. Skipping a source does not lower the two-pass requirement.
- Direction voting still uses all remaining usable bookmakers; at least three must agree.
- When exactly three usable bookmakers remain, all three must agree.
- The two earliest opening bookmakers remain a priority constraint. Evaluate them using valid, comparable opening timestamps among the usable sources; do not fabricate a ranking for a source whose opening timestamp is absent. If the priority constraint cannot be evaluated reliably, mark the result as indeterminate and do not recommend until its handling is explicitly specified.
- Existing thresholds, raw-precision calculations, timing tolerance, suspension/reopening handling, and duplicate-node rules remain unchanged.

## Principle 2: historical head-to-head comparison

- A bookmaker missing any required historical opening odds or data needed for the initial-odds similarity check is unavailable for that bookmaker's comparison; skip its dependent checks.
- Other bookmakers continue independently.
- At least three bookmakers must pass the existing initial-odds similarity condition. If fewer than three can be evaluated successfully, or fewer than three pass, return NO_RECOMMENDATION.
- Do not require all four bookmakers to provide historical odds.
- Preserve the existing H1 -> H2 -> H4 -> H3 classification order and all previously approved match/competition/home-away constraints. Missing bookmaker data does not change those match-level conditions.

## Result and audit semantics

Use explicit per-bookmaker/per-stage statuses, at minimum:
- AVAILABLE
- UNAVAILABLE_MISSING_OPENING
- UNAVAILABLE_MISSING_HISTORY
- UNAVAILABLE_INVALID_TIMESTAMP
- UNAVAILABLE_INVALID_ODDS
- UNAVAILABLE_COLLECTION_FAILED
- UNAVAILABLE_SUSPENDED (only when suspension is explicitly evidenced by source/state data)

The final match-level result must distinguish:
- RECOMMENDATION_ELIGIBLE
- NO_RECOMMENDATION_INSUFFICIENT_BOOKMAKERS
- NO_RECOMMENDATION_RULE_NOT_MET
- INDETERMINATE_REQUIRED_PRIORITY_DATA

Record which bookmakers were included, skipped, and why. A skipped source must not count as a successful qualification, vote, or similarity pass.

## Acceptance tests

1. One of four bookmakers lacks history; the other three continue through the applicable rule checks.
2. One of four lacks opening odds; it is skipped without zero-fill or cross-book substitution.
3. Only two usable bookmakers remain; both principles return NO_RECOMMENDATION_INSUFFICIENT_BOOKMAKERS.
4. Principle 1 with exactly three usable bookmakers cannot recommend unless all three directions agree.
5. Principle 1 with three usable bookmakers still requires at least two qualification passes.
6. Principle 2 with exactly three usable bookmakers can proceed only if all three pass the existing initial-odds similarity condition.
7. A missing source is not reclassified as suspended, unchanged, or collection-failed without evidence.
8. The earliest-two priority check must not guess when a missing opening timestamp could affect ranking.
9. Raw odds precision and existing thresholds are unchanged; display rounding must not affect decisions.
10. Skipped bookmakers and reasons remain visible in the audit output.

## Out of scope

This policy does not authorize live scraping, production deployment, merging to main, or changes to the two principles' numeric thresholds or classification logic.
