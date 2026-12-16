const api = require('../../utils/api');

Page({
  data: {
    theme: 'light',
    accountId: '',
    mode: 'ranked',
    subTab: 'matches',
    radarRange: '20',
    loading: false,
    overview: null,
    radar: null,
    heroes: [],
    heroesLoading: false,
    peers: [],
    peersLoading: false
  },

  onLoad(options) {
    this.setData({
      theme: getApp().globalData.theme || 'light',
      accountId: options.id || ''
    });
    if (options.id) this.loadOverview();
  },

  async loadOverview() {
    this.setData({ loading: true });
    try {
      const overview = await api.get(`/api/players/${this.data.accountId}/overview?mode=${this.data.mode}`);
      wx.setNavigationBarTitle({
        title: overview.relation.isBound ? '我的档案' : (overview.profile.personaName || '玩家档案')
      });
      this.setData({ overview });
    } catch (e) {
      wx.showToast({ title: e.message, icon: 'none' });
    } finally {
      this.setData({ loading: false });
    }
  },

  onModeTap(e) {
    this.setData({ mode: e.currentTarget.dataset.mode, radar: null, heroes: [] });
    this.loadOverview();
    if (this.data.subTab === 'radar') this.loadRadar();
    if (this.data.subTab === 'heroes') this.loadHeroes();
  },

  onSubTabTap(e) {
    const tab = e.currentTarget.dataset.tab;
    this.setData({ subTab: tab });
    if (tab === 'radar') {
      if (this.data.radar) this.drawRadarCanvas(this.data.radar);
      else this.loadRadar();
    } else if (tab === 'heroes' && !this.data.heroes.length) {
      this.loadHeroes();
    } else if (tab === 'peers' && !this.data.peers.length) {
      this.loadPeers();
    }
  },

  onRadarRangeTap(e) {
    this.setData({ radarRange: e.currentTarget.dataset.range });
    this.loadRadar();
  },

  async loadRadar() {
    try {
      const res = await api.get(`/api/players/${this.data.accountId}/radar?mode=${this.data.mode}&range=${this.data.radarRange}`);
      const items = res.labels.map((label, i) => ({ label, val: res.values[i] }));
      const radar = { ...res, items };
      this.setData({ radar }, () => this.drawRadarCanvas(radar));
    } catch (e) {
      wx.showToast({ title: e.message, icon: 'none' });
    }
  },

  drawRadarCanvas(radar) {
    const query = wx.createSelectorQuery();
    query.select('#radarCanvas').fields({ node: true, size: true }).exec((res) => {
      if (!res || !res[0] || !res[0].node) return;
      const canvas = res[0].node;
      const ctx = canvas.getContext('2d');
      const dpr = wx.getWindowInfo().pixelRatio || 2;
      const W = res[0].width || 300;
      const H = res[0].height || 220;
      canvas.width = W * dpr;
      canvas.height = H * dpr;
      ctx.scale(dpr, dpr);
      ctx.clearRect(0, 0, W, H);

      const isDark = this.data.theme === 'dark';
      const gridColor = isDark ? '#3A3A3E' : '#E5E6EB';
      const fillColor = isDark ? 'rgba(60,126,255,0.24)' : 'rgba(22,93,255,0.18)';
      const strokeColor = isDark ? '#5E96FF' : '#165DFF';
      const textMain = isDark ? '#FFFFFF' : '#1D2129';
      const textSub = isDark ? 'rgba(255,255,255,0.55)' : '#86909C';

      const cx = W / 2, cy = H / 2 + 2, R = 64;
      for (let ring = 1; ring <= 4; ring++) {
        const r = (R / 4) * ring;
        ctx.beginPath();
        for (let i = 0; i < 6; i++) {
          const a = -Math.PI / 2 + (i * Math.PI * 2) / 6;
          const x = cx + r * Math.cos(a), y = cy + r * Math.sin(a);
          if (i === 0) ctx.moveTo(x, y); else ctx.lineTo(x, y);
        }
        ctx.closePath();
        ctx.strokeStyle = gridColor;
        ctx.stroke();
      }
      for (let i = 0; i < 6; i++) {
        const a = -Math.PI / 2 + (i * Math.PI * 2) / 6;
        ctx.beginPath();
        ctx.moveTo(cx, cy);
        ctx.lineTo(cx + R * Math.cos(a), cy + R * Math.sin(a));
        ctx.strokeStyle = gridColor;
        ctx.stroke();
      }
      ctx.beginPath();
      radar.values.forEach((v, i) => {
        const ratio = Math.max(0.1, Math.min(1, v / 100));
        const a = -Math.PI / 2 + (i * Math.PI * 2) / 6;
        const x = cx + R * ratio * Math.cos(a), y = cy + R * ratio * Math.sin(a);
        if (i === 0) ctx.moveTo(x, y); else ctx.lineTo(x, y);
      });
      ctx.closePath();
      ctx.fillStyle = fillColor;
      ctx.fill();
      ctx.strokeStyle = strokeColor;
      ctx.lineWidth = 2;
      ctx.stroke();

      ctx.textAlign = 'center';
      ctx.textBaseline = 'middle';
      radar.values.forEach((v, i) => {
        const a = -Math.PI / 2 + (i * Math.PI * 2) / 6;
        const lx = cx + (R + 26) * Math.cos(a), ly = cy + (R + 20) * Math.sin(a);
        ctx.font = '11px sans-serif';
        ctx.fillStyle = textSub;
        ctx.fillText(radar.labels[i], lx, ly - 7);
        ctx.font = 'bold 12px sans-serif';
        ctx.fillStyle = textMain;
        ctx.fillText(String(v), lx, ly + 8);
      });
    });
  },

  async loadHeroes() {
    this.setData({ heroesLoading: true });
    try {
      const res = await api.get(`/api/players/${this.data.accountId}/heroes?mode=${this.data.mode}`);
      const list = res.heroes || [];
      const maxG = Math.max(1, ...list.map(h => h.games));
      this.setData({
        heroes: list.map(h => ({ ...h, barPct: Math.round((h.games / maxG) * 100) }))
      });
    } finally {
      this.setData({ heroesLoading: false });
    }
  },

  async loadPeers() {
    this.setData({ peersLoading: true });
    try {
      const res = await api.get(`/api/players/${this.data.accountId}/peers`);
      this.setData({ peers: res.peers || [] });
    } finally {
      this.setData({ peersLoading: false });
    }
  },

  async onRefresh() {
    wx.showLoading({ title: '刷新中...' });
    try {
      await api.post(`/api/players/${this.data.accountId}/refresh`, {});
      await this.loadOverview();
      wx.showToast({ title: '已刷新', icon: 'success' });
    } finally {
      wx.hideLoading();
    }
  },

  onEditMmr() {
    if (!this.data.overview || !this.data.overview.relation.isBound) return;
    wx.showModal({
      title: '更新手动天梯分',
      editable: true,
      placeholderText: '输入当前 MMR（如 5325）',
      success: async (res) => {
        const mmr = parseInt(res.content, 10);
        if (!res.confirm || !mmr) return;
        await api.patch(`/api/accounts/${this.data.accountId}`, { manualMmr: mmr });
        wx.showToast({ title: '已保存', icon: 'success' });
        this.loadOverview();
      }
    });
  },

  async onToggleFriend() {
    const ov = this.data.overview;
    if (!ov) return;
    if (ov.relation.friend) {
      await api.del(`/api/relations/FRIEND/${this.data.accountId}`);
      wx.showToast({ title: '已移出好友', icon: 'none' });
      this.loadOverview();
      return;
    }
    wx.showModal({
      title: '添加好友备注',
      editable: true,
      placeholderText: ov.profile.personaName,
      success: async (res) => {
        if (!res.confirm) return;
        await api.post('/api/relations', {
          accountId: this.data.accountId,
          type: 'FRIEND',
          remark: res.content || ov.profile.personaName
        });
        wx.showToast({ title: '已添加好友', icon: 'success' });
        this.loadOverview();
      }
    });
  },

  async onToggleBlacklist() {
    const ov = this.data.overview;
    if (!ov) return;
    if (ov.relation.blacklist) {
      await api.del(`/api/relations/BLACKLIST/${this.data.accountId}`);
      wx.showToast({ title: '已移出黑名单', icon: 'none' });
      this.loadOverview();
      return;
    }
    wx.showModal({
      title: '加入避坑黑名单',
      editable: true,
      placeholderText: '输入避坑理由（如：消极挂机）',
      success: async (res) => {
        if (!res.confirm) return;
        await api.post('/api/relations', {
          accountId: this.data.accountId,
          type: 'BLACKLIST',
          remark: res.content || '避坑玩家',
          tag: '避坑'
        });
        wx.showToast({ title: '已加入黑名单', icon: 'none' });
        this.loadOverview();
      }
    });
  },

  async onBindCurrent() {
    await api.post('/api/accounts', { accountId: this.data.accountId, alias: '我的账号' });
    wx.showToast({ title: '已绑定', icon: 'success' });
    this.loadOverview();
  },

  onCopyId() {
    wx.setClipboardData({ data: this.data.accountId });
  },

  goMatchDetail(e) {
    wx.navigateTo({ url: `/pages/match-detail/index?id=${e.currentTarget.dataset.id}` });
  },

  goOtherPlayer(e) {
    wx.navigateTo({ url: `/pages/player/index?id=${e.currentTarget.dataset.id}` });
  }
});
