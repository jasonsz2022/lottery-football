/**
 * Conservative classification for generic club-competition labels.
 *
 * Explicitly recognized leagues, cups, continental competitions, super cups,
 * and playoffs remain official even when they share the broad
 * CLUB_OFFICIAL_OTHER identity bucket. Generic labels and unknown labels stay
 * unclassified until their actual competition identity is verified.
 */
const AMBIGUOUS_CLUB_COMPETITIONS = new Set([
  '杯赛',
  '俱乐部赛',
  '俱乐部杯',
  '公开赛杯',
  '联赛杯'
])

const CLUB_FRIENDLY_COMPETITIONS = new Set(['俱乐部友谊赛'])

const VERIFIED_OFFICIAL_CLUB_COMPETITIONS = new Set([
  // Domestic leagues.
  '英甲', '英冠', '英乙', '西乙', '意乙', '荷乙', '葡甲', '土超', '比甲',
  '德乙', '日乙', '罗甲', '塞超', '波甲', '美职足', '美职', '捷甲', '希超',
  '保超', '法乙', '挪超', '瑞甲', '苏超', '塞浦甲', '丹超', '韩挑战联',
  '卢森联', '匈甲', '瑞士超', '威尔士超', '奥甲', '斯洛伐超', '哈萨超',
  '黑山甲', '斯洛文甲', '克甲', '爱超', '阿塞超', '芬甲', '冰超', '亚美尼超',
  '法罗超', '俄超', '墨超', '澳超', '智利甲', '沙职',

  // Domestic cups and league cups.
  '英足总杯', '英联赛杯', '英锦标赛', '德国杯', '意大利杯', '法国杯',
  '法联赛杯', '国王杯', '西国王杯', '土耳其杯', '瑞典杯', '丹麦杯',
  '苏联赛杯', '葡萄牙杯', '葡联赛杯', '奥地利杯', '荷兰杯', '瑞士杯',
  '日联赛杯', '比利时杯', '威联杯', '冰岛杯', '塞杯', '斯洛伐杯',
  '保杯', '卢森杯', '阿塞杯', '天皇杯', '法罗杯', '挪威杯', '澳杯',
  '阿根廷杯', '俄罗斯杯', '智利杯', '匈牙利杯',

  // Continental club competitions.
  '欧协联', '欧协联资格赛', '亚冠', '亚冠精英', '亚冠乙', '解放者杯',
  '中北美冠', '优胜者杯',

  // Super cups and shields.
  '意超杯', '日超杯', '阿超杯', '罗超杯', '波超杯', '俄超杯', '比超杯',
  '英社区盾', '法超杯', '德国超级杯', '荷超杯', '葡超杯', '欧超杯',
  '西超杯', '智超杯', '希腊超杯',

  // Official promotion / relegation playoffs.
  '荷乙附加赛', 'Play-offs 1/2', '墨冠杯', '日职', '瑞超', '芬超', '韩职',\n  '韩国杯', '苏足总杯', '芬兰杯'
])

export function classifyAmbiguousClubCompetition(sourceCompetition) {
  const normalized = String(sourceCompetition ?? '').trim()
  if (!AMBIGUOUS_CLUB_COMPETITIONS.has(normalized)) {
    return null
  }
  return {
    competition: 'CLUB_OFFICIAL_OTHER',
    matchType: 'UNCLASSIFIED'
  }
}

export function classifyHistoricalMatchType(competition, sourceCompetition) {
  const normalized = String(sourceCompetition ?? '').trim()
  if (AMBIGUOUS_CLUB_COMPETITIONS.has(normalized)) {
    return 'UNCLASSIFIED'
  }
  if (CLUB_FRIENDLY_COMPETITIONS.has(normalized) || competition === 'CLUB_FRIENDLY') {
    return 'CLUB_FRIENDLY'
  }
  if (competition === 'INTERNATIONAL_FRIENDLY') {
    return 'INTERNATIONAL_FRIENDLY'
  }
  if (competition === 'CLUB_OFFICIAL_OTHER') {
    return VERIFIED_OFFICIAL_CLUB_COMPETITIONS.has(normalized)
      ? 'OFFICIAL'
      : 'UNCLASSIFIED'
  }
  if (!competition) {
    return 'UNCLASSIFIED'
  }
  return 'OFFICIAL'
}
