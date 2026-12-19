import test from 'node:test'\nimport { readFile } from 'node:fs/promises'
import assert from 'node:assert/strict'
import { classifyAmbiguousClubCompetition, classifyHistoricalMatchType } from '../lib/historical-competition-classifier.mjs'

test('generic cup label is kept unclassified instead of being treated as friendly', () => {
  assert.deepEqual(classifyAmbiguousClubCompetition('杯赛'), {
    competition: 'CLUB_OFFICIAL_OTHER',
    matchType: 'UNCLASSIFIED'
  })
})

test('generic club label is also kept unclassified', () => {
  assert.deepEqual(classifyAmbiguousClubCompetition('俱乐部赛'), {
    competition: 'CLUB_OFFICIAL_OTHER',
    matchType: 'UNCLASSIFIED'
  })
})

test('classification tolerates surrounding whitespace', () => {
  assert.deepEqual(classifyAmbiguousClubCompetition(' 杯赛 '), {
    competition: 'CLUB_OFFICIAL_OTHER',
    matchType: 'UNCLASSIFIED'
  })
})

test('specific competition names are left to the explicit competition rules', () => {
  for (const value of ['英足总杯', '德国杯', 'FIFA洲际杯', '俱乐部友谊赛', '']) {
    assert.equal(classifyAmbiguousClubCompetition(value), null)
  }
})

test('known club friendly label remains a friendly match', () => {
  assert.equal(classifyHistoricalMatchType('CLUB_OFFICIAL_OTHER', '俱乐部友谊赛'), 'CLUB_FRIENDLY')
})

test('verified long-tail league, cup, super cup, playoff and continental labels remain official', () => {\n  for (const value of ['英甲', '英足总杯', '德国超级杯', '荷乙附加赛', '欧协联资格赛']) {\n    assert.equal(classifyHistoricalMatchType('CLUB_OFFICIAL_OTHER', value), 'OFFICIAL', value)\n  }\n})\n\ntest('generic cup labels remain unclassified even when they contain cup wording', () => {\n  for (const value of ['杯赛', '俱乐部赛', '俱乐部杯', '公开赛杯', '联赛杯']) {\n    assert.equal(classifyHistoricalMatchType('CLUB_OFFICIAL_OTHER', value), 'UNCLASSIFIED', value)\n  }\n})\n\ntest('unmapped competition names are not silently promoted to official matches', () => {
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

test('all current CLUB_OFFICIAL_OTHER source labels are explicitly classified or flagged ambiguous', async () => {
  const csv = await readFile(new URL('../../src/main/resources/data/historical_matches.csv', import.meta.url), 'utf8')
  const sourceLabels = new Set()
  for (const line of csv.split(/\\r?\\n/).slice(1)) {
    if (!line) continue
    const columns = line.split(',')
    if (columns[2] !== 'CLUB_OFFICIAL_OTHER') continue
    const sourceCompetition = columns.at(-1).replace(/^"|"$/g, '').trim()
    if (sourceCompetition) sourceLabels.add(sourceCompetition)
  }
  assert.equal(sourceLabels.size, 119)
  for (const sourceCompetition of sourceLabels) {
    const result = classifyHistoricalMatchType('CLUB_OFFICIAL_OTHER', sourceCompetition)
    if (classifyAmbiguousClubCompetition(sourceCompetition)) {
      assert.equal(result, 'UNCLASSIFIED', sourceCompetition)
    } else {
      assert.equal(result, 'OFFICIAL', sourceCompetition)
    }
  }
})
