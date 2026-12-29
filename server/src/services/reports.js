// 每周战报 + 迷乱奇境（活动模式）统计：都从 OpenDota 的对局列表算出来，三端用同一套规则
import { odGet } from './opendota.js';
import { getHeroMeta, decodeRankTier } from '../constants/dotaMeta.js';

// 周一 00:00（北京时间）为一周的开始。四个端都没有时区库，统一按 UTC+8 算
export const WEEK_TZ_OFFSET = 8 * 3600;
// 不计入战报的模式：教学 / 活动 / 技能征召 / 1v1 / 教练 etc.（game_mode 编号见 OpenDota constants/game_mode）
export const EXCLUDED_MODES = new Set([6, 7, 9, 10, 11, 15, 18, 19, 20, 21, 25]);
// 最近一次活动（迷乱奇境）：OpenDota 把活动局记成 game_mode 19，只算这个开始时间之后的
export const EVENT = { mode: 19, name: '迷乱奇境', nameEn: 'THE MIDWAY OF MADNESS', start: 1795507200 };

const num = (v) => Number(v) || 0;
const r1 = (n) => Math.round(n * 10) / 10;
const r2 = (n) => Math.round(n * 100) / 100;
const pad = (n) => (n < 10 ? `0${n}` : String(n));

/** 一场比赛所属的周：{ key, start, end, label, monthLabel }（时间为 UTC 秒；start 是周一 00:00 北京时间） */
export function weekOf(startTime) {
  const local = Math.floor(num(startTime)) + WEEK_TZ_OFFSET;
  const day = Math.floor(local / 86400);
  const dow = (day + 3) % 7; // 0 = 周一（1970-01-01 是周四）
  const start = (day - dow) * 86400 - WEEK_TZ_OFFSET;
  const end = start + 7 * 86400 - 1;
  // 标签按北京时间写，不然周一 00:00 ~ 08:00 的比赛会显示成周日
  const d = new Date((start + WEEK_TZ_OFFSET) * 1000);
  const e = new Date((end + WEEK_TZ_OFFSET) * 1000);
  // ISO 周号：按这一周的周四所在年份；第 1 周是包含 1 月 4 日的那一周
  const thursday = new Date(Date.UTC(d.getUTCFullYear(), d.getUTCMonth(), d.getUTCDate() + 3));
  const year = thursday.getUTCFullYear();
  const jan1 = new Date(Date.UTC(year, 0, 1));
  const jan1IsoDow = ((jan1.getUTCDay() + 6) % 7) + 1; // 周一 = 1 … 周日 = 7
  const week1Thursday = Date.UTC(year, 0, 1) + (jan1IsoDow <= 4 ? 4 - jan1IsoDow : 11 - jan1IsoDow) * 86400000;
  const weekNo = Math.round((thursday.getTime() - week1Thursday) / (7 * 86400000)) + 1;
  return {
    key: `${year}-W${pad(weekNo)}`,
    start, end,
    label: `${d.getUTCMonth() + 1}.${d.getUTCDate()} – ${e.getUTCMonth() + 1}.${e.getUTCDate()}`,
    monthLabel: `${year}年${thursday.getUTCMonth() + 1}月`
  };
}

// 英雄字段和其它接口一致（heroIconUrl / heroFallbackUrl）
const heroCard = (heroId) => {
  const m = getHeroMeta(heroId);
  return { heroId: m.heroId, name: m.name, short: m.short, bg: m.bg, heroIconUrl: m.iconUrl, heroFallbackUrl: m.fallbackIconUrl };
};

const won = (m) => (num(m.player_slot) < 128) === Boolean(m.radiant_win);
const isRanked = (m) => [5, 6, 7].includes(num(m.lobby_type));
const isTurbo = (m) => num(m.game_mode) === 23;

function heroAgg(matches) {
  const map = new Map();
  for (const m of matches) {
    const id = num(m.hero_id);
    if (!id) continue;
    const e = map.get(id) || { heroId: id, games: 0, wins: 0 };
    e.games += 1;
    if (won(m)) e.wins += 1;
    map.set(id, e);
  }
  return [...map.values()].map((e) => ({ ...heroCard(e.heroId), games: e.games, wins: e.wins, winRate: r1((e.wins / e.games) * 100) }));
}

function streaks(matchesAsc) {
  let best = 0;
  let worst = 0;
  let cur = 0;
  for (const m of matchesAsc) {
    cur = won(m) ? Math.max(1, cur + 1) : Math.min(-1, cur - 1);
    best = Math.max(best, cur);
    worst = Math.min(worst, cur);
  }
  return { bestWinStreak: best, worstLoseStreak: -worst };
}

/** 段位变化历史里，某个时间点（UTC 秒）之前的最新段位；没有返回 null */
function rankAt(ratings, timeSec) {
  let hit = null;
  for (const r of Array.isArray(ratings) ? ratings : []) {
    const t = Math.floor(new Date(r.time).getTime() / 1000);
    if (t <= timeSec && (!hit || t > hit.t)) hit = { t, tier: num(r.rank_tier) };
  }
  return hit ? { rankTier: hit.tier, rankShort: decodeRankTier(hit.tier).rankShort } : null;
}

/** 把一周的对局（任意顺序）整理成战报 */
export function summarizeWeek(week, matches, ratings = []) {
  const asc = [...matches].sort((a, b) => num(a.start_time) - num(b.start_time));
  const games = asc.length;
  const wins = asc.filter(won).length;
  const heroes = heroAgg(asc).sort((a, b) => b.games - a.games || b.wins - a.wins);
  const durationTotal = asc.reduce((n, m) => n + num(m.duration), 0);
  const kills = asc.reduce((n, m) => n + num(m.kills), 0);
  const deaths = asc.reduce((n, m) => n + num(m.deaths), 0);
  const assists = asc.reduce((n, m) => n + num(m.assists), 0);
  const st = streaks(asc);
  const withWins = heroes.filter((h) => h.wins > 0);
  const bestHero = withWins.slice().sort((a, b) => b.wins - a.wins || a.games - b.games)[0] || null;
  const rankStart = rankAt(ratings, week.start);
  const rankEnd = rankAt(ratings, week.end);
  const longest = asc.reduce((best, m) => (!best || num(m.duration) > num(best.duration) ? m : best), null);
  return {
    ...week,
    games, wins, losses: games - wins,
    winRate: games ? r1((wins / games) * 100) : 0,
    rankedGames: asc.filter(isRanked).length,
    turboGames: asc.filter(isTurbo).length,
    durationTotal,
    avgDuration: games ? Math.round(durationTotal / games) : 0,
    kills, deaths, assists,
    kda: r2((kills + assists) / Math.max(1, deaths)),
    bestWinStreak: st.bestWinStreak,
    worstLoseStreak: st.worstLoseStreak,
    topHeroes: heroes.slice(0, 3),
    bestHero,
    mostPlayedHero: heroes[0] || null,
    rankStart,
    rankEnd,
    rankDelta: rankStart && rankEnd ? rankEnd.rankTier - rankStart.rankTier : null,
    longestGame: longest ? { matchId: String(longest.match_id), duration: num(longest.duration), win: won(longest), hero: heroCard(num(longest.hero_id)) } : null
  };
}

/**
 * 每周战报：最近 maxWeeks 个有对局的周（新 → 旧）。拉最近 500 场，按周一（北京时间）分桶
 */
export async function buildWeeklyReport(accountId, { maxWeeks = 8 } = {}) {
  const [matches, ratings] = await Promise.all([
    odGet(`/players/${accountId}/matches`, { limit: 500 }, 240_000),
    odGet(`/players/${accountId}/ratings`, {}, 3600 * 1000).catch(() => [])
  ]);
  const now = Math.floor(Date.now() / 1000);
  const buckets = new Map();
  for (const m of Array.isArray(matches) ? matches : []) {
    if (EXCLUDED_MODES.has(num(m.game_mode))) continue;
    const w = weekOf(num(m.start_time));
    const b = buckets.get(w.key) || { week: w, matches: [] };
    b.matches.push(m);
    buckets.set(w.key, b);
  }
  const weeks = [...buckets.values()]
    .sort((a, b) => b.week.start - a.week.start)
    .slice(0, maxWeeks)
    .map((b) => ({ ...summarizeWeek(b.week, b.matches, ratings), current: b.week.end >= now }));
  const total = weeks.reduce((n, w) => ({ games: n.games + w.games, wins: n.wins + w.wins }), { games: 0, wins: 0 });
  return {
    accountId: String(accountId),
    weeks,
    total: { ...total, winRate: total.games ? r1((total.wins / total.games) * 100) : 0 },
    timezone: 'UTC+8（周一为一周的开始）'
  };
}

/** 迷乱奇境：活动模式（game_mode 19）的场次 / 通关 / 连胜 / 常用英雄 / 最近比赛 */
export async function buildEventReport(accountId) {
  const rows = await odGet(`/players/${accountId}/matches`, { game_mode: EVENT.mode, limit: 100, significant: 0 }, 240_000).catch(() => []);
  const matches = (Array.isArray(rows) ? rows : []).filter((m) => num(m.start_time) >= EVENT.start);
  const summary = summarizeWeek({ key: EVENT.name, label: '', monthLabel: '' }, matches, []);
  return {
    name: EVENT.name,
    nameEn: EVENT.nameEn,
    since: EVENT.start,
    games: summary.games,
    wins: summary.wins,
    losses: summary.losses,
    winRate: summary.winRate,
    avgDuration: summary.avgDuration,
    durationTotal: summary.durationTotal,
    bestWinStreak: summary.bestWinStreak,
    worstLoseStreak: summary.worstLoseStreak,
    heroes: summary.topHeroes.length ? [...summary.topHeroes] : [],
    recent: [...matches].sort((a, b) => num(b.start_time) - num(a.start_time)).slice(0, 10).map((m) => ({
      matchId: String(m.match_id), win: won(m), duration: num(m.duration), startTime: num(m.start_time), hero: heroCard(num(m.hero_id))
    }))
  };
}
