import test from 'node:test'
import assert from 'node:assert/strict'
import { classifyAmbiguousClubCompetition } from '../lib/historical-competition-classifier.mjs'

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
