const api = require('../../utils/api');
const icons = require('../../utils/icons');
const imageCache = require('../../utils/imageCache');
const dota = require('../../utils/dota');

Page({
  data: {
    theme: 'light',
    icons: icons.light,
    accounts: [],
    friendsCount: 0,
    blacklistCount: 0,
    // Steam 物品库存入口的副标题：设置拿到前是默认文案，之后是"已配置 Key …"/"还没有填写…"
    steamSub: '饰品 / 信使 / 守卫',
    // 图片缓存状态
    imgCacheSub: '头像、英雄与物品图标自动持久缓存',
    prefetchingImages: false,
    // 账号列表的"管理"状态：显示设主号 / 解绑按钮
    manage: false,
    // 大于 0 表示有接口刷新失败、页面正在显示本地缓存（值 = 缓存时间）
    staleAt: 0,
    staleText: ''
  },

  onShow() {
    // 头像下载过一次就用本地文件（见 utils/imageCache.js）
    imageCache.attach(this);
    const theme = getApp().globalData.theme || 'light';
    this.setData({ theme, icons: icons[theme] || icons.light });
    this.loadData();
    this.loadSteamEntry();
    this.syncImgCacheStats();
  },

  syncImgCacheStats() {
    if (this.data.prefetchingImages) return;
    const s = imageCache.stats();
    this.setData({ imgCacheSub: `已缓存 ${s.files} 张 · ${imageCache.formatBytes(s.bytes)}（自动持久保存）` });
  },

  onImgCacheTap() {
    if (this.data.prefetchingImages) {
      wx.showToast({ title: '正在预缓存图标，请稍候', icon: 'none' });
      return;
    }
    wx.showActionSheet({
      itemList: ['预缓存英雄与物品图标', '清空图片缓存'],
      success: (res) => {
        if (res.tapIndex === 0) this.prefetchImages();
        else if (res.tapIndex === 1) this.clearImages();
      },
      fail: () => {}
    });
  },

  async prefetchImages() {
    this.setData({ prefetchingImages: true, imgCacheSub: '正在收集图标列表...' });
    let heroUrls = [];
    try {
      const board = api.peekCache(dota.BOARD_PATH) || await api.get(dota.BOARD_PATH);
      heroUrls = ((board && board.list) || []).map((h) => h.heroIconUrl).filter(Boolean);
    } catch (e) {}
    const urls = heroUrls.concat(dota.staticItemIconUrls());
    try {
      const res = await imageCache.prefetch(urls, (done, total) => {
        this.setData({ imgCacheSub: total > 0 ? `正在预缓存图标 ${done}/${total}...` : '全部图标已缓存' });
      });
      this.setData({ prefetchingImages: false });
      this.syncImgCacheStats();
      wx.showToast({
        title: res.total > 0 ? `已缓存 ${res.cached}/${res.total} 张图标` : '全部图标已缓存',
        icon: 'none'
      });
    } catch (e) {
      this.setData({ prefetchingImages: false });
      this.syncImgCacheStats();
      wx.showToast({ title: '预缓存失败，请检查网络或域名配置', icon: 'none' });
    }
  },

  async clearImages() {
    const bytes = await imageCache.clearAll();
    this.syncImgCacheStats();
    wx.showToast({ title: `已清空 ${imageCache.formatBytes(bytes)}`, icon: 'none' });
  },

  // Steam 物品库存入口的副标题：本地缓存先给，再后台校验。拿不到就保持默认文案，不弹提示
  loadSteamEntry() {
    const token = this._steamReq = (this._steamReq || 0) + 1;
    const apply = (d) => {
      if (token !== this._steamReq) return;
      this.setData({ steamSub: dota.steamSubText(d) });
    };
    const cached = api.peekCache(dota.STEAM_SETTINGS_PATH);
    if (cached) apply(cached);
    api.revalidate(dota.STEAM_SETTINGS_PATH, apply).catch(() => {});
  },

  async loadData() {
    const token = this._loadReq = (this._loadReq || 0) + 1;
    const isLatest = () => token === this._loadReq;
    const applyAccounts = (d) => { if (isLatest()) this.setData({ accounts: (d.accounts || []).map((a) => ({ ...a, initial: String(a.personaName || 'ID').slice(0, 2) })) }); };
    const applyFriends = (d) => { if (isLatest()) this.setData({ friendsCount: (d.list || []).length }); };
    const applyBlacklist = (d) => { if (isLatest()) this.setData({ blacklistCount: (d.list || []).length }); };
    const jobs = [
      ['/api/accounts', applyAccounts],
      ['/api/relations?type=FRIEND', applyFriends],
      ['/api/relations?type=BLACKLIST', applyBlacklist]
    ];
    // 本地有缓存就先秒开，再后台校验最新数据
    const hasCache = jobs.map(([path, apply]) => {
      const cached = api.peekCache(path);
      if (cached) apply(cached);
      return !!cached;
    }).some(Boolean);
    this.setData({ staleAt: 0, staleText: '' });
    const errors = await Promise.all(jobs.map(([path, apply]) =>
      api.revalidate(path, apply).catch(e => e)
    ));
    if (!isLatest()) return;
    // 有接口刷新失败、页面正显示它的本地缓存时，顶部给出提示
    const staleAt = api.staleSinceAny(jobs.map(([path]) => path));
    this.setData({
      staleAt,
      staleText: staleAt ? '更新于 ' + api.relativeTime(staleAt / 1000) : ''
    });
    const firstError = errors.find(Boolean);
    if (firstError && !hasCache) wx.showToast({ title: firstError.message || '加载失败', icon: 'none' });
  },

  onRetry() {
    this.loadData();
  },

  onToggleManage() {
    this.setData({ manage: !this.data.manage });
  },

  // ==================== 数据备份与恢复 ====================
  // 备份内容复制到剪贴板（各端通用），同时存成文件，可以发送到聊天 / 文件传输助手
  async onExportBackup() {
    wx.showLoading({ title: '导出中...' });
    let res;
    try {
      res = await api.exportBackup();
    } catch (e) {
      wx.hideLoading();
      wx.showToast({ title: e.message, icon: 'none' });
      return;
    }
    wx.hideLoading();
    wx.showModal({
      title: '备份已复制到剪贴板',
      content: `包含 ${res.accounts} 个账号、${res.relations} 条好友 / 关注 / 黑名单。请把剪贴板里的内容保存好，换设备后用「导入备份」粘贴即可恢复。`,
      confirmText: '发送备份文件',
      cancelText: '完成',
      success: (r) => {
        if (!r.confirm || !wx.shareFileMessage) return;
        wx.shareFileMessage({ filePath: res.filePath, fileName: 'd2pulse-backup.json', fail: () => {} });
      }
    });
  },

  onImportBackup() {
    wx.showActionSheet({
      itemList: ['从聊天选择备份文件', '粘贴剪贴板里的备份'],
      success: (r) => this.importFrom(r.tapIndex === 0 ? api.chooseBackupFile() : api.readClipboard()),
      fail: () => {}
    });
  },

  // readPromise resolve 备份文件的文本内容
  async importFrom(readPromise) {
    let backup;
    try {
      backup = api.parseBackup(await readPromise);
    } catch (e) {
      if (e.message !== '已取消') wx.showToast({ title: e.message, icon: 'none' });
      return;
    }
    wx.showModal({
      title: '导入备份',
      content: `将导入 ${backup.accounts.length} 个账号、${backup.relations.length} 条好友 / 关注 / 黑名单，与现有数据合并。继续？`,
      success: async (r) => {
        if (!r.confirm) return;
        wx.showLoading({ title: '导入中...' });
        try {
          const res = await api.importBackup(backup);
          wx.hideLoading();
          wx.showToast({ title: `已导入 ${res.importedAccounts} 个账号、${res.importedRelations} 条关系`, icon: 'none' });
          this.loadData();
        } catch (e) {
          wx.hideLoading();
          wx.showToast({ title: e.message, icon: 'none' });
        }
      }
    });
  },

  onToggleTheme() {
    const next = this.data.theme === 'light' ? 'dark' : 'light';
    getApp().setTheme(next);
    this.setData({ theme: next });
  },

  onBindTap() {
    wx.showModal({
      title: '绑定 Dota 2 账号',
      editable: true,
      placeholderText: '输入 32位游戏 ID 或 17位 SteamID',
      success: async (res) => {
        if (!res.confirm || !res.content) return;
        try {
          await api.post('/api/accounts', {
            accountId: res.content.trim(),
            alias: this.data.accounts.length === 0 ? '主号' : '小号'
          });
          wx.showToast({ title: '绑定成功', icon: 'success' });
          this.loadData();
        } catch (e) {
          wx.showToast({ title: e.message, icon: 'none' });
        }
      }
    });
  },

  async onSetPrimary(e) {
    const id = e.currentTarget.dataset.id;
    await api.patch(`/api/accounts/${id}`, { isPrimary: true });
    wx.showToast({ title: '已设为主号', icon: 'success' });
    this.loadData();
  },

  async onUnbind(e) {
    const id = e.currentTarget.dataset.id;
    await api.del(`/api/accounts/${id}`);
    wx.showToast({ title: '已解绑', icon: 'none' });
    this.loadData();
  },

  goPlayer(e) { wx.navigateTo({ url: `/pages/player/index?id=${e.currentTarget.dataset.id}` }); },
  goFriends() { wx.navigateTo({ url: '/pages/friends/index' }); },
  goBlacklist() { wx.navigateTo({ url: '/pages/blacklist/index' }); },
  goSteam() { wx.navigateTo({ url: '/pages/steam/index' }); }
});
