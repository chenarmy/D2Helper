const api = require('../../utils/api');
const icons = require('../../utils/icons');
const imageCache = require('../../utils/imageCache');
const dota = require('../../utils/dota');

// 同英雄对比（OpenDota benchmarks 的百分位）：[字段, 显示名]。界面上写成"前 x%"，比没有刻度的小柱子看得懂
const BENCH_LABELS = [['gold_per_min', '经济'], ['hero_damage_per_min', '输出'], ['last_hits_per_min', '补刀'], ['xp_per_min', '经验']];

// MVP 等标记的配色（与服务端的 badges 文字对应）
const BADGE_CLS = { MVP: 'a-tag-orange', '魂': 'a-tag-purple', '输出王': 'a-tag-red', '承伤王': 'a-tag-green' };

const normItem = (it) => ((it && typeof it === 'object') ? it : { name: String(it || ''), iconUrl: '' });

const fmtK = (v) => {
  const n = Number(v) || 0;
  return n >= 1000 ? `${(n / 1000).toFixed(1)}k` : String(n);
};
const fmtPct = (v) => `${(Number(v) || 0).toFixed(1)}%`;

Page({
  data: {
    theme: 'light',
    icons: icons.light,
    matchId: '',
    loading: false,
    error: '',
    detail: null,
    draftRadiant: [],
    draftDire: [],
    bpExpanded: false,
    bpPickCount: 0,
    bpBanCount: 0,
    // 数据页签：overview（总览）| combat（输出）| econ（经济）
    viewTab: 'overview',
    // 大于 0 表示刷新失败、页面正在显示本地缓存（值 = 缓存时间）
    staleAt: 0,
    staleText: ''
  },

  onLoad(options) {
    // 英雄图 / 装备图标下载过一次就用本地文件（见 utils/imageCache.js）
    imageCache.attach(this);
    const theme = getApp().globalData.theme || 'light';
    this.setData({
      theme,
      icons: icons[theme] || icons.light,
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

  onViewTabTap(e) {
    const tab = e.currentTarget.dataset.tab;
    if (tab && tab !== this.data.viewTab) this.setData({ viewTab: tab });
  },

  onToggleBp() {
    this.setData({ bpExpanded: !this.data.bpExpanded });
  },

  noop() {},

  onTogglePlayer(e) {
    const { team, pi } = e.currentTarget.dataset;
    if (!team || pi == null) return;
    const list = (this.data.detail && this.data.detail[team]) || [];
    if (!list[pi]) return;
    const key = `detail.${team}[${pi}].expanded`;
    this.setData({ [key]: !list[pi].expanded });
  },

  // force = true（下拉刷新）：让服务端放弃缓存重新向 OpenDota 拉一次
  async loadDetail(force) {
    const path = `/api/matches/${this.data.matchId}`;
    const apply = (d) => {
      const all = [...(d.radiant || []), ...(d.dire || [])];
      // 横条的刻度：各项数据在本场 10 人里的最大值（最大的人横条拉满）
      const maxOf = (pick) => Math.max(1, ...all.map((p) => Number(pick(p)) || 0));
      const max = {
        damage: maxOf((p) => p.heroDamage),
        net: maxOf((p) => p.netWorth),
        tower: maxOf((p) => p.towerDamage),
        healing: maxOf((p) => p.heroHealing),
        gpm: maxOf((p) => p.gpm),
        xpm: maxOf((p) => p.xpm),
        lastHits: maxOf((p) => p.lastHits),
        wards: maxOf((p) => (Number(p.obsPlaced) || 0) + (Number(p.senPlaced) || 0)),
        taken: maxOf((p) => p.damageTaken)
      };
      // 一条数据条：名称、数值、占本场最大值的百分比（非有限值不应该出现，出现时按 0 处理）。颜色统一用队伍色
      const bar = (label, value, v, maxValue) => {
        const n = Number.isFinite(Number(v)) ? Number(v) : 0;
        return { label, value, pct: Math.max(3, Math.min(100, Math.round((n / maxValue) * 100))) };
      };
      // 好友 / 黑名单 / 与我主号同队记录：看战报时一眼认出熟人。数据来自首页已缓存的接口，没有就不显示
      const rel = this.relationIndex();
      // 保留同场刷新前的展开状态
      const prevExpanded = {};
      if (this.data.detail && String(this.data.detail.matchId) === String(d.matchId)) {
        (this.data.detail.radiant || []).forEach((x, idx) => { if (x.expanded) prevExpanded[`radiant-${idx}`] = true; });
        (this.data.detail.dire || []).forEach((x, idx) => { if (x.expanded) prevExpanded[`dire-${idx}`] = true; });
      }
      const enrich = (arr, teamKey) => (arr || []).map((p, idx) => {
        const neutral = p.neutralItem ? normItem(p.neutralItem) : null;
        const bench = p.benchmarks || {};
        // 这名玩家所在开黑组的人数（partySize，1 = 单排；旧缓存没有时按组号现算，注意组号 0 也是合法组号）
        const partyN = Math.max(1, Number(p.partySize) || all.filter((x) => x.partyId === p.partyId).length);
        // 这一局的评分：服务端按同英雄玩家的数据百分位 + KDA + 胜负算好（满分 9.9）；旧缓存里没有时显示 --
        const hasRating = p.rating != null && Number.isFinite(Number(p.rating));
        // 身上的 6 格装备 + 背包（kind = backpack）+ 中立物品（kind = neutral）；lead 标出背包 / 中立这一段的起点（前面画一条竖线）
        let led = false;
        const items = [
          ...(p.items || []).map(normItem),
          ...(p.backpack || []).map((it) => ({ ...normItem(it), kind: 'backpack' })),
          ...(neutral ? [{ ...neutral, kind: 'neutral' }] : [])
        ].map((it, n) => {
          const entry = { ...it, key: n };
          if (it.kind && !led) {
            entry.lead = true;
            led = true;
          }
          return entry;
        });
        const badgeList = (p.badges || []).map((text) => ({ text, cls: BADGE_CLS[text] || 'a-tag-blue' }));
        const relTags = rel.tagsOf(p.accountId);
        const quickRelTags = relTags.filter((t) => t.text === '避坑' || t.text === '好友').slice(0, 1);
        const metrics = [
          { label: 'GPM', value: String(p.gpm || 0) },
          { label: 'XPM', value: String(p.xpm || 0) },
          { label: '正 / 反补', value: `${p.lastHits || 0} / ${p.denies || 0}` },
          { label: '建筑伤害', value: fmtK(p.towerDamage) },
          { label: '治疗队友', value: fmtK(p.heroHealing) },
          { label: '真 / 假眼', value: `${p.senPlaced || 0} / ${p.obsPlaced || 0}` }
        ];
        if (p.damageTaken != null) metrics.push({ label: '承受伤害', value: fmtK(p.damageTaken) });
        const combatSummary = `推塔 ${fmtK(p.towerDamage)} · 治疗 ${fmtK(p.heroHealing)} · 眼 ${p.senPlaced || 0}/${p.obsPlaced || 0}${p.damageTaken != null ? ` · 承伤 ${fmtK(p.damageTaken)}` : ''}`;
        const econSummary = `GPM ${p.gpm || 0} · XPM ${p.xpm || 0} · 补刀 ${p.lastHits || 0}/${p.denies || 0}`;
        return {
          ...p,
          expanded: Boolean(prevExpanded[`${teamKey}-${idx}`]),
          isMvp: (p.badges || []).includes('MVP'),
          badges: badgeList,
          topBadges: badgeList.slice(0, 2),
          quickRelTags,
          // 段位徽章：内置的段位图 + 星星（冠绝写名次），服务端给的 rankTier / leaderboardRank
          medal: dota.medal(p.rankTier, p.leaderboardRank),
          items,
          tight: items.length > 8,
          // 同英雄玩家里的百分位：换算成"前 x%"（进前 20% 的标金色）
          benchItems: BENCH_LABELS
            .filter(([k]) => typeof bench[k] === 'number')
            .map(([k, label]) => {
              const topPct = Math.min(99, Math.max(1, 100 - Math.round(bench[k])));
              return { label, top: topPct <= 20, text: `前 ${topPct}%` };
            }),
          bars: [
            bar('输出', fmtK(p.heroDamage), p.heroDamage, max.damage),
            bar('经济', fmtK(p.netWorth), p.netWorth, max.net),
            bar('参战', fmtPct(p.killParticipation), Number(p.killParticipation) / 100, 1)
          ],
          heroDmgBar: bar('输出', fmtK(p.heroDamage), p.heroDamage, max.damage),
          netBar: bar('经济', fmtK(p.netWorth), p.netWorth, max.net),
          combatSummary,
          econSummary,
          metrics,
          partyN: partyN > 1 ? partyN : 0,
          relTags,
          ratingText: hasRating ? Number(p.rating).toFixed(1) : '--',
          ratingTier: hasRating ? (p.ratingTier || 'normal') : 'none'
        };
      });
      // 头部的双方对比：左天辉右夜魇，横条是天辉占的比重
      const cmpOf = (label, a, b) => {
        const left = Number(a) || 0;
        const right = Number(b) || 0;
        return { label, left: fmtK(left), right: fmtK(right), pct: Math.round((left / Math.max(1, left + right)) * 100) };
      };
      // BP：每队先摆选用的英雄，禁用的接在后面（5 列一格，行列对齐）
      const draft = d.draft || [];
      const bpPickCount = draft.filter((x) => Boolean(x.isPick)).length;
      const bpBanCount = draft.length - bpPickCount;
      const byOrder = (a, b) => (a.order || 0) - (b.order || 0);
      const draftOf = (wantDire) => draft
        .filter((x) => (x.team === 'dire') === wantDire)
        .sort((a, b) => (Number(Boolean(a.isPick)) < Number(Boolean(b.isPick)) ? 1 : Number(Boolean(a.isPick)) > Number(Boolean(b.isPick)) ? -1 : byOrder(a, b)));
      this.setData({
        detail: {
          ...d,
          when: api.relativeTime(d.startTime) || d.ago || '',
          radiant: enrich(d.radiant, 'radiant'),
          dire: enrich(d.dire, 'dire'),
          cmp: [
            cmpOf('经济', d.radiantNetWorth, d.direNetWorth),
            cmpOf('伤害', d.radiantHeroDamage, d.direHeroDamage),
            cmpOf('推塔', d.radiantTowerDamage, d.direTowerDamage)
          ]
        },
        draftRadiant: draftOf(false),
        draftDire: draftOf(true),
        bpPickCount,
        bpBanCount,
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

  // 装备图标加载失败：本地缓存文件丢了就换回网络地址重试，网络图也失败就回退为文字
  // （例如图标域名尚未加入小程序后台的 downloadFile 白名单）。
  // 玩家数据在 detail.radiant / detail.dire 下面，路径要从 detail 写起
  onItemImgError(e) {
    const { team, p, i } = e.currentTarget.dataset;
    imageCache.imgError(this, `detail.${team}[${p}].items[${i}].iconUrl`);
  },

  // 点一下装备图标打开物品资料（catchtap，不会连带触发整行的 onPlayerTap）；
  // 旧缓存里的装备只有名字没有编号：只提示名称
  onItemTap(e) {
    const { id, name } = e.currentTarget.dataset;
    if (id) {
      wx.navigateTo({ url: `/pages/item/index?id=${id}` });
      return;
    }
    wx.showToast({ title: name || '', icon: 'none' });
  },

  // 点英雄名打开英雄资料（catchtap：不再触发这一行的"打开玩家"）
  onHeroTap(e) {
    const id = e.currentTarget.dataset.hero;
    if (id) wx.navigateTo({ url: `/pages/hero/index?id=${id}` });
  },

  onPlayerTap(e) {
    const { id, pub } = e.currentTarget.dataset;
    if (!pub || !id) {
      wx.showToast({ title: '该玩家未公开比赛数据', icon: 'none' });
      return;
    }
    wx.navigateTo({ url: `/pages/player/index?id=${id}` });
  },

  // 点评分：说明它是怎么算的（catchtap：不再触发这一行的"打开玩家"）
  onRatingTap() {
    wx.showModal({
      title: '评分怎么算的',
      content: '以同英雄玩家的数据百分位为主（经济、经验、击杀、助攻、补刀、输出、推塔），再加上 KDA 和胜负综合得出，满分 9.9，所以辅助不会因为经济低而吃亏。没有百分位数据的对局只看 KDA 和参战率。',
      showCancel: false,
      confirmText: '知道了'
    });
  },

  onCopyMatchId() {
    wx.setClipboardData({ data: this.data.matchId });
  }
});
