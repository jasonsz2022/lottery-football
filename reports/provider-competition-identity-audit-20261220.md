# Provider competition identity cross-audit

Audit date: 2026-12-20  
Audited ref: `fix/ambiguous-club-competition-classification-20261219`  
Scope: read-only inspection of configured ESPN, FotMob, SofaScore, and Futbol24 sources and the runtime source-group construction path.

## Executive finding

The current source-scoped model partition is not yet sufficient to guarantee provider competition isolation. The model key is derived from `MatchSchedule.groupName` through `CompetitionSourceIdentity.canonicalKey()`; the provider's league identifier is not part of that identity. Two concrete collision paths exist in the current configuration.

## Finding 1 — FotMob Sweden/Korea Play-offs share one model identity

Configured entries:

| Provider | League ID | Configured source label | Internal competition |
|---|---:|---|---|
| FotMob | 172 | `Play-offs 1/2` | `CLUB_OFFICIAL_OTHER` |
| FotMob | 9422 | `Play-offs 1/2` | `CLUB_OFFICIAL_OTHER` |

Both are explicitly documented in the repository's data-source notes as the Sweden and Korea Play-offs 1/2 feeds. However, `parseFotMobLeagueMatch()` writes only `source.sourceCompetition()` (plus an optional round suffix) to `groupName`. The league ID is discarded from the model identity. `CompetitionSourceIdentity` also strips the `1/2` suffix from the label, so both feeds canonicalize to the same key.

**Risk:** completed schedules from two different national promotion/relegation competitions can be pooled into the same `CLUB_OFFICIAL_OTHER` model sample. The current exact-source filter does not prevent this because both feeds use the same source label.

**Historical-data constraint:** the historical CSV stores a source label, not the originating FotMob league ID. Existing historical rows labelled only `Play-offs 1/2` cannot safely be assigned to Sweden or Korea from that label alone. Splitting the runtime feeds without independently resolving those historical rows must therefore fail closed rather than arbitrarily attach the old rows to either feed.

## Finding 2 — ESPN club-official sources omit sourceCompetition

Several ESPN supplemental club sources are constructed with the two-argument `EspnLeagueSource(competition, leagueSlug)` constructor, which sets `sourceCompetition` to an empty string. Examples include:

- `uefa.europa.conf`, `uefa.europa.conf_qual`, `uefa.super_cup`
- `eng.fa`, `eng.league_cup`, `eng.charity`
- `esp.copa_del_rey`, `esp.super_cup`
- `ita.super_cup`, `fra.coupe_de_france`, `fra.super_cup`
- `por.taca.portugal`, `ned.cup`, `ned.supercup`, `arg.copa`
- `conmebol.libertadores`, `conmebol.sudamericana`, `conmebol.recopa`, `fifa.intercontinental_cup`

In `parseEspnEvent()`, an empty source label causes `groupName` to become only the event stage name. If the season slug is unknown, `toStageName()` falls back to `competition.getDisplayName()`. For the broad `CLUB_OFFICIAL_OTHER` bucket, this can collapse unrelated ESPN cups, super cups, and continental competitions to the same stage/default label.

**Risk:** source-scoped model selection can still mix different ESPN competitions even though the original ESPN league slug was distinct.

## Finding 3 — provider identifiers require a namespace

Numeric identifiers are provider-local. For example, FotMob and Futbol24 both configure numeric league IDs such as `48`, `51`, `133`, and `525`, but these IDs do not denote the same competition across providers. Any future identity key must therefore include the provider namespace (for example, `fotmob:48` versus `futbol24:48`); a bare numeric ID is unsafe.

## Finding 4 — current identity utility is label-only

`CompetitionSourceIdentity.canonicalKey()` receives only a display/source label. It has no provider, league ID, ESPN slug, or SofaScore tournament ID. Its reviewed aliases are useful for verified label equivalence, but cannot resolve collisions where different provider competitions have intentionally or accidentally reused the same label.

## Provider coverage observed

- **FotMob:** many configured league IDs; the two Play-offs IDs above share one label. ID `342` is configured with generic label `联赛杯`, which is deliberately classified as unresolved by the historical classifier.
- **ESPN:** distinct slugs exist for many club cups and super cups, but a number of supplemental entries do not carry a source label into `groupName`.
- **Futbol24:** configured league IDs carry explicit source labels into `groupName`; the ID itself is not retained in the source-scoped model identity.
- **SofaScore:** the configured `uniqueTournamentId=853` is a club-friendly source, outside the `CLUB_OFFICIAL_OTHER` source-partition issue audited here.

## Required remediation sequence

1. Add a provider-qualified source identity to runtime schedules and cache/model identity. Keep human-readable `groupName` separate from the stable source key.
2. For ESPN, assign explicit reviewed source labels or stable source keys for every supplemental slug; never use stage name or the broad enum display name as a competition identity.
3. For FotMob IDs 172 and 9422, keep the feeds separate immediately. Do not map historical `Play-offs 1/2` rows to either feed until individual historical competition provenance is resolved.
4. Add regression tests proving:
   - FotMob 172 and 9422 cannot share a source-scoped model/cache key;
   - different ESPN supplemental slugs cannot collapse to the same source key when their competition identities differ;
   - provider-local numeric IDs are namespaced;
   - missing provider identity fails closed for `CLUB_OFFICIAL_OTHER`.
5. Only add cross-provider aliases after verifying both provider identities and the historical label provenance. Similar names alone are not sufficient.

## Safety

This audit did not modify historical CSV files, runtime databases, cached schedules, or deployed services. It did not invoke any live provider endpoint or refresh workflow. No source alias was added based solely on a similar label.


## Initial collision containment implemented

The first remediation slice is now committed to the PR branch:

- FotMob IDs `172` and `9422` now receive distinct provider-qualified `groupName` keys: `[FotMob:172] ...` and `[FotMob:9422] ...`.
- ESPN `CLUB_OFFICIAL_OTHER` schedule parsing now prefixes the configured league slug, for example `[ESPN:uefa.europa.conf]`. This applies to both previously unlabeled and explicitly labeled ESPN supplemental club sources.
- The provider token is deliberately placed at the beginning of the key. The existing round-suffix normalizer can remove trailing numeric round text; a suffix-only provider token would therefore be unsafe.
- Because historical CSV rows do not contain these provider IDs/slugs, old unqualified history labels do not match the new qualified schedule keys. This is intentional fail-closed behavior: no historical rows are guessed into either ambiguous feed.
- Added regression tests asserting that the two FotMob feeds and distinct ESPN league slugs remain different after `CompetitionSourceIdentity.canonicalKey()` normalization.

## Remaining scope

This is containment for the two confirmed collision paths, not yet a complete provider-wide identity migration. Futbol24 provider IDs are still not carried into the source key, and future cross-provider collisions with an identical label still require a provider-qualified identity design. No cross-provider alias was introduced. Full validation is pending for the latest code commit.


## FotMob / Futbol24 label collision audit

A second, configuration-level comparison was completed after the initial containment:

- FotMob has 70 configured league sources; Futbol24 has 30.
- **Within FotMob**, the only duplicated `sourceCompetition` label is `Play-offs 1/2`, shared by IDs `172` and `9422`. This is the Sweden/Korea collision already isolated with provider-qualified group names.
- **Within Futbol24**, all 30 configured source labels are unique. No same-provider duplicate label collision was found.
- Across providers, seven labels overlap:

| Source label | FotMob ID | Futbol24 ID | Internal competition |
|---|---:|---:|---|
| 葡超杯 | 188 | 338 | CLUB_OFFICIAL_OTHER |
| 芬超 | 51 | 322 | FINNISH_VEIKKAUSLIIGA |
| 奥地利杯 | 278 | 17 | CLUB_OFFICIAL_OTHER |
| 苏足总杯 | 137 | 520 | SCOTTISH_FA_CUP |
| 塞杯 | 183 | 534 | CLUB_OFFICIAL_OTHER |
| 卢森杯 | 9527 | 868 | CLUB_OFFICIAL_OTHER |
| 法罗杯 | 9523 | 291 | CLUB_OFFICIAL_OTHER |

The seven overlaps are not evidence of numeric-ID equivalence: the IDs remain provider-local and are never compared as global identifiers. The labels are exact configured source names. The existing regression test `shouldDeduplicatePortugueseSuperCupFinalAcrossProviders` also verifies one concrete Portuguese Super Cup fixture represented by both providers. The other overlapping labels have not been used as proof that any two individual match rows are the same fixture; fixture-level deduplication must continue to require its existing team/date/score/context checks.

**Decision:** no new provider prefix or alias was added to these seven labels. Doing so indiscriminately would split intended cross-provider coverage and could break the existing Portuguese Super Cup cross-provider fixture deduplication. The actual same-provider collision is isolated at FotMob IDs 172/9422; Futbol24 currently has no equivalent duplicate-label collision. The existing provider-qualified FotMob/ESPN containment remains unchanged.

A regression test now audits the configured source lists and fails if:
- FotMob develops any additional duplicate source label beyond the reviewed `Play-offs 1/2` pair;
- Futbol24 develops any duplicate source label; or
- the seven cross-provider label overlaps or their configured IDs change without an explicit review.

This remains a configuration audit, not a live-provider refresh. No historical CSV, database, cache, or deployed service was changed.


### Cross-check against repository data-source documentation

`DATA_SOURCES.md` independently documents FotMob IDs `172/9422` as Sweden and Korea `Play-offs 1/2`, retaining the same display label; it also describes Futbol24 ID `338` as a Portuguese Super Cup cross-check/update source for FotMob, and IDs `534/868/291` as the Serbian, Luxembourg, and Faroe cups. This supports the configured identity mapping and the existing Portuguese cross-provider fixture test. The Futbol24 Austrian Cup ID `17` is present in the code configuration, but was not separately named in the retrieved data-source note; it remains a configured-label match rather than an independently documented provider cross-check.


### Numeric ID overlap is not identity

The configured lists also contain four identical numeric IDs with different provider meanings:

| Numeric ID | FotMob source | Futbol24 source |
|---:|---|---|
| 48 | 英冠 | 罗甲 |
| 51 | 芬超 | 苏超 |
| 133 | 英联赛杯 | 土超 |
| 525 | 亚冠精英 | 阿塞杯 |

This is direct configuration evidence that a bare league ID cannot be used as a cross-provider identity. The regression test now locks these four counterexamples as well as the label-overlap inventory.


## ESPN source identity follow-up

The ESPN source configuration was re-audited after adding slug-qualified group names:

- 56 configured ESPN sources were found: 13 base sources and 43 supplemental sources.
- All 56 `leagueSlug` values are unique within the configured ESPN source list; no duplicate slug is assigned to two configured source entries.
- 23 sources use `CLUB_OFFICIAL_OTHER`. All 23 now receive a leading `[ESPN:<leagueSlug>]` token in `groupName`, including the sources whose configured `sourceCompetition` is blank.
- For blank labels, `parseEspnEvent` uses the season-stage name; if the season slug is unknown, `toStageName` falls back to the competition display name. Both cases remain separated because the provider slug is prefixed after this fallback is resolved.
- The slug prefix is not removed by the existing round-suffix normalization because it is at the beginning of the group name.
- The ESPN event `matchId` still uses the provider + internal competition enum + ESPN event ID, not the league slug. This is acceptable only if ESPN event IDs are globally unique across ESPN leagues; the configuration audit alone cannot prove that provider guarantee. No change to match ID format was made in this slice because changing it would require checking persisted schedule compatibility and existing deduplication behavior.

A new regression test audits all configured ESPN sources, requires all 56 slugs to be unique, and verifies every `CLUB_OFFICIAL_OTHER` source keeps its slug prefix both with a configured label and through the stage-name fallback. This is a configuration-level guard; no live ESPN API calls or formal data modifications were made.


### ESPN shared internal competition buckets

The 56-source inventory also shows deliberate reuse of broad internal competition enums:

- `EUROPA_LEAGUE` is used by `uefa.europa` and `uefa.europa_qual`. These are the main competition and its qualification feed for the same named UEFA tournament; they are not two unrelated club competitions.
- `CLUB_FRIENDLY` is used by five ESPN feeds: `club.friendly`, `global.champs_cup`, `friendly.emirates_cup`, `eng.asia_trophy`, and `esp.joan_gamper`. These are intentionally classified into the broad friendly category; their source slugs are not currently used to partition friendly-model samples.
- `INTERNATIONAL_OFFICIAL` is used by 13 national-team tournament/qualification feeds. This is a broad international-official category, not a provider-specific tournament identity. These feeds do not enter the `CLUB_OFFICIAL_OTHER` source-partitioned club model path.

These shared enums are not hidden slug collisions: each configured slug is unique. They are category-level aggregation decisions. The current targeted fix isolates the 23 generic official club sources, where cross-tournament pooling was specifically unsafe. Whether the five club-friendly feeds should be split into separate friendly submodels is a separate model-design question and was not changed here; no evidence was found in this configuration audit to justify altering that intentional category pooling.


## Schedule deduplication and cache lifecycle follow-up

The next audit traced the three distinct paths: fixture display deduplication, cache replacement/persistence, and historical model sample construction. No live provider calls or persistent runtime data were used.

### Finding 5 — empty competition context is a wildcard in adjacent and result-based deduplication

Both `DataRepository` and `ClubCompetitionScheduleUpdater` use a first-stage fixture identity containing competition, date, canonicalized teams, and (for `CLUB_OFFICIAL_OTHER`) canonicalized group/source context.

However, their later deduplication passes call `hasCompatibleCompetitionContext()`, which returns true when either side's context is blank. The adjacent-date pass can therefore merge a source-unlabelled generic-official fixture with a named competition fixture when teams/date/result criteria match. The completed-score/team-result pass has the same wildcard behavior.

The generic qualification helper also maps labels matching only `资格赛` / `预选赛` plus an optional round to an empty context. This intentionally permits cross-provider matching of generic qualification labels, but it also removes the distinction between unrelated qualification competitions if their teams/date/results happen to collide.

**Risk:** a broad `CLUB_OFFICIAL_OTHER` record with missing or generic context may be merged into a specific cup, playoff, or continental qualifier. This is a false-merge risk, not a model-source filter bypass: source-scoped historical model construction still requires an exact nonblank canonical source key before schedule rows enter that source's training sample.

**Why no immediate blanket tightening was applied:** the current tests explicitly rely on cross-provider matching for equivalent competition labels and for generic qualification labels. Simply changing blank to incompatible would stop some legitimate merges, while retaining the wildcard leaves the ambiguity. A safe fix needs an explicit distinction between (a) verified same-competition aliases, (b) intentionally generic context with independently verified fixture identity, and (c) missing context. Those states are currently represented by a plain string and cannot be reliably distinguished.

### Finding 6 — ESPN cache rows from before slug namespacing can survive beside new rows

The cache loader restores stored `groupName` values and recalculates the broad enum, but it does not migrate old ESPN generic-official group names to the new `[ESPN:<leagueSlug>]` form. The ESPN source refresh also has no `CompetitionSeason` replacement marker equivalent to the FotMob loaded-season replacement path.

Consequently, an old cached ESPN generic-official row with an unqualified group name and a newly fetched row with a slug-prefixed group name will have different fixture/context identities. The deduplication code correctly refuses to assume they are the same competition, but the old cache row can remain alongside the refreshed row. This is a bounded cache migration/staleness issue, not evidence that two distinct ESPN competitions are merged.

**Constraint:** the old cache row does not store the ESPN league slug, and a blank/ambiguous historical group name cannot be safely assigned to a slug based only on teams and date. A migration must either obtain a trustworthy source identifier from a stable event mapping or explicitly quarantine/drop only the affected legacy cache records under a reviewed policy. Guessing the slug from the team pair is not acceptable.

### Finding 7 — cache replacement is source-context-sensitive and persistence re-deduplicates

- FotMob loaded-season replacement matches competition, calendar year, and canonical source label. This correctly avoids deleting another competition's cache rows, but provider-qualified labels intentionally do not match older unqualified labels.
- Cache load filters excluded competitions and recalculates the internal competition enum, but retains the stored source label as-is.
- Cache save filters excluded rows and reruns fixture deduplication before writing. It does not perform a provider-identity migration.
- Club refresh merges the deduplicated remote/cache set into the in-memory schedule list; the general repository then performs its own fixture and adjacent-date deduplication.
- The two deduplication implementations are similar but not identical, so a future identity fix must be applied and tested in both paths rather than changing only one.

### Model sample boundary confirmed

For `CLUB_OFFICIAL_OTHER`, `TeamStrengthService.buildClubMatchesBefore()`:
1. returns no samples when the requested source name is blank;
2. obtains historical rows using the exact canonical source filter in `DataRepository.getClubHistoricalMatches(competition, sourceCompetition)`;
3. admits schedule rows only when their competition is `CLUB_OFFICIAL_OTHER` and their canonical `groupName` equals the requested source key;
4. deduplicates selected historical and schedule rows by date plus unordered normalized team pair.

The final model fixture key does not include the source label, but this occurs only after source-specific filtering. Therefore, different source competitions are not pooled by that map in the current call path. A separate risk remains if the same teams play twice in one source competition on the same date: the current model fixture key cannot distinguish a double-header by kickoff, score, or provider event identity. No concrete affected historical row was established in this code-only audit, so this is recorded as a limitation rather than a confirmed data defect.

### Next remediation requirements

1. Introduce a typed/explicit competition-context state (verified identity, generic qualification, missing/unknown) before changing wildcard behavior.
2. Add a regression matrix covering same event across providers, same teams/date in different official competitions, missing context versus named context, generic qualification versus named qualifier, and legitimate same-day double-headers.
3. Design a one-time legacy ESPN cache policy that never guesses the missing league slug; test cache load → refresh → save with old and new identity forms.
4. Align the two fixture-deduplication implementations or extract a shared identity policy, while retaining their provider-specific quality preferences.
5. Consider extending model fixture identity with a verified event identity or kickoff discriminator only after auditing historical double-header data; do not blindly add score because score corrections must still reconcile to the same fixture.

**Safety:** this follow-up was a source-code and test-inventory audit only. It did not modify historical CSV, formal databases, existing cache files, deployed services, or provider data. No provider API was called.


## Ninth phase — typed competition-context test matrix

The ninth-phase implementation review inspected the actual candidate-index and second-pass deduplication paths in both DataRepository and ClubCompetitionScheduleUpdater.

### Additional confirmed finding — candidate buckets omit source context

For CLUB_OFFICIAL_OTHER, both buildAdjacentTeamBuckets() implementations currently index candidates by internal competition, date, and team name only. The source context is checked later by hasCompatibleCompetitionContext().

This does not by itself prove a false merge, because the later predicate still runs. It does mean candidates from unrelated official competitions share the same index buckets and rely entirely on the permissive context predicate for separation. The same architectural weakness exists in both implementations. A follow-up should include context state in the bucket key, while retaining a safe path for any explicitly verified cross-provider equivalence.

### Confirmed behavior in both implementations

- First-stage fixture identity includes a canonical source context for CLUB_OFFICIAL_OTHER.
- Adjacent-date deduplication uses a candidate bucket without source context.
- Completed-score/team-result deduplication uses a key without source context, then calls the same compatibility predicate.
- The compatibility predicate currently accepts either blank context as a wildcard.
- Generic qualification labels matching only 资格赛 / 预选赛 and an optional round are converted to blank context.
- ClubCompetitionScheduleUpdaterTest.shouldDeduplicateAdjacentDateQualificationAcrossProviders explicitly expects a generic label (资格赛第二轮) to reconcile with a named qualifier (欧协联资格赛 第2轮). This is not sufficient evidence that the two records refer to the same competition; the current test is preserving the wildcard behavior rather than proving a reviewed alias.
- shouldDeduplicatePortugueseSuperCupFinalAcrossProviders provides a stronger positive case: both providers use the same reviewed source identity (葡超杯, with a round suffix on one side), and fixture date, teams, and kickoff agree.

### Proposed typed context states

The remediation should stop overloading an empty string with multiple meanings:

| State | Meaning | Automatic cross-provider context match |
|---|---|---|
| NAMED | Nonblank canonical source label | Only when canonical keys are equal |
| GENERIC_QUALIFICATION | Label is only 资格赛 / 预选赛 plus optional round | No, unless a separate verified event identity is present |
| MISSING | Null, blank, or absent source label | No, unless a separate verified event identity is present |

A nonblank label is not automatically a reviewed alias. NAMED only means that a concrete canonical label exists; equality must still be exact after the existing reviewed alias normalizer. Provider-qualified prefixes remain part of the key.

### Regression matrix to add before changing production deduplication

| Case | Left context | Right context | Expected result |
|---|---|---|---|
| Same reviewed competition alias across providers | 葡超杯 | 葡超杯 第final轮 | Context-compatible; fixture evidence still required |
| Different named competitions | 波甲 | 波兰杯 | Reject |
| Missing versus named | missing | 波兰杯 | Reject |
| Missing versus missing | missing | missing | Reject absent verified event identity |
| Generic qualifier versus named qualifier | 资格赛第二轮 | 欧协联资格赛 第2轮 | Reject absent verified event identity |
| Generic qualifier versus generic qualifier | 资格赛第二轮 | 预选赛第二轮 | Reject absent verified event identity |
| Provider-qualified identities differ | [FotMob:172] Play-offs 1/2 | [FotMob:9422] Play-offs 1/2 | Reject |
| Same named competition, adjacent local dates | 芬超 | 芬超 | May reconcile when teams/result evidence matches |
| Same teams/date but different named competitions | 波甲 | 波兰杯 | Keep both |
| Same-day double-header in one competition | same named source | same named source | Keep both when event/kickoff evidence proves distinct fixtures |

The first case must continue to pass; the old generic-qualification test should be replaced or split into a negative test and a positive test backed by an actual stable event identity. No provider event ID should be treated as globally comparable unless its provider namespace and mapping are explicit.

### Implementation boundary

The first code patch should introduce one shared typed context classifier and use it in both deduplication implementations. It should then:
1. make context compatibility fail closed for MISSING and GENERIC_QUALIFICATION;
2. add context state/key to adjacent-date candidate buckets for CLUB_OFFICIAL_OTHER;
3. add context state/key to completed-score/team-result candidate keys;
4. preserve exact named-source alias reconciliation, including the Portuguese Super Cup regression;
5. keep provider-specific preferSchedule() logic unchanged;
6. add the same negative/positive cases to both implementations, not just the updater-level test.

This report-only step does not change that runtime behavior. The production change is intentionally deferred until the matrix is encoded as tests, because changing only one of the two implementations would leave a second wildcard path active.

**Safety:** no historical CSV, production database, runtime cache, or deployed service was modified. No provider endpoint was called.


## Ninth phase — typed context containment implemented

A shared typed context classifier was added to `CompetitionSourceIdentity`:

- `NAMED`: a nonblank canonical source identity.
- `GENERIC_QUALIFICATION`: only a generic `资格赛` / `预选赛` label, optionally with a round.
- `MISSING`: absent or blank source label.

Only two `NAMED` contexts with equal canonical keys are now context-compatible. Generic qualification and missing contexts fail closed because `MatchSchedule` does not currently carry a separate verified event identity that could authorize a merge.

Both `DataRepository` and `ClubCompetitionScheduleUpdater` now include typed context keys in:
- first-stage fixture identity;
- adjacent-date team/date candidate buckets; and
- completed-score/team-result candidate keys.

Missing context keys are isolated by provider event match ID. Generic qualification labels retain their normalized raw label in the candidate key, but are never automatically reconciled. Named reviewed aliases continue to use `CompetitionSourceIdentity.canonicalKey()`.

Regression changes:
- Replaced the prior generic-qualification wildcard positive expectation with a negative test: `资格赛第二轮` no longer merges automatically with `欧协联资格赛 第2轮`.
- Added missing-versus-named and generic-versus-generic separation cases to both repository and updater test suites.
- Preserved the Portuguese Super Cup cross-provider positive case using the reviewed common source label and existing fixture evidence.
- Existing different named competition separation tests remain in place.

Implementation commits on the PR branch:
- `c494ba5` typed source-context classification and compatibility rules.
- `0cd2ced` repository candidate and team-result identity scoping.
- `f0dfe37` updater candidate and team-result identity scoping.
- `8b0808d` repository regression tests.
- `334430a` updater regression tests.

**Validation status:** source and test changes are committed, but no Actions run or local Java test result has yet been returned for the latest head. Do not treat the patch as validated until the targeted Java test workflow completes successfully.

**Safety:** this is source/test-only work. No historical CSV, production database, runtime schedule cache, or deployed service was modified.


## Ninth phase — same-day same-opponent double-header containment

The fixture-key audit found a concrete identity gap in both deduplication implementations:

- `DataRepository.buildScheduleIdentity()` and `ClubCompetitionScheduleUpdater.buildFixtureIdentity()` included competition, date, teams, and (for the generic official bucket) typed source context, but omitted kickoff time.
- Both completed team-result keys also omitted kickoff time.
- The adjacent-date pass could merge same-date records with matching teams/results even when their known kickoff times differed.
- The updater's first-stage key sorts the two team names, while the repository key preserves home/away order; neither key used kickoff time to distinguish same-day repeat fixtures.

A regression test was added to each implementation using the same competition, same date, same home/away pair, same score, distinct provider event IDs, and different kickoff times. The expected result is to retain both fixtures.

Containment now:
1. includes kickoff time (or an explicit unknown-kickoff token) in both first-stage fixture identities;
2. includes kickoff time in both completed team-result identities; and
3. rejects adjacent-date deduplication when the calendar date is equal and either kickoff is known but the kickoff values differ.

The adjacent-date cross-provider reconciliation path remains available when dates differ, preserving existing midnight/time-zone rollover cases. Same-day rows with both kickoff times absent retain the previous behavior; they cannot be proven distinct by kickoff evidence alone and remain a documented limitation. Same-day provider rows with one known kickoff and one missing kickoff are conservatively kept separate by the new conflict check.

Regression tests:
- `DataRepositoryTest.shouldKeepSameDaySameOpponentDoubleHeaderWithDifferentKickoffTimes`
- `ClubCompetitionScheduleUpdaterTest.shouldKeepSameDaySameOpponentDoubleHeaderWithDifferentKickoffTimes`

**Validation:** the prior typed-context patch passed both Actions jobs in run `50573184004`. The same-day double-header code and tests are newer commits and remain pending their own Actions validation.

**Safety:** source/test/report changes only. No historical CSV, production database, runtime schedule cache, or deployed service was modified. No live provider requests were made.


### Model-sample deduplication boundary discovered during the same-day audit

The same-day fixture-key change protects the schedule repository and updater, but it does not by itself protect the club model's training sample builder:

- `TeamStrengthService.buildClubMatchesBefore()` filters `CLUB_OFFICIAL_OTHER` rows to the exact requested source first, then inserts them into a map keyed by `buildClubFixtureKey()`.
- `buildFixtureKey(HistoricalMatch)` contains only date plus the unordered team pair. It omits source identity (safe only because generic-official rows are prefiltered), kickoff, score, and event identity.
- `HistoricalMatch` currently has no `matchId` or kickoff-time field. Schedule rows converted to `HistoricalMatch` also lose those discriminators before insertion.
- Therefore, two legitimate same-source, same-day fixtures between the same teams can still collapse to one training sample, even after the schedule-layer fix preserves them.

This is a confirmed structural limitation in the model-sample dedup path, not evidence that a particular historical row is currently affected. Do not add score as a substitute event identity: two matches can share a score, and home/away reversal can complicate the comparison. A safe future fix requires preserving a trustworthy fixture discriminator through `HistoricalMatch` construction/import (for example, source-scoped provider event identity and/or kickoff where available), then defining cross-provider reconciliation separately. No change to model-sample behavior is included in this patch.


## Tenth phase — historical import ID provenance and model handoff audit

The historical import and Java model handoff were traced end-to-end. This confirms that the CSV `match_id` cannot currently serve as a training-sample event discriminator, and reveals an earlier deduplication boundary that must be considered before changing the model key.

### Finding 8 — imported historical match IDs are row ordinals, not event identities

`scripts/import-all-historical-matches.mjs` assigns:

```js
match_id: `EXCEL-${index + options.sourceRowOffset}`
```

The value is derived from the row index in the supplied source CSV. It is not an official match ID, provider ID, or stable cross-provider event key. Reordering or replacing the source file can change it. The script does not carry an upstream event identifier into the output schema.

**Decision:** do not use `EXCEL-...` as a cross-provider event identity, and do not assume it is stable across importer runs or source-file revisions.

### Finding 9 — importer fixture dedup omits source competition

The importer's `fixtureKey()` consists of:
- match date;
- broad internal competition code;
- canonicalized home and away teams; and
- home and away score.

It does not include `source_competition`, kickoff time, or a source event identifier. The first imported row for a key is retained and subsequent rows are counted as duplicate source rows and discarded. Thus, if two different named competitions are classified into the same broad enum and have the same date, teams, and score, this import stage can collapse them even when their `source_competition` labels differ.

The importer also builds `teamFixtureKey()` without source competition and uses it when reconciling retained existing rows against newly imported rows. This is another place where broad-category/team/date identity can influence replacement decisions.

This is a code-path risk, not a claim that a particular pair of existing CSV rows has been incorrectly removed. Establishing actual affected records requires inspecting the source workbook/CSV inputs and importer statistics or running a read-only audit against a copy of those inputs.

### Finding 10 — Java loader discards CSV match_id

The CSV header includes `match_id` at column 0, but `DataRepository.loadHistoricalMatches()` reads date, competition, teams, scores, neutral, match type, and source competition only. It never reads column 0 or assigns an ID to `HistoricalMatch`.

The `HistoricalMatch` model has no match ID or kickoff field. Consequently, even the row-ordinal ID present in the CSV is discarded before model training.

### Finding 11 — schedule-to-model conversion drops provider event identity and kickoff

`MatchSchedule` does carry `matchId` and `kickoffTime`. However, `TeamStrengthService.toHistoricalMatch()` copies date, source label, teams, score, and neutral status only. It does not copy either `matchId` or `kickoffTime`.

For `CLUB_OFFICIAL_OTHER`, schedule rows are source-filtered before conversion, which preserves the existing source partition boundary. But after conversion, `buildClubFixtureKey(HistoricalMatch)` still sees only date plus unordered normalized team pair. Therefore the same-source same-day double-header collapse remains possible in the training sample map, and the schedule event ID/kickoff cannot currently help resolve it.

### End-to-end identity conclusion

The three layers currently have different identity capabilities:

| Layer | Available identity | Limitation |
|---|---|---|
| Historical importer | Source row ordinal; date/category/teams/score | Row ID is not stable; dedup key omits source competition and kickoff |
| Historical CSV → Java | CSV source label and match facts | Java loader discards `match_id`; `HistoricalMatch` has no event ID/kickoff |
| Runtime schedule → model | Provider-prefixed `matchId`, kickoff, source group | `toHistoricalMatch()` drops ID/kickoff before model dedup |

A safe model-key change cannot simply add the existing CSV `match_id`: it is not a trusted event identity and is not even retained by the Java loader. Nor can raw runtime provider IDs be compared across providers without a provider namespace and a separately verified cross-provider mapping.

### Next safe remediation boundary

Before changing training-sample deduplication:
1. Audit the actual historical source inputs and importer duplicate statistics to determine whether cross-competition same-date/team/score collisions occur in practice.
2. Decide whether the importer key should include canonical `source_competition` (and how reviewed aliases are represented) rather than the broad enum alone.
3. Define a typed event-identity value that distinguishes historical rows with no trusted event ID from runtime provider-scoped IDs.
4. Preserve kickoff and source-scoped event identity through `HistoricalMatch` conversion where available.
5. Keep cross-provider reconciliation separate: only merge provider-scoped IDs when a verified event mapping or sufficiently strong reviewed fixture evidence exists; otherwise retain both rather than guess.

No production importer execution, historical CSV rewrite, database/cache modification, live provider request, or deployed-service change was performed in this audit.


### Checked-in historical CSV inventory (read-only)

The checked-in `historical_matches.csv` was parsed directly from the audited branch without writing or changing it:

- 237,047 data rows.
- 237,047 unique `match_id` values; no duplicate IDs in this snapshot.
- 46,805 IDs use the `EXCEL-` row-ordinal form.
- 190,242 IDs use non-EXCEL forms (including provider-prefixed IDs).
- The Java loader still discards all of these IDs, regardless of their original form.

A raw stored-column grouping by date, stored `competition`, unordered teams, and score found 17 groups (34 rows) with identical match facts but different `source_competition` labels. All observed pairs are between `韩职` rows with `EXCEL-` IDs and `Play-offs 1/2` rows with FotMob IDs. These are strong duplicate-event candidates, but they are not automatically mergeable: the labels differ and their stored broad enum is not authoritative. In the current importer and Java loader, `competitionFor(sourceCompetition)` / `Competition.fromSourceCompetition()` can resolve `韩职` to `K_LEAGUE_1`, while `Play-offs 1/2` remains in `CLUB_OFFICIAL_OTHER`; therefore these 17 raw-column groups are not proof that the current importer would collide them under its recomputed competition key. They do demonstrate a real source-label/category disagreement that deserves a dedicated Korean playoff provenance audit.

The importer-key omission remains a structural risk for two different source labels that both resolve to the same broad enum and share date, canonical teams, and score. The current checked-in CSV inventory did not establish such a same-enum cross-source collision after source-label classification is accounted for. Do not state that 17 importer collisions have occurred.

The raw historical inventory did not show a same-source, same-day, same-team-pair group with differing scores. This does not disprove the model double-header limitation: identical-score double-headers, records absent from this CSV, and future runtime schedules are not ruled out by that check.

**Disposition:** preserve all 17 candidate pairs for source-provenance review; do not auto-merge, reclassify, or delete them based only on date/team/score. No CSV content was modified.


### Korean Play-offs candidate pairs — model-membership implication

The source configuration identifies FotMob league ID `9422` as the Korean member of the `Play-offs 1/2` pair (ID `172` is Sweden). The 17 candidate pairs listed above therefore align with the configured Korean playoff feed: each `FOTMOB-...` row is labelled `Play-offs 1/2`, while its matching `EXCEL-...` row is labelled `韩职`.

The Java loader recalculates competition from `source_competition`, rather than trusting the stored broad enum alone. Thus `韩职` can resolve to `K_LEAGUE_1`, while `Play-offs 1/2` remains `CLUB_OFFICIAL_OTHER`. This explains why the same raw stored-column enum does not imply the same runtime competition identity.

There is a separate model-membership consequence: `DataRepository.getClubHistoricalMatches(competition)` retains team-membership expansion for named club competitions such as `K_LEAGUE_1`. Since the Korean playoff clubs also appear in K League history, those playoff rows can be admitted into a K League team-history sample through the existing expansion rule. Within one model, the date/team-pair fixture map collapses the matching `EXCEL`/FotMob pair to one entry; the generic Play-offs source model separately sees the exact-source FotMob row. This is not evidence of double counting inside one model, but it does mean the same real match may contribute to both the K League team-history model and the dedicated Play-offs source model.

Whether this cross-model reuse is desirable is a model-policy decision, not an identity correction to make automatically. Keep the 17 pairs unchanged until the intended treatment of promotion/relegation playoff matches in regular-league team strength is explicitly decided. No historical row, model code, or data file was changed.


## Eleventh phase — promotion/relegation playoff inclusion and source-pooling audit

### Confirmed code path

`DataRepository.getClubHistoricalMatches(Competition)` first collects the team set from rows whose computed tournament equals the named competition display name. It then returns:
- all rows for that named tournament; plus
- every other classified club historical row where either team appears in the named competition team set.

There is no source-competition or match-type boundary on the team-expansion branch (other than excluding `UNCLASSIFIED`). The source-specific overload is used only for `CLUB_OFFICIAL_OTHER`; named leagues use the team-expansion overload.

`TeamStrengthService.buildClubMatchesBefore()` consumes that expanded list. Therefore, any official playoff row stored under `CLUB_OFFICIAL_OTHER` can enter a named league's historical training sample when either club is also in that league's team set.

### Checked-in CSV membership audit

The 237,047-row CSV and `team_name_mappings.csv` were read-only inspected. Candidate playoff rows were matched against named-league team sets using the same competition-aware/global team-name mapping concept used by `ClubTeamNameTranslator`. Counts below are rows admitted by at least one team overlap in the checked-in historical snapshot:

| Named-league model | Source label admitted | Rows admitted |
|---|---|---:|
| `K_LEAGUE_1` | `Play-offs 1/2` | 30 |
| `SWEDISH_ALLSVENSKAN` | `Play-offs 1/2` | 28 |
| `EREDIVISIE` | `荷乙附加赛` | 146 |

This is concrete sample-membership evidence, not merely a hypothetical risk. The 30 Korean and 28 Swedish rows share the generic display label `Play-offs 1/2`, but the provider configuration previously audited establishes that the feed contains separate FotMob leagues (Korea ID 9422 and Sweden ID 172). The Dutch label `荷乙附加赛` is also admitted to the Eredivisie model through team overlap.

The counts describe historical rows admitted to each model's candidate sample list; they do not imply every row contributes equal statistical weight or survives all later date/weight filters. They also do not prove that the competition's intended model policy is wrong. Promotion/relegation playoffs are official competitive matches, but they are not regular-season league fixtures. Their use as team-strength evidence is a modelling decision that should be explicit.

### Distinction from the earlier 17 Korean duplicate candidates

The 17 Korean pairs (34 rows) identified in the previous phase are cross-source exact-fact candidates. The 30 Korean playoff rows above are a separate membership count: all Korean playoff rows admitted to the K League model by team expansion, including rows that do not have an EXCEL counterpart. Do not conflate the two counts.

### Runtime schedule boundary

For completed schedule rows, `TeamStrengthService.isClubCompetitionTeamMatch()` additionally requires `schedule.getCompetition() == competition` before team-membership expansion. Thus a schedule still typed as `CLUB_OFFICIAL_OTHER` is not admitted to a named league by this path. The confirmed leakage above is in historical CSV loading, where source-label classification and broad-category team expansion interact.

### Remediation decision — do not apply a blanket playoff exclusion yet

A global rule excluding all playoff-labelled records from all named league models could remove legitimate and useful evidence, and labels such as `Play-offs 1/2` are provider-ambiguous. The safe design should:
1. preserve a canonical, provider-qualified competition identity for the historical playoff row where provenance exists;
2. distinguish regular-season league fixtures from promotion/relegation playoff fixtures in the sample-selection policy;
3. define whether playoff matches should be excluded, down-weighted, or admitted only to the relevant league's team-strength model;
4. avoid applying Swedish playoff rows to Korean models or vice versa despite the shared display label;
5. add tests proving both inclusion/exclusion policy and source isolation before changing training samples.

No model source code, historical CSV, team mapping, database, runtime cache, or deployed service was changed in this phase.

### Interpretation correction — team expansion is a model design, not automatically leakage

The counts above must not be read as proof that the named-league models are incorrectly contaminated. The method deliberately builds a team-strength sample: once a team is in the target competition's team set, its other classified club matches can be used as evidence. The broader read-only inventory confirms this is not playoff-specific: league models also admit domestic cup, continental competition, and other official matches involving their teams. That is consistent with a cross-competition team-strength design.

Accordingly:
- The 30 / 28 / 146 counts are factual candidate sample-membership counts.
- Whether those matches should be down-weighted or excluded is a model-policy question.
- No blanket playoff exclusion should be implemented solely because these rows enter a named-league team-strength sample.

### Confirmed identity issue remains: the historical Play-offs 1/2 source model pools two provider leagues

The separate CLUB_OFFICIAL_OTHER exact-source model path does not use team expansion. It selects all historical rows whose canonical source label equals the requested source label. In the checked-in CSV, 78 rows carry the same unqualified label Play-offs 1/2. The previously audited provider configuration establishes that this display label is shared by two distinct FotMob league IDs:
- ID 172 — Sweden
- ID 9422 — Korea

Because the historical CSV rows carry only the unqualified label, the exact-source model currently cannot distinguish these two tournament identities. Thus both provider leagues are pooled in the same Play-offs 1/2 historical model. This is the concrete source-identity collision; it is distinct from the intentional cross-competition team-strength sample expansion described above.

The historical row ID prefix FOTMOB- contains the event ID but not the FotMob league ID. Team overlap can identify 30 Korean-associated and 28 Swedish-associated rows in the named-league sample audit, but the remaining rows cannot be assigned to a provider league solely from the source label. Do not infer league ID from the event ID or assign the remaining rows by guess.

**Safe disposition:** keep the existing runtime provider-qualified group names; do not merge or rewrite historical rows. A future migration needs a verified mapping from historical FotMob event IDs to league IDs (or another authoritative source-to-event mapping) before it can split the 78 historical rows into [FotMob:172] and [FotMob:9422] identities. Until then, the historical Play-offs 1/2 source model must be treated as mixed/ambiguous rather than a clean single-country tournament sample.
### Follow-up attribution of all 78 historical Play-offs 1/2 rows

A second read-only pass expanded the domestic team reference sets beyond top-flight clubs:
- Swedish reference set: teams appearing in historical `瑞超` and `瑞甲` rows.
- Korean reference set: teams appearing in historical `韩职` and `韩挑战联` rows.

Using the same competition-aware/global team-name mapping logic, all 78 `Play-offs 1/2` rows can be assigned by team-country overlap with no unresolved row:
- 48 rows are Sweden-associated (FotMob league ID 172 per the provider configuration audit).
- 30 rows are Korea-associated (FotMob league ID 9422 per the provider configuration audit).

This also explains the earlier top-flight-only membership counts: 28 Swedish playoff rows overlap Allsvenskan teams; the other 20 Swedish rows involve teams found in the Swedish second tier. All 30 Korean rows overlap K League 1 teams in this CSV snapshot.

**Important provenance boundary:** this is a strong local attribution derived from domestic league team membership, not an authoritative FotMob eventId→leagueId mapping. It is suitable for prioritizing review and designing a deterministic migration candidate list, but should not alone authorize rewriting historical source labels. A final migration should verify these assignments against an authoritative provider event/league mapping or reviewed fixture records, and preserve a reproducible audit trail.
### Runtime provider namespacing creates a deliberate historical cold-start boundary

The runtime FotMob labels now include provider league ID prefixes: `[FotMob:172] Play-offs 1/2` and `[FotMob:9422] Play-offs 1/2`. `CompetitionSourceIdentity.canonicalKey()` preserves these prefixes, while the historical CSV still stores the unqualified label `Play-offs 1/2`.

`DataRepository.getClubHistoricalMatches(CLUB_OFFICIAL_OTHER, sourceCompetition)` requires exact canonical source-key equality. Therefore, once the runtime source is namespaced, none of the 78 unqualified historical `Play-offs 1/2` rows match either provider-qualified runtime source. This is a deliberate fail-closed consequence of the collision containment patch: it prevents Korean and Swedish historical samples from being silently pooled, but also means both newly separated source models lose those historical rows until an authoritative migration is available.

Do not add a fallback from `[FotMob:172]` or `[FotMob:9422]` to unqualified `Play-offs 1/2`; that would reintroduce the exact cross-country pooling the prefix was added to prevent. A safe migration must first assign each historical event to the correct league ID, then rewrite/copy only verified rows into provider-qualified source identities, with an audit trail and regression tests. The 48/30 team-based attribution is a candidate map, not yet the required authority.

Operational impact to track: the source-specific runtime models may currently be cold-started from provider-qualified completed schedules only, with no historical CSV rows. This is a known safety-versus-coverage tradeoff, not a code regression to bypass with fuzzy matching.

### Provisional row-level attribution manifest (audit artifact only)

Added `reports/playoffs_1_2_historical_attribution_candidates_20261220.csv` with one row for each of the 78 historical records currently labeled `Play-offs 1/2`. The manifest preserves the original `match_id`, date, source label, teams, and score, and records:
- exact-name overlap against the historical `瑞超` + `瑞甲` team reference sets;
- exact-name overlap against the historical `韩职` + `韩挑战联` team reference sets;
- a provisional FotMob league ID candidate (172 or 9422);
- explicit `CANDIDATE_NOT_VERIFIED` status and the required authoritative event-to-league verification.

Reproducible snapshot check: 78 data rows, 48 Sweden-associated candidates (ID 172), 30 Korea-associated candidates (ID 9422), zero rows overlapping both or neither reference sets. This manifest uses exact stored team-name membership for its row-level flags; it does not infer a league ID from the `FOTMOB-` event ID, use fuzzy team matching, or claim an authoritative provider mapping.

**Disposition:** the CSV is a separate review artifact only. It does not alter `historical_matches.csv`, source labels, model samples, importer behavior, databases, runtime caches, or deployed services. None of the 78 proposed assignments is approved for migration until an authoritative FotMob eventId→leagueId mapping or reviewed fixture-level evidence confirms it.


### Authoritative FotMob event-to-league verification path identified

A read-only source inspection of `ClubCompetitionScheduleUpdater` identified a stronger verification route than team-name attribution:

- The configured league endpoint is `/api/data/leagues?id={leagueId}&ccode3=CHN&season={season}`.
- `loadFotMobSeason()` reads `fixtures.allMatches` from that league-specific response.
- Each returned fixture's `id` is then used as the FotMob event ID when the schedule row is built.
- Therefore, for each candidate `FOTMOB-<eventId>`, an exact event-ID set intersection against the fixture lists fetched independently for league IDs 172 and 9422 can establish source provenance without relying on team names.

Two implementation boundaries matter:
1. `HISTORICAL_FOTMOB_LEAGUE_IDS` currently does not include either `172` or `9422`. Their ordinary runtime load starts at the caller-provided `startDate`, rather than the configured 2014-10-22 historical backfill date.
2. The current `matchDetails?matchId={matchId}` call is used to inspect match facts for regulation-time scoring; the parser does not extract a league ID from that payload.

**Next verification procedure:** in an isolated read-only audit, query the existing league endpoint for both IDs across the seasons covering the 78 candidate dates; collect only fixture IDs and minimal fixture identity fields; compare the 78 event IDs against both league-specific sets; report exact matches, duplicates, and misses. Do not add the two IDs to production backfill configuration merely to perform this audit, do not write cache/database state, and do not rewrite historical source labels. If old season fixtures are no longer returned, retain the affected rows as unverified rather than falling back to team inference.

This is a source-code-derived verification route, not yet a completed live provider verification. No external FotMob request was made in this phase.


### Read-only FotMob event-ID provenance workflow (implementation)

Added a manual GitHub Actions workflow and a Node 20 audit script:
- `.github/workflows/fotmob-playoff-event-provenance-audit.yml`
- `scripts/audit-fotmob-playoff-event-provenance.mjs`
- `scripts/tests/audit-fotmob-playoff-event-provenance.test.mjs`
- `.github/workflows/fotmob-playoff-audit-tests.yml`

The audit reads the 78-row candidate manifest, extracts each numeric event ID from `FOTMOB-<eventId>`, and queries the existing league-specific FotMob endpoint independently for IDs 172 and 9422 for each candidate calendar year. Both source configurations use calendar-year seasons. Requests are sequential, throttled (minimum 800 ms between calls), have bounded timeout/retry behavior, and require no API key or write permission.

The generated CSV/JSON are uploaded as a 30-day Actions artifact; they are not committed back to the repository. Results distinguish:
- event ID found in exactly one league response;
- event ID found in both league responses;
- duplicate event ID within one league response;
- no event ID in either successfully returned fixture set;
- partial/failed lookup, which remains unverified.

A non-match in a returned fixture set is explicitly **not** treated as proof of wrong attribution because historical API coverage may be incomplete. Exact ID hits include fixture date, round, and team names for review. No historical label migration is automated.

Safety boundary: workflow permissions are `contents: read`; it performs GET requests only and writes artifacts in the ephemeral runner workspace. It does not change historical CSV, model code/data, importer configuration, production database, runtime cache, or deployed services.

Offline tests cover CSV quoting/CRLF parsing, all classification states including partial query failure and duplicate IDs, and the 78-row manifest invariants. The offline test workflow is separate from the manual provider-query workflow, so ordinary PR validation does not repeatedly query FotMob.


### Live FotMob endpoint verification attempt — HTTP 403

Executed the read-only workflow once on 2026-12-20:
- GitHub Actions run: `50609680773`
- Candidate event IDs: 78
- Calendar years queried: 2014–2025 (12 years)
- League IDs queried independently: 172 and 9422
- Total league-season requests: 24
- Successful responses: 0
- Failed responses: 24, all `HTTP 403`
- Result classification: all 78 candidates remain `UNVERIFIED_AT_LEAST_ONE_LEAGUE_QUERY_FAILED`.

The workflow uploaded artifact `fotmob-playoffs-1-2-event-id-audit` (artifact ID `17359247824`, expires 2027-01-19). The JSON/CSV outputs preserve each failed league-season request and all 78 unverified candidate rows.

**Interpretation:** this run does not confirm or refute any 48/30 team-overlap attribution. It establishes only that FotMob denied all direct league-endpoint requests from the GitHub Actions runner. No attempt was made to bypass the HTTP 403 restriction or disguise the client. The manual workflow remains available for a future authorized execution from an environment with legitimate FotMob API access; its temporary PR trigger was removed after this single attempt to avoid repeated denied requests.

No historical CSV, model data, importer, production database, runtime cache, or deployed service was modified.


### Additional 17 exact historical-row cross-references (not provider proof)

After the live FotMob endpoint returned HTTP 403, the checked-in historical CSV was re-audited locally for an additional corroboration layer. Seventeen of the 78 FotMob rows have exactly one row in the same CSV with identical:
- date;
- stored broad competition (`CLUB_OFFICIAL_OTHER`);
- home and away teams in the same orientation;
- home and away scores;
- source label `韩职`.

The candidate manifest now records the paired `EXCEL-<row ordinal>` match ID, the `韩职` source label, and an explicit status:
`EXACT_FIXTURE_FACT_PAIR_IN_SAME_HISTORICAL_CSV_NOT_PROVIDER_ID_PROOF`.

All 17 paired rows fall within the 30 Korea-associated team-overlap candidates (FotMob ID 9422); there are no ambiguous multiple-row matches in this exact-key scan. This adds fixture-fact corroboration for those 17 candidate rows, but it is **not** an independent provider record and does not prove the FotMob event-to-league mapping. The `EXCEL-` ID is an importer row ordinal, not a stable upstream event ID. It must not be used as a cross-provider identity key or as authority to rewrite historical source labels.

The other 61 rows have no exact `韩职` row under this exact key. That absence does not establish Swedish provenance or exclude Korean provenance. All 78 remain unverified pending an authorized authoritative mapping source.


### Independent competition-fixture corroboration and historical Swedish club alias

A second, independent evidence pass was performed after the FotMob endpoint returned HTTP 403. This pass checks the fixture facts against public season schedules; it does **not** claim a direct FotMob event-ID-to-league-ID mapping.

#### Korean playoff candidates

All 30 Korea-associated rows in the 78-row candidate manifest match the corresponding fixture records in independent season schedules for the Korea Republic 1/2 Relegation/Promotion play-off:
- 2014: https://fbref.com/en/comps/262/2014/schedule/2014-Korea-Republic-12-RelegationPromotion-play-off-Scores-and-Fixtures
- 2015: https://fbref.com/en/comps/262/2015/schedule/2015-Korea-Republic-12-RelegationPromotion-play-off-Scores-and-Fixtures
- 2016: https://fbref.com/en/squads/bba63bc9/2016/c262/Seongnam-Stats-Korea-Republic-12-RelegationPromotion-play-off
- 2017: https://fbref.com/en/comps/262/2017/schedule/2017-Korea-Republic-12-RelegationPromotion-play-off-Scores-and-Fixtures
- 2018: https://fbref.com/en/comps/262/2018/schedule/2018-Korea-Republic-12-RelegationPromotion-play-off-Scores-and-Fixtures
- 2019: https://fbref.com/en/comps/262/2019/schedule/2019-Korea-Republic-12-RelegationPromotion-play-off-Scores-and-Fixtures
- 2021: https://fbref.com/en/comps/262/2021/schedule/2021-Korea-Republic-12-RelegationPromotion-play-off-Scores-and-Fixtures
- 2022: https://fbref.com/en/comps/262/2022/schedule/2022-Korea-Republic-12-RelegationPromotion-play-off-Scores-and-Fixtures
- 2023: https://fbref.com/en/comps/262/2023/schedule/2023-Korea-Republic-12-RelegationPromotion-play-off-Scores-and-Fixtures
- 2024: https://fbref.com/en/comps/262/2024/schedule/2024-Korea-Republic-12-RelegationPromotion-Play-off-Scores-and-Fixtures
- 2025: https://fbref.com/en/comps/262/2025/schedule/2025-Korea-Republic-12-RelegationPromotion-play-off-Scores-and-Fixtures

This materially corroborates the **competition identity of the 30 fixture rows** as Korean promotion/relegation playoffs. It still does not prove that each numeric FotMob event ID was returned by league ID 9422; that provider-level link remains unverified until an authoritative event-to-league mapping is available. The 17 exact same-CSV 韩职 pairs remain corroborating historical rows, not independent provider records.

Additional official/independent references include the Korea Professional Football League's 2024 playoff preview and Yonhap's contemporaneous match report:
- https://www.kleague.com/news_view.do?orderBy=seq&page=1&seq=91452&viewOption=album
- https://en.yna.co.kr/view/AEN20241128011300315

#### 2014 Swedish playoff fixtures and club-name continuity

The four 2014 Sweden-associated candidates are consistent with the Swedish 2/3 Relegation/Promotion play-offs. The Swedish Football Association's 2014 season report and FBref list the two ties as Örgryte–Assyriska and Frej–Öster; EverySport's 2014 Kval till Superettan results page uses Hammarby TFF for the Frej–Öster tie and lists the same scores:
- Swedish FA 2014 report: https://svff.svenskfotboll.se/49ec74/globalassets/svff/dokumentdokumentblock/verksamhetsberattelser/vb2014.pdf#page=73
- FBref 2014 schedule: https://fbref.com/en/comps/152/2014/schedule/2014-Swedish-23-RelegationPromotion-play-offs-Scores-and-Fixtures
- EverySport 2014 Kval till Superettan: https://www.everysport.com/fotboll-herr/2014/serie/kval-till-superettan/69619

The apparent Hammarby TFF versus IK Frej discrepancy is explained by an official historical club-name statement: the Swedish Football Association says Hammarby TFF is the club that was named IK Frej Täby until 2020:
- https://www.svenskfotboll.se/4adc0b/globalassets/svff/dokumentdokumentblock/verksamhetsberattelser/vagarna-in-i-allsvenskan-superettan-och-ettan.pdf#page=63

The checked-in team mapping previously kept these names as separate global standard identities:
- Hammarby TFF: 175 historical rows;
- IK Frej: 9 historical rows.

The 2014 FotMob rows use Hammarby TFF for the two Frej–Öster playoff fixtures; the historical Swedish identity source confirms that these are the same club, not two different opponents. The two first-leg candidate dates are one day later than the Swedish local-date schedules, while the second-leg dates agree; preserve this as a date/time-zone representation caveat rather than treating it as evidence of a different competition.

#### Alias containment implemented

Added src/main/resources/data/verified_team_name_aliases.csv, with evidence URL provenance, and taught ClubTeamNameTranslator to load this small verified-alias overlay after the generated team_name_mappings.csv. The overlay maps:
- IK Frej → Hammarby TFF
- IK Frej Täby → Hammarby TFF

Both use the existing VERIFIED_ALIAS priority, so the verified historical identity overrides the older low-priority self-standard rows, including the CLUB_FRIENDLY row. No mapping was added from Hammarby IF to Hammarby TFF; those remain distinct clubs.

Added shouldUnifyIkFrejHistoricalNamesWithHammarbyTff to ClubTeamNameTranslatorTest, covering global, CLUB_FRIENDLY, and CLUB_OFFICIAL_OTHER lookups.

#### Remaining provenance boundary

- The independent season schedules corroborate the fixture/competition facts for all 30 Korea-associated candidates.
- The 2014 Swedish subset is independently corroborated, including the historical club-name continuity.
- The other 44 Sweden-associated rows still need row-level independent schedule checks; team overlap alone is not promoted to verified status.
- None of these public schedule pages exposes a reliable FotMob numeric event ID → league ID crosswalk. All 78 candidate rows therefore remain unverified at the **provider event-ID provenance** layer.
- No historical_matches.csv rows were rewritten; no importer was executed; no production database, runtime cache, or deployed service was modified.


### Correction: expanded Swedish row-level fixture verification (supersedes the provisional 44-row gap above)

The remaining 44 Sweden-associated candidates were subsequently checked against season-level fixture schedules. After normalizing the verified IK Frej / Hammarby TFF club identity, **all 48 Sweden-associated candidate rows (4 per season, 2014–2025) match the corresponding Swedish 2/3 Relegation/Promotion play-off fixture pairings**.

Independent schedule references by season:
- 2014: Swedish FA annual report and FBref schedule (listed above).
- 2015: https://fbref.com/en/comps/152/2015/schedule/2015-Swedish-23-RelegationPromotion-play-offs-Scores-and-Fixtures
- 2016: Swedish FA annual report, which lists all four qualification fixtures and scores: https://svff.svenskfotboll.se/49ec74/globalassets/svff/dokumentdokumentblock/verksamhetsberattelser/vb2016.pdf#page=73
- 2017: RSSSF season results and SVT's contemporaneous playoff report: https://www.rsssf.org/tablesz/zwed2017.html ; https://www.svt.se/sport/fotboll/orgryte-mjallby
- 2018: Swedish FA's two match reports and the season schedule: https://www.svenskfotboll.se/nyheter/serier/2018/11/kval-fordel-syrianska-och-oskarshamn/ ; https://www.svenskfotboll.se/nyheter/serier/2018/11/s1-varberg-och-syrianska-klara-for-superettan/ ; https://fbref.com/en/comps/152/2018/2018-Swedish-23-RelegationPromotion-Play-offs-Stats
- 2019: https://fbref.com/en/comps/152/2019/schedule/2019-Swedish-23-RelegationPromotion-play-offs-Scores-and-Fixtures
- 2020: https://fbref.com/en/comps/152/2020/schedule/2020-Swedish-23-RelegationPromotion-play-offs-Scores-and-Fixtures
- 2021: https://fbref.com/en/comps/152/2021/schedule/2021-Swedish-23-RelegationPromotion-play-offs-Scores-and-Fixtures
- 2022: https://fbref.com/en/comps/152/2022/2022-Swedish-23-RelegationPromotion-play-offs-Stats
- 2023: https://fbref.com/en/comps/152/2023/schedule/2023-Swedish-23-RelegationPromotion-play-offs-Scores-and-Fixtures
- 2024: https://fbref.com/en/comps/152/2024/schedule/2024-Swedish-23-RelegationPromotion-play-offs-Scores-and-Fixtures
- 2025: https://fbref.com/en/comps/152/2025/2025-Swedish-23-RelegationPromotion-play-offs-Stats

Interpretation notes:
- The candidate date and Swedish local schedule date can differ by one calendar day for some evening kickoffs. This is consistent with a time-zone representation difference and should not be used as a hard identity mismatch; the team pairing and event round must also be compared.
- A small number of source scores reflect regulation time while the season report gives the after-extra-time final (for example, the 2017 Örgryte–Mjällby return leg). Score comparisons must retain the source's scoring convention instead of treating such a difference as a different fixture.
- The official Swedish FA statement establishes the Hammarby TFF / IK Frej historical club identity, and the verified alias overlay now applies that identity consistently in Java team normalization.

Combined fixture-level result:
- Korea-associated candidates: 30/30 match the Korea Republic 1/2 Relegation/Promotion play-off season schedules.
- Sweden-associated candidates: 48/48 match the Swedish 2/3 Relegation/Promotion play-off season schedules after the verified club alias and date/scoring-convention checks above.
- This independently corroborates the **competition identity of all 78 fixture rows**, and supports the 30/48 team-based attribution split at fixture level.
- It still does **not** prove a direct numeric FotMob event ID → league ID relationship for each event. All 78 remain unverified at the provider event-ID provenance layer until a provider-authoritative event-to-league crosswalk is available.


### Stage 14: row-level independent fixture evidence ledger (2024–2025 tranche)

The candidate CSV reports/playoffs_1_2_historical_attribution_candidates_20261220.csv now includes:
- independent_fixture_source_name
- independent_fixture_source_url
- fixture_fact_check_status
- fixture_review_notes
- provider_event_league_mapping_status

The ledger has been populated at individual-row level for the 2024 and 2025 tranches: **16 of 78 rows** have explicit independent schedule references and notes. The other 62 remain NOT_ROW_VERIFIED; season-level review is not silently promoted to row-level verification. Every row continues to carry the separate provider mapping state UNVERIFIED_HTTP_403_NO_AUTHORITATIVE_EVENT_TO_LEAGUE_CROSSWALK.

#### 2025 tranche (8/8 row-level fixture facts corroborated)

Korea (4 rows): the 2025 FBref Korea Republic 1/2 Relegation/Promotion schedule lists all four candidate fixtures and results:
- https://fbref.com/en/comps/262/2025/schedule/2025-Korea-Republic-12-RelegationPromotion-play-off-Scores-and-Fixtures
- Independent contemporary reporting: https://en.yna.co.kr/view/AEN20251207002000315 and https://en.yna.co.kr/view/AEN20251208010000315

Sweden (4 rows): the Swedish FA's official 2025 qualification report and FBref's 2025–2026 playoff stats page corroborate all four candidate pairings:
- https://www.svenskfotboll.se/nyheter/serier/2025/11/orebro-och-norrby-i-superettan-2026/
- https://www.svenskfotboll.se/nyheter/serier/2025/11/kval-superettan/
- https://fbref.com/en/comps/152/2025-2026/2025-2026-Stats

The ledger records the one-day candidate/local-date difference for the two Swedish first legs, the regulation-time 1-0 score for Örebro–Hammarby TFF before the official 2-1 after-extra-time result, and the Norrby–Utsikten match score. For Korea it records the Jeju United/Jeju SK and Suwon/Suwon Samsung display-name variants.

#### 2024 tranche (8/8 row-level fixture facts corroborated)

Korea (4 rows): FBref's 2024 Korea Republic 1/2 Relegation/Promotion schedule corroborates the four pairings:
- https://fbref.com/en/comps/262/2024/schedule/2024-Korea-Republic-12-RelegationPromotion-Play-off-Scores-and-Fixtures

The Daegu–Chungnam Asan return leg is recorded in the candidate ledger as 2-1 at regulation time; FBref's final result is 3-1 after extra time. Other three pairing/score facts match directly.

Sweden (4 rows): FBref's 2024 Swedish 2/3 Relegation/Promotion schedule corroborates the four pairings:
- https://fbref.com/en/comps/152/2024/schedule/2024-Swedish-23-RelegationPromotion-Play-offs-Scores-and-Fixtures

The ledger notes the one-day candidate/local-date difference on both first legs and the Sundsvall–FC Stockholm regulation-time 1-2 versus 3-2 after extra time distinction.

#### Stage 14 status and safety

- 16/78 candidate rows now have direct season-schedule URLs and row-specific review notes.
- 62/78 remain NOT_ROW_VERIFIED in the ledger and are next in the row-by-row review queue.
- 78/78 remain provider event-ID-to-league-ID unverified. Public fixture schedules corroborate event facts but do not expose the required FotMob numeric event ID crosswalk.
- No historical source rows were rewritten; no importer was executed; no production database, runtime cache, or deployed service was modified.
