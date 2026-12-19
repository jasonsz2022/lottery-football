/**
 * Conservative classification for generic club-competition labels.
 *
 * A generic label such as "杯赛" does not identify whether a match is
 * official or friendly. Keep it out of both model populations until the
 * actual competition identity has been verified.
 */
const AMBIGUOUS_CLUB_COMPETITIONS = new Set(['杯赛', '俱乐部赛'])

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
