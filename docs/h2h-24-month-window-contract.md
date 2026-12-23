# H2H rolling 24-month history contract

## Decision

The formal head-to-head (H2H) historical observation window is **24 rolling calendar months** before the current fixture date. A 12-month window is not an accepted interpretation.

## Inclusion and exclusion

For a current fixture dated `D`, the analyzer includes direct meetings satisfying all of the following:

- Same explicit competition ID as the current fixture.
- Same unordered pair of explicit team IDs, in either home/away orientation.
- Meeting date is on or after `D.minusMonths(24)` (inclusive).
- Meeting date is strictly before `D` (the current fixture date is exclusive).

Future-dated records are excluded. The lower boundary uses Java `LocalDate.minusMonths(24)` calendar-month arithmetic; if the target month has fewer days, Java's end-of-month adjustment applies.

## Completeness and fail-closed behavior

The caller must provide the complete available direct-meeting history for this window, including intervening meetings in either venue orientation. This is necessary because H4 classification depends on the intervening sequence, not only the latest same-orientation fixture.

The analyzer must not infer competition or team IDs from names. Missing competition identity anywhere in the supplied history, or missing date/team IDs in a current-competition history record, remains insufficient historical data. A matching meeting inside the 24-month window with a missing fixture ID or result is also insufficient. Conflicting fixture IDs and ambiguous same-date meetings remain insufficient historical data. The analyzer must not silently treat a partial history as complete.

A missing H2H meeting within the window returns `NO_MATCHING_HEAD_TO_HEAD`; an incomplete or contradictory evidence set returns `INSUFFICIENT_HISTORICAL_DATA`.

## API and implementation alignment

- `HeadToHeadOpeningOddsAnalyzer` owns the rolling 24-month date filter.
- `OddsHarvesterController` documents the same complete 24-month input contract.
- Offline tests cover the inclusive 24-month lower boundary and rejection of a meeting one day older, as well as exclusion of future-dated meetings.

The request field name `verifiedHistory` is caller-supplied evidence; the controller does not independently certify canonical team identity. Server-side identity evidence validation remains a separate production-readiness requirement.

## Explicit non-goals

This contract change does not:
- Assume timezone-naive OddsHarvester timestamps are UTC.
- Relax timestamp trust or opening-snapshot completeness checks.
- Add fuzzy team-name matching or infer missing identities.
- Enable live collection, scheduled imports, production archive writes, or deployment.
