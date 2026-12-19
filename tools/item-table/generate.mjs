// Generates the Dota 2 item tables used by Android / iOS / the Node server from OpenDota's item
// constants, so the three platforms never drift apart again.
//
//   1. Get the latest item constants (the keyed object from dotaconstants carries the internal
//      item names used in zh.json; the array from api.opendota.com/api/constants/items also works):
//        curl -o tools/item-table/items.json https://raw.githubusercontent.com/odota/dotaconstants/master/build/items.json
//   2. Add / adjust Chinese short names in tools/item-table/zh.json (key = item internal name).
//   3. Run:
//        node tools/item-table/generate.mjs [path/to/items.json]
//
// Output, one entry per line "id|name|iconFile":
//   android-app/.../domain/ItemTable.kt
//   ios-app/Sources/Domain/ItemTable.swift
//   server/src/constants/itemTable.js
// Items without a Chinese name fall back to their English name; recipes become "卷轴".
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const root = path.resolve(here, '..', '..');
const source = process.argv[2] || path.join(here, 'items.json');
const zh = JSON.parse(fs.readFileSync(path.join(here, 'zh.json'), 'utf8'));

const raw = JSON.parse(fs.readFileSync(source, 'utf8'));
// dotaconstants 的 items.json 是按内部名分组的对象；OpenDota 接口返回的是数组（可能带 key / name）
const entries = (Array.isArray(raw) ? raw.map((v) => [v && (v.key || v.name), v]) : Object.entries(raw))
  .filter(([, v]) => v && v.id != null)
  .map(([key, v]) => ({ key: key || '', ...v }));

const clean = (s) => String(s ?? '').replace(/[|\r\n]+/g, ' ').replace(/\s+/g, ' ').trim();
const iconOf = (img) => clean(String(img ?? '').split('?')[0].split('/').pop());

const rows = entries
  .map((item) => {
    const key = item.key || item.name || '';
    const recipe = /^recipe_/.test(key);
    const name = clean(zh[key]) || (recipe ? '卷轴' : clean(item.dname) || clean(item.localized_name) || key);
    return { id: Number(item.id), key, name, icon: iconOf(item.img) };
  })
  .filter((r) => Number.isInteger(r.id) && r.id > 0 && r.name)
  .sort((a, b) => a.id - b.id);

const dup = rows.map((r) => r.id).filter((id, i, all) => all.indexOf(id) !== i);
if (dup.length) throw new Error(`duplicate item ids: ${[...new Set(dup)].join(', ')}`);
// The tables are embedded in string literals: make sure nothing can break out of them.
const unsafe = rows.filter((r) => /[\\"'$`]/.test(r.name + r.icon)).map((r) => `${r.key}:${r.name}`);
if (unsafe.length) throw new Error(`item names contain quotes / backslashes / dollar signs: ${unsafe.join(', ')}`);

// Icons that are known to be missing from the CDN (see missing-icons.json): leave the icon empty so the
// UI falls back to the item name immediately instead of issuing a request that is bound to fail.
const missingFile = path.join(here, 'missing-icons.json');
const missingIcons = new Set(fs.existsSync(missingFile) ? (JSON.parse(fs.readFileSync(missingFile, 'utf8')).icons || []) : []);
let dropped = 0;
for (const row of rows) {
  if (row.icon && missingIcons.has(row.icon)) {
    row.icon = '';
    dropped++;
  }
}

const lines = rows.map((r) => `${r.id}|${r.name}|${r.icon}`);
const english = rows.filter((r) => !zh[r.key] && !/^recipe_/.test(r.key));

const write = (file, content) => {
  const full = path.join(root, file);
  fs.mkdirSync(path.dirname(full), { recursive: true });
  // Keep the repo's CRLF working-copy convention
  fs.writeFileSync(full, content.replace(/\r?\n/g, '\r\n') + '\r\n', 'utf8');
  console.log(`wrote ${file}  (${rows.length} items)`);
};

const kotlinBody = lines.map((l) => l.replace(/\$/g, "${'$'}")).join('\n');
write('android-app/app/src/main/java/com/d2pulse/app/domain/ItemTable.kt', `package com.d2pulse.app.domain

/**
 * 全部 Dota 2 装备：编号 -> 中文名 / 图标文件。
 *
 * 由 tools/item-table/generate.mjs 根据 OpenDota 的装备清单生成，请勿手工逐条修改；
 * 表里没有的装备（例如新版本刚加入的）由运行时从 OpenDota 拉取的清单兜底。
 * 每行格式：编号|名称|图标文件
 */
object ItemTable {
    private const val RAW = """${kotlinBody}"""

    const val ICON_BASE_URL = "https://cdn.cloudflare.steamstatic.com/apps/dota2/images/dota_react/items/"

    fun iconUrl(icon: String): String = if (icon.isEmpty()) "" else ICON_BASE_URL + icon

    val items: Map<Int, ItemMeta> by lazy {
        RAW.lineSequence().mapNotNull { line ->
            val parts = line.split('|')
            val id = parts.getOrNull(0)?.toIntOrNull() ?: return@mapNotNull null
            if (parts.size < 3) return@mapNotNull null
            ItemMeta(id, parts[1], parts[2])
        }.associateBy { it.id }
    }
}
`);

const swiftBody = lines.map((l) => `        ${l}`).join('\n');
write('ios-app/Sources/Domain/ItemTable.swift', `import Foundation

/// 全部 Dota 2 装备：编号 -> 中文名 / 图标文件。
///
/// 由 tools/item-table/generate.mjs 根据 OpenDota 的装备清单生成，请勿手工逐条修改；
/// 表里没有的装备（例如新版本刚加入的）由运行时从 OpenDota 拉取的清单兜底。
/// 每行格式：编号|名称|图标文件
enum ItemTable {
    struct Meta {
        let id: Int
        let name: String
        let icon: String
    }

    static let iconBaseUrl = "https://cdn.cloudflare.steamstatic.com/apps/dota2/images/dota_react/items/"

    // 普通多行字符串（不用 #""" 原始字符串）：条目里没有反斜杠和双引号，生成脚本已校验
    private static let raw = """
${swiftBody}
    """

    /// 用一段多行文本而不是几百项的字面量：Swift 类型检查超大字面量非常慢
    static let items: [Int: Meta] = {
        var map: [Int: Meta] = [:]
        for piece in ItemTable.raw.split(separator: "\\n") {
            let line = piece.trimmingCharacters(in: .whitespaces)
            let parts = line.split(separator: "|", omittingEmptySubsequences: false)
            guard parts.count == 3, let id = Int(parts[0]) else { continue }
            map[id] = Meta(id: id, name: String(parts[1]), icon: String(parts[2]))
        }
        return map
    }()

    static func iconUrl(_ icon: String) -> String {
        icon.isEmpty ? "" : iconBaseUrl + icon
    }
}
`);

const jsBody = JSON.stringify(lines.join('\n'));
write('server/src/constants/itemTable.js', `// 全部 Dota 2 装备：编号 -> 中文名 / 图标文件。
// 由 tools/item-table/generate.mjs 根据 OpenDota 的装备清单生成，请勿手工逐条修改；
// 表里没有的装备（例如新版本刚加入的）由运行时从 OpenDota 拉取的清单兜底。
// 每行格式：编号|名称|图标文件
const RAW = ${jsBody};

export const ITEM_ICON_BASE = 'https://cdn.cloudflare.steamstatic.com/apps/dota2/images/dota_react/items/';

function iconFile(img) {
  return String(img || '').split('?')[0].split('/').pop();
}

/** id -> { id, name, icon }，icon 为图标文件名 */
export const ITEM_TABLE = Object.fromEntries(
  RAW.split('\\n').filter(Boolean).map((line) => {
    const [id, name, icon] = line.split('|');
    return [Number(id), { id: Number(id), name, icon }];
  })
);

const byName = new Map(Object.values(ITEM_TABLE).map((item) => [item.name, item.id]));

/** 按显示名称反查装备编号（旧版缓存里只存了名称时用）；没有返回 0 */
export function getItemIdByName(name) {
  return byName.get(String(name)) || 0;
}

/**
 * 装备元数据。优先用内置表；表里没有时用运行时清单（OpenDota /constants/items，英文名 + 图标）；
 * 都没有则退回 "#编号"（无图标）。
 * @param {number|string} itemId
 * @param {Map<number, {name: string, icon: string}>|null} [catalog]
 */
export function getItemMeta(itemId, catalog = null) {
  const id = Number(itemId);
  if (!id) return null;
  const known = ITEM_TABLE[id];
  if (known) return { ...known, iconUrl: ITEM_ICON_BASE + known.icon };
  const live = catalog && catalog.get ? catalog.get(id) : null;
  if (live) return { id, name: live.name, icon: live.icon, iconUrl: ITEM_ICON_BASE + live.icon };
  return { id, name: \`#\${id}\`, icon: '', iconUrl: '' };
}

/**
 * 把 OpenDota /constants/items 的返回（数组或按内部名分组的对象）整理成 id -> { name, icon }。
 * 这是内置表没有收录的装备（通常是新版本新增）的兜底来源。
 */
export function parseItemCatalog(raw) {
  const map = new Map();
  const list = Array.isArray(raw) ? Object.values(raw) : raw && typeof raw === 'object' ? Object.values(raw) : [];
  for (const item of list) {
    const id = Number(item && item.id);
    if (!id) continue;
    map.set(id, { name: String(item.dname || item.localized_name || item.key || \`#\${id}\`).trim(), icon: iconFile(item.img) });
  }
  return map;
}
`);

console.log(`  chinese names: ${rows.length - english.length}   english fallback: ${english.length}   icons left empty (missing on CDN): ${dropped}`);
if (english.length) console.log('  english fallback: ' + english.map((r) => r.key).join(', '));
