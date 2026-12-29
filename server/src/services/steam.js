// Steam 物品库存（Dota 2 饰品）。Steam 已经不允许匿名读取库存，只能用用户自己的 Steam Web API Key：
//   IEconItems_570/GetPlayerItems  -> 背包里的每件物品（只有 defindex / classid，没有名字和图标）
//   ISteamEconomy/GetAssetClassInfo -> 按 classid 批量取名字 / 图标 / 类型 / 品质 / 英雄标签
// Key 只能查看它自己所属账号的库存（status 15 = 不是自己的号）。
import { createHash } from 'node:crypto';
import { apiCache } from './cache.js';
import { HERO_SLUG_MAP, HERO_CN_MAP } from '../constants/dotaMeta.js';

const STEAM_API = 'https://api.steampowered.com';
const INVENTORY_TTL = 10 * 60 * 1000;
const CLASS_TTL = 7 * 24 * 3600 * 1000;

/** 32 位账号 ID -> Steam64；不是数字或超出范围返回 null */
export function toSteam64(accountId) {
  const s = String(accountId == null ? '' : accountId).trim();
  if (!/^\d+$/.test(s)) return null;
  const id = BigInt(s);
  if (id <= 0n || id >= 4294967295n) return null;
  return (id + 76561197960265728n).toString();
}

/** Key 是否像样（Steam 发的是 32 位十六进制） */
export function looksLikeSteamKey(key) {
  return /^[0-9A-Fa-f]{32}$/.test(String(key || '').trim());
}

const keyHash = (key) => createHash('sha256').update(String(key)).digest('hex').slice(0, 16);

function steamError(message, statusCode = 400) {
  const err = new Error(message);
  err.statusCode = statusCode;
  return err;
}

async function steamGet(url) {
  const res = await fetch(url, { headers: { Accept: 'application/json' }, signal: AbortSignal.timeout(20_000) });
  const text = await res.text();
  if (res.status === 403 || res.status === 401) throw steamError('Steam Web API Key 无效，请到 steamcommunity.com/dev/apikey 重新申请', 400);
  if (!res.ok) throw steamError(`Steam 接口返回错误 (${res.status})`, res.status >= 500 ? 502 : 502);
  let data;
  try { data = JSON.parse(text); } catch (e) { throw steamError('Steam 接口返回了无法解析的内容', 502); }
  return data;
}

/**
 * 背包里的物品。result.status：1 = 成功；15 = 这个 Key 无权查看该账号（不是自己的号）；其它 = 失败
 */
export async function fetchPlayerItems(apiKey, steamId64) {
  const data = await steamGet(`${STEAM_API}/IEconItems_570/GetPlayerItems/v1/?key=${encodeURIComponent(apiKey)}&steamid=${encodeURIComponent(steamId64)}&language=schinese`);
  const result = data && data.result;
  const status = Number(result && result.status);
  if (status === 15) throw steamError('这个 Key 只能查看它自己所属 Steam 账号的库存', 403);
  if (status !== 1) throw steamError(`Steam 没有返回库存（status ${status}）`, 502);
  return { items: Array.isArray(result.items) ? result.items : [], slots: Number(result.num_backpack_slots) || 0 };
}

/** classid -> 名字 / 图标 / 类型 / 品质 / 英雄（每批 100 个，内存 7 天） */
export async function fetchClassInfo(apiKey, classIds) {
  const out = {};
  const ids = [...new Set(classIds.filter(Boolean))];
  for (let i = 0; i < ids.length; i += 100) {
    const batch = ids.slice(i, i + 100);
    const params = new URLSearchParams({ key: apiKey, appid: '570', language: 'schinese', class_count: String(batch.length) });
    batch.forEach((id, k) => params.set(`classid${k}`, id));
    const cacheKey = `steam:class:${keyHash(apiKey)}:${createHash('sha256').update(batch.join(',')).digest('hex').slice(0, 12)}`;
    let data = apiCache.get(cacheKey);
    if (!data) {
      data = await steamGet(`${STEAM_API}/ISteamEconomy/GetAssetClassInfo/v1/?${params}`);
      if (data) apiCache.set(cacheKey, data, CLASS_TTL);
    }
    for (const entry of Object.values((data && data.result) || {})) {
      if (entry && typeof entry === 'object' && entry.classid) out[entry.classid] = entry;
    }
  }
  return out;
}

// npc_dota_hero_axe -> 英雄编号
const HERO_BY_NAME = new Map(Object.entries(HERO_SLUG_MAP).map(([id, slug]) => [`npc_dota_hero_${slug}`, Number(id)]));

/** 一件库存物品 + 它的 class 信息 -> 界面用的结构 */
export function shapeItem(raw, info) {
  const tags = Array.isArray(info && info.tags) ? info.tags : [];
  const heroTag = tags.find((t) => t.category === 'hero' && t.internal_name);
  const heroId = heroTag ? HERO_BY_NAME.get(heroTag.internal_name) || 0 : 0;
  const rarityDesc = ((info && info.descriptions) || []).find((d) => d.type === 'Rarity') || {};
  const type = String((info && info.type) || raw.type || '');
  let category = 'other';
  if (heroId) category = 'hero';
  else if (/courier|信使/i.test(type)) category = 'courier';
  else if (/ward|守卫/i.test(type)) category = 'ward';
  return {
    id: String(raw.id),
    classId: String(raw.classid || (info && info.classid) || ''),
    name: String((info && (info.name || info.market_hash_name)) || `物品 #${raw.defindex || '?'}`),
    type,
    rarity: String(rarityDesc.value || raw.rarity || ''),
    rarityColor: String(rarityDesc.color || ''),
    category,
    heroId,
    heroName: (HERO_CN_MAP[heroId] && HERO_CN_MAP[heroId].name) || (heroTag && heroTag.localized_tag_name) || '',
    iconUrl: info && info.icon_url ? `https://community.cloudflare.steamstatic.com/economy/image/${info.icon_url}` : '',
    tradable: Boolean(info && info.tradable),
    marketable: Boolean(info && info.marketable),
    count: Number(raw.quantity) || 1
  };
}

export const STEAM_CATEGORY_LABELS = { hero: '英雄饰品', courier: '信使', ward: '守卫', other: '其它' };

/**
 * 整个库存（按用户 Key + 账号缓存 10 分钟，Key 不进缓存键）
 */
export async function getInventory(apiKey, accountId) {
  if (!looksLikeSteamKey(apiKey)) throw steamError('请先在设置里填写 Steam Web API Key', 400);
  const steamId64 = toSteam64(accountId);
  if (!steamId64) throw steamError('账号 ID 格式不对', 400);
  const cacheKey = `steam:inv:${keyHash(apiKey)}:${steamId64}`;
  const hit = apiCache.get(cacheKey);
  if (hit) return hit;
  const { items, slots } = await fetchPlayerItems(apiKey, steamId64);
  const infos = await fetchClassInfo(apiKey, items.map((i) => i.classid));
  const shaped = items.map((raw) => shapeItem(raw, infos[String(raw.classid)]));
  const byCategory = {};
  for (const it of shaped) byCategory[it.category] = (byCategory[it.category] || 0) + 1;
  const result = { accountId: String(accountId), steamId64, total: shaped.length, slots, byCategory, items: shaped, fetchedAt: Date.now() };
  apiCache.set(cacheKey, result, INVENTORY_TTL);
  return result;
}
