// Replace with your deployed HTTPS domain in production (e.g. https://d2.yourdomain.com)
const BASE_URL = 'http://127.0.0.1:3100';

// ==================== 本地接口缓存（wx Storage，stale-while-revalidate） ====================
// 命中时先把缓存画出来（秒开），再后台向服务端校验最新数据；断网时至少还能看缓存。
const CACHE_PREFIX = 'd2pulse_cache:';
let cacheWrites = 0;

function getUserId() {
  return wx.getStorageSync('d2pulse_uid') || 'wx_local_user';
}

function cacheKeys() {
  try {
    return wx.getStorageInfoSync().keys.filter((k) => k.indexOf(CACHE_PREFIX) === 0);
  } catch (e) {
    return [];
  }
}

function cacheClear() {
  cacheKeys().forEach((k) => {
    try { wx.removeStorageSync(k); } catch (e) {}
  });
}

// 缓存条目过多时淘汰最旧的一半
function trimCache() {
  const keys = cacheKeys();
  if (keys.length < 150) return;
  const entries = keys.map((k) => {
    let savedAt = 0;
    try { savedAt = (wx.getStorageSync(k) || {}).t || 0; } catch (e) {}
    return { k, savedAt };
  }).sort((a, b) => a.savedAt - b.savedAt);
  entries.slice(0, Math.ceil(entries.length / 2)).forEach((e) => {
    try { wx.removeStorageSync(e.k); } catch (e2) {}
  });
}

function writeCache(path, data) {
  const key = CACHE_PREFIX + path;
  const value = { t: Date.now(), d: data };
  try {
    wx.setStorageSync(key, value);
  } catch (e) {
    // 存储空间不足：清掉旧缓存后重试一次，仍失败就放弃（不影响正常使用）
    cacheClear();
    try { wx.setStorageSync(key, value); } catch (e2) {}
    return;
  }
  if (++cacheWrites % 25 === 0) trimCache();
}

// 与服务端 formatRelativeTime 保持一致。"xx前"必须按当前时间算，不能跟着缓存的数据一起存起来。
function relativeTime(unixSec) {
  const sec = Number(unixSec) || 0;
  if (!sec) return '';
  const diff = Math.max(0, Math.floor(Date.now() / 1000) - sec);
  if (diff < 3600) return Math.max(1, Math.floor(diff / 60)) + '分钟前';
  if (diff < 86400) return Math.floor(diff / 3600) + '小时前';
  const days = Math.floor(diff / 86400);
  if (days < 30) return days + '天前';
  return Math.floor(days / 30) + '月前';
}

function rawRequest(method, path, data) {
  const header = { 'x-user-id': getUserId() };
  if (data !== undefined) {
    header['Content-Type'] = 'application/json';
  }
  return new Promise((resolve, reject) => {
    wx.request({
      url: `${BASE_URL}${path}`,
      method,
      data,
      header,
      timeout: 15000,
      success(res) {
        if (res.statusCode >= 200 && res.statusCode < 300) {
          resolve(res);
        } else {
          const msg = (res.data && res.data.error) || `请求失败 (${res.statusCode})`;
          reject(new Error(msg));
        }
      },
      fail(err) {
        reject(new Error(err.errMsg || '网络请求失败，请检查后端服务是否启动'));
      }
    });
  });
}

// options.keepCache：写操作成功后保留本地缓存（后台自动刷新用，避免下次打开没有缓存可秒开）
function request(method, path, data, options) {
  const keepCache = Boolean(options && options.keepCache);
  return rawRequest(method, path, data).then((res) => {
    // 写操作成功后本地缓存一律作废，避免刷新时先闪出变动前的旧状态
    if (method !== 'GET' && !keepCache) cacheClear();
    return res.data;
  });
}

// 同步读取本地缓存里的接口数据；没有返回 null
function peekCache(path) {
  try {
    const entry = wx.getStorageSync(CACHE_PREFIX + path);
    return entry && entry.d !== undefined ? entry.d : null;
  } catch (e) {
    return null;
  }
}

// 丢掉某一个接口的本地缓存（例如换了 Steam Key 之后，之前缓存的库存可能来自旧 Key）。
// 写操作默认会清掉全部缓存；只影响个别接口的改动走这里，别的页面还能秒开
function cacheDrop(path) {
  try { wx.removeStorageSync(CACHE_PREFIX + path); } catch (e) {}
}

// ==================== "正在显示过期缓存"标记 ====================
// 刷新失败、而页面正显示该接口的本地缓存时记下缓存时间（键 = 接口路径），页面据此在顶部给出提示。
const stalePaths = {};

// 某个接口是否"刷新失败、正在显示本地缓存"；是的话返回缓存时间（毫秒），否则 0
function staleSince(path) {
  return stalePaths[path] || 0;
}

// 一组接口里最早的"正在显示的过期缓存"时间；都正常时为 0
function staleSinceAny(paths) {
  const times = (paths || []).map(staleSince).filter(Boolean);
  return times.length ? Math.min.apply(null, times) : 0;
}

// 某个前缀下（例如某个玩家的全部接口）最早的"正在显示的过期缓存"时间；都正常时为 0。
// 页面只关心自己用到的接口：别的页面留下的失败标记与这里无关。
function staleSincePrefix(prefix) {
  return staleSinceAny(Object.keys(stalePaths).filter((p) => p.indexOf(prefix) === 0));
}

// 向服务端校验最新数据：有变化才回写缓存并回调 apply；
// 服务端若在后台刷新（响应头 x-cache: stale），稍后再取一次。
// options.force：请求时带 force=1（例如对局详情的下拉刷新），缓存仍然记在 path 名下
async function revalidate(path, apply, options) {
  const stable = (obj) => JSON.stringify(obj, (k, v) => (k === 'fromCache' ? undefined : v));
  const hit = peekCache(path);
  let raw = hit ? stable(hit) : null;
  const requestPath = options && options.force ? `${path}${path.indexOf('?') >= 0 ? '&' : '?'}force=1` : path;
  delete stalePaths[path];
  for (let attempt = 0; attempt < 3; attempt++) {
    let res;
    try {
      res = await rawRequest('GET', requestPath);
    } catch (e) {
      if (hit) stalePaths[path] = hit.t || Date.now();
      throw e;
    }
    const next = stable(res.data);
    if (next !== raw) {
      raw = next;
      writeCache(path, res.data);
      apply(res.data);
    }
    const headers = res.header || {};
    const stale = headers['x-cache'] || headers['X-Cache'] || '';
    if (String(stale).toLowerCase() !== 'stale' || attempt === 2) return;
    await new Promise((resolve) => setTimeout(resolve, 1500 * (attempt + 1)));
  }
}

// ==================== 自动刷新 ====================
// 打完对局后，OpenDota 通常要收到一次刷新请求才会尽快解析。对已绑定的账号，每 10 分钟最多自动触发一次。
const AUTO_REFRESH_KEY = 'd2pulse_last_auto_refresh';
const AUTO_REFRESH_INTERVAL_MS = 10 * 60 * 1000;
let autoRefreshPromise = null;

// resolve 为 true 表示这次真的触发了刷新（OpenDota 解析需要几秒，调用方应稍后再拉一次数据）
function autoRefreshAccounts(accounts) {
  if (!accounts || !accounts.length) return Promise.resolve(false);
  const last = Number(wx.getStorageSync(AUTO_REFRESH_KEY)) || 0;
  if (Date.now() - last < AUTO_REFRESH_INTERVAL_MS) return Promise.resolve(false);
  if (autoRefreshPromise) return autoRefreshPromise;
  wx.setStorageSync(AUTO_REFRESH_KEY, Date.now());
  autoRefreshPromise = Promise.all(accounts.map((a) => (
    request('POST', `/api/players/${a.accountId}/refresh`, {}, { keepCache: true })
      .then((d) => Boolean(d && d.skipped))
      .catch(() => 'failed')
  ))).then((results) => {
    autoRefreshPromise = null;
    if (results.every((r) => r === 'failed')) {
      // 一个都没成功（例如断网）：不占用这次额度
      wx.removeStorageSync(AUTO_REFRESH_KEY);
      return false;
    }
    // 服务端对每个账号都回答"刚刚刷新过"时，不必再拉一次
    return !results.every((r) => r === true);
  });
  return autoRefreshPromise;
}

// ==================== 数据备份与恢复 ====================
// 四端共用的备份格式：{ app, schema, exportedAt, accounts, relations }。导入是合并，不覆盖现有数据。
const BACKUP_FILE = `${wx.env.USER_DATA_PATH}/d2pulse-backup.json`;

// 解析并校验备份内容；不是 D2Pulse 备份时抛出带中文说明的 Error
function parseBackup(text) {
  let data;
  try {
    data = JSON.parse(text);
  } catch (e) {
    throw new Error('备份内容无法解析，请确认是 D2Pulse 导出的 JSON');
  }
  if (!data || data.app !== 'D2Pulse' || !Array.isArray(data.accounts) || !Array.isArray(data.relations)) {
    throw new Error('这不是 D2Pulse 的备份');
  }
  if (!data.accounts.length && !data.relations.length) {
    throw new Error('备份里没有可导入的数据');
  }
  return { accounts: data.accounts, relations: data.relations };
}

// 导出：备份内容写入剪贴板（各端通用），同时存成文件备用
function exportBackup() {
  return request('GET', '/api/data/export').then((data) => {
    const text = JSON.stringify(data, null, 2);
    try {
      wx.getFileSystemManager().writeFileSync(BACKUP_FILE, text, 'utf8');
    } catch (e) {
      // 文件写不了不影响使用：剪贴板里的内容已经足够恢复
    }
    return new Promise((resolve, reject) => {
      wx.setClipboardData({
        data: text,
        success: () => resolve({ accounts: data.accounts.length, relations: data.relations.length, filePath: BACKUP_FILE }),
        fail: () => reject(new Error('复制到剪贴板失败，请重试'))
      });
    });
  });
}

// 从聊天记录里选一个备份文件，返回文件内容
function chooseBackupFile() {
  return new Promise((resolve, reject) => {
    wx.chooseMessageFile({
      count: 1,
      type: 'file',
      extension: ['json'],
      success(res) {
        const file = res.tempFiles && res.tempFiles[0];
        if (!file) {
          reject(new Error('没有选择文件'));
          return;
        }
        try {
          resolve(wx.getFileSystemManager().readFileSync(file.path, 'utf8'));
        } catch (e) {
          reject(new Error('备份文件读取失败'));
        }
      },
      fail() {
        reject(new Error('已取消'));
      }
    });
  });
}

function readClipboard() {
  return new Promise((resolve, reject) => {
    wx.getClipboardData({
      success: (res) => resolve(res.data || ''),
      fail: () => reject(new Error('剪贴板读取失败'))
    });
  });
}

// backup：parseBackup 的返回值（{ accounts, relations }）；服务端按"合并"处理
function importBackup(backup) {
  return request('POST', '/api/data/import', { accounts: backup.accounts, relations: backup.relations });
}

// 当前连胜 / 连败：从最近一场往回数，连续 2 场起才算
function currentStreak(matches) {
  const list = matches || [];
  if (!list.length) return null;
  const win = Boolean(list[0].win);
  let n = 1;
  while (n < list.length && Boolean(list[n].win) === win) n++;
  return n >= 2 ? { count: n, win, text: `${n} ${win ? '连胜' : '连败'}` } : null;
}

// 对局列表（新→旧）里的连胜 / 连败标记：一段连续同结果的最新那一场标上 "N 连胜 / N 连败"（2 场起）
function matchStreakMap(matches) {
  const list = matches || [];
  const out = {};
  let i = 0;
  while (i < list.length) {
    const win = Boolean(list[i].win);
    let n = 1;
    while (i + n < list.length && Boolean(list[i + n].win) === win) n++;
    if (n >= 2) out[list[i].matchId] = { count: n, win, text: `${n} ${win ? '连胜' : '连败'}` };
    i += n;
  }
  return out;
}

module.exports = {
  BASE_URL,
  currentStreak,
  matchStreakMap,
  get: (path) => request('GET', path),
  post: (path, data, options) => request('POST', path, data, options),
  put: (path, data, options) => request('PUT', path, data, options),
  patch: (path, data) => request('PATCH', path, data),
  del: (path) => request('DELETE', path),
  peekCache,
  cacheDrop,
  revalidate,
  cacheClear,
  relativeTime,
  staleSince,
  staleSinceAny,
  staleSincePrefix,
  autoRefreshAccounts,
  parseBackup,
  exportBackup,
  chooseBackupFile,
  readClipboard,
  importBackup
};
