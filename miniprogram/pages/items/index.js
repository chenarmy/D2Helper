const api = require('../../utils/api');
const icons = require('../../utils/icons');
const imageCache = require('../../utils/imageCache');
const dota = require('../../utils/dota');

Page({
  data: {
    theme: 'light',
    icons: icons.light,
    // 页签：基础物品（消耗品 / 基础配件 / 神秘商店）| 升级物品 | 中立物品（按等级）
    tab: 'basic',
    tabs: dota.ITEM_TABS,
    query: '',
    loading: false,
    error: '',
    // 当前页签下的分区（过滤过搜索词、去掉空分区），4 列格子
    sections: [],
    // 胜率还在后台统计（服务端预热中）：底部给一句说明
    ratesReady: true,
    // 断网且没有缓存：用内置物品表先摆出来（没有胜率）
    offline: false,
    // 大于 0 表示有接口刷新失败、页面正在显示本地缓存（值 = 缓存时间）
    staleAt: 0,
    staleText: ''
  },

  onLoad() {
    // 物品图标下载过一次就用本地文件（见 utils/imageCache.js）
    imageCache.attach(this);
    this.applyTheme();
    this.load();
  },

  onShow() {
    // onLoad 已经加载过就不再重复请求；只调用 onShow 的运行环境也能把数据拉出来
    imageCache.attach(this);
    this.applyTheme();
    if (!this._req) this.load();
  },

  onPullDownRefresh() {
    this.load().finally(() => wx.stopPullDownRefresh());
  },

  onRetry() {
    this.load();
  },

  applyTheme() {
    const theme = getApp().globalData.theme || 'light';
    this.setData({ theme, icons: icons[theme] || icons.light });
  },

  async load() {
    // 请求令牌：下拉刷新和后台校验重叠时只让最后一次请求的结果生效
    const token = this._req = (this._req || 0) + 1;
    const apply = (d) => {
      if (token !== this._req || !d || !Array.isArray(d.groups)) return;
      this._groups = d.groups;
      this.setData({ ratesReady: d.ratesReady !== false, offline: false });
      this.render();
    };
    // 本地有缓存就先秒开，再后台校验最新数据
    const cached = api.peekCache(dota.ITEMS_PATH);
    const hasCache = Boolean(cached && Array.isArray(cached.groups));
    if (hasCache) apply(cached);
    this.setData({ loading: !hasCache, error: '', staleAt: 0, staleText: '' });
    let failed = null;
    try {
      await api.revalidate(dota.ITEMS_PATH, apply);
    } catch (e) {
      failed = e;
    }
    if (token !== this._req) return;
    this.setData({ loading: false });
    if (failed) {
      if (hasCache) {
        wx.showToast({ title: '网络异常，当前显示本地缓存数据', icon: 'none' });
      } else {
        // 没有缓存又断网：用发版时带的物品表先摆出来（没有胜率），顶部提示可以重试
        this._groups = dota.tableGroups();
        this.setData({ ratesReady: false, offline: true });
        this.render();
      }
    }
    this.syncStale();
  },

  // 当前页签 + 搜索词下的分区
  render() {
    this.setData({ sections: dota.itemSections(this._groups, this.data.tab, this.data.query) });
  },

  // 这个页面用到的接口里有没有"刷新失败、正在显示本地缓存"的，有则在顶部提示
  syncStale() {
    const staleAt = api.staleSincePrefix(dota.STALE_PREFIX);
    this.setData({ staleAt, staleText: staleAt ? '更新于 ' + api.relativeTime(staleAt / 1000) : '' });
  },

  onTabTap(e) {
    const tab = String(e.currentTarget.dataset.tab || '');
    if (!dota.ITEM_TABS.some((t) => t.key === tab) || tab === this.data.tab) return;
    this.setData({ tab });
    this.render();
  },

  // 搜索只过滤三个页签里的当前页签（中文名 / 英文名）
  onSearchInput(e) {
    this.setData({ query: e.detail.value });
    this.render();
  },

  onClearSearch() {
    this.setData({ query: '' });
    this.render();
  },

  goItem(e) {
    const id = e.currentTarget.dataset.id;
    if (id) wx.navigateTo({ url: `/pages/item/index?id=${id}` });
  },

  // 图片加载失败：本地缓存文件丢了就换回网络地址重试，网络图也失败就清掉地址（格子里留空，名字还在）
  onImgError(e) {
    imageCache.imgError(this, e.currentTarget.dataset.path);
  }
});
