import { apiCache } from './cache.js';
import { getApiCache, setApiCache } from '../db.js';
import { cacheTrace } from './opendota.js';

// Valve 官方数据接口（www.dota2.com/datafeed）的缓存读取：和 OpenDota 一样的三级策略
// （内存未过期 → 磁盘旧数据先用并后台刷新 → 请求），只是地址不同、过期时间更长。

const inflight = new Map();
const MAX_STALE_MS = 45 * 24 * 3600 * 1000;
const BASE = 'https://www.dota2.com/datafeed';

const HEADERS = {
  'Accept': 'application/json, text/plain, */*',
  'Accept-Language': 'zh-CN,zh;q=0.9',
  'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36',
  'Referer': 'https://www.dota2.com/heroes/'
};

async function request(url, timeoutMs) {
  const res = await fetch(url, { headers: HEADERS, signal: AbortSignal.timeout(timeoutMs) });
  if (!res.ok) {
    const err = new Error(`Valve 数据接口返回错误 (${res.status})`);
    err.statusCode = res.status >= 500 ? 502 : res.status;
    throw err;
  }
  const data = await res.json();
  // Valve 出错时也是 200，只是 result.status 不是成功值（成功是 1 或没有这个字段；8 = 没有这份数据，15 = 无权访问）
  const status = data && data.result && data.result.status !== undefined ? Number(data.result.status) : 1;
  if (status === 0 || status === 1) return data;
  const err = new Error(`Valve 数据接口没有这份数据 (status ${status})`);
  err.statusCode = 404;
  throw err;
}

function fetchAndStore(key, url, ttlMs, timeoutMs) {
  const p = (async () => {
    try {
      const data = await request(url, timeoutMs);
      apiCache.set(key, data, ttlMs);
      try { setApiCache(key, data); } catch (e) { /* 磁盘写不进去只影响下次冷启动 */ }
      return data;
    } finally {
      inflight.delete(key);
    }
  })();
  inflight.set(key, p);
  return p;
}

/**
 * 带缓存的 Valve 数据接口请求。
 * ttlMs：内存里视为新鲜的时间；磁盘上的数据过了 ttlMs 仍可兜底（先返回旧的，同时后台刷新，响应头 x-cache: stale）。
 */
export async function cachedJson(key, url, { ttlMs = 7 * 24 * 3600 * 1000, timeoutMs = 20_000 } = {}) {
  const fresh = apiCache.get(key);
  if (fresh !== undefined) return fresh;
  const stale = getApiCache(key);
  if (stale && Date.now() - stale.savedAt < MAX_STALE_MS) {
    const trace = cacheTrace.getStore();
    if (Date.now() - stale.savedAt > ttlMs && trace) trace.stale = true;
    if (Date.now() - stale.savedAt > ttlMs && !inflight.has(key)) {
      fetchAndStore(key, url, ttlMs, timeoutMs).catch((err) => console.warn(`[valve] 后台刷新失败 ${key}: ${err.message}`));
    }
    return stale.value;
  }
  if (inflight.has(key)) return inflight.get(key);
  return fetchAndStore(key, url, ttlMs, timeoutMs);
}

/** 只看缓存（内存 / 磁盘），没有就返回 null，不发请求 */
export function peekJson(key, maxAgeMs = MAX_STALE_MS) {
  const fresh = apiCache.get(key);
  if (fresh !== undefined) return fresh;
  const stale = getApiCache(key);
  if (stale && Date.now() - stale.savedAt < maxAgeMs) return stale.value;
  return null;
}

/** 后台预热：没有新鲜缓存就请求一次并写入缓存；返回是否真的发了请求 */
export function warmJson(key, url, ttlMs, timeoutMs = 20_000) {
  if (apiCache.get(key) !== undefined || inflight.has(key)) return false;
  fetchAndStore(key, url, ttlMs, timeoutMs).catch(() => {});
  return true;
}

// ---- Valve 数据接口 ----

/** 一个英雄的完整资料（简体中文）：基础属性、技能描述、天赋、背景故事 */
export async function getHeroData(heroId) {
  const data = await cachedJson(`valve:herodata:${heroId}`, `${BASE}/herodata?language=schinese&hero_id=${heroId}`);
  const hero = data?.result?.data?.heroes?.[0];
  if (!hero) {
    const err = new Error('没有这个英雄的资料');
    err.statusCode = 404;
    throw err;
  }
  return hero;
}

/** 一件物品的中文描述 / 背景 */
export async function getItemData(itemId) {
  const data = await cachedJson(`valve:itemdata:${itemId}`, `${BASE}/itemdata?language=schinese&item_id=${itemId}`);
  return data?.result?.data?.items?.[0] || null;
}

/** 全部补丁版本（旧 → 新） */
export async function getPatchList() {
  const data = await cachedJson('valve:patchnoteslist', `${BASE}/patchnoteslist?language=schinese`, { ttlMs: 12 * 3600 * 1000 });
  return Array.isArray(data?.patches) ? data.patches : [];
}

/** 某个补丁的改动说明（简体中文） */
export async function getPatchNotes(version) {
  return cachedJson(`valve:patchnotes:${version}`, `${BASE}/patchnotes?version=${encodeURIComponent(version)}&language=schinese`, { ttlMs: 24 * 3600 * 1000, timeoutMs: 40_000 });
}

/** 全部英雄的中文名（内置表没有的新英雄用） */
export async function getHeroListZh() {
  const data = await cachedJson('valve:herolist', `${BASE}/herolist?language=schinese`);
  return data?.result?.data?.heroes || [];
}

/** 全部物品的中文名 / 神杖 tiers 等基础信息 */
export async function getItemListZh() {
  const data = await cachedJson('valve:itemlist', `${BASE}/itemlist?language=schinese`, { ttlMs: 24 * 3600 * 1000 });
  return data?.result?.data?.itemabilities || [];
}

export const VALVE_BASE = BASE;
