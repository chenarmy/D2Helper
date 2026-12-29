const api = require('../../utils/api');
const icons = require('../../utils/icons');
const imageCache = require('../../utils/imageCache');
const dota = require('../../utils/dota');

// 账号片来自首页 / 我的页已缓存的账号列表
const ACCOUNTS_PATH = '/api/accounts';

Page({
  data: {
    theme: 'light',
    icons: icons.light,
    // 设置（/api/settings/steam）：null = 还没拿到；拿到后 hasKey 决定画"说明 + 输入"还是库存
    settings: null,
    settingsError: '',
    hasKey: false,
    masked: '',
    keyInput: '',
    saving: false,
    // 有 Key 时：账号片（默认主号）、分类片（带数量）、搜索、3 列库存格子
    accounts: [],
    accountId: '',
    cats: dota.STEAM_CATS,
    cat: 'all',
    query: '',
    view: null,
    invLoading: false,
    refreshing: false,
    invError: '',
    // 大于 0 表示有接口刷新失败、页面正在显示本地缓存（值 = 缓存时间）
    staleAt: 0,
    staleText: ''
  },

  onLoad() {
    // 物品图标下载过一次就用本地文件（见 utils/imageCache.js）。
    // 注意域名：Steam 物品图标在 community.cloudflare.steamstatic.com（英雄图 / 装备图标是另一个域名
    // cdn.cloudflare.steamstatic.com，头像在 avatars.steamstatic.com）。小程序后台的 downloadFile 合法域名
    // 列表里要把这几个都加上；不在列表里的域名 imageCache 会跳过（图标照旧每次联网加载，并在控制台提示一次）
    imageCache.attach(this);
    this.applyTheme();
    this.loadSettings();
  },

  onShow() {
    // onLoad 已经加载过就只刷新账号片（用户可能刚去绑了号）；只调用 onShow 的运行环境也能把数据拉出来
    imageCache.attach(this);
    this.applyTheme();
    if (!this._req) this.loadSettings();
    else if (this.data.hasKey) this.loadAccounts();
  },

  onRetry() {
    this.loadSettings();
  },

  applyTheme() {
    const theme = getApp().globalData.theme || 'light';
    this.setData({ theme, icons: icons[theme] || icons.light });
  },

  // ==================== 设置：有没有 Key ====================
  // 设置落到页面上：有 Key 就接着取账号列表和库存；没有就把库存相关的东西收起来
  applySettings(d) {
    if (!dota.usableSteamSettings(d)) return;
    this.setData({ settings: d, hasKey: d.hasKey, masked: d.masked || '', settingsError: '' });
    if (d.hasKey) {
      this.loadAccounts();
    } else {
      this.resetInventory();
    }
  },

  // 本地缓存先给（「我的」页也靠这份缓存写入口行），再后台校验
  async loadSettings() {
    const token = this._req = (this._req || 0) + 1;
    const apply = (d) => {
      if (token === this._req) this.applySettings(d);
    };
    const cached = api.peekCache(dota.STEAM_SETTINGS_PATH);
    const hasCache = dota.usableSteamSettings(cached);
    if (hasCache) apply(cached);
    this.setData({ settingsError: '', staleAt: 0, staleText: '' });
    let failed = null;
    try {
      await api.revalidate(dota.STEAM_SETTINGS_PATH, apply);
    } catch (e) {
      failed = e;
    }
    if (token !== this._req) return;
    if (failed && !hasCache && !this.data.settings) this.setData({ settingsError: failed.message || '加载失败' });
    this.syncStale();
  },

  // 这个页面用到的接口（设置 + 当前账号的库存）里有没有"刷新失败、正在显示本地缓存"的，有则在顶部提示
  syncStale() {
    const paths = [dota.STEAM_SETTINGS_PATH];
    if (this._invAccount) paths.push(dota.steamInventoryPath(this._invAccount));
    const staleAt = api.staleSinceAny(paths);
    this.setData({ staleAt, staleText: staleAt ? '更新于 ' + api.relativeTime(staleAt / 1000) : '' });
  },

  // ==================== Key 的保存 / 清除 ====================
  onKeyInput(e) {
    this.setData({ keyInput: e.detail.value });
  },

  // 保存 / 清除 Key：留空 = 清除。页面上先查格式（32 位十六进制），服务端还会再查一遍
  async onSaveKey() {
    if (this.data.saving) return;
    const key = (this.data.keyInput || '').trim();
    if (key && !dota.looksLikeSteamKey(key)) {
      wx.showToast({ title: 'Steam Web API Key 是 32 位字母数字的组合', icon: 'none' });
      return;
    }
    this.setData({ saving: true });
    try {
      // 写操作默认会清掉全部本地缓存；换 Key 只影响库存接口，所以保留缓存、单独丢掉库存的缓存
      const d = await api.put(dota.STEAM_SETTINGS_PATH, { apiKey: key }, { keepCache: true });
      this.dropInventories();
      this.resetInventory();
      this.applySettings({ hasKey: Boolean(d && d.hasKey), masked: (d && d.masked) || '' });
      this.setData({ keyInput: '' });
      wx.showToast({ title: d && d.hasKey ? 'Steam Key 已保存' : 'Steam Key 已清除', icon: 'none' });
      // 本地缓存里还是旧设置：丢掉后重新取一次，「我的」页入口行的文字才对得上
      api.cacheDrop(dota.STEAM_SETTINGS_PATH);
      this.loadSettings();
    } catch (e) {
      wx.showToast({ title: e.message || '保存失败', icon: 'none' });
    } finally {
      this.setData({ saving: false });
    }
  },

  // 之前缓存的库存可能来自旧 Key：所有账号的库存缓存都丢掉
  dropInventories() {
    const ids = new Set([this.data.accountId, this._invAccount].concat(this.data.accounts.map((a) => a.accountId)).filter(Boolean));
    ids.forEach((id) => api.cacheDrop(dota.steamInventoryPath(id)));
  },

  // 库存状态归零（换 Key / 清除 Key 时）；作正在进行的库存请求
  resetInventory() {
    this._invReq = (this._invReq || 0) + 1;
    this._inv = null;
    this._invAccount = '';
    this._invLoading = false;
    this.setData({ view: null, invError: '', invLoading: false, refreshing: false, cat: 'all', query: '' });
  },

  // ==================== 账号片 ====================
  // 账号列表：本地缓存先摆出来（默认主号），再后台校验
  async loadAccounts() {
    const token = this._accReq = (this._accReq || 0) + 1;
    const apply = (d) => {
      if (token !== this._accReq || !d || !Array.isArray(d.accounts)) return;
      const accounts = d.accounts.map((a) => ({ accountId: String(a.accountId), personaName: a.personaName || a.alias || String(a.accountId), isPrimary: Boolean(a.isPrimary) }));
      // 选中的账号还在列表里就保持选中，否则回到主号（没有主号取第一个）
      const current = accounts.find((a) => a.accountId === this.data.accountId) || accounts.find((a) => a.isPrimary) || accounts[0] || null;
      this.setData({ accounts, accountId: current ? current.accountId : '' });
      // 这个账号的库存已经在手里（或正在取）就不重复请求
      if (current && current.accountId !== this._invAccount) this.loadInventory(current.accountId);
    };
    const cached = api.peekCache(ACCOUNTS_PATH);
    if (cached) apply(cached);
    try {
      await api.revalidate(ACCOUNTS_PATH, apply);
    } catch (e) {
      // 账号列表只是选库存用：拿不到就不摆账号片
    }
  },

  onAccountTap(e) {
    const id = String(e.currentTarget.dataset.id || '');
    if (!id || id === this.data.accountId) return;
    this._inv = null;
    this._invAccount = '';
    this.setData({ accountId: id, cat: 'all', query: '', view: null, invError: '' });
    this.loadInventory(id);
  },

  // ==================== 库存 ====================
  // 某个账号的库存：本地缓存先画，再后台校验（服务端按 Key + 账号缓存 10 分钟）。
  // fresh = true（点"刷新"）：不管有没有请求在进行都再问一次服务端。本地缓存不先丢：刷新失败时还能照旧显示
  // 缓存并在顶部提示（revalidate 只在手里有缓存时才会打"过期"标记），断网时也还有东西可看
  async loadInventory(accountId, fresh) {
    if (!accountId || !this.data.hasKey) return;
    if (!fresh && this._invAccount === accountId && this._invLoading) return;
    const token = this._invReq = (this._invReq || 0) + 1;
    this._invAccount = accountId;
    this._invLoading = true;
    const path = dota.steamInventoryPath(accountId);
    const apply = (d) => {
      if (token !== this._invReq || !dota.usableInventory(d)) return;
      this._inv = d;
      this.setData({ invError: '', view: dota.steamView(d, this.data.cat, this.data.query) });
    };
    const cached = api.peekCache(path);
    const hasCache = dota.usableInventory(cached);
    if (hasCache) apply(cached);
    this.setData({ invLoading: !hasCache, invError: '' });
    let failed = null;
    try {
      await api.revalidate(path, apply);
    } catch (e) {
      failed = e;
    }
    if (token !== this._invReq) return;
    this._invLoading = false;
    // 失败但手里有本地缓存：照旧显示缓存（顶部的提示条由 syncStale 给）
    this.setData({ invLoading: false, refreshing: false });
    if (failed && !this._inv) this.setData({ invError: failed.message || 'Steam 库存暂时拿不到' });
    this.syncStale();
  },

  onInvRetry() {
    this.loadInventory(this.data.accountId);
  },

  onRefresh() {
    if (this.data.refreshing || !this.data.accountId) return;
    this.setData({ refreshing: true });
    this.loadInventory(this.data.accountId, true);
  },

  // 分类和搜索只过滤手里已有的库存，不重新请求
  onCatTap(e) {
    const cat = String(e.currentTarget.dataset.cat || '');
    if (!dota.STEAM_CATS.some((c) => c.key === cat) || cat === this.data.cat) return;
    this.setData({ cat });
    this.render();
  },

  onSearchInput(e) {
    this.setData({ query: e.detail.value });
    this.render();
  },

  onClearSearch() {
    this.setData({ query: '' });
    this.render();
  },

  render() {
    if (this._inv) this.setData({ view: dota.steamView(this._inv, this.data.cat, this.data.query) });
  },

  // 图片加载失败：本地缓存文件丢了就换回网络地址重试，网络图也失败就清掉地址（格子里留"无图标"）
  onImgError(e) {
    imageCache.imgError(this, e.currentTarget.dataset.path);
  }
});
