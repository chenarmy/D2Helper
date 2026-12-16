const api = require('../../utils/api');

Page({
  data: {
    theme: 'light',
    accounts: [],
    friendsCount: 0,
    blacklistCount: 0
  },

  onShow() {
    this.setData({ theme: getApp().globalData.theme || 'light' });
    this.loadData();
  },

  async loadData() {
    try {
      const [accRes, frRes, blRes] = await Promise.all([
        api.get('/api/accounts'),
        api.get('/api/relations?type=FRIEND'),
        api.get('/api/relations?type=BLACKLIST')
      ]);
      this.setData({
        accounts: accRes.accounts || [],
        friendsCount: (frRes.list || []).length,
        blacklistCount: (blRes.list || []).length
      });
    } catch (e) {
      wx.showToast({ title: e.message, icon: 'none' });
    }
  },

  onToggleTheme() {
    const next = this.data.theme === 'light' ? 'dark' : 'light';
    getApp().setTheme(next);
    this.setData({ theme: next });
  },

  onBindTap() {
    wx.showModal({
      title: '绑定 Dota 2 账号',
      editable: true,
      placeholderText: '输入 32位游戏 ID 或 17位 SteamID',
      success: async (res) => {
        if (!res.confirm || !res.content) return;
        try {
          await api.post('/api/accounts', {
            accountId: res.content.trim(),
            alias: this.data.accounts.length === 0 ? '主号' : '小号'
          });
          wx.showToast({ title: '绑定成功', icon: 'success' });
          this.loadData();
        } catch (e) {
          wx.showToast({ title: e.message, icon: 'none' });
        }
      }
    });
  },

  async onSetPrimary(e) {
    const id = e.currentTarget.dataset.id;
    await api.patch(`/api/accounts/${id}`, { isPrimary: true });
    wx.showToast({ title: '已设为主号', icon: 'success' });
    this.loadData();
  },

  async onUnbind(e) {
    const id = e.currentTarget.dataset.id;
    await api.del(`/api/accounts/${id}`);
    wx.showToast({ title: '已解绑', icon: 'none' });
    this.loadData();
  },

  goPlayer(e) { wx.navigateTo({ url: `/pages/player/index?id=${e.currentTarget.dataset.id}` }); },
  goFriends() { wx.navigateTo({ url: '/pages/friends/index' }); },
  goBlacklist() { wx.navigateTo({ url: '/pages/blacklist/index' }); }
});
