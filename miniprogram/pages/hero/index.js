const api = require('../../utils/api');
const icons = require('../../utils/icons');
const imageCache = require('../../utils/imageCache');
const dota = require('../../utils/dota');

Page({
  data: {
    theme: 'light',
    icons: icons.light,
    heroId: '',
    // 页签：概况 | 克制 | 攻略 | 改动（后三个切到时才加载）
    tab: 'overview',
    loading: false,
    error: '',
    // 头部：名字、属性 / 攻击类型、定位、难度、胜率 / 选择率 / 场次；封面用英雄图
    head: null,
    heroBg: '',
    // 等级滑块 1~30，驱动下面的属性和技能描述
    level: 1,
    stats: null,
    // 技能图标行 + 选中的那个技能的详情
    abilities: [],
    abilityIndex: 0,
    ability: null,
    // 天赋（接口原样）和整理好的左右两列
    talents: [],
    talentPairs: [],
    bio: '',
    // 克制 / 攻略 / 改动：按页签懒加载，各对应一个接口
    counters: null,
    builds: null,
    changes: null,
    // 当前页签的数据正在加载 / 加载失败（没有数据时才显示）
    partLoading: false,
    partError: '',
    // 大于 0 表示有接口刷新失败、页面正在显示本地缓存（值 = 缓存时间）
    staleAt: 0,
    staleText: ''
  },

  onLoad(options) {
    // 英雄图 / 技能图标下载过一次就用本地文件（见 utils/imageCache.js）
    imageCache.attach(this);
    this.applyTheme();
    const heroId = dota.normId(options.id);
    this.setData({ heroId });
    if (!heroId) {
      this.setData({ loading: false, error: '缺少英雄编号' });
      return;
    }
    this.loadInfo();
  },

  onShow() {
    // onLoad 已经加载过就不再重复请求；只调用 onShow 的运行环境也能把数据拉出来
    imageCache.attach(this);
    this.applyTheme();
    if (!this._req && this.data.heroId) this.loadInfo();
  },

  onPullDownRefresh() {
    // 当前页签的数据一起校验（概况 + 克制 / 攻略 / 改动中的一个）
    const part = this.data.tab;
    const jobs = [this.loadInfo()];
    if (part !== 'overview') jobs.push(this.fetchPart(part));
    Promise.all(jobs).finally(() => wx.stopPullDownRefresh());
  },

  onRetry() {
    this.loadInfo();
    if (this.data.tab !== 'overview') this.fetchPart(this.data.tab);
  },

  onPartRetry() {
    this.fetchPart(this.data.tab);
  },

  applyTheme() {
    const theme = getApp().globalData.theme || 'light';
    this.setData({ theme, icons: icons[theme] || icons.light });
  },

  // 概况：本地缓存先秒开，再后台校验
  async loadInfo() {
    // 请求令牌：下拉刷新和后台校验重叠时只让最后一次请求的结果生效
    const token = this._req = (this._req || 0) + 1;
    const path = dota.heroPath(this.data.heroId);
    const apply = (d) => {
      if (token !== this._req || !dota.usableHero(d)) return;
      this._info = d;
      wx.setNavigationBarTitle({ title: d.name || '英雄资料' });
      this.renderAll();
    };
    const cached = api.peekCache(path);
    const hasCache = dota.usableHero(cached);
    if (hasCache) apply(cached);
    this.setData({ loading: !hasCache, error: '', staleAt: 0, staleText: '' });
    let failed = null;
    try {
      await api.revalidate(path, apply);
    } catch (e) {
      failed = e;
    }
    if (token !== this._req) return;
    this.setData({ loading: false });
    if (failed) {
      if (hasCache) {
        wx.showToast({ title: '网络异常，当前显示本地缓存数据', icon: 'none' });
      } else {
        this.setData({ error: failed.message || '加载失败' });
      }
    }
    this.syncStale();
  },

  // 把概况数据整理成能直接画的结构（头部、等级属性、技能、天赋、背景故事）
  renderAll() {
    const d = this._info || {};
    const abilities = (d.abilities || []).map((a, i) => ({ ...a, ...dota.abilityIcon(a, i), iconUrl: a.img || '' }));
    const idx = Math.min(this.data.abilityIndex, Math.max(0, abilities.length - 1));
    this.setData({
      head: dota.heroHead(d),
      heroBg: d.heroIconUrl || '',
      abilities,
      abilityIndex: idx,
      ability: dota.abilityDetail(abilities[idx], this.data.level),
      stats: dota.heroStats(d, this.data.level),
      talents: d.talents || [],
      talentPairs: dota.talentPairs(d.talents),
      bio: d.bio || ''
    });
  },

  // 这个页面用到的接口里有没有"刷新失败、正在显示本地缓存"的，有则在顶部提示
  syncStale() {
    const staleAt = api.staleSincePrefix(dota.STALE_PREFIX);
    this.setData({ staleAt, staleText: staleAt ? '更新于 ' + api.relativeTime(staleAt / 1000) : '' });
  },

  // ==================== 等级滑块 ====================
  // 拖动中（bindchanging）和松手（bindchange）都只重画属性和技能详情两块，不整页 setData
  onLevelChanging(e) {
    this.applyLevel(e.detail.value);
  },

  onLevelChange(e) {
    this.applyLevel(e.detail.value);
  },

  onLevelTap(e) {
    this.applyLevel(this.data.level + Number(e.currentTarget.dataset.delta));
  },

  applyLevel(value) {
    const lv = Math.max(1, Math.min(30, Math.floor(Number(value) || 1)));
    if (lv === this.data.level || !this._info) return;
    this.setData({
      level: lv,
      stats: dota.heroStats(this._info, lv),
      ability: dota.abilityDetail(this.data.abilities[this.data.abilityIndex], lv)
    });
  },

  // 换一个技能：详情按当前等级重新算
  onAbilityTap(e) {
    const i = Number(e.currentTarget.dataset.i) || 0;
    const ab = this.data.abilities[i];
    if (!ab) return;
    this.setData({ abilityIndex: i, ability: dota.abilityDetail(ab, this.data.level) });
  },

  // ==================== 页签：克制 / 攻略 / 改动 ====================
  onTabTap(e) {
    const tab = String(e.currentTarget.dataset.tab || '');
    if (!dota.PART_LABELS[tab] && tab !== 'overview') return;
    if (tab === this.data.tab) return;
    this.setData({ tab });
    this.syncPartState();
    if (tab !== 'overview') this.loadPart(tab);
  },

  // 当前页签的加载 / 失败状态（只看得到当前页签的）
  syncPartState() {
    const tab = this.data.tab;
    const has = Boolean(this.data[tab]);
    const part = tab !== 'overview';
    this.setData({
      partLoading: part && !has && Boolean(this._partLoading && this._partLoading[tab]),
      partError: part && !has ? ((this._partErrors && this._partErrors[tab]) || '') : ''
    });
  },

  // 切到某个页签才加载它的数据；每个页签只取一次（之后由下拉刷新 / 重试校验）
  loadPart(part) {
    if (this.data[part]) return Promise.resolve();
    return this.fetchPart(part);
  },

  // 取某个页签的数据：本地缓存先画，再后台校验。失败且没有数据时记下错误（只对停在这个页签上的用户显示）
  async fetchPart(part) {
    if (this._partLoading && this._partLoading[part]) return;
    this._partLoading = this._partLoading || {};
    this._partLoading[part] = true;
    if (this._partErrors) delete this._partErrors[part];
    this.syncPartState();
    const path = dota.heroPartPath(this.data.heroId, part);
    const apply = (d) => {
      const view = dota.partView(part, d);
      if (view) this.setData({ [part]: view });
    };
    const cached = api.peekCache(path);
    if (cached) apply(cached);
    this.syncPartState();
    let failed = null;
    try {
      await api.revalidate(path, apply);
    } catch (e) {
      failed = e;
    }
    this._partLoading[part] = false;
    if (failed && !this.data[part]) {
      this._partErrors = this._partErrors || {};
      this._partErrors[part] = `${dota.PART_LABELS[part]}加载失败：${failed.message || '网络异常'}`;
    }
    this.syncPartState();
    this.syncStale();
  },

  // ==================== 跳转 ====================
  goHero(e) {
    const id = e.currentTarget.dataset.id;
    if (id) wx.navigateTo({ url: `/pages/hero/index?id=${id}` });
  },

  goItem(e) {
    const id = e.currentTarget.dataset.id;
    if (id) wx.navigateTo({ url: `/pages/item/index?id=${id}` });
  },

  // 图片加载失败：本地缓存文件丢了就换回网络地址重试，网络图也失败就清掉地址（格子里留缩写 / 图标位留空）
  onImgError(e) {
    imageCache.imgError(this, e.currentTarget.dataset.path);
  }
});
