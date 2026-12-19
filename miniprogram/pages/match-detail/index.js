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
    const path = `/api/matches/${this.data.matchId}`;
    const apply = (d) => {
      const all = [...(d.radiant || []), ...(d.dire || [])];
      const maxDmg = Math.max(1, ...all.map(p => p.heroDamage || 0));
      const enrich = (arr) => (arr || []).map(p => ({
        ...p,
        // 接口返回 { id, name, iconUrl }；升级前缓存下来的对局里是字符串
        items: (p.items || []).map(it => (it && typeof it === 'object') ? it : { name: String(it || ''), iconUrl: '' }),
        dmgK: ((p.heroDamage || 0) / 1000).toFixed(1),
        dmgPct: Math.round(((p.heroDamage || 0) / maxDmg) * 100)
      }));
      this.setData({
        detail: { ...d, radiant: enrich(d.radiant), dire: enrich(d.dire) },
        loading: false
      });
    };
    // 对局结果不会变：本地有缓存就直接显示，再后台校验
    const cached = api.peekCache(path);
    if (cached) apply(cached);
    this.setData({ loading: !cached });
    try {
      await api.revalidate(path, apply);
    } catch (e) {
      wx.showToast({ title: cached ? '网络异常，当前显示本地缓存数据' : e.message, icon: 'none' });
      if (!cached) this.setData({ loading: false });
    }
  },

  // 装备图标加载失败时回退为文字（例如图标域名尚未加入小程序后台的 downloadFile 白名单）
  onItemImgError(e) {
    const { team, p, i } = e.currentTarget.dataset;
    this.setData({ [`${team}[${p}].items[${i}].iconUrl`]: '' });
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
