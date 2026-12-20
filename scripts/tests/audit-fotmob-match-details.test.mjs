import test from 'node:test';
import assert from 'node:assert/strict';
import { CANDIDATES, extractIdentity, classifyCandidate } from '../audit-fotmob-match-details.mjs';

test('probe is fixed to the five unresolved IDs and expected league candidates', () => {
  assert.deepEqual(CANDIDATES.map(x => x.matchId), ['1861033', '1861034', '1870064', '3214142', '3214144']);
  assert.deepEqual(CANDIDATES.map(x => x.candidateLeagueId), ['172', '172', '9422', '172', '172']);
});

test('extracts only general match and competition identity fields', () => {
  assert.deepEqual(extractIdentity({
    general: {
      matchId: 1861033, leagueId: 172, leagueName: 'Play-offs 1/2',
      matchName: 'Örgryte-vs-Assyriska FF', matchTimeUTCDate: '2014-11-06T18:00:00.000Z',
      homeTeam: { id: 1, name: 'Örgryte' }, awayTeam: { id: 2, name: 'Assyriska FF' }
    },
    content: { unrelated: 'must not be retained' }
  }), {
    match_id: '1861033', league_id: '172', league_name: 'Play-offs 1/2',
    match_name: 'Örgryte-vs-Assyriska FF', match_time_utc: '2014-11-06T18:00:00.000Z',
    home_team: 'Örgryte', away_team: 'Assyriska FF'
  });
});

test('unrecognized payloads and unavailable HTTP responses remain unknown', () => {
  assert.equal(extractIdentity({ match: { id: '1861033' } }), null);
  assert.equal(classifyCandidate(CANDIDATES[0], 403, null).status, 'HTTP_UNAVAILABLE_UNKNOWN');
  assert.equal(classifyCandidate(CANDIDATES[0], 200, null).status, 'UNRECOGNIZED_PAYLOAD_UNKNOWN');
});

test('exact match and expected league IDs are required for confirmation', () => {
  const c = CANDIDATES[0];
  assert.equal(classifyCandidate(c, 200, { match_id: '1861033', league_id: '172' }).status,
    'EXACT_ID_AND_CANDIDATE_LEAGUE_ID_CONFIRMED');
  assert.equal(classifyCandidate(c, 200, { match_id: '9999999', league_id: '172' }).status,
    'RETURNED_MATCH_ID_MISMATCH_REVIEW');
  assert.equal(classifyCandidate(c, 200, { match_id: '1861033', league_id: null }).status,
    'EXACT_MATCH_ID_WITHOUT_LEAGUE_ID_UNKNOWN');
  assert.equal(classifyCandidate(c, 200, { match_id: '1861033', league_id: '168' }).status,
    'EXACT_ID_UNEXPECTED_LEAGUE_ID_REVIEW');
  assert.equal(classifyCandidate(c, 200, { match_id: '1861033', league_id: '9422' }).status,
    'EXACT_ID_CONTRADICTS_CANDIDATE_LEAGUE_ID_REVIEW');
});

test('Korean candidate accepts only the exact candidate league ID 9422', () => {
  const c = CANDIDATES.find(x => x.matchId === '1870064');
  assert.equal(classifyCandidate(c, 200, { match_id: '1870064', league_id: '9422' }).status,
    'EXACT_ID_AND_CANDIDATE_LEAGUE_ID_CONFIRMED');
  assert.equal(classifyCandidate(c, 200, { match_id: '1870064', league_id: '172' }).status,
    'EXACT_ID_CONTRADICTS_CANDIDATE_LEAGUE_ID_REVIEW');
});
