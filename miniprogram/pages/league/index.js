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
    leagueId: '',
    loading: false,
    error: '',
    // 顶部标题卡：赛事名 + 场数统计
    head: null,
    series: [],
    // 展开中的系列赛（seriesKey）
    expanded: '',
    // 大于 0 表示有接口刷新失败、页面正在显示本地缓存（值 = 缓存时间）
    staleAt: 0,
    staleText: '',
    // 看直播的底部弹层
    picker: { show: false, title: '', keyword: '', choices: [] }
  },

  onLoad(options) {
    imageCache.attach(this);
    this.applyTheme();
    const leagueId = String((options && options.id) || '').trim();
    this.setData({ leagueId });
    if (leagueId) this.load();
    else this.setData({ error: '没有这个赛事的数据' });
  },

  onShow() {
    imageCache.attach(this);
    // onLoad 已经加载过就不再重复请求
    this.applyTheme();
    if (this.data.leagueId && !this._req) this.load();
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
    const path = esports.leaguePath(this.data.leagueId);
    const apply = (d) => {
      if (token !== this._req || !esports.usableLeague(d)) return;
      this.setData({ head: esports.leagueHead(d.league), series: esports.seriesCards(d.series, true) });
    };
    // 本地有缓存就先秒开，再后台校验最新数据
    const cached = api.peekCache(path);
    const hasCache = esports.usableLeague(cached);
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

  // 这个页面用到的接口里有没有"刷新失败、正在显示本地缓存"的，有则在顶部提示
  syncStale() {
    const staleAt = api.staleSincePrefix(STALE_PREFIX);
    this.setData({ staleAt, staleText: staleAt ? '更新于 ' + api.relativeTime(staleAt / 1000) : '' });
  },

  // 看直播：没有对阵，关键词是赛事名
  onLeagueStream() {
    const head = this.data.head;
    if (!head) return;
    this.setData({ picker: esports.streamPicker(head.name, esports.streamKeyword({ leagueName: head.name })) });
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
  noop() {}
});
