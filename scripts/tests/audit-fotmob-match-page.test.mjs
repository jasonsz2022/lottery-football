import test from 'node:test';
import assert from 'node:assert/strict';
import { CANDIDATES, extractPageIdentity, classifyCandidate } from '../audit-fotmob-match-page.mjs';

function htmlFor(general) {
  return '<!doctype html><html><head></head><body><script id="__NEXT_DATA__" type="application/json">'
    + JSON.stringify({ props: { pageProps: { content: { general } } } })
    + '</script></body></html>';
}

test('probe is fixed to the five original candidate IDs and values', () => {
  assert.deepEqual(CANDIDATES.map(x => x.matchId), ['1861033', '1861034', '1870064', '3214142', '3214144']);
  assert.equal(CANDIDATES[0].home, 'Örgryte');
  assert.equal(CANDIDATES[1].home, 'Hammarby TFF');
  assert.equal(CANDIDATES[4].away, 'Hammarby TFF');
});

test('extracts only page identity and a structured score when present', () => {
  const identity = extractPageIdentity(htmlFor({
    matchId: 1870064, leagueId: 9422, leagueName: 'K League Qualification',
    matchName: 'Gwangju FC vs Gyeongnam FC', matchTimeUTCDate: '2014-12-03T00:00:00Z',
    homeTeam: { name: 'Gwangju FC' }, awayTeam: { name: 'Gyeongnam FC' },
    scoreStr: '3 - 1',
    privateOrUnneeded: 'must not be retained'
  }));
  assert.deepEqual(identity, {
    match_id: '1870064', league_id: '9422', league_name: 'K League Qualification',
    match_name: 'Gwangju FC vs Gyeongnam FC', match_time_utc: '2014-12-03T00:00:00Z',
    home_team: 'Gwangju FC', away_team: 'Gyeongnam FC', score: '3-1'
  });
});

test('extracts score from numeric home and away score fields without guessing', () => {
  const identity = extractPageIdentity(htmlFor({
    matchId: 1870064, homeTeam: { name: 'Gwangju FC', score: 3 },
    awayTeam: { name: 'Gyeongnam FC', score: 1 }
  }));
  assert.equal(identity.score, '3-1');
});

test('missing, deferred, or malformed page data stays unknown', () => {
  assert.equal(extractPageIdentity('<html><body>not pre-rendered</body></html>'), null);
  assert.equal(extractPageIdentity('<script id="__NEXT_DATA__">{broken}</script>'), null);
  assert.equal(extractPageIdentity(htmlFor({ fetchingLeagueData: true, fallback: {} })), null);
  const result = classifyCandidate(CANDIDATES[0], 200, null);
  assert.equal(result.status, 'PAGE_DATA_UNAVAILABLE_UNKNOWN');
  assert.equal(result.row_status, 'ROW_FIELDS_UNAVAILABLE_UNKNOWN');
});

test('HTTP failures and mismatched Match IDs never imply event absence', () => {
  assert.equal(classifyCandidate(CANDIDATES[2], 404, null).status, 'HTTP_UNAVAILABLE_UNKNOWN');
  assert.equal(classifyCandidate(CANDIDATES[2], 403, null).status, 'HTTP_UNAVAILABLE_UNKNOWN');
  assert.equal(classifyCandidate(CANDIDATES[2], 200, { match_id: 'different', league_id: '9422' }).status,
    'RETURNED_MATCH_ID_MISMATCH_REVIEW');
});

test('all exact candidate fields can match independently of external facts', () => {
  const candidate = CANDIDATES[2];
  const result = classifyCandidate(candidate, 200, {
    match_id: '1870064', league_id: '9422',
    home_team: 'Gwangju FC', away_team: 'Gyeongnam FC',
    match_time_utc: '2014-12-03T11:00:00.000Z', score: '3-1'
  });
  assert.equal(result.identity_status, 'EXACT_ID_AND_CANDIDATE_LEAGUE_ID_MATCHED');
  assert.equal(result.row_status, 'ROW_FIELDS_MATCHED');
  assert.equal(result.status, 'FULL_CANDIDATE_FIELDS_MATCHED');
  assert.deepEqual(result.field_checks, {
    match_id: 'MATCH', league_id: 'MATCH', home_team: 'MATCH',
    away_team: 'MATCH', utc_date: 'MATCH', score: 'MATCH'
  });
});

test('exact IDs cannot hide an away-team conflict or UTC date discrepancy', () => {
  const candidate = CANDIDATES[4];
  const result = classifyCandidate(candidate, 200, {
    match_id: '3214144', league_id: '172',
    home_team: 'Umeå', away_team: 'IK Frej Täby',
    match_time_utc: '2019-11-07T18:00:00.000Z', score: null
  });
  assert.equal(result.identity_status, 'EXACT_ID_AND_CANDIDATE_LEAGUE_ID_MATCHED');
  assert.equal(result.field_checks.away_team, 'MISMATCH_REVIEW');
  assert.equal(result.field_checks.utc_date, 'UTC_DATE_DIFFERS_REVIEW');
  assert.equal(result.field_checks.score, 'UNKNOWN');
  assert.equal(result.row_status, 'ROW_FIELDS_CONFLICT_REVIEW');
  assert.equal(result.status, 'EXACT_ID_AND_CANDIDATE_LEAGUE_ID_MATCHED_ROW_FIELDS_REVIEW');
});

test('missing score remains UNKNOWN and prevents a full-row confirmation', () => {
  const result = classifyCandidate(CANDIDATES[2], 200, {
    match_id: '1870064', league_id: '9422',
    home_team: 'Gwangju FC', away_team: 'Gyeongnam FC',
    match_time_utc: '2014-12-03T00:00:00.000Z'
  });
  assert.equal(result.field_checks.score, 'UNKNOWN');
  assert.equal(result.row_status, 'ROW_FIELDS_INCOMPLETE_UNKNOWN');
  assert.equal(result.status, 'EXACT_ID_AND_CANDIDATE_LEAGUE_ID_MATCHED_ROW_FIELDS_INCOMPLETE_UNKNOWN');
});

test('team-name comparison is whitespace and case normalized but not fuzzy', () => {
  const result = classifyCandidate(CANDIDATES[2], 200, {
    match_id: '1870064', league_id: '9422',
    home_team: '  GWANGJU   FC ', away_team: 'Gyeongnam FC',
    match_time_utc: '2014-12-03T00:00:00.000Z', score: '3-1'
  });
  assert.equal(result.field_checks.home_team, 'MATCH');
  const wrong = classifyCandidate(CANDIDATES[2], 200, {
    match_id: '1870064', league_id: '9422',
    home_team: 'Gwangju', away_team: 'Gyeongnam FC',
    match_time_utc: '2014-12-03T00:00:00.000Z', score: '3-1'
  });
  assert.equal(wrong.field_checks.home_team, 'MISMATCH_REVIEW');
});

test('alternate supported general location is parsed without inference', () => {
  const identity = extractPageIdentity('<script id="__NEXT_DATA__">'
    + JSON.stringify({ props: { pageProps: { general: { matchId: 3214142, leagueId: 172 } } } })
    + '</script>');
  assert.equal(identity.match_id, '3214142');
  assert.equal(identity.league_id, '172');
});
