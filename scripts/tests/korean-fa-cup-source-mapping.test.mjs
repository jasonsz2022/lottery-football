import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import test from 'node:test'

const [historicalImporter, supplementalImporter, scheduleUpdater] = await Promise.all([
  readFile(new URL('../import-all-historical-matches.mjs', import.meta.url), 'utf8'),
  readFile(new URL('../import-supplemental-history.mjs', import.meta.url), 'utf8'),
  readFile(new URL('../../src/main/java/com/eason/worldcup/service/ClubCompetitionScheduleUpdater.java', import.meta.url), 'utf8')
])

test('historical importer maps Korean FA Cup aliases separately from K League 1', () => {
  assert.match(historicalImporter, /\['韩国杯', 'KOREA_FA_CUP'\]/)
  assert.match(historicalImporter, /\['韩国足总杯', 'KOREA_FA_CUP'\]/)
  assert.match(historicalImporter, /\['韩足总杯', 'KOREA_FA_CUP'\]/)
  assert.match(historicalImporter, /\['韩职', 'K_LEAGUE_1'\]/)
})

test('supplemental history maps FotMob and Soccerway Korean Cup sources separately', () => {
  assert.match(supplementalImporter, /leagueId: '9551',\s*competition: 'KOREA_FA_CUP'/)
  assert.match(supplementalImporter, /const SOCCERWAY_KOREA_CUP_SOURCE = \{\s*competition: 'KOREA_FA_CUP'/)
  assert.match(supplementalImporter, /normalizedSourceCompetition === '韩国杯'[\s\S]{0,100}competition: 'KOREA_FA_CUP'/)
  assert.match(supplementalImporter, /KOREA_FA_CUP: '韩国足总杯'/)
  assert.match(supplementalImporter, /competition === 'KOREA_FA_CUP'[\s\S]{0,160}byCompetition\.get\('K_LEAGUE_1'\)/)
})

test('live FotMob Korean Cup schedules do not use the K League 1 identity', () => {
  assert.match(scheduleUpdater, /new FotMobLeagueSource\(Competition\.KOREA_FA_CUP, "9551", "韩国杯", true\)/)
  assert.match(scheduleUpdater, /new FotMobLeagueSource\(Competition\.K_LEAGUE_1, "9080", "韩职", true\)/)
})
