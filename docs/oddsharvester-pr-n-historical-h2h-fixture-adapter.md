# Historical match to H2H fixture adapter (PR N)

## Purpose

Provide a pure, read-only bridge from the verified HistoricalMatchIdentityProjection output to the existing HeadToHeadOpeningOddsAnalyzer.Fixture input contract. This is a data-boundary adapter only; it does not invoke or change the analyzer.

## Mapping contract

- Only rows with projection status RESOLVED are eligible.
- sourceMatchId is copied unchanged to fixtureId for provenance and traceability. It is not a team identity.
- competitionId, match date, verified home/away team IDs and scores are copied from the projection without name-based lookup.
- Rows with unresolved/ambiguous/conflicting identity status, missing source ID, duplicate resolved source ID, or missing score are returned in a quarantine list with a reason code.
- Opening odds are supplied explicitly by the caller in a map keyed by exact source match ID. No source ID or odds association is inferred.
- Missing opening odds remain an empty bookmaker-opening map. The existing analyzer can then return its existing insufficient-evidence status; the adapter does not invent odds or silently drop the historical result.

## Safety and scope

- No mutation of DataRepository, historical source rows, projection results, quote archives, or CSV resources.
- No fuzzy team-name matching, team-ID generation, production identity verification, persistence, Spring wiring, network access, or live OddsHarvester collection.
- No Analyzer changes and no changes to either agreed odds-analysis principle.
- No automatic runtime invocation; caller integration remains a later, separately reviewed step.

## Tests

Synthetic offline tests cover resolved identity and provenance mapping, explicit bookmaker opening transfer, unresolved-row quarantine, missing-result quarantine, duplicate resolved source-ID quarantine, and absent opening odds remaining empty.
