const api = require('../../utils/api');

Page({
  data: {
    theme: 'light',
    loading: false,
    searchQuery: '',
    searchResults: [],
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
    this.loadData();
  },

  onPullDownRefresh() {
    this.loadData().finally(() => wx.stopPullDownRefresh());
  },

  async loadData() {
    this.setData({ loading: true });
    try {
      const [accRes, frRes, blRes] = await Promise.all([
        api.get('/api/accounts'),
        api.get('/api/relations?type=FRIEND'),
        api.get('/api/relations?type=BLACKLIST')
      ]);
      const accounts = (accRes.accounts || []).map(a => {
        const t = (a.weekWin || 0) + (a.weekLose || 0);
        return { ...a, weekPct: t > 0 ? Math.round((a.weekWin / t) * 100) : 50 };
      });
      this.setData({
        accounts,
        friends: frRes.list || [],
        blacklist: blRes.list || []
      });
      this.recomputeFilter();
    } catch (e) {
      wx.showToast({ title: e.message || '加载失败', icon: 'none' });
    } finally {
      this.setData({ loading: false });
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
