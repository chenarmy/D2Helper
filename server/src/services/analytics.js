import { decodeRankTier, formatDuration, formatRelativeTime, getHeroMeta, mmrOfTier } from '../constants/dotaMeta.js';
import { getItemIdByName, getItemMeta } from '../constants/itemTable.js';

function clamp(v, min, max) {
  return Math.max(min, Math.min(max, v));
}

function round1(v) {
  return Math.round(v * 10) / 10;
}

export function isMatchWin(m) {
  const isRadiant = Number(m.player_slot) < 128;
  return isRadiant ? Boolean(m.radiant_win) : !Boolean(m.radiant_win);
}

export function formatMatchSummary(m) {
  const win = isMatchWin(m);
  const k = Number(m.kills) || 0;
  const d = Number(m.deaths) || 0;
  const a = Number(m.assists) || 0;
  const kdaNum = (k + a) / Math.max(d, 1);
  const hero = getHeroMeta(m.hero_id);
  const avgRank = decodeRankTier(m.average_rank);
  const partySize = Number(m.party_size) || 1;
  const party = partySize <= 1 ? '单排' : `${partySize}人开黑`;
  const mvp = win && kdaNum >= 6.5 && (k + a) >= 16;

  return {
    matchId: String(m.match_id),
    win,
    heroId: hero.heroId,
    heroName: hero.name,
    heroShort: hero.short,
    heroBg: hero.bg,
    heroIconUrl: hero.iconUrl,
    heroFallbackUrl: hero.fallbackIconUrl,
    kills: k,
    deaths: d,
    assists: a,
    kda: kdaNum.toFixed(1),
    kdaNum: round1(kdaNum),
    duration: formatDuration(m.duration),
    durationSec: Number(m.duration) || 0,
    startTime: Number(m.start_time) || 0,
    ago: formatRelativeTime(m.start_time),
    party,
    partySize,
    avgRankShort: avgRank.rankShort === '未定级' ? '-' : avgRank.rankShort,
    lobbyType: m.lobby_type,
    gameMode: m.game_mode,
    mvp
  };
}

/**
 * Compute 6-axis radar scores (0..100) from OpenDota `/players/{id}/totals`
 * Axes: [综合, 发育, KDA, 推进, 生存, 输出]
 */
export function computeRadarFromTotals(totals = [], winRatePct = 50) {
  const map = {};
  for (const row of totals) {
    if (row && row.field) {
      map[row.field] = row.n > 0 ? row.sum / row.n : 0;
    }
  }
  const avgGpm = map.gold_per_min || 420;
  const avgXpm = map.xp_per_min || 500;
  const avgKills = map.kills || 6;
  const avgDeaths = map.deaths || 7;
  const avgAssists = map.assists || 12;
  const avgHeroDmg = map.hero_damage || 16000;
  const avgTowerDmg = map.tower_damage || 1600;
  const avgDurMin = Math.max(15, (map.duration || 2100) / 60);

  const farm = clamp((avgGpm / 680) * 60 + (avgXpm / 760) * 40, 12, 99);
  const kdaVal = (avgKills + avgAssists) / Math.max(avgDeaths, 1);
  const kda = clamp((kdaVal / 5.5) * 92, 12, 99);
  const push = clamp((avgTowerDmg / 4200) * 95, 10, 99);
  const survival = clamp(100 - avgDeaths * 7.8, 12, 96);
  const dmgPerMin = avgHeroDmg / avgDurMin;
  const damage = clamp((dmgPerMin / 760) * 95, 12, 99);
  const wrBonus = clamp((winRatePct - 50) * 0.7, -12, 14);
  const overall = clamp((farm + kda + push + survival + damage) / 5 + wrBonus, 12, 99);

  return {
    labels: ['综合', '发育', 'KDA', '推进', '生存', '输出'],
    values: [round1(overall), round1(farm), round1(kda), round1(push), round1(survival), round1(damage)],
    metrics: {
      avgGpm: Math.round(avgGpm),
      avgXpm: Math.round(avgXpm),
      avgKda: round1(kdaVal),
      avgDeaths: round1(avgDeaths),
      avgHeroDmg: Math.round(avgHeroDmg),
      avgTowerDmg: Math.round(avgTowerDmg)
    }
  };
}

/**
 * Compute recent 20-match rating (1.0 - 5.0) and fun concise Chinese summary
 */
export function computeRecentEvaluation(matches = []) {
  if (!matches.length) {
    return { rating: 0, stars: 0, kda: '0.0', wins: 0, losses: 0, comment: '暂无近期公开对局' };
  }
  let wins = 0;
  let totalK = 0, totalD = 0, totalA = 0;
  let streak = 0;
  const firstWin = matches[0].win;
  for (let i = 0; i < matches.length; i++) {
    const m = matches[i];
    if (m.win) wins++;
    totalK += m.kills;
    totalD += m.deaths;
    totalA += m.assists;
    if (i === streak && m.win === firstWin) streak++;
  }
  const losses = matches.length - wins;
  const wr = wins / matches.length;
  const avgKda = (totalK + totalA) / Math.max(totalD, 1);
  const avgDeaths = totalD / matches.length;

  const rawScore = 1.6 + wr * 2.1 + Math.min(avgKda, 5.5) * 0.28 - Math.max(0, avgDeaths - 7.5) * 0.14;
  const rating = round1(clamp(rawScore, 1.0, 5.0));
  const stars = Math.round(rating);

  // 点评要和战绩对得上：先看连胜连败，再看胜率落在哪一档（不能 9 胜 11 负还写"稳步上分"）
  let comment;
  if (firstWin && streak >= 4) comment = `${streak} 连胜，手感火热`;
  else if (!firstWin && streak >= 4) comment = `遭遇 ${streak} 连败，建议歇一局再打`;
  else if (avgDeaths >= 9.5 && wr < 0.5) comment = '阵亡偏多，注意团战站位与视野';
  else if (wr >= 0.6) comment = avgKda >= 4.2 ? '胜率和输出都很亮眼，保持这个节奏' : '近期胜率亮眼，团队核心节奏点';
  else if (wr >= 0.55) comment = '近期胜率不错，继续保持';
  else if (wr >= 0.45) comment = '胜率接近五成，状态平稳';
  else if (wr > 0.35) comment = '近期胜率偏低，可以先打几场匹配找找手感';
  else comment = '近期局势偏逆风，多与队友沟通联动';

  return {
    rating,
    stars,
    kda: avgKda.toFixed(1),
    wins,
    losses,
    streak: { type: firstWin ? 'win' : 'loss', count: streak },
    comment
  };
}

// 注意 OpenDota 的推塔百分位叫 tower_damage（没有 _per_min 后缀），写成 tower_damage_per_min 会永远取不到
const BENCHMARK_KEYS = ['gold_per_min', 'xp_per_min', 'kills_per_min', 'assists_per_min', 'last_hits_per_min', 'hero_damage_per_min', 'tower_damage'];

/** OpenDota 的 benchmarks（同英雄玩家里该数据的百分位，0~1）→ { 指标: 百分位整数 } */
function pickBenchmarks(benchmarks) {
  const out = {};
  if (!benchmarks || typeof benchmarks !== 'object') return out;
  for (const key of BENCHMARK_KEYS) {
    const pct = Number(benchmarks[key]?.pct);
    if (Number.isFinite(pct)) out[key] = Math.round(pct * 100);
  }
  return out;
}

/** 对局是否刚结束不久（OpenDota 可能在几分钟后才补齐部分字段） */
export function isRecentMatch(raw) {
  const startSec = Number(raw?.start_time) || 0;
  const durationSec = Number(raw?.duration) || 0;
  return startSec + durationSec > Date.now() / 1000 - 15 * 60;
}

// ---- 单局评分 ----
// 对局战报里每名玩家这一局的表现分，满分 9.9（参考 MAX+ 的"评分"）。
// 以 OpenDota 的 benchmarks 为主：每一项是"同英雄玩家里该数据的百分位"，所以辅助不会因为经济低而吃亏；
// 再看 KDA（体现阵亡多少）和胜负。没有 benchmarks 的对局退回 KDA + 参战率。
// Android / iOS 各有一份同样的实现（DotaMeta.ratePerformance），公式改动时三处同步。
export const RATING_MAX = 9.9;
const RATING_WEIGHTS = {
  gold_per_min: 15,
  xp_per_min: 15,
  kills_per_min: 15,
  assists_per_min: 10,
  last_hits_per_min: 10,
  hero_damage_per_min: 20,
  tower_damage: 15
};

/** 评分的档位，决定界面上的颜色：red / orange / normal / green / gold */
export function ratingTier(rating) {
  if (rating >= 8.5) return 'gold';
  if (rating >= 7) return 'green';
  if (rating >= 5.5) return 'normal';
  if (rating >= 4) return 'orange';
  return 'red';
}

/**
 * 一名玩家在一局里的评分。p 是战报里的玩家对象（kills / deaths / assists / benchmarks / killParticipation）。
 * 返回 { rating, tier }；数据不足以评分时（没有对局数据）返回 null。
 */
export function ratePerformance(p, win) {
  const num = (v) => (Number.isFinite(Number(v)) ? Number(v) : 0);
  const kills = num(p?.kills);
  const deaths = num(p?.deaths);
  const assists = num(p?.assists);
  const kda = (kills + assists) / Math.max(deaths, 1);
  const kScore = clamp((kda / 8) * 100, 0, 100);
  let benchSum = 0;
  let benchW = 0;
  const bench = p?.benchmarks;
  if (bench && typeof bench === 'object') {
    for (const key of Object.keys(RATING_WEIGHTS)) {
      const pct = Number(bench[key]);
      if (!Number.isFinite(pct)) continue;
      benchSum += RATING_WEIGHTS[key] * clamp(pct, 0, 100);
      benchW += RATING_WEIGHTS[key];
    }
  }
  let base;
  if (benchW >= 40) {
    base = 0.75 * (benchSum / benchW) + 0.25 * kScore;
  } else if (kills + deaths + assists > 0) {
    base = 0.7 * kScore + 0.3 * clamp(num(p?.killParticipation), 0, 100);
  } else {
    return null;
  }
  const adjusted = clamp(base + (win ? 8 : -8), 0, 107.4);
  const rating = round1(clamp(2.6 + 0.068 * adjusted, 1, RATING_MAX));
  return { rating, tier: ratingTier(rating) };
}

/** 给还没有评分的缓存对局补上评分（评分只用到战报里已有的数据，不必重新向 OpenDota 拉取） */
export function withMatchRatings(payload) {
  const upgrade = (players, win) => (Array.isArray(players) ? players : []).map((p) => {
    if (!p || p.rating !== undefined) return p;
    const r = ratePerformance(p, win);
    return { ...p, rating: r ? r.rating : null, ratingTier: r ? r.tier : null };
  });
  return {
    ...payload,
    radiant: upgrade(payload.radiant, Boolean(payload.radiantWin)),
    dire: upgrade(payload.dire, !Boolean(payload.radiantWin))
  };
}

// ---- 段位 / 参考分走势 ----
// OpenDota 不提供真实天梯分，只有下面两种来源；每个点：{ time, rankTier, rankShort, estimatedMmr[, mmr] }
// tierNumber 可以带小数（对局平均段位）：rankTier 取整，estimatedMmr 按小数部分在星内取位置（见 mmrOfTier）

function makeRankPoint(tierNumber, timeSec) {
  if (!Number.isFinite(tierNumber) || tierNumber < 10 || tierNumber >= 100 || !timeSec) return null;
  const rankTier = Math.round(tierNumber);
  const rank = decodeRankTier(rankTier);
  return { time: timeSec, rankTier, rankShort: rank.rankShort, estimatedMmr: mmrOfTier(tierNumber) };
}

/** 来源 1：/players/{id}/ratings 的段位变化历史（只有部分玩家有）。老数据里带真实天梯分时一并保留 */
export function rankPointsFromRatings(history) {
  return (Array.isArray(history) ? history : [])
    .map((h) => {
      const timeSec = Math.round(new Date(h?.time || 0).getTime() / 1000);
      const point = makeRankPoint(Number(h?.rank_tier), timeSec);
      if (!point) return null;
      const real = Number(h.solo_competitive_rank) || Number(h.competitive_rank) || 0;
      return real > 0 ? { ...point, mmr: real } : point;
    })
    .filter(Boolean)
    .sort((a, b) => a.time - b.time);
}

/**
 * 来源 2：天梯对局列表里的 average_rank（对局平均段位）。匹配按分数排队，平均段位接近玩家当时的段位。
 * 同一天的多场取平均（保留小数：一天里打了多场时，平均值能反映出在这颗星里的位置），时间记当天最早的一场。
 * 注意：对局详情里玩家的 rank_tier 是"当前"段位而不是当时的快照，不能用来还原历史。
 */
export function rankPointsFromMatches(recent) {
  const byDay = new Map();
  for (const m of (Array.isArray(recent) ? recent : [])) {
    const tier = Number(m?.average_rank) || 0;
    const timeSec = Number(m?.start_time) || 0;
    if (tier < 10 || !timeSec) continue;
    const day = Math.floor(timeSec / 86400);
    const cur = byDay.get(day);
    byDay.set(day, cur ? { sum: cur.sum + tier, n: cur.n + 1, time: Math.min(cur.time, timeSec) } : { sum: tier, n: 1, time: timeSec });
  }
  return [...byDay.values()]
    .map((d) => makeRankPoint(d.sum / d.n, d.time))
    .filter(Boolean)
    .sort((a, b) => a.time - b.time);
}

/**
 * 段位变化历史只在升星 / 掉星时记一条。最近一次变化之后如果还在打天梯，补一个点（时间 = 最近一场天梯对局，段位不变），
 * 折线一直画到最近，而不是停在最后一次变化的那天。
 */
export function withUnchangedTail(points, recent) {
  if (!points.length) return points;
  let lastMatchTime = 0;
  for (const m of (Array.isArray(recent) ? recent : [])) {
    const t = Number(m?.start_time) || 0;
    if (t > lastMatchTime) lastMatchTime = t;
  }
  const last = points[points.length - 1];
  // 变化当天晚些时候还在打：不需要补点（图本来就算到了那天）
  if (!lastMatchTime || lastMatchTime < last.time + 86400) return points;
  return [...points, { ...last, time: lastMatchTime, unchanged: true }];
}

/**
 * 组合两种来源：至少 2 个点才画得出来。
 * 返回 { source, points[, changes] }：history 时 changes = 段位变化的次数（points 的最后一个可能是补的"段位未变"点）。
 */
export function buildRankTrend(history, recentMatches) {
  const fromRatings = rankPointsFromRatings(history);
  if (fromRatings.length >= 2) return { source: 'history', changes: fromRatings.length, points: withUnchangedTail(fromRatings, recentMatches) };
  const fromMatches = rankPointsFromMatches(recentMatches);
  if (fromMatches.length >= 2) return { source: 'matches', points: fromMatches };
  return { source: 'none', points: [] };
}

export function formatMatchDetail(raw, catalog = null) {
  const players = Array.isArray(raw.players) ? raw.players : [];
  const radiantWin = Boolean(raw.radiant_win);

  const rawMapped = players.map((p) => {
    const slot = Number(p.player_slot) || 0;
    const hero = getHeroMeta(p.hero_id);
    // 空格为 0；A 杖 / 魔晶不占装备格，用玩家身上的标记补上（108 = A杖，609 = 魔晶）
    const itemIds = [p.item_0, p.item_1, p.item_2, p.item_3, p.item_4, p.item_5].map(Number).filter((id) => id > 0).slice(0, 6);
    if (p.aghanims_scepter) itemIds.push(108);
    if (p.aghanims_shard) itemIds.push(609);
    const rawItems = itemIds.map((id) => getItemMeta(id, catalog)).filter(Boolean);
    const backpack = [p.backpack_0, p.backpack_1, p.backpack_2].map(Number).filter((id) => id > 0).map((id) => getItemMeta(id, catalog)).filter(Boolean);
    const neutralItem = Number(p.item_neutral) > 0 ? getItemMeta(Number(p.item_neutral), catalog) : null;

    const damageTaken = p.damage_taken && typeof p.damage_taken === 'object'
      ? Object.values(p.damage_taken).reduce((s, v) => s + (Number(v) || 0), 0)
      : null;

    const accountId = p.account_id ? String(p.account_id) : null;
    const rank = decodeRankTier(p.rank_tier, p.leaderboard_rank);
    return {
      slot,
      tfp: typeof p.teamfight_participation === 'number' ? p.teamfight_participation * 100 : null,
      detail: {
        // 在队伍里的位置（0~4 天辉 / 128~132 夜魇）：匿名玩家没有 accountId，列表可以用它作 key
        slot,
        accountId,
        isPublic: Boolean(accountId),
        name: p.personaname || (accountId ? `玩家 ${accountId}` : '匿名玩家'),
        rankTier: p.rank_tier ?? null,
        rankShort: p.rank_tier ? rank.rankShort : '',
        estimatedMmr: p.rank_tier ? rank.estimatedMmr : null,
        // 这名玩家所在开黑组的人数（1 = 单排）。注意 party_id = 0 是合法的组号，不能拿它判断是否开黑
        partySize: Math.max(1, Number(p.party_size) || 1),
        partyId: Number(p.party_id) || 0,
        heroId: hero.heroId,
        heroName: hero.name,
        heroShort: hero.short,
        heroBg: hero.bg,
        heroIconUrl: hero.iconUrl,
        heroFallbackUrl: hero.fallbackIconUrl,
        level: p.level || 1,
        kills: p.kills || 0,
        deaths: p.deaths || 0,
        assists: p.assists || 0,
        gpm: p.gold_per_min || 0,
        xpm: p.xp_per_min || 0,
        netWorth: p.net_worth ?? p.total_gold ?? 0,
        heroDamage: p.hero_damage || 0,
        damageTaken,
        towerDamage: p.tower_damage || 0,
        heroHealing: p.hero_healing || 0,
        lastHits: p.last_hits || 0,
        denies: p.denies || 0,
        obsPlaced: p.obs_placed || 0,
        senPlaced: p.sen_placed || 0,
        killParticipation: 0,
        dmgSharePct: 0,
        badges: [],
        itemIds,
        items: rawItems,
        neutralItem,
        backpack,
        benchmarks: pickBenchmarks(p.benchmarks)
      }
    };
  });

  const radRaw = rawMapped.filter(x => x.slot < 128);
  const direRaw = rawMapped.filter(x => x.slot >= 128);
  const radiantScore = raw.radiant_score ?? radRaw.reduce((s, x) => s + x.detail.kills, 0);
  const direScore = raw.dire_score ?? direRaw.reduce((s, x) => s + x.detail.kills, 0);
  const radTotalDmg = Math.max(1, radRaw.reduce((s, x) => s + x.detail.heroDamage, 0));
  const direTotalDmg = Math.max(1, direRaw.reduce((s, x) => s + x.detail.heroDamage, 0));

  for (const item of rawMapped) {
    const teamScore = Math.max(1, item.slot < 128 ? radiantScore : direScore);
    const teamDmg = item.slot < 128 ? radTotalDmg : direTotalDmg;
    item.detail.killParticipation = round1(item.tfp ?? Math.min(100, ((item.detail.kills + item.detail.assists) * 100) / teamScore));
    item.detail.dmgSharePct = round1((item.detail.heroDamage * 100) / teamDmg);
  }

  const maxHD = Math.max(0, ...rawMapped.map(x => x.detail.heroDamage));
  const maxDT = Math.max(0, ...rawMapped.map(x => x.detail.damageTaken || 0));
  const maxTD = Math.max(0, ...rawMapped.map(x => x.detail.towerDamage));

  const perfScore = (p) => {
    const kda = (p.kills + p.assists) / Math.max(p.deaths, 1);
    return kda * 12 + p.heroDamage / 2500 + p.towerDamage / 1200 + p.killParticipation * 0.25 + p.gpm / 80;
  };
  const winItems = rawMapped.filter(x => (x.slot < 128) === radiantWin);
  const loseItems = rawMapped.filter(x => (x.slot < 128) !== radiantWin);
  const mvpSlot = winItems.sort((a, b) => perfScore(b.detail) - perfScore(a.detail))[0]?.slot;
  const soulSlot = loseItems.sort((a, b) => perfScore(b.detail) - perfScore(a.detail))[0]?.slot;

  for (const item of rawMapped) {
    const b = [];
    if (item.slot === mvpSlot) b.push('MVP');
    if (item.slot === soulSlot) b.push('魂');
    if (maxHD > 0 && item.detail.heroDamage === maxHD) b.push('输出王');
    if (maxDT > 0 && item.detail.damageTaken === maxDT) b.push('承伤王');
    if (maxTD > 1500 && item.detail.towerDamage === maxTD) b.push('推塔王');
    item.detail.badges = b.slice(0, 2);

    // 这一局的评分（见 ratePerformance）：所在队伍赢了还是输了
    const rated = ratePerformance(item.detail, (item.slot < 128) === radiantWin);
    item.detail.rating = rated ? rated.rating : null;
    item.detail.ratingTier = rated ? rated.tier : null;
  }

  const radiant = radRaw.map(x => x.detail);
  const dire = direRaw.map(x => x.detail);
  const lobbyLabel = raw.lobby_type === 7 ? '天梯匹配' : (raw.game_mode === 23 ? '加速模式' : '普通对局');

  // BP：OpenDota 的 picks_bans 按顺序给出选人和禁用（team 0 = 天辉，1 = 夜魇）
  const draft = (Array.isArray(raw.picks_bans) ? raw.picks_bans : []).map((entry, index) => {
    const hero = getHeroMeta(entry.hero_id);
    return {
      isPick: Boolean(entry.is_pick),
      team: Number(entry.team) === 1 ? 'dire' : 'radiant',
      order: Number(entry.order) || index,
      heroId: hero.heroId,
      heroName: hero.name,
      heroShort: hero.short,
      heroBg: hero.bg,
      heroIconUrl: hero.iconUrl,
      heroFallbackUrl: hero.fallbackIconUrl
    };
  });

  return {
    // 数据格式版本：缓存里比它旧的对局缺少后面加入的字段，会在后台重新拉取一次
    schema: 3,
    matchId: String(raw.match_id),
    radiantWin,
    radiantScore,
    direScore,
    duration: formatDuration(raw.duration),
    durationSec: Number(raw.duration) || 0,
    ago: formatRelativeTime(raw.start_time),
    startTime: Number(raw.start_time) || 0,
    mode: lobbyLabel,
    radiantNetWorth: radiant.reduce((s, p) => s + p.netWorth, 0),
    direNetWorth: dire.reduce((s, p) => s + p.netWorth, 0),
    radiantHeroDamage: radiant.reduce((s, p) => s + p.heroDamage, 0),
    direHeroDamage: dire.reduce((s, p) => s + p.heroDamage, 0),
    radiantTowerDamage: radiant.reduce((s, p) => s + p.towerDamage, 0),
    direTowerDamage: dire.reduce((s, p) => s + p.towerDamage, 0),
    radiant,
    dire,
    draft
  };
}

/**
 * 旧版本缓存里的出装是字符串数组（内置表没有的装备写作 "#编号"）。
 * 转成带图标的新格式："#编号" 以及 A杖 / 魔晶按编号重新解析，其余已知名称保留为纯文字。
 */
export function upgradeLegacyItems(payload, catalog = null) {
  const named = { 'A杖': 108, '魔晶': 609 };
  const upgrade = (players) => (Array.isArray(players) ? players : []).map((p) => {
    if (!p || Array.isArray(p.itemIds)) return p;
    const items = (Array.isArray(p.items) ? p.items : []).map((it) => {
      if (it && typeof it === 'object') return it;
      const text = String(it ?? '');
      const hashed = /^#(\d+)$/.exec(text);
      const id = hashed ? Number(hashed[1]) : (named[text] || getItemIdByName(text));
      return id ? getItemMeta(id, catalog) : { id: 0, name: text, iconUrl: '' };
    });
    return { ...p, itemIds: items.map((it) => it.id), items };
  });
  return { ...payload, radiant: upgrade(payload.radiant), dire: upgrade(payload.dire) };
}
