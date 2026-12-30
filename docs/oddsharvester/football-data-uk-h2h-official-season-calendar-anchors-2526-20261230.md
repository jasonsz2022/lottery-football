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
| EC | England National League / Conference source label | Opening day 9 Aug 2025; regular-season final day 25 Apr 2026 | National League final-day confirmation is official; opening date currently supported by a club reproducing the league announcement, so independently capture the league's original opening-day notice before sign-off. Play-offs are separate. |
| SC0 | Scottish Premiership | Round 1 weekend 2–3 Aug 2025; round 38 weekend 16–17 May 2026 | SPFL official key dates. Post-split / play-off scope needs confirmation. |
| SC1 | Scottish Championship | Round 1 weekend 1–2 Aug 2025; round 36 on 1 May 2026 | SPFL official key dates. Promotion/relegation play-off scope needs confirmation. |
| SC2 | Scottish League One | Round 1 on 2 Aug 2025; round 36 on 2 May 2026 | SPFL official key dates. Play-off scope needs confirmation. |
| SC3 | Scottish League Two | Round 1 on 2 Aug 2025; round 36 on 2 May 2026 | SPFL official key dates. Play-off scope needs confirmation. |
| D1 | Germany Bundesliga | Opening match 22 Aug 2025; regular campaign concludes 16 May 2026 | Bundesliga/DFL announcement. Relegation play-offs are separate. |
| D2 | Germany 2. Bundesliga | Opening match 1 Aug 2025; regular campaign concludes 17 May 2026 | Bundesliga/DFL announcement. Relegation play-offs are separate. |
| I1 | Italy Serie A | League starts 23 Aug 2025 (advance fixtures) / 24 Aug 2025; concludes 24 May 2026 | Lega Serie A official communiqué. Calendar anchor only. |
| I2 | Italy Serie B | Opening round 23 Aug 2025 (possible advance fixtures 22 Aug); final round weekend 8–10 May 2026 | Lega B / FIGC official calendar evidence. Play-offs/play-outs are separately scheduled; reconcile actual CSV phase coverage. |
| SP1 | Spain LALIGA EA SPORTS / Primera | Opening weekend 16–17 Aug 2025; final weekend 23–24 May 2026 | LALIGA official announcement. Calendar weekend, not a single-day boundary. |
| SP2 | Spain LALIGA HYPERMOTION / Segunda | Opening weekend 16–17 Aug 2025; regular season concludes 31 May 2026 | LALIGA official announcement. Promotion play-offs run separately in June. |
| F1 | France Ligue 1 | Opening weekend 15–17 Aug 2025; final matchday weekend 16–17 May 2026 | LFP/Ligue 1 official announcement. Matchday weekend, not a single-day boundary. |
| F2 | France Ligue 2 | Opening day 8 Aug 2025; 34th/final regular-season round 8 May 2026 | FFF/LFP official calendar. Play-offs and promotion/relegation barrages are separate. |
| N1 | Netherlands Eredivisie | Opening match 8 Aug 2025; final match scheduled 24 May 2026 | KNVB and Eredivisie official calendar announcements. Reconcile any fixture changes and exact source CSV coverage. |
| B1 | Belgium Jupiler Pro League | Competition start announced 25/26 Jul 2025; regular competition ends 22 Mar 2026; play-offs follow, scheduled into late May | Pro League official announcement. **Do not use one boundary until CSV regular-season/play-off scope and calendar revisions are reconciled.** |
| P1 | Portugal Liga Portugal Betclic / Primeira | Opening round begins 8 Aug 2025 (first match; round spread across 8–11 Aug, with one European-schedule exception later); final round officially assigned to 17 May 2026, with the nine matches subsequently scheduled across 16–17 May | Liga Portugal official first-round notice and official matchday-34 scheduling communiqué. Calendar anchor only; reconcile rescheduled fixtures and actual CSV coverage. |
| T1 | Türkiye Süper Lig / top flight | Opening fixtures 8–11 Aug 2025; season ends 17 May 2026 | Turkish Football Federation official season plan. Calendar anchor only. |
| G1 | Greece Stoiximan Super League / top flight | League Board-approved key dates: opening 23–24 Aug 2025; regular season ends 21–22 Mar 2026; playoffs/play-outs begin 4–5 Apr; competition completion listed as 21 May 2026 (play-outs) | Contemporaneous reporting reproduces the league Board resolution; the league's own original notice/calendar page was not captured. Treat as **secondary evidence of an official decision**, not final independent sign-off. Actual MD1 fixtures were spread 23–25 Aug. |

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
11. Lega B / FIGC — Serie BKT 2025/26 calendar and official dates: https://www.legab.it/news/assemblea-lega-b-la-serie-bkt-25-26-al-via-il-22-agosto and https://www.figc.it/media/274511/327-date-attivit%C3%A0-agonistica-ufficiale-stagione-sportiva-2025-2026.pdf
12. LFP / FFF — Ligue 2 BKT 2025/26 official dates: https://www.lfp.fr/article/ligue-2-bkt-le-calendrier-de-la-saison-2025-2026 and https://www.fff.fr/article/14311-le-calendrier-general-2025-2026-adopte.html
13. KNVB — definitive 2025/26 Eredivisie schedule: https://www.knvb.nl/nieuws/betaald-voetbal/competitiezaken/70697/definitief-competitieprogramma-seizoen-2025%E2%80%9926-bekend
14. Eredivisie — 2025/26 season schedule and final match date: https://eredivisie.com/news/the-match-schedule-for-the-2025-26-season-has-been-confirmed/
15. The National League — 2025/26 regular-season final day and play-off schedule: https://www.thenationalleague.org.uk/news/2025/december/11/kick-off-times-set-for-the-enterprise-national-league-final-day/ (opening-day source still needs direct league-page capture).
16. Liga Portugal — 2025/26 opening-round match dates: https://www.ligaportugal.pt/noticias/24963/casa-pia-ac-sporting-abre-liga-portugal-betclic-2025-26
17. Liga Portugal — official Communiqué No. 329, match scheduling for round 34 (11 May 2026): https://www.ligaportugal.pt/backoffice/assets/Comunicado_Oficial_n_329_Marcacao_de_jogos_da_Jornada_34_da_Liga_Portugal_Betclic_90c70b4743.pdf
18. Liga Portugal — official 2025/26 season calendar PDF: https://ligaportugalstorage.blob.core.windows.net/backoffice/assets/Calendario_Liga_Portugal_Bet_Clic_2025_26_e602ede291.pdf
19. Stoiximan Super League Board decision on 2025/26 key dates, reproduced in contemporaneous reporting (27 May 2025): https://www.novasports.gr/sport/podosfairo/event/super-league-1/article/14222173/super-league-i-klirosi-kai-i-imerominia-enarksis-tou-protathlimatos-2025-26/ (source quotes the league's Board decision; direct league-hosted original notice not yet captured).
20. Stoiximan Super League 2025/26 regular-season fixture draw and matchday calendar, with the league's official social post embedded: https://www.novasports.gr/sport/podosfairo/event/super-league-1/article/14285616/stoiximan-super-league-to-programma-tou-neou-protathlimatos-2025-206/.

## 4. What remains open

- This is a partial official-calendar source collection for `2526`; it does not establish the exact official interval for all 22 divisions.
- The 2024/25 (`2425`) and 2026/27 (`2627`) calendars require separate evidence packages. Do not roll dates forward/backward from 2526.
- `EC` opening-day evidence still needs direct capture from the National League's own original announcement; its regular-season final day is confirmed by the league itself.
- `P1` now has league-published opening-round and final-round scheduling evidence; actual fixture rescheduling and source-row reconciliation remain required.
- `G1` key dates are traceable to a contemporaneous report quoting the league Board resolution, but the original league-hosted notice should still be captured before independent sign-off.
- `B1` requires explicit handling of the regular season and play-off phase.
- All listed weekend ranges must be reconciled with exact fixture schedules and archived CSV rows before they can become approved half-open date intervals.
- No canonical competition/team identity mappings are approved by this document.

## 5. Production safety statement

This document is a research worksheet only. It does not modify the signed inventory, source identity registry, trusted signer scopes, import configuration, archive, live collection, or production data. Missing or ambiguous evidence remains fail-closed. The rolling H2H observation window remains 24 months.

## 6. F2 schedule correction and artifact-count exception (2026-12-30 follow-up)

The earlier F2 row above must be read with the later official schedule changes below:

- LFP's 4 July 2025 notice moved the opening-day multiplex to Saturday 9 August; the first round was then spread across 9 and 11 August. The archived 2526-F2 CSV's first observed date is 9 August 2025.
- LFP's 7 November 2025 notice scheduled rounds 33 and 34 for 2 May and 9 May 2026. Its 17 April 2026 notice subsequently confirmed the final-round multiplex on 9 May (with a changed kick-off time). Therefore the earlier table's "8 May 2026" final-round anchor is incorrect and is corrected to **9 May 2026**.
- The 2026-12-30 broad-bound diagnostic matrix reports 306 manifest audit rows for 2526-F2, but the strict adapter reports only **305 completed rows**. The adapter still parses the artifact; this is not the same condition as quarantined 2526-E3. The 305 count and broad-bounds digest are diagnostic only. The single-row difference must be traced to its exact raw CSV row and score/status fields, and reconciled against the official fixture/result record before any expected count or digest is approved.
- The official regular-season date anchors do not authorize including the separate May promotion play-offs or relegation barrages in the F2 regular-season artifact scope. The CSV must be checked row by row for any such phase rows and for postponed/replayed fixtures.

Additional official LFP evidence:
- 2025/26 Ligue 2 key dates and play-off dates (4 March 2025): https://ligue1.com/fr/articles/l1_article_2068-les-grandes-dates-de-la-saison-2025-26-l2
- Detailed 34-round schedule (27 June 2025): https://ligue1.com/en/articles/l1_article_2813-
- Opening-round broadcast schedule revision (4 July 2025): https://ligue1.com/fr/articles/l1_article_2844-ligue-2-bkt-plus-de-matchs-en-2025-2026
- Rounds 33 and 34 scheduled for 2 and 9 May (7 November 2025): https://ligue1.com/fr/articles/l1_article_3614-les-33e-et-34e-journees-programmees-l2-2526
- Final-round kick-off adjustment (17 April 2026): https://ligue1.com/fr/articles/l1_article_4891-le-multiplex-de-la-derniere-journee-decale

This correction does not approve an exact half-open Inventory interval, the 305 completed-row count, or a played-match-set digest. No production Inventory, source identity mapping, signer purpose, import, or write path is changed.


## 7. Resolution of the 2526-F2 306/305 row difference (2026-12-31)

The diagnostic test added in commit `92dff43b0ed189ad9c09ca45e6d7c2c94334fee6` inspected the exact retained CSV bytes after verifying the manifest SHA-256. It established:

- The file has 307 CSV records including the header, hence 306 data records and 306 manifest audit rows.
- Exactly 305 data rows have both `FTHG` and `FTAG`; one row has both score fields blank.
- The exceptional row is CSV record 137: `05/12/2025, Bastia, Red Star`; raw-record SHA-256 `e6668d4c22f8e00f30fa350cdecff078e9492c4cfd6a5592f06d95023c775ad8`.
- The LFP's official disciplinary decision dated 22 December 2025 records that the SC Bastia–Red Star match of 5 December was definitively stopped and awards the match as lost by penalty to SC Bastia. The Red Star and SC Bastia club statements independently reproduce the decision.

Official decision: https://www.lfp.fr/article/commission-de-discipline-les-decisions-du-22-decembre-2025  
Red Star official statement: https://www.redstar.fr/2025-12-22/communique-officiel-2/communique-officiel-85/  
SC Bastia official statement: https://sc-bastia.corsica/blogs/equipe-premiere/disciplina-2

Interpretation for this evidence pipeline:

- The 306 figure is the count of source data rows / manifest audit rows, not the count of completed-score played matches.
- The 305 figure is the count of rows with both full-time score fields present in this exact artifact.
- The exceptional fixture was abandoned before completion and subsequently decided administratively by forfeit; the Football-Data UK row retains blank full-time scores. It must not be fabricated into a played-match scoreline or included in a completed played-match-set digest.
- The diagnostic supports explaining the count difference. It does **not** independently authorize the F2 season interval, expected count, digest, identity mapping, or production inventory. Those remain subject to the normal independent review and exact snapshot-signature gates.

This closes the specific 306-versus-305 *explanation* only. It does not close the wider 2526-F2 calendar/row-scope review or any production approval gate.
