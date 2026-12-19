# Historical competition identity and team-alias audit

Audit date: 2026-12-20  
Audited ref: `fix/ambiguous-club-competition-classification-20261219`

## Scope and data snapshot

Read-only audit of the checked-in historical CSV and team-name mapping CSV. No production historical CSV or database was rewritten.

- Historical matches: 237,047 rows.
- Distinct `competition + match_type + source_competition` combinations: 162.
- Raw `CLUB_OFFICIAL_OTHER + OFFICIAL` rows: 165,373 across 119 source labels.
- Raw `CLUB_FRIENDLY + CLUB_FRIENDLY` rows: 28,963.
- The CSV still contains generic labels `俱乐部赛` (2,822 rows) and `杯赛` (111 rows) as `CLUB_FRIENDLY`. Runtime classification now overrides these stale codes to `UNCLASSIFIED`.

## Finding 1 — the generic other bucket contains many real competitions

`CLUB_OFFICIAL_OTHER` is not one competition. Its 119 source labels include:

- Domestic leagues: e.g. English Championship/League One, Spanish Segunda, Italian Serie B, Dutch Eerste Divisie, Portuguese LigaPro, Turkish Super Lig, K League 2.
- Domestic cups and league cups: e.g. English FA Cup and League Cup, DFB-Pokal, Coppa Italia, Copa del Rey, Turkish Cup, Emperor's Cup.
- Super cups and shields: e.g. Spanish Super Cup, Italian Super Cup, German Super Cup, Community Shield, UEFA Super Cup.
- Promotion/relegation playoffs: `荷乙附加赛` and `Play-offs 1/2`.
- Continental club competitions: `欧协联`, `欧协联资格赛`, `亚冠`, `亚冠精英`, `亚冠乙`, `解放者杯`, `中北美冠`, and `优胜者杯`.

Treating all such labels as unknown would unnecessarily remove a large, valid official-match population. The classifier now uses an explicit known-source allowlist for 116 recognized official labels and keeps generic labels (`杯赛`, `俱乐部赛`, `俱乐部杯`, `公开赛杯`, `联赛杯`) unclassified. Unknown new labels remain unclassified until reviewed.

The source label remains available, but the Java loader currently sets `HistoricalMatch.tournament` to `Competition.getDisplayName()`. Consequently, different `CLUB_OFFICIAL_OTHER` source competitions collapse to the same tournament display value.

## Finding 2 — model sample expansion can cross competition boundaries

`DataRepository.getClubHistoricalMatches(Competition)` first builds a team set from the selected tournament and then includes historical matches from any tournament if either side is one of those teams.

`TeamStrengthService.buildClubMatchesBefore()` applies a similar team-membership expansion to completed schedules. This can be a deliberate way to use a club's results across competitions for strength estimation, but it means the resulting sample is not a pure competition-only sample. For `CLUB_OFFICIAL_OTHER`, the team set is especially broad because the loader has collapsed 119 source labels into the same tournament display name.

Recommendation: keep competition identity/source label as a first-class model key for the generic bucket, and make cross-competition team evidence an explicit, separately testable training policy. Do not silently treat `CLUB_OFFICIAL_OTHER` as a single league.

## Finding 3 — team alias exact-scope conflicts vs normalized fallback collisions

The team mapping file contains 24,564 rows.

- No exact normalized alias was found mapped to different standard teams across competition scopes in this snapshot.
- The translator's looser `canonicalClubName` fallback (which removes club tokens such as FC/FK/AC/SC) produced 75 keys with more than one standard name.
- 48 keys had different standard names tied at the highest source priority: 17 global, 14 `CLUB_FRIENDLY`, and 17 `CLUB_OFFICIAL_OTHER`.

These are not all proven different clubs; some may be harmless naming variants. However, the old fallback map silently retained whichever equal-priority row appeared first, making fuzzy translation order-dependent. The translator now blocks ambiguous normalized fallback keys while preserving exact alias matches. A regression fixture also verifies that a competition-scoped ambiguity cannot fall through to a global fuzzy mapping.

## Changes made in this phase

1. Preserve known official long-tail leagues, cups, super cups, playoffs, and continental club competitions as `OFFICIAL` even when they still use the generic `CLUB_OFFICIAL_OTHER` code.
2. Keep five generic labels unclassified: `杯赛`, `俱乐部赛`, `俱乐部杯`, `公开赛杯`, `联赛杯`.
3. Apply the ambiguous-label override at Java CSV load time, so the currently checked-in CSV's stale friendly/official values do not bypass the safety rule.
4. Reject equal-priority ambiguous club-token fallback mappings instead of choosing by CSV row order.
5. Add Node and Java regression coverage for classification and alias fallback behavior.

## Not changed / next design task

- The checked-in historical CSV was not rewritten.
- The broad `CLUB_OFFICIAL_OTHER` tournament/model identity has not yet been redesigned. This needs a separate model-key and sample-selection change, because simply splitting display labels without changing the team-expansion logic would leave cross-competition leakage in place.
- No historical records were individually re-verified against external competition records in this phase; the known-source list is based on the repository's existing named source labels and their established official-competition semantics.
