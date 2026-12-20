const api = require('../../utils/api');

Page({
  data: {
    theme: 'light',
    loading: false,
    searchQuery: '',
    searchResults: [],
    // 大于 0 表示有接口刷新失败、页面正在显示本地缓存（值 = 缓存时间）
    staleAt: 0,
    staleText: '',
    activeFilter: 'all',
    accounts: [],
    filteredAccounts: [],
    summary: { win: 0, lose: 0, total: 0, winRate: 0 },
    friends: [],
    blacklist: [],
    proSamples: [
      { id: '898754153', name: 'Ame', short: 'Am', desc: '一号位' },
      { id: '321580662', name: 'Yatoro', short: 'Ya', desc: 'TI冠军' },
      { id: '106863163', name: 'Somnus', short: 'So', desc: '中单' },
      { id: '94054712', name: 'Topson', short: 'To', desc: '中单' },
      { id: '105248644', name: 'Miracle-', short: 'Mi', desc: '传奇核心' }
    ]
  },

  onShow() {
    const app = getApp();
    this.setData({ theme: app.globalData.theme || 'light' });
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
      const accounts = (d.accounts || []).map(a => {
        const t = (a.weekWin || 0) + (a.weekLose || 0);
        return { ...a, weekPct: t > 0 ? Math.round((a.weekWin / t) * 100) : 50 };
      });
      this.setData({ accounts, loading: false });
      this.recomputeFilter();
    };
    const applyFriends = (d) => { if (isLatest()) this.setData({ friends: d.list || [] }); };
    const applyBlacklist = (d) => { if (isLatest()) this.setData({ blacklist: d.list || [] }); };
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
    const win = filtered.reduce((s, a) => s + (a.weekWin || 0), 0);
    const lose = filtered.reduce((s, a) => s + (a.weekLose || 0), 0);
    const total = win + lose;
    const winRate = total > 0 ? Math.round((win / total) * 100) : 0;
    this.setData({
      filteredAccounts: filtered,
      summary: { win, lose, total, winRate }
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
      this.setData({ searchResults: res.players || [] });
      if (!res.players || !res.players.length) {
        wx.showToast({ title: '未找到玩家，可直接输数字ID', icon: 'none' });
      }
    } catch (e) {
      wx.showToast({ title: e.message, icon: 'none' });
    } finally {
      wx.hideLoading();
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

  goPlayer(e) {
    const id = e.currentTarget.dataset.id;
    wx.navigateTo({ url: `/pages/player/index?id=${id}` });
  },
  goExplore() { wx.switchTab({ url: '/pages/explore/index' }); },
  goFriends() { wx.navigateTo({ url: '/pages/friends/index' }); },
  goBlacklist() { wx.navigateTo({ url: '/pages/blacklist/index' }); }
});
