// 英雄资料：把 Valve 官方数据（简体中文的技能 / 天赋 / 背景）、OpenDota 常量（技能顺序、图标、克制、出装）
// 和补丁改动说明拼成页面直接能画的结构。三个原生端各自实现同一套规则（见 docs 里的说明），这里是服务端 + H5 + 小程序用的。
import { odGet } from './opendota.js';
import { getHeroData, getPatchList, getPatchNotes, getHeroListZh } from './webCache.js';
import { HERO_CN_MAP, HERO_SLUG_MAP, getHeroIconUrls } from '../constants/dotaMeta.js';
import { getItemMeta } from '../constants/itemTable.js';
import { stripHtml, fmtNum, resolveTalentText, resolveDesc, resolveHeader, behaviorZh, damageTypeZh, statsAtLevel, ROLE_LABELS } from './textUtil.js';
import { bracketStats, computeTrends } from './heroBoard.js';

export const ABILITY_ICON_BASE = 'https://cdn.cloudflare.steamstatic.com/apps/dota2/images/dota_react/abilities/';
const DAY = 24 * 3600 * 1000;

const flat = (v) => (Array.isArray(v) && Array.isArray(v[0]) ? v[0] : Array.isArray(v) ? v : v === undefined ? [] : [v]);

/** 一个技能整理成界面用的结构 */
function shapeAbility(key, valve, od, heroAbilities) {
  const name = valve?.name_loc || od?.dname || key;
  const special = (valve?.special_values || []).map((s) => ({
    key: s.name,
    header: stripHtml(resolveHeader(s.heading_loc, valve?.special_values || [], s)).replace(/[:：]$/, '').trim(),
    values: (s.values_float || []).map((v) => fmtNum(v) + (s.is_percentage ? '%' : '')),
    pct: Boolean(s.is_percentage)
  }));
  const values = special.filter((s) => s.header && s.values.length && !/^Ability(CastRange|CastPoint|ChannelTime|Duration|Cooldown|ManaCost|Damage|Charge)/.test(s.key));
  const cooldowns = flat(valve?.cooldowns || (od?.cd ? String(od.cd).split('/') : [])).map(fmtNum).filter((v) => v !== '' && v !== '0');
  const mana = flat(valve?.mana_costs || (Array.isArray(od?.mc) ? od.mc : od?.mc ? [od.mc] : [])).map(fmtNum).filter((v) => v !== '' && v !== '0');
  const castRange = flat(valve?.cast_ranges || [])[0];
  if (castRange) values.push({ key: 'cast_range', header: '施法距离', values: [fmtNum(castRange)], pct: false });
  const innate = Boolean(valve?.ability_is_innate || od?.is_innate);
  const dispelRaw = String(od?.dispellable || '');
  return {
    key,
    name,
    img: od?.img ? `https://cdn.cloudflare.steamstatic.com${od.img}` : `${ABILITY_ICON_BASE}${key}.png`,
    type: innate ? 'innate' : null,
    innate,
    maxLevel: Math.max(1, Number(valve?.max_level || od?.max_level) || 1),
    descTemplate: stripHtml(valve?.desc_loc || od?.desc || ''),
    descMax: resolveDesc(stripHtml(valve?.desc_loc || od?.desc || ''), valve?.special_values || [], 99),
    lore: stripHtml(valve?.lore_loc || od?.lore || ''),
    notes: (valve?.notes_loc || []).map((n) => resolveDesc(stripHtml(n), valve?.special_values || [], 99)).filter(Boolean),
    scepter: resolveDesc(stripHtml(valve?.scepter_loc || ''), valve?.special_values || [], 99),
    shard: resolveDesc(stripHtml(valve?.shard_loc || ''), valve?.special_values || [], 99),
    hasScepter: Boolean(valve?.ability_has_scepter),
    hasShard: Boolean(valve?.ability_has_shard),
    values,
    special,
    cooldowns,
    mana,
    behavior: behaviorZh(od?.behavior),
    damageType: damageTypeZh(od?.dmg_type),
    bkbPierce: /^yes/i.test(String(od?.bkbpierce || '')),
    dispel: /^yes/i.test(dispelRaw) ? 'yes' : /^no/i.test(dispelRaw) ? 'no' : dispelRaw ? 'strong' : ''
  };
}

// ---------------- OpenDota 常量 ----------------

const constCache = (path) => odGet(`/constants/${path}`, {}, 7 * DAY);
const keyOf = (heroId) => `npc_dota_hero_${HERO_SLUG_MAP[heroId]}`;

let heroNameCache = null;
/** 新英雄（内置表还没有的）的中文名：Valve 的英雄列表 */
async function valveHeroName(heroId) {
  if (!heroNameCache) {
    heroNameCache = getHeroListZh().then((list) => new Map(list.map((h) => [Number(h.id), h]))).catch(() => new Map());
  }
  return (await heroNameCache).get(Number(heroId)) || null;
}

export function heroMeta(heroId) {
  const id = Number(heroId);
  const urls = getHeroIconUrls(id);
  if (HERO_CN_MAP[id]) return { heroId: id, name: HERO_CN_MAP[id].name, short: HERO_CN_MAP[id].short, bg: HERO_CN_MAP[id].bg, heroIconUrl: urls.iconUrl, heroFallbackUrl: urls.fallbackIconUrl };
  return { heroId: id, name: `英雄#${id}`, short: '?', bg: '#4E5969', heroIconUrl: urls.iconUrl, heroFallbackUrl: urls.fallbackIconUrl };
}

// ---------------- 英雄详情 ----------------

/**
 * 英雄详情（概况）。数据来自 Valve（中文）+ OpenDota 常量（技能顺序 / 图标 / 英文兜底）+ heroStats（胜率）
 */
export async function buildHeroInfo(heroId) {
  const id = Number(heroId);
  const meta = heroMeta(id);
  const heroKey = keyOf(id);
  const [valve, heroAbilities, abilities, statsRows] = await Promise.all([
    getHeroData(id).catch((e) => { if (e.statusCode === 404) throw e; return null; }),
    constCache('hero_abilities'),
    constCache('abilities'),
    odGet('/heroStats', {}, 4 * 3600 * 1000)
  ]);
  if (!valve) {
    const err = new Error('没有这个英雄的资料');
    err.statusCode = 404;
    throw err;
  }
  const odHero = (heroAbilities || {})[heroKey] || { abilities: [], talents: [] };
  const valveByKey = new Map((valve.abilities || []).map((a) => [a.name, a]));
  const talentsByName = new Map((valve.talents || []).map((t) => [t.name, t]));
  const allValveAbilities = valve.abilities || [];

  // 技能：按 OpenDota 的顺序（Q W E R + 先天 / 次级技能）；第 4 个是大招，其余非先天的标成次级技能
  const abilityList = (odHero.abilities || []).filter((k) => abilities[k]);
  const list = abilityList.map((key, i) => {
    const shaped = shapeAbility(key, valveByKey.get(key), abilities[key], odHero);
    if (!shaped.type) shaped.type = i === 3 ? 'ultimate' : i < 3 ? 'basic' : 'sub';
    return shaped;
  });
  // Valve 有、OpenDota 顺序里没有的（新技能）也补上，放在最后
  for (const a of allValveAbilities) {
    if (!list.some((x) => x.key === a.name) && abilities[a.name]) {
      list.push({ ...shapeAbility(a.name, a, abilities[a.name], odHero), type: a.ability_is_innate ? 'innate' : 'sub' });
    }
  }
  // OpenDota 给的天赋等级是 1~4（第几个天赋），对应 10 / 15 / 20 / 25 级
  const TALENT_LEVEL_OF = { 1: 10, 2: 15, 3: 20, 4: 25 };
  const talentLevels = new Map((odHero.talents || []).map((t) => [t.name, TALENT_LEVEL_OF[Number(t.level)] || 0]));
  const talents = (valve.talents || []).map((t, i) => ({
    key: t.name,
    name: resolveTalentText(t, allValveAbilities),
    level: talentLevels.get(t.name) || TALENT_LEVELS[i] || 10,
    side: i % 2 === 0 ? 'left' : 'right'
  }));
  // 兜底：Valve 没给天赋时用 OpenDota 的名字
  if (!talents.length) {
    (odHero.talents || []).forEach((t, i) => talents.push({ key: t.name, name: abilities[t.name]?.dname || t.name, level: Number(t.level) || 10, side: i % 2 === 0 ? 'left' : 'right' }));
  }

  const primaryAttr = valve.primary_attr === 0 ? 'str' : valve.primary_attr === 1 ? 'agi' : 'int';
  const valveName = await (HERO_CN_MAP[id] ? Promise.resolve(null) : valveHeroName(id));
  if (valveName) { meta.name = valveName.name_loc || meta.name; meta.short = meta.name.slice(0, 2); }
  const rows = Array.isArray(statsRows) ? statsRows : [];
  const row = rows.find((h) => Number(h.id) === id) || {};
  const all = bracketStats(row, 'all');
  const trends = computeTrends(rows).get(id) || { winTrend: null, pickTrend: null };
  const totalPicks = (Array.isArray(statsRows) ? statsRows : []).reduce((n, h) => n + bracketStats(h, 'all').picks, 0);
  return {
    ...meta,
    nameEn: row.localized_name || String(valve.name || '').replace(/^npc_dota_hero_/, ''),
    bio: stripHtml(valve.bio_loc),
    hype: stripHtml(valve.hype_loc),
    npe: stripHtml(valve.npe_desc_loc),
    complexity: Number(valve.complexity) || 1,
    attackType: valve.attack_capability === 2 ? '远程' : '近战',
    primaryAttr,
    primaryAttrLabel: { str: '力量', agi: '敏捷', int: '智力' }[primaryAttr],
    roles: (valve.role_levels || []).slice(0, ROLE_LABELS.length).map((lv, i) => ({ key: i, label: ROLE_LABELS[i], level: Number(lv) || 0 })).filter((r) => r.level > 0),
    base: {
      str: valve.str_base, agi: valve.agi_base, int: valve.int_base,
      strGain: valve.str_gain, agiGain: valve.agi_gain, intGain: valve.int_gain,
      health: valve.max_health, healthRegen: valve.health_regen,
      mana: valve.max_mana, manaRegen: valve.mana_regen,
      damageMin: valve.damage_min, damageMax: valve.damage_max,
      armor: valve.armor, magicResist: valve.magic_resistance,
      attackRate: valve.attack_rate, attackRange: valve.attack_range, projectileSpeed: valve.projectile_speed,
      moveSpeed: valve.movement_speed, turnRate: valve.turn_rate,
      dayVision: valve.sight_range_day, nightVision: valve.sight_range_night,
      primaryAttr
    },
    abilities: list,
    talents,
    facets: (valve.facets || []).map((f) => ({ name: f.name_loc || f.name, desc: stripHtml(f.desc_loc || '') })),
    stats: {
      picks: all.picks, wins: all.wins, winRate: all.winRate,
      pickRate: totalPicks ? Math.round((all.picks / totalPicks) * 1000) / 10 : 0,
      winTrend: trends.winTrend,
      pickTrend: trends.pickTrend,
      brackets: Array.from({ length: 8 }, (_, i) => ({ bracket: i + 1, ...bracketStats(row, i + 1) }))
    }
  };
}

/** 克制关系：OpenDota matchups 的 advantage，高的是这个英雄好打的，低的是克制这个英雄的 */
export async function buildHeroCounters(heroId) {
  const rows = await odGet(`/heroes/${Number(heroId)}/matchups`, {}, 12 * 3600 * 1000);
  const usable = (Array.isArray(rows) ? rows : []).filter((r) => Number(r.games_played) >= 30 && HERO_SLUG_MAP[Number(r.hero_id)]);
  const shape = (r) => ({ ...heroMeta(r.hero_id), games: Number(r.games_played), winRate: Math.round((Number(r.wins) / Number(r.games_played)) * 1000) / 10, advantage: Number(r.advantage) || 0 });
  const sorted = [...usable].sort((a, b) => Number(b.advantage) - Number(a.advantage));
  return { good: sorted.slice(0, 6).map(shape), bad: sorted.slice(-6).reverse().map(shape) };
}

/** 攻略：OpenDota 的出装统计（出门 / 前期 / 中期 / 后期各取最常见的 8 件）+ 胜率随时长 */
export async function buildHeroBuilds(heroId, catalog) {
  const id = Number(heroId);
  const [pop, durations] = await Promise.all([
    odGet(`/heroes/${id}/itemPopularity`, {}, 24 * 3600 * 1000),
    odGet(`/heroes/${id}/durations`, {}, 24 * 3600 * 1000).catch(() => [])
  ]);
  const stages = [['start_game_items', 'start', '出门装'], ['early_game_items', 'early', '前期'], ['mid_game_items', 'mid', '中期'], ['late_game_items', 'late', '后期']].map(([field, key, label]) => {
    const entries = Object.entries((pop && pop[field]) || {})
      .map(([itemId, count]) => ({ itemId: Number(itemId), count: Number(count) }))
      // 卷轴、肉山掉落物这类不出现在出装栏里的不算
      .filter((e) => { const m = getItemMeta(e.itemId, catalog); return e.itemId && m.iconUrl && m.name !== '卷轴' && !/不朽之守护|阿哈利姆的赐福|魔晶|刷新碎片|经验书/.test(m.name); })
      .sort((a, b) => b.count - a.count)
      .slice(0, 8);
    const max = entries[0] ? entries[0].count : 0;
    return { key, label, items: entries.map((e) => ({ ...getItemMeta(e.itemId, catalog), count: e.count, share: max ? Math.round((e.count / max) * 100) : 0 })) };
  });
  const bins = (Array.isArray(durations) ? durations : []).map((d) => ({
    from: Number(d.duration_bin), games: Number(d.games_played) || 0, winRate: Math.round((Number(d.wins) / Math.max(1, Number(d.games_played))) * 1000) / 10
  }));
  return { stages, durations: bins };
}

/** 改动：最近若干个补丁里这个英雄的改动（技能 / 天赋），只列有改动的补丁 */
export async function buildHeroChanges(heroId) {
  const id = Number(heroId);
  const [patches, abilityIds, abilities, heroAbilities, valve] = await Promise.all([
    getPatchList(), constCache('ability_ids'), constCache('abilities'), constCache('hero_abilities'), getHeroData(id).catch(() => null)
  ]);
  const idToName = abilityIds || {};
  const valveByKey = new Map(((valve && valve.abilities) || []).map((a) => [a.name, a]));
  const talents = new Map(((valve && valve.talents) || []).map((t) => [t.name, t]));
  const out = [];
  const newest = [...patches].reverse().slice(0, 14);
  for (const p of newest) {
    if (out.length >= 8) break;
    let notes = null;
    try { notes = await getPatchNotes(p.patch_number); } catch (e) { continue; }
    const entry = ((notes && notes.heroes) || []).find((h) => Number(h.hero_id) === id);
    if (!entry || !entry.abilities || !entry.abilities.length) continue;
    const heroNotes = entry.abilities.map((a) => {
      const key = idToName[String(a.ability_id)] || idToName[Number(a.ability_id)] || `ability_${a.ability_id}`;
      let name = abilities[key]?.dname || key;
      const v = valveByKey.get(key);
      const t = talents.get(key);
      if (v) name = v.name_loc || name;
      else if (t) name = resolveTalentText(t, (valve && valve.abilities) || []);
      return { key, name, lines: (a.ability_notes || []).map((n) => stripHtml(n.note)).filter(Boolean) };
    }).filter((n) => n.lines.length);
    if (!heroNotes.length) continue;
    out.push({ version: p.patch_number, date: new Date(Number(p.patch_timestamp) * 1000).toISOString().slice(0, 10), notes: heroNotes });
  }
  return { patches: out };
}

export { constCache as odConst };
