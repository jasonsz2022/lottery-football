/**
 * Conservative classification for generic club-competition labels.
 *
 * A generic label such as "杯赛" does not identify whether a match is
 * official or friendly. Keep it out of both model populations until the
 * actual competition identity has been verified.
 */
const AMBIGUOUS_CLUB_COMPETITIONS = new Set(['杯赛', '俱乐部赛'])
const CLUB_FRIENDLY_COMPETITIONS = new Set(['俱乐部友谊赛'])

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
  if (!competition || competition === 'CLUB_OFFICIAL_OTHER') {
    return 'UNCLASSIFIED'
  }
  return 'OFFICIAL'
}
