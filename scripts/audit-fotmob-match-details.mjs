#!/usr/bin/env node
/**
 * One-pass, read-only FotMob matchDetails probe for five unresolved historical IDs.
 * Exactly one sequential GET per candidate; no retries, cache-busting, or writes
 * to repository data. Only identity fields are retained in the artifact.
 */
import fs from 'node:fs/promises';
import path from 'node:path';
import { pathToFileURL } from 'node:url';

const OUTPUT_DIR = process.env.OUTPUT_DIR || 'fotmob-match-details-output';
const PAUSE_MS = Number(process.env.FOTMOB_DETAILS_PAUSE_MS || 2000);
const TIMEOUT_MS = 15000;
const ALLOWED_LEAGUES = new Set(['172', '9422']);

export const CANDIDATES = Object.freeze([
  { matchId: '1861033', date: '2014-11-07', home: 'Örgryte', away: 'Assyriska FF', score: '1-1', candidateLeagueId: '172' },
  { matchId: '1861034', date: '2014-11-07', home: 'Hammarby TFF', away: 'Östers IF', score: '3-0', candidateLeagueId: '172' },
  { matchId: '1870064', date: '2014-12-03', home: 'Gwangju FC', away: 'Gyeongnam FC', score: '3-1', candidateLeagueId: '9422' },
  { matchId: '3214142', date: '2019-11-08', home: 'Landskrona BoIS', away: 'Östers IF', score: '1-1', candidateLeagueId: '172' },
  { matchId: '3214144', date: '2019-11-08', home: 'Umeå', away: 'Hammarby TFF', score: '1-1', candidateLeagueId: '172' }
]);

if (!Number.isInteger(PAUSE_MS) || PAUSE_MS < 2000 || PAUSE_MS > 30000) {
  throw new Error('FOTMOB_DETAILS_PAUSE_MS must be an integer from 2000 to 30000');
}
if (CANDIDATES.length !== 5 || new Set(CANDIDATES.map(x => x.matchId)).size !== 5) {
  throw new Error('Probe is fixed to five unique candidate IDs');
}

export function extractIdentity(payload) {
  const general = payload?.general;
  if (!general || typeof general !== 'object') return null;
  return {
    match_id: general.matchId == null ? null : String(general.matchId),
    league_id: general.leagueId == null ? null : String(general.leagueId),
    league_name: typeof general.leagueName === 'string' ? general.leagueName : null,
    match_name: typeof general.matchName === 'string' ? general.matchName : null,
    match_time_utc: typeof general.matchTimeUTCDate === 'string' ? general.matchTimeUTCDate : null,
    home_team: typeof general.homeTeam?.name === 'string' ? general.homeTeam.name : null,
    away_team: typeof general.awayTeam?.name === 'string' ? general.awayTeam.name : null
  };
}

export function classifyCandidate(candidate, httpStatus, identity) {
  if (httpStatus !== 200) return { status: 'HTTP_UNAVAILABLE_UNKNOWN' };
  if (!identity) return { status: 'UNRECOGNIZED_PAYLOAD_UNKNOWN' };
  if (!identity.match_id) return { status: 'MATCH_ID_MISSING_UNKNOWN' };
  if (identity.match_id !== candidate.matchId) return { status: 'RETURNED_MATCH_ID_MISMATCH_REVIEW' };
  if (!identity.league_id) return { status: 'EXACT_MATCH_ID_WITHOUT_LEAGUE_ID_UNKNOWN' };
  if (!ALLOWED_LEAGUES.has(identity.league_id)) return { status: 'EXACT_ID_UNEXPECTED_LEAGUE_ID_REVIEW' };
  if (identity.league_id !== candidate.candidateLeagueId) return { status: 'EXACT_ID_CONTRADICTS_CANDIDATE_LEAGUE_ID_REVIEW' };
  return { status: 'EXACT_ID_AND_CANDIDATE_LEAGUE_ID_CONFIRMED' };
}

const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));

async function request(matchId) {
  const url = 'https://www.fotmob.com/api/data/matchDetails?' + new URLSearchParams({ matchId });
  try {
    const response = await fetch(url, {
      method: 'GET',
      headers: { accept: 'application/json', 'user-agent': 'lottery-football-readonly-match-details-probe/1.0' },
      signal: AbortSignal.timeout(TIMEOUT_MS)
    });
    if (!response.ok) {
      await response.body?.cancel();
      return { url, http_status: response.status, request_status: 'HTTP_FAILED', identity: null };
    }
    let payload;
    try {
      payload = await response.json();
    } catch {
      return { url, http_status: response.status, request_status: 'INVALID_JSON', identity: null };
    }
    const identity = extractIdentity(payload);
    return { url, http_status: response.status, request_status: identity ? 'SUCCESS' : 'UNRECOGNIZED_PAYLOAD', identity };
  } catch (error) {
    return { url, http_status: null, request_status: 'REQUEST_FAILED', error: String(error?.message || error), identity: null };
  }
}

async function main() {
  const results = [];
  for (let index = 0; index < CANDIDATES.length; index += 1) {
    if (index > 0) await sleep(PAUSE_MS);
    const candidate = CANDIDATES[index];
    const response = await request(candidate.matchId);
    const classification = classifyCandidate(candidate, response.http_status, response.identity);
    results.push({
      match_id: 'FOTMOB-' + candidate.matchId,
      manifest_date: candidate.date,
      manifest_home: candidate.home,
      manifest_away: candidate.away,
      manifest_score: candidate.score,
      candidate_league_id: candidate.candidateLeagueId,
      request_url: response.url,
      http_status: response.http_status,
      request_status: response.request_status,
      error: response.error || null,
      returned_identity: response.identity,
      ...classification
    });
    console.log('FOTMOB-' + candidate.matchId + ': ' + classification.status
      + (response.http_status == null ? '' : ' HTTP ' + response.http_status));
  }
  const counts = Object.fromEntries([...new Set(results.map(x => x.status))].sort()
    .map(status => [status, results.filter(x => x.status === status).length]));
  const output = {
    generated_at: new Date().toISOString(),
    endpoint: 'https://www.fotmob.com/api/data/matchDetails',
    method: 'GET',
    requests_made: results.length,
    pause_ms: PAUSE_MS,
    timeout_ms: TIMEOUT_MS,
    retries: 0,
    verification_counts: counts,
    results,
    safety_note: 'One bounded read-only request per candidate. Only the returned general identity fields are retained. A result is confirmed only when returned matchId exactly equals the candidate ID and leagueId exactly equals the candidate league ID. HTTP errors, missing fields, and mismatches never imply absence or permit inferred attribution. No manifest, historical CSV, database, cache, model, or deployed service is modified.'
  };
  await fs.mkdir(OUTPUT_DIR, { recursive: true });
  await fs.writeFile(path.join(OUTPUT_DIR, 'fotmob-match-details-probe.json'), JSON.stringify(output, null, 2) + '\n', 'utf8');
  console.log('Summary: ' + JSON.stringify(counts));
}

if (process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href) {
  main().catch(error => { console.error(error); process.exitCode = 1; });
}
