const api = require('../../utils/api');
const icons = require('../../utils/icons');
const pros = require('../../utils/pros');
const esports = require('../../utils/esports');
const imageCache = require('../../utils/imageCache');

// 胜率榜默认只摆前 16 个（4 行 × 4 列），其余的按一下再展开
const DEFAULT_SHOWN = 16;

const picksText = (n) => Number(n) >= 10000 ? `${(Number(n) / 10000).toFixed(1).replace(/\.0$/, '')}万场` : `${n || 0}场`;

Page({
  data: {
    theme: 'light',
    icons: icons.light,
    role: 'all',
    loading: false,
    heroes: [],
    shownHeroes: [],
    expanded: false,
    // 职业选手榜：由服务端每天同步，这里只摆前一排
    proStrip: [],
    proTotal: 0,
    // 赛事中心入口卡的副标题
    esportsSub: '赛果 · 赛事',
    esportsLive: false
  },

  onShow() {
    // 英雄图 / 头像下载过一次就用本地文件（见 utils/imageCache.js）
    imageCache.attach(this);
    const theme = getApp().globalData.theme || 'light';
    this.setData({ theme, icons: icons[theme] || icons.light });
    if (!this.data.heroes.length) this.loadMeta();
    this.loadPros();
    this.loadEsportsEntry();
  },

  onRoleTap(e) {
    this.setData({ role: e.currentTarget.dataset.role, expanded: false });
    this.loadMeta();
  },

  onToggleExpanded() {
    this.setData({ expanded: !this.data.expanded }, () => this.applyHeroes());
  },

  async loadMeta() {
    const token = this._metaReq = (this._metaReq || 0) + 1;
    const path = `/api/meta/heroes?role=${this.data.role}`;
    const apply = (res) => {
      if (token !== this._metaReq) return;
      this.setData({
        heroes: (res.list || []).map((h, i) => ({
          ...h,
          rank: i + 1,
          top: i < 3,
          picksText: picksText(h.picks),
          rateCls: h.winRate >= 50 ? 'up' : 'down'
        })),
        loading: false
      });
      this.applyHeroes();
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
  },

  applyHeroes() {
    const { heroes, expanded } = this.data;
    this.setData({ shownHeroes: expanded ? heroes : heroes.slice(0, DEFAULT_SHOWN) });
  },

  // 本地缓存或内置快照先摆出来，再向服务端校验
  loadPros() {
    const token = this._proReq = (this._proReq || 0) + 1;
    pros.loadProScene((scene) => {
      if (token !== this._proReq) return;
      this.setData({ proStrip: pros.strip(scene, 10), proTotal: scene.total || 0 });
    });
  },

  // 图片加载失败：本地缓存文件丢了就换回网络地址重试，网络图也失败就清掉地址（格子留底色和文字，头像留缩写）
  onImgError(e) {
    imageCache.imgError(this, e.currentTarget.dataset.path);
  },

  // 赛事中心入口卡的副标题：本地缓存先给出来，再后台校验。拿不到就保持默认文案，不弹提示
  loadEsportsEntry() {
    const token = this._esReq = (this._esReq || 0) + 1;
    const apply = (d) => {
      if (token !== this._esReq || !esports.usableOverview(d)) return;
      const n = (d.live && d.live.length) || 0;
      this.setData({
        esportsSub: n > 0 ? `${n} 场进行中` : '赛果 · 赛事',
        esportsLive: n > 0
      });
    };
    const cached = api.peekCache(esports.OVERVIEW_PATH);
    if (cached) apply(cached);
    api.revalidate(esports.OVERVIEW_PATH, apply).catch(() => {});
  },

  goPlayer(e) {
    wx.navigateTo({ url: `/pages/player/index?id=${e.currentTarget.dataset.id}` });
  },

  goPros() {
    wx.navigateTo({ url: '/pages/pros/index' });
  },

  goEsports() {
    wx.navigateTo({ url: '/pages/esports/index' });
  },

  // 英雄资料库：英雄榜（按段位 / 位置看胜率）→ 点进去是英雄资料（技能 / 天赋 / 克制 / 出装 / 改动）
  goHeroBoard() {
    wx.navigateTo({ url: '/pages/hero-board/index' });
  },

  goItems() {
    wx.navigateTo({ url: '/pages/items/index' });
  }
});
