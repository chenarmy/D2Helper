import path from 'node:path';
import { fileURLToPath } from 'node:url';
import Fastify from 'fastify';
import cors from '@fastify/cors';
import fastifyStatic from '@fastify/static';

import {
  decodeRankTier,
  getHeroMeta,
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
  fetchPlayerTotals,
  fetchPlayerWL,
  odPost,
  searchOpenDotaPlayers
} from './services/opendota.js';
import {
  computeRadarFromTotals,
  computeRecentEvaluation,
  formatMatchDetail,
  formatMatchSummary,
  upgradeLegacyItems
} from './services/analytics.js';
import { parseItemCatalog } from './constants/itemTable.js';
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
      const [profile, weekWl, recentMatches] = await Promise.all([
        safe(fetchPlayerProfile(acc.accountId), null),
        safe(fetchPlayerWL(acc.accountId, { date: 7, lobby_type: 7 }), { win: 0, lose: 0 }),
        safe(fetchPlayerMatches(acc.accountId, { limit: 8, lobby_type: 7 }), [])
      ]);

      const rank = decodeRankTier(profile?.rank_tier, profile?.leaderboard_rank);
      const formattedRecent = Array.isArray(recentMatches)
        ? recentMatches.slice(0, 8).map(formatMatchSummary)
        : [];

      return {
        ...acc,
        personaName: profile?.profile?.personaname || `玩家 ${acc.accountId}`,
        avatarUrl: profile?.profile?.avatarfull || profile?.profile?.avatarmedium || '',
        rankName: rank.rankName,
        rankShort: rank.rankShort,
        rankTag: rank.tag,
        displayMmr: acc.manualMmr ?? rank.estimatedMmr,
        weekWin: Number(weekWl?.win) || 0,
        weekLose: Number(weekWl?.lose) || 0,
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
        rankTag: rank.tag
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

  const [profile, modeWl, allWl, matchesRaw, peerWl] = await Promise.all([
    fetchPlayerProfile(accountId),
    safe(fetchPlayerWL(accountId, modeCfg.params), { win: 0, lose: 0 }),
    safe(fetchPlayerWL(accountId, {}), { win: 0, lose: 0 }),
    safe(fetchPlayerMatches(accountId, { ...modeCfg.params, limit: 20 }), []),
    needPeerCheck
      ? safe(fetchPlayerWL(primaryAcc.accountId, { included_account_id: accountId }), null)
      : Promise.resolve(null)
  ]);

  const rank = decodeRankTier(profile?.rank_tier, profile?.leaderboard_rank);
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
      manualMmr: bound?.manualMmr ?? null,
      estimatedMmr: rank.estimatedMmr,
      displayMmr: bound?.manualMmr ?? rank.estimatedMmr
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
app.post('/api/players/:accountId/refresh', async (req, reply) => {
  const accountId = normalizeAccountId(req.params.accountId);
  if (!accountId) return reply.code(400).send({ error: '无效的玩家 ID' });
  await safe(odPost(`/players/${accountId}/refresh`), null);
  clearPlayerCache(accountId);
  return { ok: true, message: '已向 OpenDota 提交刷新请求并清理本地缓存' };
});

// ---- Match Detail (10-Player Drill-Down, Persistent SQLite Cached) ----
// 刚结束的对局 OpenDota 可能还没解析完（缺承伤/团战数据）：三天内未解析的，命中缓存时后台补拉一次
const UNPARSED_REFETCH_WINDOW_MS = 3 * 24 * 3600 * 1000;
const UNPARSED_REFETCH_INTERVAL_MS = 30_000;
const matchRefetching = new Map();

// 装备清单：内置装备表没有的装备（通常是新版本刚加入的）靠它兜底；拿不到也不影响对局展示
async function loadItemCatalog() {
  const raw = await safe(fetchItemConstants(), null);
  return raw ? parseItemCatalog(raw) : null;
}

function refetchUnparsedMatch(matchId) {
  const last = matchRefetching.get(matchId) || 0;
  if (Date.now() - last < UNPARSED_REFETCH_INTERVAL_MS) return false;
  matchRefetching.set(matchId, Date.now());
  Promise.all([fetchMatchDetail(matchId, { force: true }), loadItemCatalog()])
    .then(([raw, catalog]) => {
      if (raw && raw.match_id) saveCachedMatch(matchId, formatMatchDetail(raw, catalog), Array.isArray(raw.teamfights));
    })
    .catch(err => console.warn(`[cache] 对局 ${matchId} 补拉失败: ${err.message}`));
  return true;
}

app.get('/api/matches/:matchId', async (req, reply) => {
  const matchId = String(req.params.matchId || '').trim();
  if (!/^\d+$/.test(matchId)) return reply.code(400).send({ error: '无效的比赛 ID' });

  const cached = getCachedMatch(matchId);
  if (cached && cached.payload.radiantNetWorth !== undefined) {
    let payload = cached.payload;
    // 升级前缓存下来的对局：出装还是字符串数组，就地转成带图标的新格式并存回
    const hasLegacyItems = (players) => (Array.isArray(players) ? players : []).some((p) => p && !Array.isArray(p.itemIds));
    if (hasLegacyItems(payload.radiant) || hasLegacyItems(payload.dire)) {
      payload = upgradeLegacyItems(payload, await loadItemCatalog());
      saveCachedMatch(matchId, payload, payload.parsed !== false);
    }
    const unparsed = payload.parsed === false && Date.now() - cached.cachedAt < UNPARSED_REFETCH_WINDOW_MS;
    if (unparsed && refetchUnparsedMatch(matchId)) reply.header('x-cache', 'stale');
    return { ...payload, fromCache: true };
  }

  const [raw, catalog] = await Promise.all([fetchMatchDetail(matchId), loadItemCatalog()]);
  if (!raw || !raw.match_id) return reply.code(404).send({ error: '未找到该场对局记录' });

  const parsed = Array.isArray(raw.teamfights);
  const formatted = formatMatchDetail(raw, catalog);
  saveCachedMatch(matchId, formatted, parsed);
  return { ...formatted, parsed, fromCache: false };
});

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

app.get('/api/meta/ranks', async () => ({ ranks: RANK_TABLE }));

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
