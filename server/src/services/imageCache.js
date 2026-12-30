import crypto from 'node:crypto';
import fs from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { HERO_SLUG_MAP } from '../constants/dotaMeta.js';
import { ITEM_ICON_BASE, ITEM_TABLE } from '../constants/itemTable.js';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const CACHE_DIR = path.resolve(__dirname, '../../data/img-cache');

const MAX_CACHE_BYTES = 128 * 1024 * 1024;
const MAX_FILE_BYTES = 4 * 1024 * 1024;
const MAX_CONCURRENT = 6;
const FETCH_TIMEOUT_MS = 6_000;

export const STEAM_MIRRORS = [
  'cdn.cloudflare.steamstatic.com',
  'cdn.akamai.steamstatic.com',
  'cdn.fastly.steamstatic.com',
  'cdn.steamstatic.com'
];

export const ALLOWED_IMAGE_HOSTS = new Set([
  ...STEAM_MIRRORS,
  'avatars.steamstatic.com',
  'avatars.akamai.steamstatic.com',
  'steamcdn-a.akamaihd.net',
  'community.cloudflare.steamstatic.com',
  'www.dota2.com.cn'
]);

let preferredSteamHost = null;
let dirReady = false;
let activeDownloads = 0;
const waitQueue = [];
const inFlight = new Map();
let prefetchState = { prefetching: false, done: 0, total: 0 };
let prefetchPromise = null;

async function ensureDir() {
  if (dirReady) return;
  await fs.mkdir(CACHE_DIR, { recursive: true });
  dirReady = true;
}

export function isAllowedImageUrl(raw) {
  if (typeof raw !== 'string' || !raw.trim()) return false;
  try {
    const u = new URL(raw);
    if (u.protocol !== 'https:') return false;
    if (u.username || u.password) return false;
    return ALLOWED_IMAGE_HOSTS.has(u.hostname.toLowerCase());
  } catch {
    return false;
  }
}

export function detectImageContentType(buf) {
  if (!buf || buf.length < 12) return null;
  if (buf[0] === 0x89 && buf[1] === 0x50 && buf[2] === 0x4e && buf[3] === 0x47) return 'image/png';
  if (buf[0] === 0xff && buf[1] === 0xd8 && buf[2] === 0xff) return 'image/jpeg';
  if (buf[0] === 0x47 && buf[1] === 0x49 && buf[2] === 0x46 && buf[3] === 0x38) return 'image/gif';
  if (
    buf[0] === 0x52 && buf[1] === 0x49 && buf[2] === 0x46 && buf[3] === 0x46 &&
    buf[8] === 0x57 && buf[9] === 0x45 && buf[10] === 0x42 && buf[11] === 0x50
  ) return 'image/webp';
  return null;
}

export function candidateUrls(rawUrl, prefHost = preferredSteamHost) {
  let u;
  try {
    u = new URL(rawUrl);
  } catch {
    return [rawUrl];
  }
  const host = u.hostname.toLowerCase();
  if (!STEAM_MIRRORS.includes(host)) return [rawUrl];

  const hosts = [];
  const pref = typeof prefHost === 'string' ? prefHost.toLowerCase() : '';
  if (pref && STEAM_MIRRORS.includes(pref)) hosts.push(pref);
  if (!hosts.includes(host)) hosts.push(host);
  for (const m of STEAM_MIRRORS) {
    if (!hosts.includes(m)) hosts.push(m);
  }

  const out = hosts.map((h) => {
    const c = new URL(u.toString());
    c.hostname = h;
    return c.toString();
  });

  let cnFallback = null;
  if (u.pathname.startsWith('/apps/dota2/images/dota_react/heroes/') && u.pathname.endsWith('.png')) {
    const slug = path.posix.basename(u.pathname, '.png');
    cnFallback = `https://www.dota2.com.cn/images/heroes/${slug}_hphover.png`;
  } else if (u.pathname.startsWith('/apps/dota2/images/dota_react/items/') && u.pathname.endsWith('.png')) {
    const name = path.posix.basename(u.pathname, '.png');
    cnFallback = `https://www.dota2.com.cn/images/items/${name}_lg.png`;
  }
  if (cnFallback) {
    out.splice(Math.min(2, out.length), 0, cnFallback);
  }
  return out;
}

function filePathFor(url) {
  const hash = crypto.createHash('sha256').update(url).digest('hex');
  return path.join(CACHE_DIR, `${hash}.img`);
}

function acquireSlot() {
  if (activeDownloads < MAX_CONCURRENT) {
    activeDownloads += 1;
    return Promise.resolve();
  }
  return new Promise((resolve) => waitQueue.push(resolve));
}

function releaseSlot() {
  if (waitQueue.length > 0) {
    const next = waitQueue.shift();
    next();
  } else {
    activeDownloads = Math.max(0, activeDownloads - 1);
  }
}

async function readDisk(file) {
  try {
    const buf = await fs.readFile(file);
    const contentType = detectImageContentType(buf);
    if (!contentType) {
      await fs.unlink(file).catch(() => {});
      return null;
    }
    // 每天最多刷新一次修改时间，用于 LRU 淘汰
    const stat = await fs.stat(file).catch(() => null);
    if (stat && Date.now() - stat.mtimeMs > 86_400_000) {
      const now = new Date();
      fs.utimes(file, now, now).catch(() => {});
    }
    return { buffer: buf, contentType, hit: true };
  } catch {
    return null;
  }
}

async function trimIfNeeded() {
  try {
    const entries = await fs.readdir(CACHE_DIR);
    const files = [];
    let total = 0;
    for (const name of entries) {
      if (!name.endsWith('.img')) continue;
      const full = path.join(CACHE_DIR, name);
      const st = await fs.stat(full).catch(() => null);
      if (!st || !st.isFile()) continue;
      total += st.size;
      files.push({ full, size: st.size, mtimeMs: st.mtimeMs });
    }
    if (total <= MAX_CACHE_BYTES) return;
    const target = MAX_CACHE_BYTES * 0.75;
    files.sort((a, b) => a.mtimeMs - b.mtimeMs);
    for (const f of files) {
      if (total <= target) break;
      await fs.unlink(f.full).catch(() => {});
      total -= f.size;
    }
  } catch {}
}

async function downloadAndStore(url, file) {
  await acquireSlot();
  try {
    const candidates = candidateUrls(url);
    const isSingle = candidates.length === 1;
    const maxAttempts = isSingle ? 2 : candidates.length;
    for (let i = 0; i < maxAttempts; i++) {
      const target = candidates[isSingle ? 0 : i];
      try {
        const res = await fetch(target, {
          headers: { 'User-Agent': 'Mozilla/5.0 D2PulseImageCache/1.0' },
          signal: AbortSignal.timeout(FETCH_TIMEOUT_MS)
        });
        if (!res.ok) continue;
        const lenHeader = Number(res.headers.get('content-length') || 0);
        if (lenHeader > MAX_FILE_BYTES) continue;
        const arr = await res.arrayBuffer();
        const buf = Buffer.from(arr);
        if (!buf.length || buf.length > MAX_FILE_BYTES) continue;
        const contentType = detectImageContentType(buf);
        if (!contentType) continue;
        const tmp = `${file}.${process.pid}.${Date.now()}.tmp`;
        await fs.writeFile(tmp, buf);
        await fs.rename(tmp, file);
        const hitHost = new URL(target).hostname.toLowerCase();
        if (STEAM_MIRRORS.includes(hitHost)) preferredSteamHost = hitHost;
        trimIfNeeded().catch(() => {});
        return { buffer: buf, contentType, hit: false };
      } catch {
        continue;
      }
    }
    return null;
  } finally {
    releaseSlot();
  }
}

export async function getCachedImage(url) {
  if (!isAllowedImageUrl(url)) return null;
  await ensureDir();
  const file = filePathFor(url);
  const disk = await readDisk(file);
  if (disk) return disk;

  if (inFlight.has(url)) return inFlight.get(url);
  const p = downloadAndStore(url, file).finally(() => {
    inFlight.delete(url);
  });
  inFlight.set(url, p);
  return p;
}

export function allStaticIconUrls() {
  const seen = new Set();
  const urls = [];
  for (const id of Object.keys(HERO_SLUG_MAP).map(Number).sort((a, b) => a - b)) {
    const slug = HERO_SLUG_MAP[id];
    if (!slug) continue;
    const u = `https://cdn.cloudflare.steamstatic.com/apps/dota2/images/dota_react/heroes/${slug}.png`;
    if (!seen.has(u)) { seen.add(u); urls.push(u); }
  }
  for (const id of Object.keys(ITEM_TABLE).map(Number).sort((a, b) => a - b)) {
    const item = ITEM_TABLE[id];
    if (!item || !item.icon) continue;
    const u = `${ITEM_ICON_BASE}${item.icon}`;
    if (!seen.has(u)) { seen.add(u); urls.push(u); }
  }
  return urls;
}

export async function getImageCacheStats() {
  await ensureDir();
  let files = 0;
  let bytes = 0;
  try {
    const entries = await fs.readdir(CACHE_DIR);
    for (const name of entries) {
      if (!name.endsWith('.img')) continue;
      const st = await fs.stat(path.join(CACHE_DIR, name)).catch(() => null);
      if (st && st.isFile()) {
        files += 1;
        bytes += st.size;
      }
    }
  } catch {}
  return { files, bytes, ...prefetchState };
}

export async function clearImageCache() {
  await ensureDir();
  let clearedFiles = 0;
  let clearedBytes = 0;
  try {
    const entries = await fs.readdir(CACHE_DIR);
    for (const name of entries) {
      if (!name.endsWith('.img') && !name.endsWith('.tmp')) continue;
      const full = path.join(CACHE_DIR, name);
      const st = await fs.stat(full).catch(() => null);
      if (st && st.isFile()) {
        await fs.unlink(full).catch(() => {});
        if (name.endsWith('.img')) {
          clearedFiles += 1;
          clearedBytes += st.size;
        }
      }
    }
  } catch {}
  return { clearedFiles, clearedBytes };
}

export async function prefetchStaticImages(urls = allStaticIconUrls()) {
  if (prefetchPromise) return getImageCacheStats();
  await ensureDir();
  const missing = [];
  for (const url of urls) {
    if (!isAllowedImageUrl(url)) continue;
    const file = filePathFor(url);
    const exists = await fs.access(file).then(() => true, () => false);
    if (!exists) missing.push(url);
  }
  if (!missing.length) {
    prefetchState = { prefetching: false, done: 0, total: 0 };
    return getImageCacheStats();
  }
  prefetchState = { prefetching: true, done: 0, total: missing.length };
  let idx = 0;
  const worker = async () => {
    while (idx < missing.length) {
      const url = missing[idx++];
      try {
        await getCachedImage(url);
      } catch {}
      prefetchState.done += 1;
    }
  };
  prefetchPromise = Promise.all(Array.from({ length: Math.min(3, missing.length) }, worker))
    .finally(() => {
      prefetchState.prefetching = false;
      prefetchPromise = null;
    });
  return getImageCacheStats();
}
