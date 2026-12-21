import test from 'node:test';
import assert from 'node:assert/strict';
import { CANDIDATES, extractPayloads, classifyCandidate } from '../audit-fotmob-search-suggest-followup.mjs';

test('follow-up is fixed at five unresolved IDs and exactly three terms per candidate', () => {
  assert.equal(CANDIDATES.length, 5);
  assert.ok(CANDIDATES.every(candidate => candidate.terms.length === 3));
  assert.deepEqual(CANDIDATES.map(candidate => candidate.matchId), ['1861033', '1861034', '1870064', '3214142', '3214144']);
  assert.equal(CANDIDATES.reduce((sum, candidate) => sum + candidate.terms.length, 0), 15);
});

test('the corrected team terms match each candidate home and away teams', () => {
  const byId = new Map(CANDIDATES.map(candidate => [candidate.matchId, candidate]));
  assert.deepEqual(byId.get('1861034').terms, [
    '1861034', 'Hammarby TFF Östers IF 2014', 'Östers IF Hammarby TFF 2014'
  ]);
  assert.deepEqual(byId.get('3214144').terms, [
    '3214144', 'Umeå Hammarby TFF 2019', 'Hammarby TFF Umeå 2019'
  ]);
  assert.ok(!CANDIDATES.find(candidate => candidate.matchId === '1861034').terms.some(term => /IK Frej/.test(term)));
  assert.ok(!CANDIDATES.find(candidate => candidate.matchId === '3214144').terms.some(term => /IK Frej/.test(term)));
});

test('extracts only match suggestion payloads', () => {
  assert.deepEqual(extractPayloads({
    matchSuggest: [{ options: [{ payload: { id: '123', leagueId: 172 } }, { payload: { id: '456' } }] }],
    teamSuggest: [{ options: [{ payload: { id: '123', name: 'not a match' } }] }]
  }), [{ id: '123', leagueId: 172 }, { id: '456' }]);
});

test('unrelated search results never establish attribution', () => {
  assert.equal(classifyCandidate(CANDIDATES[0], [{ id: '999', leagueId: 172 }]).status,
    'NOT_FOUND_IN_FOLLOWUP_SEARCH_UNKNOWN');
});

test('exact match ID with candidate league is confirmed', () => {
  assert.equal(classifyCandidate(CANDIDATES[0], [{ id: '1861033', leagueId: 172 }]).status,
    'EXACT_ID_FOUND_MATCHES_CANDIDATE_LEAGUE_ID');
});

test('exact match ID with conflicting league IDs is quarantined', () => {
  assert.equal(classifyCandidate(CANDIDATES[0], [
    { id: '1861033', leagueId: 172 }, { id: '1861033', leagueId: 9422 }
  ]).status, 'EXACT_ID_HAS_CONFLICTING_LEAGUE_IDS_REVIEW');
});

test('missing, unexpected, and contradictory league IDs remain unconfirmed', () => {
  assert.equal(classifyCandidate(CANDIDATES[0], [{ id: '1861033' }]).status,
    'EXACT_ID_FOUND_WITHOUT_LEAGUE_ID_UNKNOWN');
  assert.equal(classifyCandidate(CANDIDATES[0], [{ id: '1861033', leagueId: 168 }]).status,
    'EXACT_ID_FOUND_UNEXPECTED_LEAGUE_ID_REVIEW');
  assert.equal(classifyCandidate(CANDIDATES[0], [{ id: '1861033', leagueId: 9422 }]).status,
    'EXACT_ID_FOUND_CONTRADICTS_CANDIDATE_LEAGUE_ID_REVIEW');
});
