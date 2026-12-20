import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import { classify, parseCsv } from '../audit-fotmob-playoff-event-provenance.mjs';

test('CSV parser handles commas, escaped quotes, and CRLF', () => {
  const rows = parseCsv('id,name,note\r\n"1","Club, A","He said ""go"""\r\n');
  assert.equal(rows.length, 1);
  assert.equal(rows[0].name, 'Club, A');
  assert.equal(rows[0].note, 'He said "go"');
});

test('classification distinguishes exact, collision, missing, and failed lookups', () => {
  const successful = [{ status: 'SUCCESS' }, { status: 'SUCCESS' }];
  assert.equal(classify([{ league_id: '172' }], successful), 'EVENT_ID_FOUND_IN_EXACTLY_ONE_LEAGUE');
  assert.equal(classify([{ league_id: '172' }], [{ query_status: 'SUCCESS' }, { query_status: 'SUCCESS' }]), 'EVENT_ID_FOUND_IN_EXACTLY_ONE_LEAGUE');
  assert.equal(classify([{ league_id: '172' }, { league_id: '172' }], successful), 'EVENT_ID_DUPLICATED_WITHIN_LEAGUE_REVIEW');
  assert.equal(classify([{ league_id: '172' }, { league_id: '9422' }], successful), 'EVENT_ID_FOUND_IN_BOTH_LEAGUES_REVIEW_COLLISION');
  assert.equal(classify([], successful), 'NO_EVENT_ID_MATCH_IN_RETURNED_FIXTURE_SETS');
  assert.equal(
    classify([{ league_id: '172' }], [{ status: 'SUCCESS' }, { status: 'FAILED' }]),
    'EVENT_ID_FOUND_BUT_OTHER_LEAGUE_QUERY_FAILED'
  );
  assert.equal(
    classify([], [{ status: 'SUCCESS' }, { status: 'FAILED' }]),
    'UNVERIFIED_AT_LEAST_ONE_LEAGUE_QUERY_FAILED'
  );
});

test('committed candidate manifest has 78 unique FotMob event IDs and valid source labels', async () => {
  const raw = await fs.readFile(
    'reports/playoffs_1_2_historical_attribution_candidates_20261220.csv',
    'utf8'
  );
  const rows = parseCsv(raw);
  assert.equal(rows.length, 78);
  const ids = rows.map(row => row.match_id);
  assert.equal(new Set(ids).size, 78);
  const paired = rows.filter(row => row.historical_row_match_status === 'EXACT_FIXTURE_FACT_PAIR_IN_SAME_HISTORICAL_CSV_NOT_PROVIDER_ID_PROOF');
  assert.equal(paired.length, 17);
  assert.ok(paired.every(row => row.candidate_fotmob_league_id === '9422'));
  assert.ok(paired.every(row => row.corroborating_historical_source_label === '韩职'));
  assert.ok(rows.every(row => row.stored_broad_competition === 'CLUB_OFFICIAL_OTHER'));
  for (const row of rows) {
    assert.match(row.match_id, /^FOTMOB-\d+$/);
    assert.equal(row.current_source_competition, 'Play-offs 1/2');
    assert.equal(row.attribution_status, 'CANDIDATE_NOT_VERIFIED');
    assert.match(row.match_date, /^\d{4}-\d{2}-\d{2}$/);
  }
});
