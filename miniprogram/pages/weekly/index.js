const api = require('../../utils/api');
const icons = require('../../utils/icons');
const imageCache = require('../../utils/imageCache');
const dota = require('../../utils/dota');

Page({
  data: {
    theme: 'light',
    icons: icons.light,
    accountId: '',
    loading: false,
    error: '',
    // 最近 8 个有对局的周（新 → 旧）按月分组（dota.weeklyView 整理过）；点一周展开细节
    view: null,
    // 大于 0 表示有接口刷新失败、页面正在显示本地缓存（值 = 缓存时间）
    staleAt: 0,
    staleText: ''
  },

  onLoad(options) {
    // 英雄图下载过一次就用本地文件（见 utils/imageCache.js）
    imageCache.attach(this);
    this.applyTheme();
    const accountId = dota.normId(options.id);
    this.setData({ accountId });
    if (!accountId) {
      this.setData({ loading: false, error: '缺少账号编号' });
      return;
    }
    this.load();
  },

  onShow() {
    // onLoad 已经加载过就不再重复请求；只调用 onShow 的运行环境也能把数据拉出来
    imageCache.attach(this);
    this.applyTheme();
    if (!this._req && this.data.accountId) this.load();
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
    const path = dota.weeklyPath(this.data.accountId);
    const apply = (d) => {
      if (token !== this._req || !dota.usableWeekly(d)) return;
      this._report = d;
      // 刷新后各周收回（展开状态不跟着旧数据走）
      this.setData({ view: dota.weeklyView(d) });
    };
    // 本地有缓存就先秒开，再后台校验最新数据
    const cached = api.peekCache(path);
    const hasCache = dota.usableWeekly(cached);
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
        this.setData({ error: failed.message || '加载失败' });
      }
    }
    this.syncStale();
  },

  // 这个页面用到的接口（玩家的）里有没有"刷新失败、正在显示本地缓存"的，有则在顶部提示
  syncStale() {
    const staleAt = api.staleSincePrefix(`/api/players/${this.data.accountId}/`);
    this.setData({ staleAt, staleText: staleAt ? '更新于 ' + api.relativeTime(staleAt / 1000) : '' });
  },

  // 点一周的标题行：展开 / 收起细节。只改那一周的 open，不整页 setData
  onWeekToggle(e) {
    const mi = Number(e.currentTarget.dataset.mi);
    const wi = Number(e.currentTarget.dataset.wi);
    const month = this.data.view && this.data.view.months[mi];
    const week = month && month.weeks[wi];
    if (!week) return;
    this.setData({ [`view.months[${mi}].weeks[${wi}].open`]: !week.open });
  },

  goHero(e) {
    const id = e.currentTarget.dataset.hero;
    if (id) wx.navigateTo({ url: `/pages/hero/index?id=${id}` });
  },

  goMatchDetail(e) {
    const id = e.currentTarget.dataset.id;
    if (id) wx.navigateTo({ url: `/pages/match-detail/index?id=${id}` });
  },

  // 图片加载失败：本地缓存文件丢了就换回网络地址重试，网络图也失败就清掉地址，格子里留缩写
  onImgError(e) {
    imageCache.imgError(this, e.currentTarget.dataset.path);
  }
});
