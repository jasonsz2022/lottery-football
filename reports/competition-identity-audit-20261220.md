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


## Follow-up implementation — source-scoped model isolation

The first audit found that the generic `CLUB_OFFICIAL_OTHER` enum value was being treated as if it were one competition. A follow-up patch now applies a stricter policy for this bucket:

- Historical samples are selected by normalized exact `sourceCompetition` equality, not by the shared display name.
- Prediction and pre-season model cache keys include the normalized source-competition identity, preventing one cup/league's cached model from being reused for another.
- Completed schedules in this bucket are admitted only when their `groupName` matches the target source competition. Team-membership expansion across other source competitions is disabled for this bucket.
- If a `CLUB_OFFICIAL_OTHER` prediction has no source competition label, the model uses an empty sample rather than silently pooling unrelated competitions.
- Completed schedules with generic ambiguous labels are source-classified as `UNCLASSIFIED`.

This is deliberately conservative: it prevents cross-competition leakage, but a schedule provider whose `groupName` does not match the historical source label will not contribute that schedule to this model until a verified alias mapping is introduced. Exact source-label alias normalization currently trims, lowercases, and removes punctuation/spacing; it does not guess semantic equivalence.

A Java regression test verifies that an English FA Cup model request retrieves FA Cup history only, excludes unresolved rows, and returns no samples for an unknown or missing source label.


## Follow-up — reviewed source-label aliases

A shared `CompetitionSourceIdentity` utility now canonicalizes only reviewed equivalences before source-scoped history selection, model-cache key construction, and schedule-context comparison:

- `英格兰足总杯` → `英足总杯`
- `英格兰联赛杯` → `英联赛杯`
- `英格兰社区盾` / `社区盾杯` → `英社区盾`
- `法国超级杯` → `法超杯`

Recognized round suffixes are removed before comparison. Unknown labels remain distinct and blank labels remain unusable; no fuzzy semantic matching is performed. The same canonical identity is used by `DataRepository` and `TeamStrengthService`, preventing a mismatch where the historical query, completed schedule filter, and model cache would otherwise use different source keys.

Regression tests cover each reviewed alias, round suffix handling, unknown-label separation, and DataRepository retrieval through an alias. More provider-specific aliases should only be added after checking actual source payloads and competition identity, not by guessing from similar names.


## Stage 14 row-level evidence update (2022)
- Added row-level independent schedule evidence for the 2022 tranche: 8/8 candidate fixtures (4 Korean + 4 Swedish) now have independent FBref source URLs and explicit fixture review notes in the candidate manifest.
- Korean candidates match the 2022 Korea Republic 1/2 Relegation/Promotion play-off schedule: FC Anyang–Suwon 0-0; Daejeon Hana–Sangmu 2-1; Sangmu–Daejeon Hana 0-4; Suwon–FC Anyang candidate 1-1 regulation-time vs FBref 2-1 after extra time (FBref marks Required Extra Time). Source: https://fbref.com/en/comps/262/2022/schedule/2022-Korea-Republic-12-RelegationPromotion-play-off-Scores-and-Fixtures
- Swedish candidates match the 2022 Swedish 2/3 Relegation/Promotion play-off schedule: Sandvikens IF–Örgryte 0-2; Falkenberg–Östersund 1-1; Örgryte–Sandvikens IF 2-3; Östersund–Falkenberg 2-0. The first-leg FotMob candidate dates are one calendar day later than the Swedish local schedule dates; return-leg dates align. Source: https://fbref.com/en/comps/152/2022/2022-Swedish-23-RelegationPromotion-play-offs-Stats
- Rolling row-level ledger count: 32/78 independently corroborated (8 each in 2022, 2023, 2024 and 2025); 46/78 remain NOT_ROW_VERIFIED. The prior season-level audit is not promoted to row-level verification.
- All 78 remain UNVERIFIED at the provider numeric FotMob event-ID → league-ID layer. Fixture-level evidence does not establish the provider event-to-league crosswalk; the prior FotMob HTTP 403 result remains unchanged.
- No historical_matches.csv rewrite, importer execution, database/cache mutation, deployed-service change, or merge.


## Stage 14 row-level evidence update (2021)
- Added independent FBref schedule references and row-level notes for all 6 candidate fixtures present in the 2021 tranche: 4 Swedish and 2 Korean. The 2021 Korea playoff was a two-leg tie, so this tranche contains 6 rows, not 8.
- Swedish 2/3 playoff: Dalkurd–GAIS 2-1; Skövde–Akropolis IF 3-0; GAIS–Dalkurd 1-1; Akropolis IF–Skövde 0-0. All pairings and scores match the FBref season schedule. The two first-leg candidate dates are one calendar day later than Swedish local schedule dates.
- Korea 1/2 playoff: Daejeon Hana–Gangwon FC 1-0 and Gangwon FC–Daejeon Hana 4-1. Both legs match the FBref season schedule.
- Sources: https://fbref.com/en/comps/152/2021/schedule/2021-Swedish-23-RelegationPromotion-play-offs-Scores-and-Fixtures and https://fbref.com/en/comps/262/2021/schedule/2021-Korea-Republic-12-RelegationPromotion-play-off-Scores-and-Fixtures
- Rolling row-level ledger count: 38/78 independently corroborated (2021: 6; 2022–2025: 8 each); 40/78 remain NOT_ROW_VERIFIED.
- All 78 remain unverified at provider numeric FotMob event-ID → league-ID layer. Independent fixture corroboration does not establish provider event-to-league mapping.
- No historical_matches.csv rewrite, importer execution, database/cache mutation, deployed-service change, or merge.

## Stage 14 row-level fixture evidence update (2020)
- Added independent FBref schedule evidence and row-level review notes for all 4 candidate fixtures present in the 2020 tranche. The manifest contains no 2020 Korean Play-offs 1/2 candidates; the four 2020 rows are all Swedish.
- Swedish 2/3 playoff: Landskrona BoIS–Dalkurd 2-0; Brommapojkarna–Trelleborg 1-1; Dalkurd–Landskrona BoIS 1-1; Trelleborg–Brommapojkarna 1-1 at regulation time. All four pairings and regulation scores match the FBref season schedule.
- The two first-leg candidate dates (2020-12-10) are one calendar day later than FBref's Swedish local schedule date (2020-12-09); return-leg dates align. For Trelleborg–Brommapojkarna, FBref additionally records Trelleborg winning the penalty shoot-out after extra time; the candidate 1-1 is the regulation score, not the post-extra-time/penalty outcome.
- Source: https://fbref.com/en/comps/152/2020/schedule/2020-Swedish-23-RelegationPromotion-play-offs-Scores-and-Fixtures
- Rolling row-level ledger count: 42/78 independently corroborated (2020: 4; 2021: 6; 2022–2025: 8 each); 36/78 remain NOT_ROW_VERIFIED.
- All 78 remain unverified at provider numeric FotMob event-ID → league-ID layer. Independent fixture facts do not establish the provider event-to-league crosswalk; the previous FotMob HTTP 403 result remains unchanged.
- No historical_matches.csv rewrite, importer execution, database/cache mutation, deployed-service change, or merge.

## Stage 14 row-level fixture evidence update (2019)
- Added independent schedule references and row-level review notes for all 6 candidate fixtures present in the 2019 tranche: 4 Swedish and 2 Korean. Korea's 2019 promotion/relegation playoff was a two-leg tie, so there are 2 Korean candidates in this tranche.
- Swedish 2/3 playoff: Landskrona BoIS–Öster 1-1; Umeå FC–IK Frej Täby 1-1; Öster–Landskrona BoIS 1-0; IK Frej Täby–Umeå FC 2-2. All pairings and regulation scores match FBref. The two first-leg candidate dates are one calendar day later than the Swedish local schedule dates. Candidate Hammarby TFF names are reconciled using the previously verified IK Frej Täby → Hammarby TFF historical alias; this does not imply Hammarby IF identity.
- Korea 1/2 playoff: Busan IPark–Gyeongnam 0-0 and Gyeongnam–Busan IPark 0-2 match FBref's two-leg schedule; Busan IPark won 2-0 on aggregate.
- Sources: https://fbref.com/en/comps/152/2019/schedule/2019-Swedish-23-RelegationPromotion-play-offs-Scores-and-Fixtures and https://fbref.com/en/comps/262/2019/schedule/2019-Korea-Republic-12-RelegationPromotion-play-off-Scores-and-Fixtures. Contemporary Swedish competition organizer preview: https://superettan.se/nyheter/sa-spelas-kvalet-till-allsvenskan-och-superettan/.
- Rolling row-level ledger count: 48/78 independently corroborated (2019: 6; 2020: 4; 2021: 6; 2022–2025: 8 each); 30/78 remain NOT_ROW_VERIFIED.
- All 78 remain unverified at provider numeric FotMob event-ID → league-ID layer. Fixture corroboration does not establish provider crosswalk; the previous FotMob HTTP 403 result remains unchanged.
- No historical_matches.csv rewrite, importer execution, database/cache mutation, deployed-service change, or merge.

## Stage 14 row-level fixture evidence update (2018)
- Added independent source references and row-level notes for all 6 candidate fixtures present in the 2018 tranche: 4 Swedish and 2 Korean. Korea's 2018 promotion/relegation playoff was a two-leg tie, so there are 2 Korean candidates.
- Swedish 2/3 playoff: Oskarshamns AIK–Varbergs BoIS 4-2; Syrianska FC–IFK Värnamo 1-0; Varbergs BoIS–Oskarshamns AIK 2-0; IFK Värnamo–Syrianska FC 2-2. The Swedish FA's contemporary reports independently confirm all pairings and scores. The candidate date for Syrianska–Värnamo is 2018-11-15 while the Swedish FA records the local match date as 2018-11-14; this one-day discrepancy is recorded without assuming its cause.
- Korea 1/2 playoff: Busan IPark–FC Seoul 1-3 (2018-12-06) and FC Seoul–Busan IPark 1-1 (2018-12-09) match FBref; contemporary Yonhap reports independently corroborate both legs. FC Seoul won 4-2 on aggregate.
- Sources: Swedish FA first-leg report https://www.svenskfotboll.se/nyheter/serier/2018/11/kval-fordel-syrianska-och-oskarshamn/; Swedish FA return-leg report https://www.svenskfotboll.se/nyheter/serier/2018/11/s1-varberg-och-syrianska-klara-for-superettan/; Korea FBref schedule https://fbref.com/en/comps/262/2018/schedule/2018-Korea-Republic-12-RelegationPromotion-play-off-Scores-and-Fixtures; Yonhap first-leg report https://en.yna.co.kr/view/AEN20181206010600315 and second-leg report https://en.yna.co.kr/view/AEN20181209003700315.
- Rolling row-level ledger count: 54/78 independently corroborated (2018: 6; 2019: 6; 2020: 4; 2021: 6; 2022–2025: 8 each); 24/78 remain NOT_ROW_VERIFIED.
- All 78 remain unverified at provider numeric FotMob event-ID → league-ID layer. Fixture corroboration does not establish provider crosswalk; prior FotMob historical requests returned HTTP 403.
- No historical_matches.csv rewrite, importer execution, database/cache mutation, deployed-service change, or merge.

## Stage 14 row-level fixture evidence update (2017)
- Added independent evidence and row-level notes for all 6 candidate fixtures in the 2017 tranche: 4 Swedish and 2 Korean. The Korean promotion/relegation playoff was a two-leg tie, hence 2 Korean candidates.
- Sweden: Akropolis–IK Frej 1-1; Mjällby–Örgryte 2-1; IK Frej–Akropolis 0-0; Örgryte–Mjällby candidate 2-1 in regulation, with RSSSF recording 3-1 after extra time. Svensk Elitfotboll's contemporary 2017 schedule confirms the two pairings and local dates (8 and 11 November); the two candidate first-leg dates are 9 November, one day later, and the discrepancy is retained without assuming cause. Hammarby TFF in the candidate rows is reconciled with IK Frej via the already verified historical alias overlay; it is not Hammarby IF.
- Korea: Busan IPark–Sangju Sangmu 0-1 (2017-11-22); Sangju Sangmu–Busan IPark candidate 0-1 is the regulation score on 2017-11-26. FBref and RSSSF confirm both legs; FBref records the second leg as 0-1 after extra time and Sangju's 5-4 penalty win.
- Sources: Svensk Elitfotboll contemporary schedule https://svenskelitfotboll.se/sa-har-spelas-kvalet-till-allsvenskan-och-superettan/; RSSSF Sweden 2017 results https://www.rsssf.org/tablesz/zwed2017.html; FBref Korea 2017 schedule https://fbref.com/en/comps/262/2017/schedule/2017-Korea-Republic-12-RelegationPromotion-play-off-Scores-and-Fixtures; RSSSF Korea 2017 results https://www.rsssf.org/tabless/skor2017.html.
- Rolling row-level ledger count: 60/78 independently corroborated (2017: 6; 2018: 6; 2019: 6; 2020: 4; 2021: 6; 2022–2025: 8 each); 18/78 remain NOT_ROW_VERIFIED.
- All 78 remain unverified at provider numeric FotMob event-ID → league-ID layer. Fixture corroboration does not establish provider crosswalk; prior FotMob historical requests returned HTTP 403.
- Manifest/report-only update. No historical_matches.csv rewrite, importer execution, database/cache mutation, deployed-service change, or merge.

## Stage 14 row-level fixture evidence update (2016)
- Added independent evidence and row-level notes for all 6 candidate fixtures in the 2016 tranche: 4 Swedish and 2 Korean.
- Sweden: Norrby IF–Assyriska FF 2-0; Assyriska FF–Norrby IF 2-2; Vasalunds IF–Syrianska FC 0-2; Syrianska FC–Vasalunds IF 3-1. The Swedish FA's 2016 annual report confirms all four results and local dates. Sveriges Radio independently reports the Norrby tie and its 2-0/2-2 legs; SVT independently reports the Syrianska/Vasalund 0-2/3-1 tie. Candidate dates for three fixtures are one day later than the Swedish FA local dates (Nov 10 vs Nov 9; Nov 14 vs Nov 13; Nov 17 vs Nov 16); these discrepancies are preserved without assuming cause.
- Korea: Gangwon FC–Seongnam FC 0-0 (2016-11-17) and Seongnam FC–Gangwon FC 1-1 (2016-11-20). FBref and contemporary Yonhap reports independently confirm both legs; Gangwon advanced on away goals.
- Sources: Swedish FA 2016 annual report https://svff.svenskfotboll.se/49ec74/globalassets/svff/dokumentdokumentblock/verksamhetsberattelser/vb2016.pdf#page=73; Sveriges Radio https://www.sverigesradio.se/artikel/6562068; SVT https://www.svt.se/sport/fotboll/syrianska-hanger-kvar-i-superettan?lokalmeny=1; FBref Korea 2016 schedule https://fbref.com/en/comps/262/2016/schedule/2016-Korea-Republic-12-RelegationPromotion-play-off-Scores-and-Fixtures; Yonhap first-leg report https://en.yna.co.kr/view/AEN20161117011000315 and second-leg report https://en.yna.co.kr/view/AEN20161120003600315.
- Rolling row-level ledger count: 66/78 independently corroborated (2016: 6; 2017–2019: 6 each; 2020: 4; 2021: 6; 2022–2025: 8 each); 12/78 remain NOT_ROW_VERIFIED.
- All 78 remain unverified at provider numeric FotMob event-ID → league-ID layer. Fixture corroboration does not establish provider crosswalk; prior FotMob historical requests returned HTTP 403.
- Manifest/report-only update. No historical_matches.csv rewrite, importer execution, database/cache mutation, deployed-service change, or merge.

### Stage 14 row-level fixture evidence update (2015)
- Independently corroborated all 6 candidate fixtures in the 2015 tranche: 4 Swedish and 2 Korean. Both countries' playoffs were two-leg ties in this candidate set.
- FBref's Swedish schedule confirms all four pairings and regulation scores. The two Swedish first-leg candidate dates are one day later than the schedule's Swedish local dates; the discrepancy is retained without assuming cause. The Frej/Hammarby TFF historical club-name reconciliation uses only the previously verified IK Frej alias; it is not Hammarby IF.
- The Mjällby–Örgryte return leg is recorded as 1-0 at regulation time; FBref notes Örgryte advanced after extra time. Korea's Suwon FC–Busan IPark legs match FBref exactly: 1-0 and 0-2, Suwon winning 3-0 on aggregate.
- Rolling ledger: 72/78 row-level fixture facts independently corroborated; 6 remain NOT_ROW_VERIFIED. All 78 provider event-ID → league-ID mappings remain unverified; independent fixture evidence is not an authoritative FotMob crosswalk.
- Manifest/report-only update. No historical_matches.csv rewrite, importer execution, database/cache mutation, deployed-service change, or merge. PR remains Draft.

### Stage 14 row-level fixture evidence update (2014)
- Independently corroborated all 6 candidate fixtures in the 2014 tranche: 4 Swedish and 2 Korean. The Swedish schedule confirms all four pairings and regulation scores; the two first-leg candidate dates are one day later than the Swedish local schedule dates, while return-leg dates align.
- The Swedish Frej fixtures use the previously verified IK Frej / Hammarby TFF historical alias overlay. This is not Hammarby IF. Assyriska advanced over Örgryte on away goals after a 1-1 aggregate; Frej advanced over Öster 5-3 on aggregate.
- Korea's Gwangju FC–Gyeongnam two-leg playoff matches FBref exactly: 3-1 on 2014-12-03 and 1-1 on 2014-12-06; Gwangju won 4-2 on aggregate.
- Rolling ledger: 78/78 row-level fixture facts independently corroborated; 0 remain NOT_ROW_VERIFIED. All 78 provider event-ID → league-ID mappings remain unverified; fixture corroboration is not an authoritative FotMob crosswalk.
- Manifest/report-only update. No historical_matches.csv rewrite, importer execution, database/cache mutation, deployed-service change, or merge. PR remains Draft.


## Stage 15 — public-source search for event-ID → FotMob league-ID provenance (2026-12-21)
- Reopened the 78-row provenance question with a narrow target: evidence must bind an individual FotMob match/event ID to league ID 172 (Sweden) or 9422 (Korea). Fixture facts, team overlap, season labels, and the unqualified competition name are not sufficient.
- Searched the public web for representative candidate event IDs from the 2014, 2015, and 2023 tranches, including 1861033, 2133920, and 4374188, together with their fixture identities. No indexed football match record or event-to-league association was returned. Global GitHub code search for these numeric IDs likewise returned no relevant football record.
- Checked the public FotMob match-page URL pattern for a representative event and the public league-data URLs for IDs 172 and 9422. These URLs were not retrievable through the available public web reader. This is an access limitation, not evidence that the records do not exist.
- Found third-party FotMob scraper documentation describing match-level output fields matchId, leagueId, and leagueName; this confirms that a suitable field-level crosswalk can exist in a captured match dataset, but the documentation does not publish the 78 candidate records or their values. References: https://apify.com/incognito_mode/fotmob-matches-scraper and https://apify.com/scraplify/fotmob-match-details-scraper.
- Open-source FotMob client documentation also describes match-detail retrieval by match ID, but no retrieved candidate payload bound any of the 78 IDs to 172 or 9422. Reference: https://github.com/ccdejene/fotmob-mcp/blob/main/docs/fotmob-api.md.
- No new event-specific authoritative mapping was obtained. The 78 manifest rows therefore remain UNVERIFIED_HTTP_403_NO_AUTHORITATIVE_EVENT_TO_LEAGUE_CROSSWALK; no value was inferred from team, date, score, domestic league membership, or the Play-offs 1/2 label.
- Safe disposition remains unchanged: retain the provider-qualified runtime keys, keep the historical rows unqualified and excluded from both provider-specific source pools, and defer any row migration until an actual match-level payload or equivalent authoritative record exposes both event ID and league ID.
- This was a read-only research pass. No historical CSV, manifest status, importer, model code, database, runtime cache, or deployed service was changed. PR remains Draft/open/unmerged.

## Stage 16 — third-party match-level data acquisition path (2026-12-21)
- A public Apify FotMob Matches Scraper description documents a date/date-range extraction mode and an output schema containing `matchId`, `leagueId`, `leagueName`, UTC kickoff, teams, scores, and a FotMob match URL. Its documentation says it covers matches across competitions and allows filtering by FotMob league ID. Public documentation: https://apify.com/incognito_mode/fotmob-matches-scraper.
- A second community-maintained Apify match-details scraper documents per-match output fields `matchId`, `leagueId`, `leagueName`, and match facts, accepting FotMob match IDs or URLs. Its public example is a 2024 Premier League fixture; it does not publish any of the 78 candidate rows. Public documentation: https://apify.com/scraplify/fotmob-match-details-scraper.
- This identifies a potentially practical acquisition route that may avoid the GitHub-hosted runner's direct FotMob HTTP 403: collect daily match records for the 78 candidate dates, then perform exact numeric matchId joins and inspect leagueId/leagueName. The first actor's documented output is the more direct fit because it exposes both IDs in one date-based record.
- Evidence limitation: both actors are third-party/community-maintained scrapers, not a FotMob-published authoritative crosswalk. No actor was run, no account/paid service was accessed, and no candidate output was obtained in this pass. Even if retrieved, records should be retained with source/run metadata and independently sanity-checked against the corresponding FotMob match page or another trusted event-level record before any historical migration.
- Therefore no provider mapping status changes: all 78 manifest rows remain `UNVERIFIED_HTTP_403_NO_AUTHORITATIVE_EVENT_TO_LEAGUE_CROSSWALK`. No values were inferred from the actor schemas or examples.
- Safe disposition unchanged: keep provider-qualified runtime keys isolated; keep unqualified historical rows excluded from both source-specific model pools; do not rewrite historical rows until actual event-level evidence is captured and reviewed.
- Read-only research/documentation only. No manifest values, historical CSV, importer, model code, database, runtime cache, or deployed service changed. PR remains Draft/open/unmerged.

## Stage 17 — bounded Apify sample-run design (2026-12-21)
- Compared the first date-based community Actor (`incognito_mode/fotmob-matches-scraper`) with a second community Actor (`fetchfinch/fotmob-data-scraper`). Both document match records carrying match ID and league context. The first Actor has a more explicit date-array input and per-match pricing; the second documents date ranges and normalized `matchId`/league fields but has very low usage history. Neither is official FotMob software.
- The first Actor's documented input supports exact `dates` (YYYYMMDD), `leagueIds`, `status`, `timezone`, `maxConcurrency`, `requestDelaySecs`, and `maxItems`. Its published starting price is $3 per 1,000 successful match records; the Actor page says Apify Free includes $5 monthly platform credit and no credit card is required. Pricing/usage can change; inspect the live cap before starting. References: https://apify.com/incognito_mode/fotmob-matches-scraper/input-schema ; https://apify.com/incognito_mode/fotmob-matches-scraper ; https://apify.com/pricing.
- Prepared a small diagnostic sample based on actual manifest rows, including both expected league IDs and a known Sweden date-offset edge:
  - 2014-11-06 and 2014-11-07: Swedish candidate IDs 1861033 and 1861034 (stored candidate date 2014-11-07; independent Swedish local schedule date is 2014-11-06).
  - 2014-12-03: Korean candidate ID 1870064.
  - 2019-11-07 and 2019-11-08: Swedish candidate IDs 3214142 and 3214144 (stored candidate date 2019-11-08).
  - 2025-12-07: Korean candidate ID 5078166.
- Proposed bounded Actor input (not executed): `dates=["20141106","20141107","20141203","20191107","20191108","20251207"]`, `leagueIds=["172","9422"]`, `status="finished"`, `timezone="UTC"`, `maxConcurrency=1`, `requestDelaySecs=2`, `maxItems=100`, proxy enabled. Six dates and both league filters limit scope; maxItems is an additional record cap. The result must be joined by exact numeric matchId, not team/date/score alone. If a candidate ID is absent, that is a failed/unknown lookup, not evidence of the other league.
- Acceptance test for any returned rows: (1) exact candidate matchId appears once; (2) its leagueId equals exactly one of 172/9422; (3) team names, score, and kickoff are consistent with the independent row ledger; (4) duplicate IDs, missing leagueId, or contradictory leagueId are quarantined. A third-party Actor result is provisional provenance and should be preserved with run ID, dataset ID, retrieval timestamp, raw record, and source Actor/version before any migration. Cross-check a small subset against an independently retrievable match-detail payload if possible.
- Execution boundary: no Apify account was accessed, no Actor was started, no API token was requested or stored, and no charge was incurred in this pass. Running the Actor requires an Apify account/token or the user's explicit browser-session action. The test input is a reproducible proposal only.
- No manifest statuses changed: all 78 remain `UNVERIFIED_HTTP_403_NO_AUTHORITATIVE_EVENT_TO_LEAGUE_CROSSWALK`. No historical CSV, importer, model code, database, runtime cache, or deployed service changed. PR remains Draft/open/unmerged.

## Stage 18 — unauthenticated FotMob search-surface investigation (2026-12-21)
- Identified a separate public search route documented by a third-party FotMob research skill: `GET https://apigw.fotmob.com/searchapi/suggest?term=<url-encoded query>&lang=en`. The documented `matchSuggest[].options[].payload` fields include numeric `id` (matchId), `leagueId`, `leagueName`, `matchDate`, `homeScore`, and `awayScore`. This is a better-shaped potential crosswalk than relying on match-detail endpoints alone. Reference: https://www.browse.sh/skills/fotmob.com/find-stats-y2yyf7 (updated 2026-06-07).
- The same documentation says this search route is unauthenticated and does not require an API key. Separate open-source FotMob client documentation also lists search/suggest and match-detail methods, but it does not supply any of the 78 candidate event records or their provider league IDs. Reference: https://github.com/writeshh/FotMob-API.
- Attempted to retrieve the documented search URL for representative Swedish and Korean fixtures through the available public web reader; the reader returned an inaccessible-URL error. Direct public FotMob match URLs for representative IDs 1861033, 1870064, 3214142, and 5078166 were also inaccessible through that reader. This is a limitation of the available retrieval surface; it is not evidence that FotMob itself returns an error or that the records are absent.
- Searched the public web for those numeric IDs with their fixture identities. No indexed result directly bound any candidate ID to league ID 172 or 9422. Search results for the 2014 Swedish and Korean playoff fixtures corroborate match facts only; they do not contain FotMob provider IDs or the event-to-league mapping. Example fixture references: https://en.wikipedia.org/wiki/2014_Superettan and https://en.wikipedia.org/wiki/2014_K_League_Challenge.
- No new event-specific provider mapping was obtained. All 78 manifest rows remain `UNVERIFIED_HTTP_403_NO_AUTHORITATIVE_EVENT_TO_LEAGUE_CROSSWALK`; no status or candidate league assignment was changed.
- Practical next acquisition path, without Apify: a normal browser session capable of opening the public search URL could query the six already selected sample fixtures (or all 78 fixture queries) and preserve the raw JSON response with retrieval timestamp and URL. This must be an ordinary public read; no token, proxy, stealth, anti-bot bypass, or account is required or proposed. If the search endpoint does not return a candidate in `matchSuggest`, classify it as unknown rather than infer the league.
- No Apify account was accessed, no Actor was run, no token was requested or stored, and no charge was incurred. No historical CSV, manifest, importer, model code, database, runtime cache, or deployed service was changed. PR remains Draft/open/unmerged.

## Stage 19 — manual read-only FotMob search-suggest sample workflow (2026-12-21)
- Added `.github/workflows/fotmob-search-suggest-sample-audit.yml`, triggered only by `workflow_dispatch`. It has `contents: read` permission, no secrets, no scheduled or push trigger, no repository write, and uploads raw search responses plus a structured result artifact for 30 days.
- Added `scripts/audit-fotmob-search-suggest.mjs`. It issues exactly six sequential HTTP GET requests to `https://apigw.fotmob.com/searchapi/suggest?term=...&lang=en`, using six fixed search terms tied to the already reviewed sample candidate IDs: 1861033, 1861034, 1870064, 3214142, 3214144, and 5078166. Default delay is 2 seconds; accepted manual input is bounded to 2,000–30,000 ms; each request has a 15-second timeout and there are no retries.
- The script reads the committed 78-row candidate manifest read-only and joins each sample by exact numeric event ID. It extracts only `matchSuggest[].options[].payload`, preserving raw JSON and response URLs/statuses in the artifact.
- Classification is deliberately fail-closed: one exact ID with leagueId 172 or 9422 is compared against the row's current candidate league hypothesis. A match and a contradiction receive distinct statuses; duplicate exact IDs, missing leagueId, or any unexpected leagueId are quarantined for review. No exact hit or failed request is UNKNOWN, not proof of absence or wrong attribution.
- Added offline tests for the six-ID cap, payload extraction, exact-ID requirement, valid league ID, duplicate IDs, missing league ID, and unexpected league ID. Updated the existing offline test workflow to run these tests on relevant branch/PR changes. CI execution is pending; no test pass is claimed yet.
- The new live workflow has not been dispatched. No FotMob requests were made by this implementation step. The 78 manifest provider-mapping statuses remain unchanged at `UNVERIFIED_HTTP_403_NO_AUTHORITATIVE_EVENT_TO_LEAGUE_CROSSWALK`.
- No Apify account, API token, proxy, stealth, or anti-bot bypass is used. No historical CSV, importer, model code, database, runtime cache, or deployed service is modified. PR remains Draft/open/unmerged.
