const icons = require('../../utils/icons');
const pros = require('../../utils/pros');

// 职业选手榜：按队伍分组，可按选手或队伍搜索。名单由服务端每天同步，见 utils/pros.js
Page({
  data: {
    theme: 'light',
    icons: icons.light,
    scene: null,
    cards: [],
    meta: '',
    query: ''
  },

  onLoad() {
    const theme = getApp().globalData.theme || 'light';
    this.setData({ theme, icons: icons[theme] || icons.light });
    this.load();
  },

  load() {
    const token = this._req = (this._req || 0) + 1;
    pros.loadProScene((scene) => {
      if (token !== this._req) return;
      this._scene = scene;
      this.setData({
        scene,
        meta: pros.metaText(scene),
        cards: pros.teamCards(scene, this.data.query)
      });
    });
  },

  onSearchInput(e) {
    const query = e.detail.value || '';
    this.setData({ query, cards: pros.teamCards(this._scene, query) });
  },

  onClearSearch() {
    this.setData({ query: '', cards: pros.teamCards(this._scene, '') });
  },

  // 图片加载失败：清掉地址（队标换成缩写，头像换成缩写）
  onImgError(e) {
    const path = e.currentTarget.dataset.path;
    if (path) this.setData({ [path]: '' });
  },

  goPlayer(e) {
    wx.navigateTo({ url: `/pages/player/index?id=${e.currentTarget.dataset.id}` });
  }
});
