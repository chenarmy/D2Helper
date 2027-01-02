const api = require('../../utils/api');
const icons = require('../../utils/icons');
const imageCache = require('../../utils/imageCache');
const dota = require('../../utils/dota');

// 对局列表的筛选选项：0 表示不限
const DAY_OPTIONS = [0, 7, 30, 90, 365];
const PARTY_OPTIONS = [0, 1, 2, 3, 4, 5];
// 概览接口自带的最近对局条数：不筛选时"加载更多"从第 21 场开始
const OVERVIEW_PAGE = 20;

function matchListPath(accountId, mode, filters, offset) {
  let path = `/api/players/${accountId}/matches?mode=${mode}&limit=20&offset=${offset}`;
  if (filters.hero) path += `&hero=${filters.hero}`;
  if (filters.days) path += `&days=${filters.days}`;
  return path;
}

// 补上按当前时间算的"xx前"（缓存里的 ago 文字会过期）
function decorateMatches(list) {
  return (list || []).map((m) => ({ ...m, when: api.relativeTime(m.startTime) || m.ago || '' }));
}

Page({
  data: {
    theme: 'light',
    icons: icons.light,
    accountId: '',
    mode: 'ranked',
    subTab: 'matches',
    radarRange: '20',
    loading: false,
    error: '',
    overview: null,
    // 资料卡：最近一场的英雄原图当封面；段位徽章 = 内置的段位图 + 星星（冠绝写名次），见 utils/dota.js medal
    heroBg: '',
    medal: dota.medal(0),
    rankLabel: '',
    mmrSubLabel: '天梯分 · 估算',
    mmrDeltaText: '',
    mmrDeltaTone: 'flat',
    radar: null,
    heroes: [],
    heroesLoading: false,
    // 近 20 场的当前连胜 / 连败（2 场起才显示）
    streakText: '',
    streakWin: true,
    peers: [],
    peersLoading: false,
    // 段位 / 参考分走势
    trend: null,
    trendLoading: false,
    // 对局列表筛选：hero = 英雄编号，days = 时间范围（天），party = 开黑人数；0 表示不限
    filters: { hero: 0, days: 0, party: 0 },
    filtersActive: false,
    heroFilterLabel: '',
    matchList: [],
    displayMatches: [],
    hasMore: true,
    listLoading: false,
    showHeroPicker: false,
    heroList: [],
    // 大于 0 表示有接口刷新失败、页面正在显示本地缓存（值 = 缓存时间）
    staleAt: 0,
    staleText: '',
    // 每周战报入口卡（最近一周）和迷乱奇境卡：概览到了以后在后台取，拿到才摆；没有就不摆（null）
    weeklyCard: null,
    eventCard: null
  },

  onLoad(options) {
    // 头像 / 英雄图下载过一次就用本地文件（见 utils/imageCache.js）
    imageCache.attach(this);
    const theme = getApp().globalData.theme || 'light';
    this.setData({
      theme,
      icons: icons[theme] || icons.light,
      accountId: options.id || ''
    });
    // 不筛选时"加载更多"从概览自带的 20 场之后开始
    this.resetMatchList();
    if (options.id) this.loadOverview();
  },

  onPullDownRefresh() {
    this.onRefresh(true);
  },

  onRefreshTap() {
    this.onRefresh(false);
  },

  onRetry() {
    // 当前页面的数据全部重新拉一遍（仍然失败的话会再次提示）。入口卡只在已经取过的情况下跟着重试
    this.loadOverview();
    if (this._reportsStarted) { this.loadWeekly(); this.loadEvent(); }
    const tab = this.data.subTab;
    if (tab === 'trend') this.loadTrend();
    else if (tab === 'radar') this.loadRadar();
    else if (tab === 'heroes') this.loadHeroes();
    else if (tab === 'peers') this.loadPeers();
    else if (this.data.filtersActive) this.loadMatchList(true);
  },

  // 这个玩家的接口里有没有"刷新失败、正在显示本地缓存"的，有则在顶部提示
  syncStale() {
    const staleAt = api.staleSincePrefix(`/api/players/${this.data.accountId}/`);
    this.setData({ staleAt, staleText: staleAt ? '更新于 ' + api.relativeTime(staleAt / 1000) : '' });
  },

  async loadOverview() {
    // 请求令牌：快速切换模式时只让最后一次请求的结果生效
    const token = this._overviewReq = (this._overviewReq || 0) + 1;
    const path = `/api/players/${this.data.accountId}/overview?mode=${this.data.mode}`;
    const apply = (data) => {
      if (token !== this._overviewReq) return;
      const hasProfile = Boolean(data.hasProfile);
      wx.setNavigationBarTitle({
        title: !hasProfile ? '未找到账号'
          : (data.relation.isBound ? '我的档案' : (data.profile.personaName || '玩家档案'))
      });
      const profile = data.profile || {};
      const first = (data.matches || [])[0];
      const streak = api.currentStreak(data.matches || []);
      const delta = profile.recentMmrDelta;
      const mmrDeltaText = delta != null
        ? `近10场 ${delta > 0 ? '+' + delta : (delta < 0 ? delta : '±0')}`
        : '';
      const mmrDeltaTone = delta > 0 ? 'pos' : (delta < 0 ? 'neg' : 'flat');
      this.setData({
        overview: { ...data, matches: decorateMatches(data.matches) },
        streakText: streak ? streak.text : '',
        streakWin: streak ? streak.win : true,
        error: '',
        loading: false,
        hasMore: this.data.filtersActive || (data.matches || []).length >= OVERVIEW_PAGE,
        heroBg: (first && first.heroIconUrl) || '',
        medal: dota.medal(profile.rankTier, profile.leaderboardRank),
        rankLabel: profile.rankName || profile.rankShort || '',
        mmrSubLabel: profile.mmrRefRange ? `估算 · 参考 ${profile.mmrRefRange}` : '天梯分 · 估算',
        mmrDeltaText,
        mmrDeltaTone
      });
      this.syncDisplayMatches();
      // 概览到了：每周战报 / 迷乱奇境的入口卡在后台慢慢取，不挡页面。
      // 查不到账号 / 数据源没有对局的两个分支不摆卡（和 H5 一样），也就不去问这两个接口
      if (hasProfile && data.isPublic) this.loadReports();
    };
    // 本地有缓存就先秒开，再后台校验最新数据
    const cached = api.peekCache(path);
    if (cached) apply(cached);
    this.setData({ loading: !cached, staleAt: 0, staleText: '' });
    try {
      await api.revalidate(path, apply);
    } catch (e) {
      // 失败时页面正显示着数据（有缓存，或者上一次的概览还在——例如刷新后缓存被清空、这次又没取到）就照旧显示并提示；
      // 只有手里什么都没有才摆错误卡
      const showing = Boolean(cached || (token === this._overviewReq && this.data.overview));
      if (token === this._overviewReq && !showing) this.setData({ error: e.message || '加载失败' });
      if (showing) wx.showToast({ title: '网络异常，当前显示本地缓存数据', icon: 'none' });
    }
    if (token === this._overviewReq) {
      this.setData({ loading: false });
      this.syncStale();
    }
  },

  // ==================== 每周战报 / 迷乱奇境入口卡 ====================
  // 概览到了以后调用一次：两个接口都在后台取（本地缓存先画，再校验），拿不到就不摆卡片，不弹提示。
  // 两个加载都结束（成功或失败）时 _reports 这个 Promise 落定
  loadReports() {
    if (this._reportsStarted) return;
    this._reportsStarted = true;
    this._reports = Promise.all([this.loadWeekly(), this.loadEvent()]);
  },

  async loadWeekly() {
    const token = this._weeklyReq = (this._weeklyReq || 0) + 1;
    const apply = (d) => {
      if (token !== this._weeklyReq) return;
      this.setData({ weeklyCard: dota.weeklyCard(d) });
    };
    const cached = api.peekCache(dota.weeklyPath(this.data.accountId));
    if (cached) apply(cached);
    try {
      await api.revalidate(dota.weeklyPath(this.data.accountId), apply);
    } catch (e) {
      // 入口卡只是锦上添花：拿不到就不摆
    }
    if (token === this._weeklyReq) this.syncStale();
  },

  async loadEvent() {
    const token = this._eventReq = (this._eventReq || 0) + 1;
    const apply = (d) => {
      if (token !== this._eventReq) return;
      // 没有活动局（games = 0）时不摆卡
      this.setData({ eventCard: dota.eventCard(d) });
    };
    const cached = api.peekCache(dota.eventPath(this.data.accountId));
    if (cached) apply(cached);
    try {
      await api.revalidate(dota.eventPath(this.data.accountId), apply);
    } catch (e) {
      // 同上
    }
    if (token === this._eventReq) this.syncStale();
  },

  goWeekly() {
    wx.navigateTo({ url: `/pages/weekly/index?id=${this.data.accountId}` });
  },

  goEvent() {
    wx.navigateTo({ url: `/pages/event/index?id=${this.data.accountId}` });
  },

  async onRefresh(silent) {
    if (!silent) wx.showLoading({ title: '刷新中...' });
    try {
      await api.post(`/api/players/${this.data.accountId}/refresh`, {});
      // 刷新后对局列表的位置会变，已加载的后续页作废（有筛选时重新加载第一页）
      await this.loadOverview();
      this.resetMatchList();
      if (this.data.subTab === 'trend') this.loadTrend();
      if (this.data.subTab === 'matches' && this.data.filtersActive) this.loadMatchList(true);
      // 入口卡也跟着校验一次
      if (this._reportsStarted) { this.loadWeekly(); this.loadEvent(); }
      if (!silent) wx.showToast({ title: '已刷新', icon: 'success' });
    } catch (e) {
      wx.showToast({ title: e.message, icon: 'none' });
    } finally {
      if (!silent) wx.hideLoading();
      wx.stopPullDownRefresh();
    }
  },

  onModeTap(e) {
    const mode = e.currentTarget.dataset.mode;
    if (mode === this.data.mode) return;
    this.setData({ mode, radar: null, heroes: [] });
    this.loadOverview();
    if (this.data.subTab === 'radar') this.loadRadar();
    if (this.data.subTab === 'heroes') this.loadHeroes();
    this.resetMatchList();
    if (this.data.filtersActive) this.loadMatchList(true);
  },

  onSubTabTap(e) {
    const tab = e.currentTarget.dataset.tab;
    this.setData({ subTab: tab, showHeroPicker: false });
    if (tab === 'radar') {
      if (this.data.radar) this.drawRadarCanvas(this.data.radar);
      else this.loadRadar();
    } else if (tab === 'heroes' && !this.data.heroes.length) {
      this.loadHeroes();
    } else if (tab === 'peers' && !this.data.peers.length) {
      this.loadPeers();
    } else if (tab === 'trend') {
      if (this.data.trend) this.drawTrendCanvas(this.data.trend);
      else this.loadTrend();
    }
  },

  onRadarRangeTap(e) {
    this.setData({ radarRange: e.currentTarget.dataset.range });
    this.loadRadar();
  },

  // 点"擅长英雄"里的一位英雄：切到"最近对局"并按这位英雄筛选（当前玩家、当前模式），列表里的每场对局可点开战报
  onHeroHistoryTap(e) {
    const hero = Number(e.currentTarget.dataset.hero) || 0;
    if (!hero) return;
    const name = e.currentTarget.dataset.name || this.heroNameOf(hero);
    this.setData({
      subTab: 'matches',
      filters: { hero, days: 0, party: 0 },
      filtersActive: true,
      heroFilterLabel: name,
      showHeroPicker: false
    });
    this.resetMatchList();
    this.loadMatchList(true);
    wx.pageScrollTo({ selector: '#profileTabs', duration: 0 });
  },

  // ==================== 对局列表：筛选 + 加载更多 ====================
  // 页面上显示的对局：不筛选时是"概览自带的 20 场 + 加载出来的"，有筛选时全部来自对局列表接口；
  // 开黑人数 OpenDota 不支持服务端筛选，在这里过滤。
  syncDisplayMatches() {
    const { overview, filters, filtersActive, matchList } = this.data;
    const partyOk = (m) => !filters.party || m.partySize === filters.party;
    const source = filtersActive ? matchList : [...((overview && overview.matches) || []), ...matchList];
    const streaks = api.matchStreakMap(source);
    this.setData({
      displayMatches: source.filter(partyOk).map((m) => {
        const s = streaks[m.matchId];
        return { ...m, streakText: s ? s.text : '' };
      })
    });
  },

  resetMatchList() {
    // 作正在进行中的加载
    this._listReq = (this._listReq || 0) + 1;
    // 不筛选时前 20 场来自概览接口，"加载更多"从第 21 场开始
    this._listOffset = this.data.filtersActive ? 0 : OVERVIEW_PAGE;
    this.setData({ matchList: [], hasMore: true, listLoading: false });
    this.syncDisplayMatches();
  },

  async loadMatchList(reset) {
    if (this.data.listLoading) return;
    if (!reset && !this.data.hasMore) return;
    const token = this._listReq = (this._listReq || 0) + 1;
    const { accountId, mode, filters, filtersActive } = this.data;
    let offset = reset ? (filtersActive ? 0 : OVERVIEW_PAGE) : this._listOffset;
    this.setData({ listLoading: true });
    try {
      // 开黑人数 OpenDota 不支持服务端筛选，只能在这里过滤；某一页被过滤空了就继续取下一页（最多 5 页）
      const collected = [];
      let hasMore = false;
      for (let hop = 0; hop < 5; hop++) {
        const path = matchListPath(accountId, mode, filters, offset);
        // 先用本地缓存（有就先记下），再向服务端校验；数据和缓存一致时 revalidate 不回调
        const result = { res: api.peekCache(path) };
        try {
          await api.revalidate(path, (res) => { result.res = res; });
        } catch (e) {
          // 刷新失败但本地有缓存：先用缓存，不报错
          if (!result.res) throw e;
        }
        if (token !== this._listReq) return;
        const res = result.res;
        if (!res) break;
        const raw = res.matches || [];
        offset += raw.length;
        hasMore = Boolean(res.hasMore);
        raw.filter((m) => !filters.party || m.partySize === filters.party).forEach((m) => collected.push(m));
        if (collected.length || !hasMore) break;
      }
      this._listOffset = offset;
      this.setData({
        matchList: reset ? collected : [...this.data.matchList, ...collected],
        hasMore,
        listLoading: false
      });
      this.syncDisplayMatches();
      this.syncStale();
    } catch (e) {
      if (token === this._listReq) {
        this.setData({ listLoading: false });
        wx.showToast({ title: e.message, icon: 'none' });
        this.syncStale();
      }
    }
  },

  onReachBottom() {
    if (this.data.subTab !== 'matches' || !this.data.overview) return;
    this.loadMatchList(false);
  },

  // 图片加载失败：本地缓存文件丢了就换回网络地址重试，网络图也失败就清掉地址，格子里留英雄缩写
  onImgError(e) {
    imageCache.imgError(this, e.currentTarget.dataset.path);
  },

  heroNameOf(heroId) {
    const known = this.data.heroList.find((h) => h.heroId === heroId);
    if (known) return known.name;
    const fromMatch = (this.data.overview && this.data.overview.matches || []).find((m) => m.heroId === heroId);
    return fromMatch ? fromMatch.heroName : `英雄 #${heroId}`;
  },

  setFilters(patch) {
    const filters = { ...this.data.filters, ...patch };
    this.setData({
      filters,
      filtersActive: Boolean(filters.hero || filters.days || filters.party),
      heroFilterLabel: filters.hero ? this.heroNameOf(filters.hero) : '',
      showHeroPicker: false
    });
    this.resetMatchList();
    if (this.data.filtersActive) this.loadMatchList(true);
  },

  async onHeroFilterTap() {
    if (this.data.showHeroPicker) {
      this.setData({ showHeroPicker: false });
      return;
    }
    this.setData({ showHeroPicker: true });
    if (this.data.heroList.length) return;
    const path = '/api/meta/hero-list';
    const apply = (res) => {
      this.setData({ heroList: res.list || [] });
      if (this.data.filters.hero) this.setData({ heroFilterLabel: this.heroNameOf(this.data.filters.hero) });
    };
    const cached = api.peekCache(path);
    if (cached) apply(cached);
    try {
      await api.revalidate(path, apply);
    } catch (e) {
      if (!cached) wx.showToast({ title: '英雄列表加载失败', icon: 'none' });
    }
  },

  onHeroPicked(e) {
    const hero = Number(e.currentTarget.dataset.hero) || 0;
    if (hero === this.data.filters.hero) {
      this.setData({ showHeroPicker: false });
      return;
    }
    this.setFilters({ hero });
  },

  onDaysFilterTap() {
    wx.showActionSheet({
      itemList: ['不限', '近 7 天', '近 30 天', '近 90 天', '近一年'],
      success: (res) => {
        const days = DAY_OPTIONS[res.tapIndex];
        if (days !== undefined && days !== this.data.filters.days) this.setFilters({ days });
      }
    });
  },

  onPartyFilterTap() {
    wx.showActionSheet({
      itemList: ['不限', '单排', '2 人开黑', '3 人开黑', '4 人开黑', '5 人开黑'],
      success: (res) => {
        const party = PARTY_OPTIONS[res.tapIndex];
        if (party !== undefined && party !== this.data.filters.party) this.setFilters({ party });
      }
    });
  },

  onClearFilters() {
    this.setFilters({ hero: 0, days: 0, party: 0 });
  },

  // ==================== 段位 / 参考分走势 ====================
  async loadTrend() {
    const token = this._trendReq = (this._trendReq || 0) + 1;
    const path = `/api/players/${this.data.accountId}/rank-trend`;
    const apply = (res) => {
      if (token !== this._trendReq) return;
      const points = res.points || [];
      const valueOf = (p) => p.mmr || p.estimatedMmr || 0;
      const best = points.reduce((a, b) => (valueOf(b) > valueOf(a) ? b : a), points[0]);
      // changes = 段位变化的次数（history 时服务端可能补了一个"段位未变"的末点，points 会比它多 1）
      const trend = { source: res.source, changes: res.changes || 0, points, last: points[points.length - 1] || null, best: best || null };
      this.setData({ trend, trendLoading: false }, () => this.drawTrendCanvas(trend));
    };
    const cached = api.peekCache(path);
    if (cached) apply(cached);
    this.setData({ trendLoading: !cached });
    try {
      await api.revalidate(path, apply);
    } catch (e) {
      if (token === this._trendReq) {
        this.setData({ trendLoading: false });
        if (!cached) wx.showToast({ title: e.message, icon: 'none' });
      }
    }
    if (token === this._trendReq) this.syncStale();
  },

  // 折线图：纵轴是参考分（带实际天梯分的点用实际分数），横轴是时间；升绿降红
  drawTrendCanvas(trend) {
    const pts = (trend && trend.points) || [];
    if (pts.length < 2) return;
    const query = wx.createSelectorQuery();
    query.select('#trendCanvas').fields({ node: true, size: true }).exec((res) => {
      if (!res || !res[0] || !res[0].node) return;
      const canvas = res[0].node;
      const ctx = canvas.getContext('2d');
      const dpr = wx.getWindowInfo().pixelRatio || 2;
      const W = res[0].width || 300;
      const H = res[0].height || 200;
      canvas.width = W * dpr;
      canvas.height = H * dpr;
      ctx.scale(dpr, dpr);
      ctx.clearRect(0, 0, W, H);

      const isDark = this.data.theme === 'dark';
      const gridColor = isDark ? '#332C27' : '#E9E5DF';
      const strokeColor = isDark ? '#E3B85C' : '#A87F1F';
      const textMain = isDark ? '#F4EEE6' : '#1A1715';
      const textSub = isDark ? '#8C8177' : '#8A8178';
      const upColor = isDark ? '#6FBF4A' : '#2E9E4F';
      const downColor = isDark ? '#E0523F' : '#D4453A';

      const valueOf = (p) => p.mmr || p.estimatedMmr || 0;
      const values = pts.map(valueOf);
      let lo = Math.min.apply(null, values);
      let hi = Math.max.apply(null, values);
      // 几乎没变化时也留出可见的起伏空间；刻度取整到 100 的倍数
      if (hi - lo < 200) {
        const mid = (hi + lo) / 2;
        lo = mid - 100;
        hi = mid + 100;
      }
      lo = Math.floor(lo / 100) * 100;
      hi = Math.ceil(hi / 100) * 100;

      const padL = 38, padR = 12, padT = 16, padB = 26;
      const x = (i) => padL + (i * (W - padL - padR)) / (pts.length - 1);
      const y = (v) => padT + ((hi - v) * (H - padT - padB)) / Math.max(1, hi - lo);

      // 横向网格线 + 纵轴刻度
      ctx.textAlign = 'right';
      ctx.textBaseline = 'middle';
      ctx.font = '10px sans-serif';
      for (let step = 0; step <= 4; step++) {
        const v = lo + ((hi - lo) * step) / 4;
        const yy = y(v);
        ctx.beginPath();
        ctx.moveTo(padL, yy);
        ctx.lineTo(W - padR, yy);
        ctx.strokeStyle = gridColor;
        ctx.lineWidth = 1;
        ctx.stroke();
        ctx.fillStyle = textSub;
        ctx.fillText(String(Math.round(v)), padL - 6, yy);
      }

      ctx.lineWidth = 2;
      ctx.lineJoin = 'round';
      ctx.lineCap = 'round';
      for (let i = 1; i < pts.length; i++) {
        ctx.beginPath();
        ctx.moveTo(x(i - 1), y(values[i - 1]));
        ctx.lineTo(x(i), y(values[i]));
        ctx.strokeStyle = values[i] >= values[i - 1] ? upColor : downColor;
        ctx.stroke();
      }
      pts.forEach((p, i) => {
        ctx.beginPath();
        ctx.arc(x(i), y(values[i]), i === pts.length - 1 ? 4 : 2.5, 0, Math.PI * 2);
        ctx.fillStyle = i === pts.length - 1 ? strokeColor : textMain;
        ctx.fill();
      });

      // 首尾日期与末点数值；首尾不在同一年时带上年份（跨年时只写"12/7 → 11/27"看不出时间跨度）
      const yearOf = (sec) => new Date(sec * 1000).getFullYear();
      const crossYear = yearOf(pts[0].time) !== yearOf(pts[pts.length - 1].time);
      const day = (sec) => {
        const d = new Date(sec * 1000);
        return `${crossYear ? `${String(d.getFullYear()).slice(2)}/` : ''}${d.getMonth() + 1}/${d.getDate()}`;
      };
      ctx.textBaseline = 'top';
      ctx.fillStyle = textSub;
      ctx.textAlign = 'left';
      ctx.fillText(day(pts[0].time), padL - 28, H - padB + 8);
      ctx.textAlign = 'right';
      ctx.fillText(day(pts[pts.length - 1].time), W - padR, H - padB + 8);
      ctx.textAlign = 'center';
      ctx.textBaseline = 'bottom';
      ctx.font = 'bold 11px sans-serif';
      ctx.fillStyle = strokeColor;
      const lastX = Math.min(W - padR - 14, Math.max(padL + 14, x(pts.length - 1)));
      ctx.fillText(String(values[values.length - 1]), lastX, y(values[values.length - 1]) - 6);
    });
  },

  // ==================== 能力模型 / 英雄池 / 战友 ====================
  async loadRadar() {
    const token = this._radarReq = (this._radarReq || 0) + 1;
    const path = `/api/players/${this.data.accountId}/radar?mode=${this.data.mode}&range=${this.data.radarRange}`;
    const apply = (res) => {
      if (token !== this._radarReq) return;
      const items = res.labels.map((label, i) => ({ label, val: res.values[i] }));
      const radar = { ...res, items };
      this.setData({ radar }, () => this.drawRadarCanvas(radar));
    };
    const cached = api.peekCache(path);
    if (cached) apply(cached);
    try {
      await api.revalidate(path, apply);
    } catch (e) {
      if (!cached) wx.showToast({ title: e.message, icon: 'none' });
    }
    if (token === this._radarReq) this.syncStale();
  },

  drawRadarCanvas(radar) {
    const query = wx.createSelectorQuery();
    query.select('#radarCanvas').fields({ node: true, size: true }).exec((res) => {
      if (!res || !res[0] || !res[0].node) return;
      const canvas = res[0].node;
      const ctx = canvas.getContext('2d');
      const dpr = wx.getWindowInfo().pixelRatio || 2;
      const W = res[0].width || 300;
      const H = res[0].height || 220;
      canvas.width = W * dpr;
      canvas.height = H * dpr;
      ctx.scale(dpr, dpr);
      ctx.clearRect(0, 0, W, H);

      const isDark = this.data.theme === 'dark';
      const gridColor = isDark ? '#332C27' : '#E9E5DF';
      const fillColor = isDark ? 'rgba(227, 184, 92, 0.16)' : 'rgba(168, 127, 31, 0.14)';
      const strokeColor = isDark ? '#E3B85C' : '#A87F1F';
      const textMain = isDark ? '#F4EEE6' : '#1A1715';
      const textSub = isDark ? '#8C8177' : '#8A8178';

      const cx = W / 2, cy = H / 2 + 2, R = 64;
      for (let ring = 1; ring <= 4; ring++) {
        const r = (R / 4) * ring;
        ctx.beginPath();
        for (let i = 0; i < 6; i++) {
          const a = -Math.PI / 2 + (i * Math.PI * 2) / 6;
          const x = cx + r * Math.cos(a), y = cy + r * Math.sin(a);
          if (i === 0) ctx.moveTo(x, y); else ctx.lineTo(x, y);
        }
        ctx.closePath();
        ctx.strokeStyle = gridColor;
        ctx.stroke();
      }
      for (let i = 0; i < 6; i++) {
        const a = -Math.PI / 2 + (i * Math.PI * 2) / 6;
        ctx.beginPath();
        ctx.moveTo(cx, cy);
        ctx.lineTo(cx + R * Math.cos(a), cy + R * Math.sin(a));
        ctx.strokeStyle = gridColor;
        ctx.stroke();
      }
      ctx.beginPath();
      radar.values.forEach((v, i) => {
        const ratio = Math.max(0.1, Math.min(1, v / 100));
        const a = -Math.PI / 2 + (i * Math.PI * 2) / 6;
        const x = cx + R * ratio * Math.cos(a), y = cy + R * ratio * Math.sin(a);
        if (i === 0) ctx.moveTo(x, y); else ctx.lineTo(x, y);
      });
      ctx.closePath();
      ctx.fillStyle = fillColor;
      ctx.fill();
      ctx.strokeStyle = strokeColor;
      ctx.lineWidth = 2;
      ctx.stroke();

      ctx.textAlign = 'center';
      ctx.textBaseline = 'middle';
      radar.values.forEach((v, i) => {
        const a = -Math.PI / 2 + (i * Math.PI * 2) / 6;
        const lx = cx + (R + 26) * Math.cos(a), ly = cy + (R + 20) * Math.sin(a);
        ctx.font = '11px sans-serif';
        ctx.fillStyle = textSub;
        ctx.fillText(radar.labels[i], lx, ly - 7);
        ctx.font = 'bold 12px sans-serif';
        ctx.fillStyle = textMain;
        ctx.fillText(String(v), lx, ly + 8);
      });
    });
  },

  async loadHeroes() {
    const token = this._heroesReq = (this._heroesReq || 0) + 1;
    const path = `/api/players/${this.data.accountId}/heroes?mode=${this.data.mode}`;
    const apply = (res) => {
      if (token !== this._heroesReq) return;
      const list = res.heroes || [];
      const maxG = Math.max(1, ...list.map(h => h.games));
      this.setData({
        heroes: list.map(h => ({ ...h, barPct: Math.round((h.games / maxG) * 100) })),
        heroesLoading: false
      });
    };
    const cached = api.peekCache(path);
    if (cached) apply(cached);
    this.setData({ heroesLoading: !cached });
    try {
      await api.revalidate(path, apply);
    } catch (e) {
      if (!cached) wx.showToast({ title: e.message, icon: 'none' });
      this.setData({ heroesLoading: false });
    }
    if (token === this._heroesReq) this.syncStale();
  },

  async loadPeers() {
    const token = this._peersReq = (this._peersReq || 0) + 1;
    const path = `/api/players/${this.data.accountId}/peers`;
    const apply = (res) => {
      if (token !== this._peersReq) return;
      this.setData({ peers: res.peers || [], peersLoading: false });
    };
    const cached = api.peekCache(path);
    if (cached) apply(cached);
    this.setData({ peersLoading: !cached });
    try {
      await api.revalidate(path, apply);
    } catch (e) {
      if (!cached) wx.showToast({ title: e.message, icon: 'none' });
      this.setData({ peersLoading: false });
    }
    if (token === this._peersReq) this.syncStale();
  },

  async onToggleFriend() {
    const ov = this.data.overview;
    if (!ov) return;
    if (ov.relation.friend) {
      await api.del(`/api/relations/FRIEND/${this.data.accountId}`);
      wx.showToast({ title: '已移出好友', icon: 'none' });
      this.loadOverview();
      return;
    }
    wx.showModal({
      title: '添加好友备注',
      editable: true,
      placeholderText: ov.profile.personaName,
      success: async (res) => {
        if (!res.confirm) return;
        await api.post('/api/relations', {
          accountId: this.data.accountId,
          type: 'FRIEND',
          remark: res.content || ov.profile.personaName
        });
        wx.showToast({ title: '已添加好友', icon: 'success' });
        this.loadOverview();
      }
    });
  },

  async onToggleBlacklist() {
    const ov = this.data.overview;
    if (!ov) return;
    if (ov.relation.blacklist) {
      await api.del(`/api/relations/BLACKLIST/${this.data.accountId}`);
      wx.showToast({ title: '已移出黑名单', icon: 'none' });
      this.loadOverview();
      return;
    }
    wx.showModal({
      title: '加入避坑黑名单',
      editable: true,
      placeholderText: '输入避坑理由（如：消极挂机）',
      success: async (res) => {
        if (!res.confirm) return;
        await api.post('/api/relations', {
          accountId: this.data.accountId,
          type: 'BLACKLIST',
          remark: res.content || '避坑玩家',
          tag: '避坑'
        });
        wx.showToast({ title: '已加入黑名单', icon: 'none' });
        this.loadOverview();
      }
    });
  },

  async onBindCurrent() {
    await api.post('/api/accounts', { accountId: this.data.accountId, alias: '我的账号' });
    wx.showToast({ title: '已绑定', icon: 'success' });
    this.loadOverview();
  },

  onCopyId() {
    wx.setClipboardData({ data: this.data.accountId });
  },

  goMatchDetail(e) {
    wx.navigateTo({ url: `/pages/match-detail/index?id=${e.currentTarget.dataset.id}` });
  },

  // 擅长英雄行上的英雄格子 / "资料"标：打开这位英雄的资料（整行仍然是"按这个英雄筛对局"）
  goHero(e) {
    const id = e.currentTarget.dataset.hero;
    if (id) wx.navigateTo({ url: `/pages/hero/index?id=${id}` });
  },

  goOtherPlayer(e) {
    wx.navigateTo({ url: `/pages/player/index?id=${e.currentTarget.dataset.id}` });
  }
});
