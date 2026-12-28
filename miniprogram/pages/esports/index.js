const api = require('../../utils/api');
const icons = require('../../utils/icons');
const esports = require('../../utils/esports');
const imageCache = require('../../utils/imageCache');

// 本页用到的接口都在这个前缀下，"刷新失败、正在显示本地缓存"的提示按前缀取
const STALE_PREFIX = '/api/esports/';

Page({
  data: {
    theme: 'light',
    icons: icons.light,
    // 页签：live（进行中）| results（赛果）| leagues（赛事）
    tab: 'live',
    liveTabLabel: '进行中',
    loading: false,
    error: '',
    live: [],
    liveCount: 0,
    series: [],
    leagues: [],
    // 展开中的系列赛（seriesKey）
    expanded: '',
    // 大于 0 表示有接口刷新失败、页面正在显示本地缓存（值 = 缓存时间）
    staleAt: 0,
    staleText: '',
    // 看直播的底部弹层
    picker: { show: false, title: '', keyword: '', choices: [] }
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
    // 请求令牌：下拉刷新和后台校验重叠时只让最后一次请求的结果生效
    const token = this._req = (this._req || 0) + 1;
    const apply = (d) => {
      if (token !== this._req || !esports.usableOverview(d)) return;
      this.applyOverview(d);
    };
    // 本地有缓存就先秒开，再后台校验最新数据
    const cached = api.peekCache(esports.OVERVIEW_PATH);
    const hasCache = esports.usableOverview(cached);
    if (hasCache) apply(cached);
    this.setData({ loading: !hasCache, error: '', staleAt: 0, staleText: '' });
    this.loadHeroes();
    let failed = null;
    try {
      await api.revalidate(esports.OVERVIEW_PATH, apply);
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

  applyOverview(d) {
    this._raw = d;
    // 第一次拿到数据时定页签：有进行中的比赛就看"进行中"，否则直接看"赛果"；之后不再改动用户的选择
    if (!this._tabChosen) {
      this._tabChosen = true;
      this.setData({ tab: esports.defaultTab(d.live.length) });
    }
    this.render();
  },

  // 把接口数据整理成能直接画的行（英雄列表晚到时也走这里重画一次）
  render() {
    const d = this._raw || {};
    const live = esports.liveCards(d.live, this._heroes);
    this.setData({
      live,
      liveCount: live.length,
      liveTabLabel: live.length ? `进行中 ${live.length}` : '进行中',
      series: esports.seriesCards(d.series),
      leagues: esports.leagueRows(d.leagues)
    });
  },

  // 英雄列表：只用本地缓存 + 后台校验。拿不到就不摆英雄行，不弹提示（每个页面只取一次）
  async loadHeroes() {
    if (this._heroesStarted) return;
    this._heroesStarted = true;
    const apply = (res) => {
      this._heroes = esports.heroMapOf(res && res.list);
      this.render();
    };
    const cached = api.peekCache(esports.HERO_LIST_PATH);
    if (cached) apply(cached);
    try {
      await api.revalidate(esports.HERO_LIST_PATH, apply);
    } catch (e) {
      // 英雄行只是锦上添花：没有它对阵卡照样完整
    }
  },

  // 这个页面用到的接口里有没有"刷新失败、正在显示本地缓存"的，有则在顶部提示
  syncStale() {
    const staleAt = api.staleSincePrefix(STALE_PREFIX);
    this.setData({ staleAt, staleText: staleAt ? '更新于 ' + api.relativeTime(staleAt / 1000) : '' });
  },

  onTabTap(e) {
    const tab = String(e.currentTarget.dataset.tab || '');
    if (esports.TABS.indexOf(tab) >= 0 && tab !== this.data.tab) this.setData({ tab });
  },

  // "进行中"是空的：直接切到赛果
  onShowResults() {
    this.setData({ tab: 'results' });
  },

  // 看直播：进行中的比赛按序号取（对阵名里可能有引号，不往属性里拼）
  onLiveStream(e) {
    const g = this.data.live[Number(e.currentTarget.dataset.idx)];
    if (g) this.setData({ picker: esports.streamPicker(g.streamTitle, g.streamKeyword) });
  },

  // 系列赛：点标题行展开 / 收起各局
  onSeriesToggle(e) {
    this.setData({ expanded: esports.toggleKey(this.data.expanded, e.currentTarget.dataset.key) });
  },

  onSeriesStream(e) {
    const key = e.currentTarget.dataset.key;
    const s = this.data.series.find((x) => x.key === key);
    if (s) this.setData({ picker: esports.streamPicker(s.streamTitle, s.streamKeyword) });
  },

  goMatchDetail(e) {
    wx.navigateTo({ url: `/pages/match-detail/index?id=${e.currentTarget.dataset.id}` });
  },

  goLeague(e) {
    wx.navigateTo({ url: `/pages/league/index?id=${e.currentTarget.dataset.id}` });
  },

  // ==================== 看直播：小程序打不开外部网页，把所选平台的搜索地址复制到剪贴板 ====================
  onStreamPlatformTap(e) {
    const choice = this.data.picker.choices[Number(e.currentTarget.dataset.i)];
    if (!choice) return;
    this.copyText(choice.url, `已复制${choice.name}链接，到浏览器打开`);
  },

  onCopyKeyword() {
    this.copyText(this.data.picker.keyword, '已复制搜索关键词');
  },

  copyText(text, toast) {
    wx.setClipboardData({
      data: text,
      success: () => wx.showToast({ title: toast, icon: 'none' }),
      fail: () => wx.showToast({ title: '复制失败，请重试', icon: 'none' })
    });
  },

  onPickerClose() {
    this.setData({ 'picker.show': false });
  },

  // 弹层里的触摸不透到页面（catchtouchmove 需要一个处理函数）
  noop() {},

  // 图片加载失败：本地缓存文件丢了就换回网络地址重试，网络图也失败就清掉地址，格子里留英雄缩写
  onImgError(e) {
    imageCache.imgError(this, e.currentTarget.dataset.path);
  }
});
