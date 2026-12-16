const api = require('../../utils/api');

Page({
  data: {
    theme: 'light',
    role: 'all',
    loading: false,
    heroes: []
  },

  onShow() {
    this.setData({ theme: getApp().globalData.theme || 'light' });
    if (!this.data.heroes.length) this.loadMeta();
  },

  onRoleTap(e) {
    this.setData({ role: e.currentTarget.dataset.role });
    this.loadMeta();
  },

  async loadMeta() {
    this.setData({ loading: true });
    try {
      const res = await api.get(`/api/meta/heroes?role=${this.data.role}`);
      this.setData({ heroes: res.list || [] });
    } catch (e) {
      wx.showToast({ title: e.message, icon: 'none' });
    } finally {
      this.setData({ loading: false });
    }
  }
});
