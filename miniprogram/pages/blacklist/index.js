const api = require('../../utils/api');

Page({
  data: { theme: 'light', list: [] },

  onShow() {
    this.setData({ theme: getApp().globalData.theme || 'light' });
    this.loadList();
  },

  async loadList() {
    try {
      const res = await api.get('/api/relations?type=BLACKLIST');
      this.setData({ list: res.list || [] });
    } catch (e) {
      wx.showToast({ title: e.message, icon: 'none' });
    }
  },

  onAdd() {
    wx.showModal({
      title: '记录避坑玩家 ID',
      editable: true,
      placeholderText: '输入对方 32位游戏 ID',
      success: async (res) => {
        if (!res.confirm || !res.content) return;
        try {
          await api.post('/api/relations', {
            accountId: res.content.trim(),
            type: 'BLACKLIST',
            remark: '手动记录避坑',
            tag: '避坑'
          });
          wx.showToast({ title: '已记录', icon: 'success' });
          this.loadList();
        } catch (e) {
          wx.showToast({ title: e.message, icon: 'none' });
        }
      }
    });
  },

  async onRemove(e) {
    await api.del(`/api/relations/BLACKLIST/${e.currentTarget.dataset.id}`);
    wx.showToast({ title: '已移除', icon: 'none' });
    this.loadList();
  },

  goPlayer(e) {
    wx.navigateTo({ url: `/pages/player/index?id=${e.currentTarget.dataset.id}` });
  }
});
