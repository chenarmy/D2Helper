const api = require('../../utils/api');

Page({
  data: {
    theme: 'light',
    matchId: '',
    loading: false,
    detail: null
  },

  onLoad(options) {
    this.setData({
      theme: getApp().globalData.theme || 'light',
      matchId: options.id || ''
    });
    if (options.id) this.loadDetail();
  },

  async loadDetail() {
    this.setData({ loading: true });
    try {
      const d = await api.get(`/api/matches/${this.data.matchId}`);
      const all = [...(d.radiant || []), ...(d.dire || [])];
      const maxDmg = Math.max(1, ...all.map(p => p.heroDamage || 0));
      const enrich = (arr) => (arr || []).map(p => ({
        ...p,
        dmgK: ((p.heroDamage || 0) / 1000).toFixed(1),
        dmgPct: Math.round(((p.heroDamage || 0) / maxDmg) * 100)
      }));
      this.setData({
        detail: { ...d, radiant: enrich(d.radiant), dire: enrich(d.dire) }
      });
    } catch (e) {
      wx.showToast({ title: e.message, icon: 'none' });
    } finally {
      this.setData({ loading: false });
    }
  },

  onPlayerTap(e) {
    const { id, pub } = e.currentTarget.dataset;
    if (!pub || !id) {
      wx.showToast({ title: '该玩家未公开比赛数据', icon: 'none' });
      return;
    }
    wx.navigateTo({ url: `/pages/player/index?id=${id}` });
  },

  onCopyMatchId() {
    wx.setClipboardData({ data: this.data.matchId });
  }
});
