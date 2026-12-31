// Generates the item information table (Chinese description / stats / lore / components / category) shared by
// Android / iOS / the Node server / the mini program, so the four ends never drift apart.
//
//   node tools/item-info/generate.mjs            (needs network: OpenDota constants + Valve's datafeed)
//
// Sources: OpenDota /constants/items (ids, cost, shop category, components) and Valve's datafeed
// (https://www.dota2.com/datafeed/itemlist + itemdata, language=schinese) for the Chinese text.
// Output, one entry per line:
//   id|key|name|nameEn|icon|cost|tier|category|flags|components|builds|cd|mana|behavior|values|desc|lore
//     category: consumable | component | secret | upgrade | neutral      tier: 0 or neutral tier 1..5
//     flags: p = pregame suggested, e = early game suggested, l = late game suggested (Valve's shop hints)
//     values: header=v1,v2;header=v1   desc / lore: \n is written as the two characters "\n"
//   server/src/constants/itemInfo.js
//   android-app/app/src/main/java/com/d2pulse/app/domain/ItemInfo.kt
//   ios-app/Sources/Domain/ItemInfo.swift
//   miniprogram/utils/itemInfo.js
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { stripHtml, fmtNum, resolveDesc, resolveHeader, itemStatRow, behaviorZh } from '../../server/src/services/textUtil.js';

const here = path.dirname(fileURLToPath(import.meta.url));
const root = path.resolve(here, '..', '..');
const UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36';
const HDRS = { 'User-Agent': UA, Accept: 'application/json', 'Accept-Language': 'zh-CN,zh;q=0.9', Referer: 'https://www.dota2.com/items/' };
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const zh = JSON.parse(fs.readFileSync(path.join(root, 'tools/item-table/zh.json'), 'utf8'));
const cacheDir = path.join(here, 'cache');
fs.mkdirSync(cacheDir, { recursive: true });

async function getJson(url, cacheName, ttlDays = 7) {
  const file = path.join(cacheDir, cacheName + '.json');
  if (fs.existsSync(file) && Date.now() - fs.statSync(file).mtimeMs < ttlDays * 86400 * 1000) return JSON.parse(fs.readFileSync(file, 'utf8'));
  const res = await fetch(url, { headers: HDRS, signal: AbortSignal.timeout(40000) });
  if (!res.ok) throw new Error(`${url} -> ${res.status}`);
  const data = await res.json();
  fs.writeFileSync(file, JSON.stringify(data));
  return data;
}

const oneLine = (s) => stripHtml(s).replace(/[|\r\n]+/g, ' ').replace(/\s+/g, ' ').trim();
const multiLine = (s) => stripHtml(s).replace(/\r/g, '').replace(/\n+/g, '\n').replace(/[|\\\s]+\n/g, '\n').replace(/[|\\]/g, ' ').trim();

async function main() {
  const itemsRaw = await getJson('https://api.opendota.com/api/constants/items', 'items');
  const items = (Array.isArray(itemsRaw) ? itemsRaw.map((v) => [v.key || v.name, v]) : Object.entries(itemsRaw)).filter(([, v]) => v && v.id != null).map(([key, v]) => ({ key, ...v }));
  const keyToId = new Map(items.map((i) => [i.key, Number(i.id)]));
  const valveList = (await getJson('https://www.dota2.com/datafeed/itemlist?language=schinese', 'itemlist')).result.data.itemabilities;
  const valveById = new Map(valveList.map((v) => [Number(v.id), v]));
  const QUAL_CATEGORY = { consumable: 'consumable', 'consumable;laning': 'consumable', component: 'component', secret_shop: 'secret', common: 'upgrade', rare: 'upgrade', epic: 'upgrade', artifact: 'upgrade' };
  // items some other item is built from (the shop category of newer items is often missing in OpenDota's data)
  const usedAsComponent = new Set(items.flatMap((i) => (Array.isArray(i.components) ? i.components : [])));
  const valveTier = (item) => Number(valveById.get(Number(item.id))?.neutral_item_tier ?? -1);
  // 已移除或非商店重复项：只从「物品资料库」剔除，不影响历史战报映射表 ItemTable
  const EXCLUDED_KEYS = new Set([
    'courier', 'flying_courier', 'stout_shield',
    'necronomicon', 'necronomicon_2', 'necronomicon_3',
    'diffusal_blade_2', 'trident', 'wraith_pact',
    'pocket_roshan', 'caster_rapier', 'cornucopia',
    'royale_with_cheese', 'aghanims_shard_roshan', 'ultimate_scepter_roshan'
  ]);
  const candidates = items.filter((i) => {
    if (/^recipe_/.test(i.key) || EXCLUDED_KEYS.has(i.key)) return false;
    const vt = valveTier(i);
    if (vt >= 0) return true;
    const v = valveById.get(Number(i.id));
    if (!v || !String(v.name_loc || '').trim()) return false;
    if (String(i.qual || '').startsWith('consumable')) return (Number(i.cost) || 0) > 0 || i.key === 'ward_observer'; // 假眼从 7.33 起免费；其它 0 价的"消耗品"是活动道具
    const cost = Number(i.cost) || 0;
    return cost > 0; // shop category may be missing on newer items; anything that costs gold and is not a recipe is shown
  });
  console.log(`items: ${items.length}, included: ${candidates.length}`);

  const records = [];
  let n = 0;
  for (const item of candidates) {
    const id = Number(item.id);
    const valve = valveById.get(id) || {};
    let detail = null;
    const cacheFile = path.join(cacheDir, `item-${id}.json`);
    try {
      if (fs.existsSync(cacheFile)) detail = JSON.parse(fs.readFileSync(cacheFile, 'utf8'));
      else {
        const res = await fetch(`https://www.dota2.com/datafeed/itemdata?language=schinese&item_id=${id}`, { headers: HDRS, signal: AbortSignal.timeout(40000) });
        const data = await res.json();
        fs.writeFileSync(cacheFile, JSON.stringify(data));
        detail = data;
        n++;
        if (n % 4 === 0) await sleep(400);
      }
    } catch (e) { console.log(`  itemdata ${id} failed: ${e.message}`); }
    const d = detail?.result?.data?.items?.[0] || {};
    const vt = Number(valve.neutral_item_tier ?? -1);
    const tier = vt >= 0 ? vt + 1 : 0; // Valve 的 neutral_item_tier 从 0 开始计数（0..3 -> 1..4 级）
    const hasComponents = Array.isArray(item.components) && item.components.length > 0;
    // 消耗品 / 中立按 Valve 和商店数据；有合成配方的都是升级物品；被别的物品当配方的、或 OpenDota 标成 component 的是基础配件
    const category = tier ? 'neutral' : String(item.qual || '').startsWith('consumable') ? 'consumable' : item.qual === 'secret_shop' ? 'secret'
      : hasComponents ? 'upgrade' : usedAsComponent.has(item.key) || item.qual === 'component' ? 'component' : 'upgrade';
    const values = (d.special_values || [])
      .filter((s) => stripHtml(s.heading_loc || '') && (s.values_float || []).length && !/^Ability(CastRange|CastPoint|ChannelTime|Cooldown|ManaCost|Damage|Charge|Duration)/.test(s.name))
      .map((s) => { const row = itemStatRow(s, d.special_values || []); return `${row.label}=${row.values.join(',')}`; });
    const cooldown = Array.isArray(d.cooldowns) && d.cooldowns.length ? String(d.cooldowns[0]) : '';
    const manaCost = Array.isArray(d.mana_costs) && d.mana_costs.length ? String(d.mana_costs[0]) : '';
    const flags = [valve.is_pregame_suggested ? 'p' : '', valve.is_earlygame_suggested ? 'e' : '', valve.is_lategame_suggested ? 'l' : ''].join('');
    const name = zh[item.key] || valve.name_loc || item.dname || item.key;
    const dagonLv = /^dagon_([2-5])$/.exec(item.key);
    const descLevel = dagonLv ? Number(dagonLv[1]) : 1;
    const rawDesc = multiLine(resolveDesc(d.desc_loc || (item.abilities && item.abilities[0] && item.abilities[0].description) || '', d.special_values || [], descLevel));
    const desc = rawDesc.replace(/(增加|提升|减速|减缓|减少|降低(?:目标|所有敌人|敌人)?|削弱(?:附近敌军)?|减少至)-(\d)/g, '$1$2');
    records.push({
      id, key: item.key, name, nameEn: valve.name_english_loc || item.dname || item.key,
      icon: String(item.img || '').split('?')[0].split('/').pop(),
      cost: Number(d.item_cost ?? item.cost) || 0, tier, category, flags,
      components: (Array.isArray(item.components) ? item.components : []).map((k) => keyToId.get(k)).filter(Boolean),      builds: (Array.isArray(item.created) ? item.created : []).map((k) => keyToId.get(k)).filter(Boolean),
      cd: cooldown, mana: manaCost,
      behavior: oneLine(behaviorZh(item.behavior)),
      values: values.join(';'),
      desc,
      lore: multiLine(d.lore_loc || item.lore || '')
    });
  }
  // 可以合成什么：OpenDota 的 created 字段大多是空的，用所有物品的"合成需要"反推；配方里的卷轴不在表里，去掉
  const idSet = new Set(records.map((r) => r.id));
  const buildsOf = new Map();
  for (const r of records) { r.components = r.components.filter((id) => idSet.has(id)); for (const cid of r.components) buildsOf.set(cid, [...(buildsOf.get(cid) || []), r.id]); }
  for (const r of records) r.builds = [...new Set([...r.builds, ...(buildsOf.get(r.id) || [])])].filter((id) => idSet.has(id));
  // the entries are embedded in string literals (JSON for JS, raw / multi-line for Kotlin / Swift): text may hold
  // quotes but nothing that ends those literals
  const textOf = (r) => [r.name, r.nameEn, r.behavior, r.values, r.desc, r.lore].join('\u0001');
  const unsafe = records.filter((r) => /\\$\r\n|\u0001"""|"""#|\\#/.test(textOf(r)) || /[\\"'$`|\r\n]/.test(r.key + '\u0001' + r.icon));
  if (unsafe.length) throw new Error(`unsafe characters in: ${unsafe.slice(0, 5).map((r) => r.key).join(', ')}`);
  const line = (r) => [r.id, r.key, r.name, r.nameEn, r.icon, r.cost, r.tier, r.category, r.flags, r.components.join(','), r.builds.join(','), r.cd, r.mana, r.behavior, r.values, r.desc.replace(/\n/g, '\\n'), r.lore.replace(/\n/g, '\\n')].join('|');
  const lines = records.sort((a, b) => a.id - b.id).map(line);

  const write = (file, content) => {
    const full = path.join(root, file);
    fs.mkdirSync(path.dirname(full), { recursive: true });
    fs.writeFileSync(full, content.replace(/\r?\n/g, '\r\n') + '\r\n', 'utf8');
    console.log(`wrote ${file}  (${lines.length} items)`);
  };
  // JVM 常量池里一个字符串常量最长 65535 字节（UTF-8），物品表有 80 多 KB（中文一个字 3 字节）：Kotlin 那份按行切成几段，运行时再拼起来
  const kotlinLines = lines.map((l) => l.replace(/\$/g, "${'$'}"));
  const kotlinParts = [];
  let kotlinCur = [];
  let kotlinBytes = 0;
  for (const l of kotlinLines) {
    const bytes = Buffer.byteLength(l, 'utf8') + 1;
    if (kotlinCur.length && kotlinBytes + bytes > 60000) {
      kotlinParts.push(kotlinCur.join('\n'));
      kotlinCur = [];
      kotlinBytes = 0;
    }
    kotlinCur.push(l);
    kotlinBytes += bytes;
  }
  if (kotlinCur.length) kotlinParts.push(kotlinCur.join('\n'));
  const kotlinRawDecl = `    // JVM 的常量池里一个字符串常量最长 65535 字节（UTF-8），物品表有 80 多 KB：拆成几段（每段都不到上限），运行时再拼起来。
    // 生成脚本按这个格式输出；分段只按行切，内容和不分段时一字不差。
    private val RAW: String = ${kotlinParts.map((_, i) => `RAW_PART_${i + 1}`).join(' + "\\n" + ')}

${kotlinParts.map((p, i) => `    private const val RAW_PART_${i + 1} = """${p}"""`).join('\n\n')}`;
  write('android-app/app/src/main/java/com/d2pulse/app/domain/ItemInfo.kt', `package com.d2pulse.app.domain

/**
 * 物品资料：中文描述 / 属性 / 背景 / 合成 / 分类。
 *
 * 由 tools/item-info/generate.mjs 根据 OpenDota 的装备清单和 Valve 的数据接口生成，请勿手工逐条修改。
 * 每行格式：编号|内部名|中文名|英文名|图标|价格|中立等级|分类|推荐标记|合成需要|可以合成|冷却|魔耗|施法方式|属性|描述|背景
 * 分类：consumable 消耗品 / component 基础配件 / secret 神秘商店 / upgrade 升级物品 / neutral 中立物品
 */
object ItemInfo {
    data class Value(val header: String, val values: List<String>)

    data class Info(
        val id: Int,
        val key: String,
        val name: String,
        val nameEn: String,
        val icon: String,
        val cost: Int,
        val tier: Int,
        val category: String,
        val pregame: Boolean,
        val early: Boolean,
        val late: Boolean,
        val components: List<Int>,
        val builds: List<Int>,
        val cooldown: String,
        val mana: String,
        val behavior: String,
        val values: List<Value>,
        val desc: String,
        val lore: String
    )

${kotlinRawDecl}

    private fun ids(s: String): List<Int> = if (s.isEmpty()) emptyList() else s.split(',').mapNotNull { it.toIntOrNull() }

    private fun values(s: String): List<Value> = if (s.isEmpty()) emptyList() else s.split(';').mapNotNull { piece ->
        val i = piece.indexOf('=')
        if (i <= 0) null else Value(piece.substring(0, i), piece.substring(i + 1).split(','))
    }

    val items: Map<Int, Info> by lazy {
        RAW.lineSequence().mapNotNull { line ->
            val p = line.split('|')
            val id = p.getOrNull(0)?.toIntOrNull() ?: return@mapNotNull null
            if (p.size < 17) return@mapNotNull null
            val flags = p[8]
            Info(
                id = id, key = p[1], name = p[2], nameEn = p[3], icon = p[4], cost = p[5].toIntOrNull() ?: 0,
                tier = p[6].toIntOrNull() ?: 0, category = p[7],
                pregame = flags.contains('p'), early = flags.contains('e'), late = flags.contains('l'),
                components = ids(p[9]), builds = ids(p[10]), cooldown = p[11], mana = p[12], behavior = p[13],
                values = values(p[14]), desc = p[15].replace("\\\\n", "\\n"), lore = p[16].replace("\\\\n", "\\n")
            )
        }.associateBy { it.id }
    }

    const val ICON_BASE_URL = "https://cdn.cloudflare.steamstatic.com/apps/dota2/images/dota_react/items/"

    fun iconUrl(icon: String): String = if (icon.isEmpty()) "" else ICON_BASE_URL + icon

    /** 物品类别标签（Map 不能写成 const val） */
    val CATEGORY_LABELS = mapOf(
        "consumable" to "消耗品", "component" to "基础配件", "secret" to "神秘商店", "upgrade" to "升级物品", "neutral" to "中立物品"
    )
}
`);
  const swiftBody = lines.map((l) => `        ${l}`).join('\n');
  write('ios-app/Sources/Domain/ItemInfo.swift', `import Foundation

/// 物品资料：中文描述 / 属性 / 背景 / 合成 / 分类。
///
/// 由 tools/item-info/generate.mjs 根据 OpenDota 的装备清单和 Valve 的数据接口生成，请勿手工逐条修改。
/// 每行格式：编号|内部名|中文名|英文名|图标|价格|中立等级|分类|推荐标记|合成需要|可以合成|冷却|魔耗|施法方式|属性|描述|背景
/// 分类：consumable 消耗品 / component 基础配件 / secret 神秘商店 / upgrade 升级物品 / neutral 中立物品
enum ItemInfo {
    struct Value {
        let header: String
        let values: [String]
    }

    struct Info {
        let id: Int
        let key: String
        let name: String
        let nameEn: String
        let icon: String
        let cost: Int
        let tier: Int
        let category: String
        let pregame: Bool
        let early: Bool
        let late: Bool
        let components: [Int]
        let builds: [Int]
        let cooldown: String
        let mana: String
        let behavior: String
        let values: [Value]
        let desc: String
        let lore: String
    }

    static let iconBaseUrl = "https://cdn.cloudflare.steamstatic.com/apps/dota2/images/dota_react/items/"
    static let categoryLabels: [String: String] = [
        "consumable": "消耗品", "component": "基础配件", "secret": "神秘商店", "upgrade": "升级物品", "neutral": "中立物品"
    ]

    /// 必须使用原始多行字符串 #"""..."""#，否则 Swift 会把 desc/lore 里的 \n 转义成真实换行，导致 split(separator: "\n") 截断并丢弃大部分物品
    private static let raw = #"""
${swiftBody}
    """#

    /// 用一段多行文本而不是几百项的字面量：Swift 类型检查超大字面量非常慢
    static let items: [Int: Info] = {
        var map: [Int: Info] = [:]
        for piece in ItemInfo.raw.split(separator: "\\n") {
            let line = piece.trimmingCharacters(in: .whitespaces)
            let p = line.split(separator: "|", omittingEmptySubsequences: false).map(String.init)
            guard p.count >= 17, let id = Int(p[0]) else { continue }
            let flags = p[8]
            func ids(_ s: String) -> [Int] { s.isEmpty ? [] : s.split(separator: ",").compactMap { Int($0) } }
            func values(_ s: String) -> [Value] {
                s.isEmpty ? [] : s.split(separator: ";").compactMap { piece in
                    let text = String(piece)
                    guard let i = text.firstIndex(of: "=") else { return nil }
                    return Value(header: String(text[..<i]), values: text[text.index(after: i)...].split(separator: ",").map(String.init))
                }
            }
            map[id] = Info(
                id: id, key: p[1], name: p[2], nameEn: p[3], icon: p[4], cost: Int(p[5]) ?? 0, tier: Int(p[6]) ?? 0, category: p[7],
                pregame: flags.contains("p"), early: flags.contains("e"), late: flags.contains("l"),
                components: ids(p[9]), builds: ids(p[10]), cooldown: p[11], mana: p[12], behavior: p[13],
                values: values(p[14]), desc: p[15].replacingOccurrences(of: "\\\\n", with: "\\n"), lore: p[16].replacingOccurrences(of: "\\\\n", with: "\\n")
            )
        }
        return map
    }()

    static func iconUrl(_ icon: String) -> String {
        icon.isEmpty ? "" : iconBaseUrl + icon
    }
}
`);
  const jsBody = JSON.stringify(lines.join('\n'));
  // esm = server module (export syntax); the mini program is CommonJS
  const parser = (esm) => `
// 行格式：编号|内部名|中文名|英文名|图标|价格|中立等级|分类|推荐标记|合成需要|可以合成|冷却|魔耗|施法方式|属性|描述|背景
const CATEGORIES = { consumable: '消耗品', component: '基础配件', secret: '神秘商店', upgrade: '升级物品', neutral: '中立物品' };
const ids = (s) => (s ? s.split(',').map(Number).filter(Boolean) : []);
const parseValues = (s) => (s ? s.split(';').map((piece) => { const i = piece.indexOf('='); return i > 0 ? { header: piece.slice(0, i), values: piece.slice(i + 1).split(',') } : null; }).filter(Boolean) : []);

${esm ? 'export ' : ''}const ITEM_INFO = Object.fromEntries(
  RAW.split('\\n').filter(Boolean).map((line) => {
    const p = line.split('|');
    const id = Number(p[0]);
    return [id, {
      id, key: p[1], name: p[2], nameEn: p[3], icon: p[4], cost: Number(p[5]) || 0, tier: Number(p[6]) || 0, category: p[7],
      pregame: p[8].includes('p'), early: p[8].includes('e'), late: p[8].includes('l'),
      components: ids(p[9]), builds: ids(p[10]), cooldown: p[11], mana: p[12], behavior: p[13],
      values: parseValues(p[14]), desc: p[15].replace(/\\\\n/g, '\\n'), lore: p[16].replace(/\\\\n/g, '\\n'),
      categoryLabel: CATEGORIES[p[7]] || p[7]
    }];
  })
);
`;
  write('server/src/constants/itemInfo.js', `// 物品资料：中文描述 / 属性 / 背景 / 合成 / 分类。
// 由 tools/item-info/generate.mjs 根据 OpenDota 的装备清单和 Valve 的数据接口生成，请勿手工逐条修改。
const RAW = ${jsBody};
${parser(true)}export { CATEGORIES as ITEM_CATEGORIES };
`);
  write('miniprogram/utils/itemInfo.js', `// 物品资料：中文描述 / 属性 / 背景 / 合成 / 分类。
// 由 tools/item-info/generate.mjs 根据 OpenDota 的装备清单和 Valve 的数据接口生成，请勿手工逐条修改。
const RAW = ${jsBody};
${parser(false)}module.exports = { ITEM_INFO, ITEM_CATEGORIES: CATEGORIES };
`);
  console.log(`  fetched itemdata: ${n}   categories: ${JSON.stringify(records.reduce((m, r) => { m[r.category] = (m[r.category] || 0) + 1; return m; }, {}))}`);
}

main().catch((e) => { console.error(e); process.exit(1); });
