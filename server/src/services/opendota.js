import { AsyncLocalStorage } from 'node:async_hooks';
import { apiCache } from './cache.js';
import { deleteApiCacheByPrefix, getApiCache, setApiCache } from '../db.js';

const BASE_URL = process.env.OPENDOTA_BASE_URL || 'https://api.opendota.com/api';
const API_KEY = process.env.OPENDOTA_API_KEY || '';
const inflight = new Map();

// 磁盘上的过期缓存最多兜底这么久；更久的一律视为无缓存，必须请求成功才返回
const MAX_STALE_MS = 30 * 24 * 3600 * 1000;

/**
 * 请求级标记：本次接口是否用到了"已过期但可用"的磁盘缓存。
 * 路由用 cacheTrace.run(trace, handler) 开启；命中时 trace.stale = true，
 * 路由据此给响应加 x-cache: stale，客户端稍后再取一次就能拿到后台刷新后的数据。
 */
export const cacheTrace = new AsyncLocalStorage();

function buildUrl(path, query = {}) {
  const url = new URL(`${BASE_URL}${path}`);
  for (const [k, v] of Object.entries(query)) {
    if (v !== undefined && v !== null && v !== '') {
      url.searchParams.set(k, String(v));
    }
  }
  if (API_KEY) {
    url.searchParams.set('api_key', API_KEY);
  }
  return url.toString();
}

// 缓存键不含 api_key（避免把密钥写进磁盘），参数排序保证同一请求只占一条
function cacheKeyFor(path, query = {}) {
  const qs = Object.keys(query)
    .filter(k => query[k] !== undefined && query[k] !== null && query[k] !== '')
    .sort()
    .map(k => `${encodeURIComponent(k)}=${encodeURIComponent(query[k])}`)
    .join('&');
  return `od:${BASE_URL}${path}${qs ? `?${qs}` : ''}`;
}

async function requestOpenDota(url, timeoutMs = 15_000) {
  const res = await fetch(url, {
    method: 'GET',
    headers: {
      'Accept': 'application/json',
      'User-Agent': 'D2Pulse/1.0'
    },
    signal: AbortSignal.timeout(timeoutMs)
  });

  if (res.status === 429) {
    // 被限流了：后台预热停一分钟，把额度让给页面上的请求
    backgroundPauseUntil = Date.now() + 60_000;
    const err = new Error('OpenDota 接口请求频率受限，请稍后重试');
    err.statusCode = 429;
    throw err;
  }
  if (!res.ok) {
    const err = new Error(`OpenDota API 返回错误 (${res.status})`);
    err.statusCode = res.status >= 500 ? 502 : res.status;
    throw err;
  }
  return res.json();
}

// 真正发请求：同一 key 并发只发一次，结果同时写入内存与磁盘
function fetchAndStore(cacheKey, url, ttlMs, persist, timeoutMs) {
  const reqPromise = (async () => {
    try {
      const data = await requestOpenDota(url, timeoutMs);
      if (ttlMs > 0) apiCache.set(cacheKey, data, ttlMs);
      if (persist) setApiCache(cacheKey, data);
      return data;
    } finally {
      inflight.delete(cacheKey);
    }
  })();
  inflight.set(cacheKey, reqPromise);
  return reqPromise;
}

/**
 * GET OpenDota 接口，三级策略：
 * 1. 内存里有未过期的 → 直接返回
 * 2. 磁盘上有旧数据（含服务重启后）→ 立即返回旧数据，同时后台刷新（stale-while-revalidate）
 * 3. 都没有 → 请求 OpenDota 并落盘
 * timeoutMs：个别接口（如 /proPlayers，约 5MB）响应很慢，需要更长的超时
 */
// ---- 后台预热（英雄位置表、物品胜率这类"慢慢补齐"的数据）----
// 所有后台请求排一条队、一次一个、每 3 秒一个（约 20 次 / 分钟），给页面上的请求留足 OpenDota 每分钟 60 次的额度；
// 任何请求被 429 后整条队停一分钟。
const bgQueue = [];
let bgRunning = false;
let backgroundPauseUntil = 0;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const BG_GAP_MS = 3000;

async function bgWait() {
  if (Date.now() < backgroundPauseUntil) await sleep(backgroundPauseUntil - Date.now());
}

// 在后台队列的节奏下执行一次请求（排队，不并发）
export function odPaced(fn) {
  return new Promise((resolve, reject) => {
    bgQueue.push({ fn, resolve, reject });
    runBgQueue();
  });
}

async function runBgQueue() {
  if (bgRunning) return;
  bgRunning = true;
  try {
    while (bgQueue.length) {
      await bgWait();
      const job = bgQueue.shift();
      try { job.resolve(await job.fn()); } catch (err) { job.reject(err); }
      await sleep(BG_GAP_MS);
    }
  } finally {
    bgRunning = false;
  }
}

export async function odGet(path, query = {}, ttlMs = 300_000, { persist = true, force = false, timeoutMs = 15_000 } = {}) {
  const cacheKey = cacheKeyFor(path, query);
  if (!force) {
    const cached = apiCache.get(cacheKey);
    if (cached !== undefined) return cached;

    const stale = persist ? getApiCache(cacheKey) : null;
    if (stale && Date.now() - stale.savedAt < MAX_STALE_MS) {
      const trace = cacheTrace.getStore();
      if (trace) trace.stale = true;
      if (!inflight.has(cacheKey)) {
        fetchAndStore(cacheKey, buildUrl(path, query), ttlMs, persist, timeoutMs)
          .catch((err) => console.warn(`[cache] 后台刷新失败 ${path}: ${err.message}`));
      }
      return stale.value;
    }
  }

  if (inflight.has(cacheKey)) {
    return inflight.get(cacheKey);
  }
  return fetchAndStore(cacheKey, buildUrl(path, query), ttlMs, persist, timeoutMs);
}

export async function odPost(path) {
  const url = buildUrl(path);
  const res = await fetch(url, {
    method: 'POST',
    headers: { 'Accept': 'application/json', 'User-Agent': 'D2Pulse/1.0' },
    signal: AbortSignal.timeout(12_000)
  });
  if (!res.ok) {
    const err = new Error(`OpenDota 刷新请求失败 (${res.status})`);
    err.statusCode = res.status;
    throw err;
  }
  return res.json().catch(() => ({ ok: true }));
}

export function clearPlayerCache(accountId) {
  const prefix = cacheKeyFor(`/players/${accountId}`);
  apiCache.deleteByPrefix(prefix);
  deleteApiCacheByPrefix(prefix);
}

export async function fetchPlayerProfile(accountId) {
  return odGet(`/players/${accountId}`, {}, 300_000);
}

export async function fetchPlayerWL(accountId, query = {}) {
  return odGet(`/players/${accountId}/wl`, query, 300_000);
}

export async function fetchPlayerMatches(accountId, query = {}) {
  return odGet(`/players/${accountId}/matches`, query, 240_000);
}

export async function fetchPlayerTotals(accountId, query = {}) {
  return odGet(`/players/${accountId}/totals`, query, 600_000);
}

export async function fetchPlayerHeroes(accountId, query = {}) {
  return odGet(`/players/${accountId}/heroes`, query, 600_000);
}

export async function fetchPlayerPeers(accountId, query = {}) {
  return odGet(`/players/${accountId}/peers`, query, 600_000);
}

// 对局详情由路由写入独立的 match_cache 表（永久有效），这里不再重复落盘；force 用于补拉未解析的对局
export async function fetchMatchDetail(matchId, { force = false } = {}) {
  return odGet(`/matches/${matchId}`, {}, 86_400_000, { persist: false, force });
}

export async function searchOpenDotaPlayers(q) {
  return odGet('/search', { q }, 120_000, { persist: false });
}

export async function fetchHeroStats() {
  return odGet('/heroStats', {}, 3_600_000 * 4);
}

/** 只看缓存（内存 / 磁盘），没有返回 undefined，不发请求 */
export function odPeek(path, query = {}) {
  const cacheKey = cacheKeyFor(path, query);
  const fresh = apiCache.get(cacheKey);
  if (fresh !== undefined) return fresh;
  const stale = getApiCache(cacheKey);
  return stale ? stale.value : undefined;
}

/** 后台预热：缓存里没有（或已超过 maxAgeMs）就请求一次并写入缓存；返回是否真的发了请求 */
export function odWarm(path, query = {}, ttlMs = 300_000, maxAgeMs = 0) {
  const cacheKey = cacheKeyFor(path, query);
  if (inflight.has(cacheKey) || apiCache.get(cacheKey) !== undefined || bgQueue.some((j) => j.key === cacheKey)) return false;
  const stale = getApiCache(cacheKey);
  if (stale && Date.now() - stale.savedAt <= maxAgeMs) {
    apiCache.set(cacheKey, stale.value, ttlMs);
    return false;
  }
  const job = { key: cacheKey, fn: async () => {
    // 排到队首时可能已经被页面上的请求补上了
    if (apiCache.get(cacheKey) === undefined) await fetchAndStore(cacheKey, buildUrl(path, query), ttlMs, true, 15_000);
    return true;
  } };
  bgQueue.push(job);
  runBgQueue();
  return true;
}

// 全部装备的清单（编号 / 名称 / 图标）。内置装备表没有的装备（通常是新版本刚加入的）用它兜底；内容基本不变，缓存 7 天
export async function fetchItemConstants() {
  return odGet('/constants/items', {}, 7 * 24 * 3600 * 1000);
}

// 段位变化历史。只有部分玩家有数据，记录的是段位而不是天梯分数；一天内不变，缓存 1 小时
export async function fetchPlayerRatings(accountId) {
  return odGet(`/players/${accountId}/ratings`, {}, 3600 * 1000);
}
