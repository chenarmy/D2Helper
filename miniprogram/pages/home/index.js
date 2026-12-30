const api = require('../../utils/api');
const icons = require('../../utils/icons');
const pros = require('../../utils/pros');
const imageCache = require('../../utils/imageCache');
const dota = require('../../utils/dota');

const initialsOf = (name) => String(name || 'D2').slice(0, 2);

Page({
  data: {
    theme: 'light',
    icons: icons.light,
    loading: false,
    searchQuery: '',
    searchResults: [],
    // 大于 0 表示有接口刷新失败、页面正在显示本地缓存（值 = 缓存时间）
    staleAt: 0,
    staleText: '',
    activeFilter: 'all',
    accounts: [],
    filteredAccounts: [],
    primaryAccounts: [],
    otherAccounts: [],
    friends: [],
    blacklist: [],
    // 新用户引导卡里的输入框
    bindInput: '',
    // 职业选手榜：由服务端每天同步，首页只摆前一排
    proStrip: [],
    proTotal: 0
  },

  onShow() {
    // 头像 / 英雄图下载过一次就用本地文件（见 utils/imageCache.js）
    imageCache.attach(this);
    const app = getApp();
    const theme = app.globalData.theme || 'light';
    this.setData({ theme, icons: icons[theme] || icons.light });
    this._shown = true;
    this.loadData();
  },

  onHide() {
    this._shown = false;
  },

  onPullDownRefresh() {
    this.loadData().finally(() => wx.stopPullDownRefresh());
  },

  onRetry() {
    this.loadData();
  },

  async loadData() {
    // 请求令牌：多次触发时只让最后一次请求的结果生效
    const token = this._loadReq = (this._loadReq || 0) + 1;
    const isLatest = () => token === this._loadReq;
    const applyAccounts = (d) => {
      if (!isLatest()) return;
      const accounts = (d.accounts || []).map((a) => {
        const recentMatches = (a.recentMatches || []).slice(0, 10);
        const recentWin = recentMatches.filter((m) => m.win).length;
        const recentLose = recentMatches.length - recentWin;
        const t = recentWin + recentLose;
        const pct = t > 0 ? Math.round((recentWin / t) * 100) : 0;
        const streak = api.currentStreak(recentMatches);
        return {
          ...dota.withMedal(a),
          weekWin: recentWin,
          weekLose: recentLose,
          initial: initialsOf(a.personaName),
          weekPct: t > 0 ? pct : 50,
          weekText: t > 0 ? `${pct}%` : '--',
          weekCls: t === 0 ? 't-dim' : (pct >= 50 ? 't-win' : 't-loss'),
          recentMatches,
          streakText: streak ? streak.text : '',
          streakWin: streak ? streak.win : true
        };
      });
      // 主号是完整的本周战绩卡；没有标主号时把第一个账号当主号
      const primaryId = (accounts.find((a) => a.isPrimary) || accounts[0] || {}).accountId;
      const marked = accounts.map((a) => ({ ...a, primary: a.accountId === primaryId }));
      this.setData({ accounts: marked, loading: false });
      this.recomputeFilter();
    };
    const applyFriends = (d) => {
      if (!isLatest()) return;
      // 段位徽章（内置段位图）跟着服务端的 rankTier / leaderboardRank 走
      this.setData({ friends: (d.list || []).map((f) => ({ ...dota.withMedal(f), initial: initialsOf(f.personaName) })) });
    };
    const applyBlacklist = (d) => { if (isLatest()) this.setData({ blacklist: d.list || [] }); };
    // 职业选手榜：本地缓存或内置快照先摆出来，再向服务端校验
    const applyPros = (scene) => {
      if (!isLatest()) return;
      this.setData({ proStrip: pros.strip(scene, 10), proTotal: scene.total || 0 });
    };
    const jobs = [
      ['/api/accounts', applyAccounts],
      ['/api/relations?type=FRIEND', applyFriends],
      ['/api/relations?type=BLACKLIST', applyBlacklist]
    ];
    // 本地有缓存就先秒开，再后台校验最新数据
    const accountsCached = !!api.peekCache(jobs[0][0]);
    jobs.forEach(([path, apply]) => {
      const cached = api.peekCache(path);
      if (cached) apply(cached);
    });
    this.setData({ loading: !accountsCached, staleAt: 0, staleText: '' });
    pros.loadProScene(applyPros);
    const errors = await Promise.all(jobs.map(([path, apply]) =>
      api.revalidate(path, apply).catch(e => e)
    ));
    if (!isLatest()) return;
    // 有接口刷新失败、页面正显示它的本地缓存时，顶部给出提示
    const staleAt = api.staleSinceAny(jobs.map(([path]) => path));
    this.setData({
      staleAt,
      staleText: staleAt ? '更新于 ' + api.relativeTime(staleAt / 1000) : ''
    });
    const firstError = errors.find(Boolean);
    if (firstError) {
      wx.showToast({ title: accountsCached ? '网络异常，当前显示本地缓存数据' : (firstError.message || '加载失败'), icon: 'none' });
      if (!accountsCached) this.setData({ loading: false });
      return;
    }
    // 已绑定的账号每 10 分钟自动向 OpenDota 提交一次刷新，让刚打完的对局尽快出现
    const refreshed = await api.autoRefreshAccounts(this.data.accounts);
    if (refreshed && isLatest() && this._shown) {
      // OpenDota 解析需要几秒：稍后再拉一次
      setTimeout(() => { if (isLatest() && this._shown) this.loadData(); }, 4000);
    }
  },

  recomputeFilter() {
    const { accounts, activeFilter } = this.data;
    const filtered = activeFilter === 'all'
      ? accounts
      : accounts.filter(a => a.accountId === activeFilter);
    this.setData({
      filteredAccounts: filtered,
      primaryAccounts: filtered.filter(a => a.primary),
      otherAccounts: filtered.filter(a => !a.primary)
    });
  },

  onSelectFilter(e) {
    this.setData({ activeFilter: e.currentTarget.dataset.id });
    this.recomputeFilter();
  },

  onSearchInput(e) {
    this.setData({ searchQuery: e.detail.value });
  },

  clearSearch() {
    this.setData({ searchQuery: '', searchResults: [] });
  },

  async onSearchSubmit() {
    const q = (this.data.searchQuery || '').trim();
    if (!q) {
      wx.showToast({ title: '请输入数字 ID 或昵称', icon: 'none' });
      return;
    }
    if (/^\d{6,17}$/.test(q)) {
      wx.navigateTo({ url: `/pages/player/index?id=${q}` });
      return;
    }
    wx.showLoading({ title: '搜索中...' });
    try {
      const res = await api.get(`/api/search?q=${encodeURIComponent(q)}`);
      const list = (res.players || []).map((p) => ({ ...dota.withMedal(p), initial: initialsOf(p.personaName) }));
      this.setData({ searchResults: list });
      if (!list.length) {
        wx.showToast({ title: '未找到玩家，可直接输数字ID', icon: 'none' });
      }
    } catch (e) {
      wx.showToast({ title: e.message, icon: 'none' });
    } finally {
      wx.hideLoading();
    }
  },

  // 引导卡里的绑定：绑定成功后直接进入这个号的档案
  onBindInput(e) {
    this.setData({ bindInput: e.detail.value });
  },

  async onBindConfirm() {
    const accountId = (this.data.bindInput || '').trim();
    if (!accountId) {
      wx.showToast({ title: '请先输入 Dota 2 ID', icon: 'none' });
      return;
    }
    wx.showLoading({ title: '绑定中...' });
    try {
      const data = await api.post('/api/accounts', { accountId, alias: '主号', isPrimary: true });
      wx.hideLoading();
      wx.showToast({ title: `已绑定 ${data.personaName || ''}`, icon: 'success' });
      this.setData({ bindInput: '' });
      this.loadData();
      wx.navigateTo({ url: `/pages/player/index?id=${data.accountId || accountId}` });
    } catch (e) {
      wx.hideLoading();
      wx.showToast({ title: e.message, icon: 'none' });
    }
  },

  onBindTap() {
    wx.showModal({
      title: '绑定 Dota 2 账号',
      editable: true,
      placeholderText: '输入 32位游戏 ID 或 17位 SteamID',
      success: async (res) => {
        if (!res.confirm || !res.content) return;
        try {
          const data = await api.post('/api/accounts', {
            accountId: res.content.trim(),
            alias: this.data.accounts.length === 0 ? '主号' : '小号'
          });
          wx.showToast({ title: `已绑定 ${data.personaName}`, icon: 'success' });
          this.loadData();
        } catch (e) {
          wx.showToast({ title: e.message, icon: 'none' });
        }
      }
    });
  },

  // 图片加载失败：本地缓存文件丢了就换回网络地址重试，网络图也失败就清掉地址，格子里留缩写文字
  onImgError(e) {
    imageCache.imgError(this, e.currentTarget.dataset.path);
  },

  goPlayer(e) {
    const id = e.currentTarget.dataset.id;
    wx.navigateTo({ url: `/pages/player/index?id=${id}` });
  },

  goMatchDetail(e) {
    wx.navigateTo({ url: `/pages/match-detail/index?id=${e.currentTarget.dataset.id}` });
  },

  goExplore() { wx.switchTab({ url: '/pages/explore/index' }); },
  goFriends() { wx.navigateTo({ url: '/pages/friends/index' }); },
  goBlacklist() { wx.navigateTo({ url: '/pages/blacklist/index' }); },
  goPros() { wx.navigateTo({ url: '/pages/pros/index' }); },
  goEsports() { wx.navigateTo({ url: '/pages/esports/index' }); }
});
