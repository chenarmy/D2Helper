const api = require('../../utils/api');

// 同英雄玩家里的数据百分位（OpenDota benchmarks）：[字段, 显示名]
const BENCH_LABELS = [['gold_per_min', 'GPM'], ['hero_damage_per_min', '输出'], ['last_hits_per_min', '补刀'], ['xp_per_min', 'XPM']];

const normItem = (it) => ((it && typeof it === 'object') ? it : { name: String(it || ''), iconUrl: '' });

Page({
  data: {
    theme: 'light',
    matchId: '',
    loading: false,
    error: '',
    detail: null,
    draftRadiant: [],
    draftDire: [],
    // 大于 0 表示刷新失败、页面正在显示本地缓存（值 = 缓存时间）
    staleAt: 0,
    staleText: ''
  },

  onLoad(options) {
    this.setData({
      theme: getApp().globalData.theme || 'light',
      matchId: options.id || ''
    });
    if (options.id) this.loadDetail(false);
  },

  onPullDownRefresh() {
    this.loadDetail(true);
  },

  onRetry() {
    this.loadDetail(true);
  },

  // force = true（下拉刷新）：让服务端放弃缓存重新向 OpenDota 拉一次
  async loadDetail(force) {
    const path = `/api/matches/${this.data.matchId}`;
    const apply = (d) => {
      const all = [...(d.radiant || []), ...(d.dire || [])];
      const maxDmg = Math.max(1, ...all.map(p => p.heroDamage || 0));
      // 好友 / 黑名单 / 与我主号同队记录：看战报时一眼认出熟人。数据来自首页已缓存的接口，没有就不显示
      const rel = this.relationIndex();
      const enrich = (arr) => (arr || []).map(p => {
        const neutral = p.neutralItem ? normItem(p.neutralItem) : null;
        const bench = p.benchmarks || {};
        // 这名玩家所在开黑组的人数（partySize，1 = 单排；旧缓存没有时按组号现算，注意组号 0 也是合法组号）
        const partyN = Math.max(1, Number(p.partySize) || all.filter((x) => x.partyId === p.partyId).length);
        return {
          ...p,
          // 身上的 6 格装备 + 背包（kind = backpack）+ 中立物品（kind = neutral）
          items: [
            ...(p.items || []).map(normItem),
            ...(p.backpack || []).map((it) => ({ ...normItem(it), kind: 'backpack' })),
            ...(neutral ? [{ ...neutral, kind: 'neutral' }] : [])
          ],
          benchItems: BENCH_LABELS
            .filter(([k]) => typeof bench[k] === 'number')
            .map(([k, label]) => ({ label, pct: bench[k], top: bench[k] >= 80 })),
          partyN: partyN > 1 ? partyN : 0,
          relTags: rel.tagsOf(p.accountId),
          dmgK: ((p.heroDamage || 0) / 1000).toFixed(1),
          dmgPct: Math.round(((p.heroDamage || 0) / maxDmg) * 100)
        };
      });
      const draft = d.draft || [];
      this.setData({
        detail: {
          ...d,
          when: api.relativeTime(d.startTime) || d.ago || '',
          radiant: enrich(d.radiant),
          dire: enrich(d.dire)
        },
        draftRadiant: draft.filter((x) => x.team !== 'dire'),
        draftDire: draft.filter((x) => x.team === 'dire'),
        loading: false,
        error: ''
      });
    };
    // 对局结果不会变：本地有缓存就直接显示，再后台校验
    const cached = api.peekCache(path);
    if (cached) apply(cached);
    this.setData({ loading: !cached, staleAt: 0, staleText: '' });
    try {
      await api.revalidate(path, apply, { force });
    } catch (e) {
      if (!cached) {
        this.setData({ error: e.message || '加载失败' });
      } else {
        wx.showToast({ title: '网络异常，当前显示本地缓存数据', icon: 'none' });
      }
    }
    const staleAt = api.staleSince(path);
    this.setData({
      loading: false,
      staleAt,
      staleText: staleAt ? '更新于 ' + api.relativeTime(staleAt / 1000) : ''
    });
  },

  // 从首页 / 我的页面已缓存的接口里整理出关系信息
  relationIndex() {
    const read = (path) => api.peekCache(path) || {};
    const friends = read('/api/relations?type=FRIEND').list || [];
    const blacklist = read('/api/relations?type=BLACKLIST').list || [];
    const accounts = read('/api/accounts').accounts || [];
    const primary = accounts.find((a) => a.isPrimary) || accounts[0];
    const peers = primary ? (read(`/api/players/${primary.accountId}/peers`).peers || []) : [];
    return {
      tagsOf(accountId) {
        if (!accountId) return [];
        const tags = [];
        if (blacklist.some((r) => r.accountId === accountId)) tags.push({ text: '避坑', cls: 'a-tag-red' });
        if (friends.some((r) => r.accountId === accountId)) tags.push({ text: '好友', cls: 'a-tag-green' });
        const peer = peers.find((p) => p.accountId === accountId);
        if (peer && peer.withGames > 0) tags.push({ text: `与我同队 ${peer.withGames} 场`, cls: 'a-tag-blue' });
        return tags;
      }
    };
  },

  // 装备图标加载失败时回退为文字（例如图标域名尚未加入小程序后台的 downloadFile 白名单）。
  // 玩家数据在 detail.radiant / detail.dire 下面，路径要从 detail 写起
  onItemImgError(e) {
    const { team, p, i } = e.currentTarget.dataset;
    this.setData({ [`detail.${team}[${p}].items[${i}].iconUrl`]: '' });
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
