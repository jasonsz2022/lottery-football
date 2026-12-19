import test from 'node:test'
import assert from 'node:assert/strict'
import { classifyAmbiguousClubCompetition, classifyHistoricalMatchType } from '../lib/historical-competition-classifier.mjs'

test('generic cup label is kept unclassified instead of being treated as friendly', () => {
  assert.deepEqual(classifyAmbiguousClubCompetition('杯赛'), {
    competition: 'CLUB_OFFICIAL_OTHER',
    matchType: 'UNCLASSIFIED'
  })
})

test('generic club label is also kept unclassified', () => {\n  assert.deepEqual(classifyAmbiguousClubCompetition('俱乐部赛'), {\n    competition: 'CLUB_OFFICIAL_OTHER',\n    matchType: 'UNCLASSIFIED'\n  })\n})\n\ntest('classification tolerates surrounding whitespace', () => {
  assert.deepEqual(classifyAmbiguousClubCompetition(' 杯赛 '), {
    competition: 'CLUB_OFFICIAL_OTHER',
    matchType: 'UNCLASSIFIED'
  })
})

test('specific competition names are left to the explicit competition rules', () => {
  for (const value of ['英足总杯', '德国杯', 'FIFA洲际杯', '']) {
    assert.equal(classifyAmbiguousClubCompetition(value), null)
  }
})

test('known club friendly label remains a friendly match', () => {
  assert.equal(classifyHistoricalMatchType('CLUB_OFFICIAL_OTHER', '俱乐部友谊赛'), 'CLUB_FRIENDLY')
})

test('unmapped competition names are not silently promoted to official matches', () => {
  assert.equal(classifyHistoricalMatchType('CLUB_OFFICIAL_OTHER', '未知赛事名称'), 'UNCLASSIFIED')
  assert.equal(classifyHistoricalMatchType('CLUB_OFFICIAL_OTHER', ''), 'UNCLASSIFIED')
})

test('explicit official competition mappings retain official classification', () => {
  assert.equal(classifyHistoricalMatchType('PREMIER_LEAGUE', '英超'), 'OFFICIAL')
  assert.equal(classifyHistoricalMatchType('CHAMPIONS_LEAGUE', '欧冠'), 'OFFICIAL')
})

test('international friendly mapping remains distinct', () => {
  assert.equal(classifyHistoricalMatchType('INTERNATIONAL_FRIENDLY', '国际赛'), 'INTERNATIONAL_FRIENDLY')
})
