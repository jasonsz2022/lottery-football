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

test('extracts only identity fields from page-embedded general data', () => {
  const identity = extractPageIdentity(htmlFor({
    matchId: 1870064, leagueId: 9422, leagueName: 'K League Qualification',
    matchName: 'Gwangju FC vs Gyeongnam FC', matchTimeUTCDate: '2014-12-03T00:00:00Z',
    homeTeam: { name: 'Gwangju FC' }, awayTeam: { name: 'Gyeongnam FC' },
    privateOrUnneeded: 'must not be retained'
  }));
  assert.deepEqual(identity, {
    match_id: '1870064', league_id: '9422', league_name: 'K League Qualification',
    match_name: 'Gwangju FC vs Gyeongnam FC', match_time_utc: '2014-12-03T00:00:00Z',
    home_team: 'Gwangju FC', away_team: 'Gyeongnam FC'
  });
});

test('missing, deferred, or malformed page data stays unknown', () => {
  assert.equal(extractPageIdentity('<html><body>not pre-rendered</body></html>'), null);
  assert.equal(extractPageIdentity('<script id="__NEXT_DATA__">{broken}</script>'), null);
  assert.equal(extractPageIdentity(htmlFor({ fetchingLeagueData: true, fallback: {} })), null);
  assert.equal(classifyCandidate(CANDIDATES[0], 200, null).status, 'PAGE_DATA_UNAVAILABLE_UNKNOWN');
});

test('only exact match ID and exact candidate league ID confirms', () => {
  const candidate = CANDIDATES[2];
  assert.equal(classifyCandidate(candidate, 200, { match_id: '1870064', league_id: '9422' }).status,
    'EXACT_ID_AND_CANDIDATE_LEAGUE_ID_CONFIRMED');
  assert.equal(classifyCandidate(candidate, 200, { match_id: '1870064', league_id: '172' }).status,
    'EXACT_ID_CONTRADICTS_CANDIDATE_LEAGUE_ID_REVIEW');
  assert.equal(classifyCandidate(candidate, 403, null).status, 'HTTP_UNAVAILABLE_UNKNOWN');
  assert.equal(classifyCandidate(candidate, 200, { match_id: 'different', league_id: '9422' }).status,
    'RETURNED_MATCH_ID_MISMATCH_REVIEW');
});

test('alternate supported general location is parsed without inference', () => {
  const identity = extractPageIdentity('<script id="__NEXT_DATA__">'
    + JSON.stringify({ props: { pageProps: { general: { matchId: 3214142, leagueId: 172 } } } })
    + '</script>');
  assert.equal(identity.match_id, '3214142');
  assert.equal(identity.league_id, '172');
});
