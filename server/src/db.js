import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { DatabaseSync } from 'node:sqlite';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const DATA_DIR = path.resolve(__dirname, '../data');
if (!fs.existsSync(DATA_DIR)) {
  fs.mkdirSync(DATA_DIR, { recursive: true });
}

const DB_PATH = process.env.D2PULSE_DB_PATH || path.join(DATA_DIR, 'd2pulse.db');
export const db = new DatabaseSync(DB_PATH);

db.exec(`
  PRAGMA journal_mode = WAL;

  CREATE TABLE IF NOT EXISTS bound_accounts (
    user_id TEXT NOT NULL,
    account_id TEXT NOT NULL,
    alias TEXT DEFAULT '主号',
    is_primary INTEGER DEFAULT 0,
    manual_mmr INTEGER,
    mmr_updated_at INTEGER,
    sort_order INTEGER DEFAULT 0,
    created_at INTEGER NOT NULL,
    PRIMARY KEY (user_id, account_id)
  );

  CREATE TABLE IF NOT EXISTS relations (
    user_id TEXT NOT NULL,
    target_account_id TEXT NOT NULL,
    relation_type TEXT NOT NULL, -- 'FRIEND' | 'BLACKLIST'
    remark TEXT DEFAULT '',
    tag TEXT DEFAULT '',
    created_at INTEGER NOT NULL,
    PRIMARY KEY (user_id, target_account_id, relation_type)
  );

  CREATE TABLE IF NOT EXISTS view_history (
    user_id TEXT NOT NULL,
    target_account_id TEXT NOT NULL,
    persona_name TEXT DEFAULT '',
    avatar_url TEXT DEFAULT '',
    rank_short TEXT DEFAULT '',
    viewed_at INTEGER NOT NULL,
    PRIMARY KEY (user_id, target_account_id)
  );

  CREATE TABLE IF NOT EXISTS match_cache (
    match_id TEXT PRIMARY KEY,
    payload_json TEXT NOT NULL,
    cached_at INTEGER NOT NULL
  );

  -- OpenDota 接口响应的磁盘缓存：进程重启后仍可先返回旧数据，再后台刷新
  CREATE TABLE IF NOT EXISTS api_cache (
    cache_key TEXT PRIMARY KEY,
    payload_json TEXT NOT NULL,
    saved_at INTEGER NOT NULL
  );

  -- 用户自己的设置（按 x-user-id 存）：目前只有 Steam Web API Key（查看物品库存用）
  CREATE TABLE IF NOT EXISTS user_settings (
    user_id TEXT PRIMARY KEY,
    steam_api_key TEXT DEFAULT '',
    updated_at INTEGER NOT NULL
  );
`);

// ---- User settings ----
export function getSteamApiKey(userId) {
  const row = db.prepare('SELECT steam_api_key AS k FROM user_settings WHERE user_id = ?').get(userId);
  return row ? String(row.k || '') : '';
}

export function setSteamApiKey(userId, key) {
  db.prepare(`
    INSERT INTO user_settings (user_id, steam_api_key, updated_at) VALUES (?, ?, ?)
    ON CONFLICT(user_id) DO UPDATE SET steam_api_key = excluded.steam_api_key, updated_at = excluded.updated_at
  `).run(userId, String(key || ''), Date.now());
}

// ---- Bound Accounts ----
export function listBoundAccounts(userId) {
  return db.prepare(`
    SELECT account_id AS accountId, alias, is_primary AS isPrimary,
           manual_mmr AS manualMmr, mmr_updated_at AS mmrUpdatedAt,
           sort_order AS sortOrder, created_at AS createdAt
    FROM bound_accounts
    WHERE user_id = ?
    ORDER BY is_primary DESC, sort_order ASC, created_at ASC
  `).all(userId).map(r => ({ ...r, isPrimary: Boolean(r.isPrimary) }));
}

export function getBoundAccount(userId, accountId) {
  const row = db.prepare(`
    SELECT account_id AS accountId, alias, is_primary AS isPrimary,
           manual_mmr AS manualMmr, mmr_updated_at AS mmrUpdatedAt
    FROM bound_accounts
    WHERE user_id = ? AND account_id = ?
  `).get(userId, accountId);
  return row ? { ...row, isPrimary: Boolean(row.isPrimary) } : null;
}

export function upsertBoundAccount(userId, { accountId, alias = '小号', isPrimary = false, manualMmr = null }) {
  const existing = listBoundAccounts(userId);
  const shouldBePrimary = isPrimary || existing.length === 0 ? 1 : 0;
  if (shouldBePrimary) {
    db.prepare(`UPDATE bound_accounts SET is_primary = 0 WHERE user_id = ?`).run(userId);
  }
  const now = Date.now();
  db.prepare(`
    INSERT INTO bound_accounts (user_id, account_id, alias, is_primary, manual_mmr, mmr_updated_at, sort_order, created_at)
    VALUES (?, ?, ?, ?, ?, ?, ?, ?)
    ON CONFLICT(user_id, account_id) DO UPDATE SET
      alias = excluded.alias,
      is_primary = CASE WHEN excluded.is_primary = 1 THEN 1 ELSE bound_accounts.is_primary END,
      manual_mmr = COALESCE(excluded.manual_mmr, bound_accounts.manual_mmr)
  `).run(userId, accountId, alias, shouldBePrimary, manualMmr, manualMmr != null ? now : null, existing.length, now);
  return listBoundAccounts(userId);
}

export function updateBoundAccount(userId, accountId, patch = {}) {
  const cur = getBoundAccount(userId, accountId);
  if (!cur) return null;
  if (patch.isPrimary) {
    db.prepare(`UPDATE bound_accounts SET is_primary = 0 WHERE user_id = ?`).run(userId);
    db.prepare(`UPDATE bound_accounts SET is_primary = 1 WHERE user_id = ? AND account_id = ?`).run(userId, accountId);
  }
  if (patch.alias !== undefined) {
    db.prepare(`UPDATE bound_accounts SET alias = ? WHERE user_id = ? AND account_id = ?`).run(String(patch.alias), userId, accountId);
  }
  if (patch.manualMmr !== undefined) {
    const mmr = patch.manualMmr === null ? null : Number(patch.manualMmr);
    db.prepare(`UPDATE bound_accounts SET manual_mmr = ?, mmr_updated_at = ? WHERE user_id = ? AND account_id = ?`)
      .run(mmr, Date.now(), userId, accountId);
  }
  return getBoundAccount(userId, accountId);
}

export function deleteBoundAccount(userId, accountId) {
  db.prepare(`DELETE FROM bound_accounts WHERE user_id = ? AND account_id = ?`).run(userId, accountId);
  const remaining = listBoundAccounts(userId);
  if (remaining.length > 0 && !remaining.some(a => a.isPrimary)) {
    db.prepare(`UPDATE bound_accounts SET is_primary = 1 WHERE user_id = ? AND account_id = ?`).run(userId, remaining[0].accountId);
  }
  return listBoundAccounts(userId);
}

// ---- Relations (FRIEND / BLACKLIST) ----
export function listRelations(userId, type) {
  return db.prepare(`
    SELECT target_account_id AS accountId, relation_type AS type,
           remark, tag, created_at AS createdAt
    FROM relations
    WHERE user_id = ? AND relation_type = ?
    ORDER BY created_at DESC
  `).all(userId, type);
}

export function getRelation(userId, accountId, type) {
  return db.prepare(`
    SELECT target_account_id AS accountId, relation_type AS type, remark, tag, created_at AS createdAt
    FROM relations
    WHERE user_id = ? AND target_account_id = ? AND relation_type = ?
  `).get(userId, accountId, type) || null;
}

export function upsertRelation(userId, { accountId, type, remark = '', tag = '' }) {
  db.prepare(`
    INSERT INTO relations (user_id, target_account_id, relation_type, remark, tag, created_at)
    VALUES (?, ?, ?, ?, ?, ?)
    ON CONFLICT(user_id, target_account_id, relation_type) DO UPDATE SET
      remark = excluded.remark,
      tag = excluded.tag
  `).run(userId, accountId, type, remark, tag, Date.now());
  return listRelations(userId, type);
}

export function deleteRelation(userId, accountId, type) {
  db.prepare(`DELETE FROM relations WHERE user_id = ? AND target_account_id = ? AND relation_type = ?`)
    .run(userId, accountId, type);
  return listRelations(userId, type);
}

// ---- View History ----
export function recordViewHistory(userId, { accountId, personaName, avatarUrl, rankShort }) {
  db.prepare(`
    INSERT INTO view_history (user_id, target_account_id, persona_name, avatar_url, rank_short, viewed_at)
    VALUES (?, ?, ?, ?, ?, ?)
    ON CONFLICT(user_id, target_account_id) DO UPDATE SET
      persona_name = excluded.persona_name,
      avatar_url = excluded.avatar_url,
      rank_short = excluded.rank_short,
      viewed_at = excluded.viewed_at
  `).run(userId, accountId, personaName || '', avatarUrl || '', rankShort || '', Date.now());
}

export function listViewHistory(userId, limit = 10) {
  return db.prepare(`
    SELECT target_account_id AS accountId, persona_name AS personaName,
           avatar_url AS avatarUrl, rank_short AS rankShort, viewed_at AS viewedAt
    FROM view_history
    WHERE user_id = ?
    ORDER BY viewed_at DESC
    LIMIT ?
  `).all(userId, limit);
}

// ---- Match Detail Persistent Cache ----
// 对局结果不会变，缓存长期有效；recent=true 表示对局刚结束不久（OpenDota 可能在几分钟后才补齐部分字段），
// 路由据此在命中缓存时后台补拉一次
export function getCachedMatch(matchId) {
  const row = db.prepare(`SELECT payload_json, cached_at FROM match_cache WHERE match_id = ?`).get(String(matchId));
  if (!row) return null;
  try {
    return { payload: JSON.parse(row.payload_json), cachedAt: Number(row.cached_at) || 0 };
  } catch {
    return null;
  }
}

export function saveCachedMatch(matchId, formatted, recent = false) {
  db.prepare(`
    INSERT INTO match_cache (match_id, payload_json, cached_at)
    VALUES (?, ?, ?)
    ON CONFLICT(match_id) DO UPDATE SET payload_json = excluded.payload_json, cached_at = excluded.cached_at
  `).run(String(matchId), JSON.stringify({ ...formatted, recent: Boolean(recent) }), Date.now());
}

// ---- OpenDota Response Persistent Cache ----
const apiCacheGetStmt = db.prepare(`SELECT payload_json, saved_at FROM api_cache WHERE cache_key = ?`);
const apiCacheSetStmt = db.prepare(`
  INSERT INTO api_cache (cache_key, payload_json, saved_at)
  VALUES (?, ?, ?)
  ON CONFLICT(cache_key) DO UPDATE SET payload_json = excluded.payload_json, saved_at = excluded.saved_at
`);
let apiCacheWrites = 0;
const API_CACHE_MAX_ROWS = 3000;

export function getApiCache(cacheKey) {
  try {
    const row = apiCacheGetStmt.get(cacheKey);
    if (!row) return null;
    return { value: JSON.parse(row.payload_json), savedAt: Number(row.saved_at) || 0 };
  } catch {
    return null;
  }
}

export function setApiCache(cacheKey, value) {
  try {
    apiCacheSetStmt.run(cacheKey, JSON.stringify(value), Date.now());
    // 每隔若干次写入清理一次，只保留最近写入的 N 条
    if (++apiCacheWrites % 50 === 0) pruneApiCache();
  } catch {
    // 单条写入失败（例如内容过大）不影响接口返回
  }
}

export function deleteApiCacheByPrefix(prefix) {
  const escaped = String(prefix).replace(/[\\%_]/g, ch => `\\${ch}`);
  db.prepare(`DELETE FROM api_cache WHERE cache_key LIKE ? ESCAPE '\\'`).run(`${escaped}%`);
}

export function pruneApiCache(maxRows = API_CACHE_MAX_ROWS) {
  db.exec(
    `DELETE FROM api_cache WHERE cache_key IN (SELECT cache_key FROM api_cache ORDER BY saved_at DESC LIMIT -1 OFFSET ${Number(maxRows) | 0})`
  );
}
