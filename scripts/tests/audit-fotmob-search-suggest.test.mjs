import test from 'node:test';
import assert from 'node:assert/strict';
import { extractMatchSuggestions, classifySearchResult, SAMPLE } from '../audit-fotmob-search-suggest.mjs';

test('sample is bounded to the six approved manifest event IDs and candidate league hypotheses', () => {
  assert.deepEqual(SAMPLE.map(item => item.matchId), [
    '1861033', '1861034', '1870064', '3214142', '3214144', '5078166'
  ]);
  assert.deepEqual(SAMPLE.map(item => item.candidateLeagueId), ['172', '172', '9422', '172', '172', '9422']);
  assert.equal(SAMPLE.length, 6);
  assert.ok(SAMPLE.every(item => item.term && item.matchDate && item.homeTeam && item.awayTeam && item.score));
});

test('extracts only matchSuggest option payloads', () => {
  const items = extractMatchSuggestions({
    matchSuggest: [{ options: [
      { payload: { id: 123, leagueId: 172, leagueName: 'Play-offs 1/2' } },
      { payload: { id: 456, leagueId: 9422 } }
    ] }],
    teamSuggest: [{ options: [{ payload: { id: 123, name: 'not a match' } }] }]
  });
  assert.equal(items.length, 2);
  assert.equal(items[0].id, 123);
});

test('exact event ID is required; unrelated search hits are not attributed', () => {
  assert.equal(
    classifySearchResult([{ id: '999', leagueId: 172 }], '123').status,
    'NOT_FOUND_IN_SEARCH_SUGGEST_UNKNOWN'
  );
});

test('one exact match with expected league ID is recognized', () => {
  assert.deepEqual(
    classifySearchResult([{ id: '123', leagueId: 9422 }], '123', '9422'),
    { status: 'EXACT_ID_FOUND_MATCHES_CANDIDATE_LEAGUE_ID', exactCount: 1, leagueId: '9422' }
  );
});

test('missing league ID, unexpected league ID, duplicate IDs, and contradictory hypotheses are quarantined', () => {
  assert.equal(
    classifySearchResult([{ id: '123' }], '123').status,
    'EXACT_ID_FOUND_WITHOUT_LEAGUE_ID_UNKNOWN'
  );
  assert.equal(
    classifySearchResult([{ id: '123', leagueId: 47 }], '123').status,
    'EXACT_ID_FOUND_UNEXPECTED_LEAGUE_ID_REVIEW'
  );
  assert.equal(
    classifySearchResult([{ id: '123', leagueId: 172 }, { id: '123', leagueId: 172 }], '123').status,
    'DUPLICATE_EXACT_ID_REVIEW'
  );
  assert.equal(
    classifySearchResult([{ id: '123', leagueId: 172 }], '123', '9422').status,
    'EXACT_ID_FOUND_CONTRADICTS_CANDIDATE_LEAGUE_ID_REVIEW'
  );
});
