# Historical fixture evidence reconciliation

Audit date: 2026-12-21  
Base: `main` at `b7d888af4b28cbd2a2fbb19e32789954b648e824`  
Scope: external fixture-fact reconciliation for five unresolved FotMob candidate IDs. This report does not establish provider IDs or league attribution.

## Executive summary

- Three candidates have independently corroborated external fixture facts, subject to date-convention notes below.
- Two candidates have material team-field conflicts and must remain quarantined for manual review.
- The second-pass FotMob search-suggest audit returned no exact candidate-ID hits in 15 bounded GET requests. All five FotMob attributions therefore remain `UNKNOWN`.
- No production CSV, manifest, database, cache, model, or deployed service is changed by this report.

## Evidence and disposition

| Candidate ID | Candidate manifest facts | Independent evidence | Disposition |
|---|---|---|---|
| `1861033` | 2014-11-07, Örgryte–Assyriska FF, 1-1 | Swedish FA's 2014 annual report lists Örgryte IS–Assyriska FF 1-1 on 6 November 2014. | `FIXTURE_FACTS_CORROBORATED`; manifest date differs by one calendar day. |
| `1861034` | 2014-11-07, Hammarby TFF–Östers IF, 3-0 | Swedish FA's 2014 annual report lists IK Frej Täby–Östers IF 3-0 on 6 November 2014. Sveriges Radio independently reports Frej–Öster 3-0 in the first Superettan qualification match. | `TEAM_MISMATCH` / `SOURCE_CONFLICT`; do not rewrite the candidate row. |
| `1870064` | 2014-12-03, Gwangju FC–Gyeongnam FC, 3-1 | FBref's 2014 Korea Republic promotion/relegation playoff schedule lists the exact fixture, date, and score. The Korea Times reports the first-leg 3-1 result. | `FIXTURE_FACTS_CORROBORATED`. |
| `3214142` | 2019-11-08, Landskrona BoIS–Östers IF, 1-1 | Swedish FA and Superettan both report Landskrona BoIS–Östers IF 1-1 on 7 November 2019. The clubs' match record also lists 7 November. | `FIXTURE_FACTS_CORROBORATED`; manifest date differs by one calendar day. |
| `3214144` | 2019-11-08, Umeå–Hammarby TFF, 1-1 | Swedish FA and Superettan report Umeå FC–IK Frej 1-1 on 7 November 2019. | `TEAM_MISMATCH`; preserve original candidate fields and quarantine. |

### Primary and independent source references

1. Swedish Football Association, 2014 annual report, section “Kval till Superettan” (PDF, page 73):  
   https://svff.svenskfotboll.se/49ec74/globalassets/svff/dokumentdokumentblock/verksamhetsberattelser/vb2014.pdf#page=73  
   Records both Örgryte IS–Assyriska FF 1-1 and IK Frej Täby–Östers IF 3-0 on 6 November, plus their return legs.

2. Sveriges Radio, “Jätteskrällen: IK Frej nära superettan”, 6 November 2014:  
   https://www.sverigesradio.se/artikel/6011977  
   Independently reports Frej–Öster 3-0 and Örgryte–Assyriska 1-1 in the first qualification matches.

3. FBref, 2014 Korea Republic 1/2 Relegation/Promotion play-off scores and fixtures:  
   https://fbref.com/en/comps/262/2014/schedule/2014-Korea-Republic-12-RelegationPromotion-play-off-Scores-and-Fixtures  
   Lists Gwangju 3-1 Gyeongnam on 3 December 2014.

4. The Korea Times, “Gwangju FC earns promotion to first division football league for next season”, 6 December 2014:  
   https://www.koreatimes.co.kr/sports/20141206/gwangju-fc-earns-promotion-to-first-division-football-league-for-next-season  
   Confirms the first-leg 3-1 win and the promotion playoff context.

5. Swedish Football Association, “Oavgjorda matcher i kvalet till Superettan”, 7 November 2019:  
   https://www.svenskfotboll.se/nyheter/cuper/2019/11/s1-kval-till-superettan/  
   Explicitly records Umeå FC–IK Frej 1-1 and Landskrona BoIS–Östers IF 1-1.

6. Superettan, “1–1 i båda kvalmötena”, 7 November 2019:  
   https://superettan.se/nyheter/1-1-i-bada-kvalmotena/  
   Independently confirms both 2019 fixtures and scores.

7. Landskrona BoIS official match page:  
   https://landskronabois.se/match/landskrona-bois-osters-if-20191107/  
   Lists Landskrona BoIS 1-1 Östers IF on Thursday 7 November 2019.

8. Östers IF official match page:  
   https://ostersif.se/svff-matcher/2019-11-07-1900-landskrona-bois-vs-osters-if-4402492  
   Lists the same 1-1 fixture and “Kval till Superettan”, 7 November 19:00.

## Date handling

The candidate manifest dates for the Swedish fixtures are one calendar day later than the Swedish FA / club / competition records:
- 2014 candidates `1861033` and `1861034`: manifest 7 November; official local match date 6 November.
- 2019 candidates `3214142` and `3214144`: manifest 8 November; official local match date 7 November.

This report records the discrepancy without guessing whether it is caused by UTC conversion, provider date semantics, or a candidate-row error. Do not normalize or rewrite dates without inspecting the underlying timestamp provenance.

## FotMob attribution status

The bounded second-pass search-suggest run:
- Workflow run: https://github.com/jasonsz2022/lottery-football/actions/runs/50689495221
- 15 requests across five candidates; all HTTP 200 and all returned `total=0`.
- No exact match-ID payload was returned for any candidate.
- Result for all five: `NOT_FOUND_IN_FOLLOWUP_SEARCH_UNKNOWN`.

A zero-result search is not evidence that a match does not exist and does not establish or disprove a league mapping. Accordingly, the FotMob match ID / league ID relationship for all five candidates remains `UNKNOWN`. External fixture evidence cannot substitute for a provider payload containing the exact match ID and league ID.

## Required handling

1. Keep `1861033`, `1870064`, and `3214142` as externally corroborated fixture facts, with the date discrepancy for the Swedish rows visible.
2. Quarantine `1861034` and `3214144` as team-field conflicts. Do not silently replace Hammarby TFF with IK Frej.
3. Keep all five FotMob attributions `UNKNOWN` until direct exact-ID plus league-ID evidence is obtained.
4. Do not use these external findings to infer FotMob league IDs.
5. Do not modify formal historical CSV, manifest, DB, cache, model, or deployed service as part of this audit.

## Safety and change scope

This PR adds only this evidence report under `reports/`. It does not change production data, source code, runtime configuration, databases, caches, models, or services. No provider endpoint was called as part of this report commit.
