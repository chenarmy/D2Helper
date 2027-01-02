import path from 'node:path';
import { fileURLToPath } from 'node:url';
import Fastify from 'fastify';
import cors from '@fastify/cors';
import fastifyStatic from '@fastify/static';

import {
  decodeRankTier,
  estimateMmr,
  formatRelativeTime,
  getHeroMeta,
  HERO_CN_MAP,
  MODE_QUERY_MAP,
  normalizeAccountId,
  RANK_TABLE
} from './constants/dotaMeta.js';
import {
  cacheTrace,
  clearPlayerCache,
  fetchHeroStats,
  fetchItemConstants,
  fetchMatchDetail,
  fetchPlayerHeroes,
  fetchPlayerMatches,
  fetchPlayerPeers,
  fetchPlayerProfile,
  fetchPlayerRatings,
  fetchPlayerTotals,
  fetchPlayerWL,
  odPost,
  searchOpenDotaPlayers
} from './services/opendota.js';
import {
  buildRankTrend,
  computeRadarFromTotals,
  computeRecentEvaluation,
  formatMatchDetail,
  formatMatchSummary,
  isRecentMatch,
  upgradeLegacyItems,
  withMatchRatings
} from './services/analytics.js';
import { parseItemCatalog } from './constants/itemTable.js';
import { buildHeroInfo, buildHeroCounters, buildHeroBuilds, buildHeroChanges } from './services/heroInfo.js';
import { buildHeroBoard } from './services/heroBoard.js';
import { listItems, itemDetail } from './services/itemInfo.js';
import { buildWeeklyReport, buildEventReport } from './services/reports.js';
import { getInventory, looksLikeSteamKey } from './services/steam.js';
import {
  clearImageCache,
  getCachedImage,
  getImageCacheStats,
  isAllowedImageUrl,
  prefetchStaticImages
} from './services/imageCache.js';
import { getProScene } from './services/proScene.js';
import { fetchEsportsOverview, fetchLeagueDetail } from './services/esports.js';
import {
  deleteBoundAccount,
  deleteRelation,
  getBoundAccount,
  getCachedMatch,
  getRelation,
  listBoundAccounts,
  listRelations,
  listViewHistory,
  pruneApiCache,
  recordViewHistory,
  saveCachedMatch,
  getSteamApiKey,
  setSteamApiKey,
  updateBoundAccount,
  upsertBoundAccount,
  upsertRelation
} from './db.js';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const WEB_DIR = path.resolve(__dirname, '../../web');

const app = Fastify({ logger: { level: 'warn' } });

// Allow empty JSON bodies on DELETE / POST requests gracefully
app.addContentTypeParser('application/json', { parseAs: 'string' }, (req, body, done) => {
  if (!body || !body.trim()) return done(null, {});
  try {
    done(null, JSON.parse(body));
  } catch (err) {
    err.statusCode = 400;
    done(err, undefined);
  }
});

await app.register(cors, { origin: true, exposedHeaders: ['x-cache'] });
await app.register(fastifyStatic, {
  root: WEB_DIR,
  prefix: '/',
  decorateReply: false
});

function getUserId(req) {
  const header = req.headers['x-user-id'];
  if (typeof header === 'string' && header.trim()) {
    return header.trim().slice(0, 64);
  }
  return 'local_default_user';
}

// Helper: safe parallel fetch returning fallback on error
async function safe(promise, fallback) {
  try {
    return await promise;
  } catch {
    return fallback;
  }
}

// 路由内部用到过期磁盘缓存时，响应头带 x-cache: stale（见 opendota.js 的 cacheTrace）
function cacheAware(handler) {
  return async (req, reply) => {
    const trace = { stale: false };
    const data = await cacheTrace.run(trace, () => handler(req, reply));
    if (trace.stale) reply.header('x-cache', 'stale');
    return data;
  };
}

// 启动时顺手裁剪一次磁盘缓存，避免长期运行后无限增长
pruneApiCache();

// ---- Health ----
app.get('/api/health', async () => ({
  ok: true,
  service: 'D2Pulse API',
  timestamp: Date.now()
}));

// ---- WeChat Mini Program Login ----
app.post('/api/auth/wx-login', async (req) => {
  const code = req.body?.code || '';
  const appId = process.env.WX_APPID;
  const secret = process.env.WX_SECRET;

  if (appId && secret && code) {
    const url = `https://api.weixin.qq.com/sns/jscode2session?appid=${encodeURIComponent(appId)}&secret=${encodeURIComponent(secret)}&js_code=${encodeURIComponent(code)}&grant_type=authorization_code`;
    const res = await fetch(url, { signal: AbortSignal.timeout(10_000) });
    const data = await res.json();
    if (data.openid) {
      return { userId: `wx_${data.openid}`, isWechat: true };
    }
  }
  // Dev fallback when running locally without WX_SECRET
  return { userId: 'local_default_user', isWechat: false };
});

// ---- Bound Accounts (Multi-Account Support) ----
app.get('/api/accounts', cacheAware(async (req) => {
  const userId = getUserId(req);
  const accounts = listBoundAccounts(userId);

  const enriched = await Promise.all(
    accounts.map(async (acc) => {
      const [profile, recentMatches] = await Promise.all([
        safe(fetchPlayerProfile(acc.accountId), null),
        // 和玩家页"天梯"页签是同一个请求（最近 20 场天梯）：共用服务端缓存，估算样本也才完全一样
        safe(fetchPlayerMatches(acc.accountId, { ...MODE_QUERY_MAP.ranked.params, limit: 20 }), [])
      ]);

      const rank = decodeRankTier(profile?.rank_tier, profile?.leaderboard_rank);
      // 天梯分自动估算：段位参考区间为准绳，结合最近天梯胜负（±25/场）与对局平均段位估算（见 estimateMmr）
      const mmr = estimateMmr(profile?.rank_tier, profile?.leaderboard_rank, Array.isArray(recentMatches) ? recentMatches : []);
      const formattedRecent = Array.isArray(recentMatches)
        ? recentMatches.slice(0, 10).map(formatMatchSummary)
        : [];
      const recentWin = formattedRecent.filter((m) => m.win).length;
      const recentLose = formattedRecent.length - recentWin;
      // manualMmr 是旧版本"手动记录天梯分"留下的字段（数据保留，方便旧备份来回导入），不再下发给页面
      const { manualMmr: _manual, mmrUpdatedAt: _mmrAt, ...accInfo } = acc;

      return {
        ...accInfo,
        personaName: profile?.profile?.personaname || `玩家 ${acc.accountId}`,
        avatarUrl: profile?.profile?.avatarfull || profile?.profile?.avatarmedium || '',
        rankName: rank.rankName,
        rankShort: rank.rankShort,
        rankTag: rank.tag,
        // 段位图片：tier 1~8（0 = 未定级）+ 星数 + 冠绝的名次
        rankTier: profile?.rank_tier || null,
        leaderboardRank: profile?.leaderboard_rank || null,
        displayMmr: mmr.mmr,
        mmrSource: mmr.source,
        mmrSample: mmr.sample,
        mmrRefRange: mmr.refRange,
        recentMmrDelta: mmr.recentDelta,
        // 最近 10 场天梯对局（英雄、胜负、KDA）：首页胜率与胜负均按这 10 场统计
        recentMatches: formattedRecent,
        weekWin: recentWin,
        weekLose: recentLose,
        recentOutcomes: formattedRecent.map(m => m.win)
      };
    })
  );

  return { accounts: enriched };
}));

app.post('/api/accounts', async (req, reply) => {
  const userId = getUserId(req);
  const accountId = normalizeAccountId(req.body?.accountId);
  if (!accountId) {
    return reply.code(400).send({ error: '请输入有效的 32位 Dota 2 ID 或 17位 SteamID' });
  }
  const alias = String(req.body?.alias || '绑定账号').trim().slice(0, 20) || '绑定账号';
  const isPrimary = Boolean(req.body?.isPrimary);
  const manualMmr = req.body?.manualMmr ? Number(req.body.manualMmr) : null;

  const profile = await safe(fetchPlayerProfile(accountId), null);
  const accounts = upsertBoundAccount(userId, { accountId, alias, isPrimary, manualMmr });
  return {
    accountId,
    personaName: profile?.profile?.personaname || `玩家 ${accountId}`,
    accounts
  };
});

app.patch('/api/accounts/:accountId', async (req, reply) => {
  const userId = getUserId(req);
  const accountId = normalizeAccountId(req.params.accountId);
  if (!accountId) return reply.code(400).send({ error: '无效的账号 ID' });
  const updated = updateBoundAccount(userId, accountId, {
    alias: req.body?.alias,
    isPrimary: req.body?.isPrimary,
    manualMmr: req.body?.manualMmr
  });
  if (!updated) return reply.code(404).send({ error: '账号未绑定' });
  return { account: updated };
});

app.delete('/api/accounts/:accountId', async (req, reply) => {
  const userId = getUserId(req);
  const accountId = normalizeAccountId(req.params.accountId);
  if (!accountId) return reply.code(400).send({ error: '无效的账号 ID' });
  const accounts = deleteBoundAccount(userId, accountId);
  return { accounts };
});

// ---- Friends, Follows & Blacklist ----
function normalizeRelType(raw) {
  if (raw === 'BLACKLIST') return 'BLACKLIST';
  if (raw === 'FOLLOW') return 'FOLLOW';
  return 'FRIEND';
}

app.get('/api/relations', cacheAware(async (req) => {
  const userId = getUserId(req);
  const type = normalizeRelType(req.query?.type);
  const rows = listRelations(userId, type);

  const enriched = await Promise.all(
    rows.map(async (r) => {
      const profile = await safe(fetchPlayerProfile(r.accountId), null);
      const rank = decodeRankTier(profile?.rank_tier, profile?.leaderboard_rank);
      return {
        ...r,
        personaName: profile?.profile?.personaname || `玩家 ${r.accountId}`,
        avatarUrl: profile?.profile?.avatarfull || profile?.profile?.avatarmedium || '',
        rankShort: rank.rankShort,
        rankTag: rank.tag,
        rankTier: profile?.rank_tier || null,
        leaderboardRank: profile?.leaderboard_rank || null
      };
    })
  );
  return { list: enriched };
}));

app.post('/api/relations', async (req, reply) => {
  const userId = getUserId(req);
  const accountId = normalizeAccountId(req.body?.accountId);
  if (!accountId) return reply.code(400).send({ error: '请输入有效的数字 ID' });
  const type = normalizeRelType(req.body?.type);
  const remark = String(req.body?.remark || '').trim().slice(0, 60);
  const tag = String(req.body?.tag || '').trim().slice(0, 16);
  const list = upsertRelation(userId, { accountId, type, remark, tag });
  return { list };
});

app.delete('/api/relations/:type/:accountId', async (req, reply) => {
  const userId = getUserId(req);
  const type = normalizeRelType(req.params.type);
  const accountId = normalizeAccountId(req.params.accountId);
  if (!accountId) return reply.code(400).send({ error: '无效的账号 ID' });
  const list = deleteRelation(userId, accountId, type);
  return { list };
});

app.get('/api/history', async (req) => {
  const userId = getUserId(req);
  return { history: listViewHistory(userId, 10) };
});

// ---- Search (ID or Nickname) ----
app.get('/api/search', async (req) => {
  const q = String(req.query?.q || '').trim();
  if (!q) return { directId: null, players: [] };

  const directId = normalizeAccountId(q);
  if (directId) {
    const profile = await safe(fetchPlayerProfile(directId), null);
    const rank = decodeRankTier(profile?.rank_tier, profile?.leaderboard_rank);
    return {
      directId,
      players: [{
        accountId: directId,
        personaName: profile?.profile?.personaname || `玩家 ${directId}`,
        avatarUrl: profile?.profile?.avatarfull || profile?.profile?.avatarmedium || '',
        rankShort: rank.rankShort,
        rankTier: profile?.rank_tier || null,
        leaderboardRank: profile?.leaderboard_rank || null,
        exact: true
      }]
    };
  }

  const raw = await safe(searchOpenDotaPlayers(q), []);
  const players = (Array.isArray(raw) ? raw : []).slice(0, 12).map(p => ({
    accountId: String(p.account_id),
    personaName: p.personaname || `玩家 ${p.account_id}`,
    avatarUrl: p.avatarfull || '',
    lastMatchTime: p.last_match_time || null,
    exact: false
  }));
  return { directId: null, players };
});

// ---- Player Overview (Aggregated) ----
app.get('/api/players/:accountId/overview', cacheAware(async (req, reply) => {
  const userId = getUserId(req);
  const accountId = normalizeAccountId(req.params.accountId);
  if (!accountId) return reply.code(400).send({ error: '无效的玩家 ID' });

  const modeKey = MODE_QUERY_MAP[req.query?.mode] ? req.query.mode : 'ranked';
  const modeCfg = MODE_QUERY_MAP[modeKey];
  const boundAccounts = listBoundAccounts(userId);
  const bound = getBoundAccount(userId, accountId);
  const primaryAcc = boundAccounts.find(a => a.isPrimary) || boundAccounts[0] || null;
  const friend = getRelation(userId, accountId, 'FRIEND');
  const follow = getRelation(userId, accountId, 'FOLLOW');
  const blacklist = getRelation(userId, accountId, 'BLACKLIST');

  const needPeerCheck = primaryAcc && primaryAcc.accountId !== accountId;
  // 天梯分的自动估算要用天梯对局：天梯页签直接用页面的对局列表，其他模式另外取最近 20 场天梯对局
  // （和天梯页签同一个请求，有缓存；失败就只按段位估算）
  const rankedForMmr = modeKey === 'ranked'
    ? Promise.resolve(null)
    : safe(fetchPlayerMatches(accountId, { ...MODE_QUERY_MAP.ranked.params, limit: 20 }), null);

  // OpenDota 对不存在的账号返回 404：当作"查不到资料"（hasProfile=false）交给前端区分展示，其他错误照常抛出
  const fetchProfileOrNotFound = () => fetchPlayerProfile(accountId).catch((err) => {
    if (err.statusCode === 404) return null;
    throw err;
  });

  const [profile, modeWl, allWl, matchesRaw, peerWl, extraRanked] = await Promise.all([
    fetchProfileOrNotFound(),
    safe(fetchPlayerWL(accountId, modeCfg.params), { win: 0, lose: 0 }),
    safe(fetchPlayerWL(accountId, {}), { win: 0, lose: 0 }),
    // 对局列表拉取失败不能当成"没有对局"（客户端会把它当成真相缓存下来）：报错，让客户端继续用本地缓存
    fetchPlayerMatches(accountId, { ...modeCfg.params, limit: 20 }).catch((err) => {
      throw Object.assign(new Error(err.message || '对局列表获取失败，请稍后再试'), { statusCode: err.statusCode === 429 ? 429 : 502 });
    }),
    needPeerCheck
      ? safe(fetchPlayerWL(primaryAcc.accountId, { included_account_id: accountId }), null)
      : Promise.resolve(null),
    rankedForMmr
  ]);

  const rank = decodeRankTier(profile?.rank_tier, profile?.leaderboard_rank);
  // 天梯分自动估算（见 estimateMmr）：段位参考区间为准绳，结合最近天梯胜负（±25/场）与对局平均段位
  const rankedForEstimate = modeKey === 'ranked' ? matchesRaw : extraRanked;
  const mmr = estimateMmr(
    profile?.rank_tier,
    profile?.leaderboard_rank,
    Array.isArray(rankedForEstimate) ? rankedForEstimate : []
  );
  const hasProfile = Boolean(profile?.profile?.account_id);
  const totalAll = (Number(allWl?.win) || 0) + (Number(allWl?.lose) || 0);
  const modeWin = Number(modeWl?.win) || 0;
  const modeLose = Number(modeWl?.lose) || 0;
  const modeTotal = modeWin + modeLose;
  const modeWr = modeTotal > 0 ? Number(((modeWin / modeTotal) * 100).toFixed(1)) : 0;

  const matches = (Array.isArray(matchesRaw) ? matchesRaw : []).map(formatMatchSummary);
  const evaluation = computeRecentEvaluation(matches);
  const isPublic = hasProfile && (totalAll > 0 || matches.length > 0);

  const personaName = profile?.profile?.personaname || `玩家 ${accountId}`;
  const avatarUrl = profile?.profile?.avatarfull || profile?.profile?.avatarmedium || '';

  if (!bound && hasProfile) {
    recordViewHistory(userId, { accountId, personaName, avatarUrl, rankShort: rank.rankShort });
  }

  let peerWithMe = null;
  if (peerWl && ((Number(peerWl.win) || 0) + (Number(peerWl.lose) || 0) > 0)) {
    const pw = Number(peerWl.win) || 0;
    const pl = Number(peerWl.lose) || 0;
    peerWithMe = {
      primaryAccountId: primaryAcc.accountId,
      wins: pw,
      losses: pl,
      total: pw + pl,
      winRate: Number(((pw / (pw + pl)) * 100).toFixed(1))
    };
  }

  return {
    accountId,
    isPublic,
    hasProfile,
    mode: modeKey,
    modeLabel: modeCfg.label,
    profile: {
      personaName,
      avatarUrl,
      steamId64: profile?.profile?.steamid || null,
      profileUrl: profile?.profile?.profileurl || null,
      rankName: rank.rankName,
      rankShort: rank.rankShort,
      rankTag: rank.tag,
      rankTier: profile?.rank_tier || null,
      leaderboardRank: profile?.leaderboard_rank || null,
      estimatedMmr: rank.estimatedMmr,
      // 天梯分是自动估算的：source = leaderboard / matches（段位区间 + 近期胜负 ±25 估算）/ rank（只有段位）/ none（未定级）
      displayMmr: mmr.mmr,
      mmrSource: mmr.source,
      mmrSample: mmr.sample,
      mmrRefRange: mmr.refRange,
      recentMmrDelta: mmr.recentDelta
    },
    stats: {
      total: modeTotal,
      wins: modeWin,
      losses: modeLose,
      winRate: modeWr,
      allTimeTotal: totalAll
    },
    evaluation,
    matches,
    peerWithMe,
    relation: {
      isBound: Boolean(bound),
      boundAlias: bound?.alias || null,
      friend,
      follow,
      blacklist
    }
  };
}));

// ---- Player Radar (20 / 100 / all) ----
app.get('/api/players/:accountId/radar', cacheAware(async (req, reply) => {
  const accountId = normalizeAccountId(req.params.accountId);
  if (!accountId) return reply.code(400).send({ error: '无效的玩家 ID' });

  const modeKey = MODE_QUERY_MAP[req.query?.mode] ? req.query.mode : 'ranked';
  const range = ['20', '100', 'all'].includes(req.query?.range) ? req.query.range : '20';
  const query = { ...MODE_QUERY_MAP[modeKey].params };
  if (range !== 'all') query.limit = Number(range);

  const [totals, wl] = await Promise.all([
    safe(fetchPlayerTotals(accountId, query), []),
    safe(fetchPlayerWL(accountId, query), { win: 0, lose: 0 })
  ]);
  const w = Number(wl?.win) || 0;
  const l = Number(wl?.lose) || 0;
  const wrPct = (w + l) > 0 ? (w / (w + l)) * 100 : 50;

  return {
    accountId,
    mode: modeKey,
    range,
    ...computeRadarFromTotals(Array.isArray(totals) ? totals : [], wrPct)
  };
}));

// ---- Player Heroes ----
app.get('/api/players/:accountId/heroes', cacheAware(async (req, reply) => {
  const accountId = normalizeAccountId(req.params.accountId);
  if (!accountId) return reply.code(400).send({ error: '无效的玩家 ID' });

  const modeKey = MODE_QUERY_MAP[req.query?.mode] ? req.query.mode : 'ranked';
  const raw = await safe(fetchPlayerHeroes(accountId, MODE_QUERY_MAP[modeKey].params), []);

  const heroes = (Array.isArray(raw) ? raw : [])
    .filter(h => Number(h.games) > 0)
    .slice(0, 20)
    .map(h => {
      const meta = getHeroMeta(h.hero_id);
      const games = Number(h.games) || 0;
      const win = Number(h.win) || 0;
      return {
        heroId: meta.heroId,
        name: meta.name,
        short: meta.short,
        bg: meta.bg,
        heroIconUrl: meta.iconUrl,
        heroFallbackUrl: meta.fallbackIconUrl,
        games,
        win,
        winRate: games > 0 ? Number(((win / games) * 100).toFixed(1)) : 0
      };
    });

  return { accountId, mode: modeKey, heroes };
}));

// ---- Player Frequent Teammates (Peers) ----
app.get('/api/players/:accountId/peers', cacheAware(async (req, reply) => {
  const accountId = normalizeAccountId(req.params.accountId);
  if (!accountId) return reply.code(400).send({ error: '无效的玩家 ID' });

  const raw = await safe(fetchPlayerPeers(accountId, {}), []);
  const peers = (Array.isArray(raw) ? raw : []).slice(0, 20).map(p => {
    const games = Number(p.with_games) || 0;
    const wins = Number(p.with_win) || 0;
    const ag = Number(p.against_games) || 0;
    const aw = Number(p.against_win) || 0;
    return {
      accountId: String(p.account_id),
      personaName: p.personaname || `玩家 ${p.account_id}`,
      avatarUrl: p.avatarfull || '',
      withGames: games,
      withWins: wins,
      winRate: games > 0 ? Number(((wins / games) * 100).toFixed(1)) : 0,
      againstGames: ag,
      againstWins: aw,
      againstWinRate: ag > 0 ? Number(((aw / ag) * 100).toFixed(1)) : 0
    };
  });
  return { accountId, peers };
}));

// ---- Player Refresh ----
// 让 OpenDota 重新扫描该玩家的对局，并清掉本地缓存。各端回到前台时会自动调用（每 10 分钟一次），
// 所以同一个账号 2 分钟内只向 OpenDota 提交一次；期间再点刷新直接用本地缓存里最多 2 分钟前的数据。
const PLAYER_REFRESH_MIN_INTERVAL_MS = 2 * 60 * 1000;
const playerRefreshedAt = new Map();

app.post('/api/players/:accountId/refresh', async (req, reply) => {
  const accountId = normalizeAccountId(req.params.accountId);
  if (!accountId) return reply.code(400).send({ error: '无效的玩家 ID' });

  const now = Date.now();
  const last = playerRefreshedAt.get(accountId) || 0;
  const skipped = now - last < PLAYER_REFRESH_MIN_INTERVAL_MS;
  if (!skipped) {
    if (playerRefreshedAt.size > 2000) {
      for (const [id, at] of playerRefreshedAt) {
        if (now - at > 3600_000) playerRefreshedAt.delete(id);
      }
    }
    playerRefreshedAt.set(accountId, now);
    await safe(odPost(`/players/${accountId}/refresh`), null);
    clearPlayerCache(accountId);
  }
  return {
    ok: true,
    skipped,
    message: skipped ? '刚刚刷新过，已是最新数据' : '已向 OpenDota 提交刷新请求并清理本地缓存'
  };
});

// ---- Match Detail (10-Player Drill-Down, Persistent SQLite Cached) ----
// 对局结果不会变，缓存长期有效。命中缓存时有三种情况会在后台补拉一次（同一对局 30 秒内只补一次）：
//   1) 客户端下拉刷新（?force=1）；
//   2) 刚结束不久的对局：OpenDota 可能在几分钟后才补齐部分字段；
//   3) 升级前缓存的对局：缺少后来加入的字段（BP、段位、中立物品等）。
const RECENT_MATCH_WINDOW_MS = 15 * 60 * 1000;
const MATCH_REFETCH_INTERVAL_MS = 30_000;
const MATCH_SCHEMA = 3;
// matchId -> { startedAt, inflight }
const matchRefetch = new Map();

// 装备清单：内置装备表没有的装备（通常是新版本刚加入的）靠它兜底；拿不到也不影响对局展示
async function loadItemCatalog() {
  const raw = await safe(fetchItemConstants(), null);
  return raw ? parseItemCatalog(raw) : null;
}

// 后台重新拉取一场对局。返回 true 表示"有更新的数据即将到位"，路由据此让客户端稍后再取一次：
//   - 已有刷新在进行 → true；刚刚（30 秒内）刷新过 → false（这次返回的就是刷新后的数据）；否则发起刷新 → true
function refetchMatchInBackground(matchId) {
  if (matchRefetch.size > 5000) {
    for (const [id, state] of matchRefetch) {
      if (!state.inflight) matchRefetch.delete(id);
    }
  }
  const state = matchRefetch.get(matchId);
  if (state) {
    if (state.inflight) return true;
    if (Date.now() - state.startedAt < MATCH_REFETCH_INTERVAL_MS) return false;
  }
  const next = { startedAt: Date.now(), inflight: true };
  matchRefetch.set(matchId, next);
  Promise.all([fetchMatchDetail(matchId, { force: true }), loadItemCatalog()])
    .then(([raw, catalog]) => {
      if (raw && raw.match_id) saveCachedMatch(matchId, formatMatchDetail(raw, catalog), isRecentMatch(raw));
    })
    .catch(err => console.warn(`[cache] 对局 ${matchId} 补拉失败: ${err.message}`))
    .finally(() => { next.inflight = false; });
  return true;
}

app.get('/api/matches/:matchId', async (req, reply) => {
  const matchId = String(req.params.matchId || '').trim();
  if (!/^\d+$/.test(matchId)) return reply.code(400).send({ error: '无效的比赛 ID' });

  // 客户端下拉刷新时带 force=1：放弃本地缓存，后台重新向 OpenDota 拉一次
  const force = req.query?.force === '1';
  const cached = getCachedMatch(matchId);
  if (cached && cached.payload.radiantNetWorth !== undefined) {
    let payload = cached.payload;
    // 升级前缓存下来的对局：出装还是字符串数组，就地转成带图标的新格式并存回
    const hasLegacyItems = (players) => (Array.isArray(players) ? players : []).some((p) => p && !Array.isArray(p.itemIds));
    if (hasLegacyItems(payload.radiant) || hasLegacyItems(payload.dire)) {
      payload = upgradeLegacyItems(payload, await loadItemCatalog());
      saveCachedMatch(matchId, payload, payload.recent === true);
    }
    // 评分上线前缓存的对局：就地补上评分并存回（只用战报里已有的数据，不必重新向 OpenDota 拉取）
    const lacksRating = (players) => (Array.isArray(players) ? players : []).some((p) => p && p.rating === undefined);
    if (lacksRating(payload.radiant) || lacksRating(payload.dire)) {
      payload = withMatchRatings(payload);
      saveCachedMatch(matchId, payload, payload.recent === true);
    }
    const outdated = payload.schema !== MATCH_SCHEMA;
    const recent = payload.recent === true && Date.now() - cached.cachedAt < RECENT_MATCH_WINDOW_MS;
    if ((force || outdated || recent) && refetchMatchInBackground(matchId)) reply.header('x-cache', 'stale');
    // "xx前"按当前时间算，不能跟着对局一起长期缓存
    return { ...payload, ago: formatRelativeTime(payload.startTime), fromCache: true };
  }

  const [raw, catalog] = await Promise.all([
    // OpenDota 对不存在的对局返回 404；其他错误（限流 / 网络）照常抛出
    fetchMatchDetail(matchId).catch((err) => {
      if (err.statusCode === 404) return null;
      throw err;
    }),
    loadItemCatalog()
  ]);
  if (!raw || !raw.match_id) return reply.code(404).send({ error: '未找到该场对局记录' });

  const recent = isRecentMatch(raw);
  const formatted = formatMatchDetail(raw, catalog);
  saveCachedMatch(matchId, formatted, recent);
  return { ...formatted, recent, fromCache: false };
});

// ---- Match List (filters + paging) ----
// 按模式 / 英雄 / 时间范围筛选并分页。OpenDota 不支持按开黑人数筛选，那一项由客户端自己过滤。
app.get('/api/players/:accountId/matches', cacheAware(async (req, reply) => {
  const accountId = normalizeAccountId(req.params.accountId);
  if (!accountId) return reply.code(400).send({ error: '无效的玩家 ID' });
  const modeKey = MODE_QUERY_MAP[req.query?.mode] ? req.query.mode : 'ranked';
  const limit = Math.min(100, Math.max(1, Number(req.query?.limit) || 20));
  const offset = Math.min(400, Math.max(0, Number(req.query?.offset) || 0));
  const heroId = /^\d{1,4}$/.test(String(req.query?.hero || '')) ? Number(req.query.hero) : null;
  const days = [7, 30, 90, 365].includes(Number(req.query?.days)) ? Number(req.query.days) : null;

  const query = { ...MODE_QUERY_MAP[modeKey].params, limit, offset };
  if (heroId) query.hero_id = heroId;
  if (days) query.date = days;
  const raw = await safe(fetchPlayerMatches(accountId, query), null);
  if (!Array.isArray(raw)) return reply.code(502).send({ error: '对局列表获取失败，请稍后再试' });

  const matches = raw.map(formatMatchSummary);
  return { accountId, mode: modeKey, offset, matches, hasMore: raw.length >= limit };
}));

// ---- Rank Trend ----
// 段位 / 参考分走势：有段位变化历史就用它，否则用最近天梯对局的平均段位估算（见 analytics.buildRankTrend）
app.get('/api/players/:accountId/rank-trend', cacheAware(async (req, reply) => {
  const accountId = normalizeAccountId(req.params.accountId);
  if (!accountId) return reply.code(400).send({ error: '无效的玩家 ID' });

  const [history, recent] = await Promise.all([
    safe(fetchPlayerRatings(accountId), null),
    safe(fetchPlayerMatches(accountId, { ...MODE_QUERY_MAP.ranked.params, limit: 100 }), null)
  ]);
  return { accountId, ...buildRankTrend(history, recent) };
}));

// ---- Backup (one portable format for Android / iOS / H5 / mini program) ----
// 只包含账号绑定、好友 / 关注 / 黑名单；API Key 等设置不导出。
app.get('/api/data/export', async (req) => {
  const userId = getUserId(req);
  const relations = ['FRIEND', 'FOLLOW', 'BLACKLIST'].flatMap((type) => listRelations(userId, type));
  return {
    app: 'D2Pulse',
    schema: 1,
    exportedAt: new Date().toISOString(),
    accounts: listBoundAccounts(userId).map((a) => ({
      accountId: a.accountId,
      alias: a.alias,
      isPrimary: a.isPrimary,
      manualMmr: a.manualMmr ?? null
    })),
    relations: relations.map((r) => ({ accountId: r.accountId, type: r.type, remark: r.remark || '', tag: r.tag || '' }))
  };
});

// 导入是"合并"而不是覆盖：已有的条目更新备注等字段，没有的加进来。
app.post('/api/data/import', async (req, reply) => {
  const userId = getUserId(req);
  const accounts = Array.isArray(req.body?.accounts) ? req.body.accounts : [];
  const relations = Array.isArray(req.body?.relations) ? req.body.relations : [];
  if (!accounts.length && !relations.length) return reply.code(400).send({ error: '备份文件里没有可导入的数据' });

  let importedAccounts = 0;
  let importedRelations = 0;
  let skipped = 0;
  for (const a of accounts) {
    const accountId = normalizeAccountId(a?.accountId);
    if (!accountId) { skipped++; continue; }
    const mmr = Number(a.manualMmr);
    upsertBoundAccount(userId, {
      accountId,
      alias: String(a.alias || '').trim().slice(0, 20) || '小号',
      isPrimary: Boolean(a.isPrimary),
      manualMmr: Number.isFinite(mmr) && mmr > 0 ? mmr : null
    });
    importedAccounts++;
  }
  for (const r of relations) {
    const accountId = normalizeAccountId(r?.accountId);
    if (!accountId) { skipped++; continue; }
    upsertRelation(userId, {
      accountId,
      type: normalizeRelType(r?.type),
      remark: String(r.remark || '').trim().slice(0, 60),
      tag: String(r.tag || '').trim().slice(0, 16)
    });
    importedRelations++;
  }
  return { importedAccounts, importedRelations, skipped };
});

// 全部英雄（中文名 + 图标），对局列表按英雄筛选时用。来自内置表，不请求 OpenDota
app.get('/api/meta/hero-list', async () => ({
  list: Object.keys(HERO_CN_MAP)
    .map((id) => {
      const meta = getHeroMeta(Number(id));
      return { heroId: meta.heroId, name: meta.name, short: meta.short, bg: meta.bg, heroIconUrl: meta.iconUrl, heroFallbackUrl: meta.fallbackIconUrl };
    })
    .sort((a, b) => a.name.localeCompare(b.name, 'zh-Hans-CN'))
}));

// ---- Meta Heroes (Divine/Immortal Winrates) & Rank Table ----
app.get('/api/meta/heroes', cacheAware(async (req) => {
  const roleFilter = String(req.query?.role || 'all');
  const raw = await fetchHeroStats();

  const list = (Array.isArray(raw) ? raw : []).map(h => {
    const meta = getHeroMeta(h.id, h.localized_name);
    const roles = Array.isArray(h.roles) ? h.roles : [];
    const isSupport = roles.includes('Support') && !roles.includes('Carry');
    const roleLabel = isSupport ? '辅助' : '核心';

    // Combine Divine (7) + Immortal (8) picks & wins
    const picks = (Number(h['7_pick']) || 0) + (Number(h['8_pick']) || 0);
    const wins = (Number(h['7_win']) || 0) + (Number(h['8_win']) || 0);
    const winRate = picks > 0 ? Number(((wins / picks) * 100).toFixed(1)) : 0;

    return {
      heroId: meta.heroId,
      name: meta.name,
      short: meta.short,
      bg: meta.bg,
      heroIconUrl: meta.iconUrl,
      heroFallbackUrl: meta.fallbackIconUrl,
      role: roleLabel,
      picks,
      wins,
      winRate
    };
  })
    .filter(h => h.picks >= 200)
    .filter(h => roleFilter === 'all' || (roleFilter === 'core' ? h.role === '核心' : h.role === '辅助'))
    .sort((a, b) => b.winRate - a.winRate)
    .slice(0, 30);

  return { list };
}));

app.get('/api/meta/ranks', async () => ({
  // medal：段位图片（web/assets/rank，三个原生端内置同名资源）；stars：顶部弧形星图（整幅画布同尺寸叠放）；variants：冠绝高阶徽章
  ranks: RANK_TABLE.map((r, i) => ({
    ...r,
    tier: i + 1,
    medal: `/assets/rank/rank_${i + 1}.png`,
    stars: i + 1 < 8 ? [1, 2, 3, 4, 5].map((s) => `/assets/rank/rank_star_${s}.png`) : [],
    ...(i + 1 === 8 ? { variants: { top100: '/assets/rank/rank_8b.png', top10: '/assets/rank/rank_8c.png' } } : {})
  }))
}));

// ---- 英雄资料（概况 / 克制 / 攻略 / 改动）----
async function itemCatalogOrNull() {
  return parseItemCatalog(await fetchItemConstants().catch(() => null));
}

function notFound(reply, message) {
  return reply.code(404).send({ error: message });
}

app.get('/api/meta/heroes/:heroId', cacheAware(async (req, reply) => {
  try {
    return await buildHeroInfo(Number(req.params.heroId));
  } catch (e) {
    if (e.statusCode === 404) return notFound(reply, '没有这个英雄');
    throw e;
  }
}));

app.get('/api/meta/heroes/:heroId/counters', cacheAware(async (req) => ({
  heroId: Number(req.params.heroId),
  ...await buildHeroCounters(Number(req.params.heroId))
})));

app.get('/api/meta/heroes/:heroId/builds', cacheAware(async (req) => ({
  heroId: Number(req.params.heroId),
  ...await buildHeroBuilds(Number(req.params.heroId), await itemCatalogOrNull())
})));

app.get('/api/meta/heroes/:heroId/changes', cacheAware(async (req) => ({
  heroId: Number(req.params.heroId),
  ...await buildHeroChanges(Number(req.params.heroId))
})));

// ---- 版本英雄榜（按段位 / 位置筛选，带 T0~T3 分级和胜率变化）----
app.get('/api/meta/hero-board', cacheAware(async (req) => buildHeroBoard({
  bracket: String(req.query?.bracket || 'all'),
  position: Number(req.query?.position) || 0,
  sort: String(req.query?.sort || 'win')
})));

// ---- 每周战报 / 迷乱奇境 ----
app.get('/api/players/:accountId/weekly', cacheAware(async (req, reply) => {
  const id = normalizeAccountId(req.params.accountId);
  if (!id) return reply.code(400).send({ error: '账号 ID 格式不对' });
  const maxWeeks = Math.min(12, Math.max(1, Number(req.query?.weeks) || 8));
  return buildWeeklyReport(id, { maxWeeks });
}));

app.get('/api/players/:accountId/event', cacheAware(async (req, reply) => {
  const id = normalizeAccountId(req.params.accountId);
  if (!id) return reply.code(400).send({ error: '账号 ID 格式不对' });
  return buildEventReport(id);
}));

// ---- Steam 物品库存（用户自己的 Steam Web API Key，存在 user_settings 里）----
function steamKeyMask(key) {
  return key ? `${key.slice(0, 4)}…${key.slice(-4)}` : '';
}

app.get('/api/settings/steam', async (req) => {
  const key = getSteamApiKey(getUserId(req));
  return { hasKey: Boolean(key), masked: steamKeyMask(key) };
});

app.put('/api/settings/steam', async (req, reply) => {
  const key = String(req.body?.apiKey || '').trim();
  if (key && !looksLikeSteamKey(key)) return reply.code(400).send({ error: 'Steam Web API Key 是 32 位字母数字的组合' });
  setSteamApiKey(getUserId(req), key);
  return { ok: true, hasKey: Boolean(key), masked: steamKeyMask(key) };
});

app.get('/api/steam/inventory/:accountId', async (req, reply) => {
  try {
    return await getInventory(getSteamApiKey(getUserId(req)), req.params.accountId);
  } catch (e) {
    return reply.code(e.statusCode || 502).send({ error: e.message || 'Steam 库存暂时拿不到' });
  }
});

// ---- 物品资料 ----
app.get('/api/meta/items', async () => listItems());

app.get('/api/meta/items/:itemId', async (req, reply) => {
  const item = await itemDetail(Number(req.params.itemId));
  if (!item) return notFound(reply, '没有这件物品');
  return item;
});

// ---- 职业选手榜：最近还在打职业比赛的强队及其现役阵容（约 100 人），每天向 OpenDota 同步一次 ----
// 没有新鲜数据时先返回内置快照并标记 x-cache: stale，客户端稍后再取一次就是同步后的
app.get('/api/meta/pros', async (req, reply) => {
  const res = await getProScene();
  if (!res) return reply.code(503).send({ error: '职业选手数据暂时拿不到，请稍后再试' });
  if (res.stale) reply.header('x-cache', 'stale');
  return res.scene;
});

// ---- 图片代理与本地持久化磁盘缓存（解决 Steam CDN 缺少 Cache-Control 导致的重复加载）----
app.get('/api/img', async (req, reply) => {
  const targetUrl = String(req.query?.u || '').trim();
  if (!isAllowedImageUrl(targetUrl)) {
    return reply.code(400).send({ error: '不支持的图片地址' });
  }
  const result = await getCachedImage(targetUrl);
  if (!result) {
    return reply.code(502).send({ error: '图片加载失败' });
  }
  return reply
    .header('Content-Type', result.contentType)
    .header('Cache-Control', 'public, max-age=31536000, immutable')
    .header('X-Img-Cache', result.hit ? 'HIT' : 'MISS')
    .send(result.buffer);
});

app.get('/api/cache/images', async () => getImageCacheStats());
app.post('/api/cache/images/prefetch', async () => prefetchStaticImages());
app.delete('/api/cache/images', async () => clearImageCache());

// ---- 赛事中心：进行中的职业比赛 + 近期赛果 + 近期赛事；单个赛事的系列赛列表 ----
app.get('/api/esports/overview', cacheAware(async () => fetchEsportsOverview()));
app.get('/api/esports/leagues/:leagueId', cacheAware(async (req, reply) => {
  const leagueId = String(req.params.leagueId || '');
  if (!/^\d{1,12}$/.test(leagueId)) return reply.code(400).send({ error: '无效的赛事编号' });
  const detail = await fetchLeagueDetail(leagueId);
  if (!detail.league.name && !detail.series.length) return reply.code(404).send({ error: '没有这个赛事的数据' });
  return detail;
}));

// ---- Stateless AI Chat Proxy (avoids browser CORS for H5, never persists user API keys) ----
function normalizeChatCompletionsUrl(baseUrl) {
  const clean = String(baseUrl || '').trim().replace(/\/+$/, '');
  if (!clean) return 'https://api.deepseek.com/v1/chat/completions';
  if (clean.endsWith('/chat/completions')) return clean;
  if (clean.endsWith('/v4') || clean.endsWith('/v1')) return `${clean}/chat/completions`;
  return `${clean}/v1/chat/completions`;
}

app.post('/api/ai/chat', async (req, reply) => {
  const { baseUrl, apiKey, model, systemPrompt, userPrompt, maxTokens } = req.body || {};
  const key = String(apiKey || '').trim();
  if (!key) return reply.code(400).send({ error: '请先在「我的 → AI 模型设置」中填写 API Key' });

  const url = normalizeChatCompletionsUrl(baseUrl);
  const start = Date.now();
  const res = await fetch(url, {
    method: 'POST',
    headers: {
      'Authorization': `Bearer ${key}`,
      'Content-Type': 'application/json'
    },
    body: JSON.stringify({
      model: String(model || 'deepseek-chat').trim() || 'deepseek-chat',
      temperature: 0.6,
      max_tokens: Number(maxTokens) || 700,
      messages: [
        { role: 'system', content: String(systemPrompt || '你是专业 Dota 2 数据分析教练。') },
        { role: 'user', content: String(userPrompt || '') }
      ]
    }),
    signal: AbortSignal.timeout(60_000)
  });

  const data = await res.json().catch(() => ({}));
  if (!res.ok) {
    const msg = data?.error?.message || `AI 接口返回错误 (${res.status})`;
    return reply.code(res.status >= 500 ? 502 : res.status).send({ error: msg });
  }
  const content = data?.choices?.[0]?.message?.content?.trim();
  if (!content) return reply.code(502).send({ error: 'AI 返回内容为空' });
  return { content, latencyMs: Date.now() - start };
});

// Global error handler
app.setErrorHandler((err, _req, reply) => {
  const status = err.statusCode || 500;
  reply.code(status).send({ error: err.message || '服务器开小差了，请稍后再试' });
});

const PORT = Number(process.env.PORT || 3100);
const HOST = process.env.HOST || '0.0.0.0';

await app.listen({ port: PORT, host: HOST });
console.log(`D2Pulse API & H5 server running at http://localhost:${PORT}`);
