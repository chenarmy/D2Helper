const api = require('../../utils/api');

Page({
  data: { theme: 'light', list: [] },

  onShow() {
    this.setData({ theme: getApp().globalData.theme || 'light' });
    this.loadList();
  },

  async loadList() {
    const path = '/api/relations?type=BLACKLIST';
    const apply = (res) => this.setData({ list: res.list || [] });
    // 本地有缓存就先秒开，再后台校验最新数据
    const cached = api.peekCache(path);
    if (cached) apply(cached);
    try {
      await api.revalidate(path, apply);
    } catch (e) {
      if (!cached) wx.showToast({ title: e.message, icon: 'none' });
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
