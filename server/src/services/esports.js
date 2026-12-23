import { odGet } from './opendota.js';

/*
 * 赛事中心的数据（参考 MAX+ 的赛事页）：进行中的职业比赛 + 近期赛果 + 近期赛事。
 * 数据都来自 OpenDota 的公开接口，不需要任何密钥：
 *   /live        正在进行的对局（前 100 场，职业联赛进行时会出现在里面，league_id > 0）
 *   /proMatches  最近 100 场职业比赛（约覆盖最近 3 天），带系列赛编号和大比分
 *   /leagues     赛事名录（名称、级别）
 * OpenDota 没有预告 / 赛程接口，所以这里只有"进行中"和"已结束"，不编造还没打的赛程。
 */

const TIER_LABEL = { premium: '顶级赛事', professional: '职业赛事' };

/** 看直播：跳到各平台的搜索结果（国内在前）。关键词 = 对阵或赛事名 */
export const STREAM_PLATFORMS = [
  { id: 'douyu', name: '斗鱼', region: 'cn', url: (kw) => `https://www.douyu.com/search?keyword=${encodeURIComponent(kw)}` },
  { id: 'huya', name: '虎牙', region: 'cn', url: (kw) => `https://www.huya.com/search?searchKeyword=${encodeURIComponent(kw)}` },
  { id: 'bilibili', name: 'B站直播', region: 'cn', url: (kw) => `https://search.bilibili.com/live?keyword=${encodeURIComponent(kw)}` },
  { id: 'douyin', name: '抖音', region: 'cn', url: (kw) => `https://www.douyin.com/search/${encodeURIComponent(kw)}?type=live` },
  { id: 'twitch', name: 'Twitch', region: 'global', url: () => 'https://www.twitch.tv/directory/game/Dota%202' },
  { id: 'youtube', name: 'YouTube', region: 'global', url: (kw) => `https://www.youtube.com/results?search_query=${encodeURIComponent(`${kw} live`)}` }
];

/** 直播搜索关键词：有对阵用对阵，否则用赛事名 */
export function streamKeyword({ leagueName, teamA, teamB }) {
  if (teamA && teamB) return `${teamA} vs ${teamB}`;
  return `Dota2 ${leagueName || ''}`.trim();
}

export function streamChoices(game) {
  const kw = streamKeyword(game);
  return STREAM_PLATFORMS.map((p) => ({ id: p.id, name: p.name, region: p.region, url: p.url(kw) }));
}

function shortName(name) {
  const words = String(name || '').trim().split(/\s+/).filter(Boolean);
  if (!words.length) return '?';
  if (words.length === 1) return words[0].slice(0, 4).toUpperCase();
  return words.map((w) => w[0]).join('').toUpperCase().slice(0, 4);
}

function teamOf(id, name) {
  const n = String(name || '').trim();
  return { teamId: String(id || 0), name: n, short: shortName(n) };
}

const num = (v) => (Number.isFinite(Number(v)) ? Number(v) : 0);

function normalizeGame(m) {
  return {
    matchId: String(m.match_id || ''),
    startTime: num(m.start_time),
    duration: num(m.duration),
    radiantWin: Boolean(m.radiant_win),
    // /proMatches 用 radiant_name / dire_name（没有队伍时是 null），/leagues/{id}/matches 用 radiant_team_name
    teamRadiant: teamOf(m.radiant_team_id ?? m.team_id_radiant, m.radiant_name ?? m.radiant_team_name ?? m.team_name_radiant),
    teamDire: teamOf(m.dire_team_id ?? m.team_id_dire, m.dire_name ?? m.dire_team_name ?? m.team_name_dire),
    leagueId: String(m.leagueid ?? m.league_id ?? 0),
    leagueName: String(m.league_name || '').trim(),
    seriesId: num(m.series_id),
    // 0 = 单场（这时的 radiant_score / dire_score 是击杀数），1 = BO3，2 = BO5（这时是大比分）
    seriesType: num(m.series_type),
    scoreRadiant: num(m.radiant_score),
    scoreDire: num(m.dire_score)
  };
}

/** 有队名的对局才进赛果榜（没有队名的是平台自办的水友赛，看不出谁是谁） */
const hasTeams = (g) => Boolean(g.teamRadiant.name && g.teamDire.name);

/**
 * 把对局按系列赛归组。有系列赛编号的按编号；没有的按"同一赛事 + 同一对阵 + 同一天"。
 * 返回的每一项：{ seriesKey, leagueId, leagueName, leagueTier, teamA, teamB, scoreA, scoreB, bestOf, games, lastTime }
 */
/** 一局的胜者是 series 的 A 队还是 B 队（A / B = 最新一局的天辉 / 夜魇；两边会换边，所以按队名比） */
function teamLetter(g, top) {
  const winner = g.radiantWin ? g.teamRadiant : g.teamDire;
  if (winner.name && winner.name === top.teamRadiant.name) return 'A';
  if (winner.name && winner.name === top.teamDire.name) return 'B';
  return '';
}

export function groupSeries(games, leagueOf) {
  const groups = new Map();
  for (const g of games) {
    const names = [g.teamRadiant.name, g.teamDire.name].sort().join('|');
    const key = g.seriesId > 0 ? `s${g.seriesId}` : `${g.leagueId}|${names}|${Math.floor(g.startTime / 86400)}`;
    if (!groups.has(key)) groups.set(key, []);
    groups.get(key).push(g);
  }
  return [...groups.entries()].map(([seriesKey, list]) => {
    // 新→旧：第一场（最新一局）决定 A / B（A = 天辉，B = 夜魇），顺序稳定
    list.sort((a, b) => b.startTime - a.startTime);
    const top = list[0];
    const info = leagueOf(top.leagueId, top.leagueName);
    // 系列赛大比分 = 这个系列里各自赢了几局（接口给的 radiant_score 在职业比赛里是击杀数，不能用）
    let winsA = 0;
    let winsB = 0;
    for (const g of list) {
      const letter = teamLetter(g, top);
      if (letter === 'A') winsA += 1;
      else if (letter === 'B') winsB += 1;
    }
    return {
      seriesKey,
      leagueId: top.leagueId,
      leagueName: info.name || top.leagueName,
      leagueTier: info.tier,
      tierLabel: TIER_LABEL[info.tier] || '',
      teamA: top.teamRadiant,
      teamB: top.teamDire,
      scoreA: winsA,
      scoreB: winsB,
      bestOf: top.seriesType === 2 ? 5 : top.seriesType === 1 ? 3 : 1,
      games: list.map((g) => ({
        matchId: g.matchId,
        startTime: g.startTime,
        duration: g.duration,
        // 胜者是 A 还是 B 按队伍算（系列赛里两边会换天辉 / 夜魇）
        winner: teamLetter(g, top)
      })),
      lastTime: top.startTime
    };
  });
}

export function buildEsportsOverview({ live, proMatches, leagues, nowSec = Math.floor(Date.now() / 1000) }) {
  const leagueMap = new Map((leagues || []).map((l) => [String(l.leagueid), { leagueid: l.leagueid, tier: l.tier, name: String(l.name || '').trim() }]));
  const leagueOf = (id, fallbackName) => {
    const l = leagueMap.get(String(id || 0));
    return { name: (l && l.name) || String(fallbackName || '').trim(), tier: (l && l.tier) || '' };
  };

  const finished = (proMatches || []).map(normalizeGame).filter(hasTeams).sort((a, b) => b.startTime - a.startTime);

  // 进行中的职业比赛：league_id > 0 且有队名（/live 里绝大多数是天梯路人局）；
  // 刚打完的对局会在列表里再挂一会儿（deactivate_time > 0 或很久没更新），这些不算进行中
  const liveGames = (live || [])
    .filter((g) => num(g.league_id) > 0 && (g.team_name_radiant || g.team_name_dire))
    .filter((g) => num(g.deactivate_time) === 0 && nowSec - num(g.last_update_time) < 600)
    .map((g) => {
      const info = leagueOf(g.league_id, '');
      const heroes = { radiant: [], dire: [] };
      for (const p of g.players || []) (p.team === 1 ? heroes.dire : heroes.radiant).push(num(p.hero_id));
      const game = {
        matchId: String(g.match_id || ''),
        leagueId: String(g.league_id),
        leagueName: info.name,
        leagueTier: info.tier,
        tierLabel: TIER_LABEL[info.tier] || '',
        teamRadiant: teamOf(g.team_id_radiant, g.team_name_radiant),
        teamDire: teamOf(g.team_id_dire, g.team_name_dire),
        // 系列赛大比分：同一系列里已经打完的各赢了几局
        scoreRadiant: 0,
        scoreDire: 0,
        // 这一局的击杀和游戏内时间
        killsRadiant: num(g.radiant_score),
        killsDire: num(g.dire_score),
        seriesId: num(g.series_id),
        bestOf: num(g.series_type) === 2 ? 5 : num(g.series_type) === 1 ? 3 : 0,
        gameClock: Math.max(0, num(g.game_time)),
        spectators: num(g.spectators),
        avgMmr: num(g.average_mmr),
        startedAt: num(g.activate_time),
        heroes,
        streamKeyword: streamKeyword({ leagueName: info.name, teamA: g.team_name_radiant, teamB: g.team_name_dire })
      };
      if (game.seriesId > 0) {
        for (const f of finished) {
          if (f.seriesId !== game.seriesId) continue;
          const winner = f.radiantWin ? f.teamRadiant : f.teamDire;
          if (winner.name === game.teamRadiant.name) game.scoreRadiant += 1;
          else if (winner.name === game.teamDire.name) game.scoreDire += 1;
        }
      }
      return game;
    })
    .sort((a, b) => b.spectators - a.spectators);

  const series = groupSeries(finished, leagueOf).sort((a, b) => b.lastTime - a.lastTime);

  // 近期赛事：按最近一场比赛的时间排
  const byLeague = new Map();
  for (const s of series) {
    const card = byLeague.get(s.leagueId) || {
      leagueId: s.leagueId,
      name: s.leagueName,
      tier: s.leagueTier,
      tierLabel: s.tierLabel,
      seriesCount: 0,
      matchCount: 0,
      lastTime: 0
    };
    card.seriesCount += 1;
    card.matchCount += s.games.length;
    card.lastTime = Math.max(card.lastTime, s.lastTime);
    byLeague.set(s.leagueId, card);
  }
  const leagueCards = [...byLeague.values()]
    .filter((c) => c.name)
    .sort((a, b) => b.lastTime - a.lastTime)
    .slice(0, 20)
    .map((c) => ({ ...c, ageSec: Math.max(0, nowSec - c.lastTime) }));

  return { generatedAt: nowSec, live: liveGames, leagues: leagueCards, series: series.slice(0, 60) };
}

/** 一个赛事的全部系列赛：/proMatches 里的最近几场 + 赛事自己的历史列表（去重后新→旧） */
export function buildLeagueDetail({ leagueId, proMatches, history, leagues, nowSec = Math.floor(Date.now() / 1000) }) {
  const leagueMap = new Map((leagues || []).map((l) => [String(l.leagueid), { leagueid: l.leagueid, tier: l.tier, name: String(l.name || '').trim() }]));
  const leagueOf = (id, fallbackName) => {
    const l = leagueMap.get(String(id || 0));
    return { name: (l && l.name) || String(fallbackName || '').trim(), tier: (l && l.tier) || '' };
  };
  const seen = new Set();
  const games = [];
  for (const raw of [...(proMatches || []), ...(history || [])]) {
    if (String(raw.leagueid ?? raw.league_id) !== String(leagueId)) continue;
    const g = normalizeGame(raw);
    if (!hasTeams(g) || seen.has(g.matchId)) continue;
    seen.add(g.matchId);
    games.push(g);
  }
  games.sort((a, b) => b.startTime - a.startTime);
  const series = groupSeries(games, leagueOf).sort((a, b) => b.lastTime - a.lastTime);
  const info = leagueOf(leagueId, '');
  return {
    league: {
      leagueId: String(leagueId),
      name: info.name,
      tier: info.tier,
      tierLabel: TIER_LABEL[info.tier] || '',
      matchCount: games.length,
      seriesCount: series.length,
      lastTime: series[0] ? series[0].lastTime : 0
    },
    series: series.slice(0, 200),
    generatedAt: nowSec
  };
}

export async function fetchEsportsOverview() {
  const [live, proMatches, leagues] = await Promise.all([
    odGet('/live', {}, 60_000, { persist: false, timeoutMs: 20_000 }).catch(() => []),
    odGet('/proMatches', {}, 300_000, { timeoutMs: 20_000 }).catch(() => []),
    odGet('/leagues', {}, 86_400_000, { timeoutMs: 30_000 }).catch(() => [])
  ]);
  return buildEsportsOverview({ live, proMatches, leagues });
}

export async function fetchLeagueDetail(leagueId) {
  const [proMatches, history, leagues] = await Promise.all([
    odGet('/proMatches', {}, 300_000, { timeoutMs: 20_000 }).catch(() => []),
    odGet(`/leagues/${leagueId}/matches`, {}, 600_000, { timeoutMs: 20_000 }).catch(() => []),
    odGet('/leagues', {}, 86_400_000, { timeoutMs: 30_000 }).catch(() => [])
  ]);
  return buildLeagueDetail({ leagueId, proMatches, history, leagues });
}
