#!/usr/bin/env node
/**
 * Read-only FotMob event provenance audit.
 * Reads the committed candidate manifest and queries league-specific season endpoints.
 * It never writes repository data or calls a write API.
 * Event-ID lookups are scoped to the 12 candidate calendar years only.
 */
import fs from 'node:fs/promises';
import path from 'node:path';
import { pathToFileURL } from 'node:url';

const MANIFEST = 'reports/playoffs_1_2_historical_attribution_candidates_20261220.csv';
const OUTPUT_DIR = process.env.OUTPUT_DIR || 'fotmob-audit-output';
const LEAGUES = [{ id: '172' }, { id: '9422' }];
const PAUSE_MS = Number(process.env.FOTMOB_REQUEST_PAUSE_MS || 800);
if (!Number.isFinite(PAUSE_MS) || PAUSE_MS < 800) {
  throw new Error('FOTMOB_REQUEST_PAUSE_MS must be a finite number >= 800');
}
const MAX_RETRIES = 2;

export function parseCsv(text) {
  const rows = [];
  let row = [], field = '', quoted = false;
  const input = text.replace(/^\uFEFF/, '');
  for (let i = 0; i < input.length; i += 1) {
    const ch = input[i];
    if (quoted) {
      if (ch === '"') {
        if (input[i + 1] === '"') { field += '"'; i += 1; }
        else quoted = false;
      } else field += ch;
    } else if (ch === '"') {
      if (field.length !== 0) throw new Error('Malformed CSV quote placement');
      quoted = true;
    } else if (ch === ',') {
      row.push(field); field = '';
    } else if (ch === '\n') {
      row.push(field); rows.push(row); row = []; field = '';
    } else if (ch !== '\r') field += ch;
  }
  if (quoted) throw new Error('Unterminated quoted CSV field');
  if (field.length || row.length) { row.push(field); rows.push(row); }
  if (rows.length < 2) throw new Error('Candidate manifest has no data rows');
  const headers = rows[0];
  return rows.slice(1).filter(r => r.some(v => v !== '')).map((values, index) => {
    const item = Object.fromEntries(headers.map((h, i) => [h, values[i] ?? '']));
    item._row = index + 2;
    return item;
  });
}

const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));

async function fetchSeason(leagueId, season) {
  const url = 'https://www.fotmob.com/api/data/leagues?id='
    + encodeURIComponent(leagueId)
    + '&ccode3=CHN&season=' + encodeURIComponent(String(season));
  let lastError = null;
  for (let attempt = 0; attempt <= MAX_RETRIES; attempt += 1) {
    try {
      const response = await fetch(url, {
        headers: {
          accept: 'application/json',
          'user-agent': 'lottery-football-readonly-provenance-audit/1.0'
        },
        signal: AbortSignal.timeout(15000)
      });
      if (!response.ok) {
        const error = new Error('HTTP ' + response.status);
        if ((response.status === 429 || response.status >= 500) && attempt < MAX_RETRIES) {
          const retryAfter = Number(response.headers.get('retry-after'));
          await sleep(Number.isFinite(retryAfter) && retryAfter > 0
            ? Math.min(retryAfter * 1000, 15000)
            : 1000 * (attempt + 1));
          lastError = error;
          continue;
        }
        throw error;
      }
      const payload = await response.json();
      const fixtures = payload?.fixtures?.allMatches;
      if (!Array.isArray(fixtures)) {
        throw new Error('Unexpected response schema: fixtures.allMatches is not an array');
      }
      const eventIds = new Map();
      for (const fixture of fixtures) {
        const id = fixture?.id == null ? '' : String(fixture.id);
        if (!id) continue;
        const evidence = {
          event_id: id,
          league_id: leagueId,
          season,
          utc_time: fixture?.status?.utcTime ?? null,
          round: fixture?.round ?? fixture?.roundName ?? null,
          home_team: fixture?.home?.name ?? null,
          away_team: fixture?.away?.name ?? null
        };
        if (!eventIds.has(id)) eventIds.set(id, []);
        eventIds.get(id).push(evidence);
      }
      return {
        league_id: leagueId,
        season,
        endpoint: url,
        status: 'SUCCESS',
        fixture_count: fixtures.length,
        unique_event_id_count: eventIds.size,
        eventIds
      };
    } catch (error) {
      lastError = error;
      if ((error?.name === 'TimeoutError' || error?.name === 'TypeError') && attempt < MAX_RETRIES) {
        await sleep(1000 * (attempt + 1));
        continue;
      }
      break;
    }
  }
  return {
    league_id: leagueId,
    season,
    endpoint: url,
    status: 'FAILED',
    error: String(lastError?.message || lastError || 'Unknown request error')
  };
}

export function classify(matches, queryStatuses) {
  const successCount = queryStatuses.filter(x => (x.status || x.query_status) === 'SUCCESS').length;
  const matchedLeagueIds = [...new Set(matches.map(x => x.league_id))].sort();
  if (matchedLeagueIds.length === 2) return 'EVENT_ID_FOUND_IN_BOTH_LEAGUES_REVIEW_COLLISION';
  if (matches.length > 1) return 'EVENT_ID_DUPLICATED_WITHIN_LEAGUE_REVIEW';
  if (matchedLeagueIds.length === 1) {
    return successCount === 2
      ? 'EVENT_ID_FOUND_IN_EXACTLY_ONE_LEAGUE'
      : 'EVENT_ID_FOUND_BUT_OTHER_LEAGUE_QUERY_FAILED';
  }
  return successCount === 2
    ? 'NO_EVENT_ID_MATCH_IN_RETURNED_FIXTURE_SETS'
    : 'UNVERIFIED_AT_LEAST_ONE_LEAGUE_QUERY_FAILED';
}

async function main() {
  const raw = await fs.readFile(MANIFEST, 'utf8');
  const candidates = parseCsv(raw);
  const seenIds = new Set();
  for (const row of candidates) {
    const match = /^FOTMOB-(\d+)$/.exec(row.match_id || '');
    if (!match) throw new Error('Unexpected match_id at manifest row ' + row._row + ': ' + row.match_id);
    if (seenIds.has(match[1])) throw new Error('Duplicate event ID in manifest: ' + match[1]);
    seenIds.add(match[1]);
    row.event_id = match[1];
    const year = Number(String(row.match_date || '').slice(0, 4));
    if (!Number.isInteger(year) || year < 2000 || year > 2100) {
      throw new Error('Invalid match_date at manifest row ' + row._row + ': ' + row.match_date);
    }
    row.season = year;
  }

  const seasons = [...new Set(candidates.map(x => x.season))].sort((a, b) => a - b);
  const queries = [];
  for (const season of seasons) {
    for (const league of LEAGUES) {
      if (queries.length) await sleep(PAUSE_MS);
      const result = await fetchSeason(league.id, season);
      queries.push(result);
      console.log(result.status + ' FotMob league=' + league.id + ' season=' + season
        + (result.error ? ': ' + result.error : ' (' + result.fixture_count + ' fixtures)'));
    }
  }

  const queryIndex = new Map(queries.map(q => [q.league_id + ':' + q.season, q]));
  const results = candidates.map(row => {
    const checks = LEAGUES.map(league => {
      const query = queryIndex.get(league.id + ':' + row.season);
      const hits = query?.status === 'SUCCESS' ? (query.eventIds.get(row.event_id) || []) : [];
      return { league_id: league.id, query_status: query?.status || 'MISSING', matches: hits };
    });
    const hits = checks.flatMap(x => x.matches);
    return {
      manifest_row: row._row,
      match_id: row.match_id,
      event_id: row.event_id,
      match_date: row.match_date,
      home_team: row.home_team,
      away_team: row.away_team,
      score: row.home_score + '-' + row.away_score,
      team_overlap_candidate_league_id: row.candidate_fotmob_league_id,
      league_checks: checks.map(x => ({
        league_id: x.league_id,
        query_status: x.query_status,
        match_count: x.matches.length
      })),
      exact_event_matches: hits,
      verification_status: classify(hits, checks)
    };
  });

  const statuses = [...new Set(results.map(x => x.verification_status))].sort();
  const summary = {
    generated_at: new Date().toISOString(),
    manifest: MANIFEST,
    candidate_count: results.length,
    queried_league_ids: LEAGUES.map(x => x.id),
    seasons_queried: seasons,
    query_count: queries.length,
    successful_query_count: queries.filter(x => x.status === 'SUCCESS').length,
    failed_query_count: queries.filter(x => x.status !== 'SUCCESS').length,
    verification_counts: Object.fromEntries(statuses.map(status => [
      status, results.filter(x => x.verification_status === status).length
    ])),
    query_results: queries.map(({ eventIds, ...q }) => q),
    candidates: results,
    safety_note: 'Read-only provider lookup. A missing event ID in a returned fixture set is not proof of wrong attribution if provider history is incomplete. Do not migrate labels unless the exact event ID is found in an authoritative league response and reviewed.'
  };

  await fs.mkdir(OUTPUT_DIR, { recursive: true });
  const jsonPath = path.join(OUTPUT_DIR, 'fotmob-playoffs-1-2-event-id-audit.json');
  const csvPath = path.join(OUTPUT_DIR, 'fotmob-playoffs-1-2-event-id-audit.csv');
  await fs.writeFile(jsonPath, JSON.stringify(summary, null, 2) + '\n', 'utf8');

  const columns = [
    'match_id', 'event_id', 'match_date', 'home_team', 'away_team', 'score',
    'team_overlap_candidate_league_id', 'verification_status',
    'league_172_query_status', 'league_172_match_count',
    'league_9422_query_status', 'league_9422_match_count'
  ];
  const quote = value => '"' + String(value ?? '').replace(/"/g, '""') + '"';
  const csv = [
    columns.join(','),
    ...results.map(row => {
      const byId = new Map(row.league_checks.map(x => [x.league_id, x]));
      return [
        row.match_id, row.event_id, row.match_date, row.home_team, row.away_team, row.score,
        row.team_overlap_candidate_league_id, row.verification_status,
        byId.get('172').query_status, byId.get('172').match_count,
        byId.get('9422').query_status, byId.get('9422').match_count
      ].map(quote).join(',');
    })
  ].join('\n') + '\n';
  await fs.writeFile(csvPath, csv, 'utf8');

  console.log('Candidates: ' + results.length);
  console.log('Verification counts: ' + JSON.stringify(summary.verification_counts));
  console.log('Failed season queries: ' + summary.failed_query_count + '/' + summary.query_count);
  console.log('Wrote ' + jsonPath + ' and ' + csvPath);
  if (summary.failed_query_count > 0) {
    console.warn('Some provider queries failed; affected rows are explicitly unverified.');
  }
}

if (process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href) {
  main().catch(error => {
    console.error(error);
    process.exitCode = 1;
  });
}
