// 版本英雄榜：OpenDota heroStats 的分段位胜率 / 选择率 + 位置（OpenDota laneRoles 统计）+ 分级（T0~T3）
import { odGet, odPeek } from './opendota.js';
import { apiCache } from './cache.js';
import { setApiCache, getApiCache } from '../db.js';
import { HERO_CN_MAP, HERO_SLUG_MAP, getHeroIconUrls } from '../constants/dotaMeta.js';
import { OD_ROLE_LABELS, POSITION_LABELS, BRACKET_LABELS } from './textUtil.js';
import { getHeroListZh } from './webCache.js';

const POS_KEY = 'board:positions';
const POS_TTL = 12 * 3600 * 1000;
let positionJob = null;

const laneRolePath = (heroId) => '/scenarios/laneRoles';
const laneRoleQuery = (heroId) => ({ hero_id: heroId });

/**
 * 位置（1 优势路 / 2 中路 / 3 劣势路 / 4 半辅助 / 5 纯辅助）：OpenDota 的 laneRoles 统计里这个英雄走得最多的那条路，
 * 辅助英雄再按英雄定位区分半辅助 / 纯辅助（走优势路的是纯辅助，走劣势路 / 游走的是半辅助）。
 * 128 个英雄各要一次请求，所以第一次在后台慢慢算（每 1.1 秒一个），算好之前先用定位猜一个。
 */
export async function getPositionMap(heroRows) {
  const cached = apiCache.get(POS_KEY);
  if (cached) return cached;
  const stored = getApiCache(POS_KEY);
  if (stored && stored.value && typeof stored.value === 'object') {
    apiCache.set(POS_KEY, stored.value, POS_TTL);
    return stored.value;
  }
  const supportOf = (h) => (Array.isArray(h.roles) ? h.roles : []).includes('Support') && !(Array.isArray(h.roles) ? h.roles : []).includes('Carry');
  const fallback = {};
  for (const h of heroRows) fallback[Number(h.id)] = supportOf(h) ? 5 : 1;
  if (!positionJob) {
    positionJob = (async () => {
      const map = {};
      for (const h of heroRows) {
        const id = Number(h.id);
        if (!HERO_SLUG_MAP[id]) continue;
        let rows = odPeek(laneRolePath(id), laneRoleQuery(id));
        if (!rows) {
          rows = await odGet(laneRolePath(id), laneRoleQuery(id), POS_TTL).catch((err) => (err && err.statusCode === 429 ? 'rate' : null));
          if (rows === 'rate') { await new Promise((r) => setTimeout(r, 60_000)); continue; }
          if (!rows) continue;
          // 慢慢来（约 24 次 / 分钟）：别把 OpenDota 每分钟 60 次的额度占满，留给页面上的请求
          await new Promise((r) => setTimeout(r, 2500));
        }
        const games = {};
        for (const r of Array.isArray(rows) ? rows : []) games[r.lane_role] = (games[r.lane_role] || 0) + (Number(r.games) || 0);
        const main = Number(Object.keys(games).sort((a, b) => games[b] - games[a])[0] || 0);
        if (supportOf(h)) map[id] = main === 1 ? 5 : 4;
        else map[id] = main === 2 ? 2 : main === 3 ? 3 : 1;
      }
      if (Object.keys(map).length > 60) {
        apiCache.set(POS_KEY, map, POS_TTL);
        try { setApiCache(POS_KEY, map); } catch (e) {}
      }
      positionJob = null;
      return map;
    })().catch(() => { positionJob = null; return null; });
  }
  return fallback;
}

const num = (v) => Number(v) || 0;

/** 某个段位（all = 1~8 加总）的场次 / 胜场 / 胜率 */
export function bracketStats(row, bracket) {
  let picks = 0;
  let wins = 0;
  if (String(bracket) === 'all' || !bracket) {
    for (let b = 1; b <= 8; b++) { picks += num(row[`${b}_pick`]); wins += num(row[`${b}_win`]); }
  } else {
    picks = num(row[`${bracket}_pick`]);
    wins = num(row[`${bracket}_win`]);
  }
  return { picks, wins, winRate: picks ? Math.round((wins / picks) * 1000) / 10 : 0 };
}

/**
 * 最近 3 个完整天 vs 前 3 天的变化。OpenDota 的 pub_win_trend / pub_pick_trend 是最近 7 天每天的胜场 / 场次
 * （最后一个是没过完的当天，不算）：胜率变化 = 两段胜率之差（百分点），选择率变化 = 该英雄占全部英雄场次的比例的相对变化（%）
 */
export function computeTrends(rows) {
  const days = 6;
  const totalPicks = Array.from({ length: days }, () => 0);
  for (const r of rows) {
    const t = Array.isArray(r.pub_pick_trend) ? r.pub_pick_trend : [];
    for (let i = 0; i < days; i++) totalPicks[i] += num(t[i]);
  }
  const out = new Map();
  for (const r of rows) {
    const picks = Array.isArray(r.pub_pick_trend) ? r.pub_pick_trend.map(num) : [];
    const wins = Array.isArray(r.pub_win_trend) ? r.pub_win_trend.map(num) : [];
    if (picks.length < days || wins.length < days) { out.set(Number(r.id), { winTrend: null, pickTrend: null }); continue; }
    let rp = 0, pp = 0, rw = 0, pw = 0, rt = 0, pt = 0;
    for (let i = 0; i < 3; i++) { pp += picks[i]; pw += wins[i]; pt += totalPicks[i]; }
    for (let i = 3; i < 6; i++) { rp += picks[i]; rw += wins[i]; rt += totalPicks[i]; }
    const winTrend = rp && pp ? Math.round(((rw / rp) - (pw / pp)) * 1000) / 10 : null;
    const pickTrend = rp && pp && rt && pt ? Math.round(((rp / rt) / (pp / pt) - 1) * 1000) / 10 : null;
    out.set(Number(r.id), { winTrend, pickTrend });
  }
  return out;
}

/** 按胜率分级：前 10% T0，再 25% T1，再 35% T2，其余 T3；场次太少的英雄不分级 */
export function assignTiers(rows) {
  const ranked = rows.filter((r) => r.picks >= r.minPicks).sort((a, b) => b.winRate - a.winRate || b.picks - a.picks);
  const n = ranked.length;
  const t0 = Math.ceil(n * 0.1);
  const t1 = Math.ceil(n * 0.25);
  const t2 = Math.floor(n * 0.35);
  ranked.forEach((r, i) => { r.tier = i < t0 ? 'T0' : i < t0 + t1 ? 'T1' : i < t0 + t1 + t2 ? 'T2' : 'T3'; });
  rows.forEach((r) => { if (r.tier === undefined || r.tier === null) r.tier = ''; });
  return rows;
}


/**
 * 英雄榜。bracket：all / 1~8；position：0 不限 / 1~5；sort：win（胜率，默认）| pick（选择率）
 */
export async function buildHeroBoard({ bracket = 'all', position = 0, sort = 'win' } = {}) {
  const raw = await odGet('/heroStats', {}, 4 * 3600 * 1000);
  const rows = Array.isArray(raw) ? raw : [];
  const [positions, zhList] = await Promise.all([getPositionMap(rows), getHeroListZh().catch(() => [])]);
  const zhNames = new Map(zhList.map((h) => [Number(h.id), h.name_loc]));
  const minPicks = Number(bracket) >= 5 ? 30 : 200;
  const trends = computeTrends(rows);
  const list = rows.map((h) => {
    const id = Number(h.id);
    const meta = getHeroIconUrls(id);
    const roles = Array.isArray(h.roles) ? h.roles : [];
    const pos = positions[id] || 1;
    const s = bracketStats(h, bracket);
    return {
      heroId: id,
      name: (HERO_CN_MAP[id] && HERO_CN_MAP[id].name) || zhNames.get(id) || h.localized_name,
      nameEn: h.localized_name,
      bg: (HERO_CN_MAP[id] && HERO_CN_MAP[id].bg) || '#4E5969',
      heroIconUrl: meta.iconUrl,
      heroFallbackUrl: meta.fallbackIconUrl,
      position: pos,
      positionLabel: POSITION_LABELS[pos],
      roleLabel: pos >= 4 ? '辅助' : '核心',
      roles: roles.map((r) => OD_ROLE_LABELS[r]).filter(Boolean),
      picks: s.picks, wins: s.wins, winRate: s.winRate,
      winTrend: String(bracket) === 'all' ? trends.get(id).winTrend : null,
      pickTrend: String(bracket) === 'all' ? trends.get(id).pickTrend : null,
      minPicks
    };
  });
  const totalPicks = list.reduce((n, r) => n + r.picks, 0);
  for (const r of list) { r.pickRate = totalPicks ? Math.round((r.picks / totalPicks) * 1000) / 10 : 0; r.tier = ''; }
  assignTiers(list);
  const filtered = list
    .filter((r) => !position || r.position === Number(position))
    .sort((a, b) => (sort === 'pick' ? b.pickRate - a.pickRate : b.winRate - a.winRate));
  return { bracket: String(bracket), bracketLabel: BRACKET_LABELS[bracket] || String(bracket), position: Number(position) || 0, sort, list: filtered };
}
