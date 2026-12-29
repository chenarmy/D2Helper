const api = require('../../utils/api');
const icons = require('../../utils/icons');
const imageCache = require('../../utils/imageCache');
const dota = require('../../utils/dota');

Page({
  data: {
    theme: 'light',
    icons: icons.light,
    itemId: '',
    loading: false,
    error: '',
    // 物品资料（dota.itemView 整理过）：头部、描述、属性行、冷却 / 魔耗、背景、合成需要、可以合成、改动
    view: null,
    // 断网且没有缓存：用内置物品表先摆出来（没有胜率和改动）
    offline: false,
    // 大于 0 表示有接口刷新失败、页面正在显示本地缓存（值 = 缓存时间）
    staleAt: 0,
    staleText: ''
  },

  onLoad(options) {
    // 物品图标下载过一次就用本地文件（见 utils/imageCache.js）
    imageCache.attach(this);
    this.applyTheme();
    const itemId = dota.normId(options.id);
    this.setData({ itemId });
    if (!itemId) {
      this.setData({ loading: false, error: '缺少物品编号' });
      return;
    }
    this.load();
  },

  onShow() {
    // onLoad 已经加载过就不再重复请求；只调用 onShow 的运行环境也能把数据拉出来
    imageCache.attach(this);
    this.applyTheme();
    if (!this._req && this.data.itemId) this.load();
  },

  onRetry() {
    this.load();
  },

  applyTheme() {
    const theme = getApp().globalData.theme || 'light';
    this.setData({ theme, icons: icons[theme] || icons.light });
  },

  async load() {
    // 请求令牌：重试和后台校验重叠时只让最后一次请求的结果生效
    const token = this._req = (this._req || 0) + 1;
    const path = dota.itemPath(this.data.itemId);
    const apply = (d) => {
      if (token !== this._req || !d || !d.name) return;
      wx.setNavigationBarTitle({ title: d.name });
      this.setData({ view: dota.itemView(d), offline: false });
    };
    // 本地有缓存就先秒开，再后台校验最新数据
    const cached = api.peekCache(path);
    const hasCache = Boolean(cached && cached.name);
    if (hasCache) apply(cached);
    this.setData({ loading: !hasCache, error: '', staleAt: 0, staleText: '' });
    let failed = null;
    try {
      await api.revalidate(path, apply);
    } catch (e) {
      failed = e;
    }
    if (token !== this._req) return;
    this.setData({ loading: false });
    if (failed) {
      if (hasCache) {
        wx.showToast({ title: '网络异常，当前显示本地缓存数据', icon: 'none' });
      } else {
        // 没有缓存又断网：内置物品表里有这件就先摆出来（没有胜率和改动），没有就是真的没有这件物品
        const fallback = /^404|没有这件物品/.test(failed.message || '') ? null : dota.tableItem(this.data.itemId);
        if (fallback) {
          wx.setNavigationBarTitle({ title: fallback.name });
          this.setData({ view: dota.itemView(fallback), offline: true });
        } else {
          this.setData({ error: failed.message || '加载失败' });
        }
      }
    }
    this.syncStale();
  },

  // 这个页面用到的接口里有没有"刷新失败、正在显示本地缓存"的，有则在顶部提示
  syncStale() {
    const staleAt = api.staleSincePrefix(dota.STALE_PREFIX);
    this.setData({ staleAt, staleText: staleAt ? '更新于 ' + api.relativeTime(staleAt / 1000) : '' });
  },

  // 配件 / 可以合成：接着看那一件
  goItem(e) {
    const id = e.currentTarget.dataset.id;
    if (id) wx.navigateTo({ url: `/pages/item/index?id=${id}` });
  },

  // 图片加载失败：本地缓存文件丢了就换回网络地址重试，网络图也失败就清掉地址
  onImgError(e) {
    imageCache.imgError(this, e.currentTarget.dataset.path);
  }
});
