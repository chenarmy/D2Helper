import { apiCache } from './cache.js';

const BASE_URL = process.env.OPENDOTA_BASE_URL || 'https://api.opendota.com/api';
const API_KEY = process.env.OPENDOTA_API_KEY || '';
const inflight = new Map();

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

export async function odGet(path, query = {}, ttlMs = 300_000) {
  const url = buildUrl(path, query);
  const cacheKey = `od:${url}`;
  const cached = apiCache.get(cacheKey);
  if (cached !== undefined) return cached;

  if (inflight.has(cacheKey)) {
    return inflight.get(cacheKey);
  }

  const reqPromise = (async () => {
    try {
      const res = await fetch(url, {
        method: 'GET',
        headers: {
          'Accept': 'application/json',
          'User-Agent': 'D2Pulse/1.0'
        },
        signal: AbortSignal.timeout(15_000)
      });

      if (res.status === 429) {
        const err = new Error('OpenDota 接口请求频率受限，请稍后重试');
        err.statusCode = 429;
        throw err;
      }
      if (!res.ok) {
        const err = new Error(`OpenDota API 返回错误 (${res.status})`);
        err.statusCode = res.status >= 500 ? 502 : res.status;
        throw err;
      }
      const data = await res.json();
      if (ttlMs > 0) apiCache.set(cacheKey, data, ttlMs);
      return data;
    } finally {
      inflight.delete(cacheKey);
    }
  })();

  inflight.set(cacheKey, reqPromise);
  return reqPromise;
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
  apiCache.deleteByPrefix(`od:${BASE_URL}/players/${accountId}`);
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

export async function fetchMatchDetail(matchId) {
  // Match results are immutable; cache for 24 hours in memory
  return odGet(`/matches/${matchId}`, {}, 86_400_000);
}

export async function searchOpenDotaPlayers(q) {
  return odGet('/search', { q }, 120_000);
}

export async function fetchHeroStats() {
  return odGet('/heroStats', {}, 3_600_000 * 4);
}
