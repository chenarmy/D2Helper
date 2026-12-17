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
    const token = this._metaReq = (this._metaReq || 0) + 1;
    const path = `/api/meta/heroes?role=${this.data.role}`;
    const apply = (res) => {
      if (token !== this._metaReq) return;
      this.setData({ heroes: res.list || [], loading: false });
    };
    // 本地有缓存就先秒开，再后台校验最新数据
    const cached = api.peekCache(path);
    if (cached) apply(cached);
    this.setData({ loading: !cached });
    try {
      await api.revalidate(path, apply);
    } catch (e) {
      if (!cached) {
        wx.showToast({ title: e.message, icon: 'none' });
        this.setData({ loading: false });
      }
    }
  }
});
