# Official 2025/26 competition-calendar anchors for Football-Data UK H2H review

Status: **RESEARCH EVIDENCE ONLY — NOT AN APPROVED SEASON INVENTORY OR DATE-BOUNDARY SIGN-OFF**

Review date: 2026-12-30  
Scope: Football-Data UK season code `2526` only. This document records calendar dates publicly announced by league/competition authorities. It does not infer a complete season interval from a directory code or from the first/last match found in a CSV.

## 1. Why this is not yet a production boundary

An official calendar announcement may specify an opening weekend, a final regular-season round, or a play-off period rather than a single exact competition-wide start/end date. Some competitions have split phases, post-season play-offs, postponed fixtures, or separate governing bodies for different divisions. A date anchor is therefore not automatically an approved half-open interval `[seasonStartInclusive, seasonEndExclusive)`.

Before production use, an independent reviewer must:
- establish whether the H2H source dataset includes regular-season matches only or also play-offs / post-season fixtures;
- reconcile official schedule windows with every completed source row and the exact CSV snapshot;
- resolve any postponed fixtures outside the nominal calendar window;
- sign the exact approved interval, expected completed-row count and row-set digest.

## 2. Official calendar anchors located

| Football-Data UK division | Competition represented by source label | Official 2025/26 calendar anchor | Evidence / current status |
|---|---|---|---|
| E0 | England Premier League | Opening round 15 Aug 2025; final round 24 May 2026 | Premier League announcement. Candidate calendar span only; confirm actual competition scope and fixtures. |
| E1 | England Championship | Opening weekend 8–10 Aug 2025; final regular-season day 2 May 2026 | EFL announcement. The final date refers to regular season; play-offs are separate. |
| E2 | England League One | Opening weekend 1–3 Aug 2025; final regular-season day 2 May 2026 | EFL announcement. Play-offs are separate. |
| E3 | England League Two | Opening weekend 1–3 Aug 2025; final regular-season day 2 May 2026 | EFL announcement. Play-offs are separate. |
| EC | England National League / Conference source label | No authoritative National League calendar evidence captured in this review | **UNRESOLVED** |
| SC0 | Scottish Premiership | Round 1 weekend 2–3 Aug 2025; round 38 weekend 16–17 May 2026 | SPFL official key dates. Post-split / play-off scope needs confirmation. |
| SC1 | Scottish Championship | Round 1 weekend 1–2 Aug 2025; round 36 on 1 May 2026 | SPFL official key dates. Promotion/relegation play-off scope needs confirmation. |
| SC2 | Scottish League One | Round 1 on 2 Aug 2025; round 36 on 2 May 2026 | SPFL official key dates. Play-off scope needs confirmation. |
| SC3 | Scottish League Two | Round 1 on 2 Aug 2025; round 36 on 2 May 2026 | SPFL official key dates. Play-off scope needs confirmation. |
| D1 | Germany Bundesliga | Opening match 22 Aug 2025; regular campaign concludes 16 May 2026 | Bundesliga/DFL announcement. Relegation play-offs are separate. |
| D2 | Germany 2. Bundesliga | Opening match 1 Aug 2025; regular campaign concludes 17 May 2026 | Bundesliga/DFL announcement. Relegation play-offs are separate. |
| I1 | Italy Serie A | League starts 23 Aug 2025 (advance fixtures) / 24 Aug 2025; concludes 24 May 2026 | Lega Serie A official communiqué. Calendar anchor only. |
| I2 | Italy Serie B | No Serie B-specific official calendar evidence captured in this review | **UNRESOLVED** |
| SP1 | Spain LALIGA EA SPORTS / Primera | Opening weekend 16–17 Aug 2025; final weekend 23–24 May 2026 | LALIGA official announcement. Calendar weekend, not a single-day boundary. |
| SP2 | Spain LALIGA HYPERMOTION / Segunda | Opening weekend 16–17 Aug 2025; regular season concludes 31 May 2026 | LALIGA official announcement. Promotion play-offs run separately in June. |
| F1 | France Ligue 1 | Opening weekend 15–17 Aug 2025; final matchday weekend 16–17 May 2026 | LFP/Ligue 1 official announcement. Matchday weekend, not a single-day boundary. |
| F2 | France Ligue 2 | No Ligue 2-specific official calendar evidence captured in this review | **UNRESOLVED** |
| N1 | Netherlands Eredivisie | No official Eredivisie calendar evidence captured in this review | **UNRESOLVED** |
| B1 | Belgium Jupiler Pro League | Competition start announced 25/26 Jul 2025; regular competition ends 22 Mar 2026; play-offs follow, scheduled into late May | Pro League official announcement. **Do not use one boundary until CSV regular-season/play-off scope and calendar revisions are reconciled.** |
| P1 | Portugal Liga Portugal / Primeira | No official Liga Portugal calendar evidence captured in this review | **UNRESOLVED** |
| T1 | Türkiye Süper Lig / top flight | Opening fixtures 8–11 Aug 2025; season ends 17 May 2026 | Turkish Football Federation official season plan. Calendar anchor only. |
| G1 | Greece Super League / Ethniki Katigoria source label | No authoritative competition calendar evidence captured in this review | **UNRESOLVED** |

## 3. Primary official sources

1. Premier League — 2025/26 season dates: https://www.premierleague.com/en/news/4171848
2. EFL — 2025/26 fixture and opening-weekend dates: https://www.efl.com/news/2025/june/26/the-2025-26-efl-fixtures-are-here/
3. EFL — 2025/26 regular-season final day: https://www.efl.com/news/2026/march/24/sky-bet-efl-end-of-season-schedule--now-confirmed/
4. SPFL — 2025/26 key dates: https://spfl.co.uk/news/key-dates-for-202526
5. Bundesliga / DFL — 2025/26 Bundesliga and Bundesliga 2 fixture dates: https://www.bundesliga.com/en/bundesliga/news/fixtures-2025-26-release-june-bayern-munich-dortmund-leverkusen-32514
6. Lega Serie A — Official Communiqué No. 197, 31 March 2025 (PDF): https://img.legaseriea.it/vimages/67eac2ea/197-date%20di%20inizio%20e%20conclusione%20Serie%20A%20Enilive%202025-2026.pdf
7. LALIGA — 2025/26 calendar and division dates: https://www.laliga.com/en-ES/news/laliga-ea-sports-2025-26-season-to-kick-off-on-the-weekend-of-august-17th
8. LFP / Ligue 1 — 2025/26 key dates: https://ligue1.com/en/articles/l1_article_2059-
9. Belgian Pro League — 2025/26 competition calendar: https://www.proleague.be/nieuws/grote-lijnen-van-seizoen-2025-2026-ligt-vast
10. Turkish Football Federation — 2025/26 professional league plans: https://www.tff.org/default.aspx?2707pg=31&ftxtID=47720&pageID=204

## 4. What remains open

- This is a partial official-calendar source collection for `2526`; it does not establish the exact official interval for all 22 divisions.
- The 2024/25 (`2425`) and 2026/27 (`2627`) calendars require separate evidence packages. Do not roll dates forward/backward from 2526.
- `EC`, `I2`, `F2`, `N1`, `P1`, and `G1` remain unresolved in this review.
- `B1` requires explicit handling of the regular season and play-off phase.
- All listed weekend ranges must be reconciled with exact fixture schedules and archived CSV rows before they can become approved half-open date intervals.
- No canonical competition/team identity mappings are approved by this document.

## 5. Production safety statement

This document is a research worksheet only. It does not modify the signed inventory, source identity registry, trusted signer scopes, import configuration, archive, live collection, or production data. Missing or ambiguous evidence remains fail-closed. The rolling H2H observation window remains 24 months.
