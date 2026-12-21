// 职业选手榜的缓存与兜底：内存 → 磁盘 → 内置快照，超过一天后在后台重新同步，不挡请求。
// 榜单怎么算见 proSceneCore.js。
import { odGet } from './opendota.js';
import { apiCache } from './cache.js';
import { getApiCache, setApiCache } from '../db.js';
import { PRO_SCENE_SNAPSHOT } from '../constants/proSceneSnapshot.js';
import { fetchProScene } from './proSceneCore.js';

const CACHE_KEY = 'od:proScene';
const TTL_MS = 24 * 3600 * 1000;
// 磁盘上的旧榜单最多兜底这么久；更久就宁可只用内置快照
const MAX_STALE_MS = 7 * 24 * 3600 * 1000;
// 同步失败后这么久内不再重试，免得 OpenDota 一直不通时每次请求都去撞
const FAILED_COOLDOWN_MS = 10 * 60 * 1000;
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

let syncing = null;
let lastFailedAt = 0;

// 向 OpenDota 重新同步一次（平时约 25 个请求，休赛期几十个）。persist：是否落盘，生成快照的脚本用不到数据库
export function buildProScene({ persist = true } = {}) {
  const opts = (path) => ({ persist, force: true, timeoutMs: path === '/proPlayers' ? 60_000 : 20_000 });
  // 请求要一个一个发并留出间隔，避开 OpenDota 每分钟 60 次的限制；撞上限流就等一分钟再试一次
  const get = async (path) => {
    await sleep(1100);
    try {
      return await odGet(path, {}, TTL_MS, opts(path));
    } catch (err) {
      if (err.statusCode !== 429) throw err;
      await sleep(65_000);
      return odGet(path, {}, TTL_MS, opts(path));
    }
  };
  return fetchProScene(get);
}

function syncInBackground() {
  if (syncing) return syncing;
  if (Date.now() - lastFailedAt < FAILED_COOLDOWN_MS) return Promise.resolve(null);
  syncing = buildProScene()
    .then((scene) => {
      apiCache.set(CACHE_KEY, scene, TTL_MS);
      setApiCache(CACHE_KEY, scene);
      console.log(`[proScene] 已同步职业选手榜：${scene.teams.length} 支队 / ${scene.total} 人`);
    })
    .catch((err) => {
      lastFailedAt = Date.now();
      console.warn(`[proScene] 同步职业选手榜失败：${err.message}`);
    })
    .finally(() => { syncing = null; });
  return syncing;
}

const usable = (scene) => Boolean(scene) && Array.isArray(scene.teams) && scene.teams.length > 0;

// 返回 { scene, stale }。stale 表示数据已超过一天、后台正在同步，客户端应稍后再取一次；完全没有数据时返回 null
export async function getProScene() {
  const fresh = apiCache.get(CACHE_KEY);
  if (usable(fresh)) return { scene: fresh, stale: false };

  const disk = getApiCache(CACHE_KEY);
  if (usable(disk?.value) && Date.now() - disk.savedAt < MAX_STALE_MS) {
    const stale = Date.now() - disk.savedAt >= TTL_MS;
    if (stale) syncInBackground();
    return { scene: disk.value, stale };
  }

  if (usable(PRO_SCENE_SNAPSHOT)) {
    syncInBackground();
    return { scene: PRO_SCENE_SNAPSHOT, stale: true };
  }

  // 一份兜底数据都没有（只在快照被删掉时会发生）：等第一次同步，最多 50 秒
  await Promise.race([syncInBackground(), new Promise((resolve) => setTimeout(resolve, 50_000))]);
  const built = apiCache.get(CACHE_KEY);
  return usable(built) ? { scene: built, stale: false } : null;
}
