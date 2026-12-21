#!/usr/bin/env node
/**
 * Bounded, read-only probe of five FotMob public match pages.
 * One sequential HTML GET per candidate; follows normal redirects only.
 * Never calls /api/*, retries, uses credentials, or changes source data.
 */
import fs from 'node:fs/promises';
import path from 'node:path';
import { pathToFileURL } from 'node:url';

const OUTPUT_DIR = process.env.OUTPUT_DIR || 'fotmob-match-page-output';
const PAUSE_MS = Number(process.env.FOTMOB_PAGE_PAUSE_MS || 3000);
const TIMEOUT_MS = 15000;
const MAX_HTML_BYTES = 5 * 1024 * 1024;

export const CANDIDATES = Object.freeze([
  { matchId: '1861033', date: '2014-11-07', home: 'Örgryte', away: 'Assyriska FF', score: '1-1', candidateLeagueId: '172' },
  { matchId: '1861034', date: '2014-11-07', home: 'Hammarby TFF', away: 'Östers IF', score: '3-0', candidateLeagueId: '172' },
  { matchId: '1870064', date: '2014-12-03', home: 'Gwangju FC', away: 'Gyeongnam FC', score: '3-1', candidateLeagueId: '9422' },
  { matchId: '3214142', date: '2019-11-08', home: 'Landskrona BoIS', away: 'Östers IF', score: '1-1', candidateLeagueId: '172' },
  { matchId: '3214144', date: '2019-11-08', home: 'Umeå', away: 'Hammarby TFF', score: '1-1', candidateLeagueId: '172' }
]);

if (!Number.isInteger(PAUSE_MS) || PAUSE_MS < 2000 || PAUSE_MS > 30000) {
  throw new Error('FOTMOB_PAGE_PAUSE_MS must be an integer from 2000 to 30000');
}
if (CANDIDATES.length !== 5 || new Set(CANDIDATES.map(x => x.matchId)).size !== 5) {
  throw new Error('Probe is fixed to five unique candidate IDs');
}

function normalizeTeamName(value) {
  return typeof value === 'string'
    ? value.normalize('NFKC').trim().replace(/\\s+/g, ' ').toLowerCase()
    : null;
}

function normalizeScore(value) {
  if (typeof value !== 'string') return null;
  const match = value.trim().match(/^(\\d+)\\s*[-–:]\\s*(\\d+)$/);
  return match ? `${match[1]}-${match[2]}` : null;
}

function extractScore(general) {
  const direct = [
    general.scoreStr,
    general.matchStatus?.scoreStr,
    typeof general.score === 'string' ? general.score : null
  ];
  for (const value of direct) {
    const score = normalizeScore(value);
    if (score) return score;
  }

  const homeScore = general.homeScore ?? general.homeTeam?.score;
  const awayScore = general.awayScore ?? general.awayTeam?.score;
  if (homeScore != null && awayScore != null
      && /^\\d+$/.test(String(homeScore)) && /^\\d+$/.test(String(awayScore))) {
    return `${Number(homeScore)}-${Number(awayScore)}`;
  }
  return null;
}

export function extractPageIdentity(html) {
  if (typeof html !== 'string') return null;
  const match = html.match(/<script\\b[^>]*\\bid=["']__NEXT_DATA__["'][^>]*>([\\s\\S]*?)<\\/script>/i);
  if (!match) return null;
  let nextData;
  try {
    nextData = JSON.parse(match[1]);
  } catch {
    return null;
  }
  const pageProps = nextData?.props?.pageProps;
  const general = pageProps?.content?.general
    ?? pageProps?.general
    ?? pageProps?.content?.matchDetails?.general;
  if (!general || typeof general !== 'object') return null;
  const identity = {
    match_id: general.matchId == null ? null : String(general.matchId),
    league_id: general.leagueId == null ? null : String(general.leagueId),
    league_name: typeof general.leagueName === 'string' ? general.leagueName : null,
    match_name: typeof general.matchName === 'string' ? general.matchName : null,
    match_time_utc: typeof general.matchTimeUTCDate === 'string' ? general.matchTimeUTCDate : null,
    home_team: typeof general.homeTeam?.name === 'string' ? general.homeTeam.name : null,
    away_team: typeof general.awayTeam?.name === 'string' ? general.awayTeam.name : null,
    score: extractScore(general)
  };
  return Object.values(identity).some(value => value !== null) ? identity : null;
}

function compareExact(actual, expected, normalize = value => value) {
  if (actual == null || actual === '' || expected == null || expected === '') return 'UNKNOWN';
  return normalize(actual) === normalize(expected) ? 'MATCH' : 'MISMATCH_REVIEW';
}

function compareUtcDate(actualTimestamp, candidateDate) {
  if (typeof actualTimestamp !== 'string' || !/^\\d{4}-\\d{2}-\\d{2}T/.test(actualTimestamp)
      || !Number.isFinite(Date.parse(actualTimestamp))
      || typeof candidateDate !== 'string' || !/^\\d{4}-\\d{2}-\\d{2}$/.test(candidateDate)) {
    return 'UNKNOWN';
  }
  const utcDate = new Date(actualTimestamp).toISOString().slice(0, 10);
  return utcDate === candidateDate ? 'MATCH' : 'UTC_DATE_DIFFERS_REVIEW';
}

export function classifyCandidate(candidate, httpStatus, identity) {
  if (httpStatus !== 200) {
    return {
      status: 'HTTP_UNAVAILABLE_UNKNOWN',
      identity_status: 'HTTP_UNAVAILABLE_UNKNOWN',
      row_status: 'ROW_FIELDS_UNAVAILABLE_UNKNOWN',
      field_checks: null
    };
  }
  if (!identity) {
    return {
      status: 'PAGE_DATA_UNAVAILABLE_UNKNOWN',
      identity_status: 'PAGE_DATA_UNAVAILABLE_UNKNOWN',
      row_status: 'ROW_FIELDS_UNAVAILABLE_UNKNOWN',
      field_checks: null
    };
  }
  if (!identity.match_id) {
    return {
      status: 'MATCH_ID_MISSING_UNKNOWN',
      identity_status: 'MATCH_ID_MISSING_UNKNOWN',
      row_status: 'ROW_FIELDS_INCOMPLETE_UNKNOWN',
      field_checks: null
    };
  }
  if (identity.match_id !== candidate.matchId) {
    return {
      status: 'RETURNED_MATCH_ID_MISMATCH_REVIEW',
      identity_status: 'RETURNED_MATCH_ID_MISMATCH_REVIEW',
      row_status: 'ROW_FIELDS_NOT_ASSESSED',
      field_checks: null
    };
  }

  const identityStatus = !identity.league_id
    ? 'EXACT_MATCH_ID_WITHOUT_LEAGUE_ID_UNKNOWN'
    : identity.league_id !== candidate.candidateLeagueId
      ? 'EXACT_ID_CONTRADICTS_CANDIDATE_LEAGUE_ID_REVIEW'
      : 'EXACT_ID_AND_CANDIDATE_LEAGUE_ID_MATCHED';

  const fieldChecks = {
    match_id: 'MATCH',
    league_id: compareExact(identity.league_id, candidate.candidateLeagueId),
    home_team: compareExact(identity.home_team, candidate.home, normalizeTeamName),
    away_team: compareExact(identity.away_team, candidate.away, normalizeTeamName),
    utc_date: compareUtcDate(identity.match_time_utc, candidate.date),
    score: compareExact(identity.score, candidate.score, normalizeScore)
  };

  const checks = Object.values(fieldChecks);
  const hasConflict = checks.some(value => value === 'MISMATCH_REVIEW' || value === 'UTC_DATE_DIFFERS_REVIEW');
  const hasUnknown = checks.some(value => value === 'UNKNOWN');
  const rowStatus = hasConflict
    ? 'ROW_FIELDS_CONFLICT_REVIEW'
    : hasUnknown
      ? 'ROW_FIELDS_INCOMPLETE_UNKNOWN'
      : 'ROW_FIELDS_MATCHED';

  let status = identityStatus;
  if (identityStatus === 'EXACT_ID_AND_CANDIDATE_LEAGUE_ID_MATCHED') {
    status = rowStatus === 'ROW_FIELDS_CONFLICT_REVIEW'
      ? 'EXACT_ID_AND_CANDIDATE_LEAGUE_ID_MATCHED_ROW_FIELDS_REVIEW'
      : rowStatus === 'ROW_FIELDS_INCOMPLETE_UNKNOWN'
        ? 'EXACT_ID_AND_CANDIDATE_LEAGUE_ID_MATCHED_ROW_FIELDS_INCOMPLETE_UNKNOWN'
        : 'FULL_CANDIDATE_FIELDS_MATCHED';
  }

  return { status, identity_status: identityStatus, row_status: rowStatus, field_checks: fieldChecks };
}

async function requestPage(matchId) {
  const url = 'https://www.fotmob.com/match/' + encodeURIComponent(matchId);
  try {
    const response = await fetch(url, {
      method: 'GET',
      redirect: 'follow',
      headers: {
        accept: 'text/html,application/xhtml+xml',
        'user-agent': 'lottery-football-readonly-match-page-probe/1.0'
      },
      signal: AbortSignal.timeout(TIMEOUT_MS)
    });
    if (!response.ok) {
      await response.body?.cancel();
      return { url, final_url: response.url, http_status: response.status, identity: null };
    }
    const declaredLength = Number(response.headers.get('content-length') || 0);
    if (declaredLength > MAX_HTML_BYTES) {
      await response.body?.cancel();
      return { url, final_url: response.url, http_status: response.status, request_status: 'HTML_TOO_LARGE', identity: null };
    }
    const html = await response.text();
    if (Buffer.byteLength(html, 'utf8') > MAX_HTML_BYTES) {
      return { url, final_url: response.url, http_status: response.status, request_status: 'HTML_TOO_LARGE', identity: null };
    }
    return {
      url,
      final_url: response.url,
      http_status: response.status,
      request_status: 'HTML_RECEIVED',
      identity: extractPageIdentity(html)
    };
  } catch (error) {
    return { url, final_url: null, http_status: null, request_status: 'REQUEST_FAILED', error: String(error?.message || error), identity: null };
  }
}

async function main() {
  const results = [];
  for (let index = 0; index < CANDIDATES.length; index += 1) {
    if (index > 0) await new Promise(resolve => setTimeout(resolve, PAUSE_MS));
    const candidate = CANDIDATES[index];
    const response = await requestPage(candidate.matchId);
    const classification = classifyCandidate(candidate, response.http_status, response.identity);
    results.push({
      match_id: 'FOTMOB-' + candidate.matchId,
      manifest_date: candidate.date,
      manifest_home: candidate.home,
      manifest_away: candidate.away,
      manifest_score: candidate.score,
      candidate_league_id: candidate.candidateLeagueId,
      request_url: response.url,
      final_url: response.final_url,
      http_status: response.http_status,
      request_status: response.request_status || (response.identity ? 'PAGE_DATA_PARSED' : 'PAGE_DATA_NOT_PRESENT'),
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
    source: 'FotMob public match-page HTML only',
    method: 'GET',
    requests_made: results.length,
    pause_ms: PAUSE_MS,
    timeout_ms: TIMEOUT_MS,
    max_html_bytes: MAX_HTML_BYTES,
    retries: 0,
    api_requests: 0,
    verification_counts: counts,
    results,
    safety_note: 'One bounded sequential HTML request per fixed candidate, following ordinary redirects. No /api/* requests, credentials, browser automation, proxy, retry, or cache-busting. Only identity and structured score fields from __NEXT_DATA__ are retained. Match ID + league ID is reported separately from exact team, UTC-date, and score comparisons. UTC calendar dates are compared literally and never converted to a local date. Missing fields remain UNKNOWN; date differences and field conflicts require review. No missing data, HTTP errors, or mismatches imply event absence or permit inferred attribution. Original manifest values are copied for comparison and never changed.'
  };
  await fs.mkdir(OUTPUT_DIR, { recursive: true });
  await fs.writeFile(path.join(OUTPUT_DIR, 'fotmob-match-page-probe.json'), JSON.stringify(output, null, 2) + '\n', 'utf8');
  console.log('Summary: ' + JSON.stringify(counts));
}

if (process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href) {
  main().catch(error => { console.error(error); process.exitCode = 1; });
}
