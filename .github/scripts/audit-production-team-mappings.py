#!/usr/bin/env python3
"""Read-only audit of the production team mapping CSV against refreshed schedules."""
import argparse
import csv
import hashlib
import json
import re
import unicodedata
from collections import defaultdict
from datetime import datetime
from pathlib import Path
from zoneinfo import ZoneInfo

PRIORITY = {
    "HISTORICAL_MATCHES": 1, "HISTORICAL_ODDS": 2, "ESPN_SCHEDULE": 3,
    "INFERRED_DUPLICATE": 3, "VERIFIED_ALIAS": 4, "VERIFIED_SPORTTERY": 6,
    "MANUAL": 7,
}
TZ = ZoneInfo("Asia/Shanghai")

def canonical(value):
    value = unicodedata.normalize("NFKD", value or "")
    value = "".join(c for c in value if not unicodedata.combining(c))
    return "".join(c for c in value.upper() if c.isalnum())

def canonical_club(value):
    value = unicodedata.normalize("NFKD", value or "")
    value = "".join(c for c in value if not unicodedata.combining(c)).upper()
    value = "".join(c if c.isalnum() else " " for c in value)
    value = re.sub(r"^(AFC|AC|AS|CA|CD|CF|FC|FK|SC|SV|TSG)\s+", "", value)
    value = re.sub(r"\s+(AFC|AC|AS|CA|CD|CF|FC|FK|SC|SV|TSG)$", "", value)
    return value.replace(" ", "")

def parse_kickoff(value):
    if not value:
        return None
    v = value.strip()
    if v.endswith(" UTC"):
        v = v[:-4].replace(" ", "T") + "+00:00"
    try:
        dt = datetime.fromisoformat(v.replace("Z", "+00:00"))
        if dt.tzinfo is not None:
            return dt.astimezone(TZ).replace(tzinfo=None)
        return dt
    except ValueError:
        for fmt in ("%Y-%m-%d %H:%M:%S", "%Y-%m-%d %H:%M"):
            try:
                return datetime.strptime(v, fmt)
            except ValueError:
                pass
    return None

def load_mapping(path):
    raw = Path(path).read_bytes()
    with open(path, newline="", encoding="utf-8-sig") as f:
        rows = list(csv.DictReader(f))
    global_map = {"exact": {}, "club": {}}
    competition_maps = defaultdict(lambda: {"exact": {}, "club": {}})
    for line, row in enumerate(rows, start=2):
        comp = (row.get("competition") or "").strip()
        std = (row.get("standard_team_name") or "").strip()
        alias = (row.get("alias_team_name") or "").strip()
        source = (row.get("source") or "").strip()
        if not comp or not std or not alias:
            continue
        target = global_map if comp == "*" else competition_maps[comp]
        candidate = {"standard": std, "priority": PRIORITY.get(source, 0)}
        ek = canonical(alias)
        current = target["exact"].get(ek)
        if current is None or candidate["priority"] > current["priority"]:
            target["exact"][ek] = candidate
        elif candidate["priority"] == current["priority"] and current["standard"] != std:
            raise RuntimeError(f"Translator exact-key conflict at CSV line {line}: {alias} -> {std}, existing {current['standard']}")
        ck = canonical_club(alias)
        if ck:
            old = target["club"].get(ck)
            if old is None or candidate["priority"] > old["priority"]:
                target["club"][ck] = candidate
    return rows, global_map, competition_maps, hashlib.sha256(raw).hexdigest()

def lookup(maps, name):
    item = maps["exact"].get(canonical(name))
    if item is not None:
        return item
    return maps["club"].get(canonical_club(name))

def translate(name, comp, global_map, competition_maps):
    current = (name or "").strip()
    if not current:
        return current, False
    visited = set()
    ever_mapped = False
    while canonical(current) not in visited:
        visited.add(canonical(current))
        cm = lookup(competition_maps.get(comp, {"exact": {}, "club": {}}), current) if comp else None
        gm = lookup(global_map, current)
        selected = cm if cm and (not gm or cm["priority"] >= gm["priority"]) else gm
        if selected is None or selected["standard"] == current:
            return current, ever_mapped
        current = selected["standard"]
        ever_mapped = True
    return current, ever_mapped

def legacy_comp(league):
    v = canonical(league)
    mapping = {
        "CHAMPIONSLEAGUE":"CHAMPIONS_LEAGUE","UEFACHAMPIONSLEAGUE":"CHAMPIONS_LEAGUE","UCL":"CHAMPIONS_LEAGUE",
        "EUROPALEAGUE":"EUROPA_LEAGUE","UEFAEUROPALEAGUE":"EUROPA_LEAGUE","UEL":"EUROPA_LEAGUE",
        "PREMIERLEAGUE":"PREMIER_LEAGUE","ENGLISHPREMIERLEAGUE":"PREMIER_LEAGUE","EPL":"PREMIER_LEAGUE",
        "LALIGA":"LA_LIGA","SPANISHLALIGA":"LA_LIGA","PRIMERA":"LA_LIGA",
        "SERIEA":"SERIE_A","ITALIANSERIEA":"SERIE_A",
        "BUNDESLIGA":"BUNDESLIGA","GERMANBUNDESLIGA":"BUNDESLIGA",
        "LIGUE1":"LIGUE_1","FRENCHLIGUE1":"LIGUE_1",
        "PRIMEIRALIGA":"PRIMEIRA_LIGA","PORTUGUESELIGA":"PRIMEIRA_LIGA","LIGAPORTUGAL":"PRIMEIRA_LIGA",
        "EREDIVISIE":"EREDIVISIE","DUTCHEREDIVISIE":"EREDIVISIE",
        "ALLSVENSKAN":"SWEDISH_ALLSVENSKAN","SWEDISHALLSVENSKAN":"SWEDISH_ALLSVENSKAN",
        "VEIKKAUSLIIGA":"FINNISH_VEIKKAUSLIIGA","FINNISHVEIKKAUSLIIGA":"FINNISH_VEIKKAUSLIIGA",
        "KLEAGUE1":"K_LEAGUE_1","KLEAGUE":"K_LEAGUE_1",
        "SCOTTISHFACUP":"SCOTTISH_FA_CUP","SCOTTISHCUP":"SCOTTISH_FA_CUP",
    }
    return mapping.get(v)

def country_comp(league, country):
    l, c = canonical(league), canonical(country)
    if c == "GERMANY" and l == "BUNDESLIGA": return "BUNDESLIGA"
    if c == "ITALY" and l == "SERIEA": return "SERIE_A"
    if c == "PORTUGAL" and l in {"LIGAPORTUGAL", "PRIMEIRALIGA"}: return "PRIMEIRA_LIGA"
    if c == "ENGLAND" and l == "PREMIERLEAGUE": return "PREMIER_LEAGUE"
    if c == "SPAIN" and l in {"LALIGA", "PRIMERADIVISION"}: return "LA_LIGA"
    if c == "FRANCE" and l == "LIGUE1": return "LIGUE_1"
    if c == "NETHERLANDS" and l == "EREDIVISIE": return "EREDIVISIE"
    if c == "SWEDEN" and l == "ALLSVENSKAN": return "SWEDISH_ALLSVENSKAN"
    if c == "FINLAND" and l == "VEIKKAUSLIIGA": return "FINNISH_VEIKKAUSLIIGA"
    if c == "SOUTHKOREA" and l in {"KLEAGUE1", "KLEAGUE"}: return "K_LEAGUE_1"
    if c == "EUROPE" and l == "UEFACHAMPIONSLEAGUE": return "CHAMPIONS_LEAGUE"
    if c == "EUROPE" and l == "UEFAEUROPALEAGUE": return "EUROPA_LEAGUE"
    return None

def compact_row(r):
    return {k: r.get(k, "") for k in ("competition","standard_team_name","alias_team_name","alias_type","source","last_seen_date")}

def main():
    ap = argparse.ArgumentParser()
    for arg in ("source","refresh-report","schedules","mapping","output"):
        ap.add_argument("--"+arg, required=True)
    a = ap.parse_args()
    source_rows = json.loads(Path(a.source).read_text(encoding="utf-8"))
    refresh = json.loads(Path(a.refresh_report).read_text(encoding="utf-8"))
    schedules = json.loads(Path(a.schedules).read_text(encoding="utf-8"))
    mappings, global_map, comp_maps, mapping_sha = load_mapping(a.mapping)
    if len(source_rows) != 27:
        raise RuntimeError(f"Expected original 27 source matches; found {len(source_rows)}")
    if len(schedules) != int(refresh.get("localProjectSchedules", -1)):
        raise RuntimeError(f"Schedule snapshot count {len(schedules)} does not equal refreshed report count {refresh.get('localProjectSchedules')}")
    if len(schedules) < 29000:
        raise RuntimeError(f"Refreshed schedule snapshot unexpectedly small: {len(schedules)}")

    source_names = sorted({r.get("home_team","") for r in source_rows} | {r.get("away_team","") for r in source_rows})
    source_names = [n for n in source_names if n]
    relevant_comps = sorted({c for r in source_rows for c in (legacy_comp(r.get("league_name","")), country_comp(r.get("league_name",""),r.get("venue_country",""))) if c})
    alias_exact = defaultdict(list)
    alias_club = defaultdict(list)
    standard_rows = defaultdict(list)
    for row in mappings:
        scope = row.get("competition","").strip()
        alias = row.get("alias_team_name","").strip()
        std = row.get("standard_team_name","").strip()
        if not alias or not std: continue
        alias_exact[(scope, canonical(alias))].append(row)
        alias_club[(scope, canonical_club(alias))].append(row)
        standard_rows[(scope, canonical(std))].append(row)

    source_team_audit = []
    global_exact_covered = global_club_covered = 0
    for name in source_names:
        g_exact = alias_exact.get(("*", canonical(name)), [])
        g_club = alias_club.get(("*", canonical_club(name)), [])
        if g_exact: global_exact_covered += 1
        if g_club: global_club_covered += 1
        comps = sorted({c for r in source_rows
                        if name in (r.get("home_team"), r.get("away_team"))
                        for c in (legacy_comp(r.get("league_name","")), country_comp(r.get("league_name",""), r.get("venue_country","")))
                        if c})
        if not comps: comps = [None]
        by_comp = []
        for comp in comps:
            mapped, had = translate(name, comp, global_map, comp_maps)
            exact_rows = [x for x in mappings if x.get("competition") in ({"*",comp} if comp else {"*"}) and canonical(x.get("alias_team_name","")) == canonical(name)]
            club_rows = [x for x in mappings if x.get("competition") in ({"*",comp} if comp else {"*"}) and canonical_club(x.get("alias_team_name","")) == canonical_club(name)]
            same_standard = [x for x in mappings if x.get("competition") in ({"*",comp} if comp else {"*"}) and canonical(x.get("standard_team_name","")) == canonical(mapped)]
            by_comp.append({
                "competition": comp or "GLOBAL_ONLY",
                "effectiveMappedName": mapped,
                "mappingApplied": had,
                "exactAliasRows": [compact_row(x) for x in exact_rows],
                "clubTokenAliasRows": [compact_row(x) for x in club_rows],
                "sameStandardNameAliases": [compact_row(x) for x in same_standard],
                "sameStandardAliasCount": len({(x.get("alias_team_name"),x.get("alias_type")) for x in same_standard}),
            })
        source_team_audit.append({
            "sourceTeam": name,
            "globalExactAliasRowCount": len(g_exact),
            "globalClubTokenAliasRowCount": len(g_club),
            "hasGlobalExactMapping": bool(g_exact),
            "hasGlobalClubTokenMapping": bool(g_club),
            "effectiveByCompetition": by_comp,
        })

    # Detect alias keys that could resolve to different standard names, separately for
    # exact and club-token normalization, within each scope. Repeated scopes are expected.
    def collisions(index):
        out=[]
        for (scope,key), rows in index.items():
            standards=sorted({r.get("standard_team_name","") for r in rows})
            if len(standards)>1:
                out.append({"scope":scope,"normalizedAlias":key,"standards":standards,
                            "rows":[compact_row(r) for r in rows]})
        return out
    exact_collisions = collisions(alias_exact)
    club_collisions = collisions(alias_club)
    multi_alias_standards=[]
    for (scope,std), rows in standard_rows.items():
        aliases=sorted({(r.get("alias_team_name",""),r.get("alias_type","")) for r in rows})
        if len(aliases)>1:
            multi_alias_standards.append({"scope":scope,"standardCanonical":std,
                "aliasCount":len(aliases),"aliases":[{"alias":x[0],"aliasType":x[1]} for x in aliases]})

    # Pre-index schedules by competition and cache normalized local team names.
    schedule_index=[]
    team_schedule_index=defaultdict(list)
    for s in schedules:
        comp=s.get("competition","")
        h_en,h_cn=s.get("homeTeamEn",""),s.get("homeTeamCn","")
        a_en,a_cn=s.get("awayTeamEn",""),s.get("awayTeamCn","")
        hset={canonical(translate(n,comp,global_map,comp_maps)[0]) for n in (h_en,h_cn) if n}
        aset={canonical(translate(n,comp,global_map,comp_maps)[0]) for n in (a_en,a_cn) if n}
        entry={"row":s,"home":hset,"away":aset,"dt":None}
        try: entry["dt"]=datetime.fromisoformat(s["date"]+"T"+s["kickoff"])
        except Exception: pass
        schedule_index.append(entry)
        for n in hset: team_schedule_index[(comp,n)].append(entry)
        for n in aset: team_schedule_index[(comp,n)].append(entry)

    def team_candidates(name):
        seen=set(); found=[]
        for comp in sorted({s.get("competition","") for s in schedules}):
            mapped,_=translate(name,comp,global_map,comp_maps)
            key=canonical(mapped)
            for e in team_schedule_index.get((comp,key),[]):
                mid=e["row"].get("matchId")
                if mid not in seen:
                    seen.add(mid)
                    found.append({"matchId":mid,"competition":comp,"date":e["row"].get("date"),
                        "kickoff":e["row"].get("kickoff"),"homeTeamEn":e["row"].get("homeTeamEn"),
                        "homeTeamCn":e["row"].get("homeTeamCn"),"awayTeamEn":e["row"].get("awayTeamEn"),
                        "awayTeamCn":e["row"].get("awayTeamCn"),
                        "sourceTranslatedName":mapped,
                        "side":"HOME" if key in e["home"] else "AWAY"})
        found.sort(key=lambda x:(x["date"] or "",x["kickoff"] or "",x["matchId"] or ""))
        return found

    match_evidence=[]
    for index, src in enumerate(source_rows, start=1):
        home, away = src.get("home_team",""), src.get("away_team","")
        league, country = src.get("league_name",""), src.get("venue_country","")
        kickoff = parse_kickoff(src.get("match_date",""))
        legacy, constrained = legacy_comp(league), country_comp(league,country)
        comparisons={}
        for mode, comp in (("legacyCompetition",legacy),("countryLeagueCompetition",constrained)):
            mh,_=translate(home,comp,global_map,comp_maps)
            ma,_=translate(away,comp,global_map,comp_maps)
            hk,ak=canonical(mh),canonical(ma)
            pairs=[]
            for e in schedule_index:
                same=hk in e["home"] and ak in e["away"]
                reverse=hk in e["away"] and ak in e["home"]
                if not same and not reverse: continue
                local_dt=e["dt"]
                diff=int((kickoff-local_dt).total_seconds()/60) if kickoff and local_dt else None
                pairs.append({
                    "matchId":e["row"].get("matchId"),"competition":e["row"].get("competition"),
                    "date":e["row"].get("date"),"kickoff":e["row"].get("kickoff"),
                    "homeTeamEn":e["row"].get("homeTeamEn"),"homeTeamCn":e["row"].get("homeTeamCn"),
                    "awayTeamEn":e["row"].get("awayTeamEn"),"awayTeamCn":e["row"].get("awayTeamCn"),
                    "direction":"SAME_HOME_AWAY" if same else "REVERSED",
                    "competitionMatches":bool(comp and e["row"].get("competition")==comp),
                    "kickoffDifferenceMinutes":diff,
                    "within90Minutes":bool(diff is not None and abs(diff)<=90),
                })
            pairs.sort(key=lambda p:(not p["competitionMatches"],not p["within90Minutes"],p["date"] or "",p["kickoff"] or ""))
            correct=[p for p in pairs if p["competitionMatches"] and p["direction"]=="SAME_HOME_AWAY" and p["within90Minutes"]]
            if not comp: status,reason="UNSUPPORTED","UNSUPPORTED_OR_AMBIGUOUS_LEAGUE_COUNTRY"
            elif not pairs: status,reason="UNMATCHED","NO_TEAM_PAIR_IN_REFRESHED_SCHEDULES"
            elif not any(p["competitionMatches"] for p in pairs): status,reason="UNMATCHED","COMPETITION_CLASSIFICATION_MISMATCH"
            elif not any(p["competitionMatches"] and p["direction"]=="SAME_HOME_AWAY" for p in pairs): status,reason="UNMATCHED","HOME_AWAY_DIRECTION_MISMATCH"
            elif not correct: status,reason="TIME_MISMATCH","NO_SAME_DIRECTION_CANDIDATE_WITHIN_90_MINUTES"
            elif len(correct)==1: status,reason="UNIQUE",""
            else: status,reason="AMBIGUOUS","MULTIPLE_SAME_DIRECTION_CANDIDATES_WITHIN_90_MINUTES"
            comparisons[mode]={
                "expectedCompetition":comp,"mappedHomeTeam":mh,"mappedAwayTeam":ma,
                "homeTeamCandidates":team_candidates(home)[:50],
                "awayTeamCandidates":team_candidates(away)[:50],
                "homeTeamCandidateCount":len(team_candidates(home)),
                "awayTeamCandidateCount":len(team_candidates(away)),
                "pairCandidates":pairs,"status":status,"reason":reason,
                "uniqueCandidate":correct[0] if status=="UNIQUE" else None,
            }
        match_evidence.append({
            "sourceIndex":index,"matchLink":src.get("match_link"),"league":league,"country":country,
            "homeTeam":home,"awayTeam":away,"sourceKickoff":src.get("match_date"),
            "normalizedKickoffAsiaShanghai":kickoff.isoformat(sep=" ") if kickoff else None,
            "legacyCompetition":legacy,"countryLeagueCompetition":constrained,
            "comparisons":comparisons,
        })

    summary={}
    for mode in ("legacyCompetition","countryLeagueCompetition"):
        counts=defaultdict(int)
        for m in match_evidence: counts[m["comparisons"][mode]["status"]]+=1
        summary[mode]=dict(sorted(counts.items()))
    report={
        "diagnosticVersion":3,
        "diagnosticMode":"GUI-equivalent refresh; production CSV audited independently of Maven test resources",
        "sourceMatches":len(source_rows),
        "uniqueSourceTeams":len(source_names),
        "refreshedScheduleCount":len(schedules),
        "sourceWindowScheduleCount":refresh.get("fullSourceWindowScheduleCount"),
        "mappingCsv":{"path":a.mapping,"sha256":mapping_sha,"rowCount":len(mappings),
            "globalRows":sum(1 for r in mappings if r.get("competition")=="*"),
            "competitionScopedRows":sum(1 for r in mappings if r.get("competition")!="*"),
            "columns":list(mappings[0].keys()) if mappings else []},
        "sourceTeamCoverage":{"globalExactAliasCovered":global_exact_covered,
            "globalClubTokenAliasCovered":global_club_covered,
            "globalExactCoverageRate":round(global_exact_covered/len(source_names),4) if source_names else 0,
            "globalClubTokenCoverageRate":round(global_club_covered/len(source_names),4) if source_names else 0},
        "mappingCollisionAudit":{"exactAliasCollisions":len(exact_collisions),
            "clubTokenAliasCollisions":len(club_collisions),
            "exactAliasCollisionDetails":exact_collisions,
            "clubTokenAliasCollisionDetails":club_collisions,
            "standardNamesWithMultipleAliases":len(multi_alias_standards),
            "standardNameAliasDetails":multi_alias_standards},
        "sourceTeamAudits":source_team_audit,
        "matchSummary":summary,
        "perMatchEvidence":match_evidence,
        "safety":{"mappingCsvModified":False,"productionSourceModified":False,
            "sportteryRefreshMocked":True,"scheduleCacheIsolatedUnderRunnerTemp":True,
            "previousDiagnosticUsedMavenTestResourceOverrideRisk":True},
    }
    Path(a.output).parent.mkdir(parents=True,exist_ok=True)
    Path(a.output).write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding="utf-8")
    print(json.dumps({"sourceMatches":len(source_rows),"sourceTeams":len(source_names),
        "refreshedSchedules":len(schedules),"mappingRows":len(mappings),
        "coverage":report["sourceTeamCoverage"],"collisions":report["mappingCollisionAudit"] | {
            "exactAliasCollisions":len(exact_collisions),"clubTokenAliasCollisions":len(club_collisions)},
        "matchSummary":summary,"output":a.output},ensure_ascii=False,indent=2))

if __name__ == "__main__":
    main()
