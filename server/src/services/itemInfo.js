// 物品信息：内置的物品资料表（tools/item-info/generate.mjs 生成）+ OpenDota 的出装时段统计算出的胜率 + 补丁改动
import { odGet, odPeek, odWarm } from './opendota.js';
import { apiCache } from './cache.js';
import { setApiCache } from '../db.js';
import { ITEM_INFO } from '../constants/itemInfo.js';
import { getPatchList, getPatchNotes } from './webCache.js';

const RATE_TTL = 24 * 3600 * 1000;
const RATE_MAX_AGE = 3 * 24 * 3600 * 1000;
export const MAX_RATE_ITEMS = 260;

const ratePath = (key) => `/scenarios/itemTimings`;
const rateQuery = (key) => ({ item: key });

/** 某件物品的"天梯样本"：所有英雄在各个时间点做出这件装备的对局数和胜场 */
function summarize(rows) {
  let games = 0;
  let wins = 0;
  for (const r of Array.isArray(rows) ? rows : []) {
    games += Number(r.games) || 0;
    wins += Number(r.wins) || 0;
  }
  // 消耗品 / 配方这类不会出现在出装时段统计里：没有样本就是没有，别显示成 0%
  return games ? { games, wins, winRate: Math.round((wins / games) * 1000) / 10 } : null;
}

/** 缓存里有的胜率（不发请求） */
export function cachedItemRates(itemId) {
  const info = ITEM_INFO[Number(itemId)];
  if (!info || !info.key) return null;
  const rows = odPeek(ratePath(info.key), rateQuery(info.key));
  return rows ? summarize(rows) : null;
}

/** 等待算出某件物品的胜率（最多一次 OpenDota 请求） */
export async function itemRates(itemId) {
  const info = ITEM_INFO[Number(itemId)];
  if (!info || !info.key) return null;
  const rows = await odGet(ratePath(info.key), rateQuery(info.key), RATE_TTL).catch(() => null);
  return rows ? summarize(rows) : null;
}

let warming = false;
let warmedAt = 0;
/**
 * 后台预热全部物品的胜率：每 1.1 秒一件（OpenDota 每分钟 60 次），结果落盘，一天内不重复。
 * 列表接口第一次被请求时触发；预热完成前列表里只有已缓存物品的胜率，其余显示 --。
 */
export function warmItemRates() {
  if (warming || Date.now() - warmedAt < RATE_TTL) return;
  // 消耗品不会出现在出装统计里，不用请求
  const todo = Object.values(ITEM_INFO).filter((i) => i.key && i.category !== 'consumable');
  if (!todo.length) { warmedAt = Date.now(); return; }
  warming = true;
  warmedAt = Date.now();
  (async () => {
    let sent = 0;
    for (const info of todo.slice(0, MAX_RATE_ITEMS)) {
      if (odWarm(ratePath(info.key), rateQuery(info.key), RATE_TTL, RATE_MAX_AGE)) {
        sent += 1;
        await new Promise((r) => setTimeout(r, 1100));
      }
    }
    warming = false;
    console.log(`[items] 胜率预热完成：本次请求 ${sent} 件`);
  })().catch(() => { warming = false; });
}

const iconUrl = (info) => (info.icon ? `https://cdn.cloudflare.steamstatic.com/apps/dota2/images/dota_react/items/${info.icon}` : '');
const brief = (info) => ({ id: info.id, name: info.name, iconUrl: iconUrl(info), cost: info.cost });

function withRates(info, rates, maxGames) {
  return {
    ...info,
    iconUrl: iconUrl(info),
    rates: rates ? { ...rates, popularity: maxGames ? Math.round((rates.games / maxGames) * 100) : 0 } : null
  };
}

/**
 * 物品列表。groups：basic（消耗品 / 基础配件 / 神秘商店）、upgrade（升级物品）、neutral（中立物品按等级）
 */
export function listItems() {
  warmItemRates();
  const all = Object.values(ITEM_INFO);
  const ratesOf = new Map(all.map((i) => [i.id, cachedItemRates(i.id)]));
  const rated = all.filter((i) => i.category !== 'consumable');
  const maxGames = Math.max(0, ...[...ratesOf.values()].filter(Boolean).map((r) => r.games));
  const items = all.map((i) => withRates(i, ratesOf.get(i.id), maxGames));
  const by = (category) => items.filter((i) => i.category === category).sort((a, b) => a.cost - b.cost || a.id - b.id);
  const neutral = by('neutral');
  return {
    groups: [
      { key: 'basic', label: '基础物品', sections: [
        { key: 'consumable', label: '消耗品', items: by('consumable') },
        { key: 'component', label: '基础配件', items: by('component') },
        { key: 'secret', label: '神秘商店', items: by('secret') }
      ].filter((s) => s.items.length) },
      { key: 'upgrade', label: '升级物品', sections: [{ key: 'upgrade', label: '升级物品', items: by('upgrade') }] },
      { key: 'neutral', label: '中立物品', sections: [1, 2, 3, 4, 5].map((t) => ({ key: `tier${t}`, label: `${t} 级`, items: neutral.filter((i) => i.tier === t) })).filter((s) => s.items.length) }
    ],
    ratesReady: rated.every((i) => ratesOf.get(i.id)),
    maxGames
  };
}

/** 物品详情：资料 + 胜率 + 合成 / 可以合成 + 最近补丁的改动 */
export async function itemDetail(itemId) {
  const info = ITEM_INFO[Number(itemId)];
  if (!info) return null;
  const [rates, patches] = await Promise.all([itemRates(info.id), buildItemChanges(info.id)]);
  const maxGames = Math.max(0, ...Object.values(ITEM_INFO).map((i) => (cachedItemRates(i.id) || {}).games || 0));
  return {
    ...withRates(info, rates, maxGames),
    components: info.components.map((id) => brief(ITEM_INFO[id] || { id, name: `#${id}`, icon: '', cost: 0 })),
    builds: info.builds.map((id) => brief(ITEM_INFO[id] || { id, name: `#${id}`, icon: '', cost: 0 })),
    changes: patches
  };
}

/** 这件物品在最近若干补丁里的改动（物品栏 / 中立物品栏） */
export async function buildItemChanges(itemId) {
  const id = Number(itemId);
  const patches = await getPatchList().catch(() => []);
  const out = [];
  for (const p of [...patches].reverse().slice(0, 12)) {
    if (out.length >= 6) break;
    let notes = null;
    try { notes = await getPatchNotes(p.patch_number); } catch (e) { continue; }
    const entry = [...((notes && notes.items) || []), ...((notes && notes.neutral_items) || [])].find((x) => Number(x.ability_id) === id);
    if (!entry) continue;
    const lines = (entry.ability_notes || []).map((n) => String(n.note || '').replace(/<[^>]+>/g, '')).filter(Boolean);
    if (!lines.length) continue;
    out.push({ version: p.patch_number, date: new Date(Number(p.patch_timestamp) * 1000).toISOString().slice(0, 10), notes: lines });
  }
  return out;
}

export { ITEM_INFO };
