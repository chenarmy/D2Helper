const api = require('../../utils/api');
const icons = require('../../utils/icons');
const imageCache = require('../../utils/imageCache');
const dota = require('../../utils/dota');

Page({
  data: {
    theme: 'light',
    icons: icons.light,
    // 筛选：段位（all / 1~8）、位置（0 不限 / 1~5）、排序（win 胜率 | pick 选择率）
    bracket: 'all',
    position: 0,
    sort: 'win',
    query: '',
    brackets: dota.BRACKETS,
    positions: dota.POSITIONS,
    loading: false,
    error: '',
    // 筛选 + 搜索后的行（dota.boardRows 整理过，wxml 里不写表达式）
    rows: [],
    total: 0,
    // 单段位榜的样本说明（"全部段位"不显示）
    bracketLabel: '',
    // 大于 0 表示有接口刷新失败、页面正在显示本地缓存（值 = 缓存时间）
    staleAt: 0,
    staleText: ''
  },

  onLoad() {
    // 英雄图下载过一次就用本地文件（见 utils/imageCache.js）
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
    // 请求令牌：切换筛选和下拉刷新重叠时只让最后一次请求的结果生效
    const token = this._req = (this._req || 0) + 1;
    const path = dota.boardPath(this.data.bracket, this.data.position, this.data.sort);
    const apply = (d) => {
      if (token !== this._req || !d || !Array.isArray(d.list)) return;
      this._meta = d;
      this.render();
    };
    // 本地有缓存就先秒开，再后台校验最新数据
    const cached = api.peekCache(path);
    const hasCache = Boolean(cached && Array.isArray(cached.list));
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

  // 把接口数据整理成能直接画的行（搜索词变化时也走这里重画）
  render() {
    const d = this._meta || {};
    const rows = dota.boardRows(d.list, this.data.query);
    this.setData({ rows, total: rows.length, bracketLabel: d.bracket && d.bracket !== 'all' ? (d.bracketLabel || '') : '' });
  },

  // 这个页面用到的接口里有没有"刷新失败、正在显示本地缓存"的，有则在顶部提示
  syncStale() {
    const staleAt = api.staleSincePrefix(dota.STALE_PREFIX);
    this.setData({ staleAt, staleText: staleAt ? '更新于 ' + api.relativeTime(staleAt / 1000) : '' });
  },

  onBracketTap(e) {
    const bracket = String(e.currentTarget.dataset.bracket || '');
    if (!dota.BRACKET_LABELS[bracket] || bracket === this.data.bracket) return;
    this.setData({ bracket });
    this.load();
  },

  onPositionTap(e) {
    const position = Number(e.currentTarget.dataset.position) || 0;
    if (position === this.data.position) return;
    this.setData({ position });
    this.load();
  },

  onSortTap(e) {
    const sort = e.currentTarget.dataset.sort === 'pick' ? 'pick' : 'win';
    if (sort === this.data.sort) return;
    this.setData({ sort });
    this.load();
  },

  // 搜索只过滤已经拿到的榜单，不重新请求
  onSearchInput(e) {
    this.setData({ query: e.detail.value });
    this.render();
  },

  onClearSearch() {
    this.setData({ query: '' });
    this.render();
  },

  goHero(e) {
    const id = e.currentTarget.dataset.id;
    if (id) wx.navigateTo({ url: `/pages/hero/index?id=${id}` });
  },

  // 图片加载失败：本地缓存文件丢了就换回网络地址重试，网络图也失败就清掉地址，格子里留名字前两个字
  onImgError(e) {
    imageCache.imgError(this, e.currentTarget.dataset.path);
  }
});
