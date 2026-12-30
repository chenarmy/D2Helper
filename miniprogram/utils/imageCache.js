// 图片本地缓存：头像、英雄图、装备图标下载一次后存进用户目录，之后各页面直接用本地文件，不再每次联网。
// 为什么要自己做：图床（Steam CDN）的图片响应里没有 Cache-Control，微信 <image> 的缓存每次都要先联网确认
// "有没有变"（304），所以每次打开页面都要走一遍网络。落到本地后秒出，断网也能显示。
//
// 用法：页面在 onLoad / onShow 开头调用 attach(this)。之后每次 setData 里的图片地址（heroIconUrl / avatarUrl /
// iconUrl / logoUrl / heroBg）都会换成已经缓存的本地文件；还没缓存的照旧用网络地址显示，同时后台排队下载，
// 下载完再把页面上那一处换成本地文件。回调时页面上的数据已经变了（刷新过 / 页面已卸载）就什么也不做。
// 图片加载失败时调用 imgError(page, path)：本地文件丢了就删掉记录、换回网络地址再试；网络图也失败就清掉地址。

const INDEX_KEY = 'd2pulse_img_cache_v1';
const DIR = `${wx.env.USER_DATA_PATH}/img-cache`;
// 这些字段是图片地址；别的 *Url（例如直播平台的搜索地址 url / streamUrl）不是图片，不能下载
const IMAGE_KEYS = { heroIconUrl: 1, avatarUrl: 1, iconUrl: 1, logoUrl: 1, heroBg: 1 };
// 单张图的上限：头像 / 图标都不到 300KB，超过说明不是图片
const MAX_FILE_BYTES = 2 * 1024 * 1024;

const opts = {
  maxBytes: 80 * 1024 * 1024,      // 缓存目录上限（微信用户目录总共 200MB）
  keepRatio: 0.75,                 // 超限后淘汰到上限的这个比例，先扔最久没用的
  concurrency: 4,                  // 同时下载数：request / downloadFile 共用 10 个并发名额，留一些给接口
  retryAfter: 5 * 60 * 1000,       // 下载失败后多久才重试
  saveDelay: 300                   // 索引写进 Storage 的防抖
};

let index = null;      // { url: { f: 文件名, s: 字节数, t: 上次使用时间 } }
let byFile = null;     // { 文件名: url }：本地文件加载失败时据此换回网络地址
let totalBytes = 0;
let saveTimer = null;
const waiters = [];    // { page, path, url }：等某张图下载完要换掉的页面字段
const queue = [];      // 排队中的下载
const pending = {};    // url -> Promise：同一个地址只下一次
const failedAt = {};   // url -> 最近一次失败时间
const blockedHosts = {};  // host -> 时间：这个域名不在小程序后台的 downloadFile 名单里
let active = 0;
let warned = false;

function loadIndex() {
  if (index) return index;
  index = {};
  byFile = {};
  totalBytes = 0;
  let saved = null;
  try { saved = wx.getStorageSync(INDEX_KEY); } catch (e) {}
  if (saved && typeof saved === 'object') {
    Object.keys(saved).forEach((url) => {
      const e = saved[url];
      if (!e || typeof e.f !== 'string') return;
      index[url] = e;
      byFile[e.f] = url;
      totalBytes += Number(e.s) || 0;
    });
  }
  return index;
}

// 地址 → 文件名：两个不同种子的 FNV-1a 32 位哈希拼起来（16 位十六进制），后缀沿用原地址的图片后缀
function hashOf(str, seed) {
  let h = seed >>> 0;
  for (let i = 0; i < str.length; i++) {
    h ^= str.charCodeAt(i);
    h = Math.imul(h, 0x01000193) >>> 0;
  }
  return ('00000000' + h.toString(16)).slice(-8);
}

function fileOf(url) {
  const m = /\.([a-zA-Z0-9]{1,5})(?:[?#]|$)/.exec(url);
  const ext = m && /^(png|jpe?g|gif|webp|bmp|svg)$/i.test(m[1]) ? m[1].toLowerCase() : 'img';
  return hashOf(url, 0x811c9dc5) + hashOf(url, 0x9e3779b9) + '.' + ext;
}

const isRemote = (v) => /^https?:\/\//i.test(v);
const hostOf = (url) => (/^https?:\/\/([^/?#]+)/i.exec(url) || [])[1] || '';

// setData 的键可能是路径（"detail.radiant[0].items[2].iconUrl"）：取最后一段的字段名
function leafOf(key) {
  const m = /([^\.\[\]]+)(\[[^\]]*\])*$/.exec(key);
  return m ? m[1] : key;
}

// 按 setData 路径读页面数据里的一个值，读不到返回 undefined
function getAt(data, path) {
  const keys = path.replace(/\[(\d+)\]/g, '.$1').split('.');
  let cur = data;
  for (let i = 0; i < keys.length; i++) {
    if (cur === null || cur === undefined) return undefined;
    cur = cur[keys[i]];
  }
  return cur;
}

// 某张图已经缓存时返回本地文件路径，否则返回 ''。用过就记一下时间（一天最多记一次），淘汰时先扔最久没用的
function localPath(url) {
  const e = loadIndex()[url];
  if (!e) return '';
  const now = Date.now();
  if (now - (Number(e.t) || 0) > 86400000) {
    e.t = now;
    scheduleSave();
  }
  return `${DIR}/${e.f}`;
}

function scheduleSave() {
  if (saveTimer) return;
  saveTimer = setTimeout(() => {
    saveTimer = null;
    persist();
    evictIfNeeded();
  }, opts.saveDelay);
}

function persist() {
  try {
    wx.setStorageSync(INDEX_KEY, index);
  } catch (e) {
    // Storage 写不进去：这次会话里内存中的索引仍然可用
  }
}

// 缓存目录超过上限：按上次使用时间从旧到新删文件，删到 keepRatio 为止
function evictIfNeeded() {
  if (!index || totalBytes <= opts.maxBytes) return;
  const target = opts.maxBytes * opts.keepRatio;
  const fs = wx.getFileSystemManager();
  Object.keys(index)
    .map((url) => ({ url, t: Number(index[url].t) || 0 }))
    .sort((a, b) => a.t - b.t)
    .some((row) => {
      if (totalBytes <= target) return true;
      remove(row.url, fs);
      return false;
    });
  persist();
}

function remove(url, fs) {
  const e = index[url];
  if (!e) return;
  try { fs.unlinkSync(`${DIR}/${e.f}`); } catch (err) {}
  totalBytes -= Number(e.s) || 0;
  // byFile 里留着"文件名 → 地址"：页面上还挂着这个本地文件时（淘汰后）加载失败，imgError 还能据此换回网络地址
  delete index[url];
}

function remember(url, file, size) {
  const idx = loadIndex();
  const old = idx[url];
  if (old) {
    totalBytes -= Number(old.s) || 0;
    delete byFile[old.f];
  }
  idx[url] = { f: file, s: size, t: Date.now() };
  byFile[file] = url;
  totalBytes += size;
  scheduleSave();
}

// 下载一个文件并放进缓存目录；成功返回本地路径，任何一步失败返回 ''
function download(url) {
  const host = hostOf(url);
  const now = Date.now();
  if ((blockedHosts[host] && now - blockedHosts[host] < opts.retryAfter) || (failedAt[url] && now - failedAt[url] < opts.retryAfter)) {
    return Promise.resolve('');
  }
  return new Promise((done) => {
    let settled = false;
    const finish = (v) => {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
      done(v);
    };
    // 个别环境 fail 回调不来：超时兜底，别让队列卡死
    const timer = setTimeout(() => finish(''), 30000);
    try {
      wx.downloadFile({
        url,
        timeout: 15000,
        success: (res) => {
          if (!res || res.statusCode !== 200 || !res.tempFilePath) {
            markFailed(url, host, '');
            finish('');
            return;
          }
          store(res.tempFilePath, url).then(finish);
        },
        fail: (err) => {
          markFailed(url, host, (err && err.errMsg) || '');
          finish('');
        }
      });
    } catch (e) {
      markFailed(url, host, e.message || '');
      finish('');
    }
  });
}

function markFailed(url, host, errMsg) {
  failedAt[url] = Date.now();
  // 域名不在小程序后台的 downloadFile 合法域名名单里：这个域名这次会话先不试了，页面照旧用网络地址显示
  if (/domain/i.test(errMsg)) {
    blockedHosts[host] = Date.now();
    if (!warned) {
      warned = true;
      console.warn(`图片域名 ${host} 不在小程序后台的 downloadFile 合法域名里，图片将每次联网加载`, errMsg);
    }
  }
}

// 把下载好的临时文件复制进缓存目录（临时文件由微信自己清理）
function store(tempPath, url) {
  return new Promise((done) => {
    const fs = wx.getFileSystemManager();
    let size = 0;
    try { size = fs.statSync(tempPath).size; } catch (e) {}
    if (!size || size > MAX_FILE_BYTES) {
      done('');
      return;
    }
    try { fs.mkdirSync(DIR, true); } catch (e) {}
    const file = fileOf(url);
    const target = `${DIR}/${file}`;
    const commit = () => {
      remember(url, file, size);
      done(target);
    };
    const fail = () => done('');
    if (typeof fs.copyFile === 'function') {
      fs.copyFile({ srcPath: tempPath, destPath: target, success: commit, fail });
    } else {
      try {
        fs.copyFileSync(tempPath, target);
        commit();
      } catch (e) {
        fail();
      }
    }
  });
}

function enqueue(url) {
  if (pending[url]) return pending[url];
  const p = new Promise((done) => queue.push({ url, done }));
  pending[url] = p;
  pump();
  return p;
}

function pump() {
  while (active < opts.concurrency && queue.length) {
    const job = queue.shift();
    active += 1;
    download(job.url).then((local) => {
      delete pending[job.url];
      active -= 1;
      job.done(local);
      notify(job.url, local);
      pump();
    });
  }
}

// 某张图下载完了：把等它的页面字段换成本地文件。页面上的那个值已经不是这个地址（刷新过 / 页面已卸载）就跳过
function notify(url, local) {
  const patches = [];
  for (let i = waiters.length - 1; i >= 0; i--) {
    const w = waiters[i];
    if (w.url !== url) continue;
    waiters.splice(i, 1);
    if (local && getAt(w.page.data, w.path) === url) patches.push([w.page, w.path, local]);
  }
  patches.forEach(([page, path, localPath]) => {
    try {
      page.__setDataRaw({ [path]: localPath });
    } catch (e) {}
  });
}

// 把 setData 里的图片地址换成已缓存的本地文件；没缓存的记下来、排队下载，先保持网络地址
function swap(page, url, path) {
  const local = localPath(url);
  if (local) return local;
  waiters.push({ page, path, url });
  enqueue(url);
  return url;
}

function localize(page, patch) {
  if (!patch || typeof patch !== 'object') return patch;
  Object.keys(patch).forEach((key) => {
    const v = patch[key];
    if (v && typeof v === 'object') {
      walk(page, v, key);
    } else if (typeof v === 'string' && IMAGE_KEYS[leafOf(key)] && isRemote(v)) {
      patch[key] = swap(page, v, key);
    }
  });
  return patch;
}

function walk(page, node, path) {
  if (Array.isArray(node)) {
    node.forEach((v, i) => visit(page, node, i, `${path}[${i}]`, v));
  } else {
    Object.keys(node).forEach((k) => visit(page, node, k, `${path}.${k}`, node[k]));
  }
}

function visit(page, holder, k, path, v) {
  if (v && typeof v === 'object') {
    walk(page, v, path);
  } else if (typeof v === 'string' && IMAGE_KEYS[k] && isRemote(v)) {
    holder[k] = swap(page, v, path);
  }
}

// 页面在 onLoad / onShow 开头调用：之后这个页面的 setData 都会经过 localize。重复调用没有副作用
function attach(page) {
  if (!page || page.__imgCache) return page;
  const raw = page.setData.bind(page);
  page.__setDataRaw = raw;
  page.setData = function (patch, cb) {
    return raw(localize(page, patch), cb);
  };
  page.__imgCache = true;
  return page;
}

// <image> 加载失败（binderror）。path 是这个字段在页面数据里的路径：
// 本地缓存文件丢了 / 损坏了 → 删掉记录，换回网络地址再试一次（这个地址 5 分钟内不再下载，避免坏文件反复下载）；
// 网络图也失败 → 清掉地址（格子里留缩写）
function imgError(page, path) {
  if (!page || !path) return;
  loadIndex();
  const cur = getAt(page.data, path);
  const url = typeof cur === 'string' && cur.indexOf(`${DIR}/`) === 0 ? byFile[cur.slice(DIR.length + 1)] : '';
  if (url) {
    remove(url, wx.getFileSystemManager());
    failedAt[url] = Date.now();
    persist();
    page.setData({ [path]: url });
    return;
  }
  page.setData({ [path]: '' });
}

// 清空图片缓存（文件 + 索引）。resolve 清掉的字节数
function clearAll() {
  const fs = wx.getFileSystemManager();
  loadIndex();
  const bytes = totalBytes;
  Object.keys(index).forEach((url) => remove(url, fs));
  try { fs.rmdirSync(DIR, true); } catch (e) {}
  persist();
  return Promise.resolve(bytes);
}

function stats() {
  loadIndex();
  return { files: Object.keys(index).length, bytes: totalBytes, queued: queue.length, active, waiting: waiters.length, dir: DIR };
}

// 调整上限 / 并发等参数（测试用）
function configure(o) {
  Object.keys(o || {}).forEach((k) => { if (k in opts) opts[k] = o[k]; });
}

function formatBytes(bytes) {
  const n = Number(bytes) || 0;
  if (n <= 0) return '0 KB';
  if (n < 1024 * 1024) return `${Math.max(1, Math.round(n / 1024))} KB`;
  return `${(n / (1024 * 1024)).toFixed(1)} MB`;
}

// 批量预缓存图片地址（已在本地缓存的直接跳过；域名不在合法名单里时提前结束）
async function prefetch(urls, onProgress) {
  const seen = {};
  const missing = [];
  (Array.isArray(urls) ? urls : []).forEach((u) => {
    if (typeof u !== 'string' || !isRemote(u) || seen[u]) return;
    seen[u] = 1;
    if (!localPath(u)) missing.push(u);
  });
  if (!missing.length) {
    if (typeof onProgress === 'function') onProgress(0, 0);
    return { done: 0, total: 0, cached: 0 };
  }
  const total = missing.length;
  let done = 0;
  let cached = 0;
  if (typeof onProgress === 'function') onProgress(0, total);
  for (let i = 0; i < missing.length; i += opts.concurrency) {
    const batch = missing.slice(i, i + opts.concurrency);
    const activeBatch = batch.filter((u) => {
      const h = hostOf(u);
      return !(blockedHosts[h] && Date.now() - blockedHosts[h] < opts.retryAfter);
    });
    if (!activeBatch.length) break;
    const results = await Promise.all(activeBatch.map((u) => enqueue(u)));
    results.forEach((local) => {
      done += 1;
      if (local) cached += 1;
    });
    if (typeof onProgress === 'function') onProgress(done, total);
  }
  return { done, total, cached };
}

module.exports = { attach, localize, localPath, imgError, clearAll, stats, configure, isRemote, formatBytes, prefetch, IMAGE_KEYS, DIR };
