const api = require('../../utils/api');
const icons = require('../../utils/icons');
const imageCache = require('../../utils/imageCache');
const dota = require('../../utils/dota');

Page({
  data: { theme: 'light', icons: icons.light, list: [] },

  onShow() {
    // 头像下载过一次就用本地文件（见 utils/imageCache.js）
    imageCache.attach(this);
    const theme = getApp().globalData.theme || 'light';
    this.setData({ theme, icons: icons[theme] || icons.light });
    this.loadList();
  },

  async loadList() {
    const path = '/api/relations?type=FRIEND';
    // 每行带上段位徽章（内置段位图 + 星星），见 utils/dota.js medal
    const apply = (res) => this.setData({ list: (res.list || []).map((f) => ({ ...dota.withMedal(f), initial: String(f.personaName || '友').slice(0, 2) })) });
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
      title: '通过 ID 添加好友',
      editable: true,
      placeholderText: '输入好友 32位游戏 ID',
      success: async (res) => {
        if (!res.confirm || !res.content) return;
        try {
          await api.post('/api/relations', {
            accountId: res.content.trim(),
            type: 'FRIEND',
            remark: ''
          });
          wx.showToast({ title: '已添加好友', icon: 'success' });
          this.loadList();
        } catch (e) {
          wx.showToast({ title: e.message, icon: 'none' });
        }
      }
    });
  },

  async onRemove(e) {
    await api.del(`/api/relations/FRIEND/${e.currentTarget.dataset.id}`);
    wx.showToast({ title: '已移除', icon: 'none' });
    this.loadList();
  },

  goPlayer(e) {
    wx.navigateTo({ url: `/pages/player/index?id=${e.currentTarget.dataset.id}` });
  }
});
