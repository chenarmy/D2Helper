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

function request(method, path, data) {
  return rawRequest(method, path, data).then((res) => {
    // 写操作成功后本地缓存一律作废，避免刷新时先闪出变动前的旧状态
    if (method !== 'GET') cacheClear();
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

// 向服务端校验最新数据：有变化才回写缓存并回调 apply；
// 服务端若在后台刷新（响应头 x-cache: stale），稍后再取一次
async function revalidate(path, apply) {
  const stable = (obj) => JSON.stringify(obj, (k, v) => (k === 'fromCache' ? undefined : v));
  const hit = peekCache(path);
  let raw = hit ? stable(hit) : null;
  for (let attempt = 0; attempt < 3; attempt++) {
    const res = await rawRequest('GET', path);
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

module.exports = {
  BASE_URL,
  get: (path) => request('GET', path),
  post: (path, data) => request('POST', path, data),
  patch: (path, data) => request('PATCH', path, data),
  del: (path) => request('DELETE', path),
  peekCache,
  revalidate,
  cacheClear
};
