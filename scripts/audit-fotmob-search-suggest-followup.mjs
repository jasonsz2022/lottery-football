#!/usr/bin/env node
/**
 * Second-pass, bounded FotMob search-suggest probe for the five unresolved
 * historical event IDs. Exactly three query variants per candidate (15 GETs).
 * Read-only: no repository data, manifest, database, cache, or model writes.
 */
import fs from 'node:fs/promises';
import path from 'node:path';
import { pathToFileURL } from 'node:url';

const OUTPUT_DIR = process.env.OUTPUT_DIR || 'fotmob-search-followup-output';
const PAUSE_MS = Number(process.env.FOTMOB_SEARCH_PAUSE_MS || 2000);
const TIMEOUT_MS = 15000;
const ALLOWED_LEAGUES = new Set(['172', '9422']);

export const CANDIDATES = Object.freeze([
  { matchId: '1861033', date: '2014-11-07', home: '厄格里特', away: 'Assyriska FF', score: '1-1', candidateLeagueId: '172',
    terms: ['1861033', 'Örgryte Assyriska FF 2014', 'Assyriska FF Örgryte 2014'] },
  { matchId: '1861034', date: '2014-11-07', home: 'Hammarby TFF', away: '厄斯特什', score: '3-0', candidateLeagueId: '172',
    terms: ['1861034', 'Hammarby TFF Östers IF 2014', 'Östers IF Hammarby TFF 2014'] },
  { matchId: '1870064', date: '2014-12-03', home: '光州FC', away: '庆南FC', score: '3-1', candidateLeagueId: '9422',
    terms: ['1870064', 'Gwangju FC Gyeongnam FC 2014', 'Gyeongnam Gwangju 2014'] },
  { matchId: '3214142', date: '2019-11-08', home: 'Landskrona BoIS', away: '厄斯特什', score: '1-1', candidateLeagueId: '172',
    terms: ['3214142', 'Landskrona BoIS Östers IF 2019', 'Landskrona Öster 2019'] },
  { matchId: '3214144', date: '2019-11-08', home: 'Umeå', away: 'Hammarby TFF', score: '1-1', candidateLeagueId: '172',
    terms: ['3214144', 'Umeå Hammarby TFF 2019', 'Hammarby TFF Umeå 2019'] }
]);

if (!Number.isInteger(PAUSE_MS) || PAUSE_MS < 2000 || PAUSE_MS > 30000) {
  throw new Error('FOTMOB_SEARCH_PAUSE_MS must be an integer from 2000 to 30000');
}
if (CANDIDATES.length !== 5 || CANDIDATES.some(x => x.terms.length !== 3)) {
  throw new Error('Follow-up probe is fixed to five candidates and three terms each');
}

export function extractPayloads(payload) {
  const found = [];
  for (const group of (Array.isArray(payload?.matchSuggest) ? payload.matchSuggest : [])) {
    for (const option of (Array.isArray(group?.options) ? group.options : [])) {
      if (option?.payload?.id != null) found.push(option.payload);
    }
  }
  return found;
}

export function classifyCandidate(candidate, payloads) {
  const exactByLeague = new Map();
  for (const payload of payloads) {
    if (String(payload.id) !== candidate.matchId) continue;
    const league = payload.leagueId == null ? '' : String(payload.leagueId);
    const key = league || '(missing)';
    if (!exactByLeague.has(key)) exactByLeague.set(key, payload);
  }
  if (exactByLeague.size === 0) {
    return { status: 'NOT_FOUND_IN_FOLLOWUP_SEARCH_UNKNOWN', exact_hit_count: 0, returned_league_id: null, exact_payloads: [] };
  }
  if (exactByLeague.size > 1) {
    return { status: 'EXACT_ID_HAS_CONFLICTING_LEAGUE_IDS_REVIEW', exact_hit_count: exactByLeague.size, returned_league_id: null, exact_payloads: [...exactByLeague.values()] };
  }
  const [leagueId, payload] = [...exactByLeague.entries()][0];
  if (leagueId === '(missing)') {
    return { status: 'EXACT_ID_FOUND_WITHOUT_LEAGUE_ID_UNKNOWN', exact_hit_count: 1, returned_league_id: null, exact_payloads: [payload] };
  }
  if (!ALLOWED_LEAGUES.has(leagueId)) {
    return { status: 'EXACT_ID_FOUND_UNEXPECTED_LEAGUE_ID_REVIEW', exact_hit_count: 1, returned_league_id: leagueId, exact_payloads: [payload] };
  }
  if (leagueId !== candidate.candidateLeagueId) {
    return { status: 'EXACT_ID_FOUND_CONTRADICTS_CANDIDATE_LEAGUE_ID_REVIEW', exact_hit_count: 1, returned_league_id: leagueId, exact_payloads: [payload] };
  }
  return { status: 'EXACT_ID_FOUND_MATCHES_CANDIDATE_LEAGUE_ID', exact_hit_count: 1, returned_league_id: leagueId, exact_payloads: [payload] };
}

const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));

async function request(term) {
  const url = 'https://apigw.fotmob.com/searchapi/suggest?' + new URLSearchParams({ term, lang: 'en' });
  try {
    const response = await fetch(url, {
      method: 'GET',
      headers: { accept: 'application/json', 'user-agent': 'lottery-football-readonly-search-followup/1.0' },
      signal: AbortSignal.timeout(TIMEOUT_MS)
    });
    const raw = await response.text();
    if (!response.ok) return { url, http_status: response.status, status: 'HTTP_FAILED', error: 'HTTP ' + response.status, raw_body: raw };
    try {
      return { url, http_status: response.status, status: 'SUCCESS', payload: JSON.parse(raw) };
    } catch {
      return { url, http_status: response.status, status: 'INVALID_JSON', error: 'Response was not valid JSON', raw_body: raw };
    }
  } catch (error) {
    return { url, http_status: null, status: 'REQUEST_FAILED', error: String(error?.message || error) };
  }
}

async function main() {
  const requests = [];
  const results = [];
  let requestIndex = 0;
  for (const candidate of CANDIDATES) {
    const candidatePayloads = [];
    const candidateRequests = [];
    for (const term of candidate.terms) {
      if (requestIndex > 0) await sleep(PAUSE_MS);
      requestIndex += 1;
      const response = await request(term);
      const payloads = response.status === 'SUCCESS' ? extractPayloads(response.payload) : [];
      candidatePayloads.push(...payloads);
      const record = {
        candidate_match_id: 'FOTMOB-' + candidate.matchId,
        search_term: term,
        url: response.url,
        http_status: response.http_status,
        request_status: response.status,
        error: response.error || null,
        raw_payload: response.payload ?? null,
        raw_body: response.raw_body ?? null
      };
      requests.push(record);
      candidateRequests.push(record);
      console.log('Query ' + requestIndex + '/15: FOTMOB-' + candidate.matchId + ' term=' + term + ' status=' + response.status);
    }
    const classified = classifyCandidate(candidate, candidatePayloads);
    results.push({
      match_id: 'FOTMOB-' + candidate.matchId,
      manifest_date: candidate.date,
      home_team: candidate.home,
      away_team: candidate.away,
      score: candidate.score,
      candidate_league_id: candidate.candidateLeagueId,
      query_terms: candidate.terms,
      request_statuses: candidateRequests.map(x => ({ http_status: x.http_status, request_status: x.request_status })),
      ...classified
    });
    console.log('Result FOTMOB-' + candidate.matchId + ': ' + classified.status
      + (classified.returned_league_id ? ' leagueId=' + classified.returned_league_id : ''));
  }
  const counts = Object.fromEntries([...new Set(results.map(x => x.status))].sort()
    .map(status => [status, results.filter(x => x.status === status).length]));
  const output = {
    generated_at: new Date().toISOString(),
    source_endpoint: 'https://apigw.fotmob.com/searchapi/suggest',
    method: 'GET',
    pass: 2,
    sample_source: 'Five unresolved candidate IDs from the first six-query audit; 5078166 excluded because it was already confirmed',
    candidate_limit: 5,
    query_variants_per_candidate: 3,
    requests_made: requests.length,
    pause_ms: PAUSE_MS,
    allowed_league_ids: [...ALLOWED_LEAGUES],
    verification_counts: counts,
    results,
    requests,
    safety_note: 'Read-only public search lookup. Numeric-ID, year-qualified team, and alias queries are exploratory only. Exact match ID plus returned leagueId is required. No hit remains UNKNOWN. No manifest, historical data, database, cache, or deployed service is modified.'
  };
  await fs.mkdir(OUTPUT_DIR, { recursive: true });
  await fs.writeFile(path.join(OUTPUT_DIR, 'fotmob-search-suggest-followup-audit.json'), JSON.stringify(output, null, 2) + '\n', 'utf8');
  console.log('Summary: ' + JSON.stringify(counts));
}
if (process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href) {
  main().catch(error => { console.error(error); process.exitCode = 1; });
}
