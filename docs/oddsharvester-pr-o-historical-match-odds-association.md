# PR O — Historical Match / OddsHarvester Cross-Source Association

## Purpose

Add an offline, read-only projection that associates an OddsHarvester event with a historical match whose competition, date, and home/away team identities have already been verified.

The two source identifiers remain independent provenance values. An OddsHarvester `sourceMatchId` is never copied into or compared as though it were a historical `sourceMatchId`.

## Association requirements

A row is accepted only when all of the following hold:

1. The OddsHarvester source system and source event ID are present and unique within the source-system namespace.
2. An exact competition mapping exists for the tuple `(sourceSystem, leagueName, season)`.
3. The kickoff value uses the documented `yyyy-MM-dd HH:mm:ss UTC` representation. Its date component is retained without host-timezone conversion.
4. Both OddsHarvester team names resolve through the existing `TeamIdentityRegistry` to verified, active team IDs in the explicit competition identity scope.
5. Exactly one historical row is `RESOLVED` and matches the mapped competition ID, date, home team ID, away team ID, and orientation.
6. The selected historical source ID is unique in the supplied historical projection.

Missing, malformed, unresolved, conflicting, duplicate, or ambiguous evidence is represented by a quarantine status and reason code. No fuzzy competition mapping, name inference, reverse-orientation matching, score-based guessing, or direct source-ID join is performed.

## Boundaries

- No network access or live OddsHarvester collection.
- No archive mutation or production persistence.
- No identity registry construction, CSV promotion, or production identity verification.
- No Spring wiring or runtime activation.
- No odds quote extraction or bookmaker opening-odds conversion in this PR.
- No Analyzer changes and no changes to either agreed odds-analysis principle.
- The projection does not mutate its inputs.

## Validation

Synthetic offline tests cover independent source IDs, exact fixture association, reversed orientation rejection, ambiguous historical candidates, source-system ID namespaces, duplicate IDs, unverified aliases, explicit competition mapping, strict UTC kickoff parsing, non-resolved historical rows, and duplicate historical provenance IDs.
