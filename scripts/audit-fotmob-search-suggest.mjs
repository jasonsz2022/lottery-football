#!/usr/bin/env node
/**
 * Bounded, read-only FotMob public search-suggest provenance probe.
 * Queries exactly six preselected fixtures. It never writes repository data
 * and never changes the historical manifest or any model/runtime state.
 */
import fs from 'node:fs/promises';
import path from 'node:path';
import { pathToFileURL } from 'node:url';
import { parseCsv } from './audit-fotmob-playoff-event-provenance.mjs';

const MANIFEST = 'reports/playoffs_1_2_historical_attribution_candidates_20261220.csv';
const OUTPUT_DIR = process.env.OUTPUT_DIR || 'fotmob-search-audit-output';
const PAUSE_MS = Number(process.env.FOTMOB_SEARCH_PAUSE_MS || 2000);
const TIMEOUT_MS = 15000;
const EXPECTED_LEAGUES = new Set(['172', '9422']);

// Search terms are fixed and bounded; candidate IDs and expected facts are
// always reloaded from the committed manifest and joined by exact match_id.
export const SAMPLE = Object.freeze([
  { matchId: '1861033', term: 'Örgryte Assyriska FF' },
  { matchId: '1861034', term: 'Hammarby TFF Öster' },
  { matchId: '1870064', term: 'Gwangju FC Gyeongnam FC' },
  { matchId: '3214142', term: 'Landskrona BoIS Öster' },
  { matchId: '3214144', term: 'Umeå FC IK Frej' },
  { matchId: '5078166', term: 'Jeju SK Suwon Samsung Bluewings' }
]);

if (!Number.isInteger(PAUSE_MS) || PAUSE_MS < 2000 || PAUSE_MS > 30000) {
  throw new Error('FOTMOB_SEARCH_PAUSE_MS must be an integer from 2000 to 30000');
}

export function extractMatchSuggestions(payload) {
  const groups = Array.isArray(payload?.matchSuggest) ? payload.matchSuggest : [];
  const matches = [];
  for (const group of groups) {
    for (const option of (Array.isArray(group?.options) ? group.options : [])) {
      const item = option?.payload;
      if (item && item.id != null) matches.push(item);
    }
  }
  return matches;
}

export function classifySearchResult(matches, expectedId, candidateLeagueId = null) {
  const exact = matches.filter(item => String(item.id) === String(expectedId));
  if (exact.length === 0) return { status: 'NOT_FOUND_IN_SEARCH_SUGGEST_UNKNOWN', exactCount: 0, leagueId: null };
  if (exact.length > 1) return { status: 'DUPLICATE_EXACT_ID_REVIEW', exactCount: exact.length, leagueId: null };
  const leagueId = exact[0].leagueId == null ? '' : String(exact[0].leagueId);
  if (!leagueId) return { status: 'EXACT_ID_FOUND_WITHOUT_LEAGUE_ID_UNKNOWN', exactCount: 1, leagueId: null };
  if (!EXPECTED_LEAGUES.has(leagueId)) {
    return { status: 'EXACT_ID_FOUND_UNEXPECTED_LEAGUE_ID_REVIEW', exactCount: 1, leagueId };
  }
  if (candidateLeagueId != null && String(candidateLeagueId) !== leagueId) {
    return { status: 'EXACT_ID_FOUND_CONTRADICTS_CANDIDATE_LEAGUE_ID_REVIEW', exactCount: 1, leagueId };
  }
  return {
    status: candidateLeagueId == null
      ? 'EXACT_ID_FOUND_WITH_LEAGUE_ID'
      : 'EXACT_ID_FOUND_MATCHES_CANDIDATE_LEAGUE_ID',
    exactCount: 1,
    leagueId
  };
}

const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));

async function fetchSuggestion(term) {
  const url = 'https://apigw.fotmob.com/searchapi/suggest?'
    + new URLSearchParams({ term, lang: 'en' }).toString();
  try {
    const response = await fetch(url, {
      method: 'GET',
      headers: {
        accept: 'application/json',
        'user-agent': 'lottery-football-readonly-search-audit/1.0'
      },
      signal: AbortSignal.timeout(TIMEOUT_MS)
    });
    const bodyText = await response.text();
    if (!response.ok) {
      return { url, http_status: response.status, status: 'HTTP_FAILED', error: 'HTTP ' + response.status, raw_body: bodyText };
    }
    let payload;
    try {
      payload = JSON.parse(bodyText);
    } catch {
      return { url, http_status: response.status, status: 'INVALID_JSON', error: 'Response was not valid JSON', raw_body: bodyText };
    }
    return { url, http_status: response.status, status: 'SUCCESS', payload };
  } catch (error) {
    return { url, http_status: null, status: 'REQUEST_FAILED', error: String(error?.message || error) };
  }
}

async function main() {
  const rows = parseCsv(await fs.readFile(MANIFEST, 'utf8'));
  const byId = new Map(rows.map(row => [String(row.match_id || '').replace(/^FOTMOB-/, ''), row]));
  const results = [];
  const requests = [];

  for (let index = 0; index < SAMPLE.length; index += 1) {
    const sample = SAMPLE[index];
    const row = byId.get(sample.matchId);
    if (!row) throw new Error('Sample match ID missing from committed manifest: ' + sample.matchId);
    if (index > 0) await sleep(PAUSE_MS);
    const response = await fetchSuggestion(sample.term);
    requests.push({
      match_id: 'FOTMOB-' + sample.matchId,
      search_term: sample.term,
      url: response.url,
      http_status: response.http_status,
      request_status: response.status,
      error: response.error || null,
      raw_payload: response.payload ?? null,
      raw_body: response.raw_body ?? null
    });
    const matches = response.status === 'SUCCESS' ? extractMatchSuggestions(response.payload) : [];
    const classified = response.status === 'SUCCESS'
      ? classifySearchResult(matches, sample.matchId, row.candidate_fotmob_league_id)
      : { status: 'UNVERIFIED_SEARCH_REQUEST_FAILED', exactCount: 0, leagueId: null };
    const exact = matches.filter(item => String(item.id) === sample.matchId);
    results.push({
      match_id: row.match_id,
      manifest_date: row.match_date,
      home_team: row.home_team,
      away_team: row.away_team,
      score: row.home_score + '-' + row.away_score,
      candidate_league_id: row.candidate_fotmob_league_id,
      search_term: sample.term,
      request_status: response.status,
      http_status: response.http_status,
      exact_match_count: classified.exactCount,
      returned_league_id: classified.leagueId,
      verification_status: classified.status,
      exact_payloads: exact
    });
    console.log(row.match_id + ': ' + classified.status
      + (classified.leagueId ? ' leagueId=' + classified.leagueId : ''));
  }

  const counts = Object.fromEntries([...new Set(results.map(x => x.verification_status))]
    .sort().map(status => [status, results.filter(x => x.verification_status === status).length]));
  const output = {
    generated_at: new Date().toISOString(),
    source_endpoint: 'https://apigw.fotmob.com/searchapi/suggest',
    method: 'GET',
    manifest: MANIFEST,
    sample_limit: SAMPLE.length,
    requests_made: requests.length,
    pause_ms: PAUSE_MS,
    expected_league_ids: [...EXPECTED_LEAGUES],
    verification_counts: counts,
    results,
    requests,
    safety_note: 'Read-only public search lookup. Exact match ID plus returned leagueId is the required association. Missing search hits are UNKNOWN, not proof of absence or a different league. No manifest, historical data, database, cache, or deployed service is modified.'
  };
  await fs.mkdir(OUTPUT_DIR, { recursive: true });
  await fs.writeFile(path.join(OUTPUT_DIR, 'fotmob-search-suggest-sample-audit.json'),
    JSON.stringify(output, null, 2) + '\n', 'utf8');
  console.log('Summary: ' + JSON.stringify(counts));
  console.log('Wrote ' + OUTPUT_DIR);
}

if (process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href) {
  main().catch(error => {
    console.error(error);
    process.exitCode = 1;
  });
}
