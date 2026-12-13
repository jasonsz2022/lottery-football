# Timestamped Football Odds public sample: read-only compatibility review

Review date: 2026-12-11

## Scope and evidence

Reviewed the public repository documentation, sample match index, opening/closing CSV structure, timestamped-odds column dictionary, and the publisher's documented example of a suspended/reopened market.

Source: https://github.com/ovignez-hash/timestamped-football-odds-pinnacle

This is a documentation/schema review of the published 20-match sample. The compressed timestamped CSV files were not ingested into the project, and the publisher's full-product statistics have not been independently reproduced. Treat all full-product coverage figures as publisher-reported, not independently verified.

## What the sample schema provides

The sample describes 20 matches across 12 competitions in England, Spain, Italy, Germany, France, and Portugal. Its named bookmakers are Bet365, Pinnacle, Unibet, Betfair (Sportsbook), and Betsson.

The timestamped quote table documents these fields: match source ID, bookmaker, market, phase (Pre-match / In-play), ISO-8601 UTC timestamp and Unix epoch, match minute/second and score where supplied, handicap/total line, decimal prices for applicable outcomes, and an explicit suspended flag.

The separate opening/closing table stores first valid pre-match and last valid pre-match quotes, with distinct timestamps per bookmaker and market. The documented closing definition excludes in-play quotes.

The published sample includes an example of a market suspension followed by reopening, including a score correction/reversal around the suspended interval. This is a useful edge case for replay tests.

## Compatibility with the project's confirmed rules

| Requirement | Assessment |
|---|---|
| Multi-bookmaker odds series | Structurally supported; sample names five books. Must verify that at least four selected books overlap on the same match, market, and required period. |
| Opening quote and its time | Supported by separate opening fields. |
| Historical quote timestamps | Supported; timestamps are UTC with epoch. |
| Suspended / reopened market | Explicit Suspended field; useful for state-transition tests. |
| Missing prices | Empty prices are documented as absent/unreadable/suspended depending on the suspended flag. These cases must remain distinguishable. |
| 1X2 market | Explicit FT_1X2 market and home/draw/away prices. |
| Asian handicap / totals | Explicit market and line fields; useful for future market-specific extensions. |
| Four-company qualification and direction vote | Not yet proven by the documentation alone. Requires per-match sample-level completeness and bookmaker overlap analysis. |
| Earliest two opening bookmakers | Derivable only when the relevant four bookmakers have valid opening timestamps for the same match/market. |
| 20% planned-interval tolerance | Not directly validated by this dataset. Its documented quote stream records price changes (event-driven), not a fixed periodic polling schedule. Do not reinterpret inter-quote gaps as missed scheduled polling nodes. |
| 70% persistence threshold and repeated-node policy | Requires replay against actual rows and the project's exact node semantics; schema review alone cannot certify it. |
| Historical head-to-head classification | Match IDs, competition codes, team IDs, kickoff and results exist, but the 20-match sample is not a sufficient historical head-to-head corpus. |

## Data-quality and interpretation caveats

1. A missing quote is not a zero price. Empty prices must be interpreted together with Suspended and the source's missing-data semantics.
2. The source says it records a quote when a price changes. A long gap before kickoff can mean the price did not change or the bookmaker stopped quoting; the file cannot distinguish those cases by timestamp alone.
3. Closing times vary by bookmaker and market. Never assume a common close time across books.
4. The publisher states that interrupted matches can have a final result from a later continuation while in-play/event data stops at the interruption. Such fixtures need explicit match-status handling and should not be treated as ordinary completed matches without review.
5. The dataset is described as coming from one provider; it does not provide cross-provider reconciliation.
6. The public sample is free for evaluation. The publisher states that the full dataset is a commercial single-user product and raw data redistribution/resale is prohibited. Do not commit the sample's raw rows or paid data into this repository. Re-check the applicable terms before any acquisition or production use.

## Decision

- Keep OddsHarvester as the planned primary collector; this sample does not establish a reason to replace it.
- Treat the 20-match public sample as a potential offline compatibility benchmark only, subject to its stated evaluation terms.
- Do not copy the sample data into this repository.
- Do not claim the four-bookmaker rule, fixed sampling tolerance, persistence threshold, or production readiness has been validated by this review.
- Before changing the Java model, perform a licensed local sample replay that measures per-match/per-book overlap, opening-time availability, timestamp ordering, suspension transitions, duplicate rows, and missing quote semantics.
- A separate authorized live historical collection test is still required to assess OddsHarvester's actual target-league coverage. No live collection is performed by this review.
