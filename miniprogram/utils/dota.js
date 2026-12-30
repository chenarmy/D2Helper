// 英雄榜 / 英雄资料 / 物品资料 / 段位徽章（v1.5.0）的公共部分：接口路径、把 /api/meta/* 的数据整理成页面直接能画的
// 结构、段位图片、按等级算属性。数据都来自服务端（Valve 官方数据 + OpenDota 统计，见 docs/hero-item-data.md），
// 小程序不直接请求 Valve / OpenDota。statsAtLevel / resolveDescLevel 和服务端 textUtil.js 是同一套公式（三个原生端
// 也各有一份），改一处要四处一起改。
const api = require('./api');
const { ITEM_INFO } = require('./itemInfo');

// 这几个页面用到的接口都在这个前缀下，"刷新失败、正在显示本地缓存"的提示按前缀取
const STALE_PREFIX = '/api/meta/';
const BOARD_PATH = '/api/meta/hero-board';
const ITEMS_PATH = '/api/meta/items';
// 段位图片内置在小程序里（tools/rank-icons/generate.ps1 生成），不联网
const RANK_DIR = '/assets/rank/';
const ITEM_ICON_BASE = 'https://cdn.cloudflare.steamstatic.com/apps/dota2/images/dota_react/items/';

// 段位 / 位置的中文标签（和 H5、服务端一致）
const BRACKET_LABELS = { all: '全部段位', 1: '先锋', 2: '卫士', 3: '中军', 4: '统帅', 5: '传奇', 6: '万古', 7: '超凡', 8: '冠绝' };
const ROMAN_NUM = ['', 'I', 'II', 'III', 'IV', 'V'];
const POSITION_LABELS = { 1: '优势路', 2: '中路', 3: '劣势路', 4: '半辅助', 5: '纯辅助' };
// 克制 / 攻略 / 改动三个页签对应的接口和失败时的文案
const PART_LABELS = { counters: '克制数据', builds: '出装数据', changes: '改动说明' };
// 物品页签：basic（消耗品 / 基础配件 / 神秘商店）| upgrade | neutral（按等级）
const ITEM_TABS = [{ key: 'basic', label: '基础物品' }, { key: 'upgrade', label: '升级物品' }, { key: 'neutral', label: '中立物品' }];
// 技能图标右下角的快捷键：第 4 个是大招（R），先天 / 次级技能不写
const KEY_OF = ['Q', 'W', 'E', 'R', 'D', 'F', 'G'];

// 编号只保留数字：页面参数来自外部链接，别把任意字符拼进接口路径和缓存键
const normId = (v) => String(v === undefined || v === null ? '' : v).replace(/\D/g, '');

const boardPath = (bracket, position, sort) => `${BOARD_PATH}?bracket=${bracket || 'all'}&position=${Number(position) || 0}&sort=${sort === 'pick' ? 'pick' : 'win'}`;
const heroPath = (id) => `/api/meta/heroes/${normId(id)}`;
const heroPartPath = (id, part) => `${heroPath(id)}/${part}`;
const itemPath = (id) => `/api/meta/items/${normId(id)}`;

// ==================== 段位徽章 ====================
// rankTier：段位编号（74 = 超凡 IV；< 10 未定级，不显示徽章）；冠绝（80+）显示名次 #N 而不是星星。
// 星图用 OpenDota 的 rank_star_N（一整幅画布，顶部弧形排着 N 颗星），模板里和徽章同尺寸、左上角对齐叠放；
// 冠绝名次 ≤ 100 / ≤ 10 用高阶徽章 rank_8b / rank_8c（和 OpenDota 一致）。
// 返回 { shown, tier, star, img, starImg, rankText, label }：starImg 没有星时为空串，label 是完整段位名
function medal(rankTier, leaderboardRank) {
  const t = Math.floor(Number(rankTier) || 0);
  if (t < 10) return { shown: false, tier: 0, star: 0, img: '', starImg: '', rankText: '', label: '' };
  const tier = Math.min(8, Math.floor(t / 10));
  const star = tier === 8 ? 0 : Math.min(5, t % 10);
  const rank = Number(leaderboardRank) || 0;
  const rankText = tier === 8 && rank > 0 ? `#${rank}` : '';
  const variant = tier === 8 && rank > 0 ? (rank <= 10 ? 'c' : rank <= 100 ? 'b' : '') : '';
  const label = tier === 8 ? `冠绝${rankText ? ` ${rankText}` : ''}` : `${BRACKET_LABELS[tier]} ${ROMAN_NUM[star] || ''}`.trim();
  return {
    shown: true,
    tier,
    star,
    img: `${RANK_DIR}rank_${tier}${variant}.png`,
    starImg: star > 0 ? `${RANK_DIR}rank_star_${star}.png` : '',
    rankText,
    label
  };
}

// 给账号 / 好友 / 对局玩家这类带 rankTier 的对象附上 medal，页面直接摆 <template is="medal">
const withMedal = (obj) => ({ ...obj, medal: medal(obj.rankTier, obj.leaderboardRank) });

// ==================== 数字 / 文字 ====================
// 整数不带小数，其余保留一位（同服务端 fmtNum）
function num1(v) {
  const n = Number(v);
  if (!Number.isFinite(n)) return '';
  return Number.isInteger(n) ? String(n) : String(Math.round(n * 10) / 10);
}
// 攻击次数/秒保留两位（0.59 和 0.60 的差别看得出，服务端也是按两位算的）
const num2 = (v) => (Number(v) || 0).toFixed(2).replace(/0$/, '');
// 胜率变化：没有数据（单段位榜）或 0 时不显示
function trendText(v) {
  if (v === null || v === undefined || Number(v) === 0) return '';
  return `${Number(v) > 0 ? '+' : ''}${Number(v).toFixed(1)}%`;
}
const trendCls = (v) => (Number(v) > 0 ? 'up' : Number(v) < 0 ? 'down' : '');
// 场次过万写成"x.x万"
const fmtPicks = (n) => (Number(n) >= 10000 ? `${(Number(n) / 10000).toFixed(1).replace(/\.0$/, '')}万` : String(Number(n) || 0));
const matchesQuery = (query, ...fields) => {
  const q = String(query || '').trim().toLowerCase();
  return !q || fields.some((f) => String(f || '').toLowerCase().includes(q));
};

// ==================== 等级 1~30 的属性（和服务端 statsAtLevel 同一套公式）====================
// base 是一级数值（Valve 给的伤害已经包含一级主属性）：
//   每点力量 +22 生命 +0.1 生命恢复；每点智力 +12 魔法 +0.05 魔法恢复；每点敏捷 +1/6 护甲 +1 攻速；
//   主属性每点 +1 攻击；攻击次数/秒 = (1 / 基础攻击间隔) × (1 + 额外攻速 / 100)
function statsAtLevel(base, level) {
  const b = base || {};
  const n = (v) => Number(v) || 0;
  const lv = Math.max(1, Math.min(30, Math.floor(Number(level) || 1)));
  const k = lv - 1;
  const str = n(b.str) + n(b.strGain) * k;
  const agi = n(b.agi) + n(b.agiGain) * k;
  const int = n(b.int) + n(b.intGain) * k;
  const primary = b.primaryAttr === 'str' ? str : b.primaryAttr === 'agi' ? agi : int;
  const primaryBase = b.primaryAttr === 'str' ? n(b.str) : b.primaryAttr === 'agi' ? n(b.agi) : n(b.int);
  const bonus = primary - primaryBase;
  const bonusAs = agi - n(b.agi);
  const r1 = (v) => Math.round(v * 10) / 10;
  return {
    level: lv,
    str: r1(str), agi: r1(agi), int: r1(int),
    health: Math.round(n(b.health) + (str - n(b.str)) * 22),
    healthRegen: r1(n(b.healthRegen) + (str - n(b.str)) * 0.1),
    mana: Math.round(n(b.mana) + (int - n(b.int)) * 12),
    manaRegen: r1(n(b.manaRegen) + (int - n(b.int)) * 0.05),
    damageMin: Math.round(n(b.damageMin) + bonus),
    damageMax: Math.round(n(b.damageMax) + bonus),
    armor: r1(n(b.armor) + bonusAs / 6),
    magicResist: n(b.magicResist),
    attackPerSec: Math.round((1 / (n(b.attackRate) || 1)) * (1 + bonusAs / 100) * 100) / 100,
    moveSpeed: n(b.moveSpeed)
  };
}

// 按选中的等级把描述里的 %key% 换成数值（名字不区分大小写；等级超过最高级按最高级）
function resolveDescLevel(template, special, level) {
  const lv = Math.max(1, Math.floor(Number(level) || 1));
  const list = (special || []).map((s) => [String(s.key || '').toLowerCase(), s]);
  return String(template || '').replace(/%([a-zA-Z_0-9]+)%/g, (m, key) => {
    const hit = list.find(([k]) => k === key.toLowerCase());
    if (!hit) return m;
    const vals = (hit[1] && hit[1].values) || [];
    return vals.length ? String(vals[Math.min(lv, vals.length) - 1]) : m;
  });
}

// ==================== 英雄榜 ====================
// 一行：分级标记、英雄格子、名字 + 位置/定位、胜率条 + 选择率条。query 按中英文名过滤
function boardRows(list, query) {
  const rows = (list || []).filter((h) => matchesQuery(query, h.name, h.nameEn));
  const maxPick = Math.max(1, ...rows.map((h) => Number(h.pickRate) || 0));
  return rows.map((h) => {
    const winRate = Number(h.winRate) || 0;
    const roles = (h.roles || []).slice(0, 3).join(' · ');
    return {
      heroId: h.heroId,
      name: h.name || '',
      // 榜单接口没有缩写：用名字前两个字当格子里的兜底文字
      short: String(h.name || '').slice(0, 2),
      bg: h.bg || '',
      heroIconUrl: h.heroIconUrl || '',
      heroFallbackUrl: h.heroFallbackUrl || '',
      tier: h.tier || '',
      position: Number(h.position) || 0,
      positionLabel: h.positionLabel || '',
      roleLabel: h.roleLabel || '',
      subText: [h.positionLabel, roles].filter(Boolean).join(' · '),
      winRate,
      winCls: winRate >= 50 ? 'up' : 'down',
      // 胜率条：40% 以下拉到最短，50% 以上大约一半；≥ 50 绿、< 48 红、中间金色
      winBar: Math.max(4, Math.min(100, Math.round((winRate - 40) * 6))),
      winBarCls: winRate >= 50 ? 'win' : winRate < 48 ? 'low' : '',
      winTrendText: trendText(h.winTrend),
      winTrendCls: trendCls(h.winTrend),
      pickRate: Number(h.pickRate) || 0,
      pickBar: Math.round(((Number(h.pickRate) || 0) / maxPick) * 100),
      pickTrendText: trendText(h.pickTrend),
      pickTrendCls: trendCls(h.pickTrend),
      picksText: `${Number(h.picks) || 0} 场`
    };
  });
}

// 筛选片：段位（全部 + 8 档，带徽章图）、位置（全部位置 + 1~5）
const BRACKETS = [{ key: 'all', label: '全部', img: '' }]
  .concat([1, 2, 3, 4, 5, 6, 7, 8].map((i) => ({ key: String(i), label: BRACKET_LABELS[i], img: medal(i * 10).img })));
const POSITIONS = [{ key: 0, label: '全部位置' }].concat(Object.keys(POSITION_LABELS).map((k) => ({ key: Number(k), label: POSITION_LABELS[k] })));

// ==================== 英雄资料 ====================
// 接口数据是否可用（缓存里可能是旧结构 / 404 的错误体）
const usableHero = (d) => Boolean(d) && Array.isArray(d.abilities) && Boolean(d.base) && Array.isArray(d.talents);

// 头部：名字、属性 / 攻击类型、定位标签、难度、胜率 / 选择率 / 场次
function heroHead(d) {
  const st = (d && d.stats) || {};
  const complexity = Math.max(1, Math.min(3, Number(d && d.complexity) || 1));
  return {
    name: (d && d.name) || '',
    nameEn: (d && d.nameEn) || '',
    short: (d && d.short) || String((d && d.name) || '').slice(0, 2),
    bg: (d && d.bg) || '',
    heroIconUrl: (d && d.heroIconUrl) || '',
    heroFallbackUrl: (d && d.heroFallbackUrl) || '',
    primaryAttrLabel: (d && d.primaryAttrLabel) || '',
    attackType: (d && d.attackType) || '',
    attrTag: [(d && d.primaryAttrLabel), (d && d.attackType)].filter(Boolean).join(' · '),
    roles: (d && d.roles) || [],
    complexityText: '●'.repeat(complexity) + '○'.repeat(3 - complexity),
    winRate: Number(st.winRate) || 0,
    winCls: (Number(st.winRate) || 0) >= 50 ? 'up' : 'down',
    winTrendText: trendText(st.winTrend),
    winTrendCls: trendCls(st.winTrend),
    pickRate: Number(st.pickRate) || 0,
    pickTrendText: trendText(st.pickTrend),
    pickTrendCls: trendCls(st.pickTrend),
    picksText: fmtPicks(st.picks)
  };
}

// 基本属性：血量 / 魔法条（和 H5 一样按 4200 / 2400 算比例）、三维卡片（主属性高亮）、其它属性两列
function heroStats(info, level) {
  const b = (info && info.base) || {};
  const s = statsAtLevel(b, level);
  const card = (label, v, gain, main) => ({ label, value: num1(v), gain: `+${num1(gain)}`, main: Boolean(main) });
  return {
    ...s,
    healthPct: Math.max(2, Math.min(100, Math.round((s.health / 4200) * 100))),
    manaPct: Math.max(2, Math.min(100, Math.round((s.mana / 2400) * 100))),
    cards: [
      card('力量', s.str, b.strGain, b.primaryAttr === 'str'),
      card('敏捷', s.agi, b.agiGain, b.primaryAttr === 'agi'),
      card('智力', s.int, b.intGain, b.primaryAttr === 'int')
    ],
    rows: [
      { label: '攻击力', value: `${s.damageMin}-${s.damageMax}` },
      { label: '护甲', value: num1(s.armor) },
      { label: '魔法抗性', value: `${num1(s.magicResist)}%` },
      { label: '攻击速度', value: `${num2(s.attackPerSec)}/秒` },
      { label: '攻击距离', value: b.attackRange ? String(b.attackRange) : '—' },
      { label: '弹道速度', value: b.projectileSpeed ? String(b.projectileSpeed) : '—' },
      { label: '移动速度', value: s.moveSpeed ? String(s.moveSpeed) : '—' },
      { label: '转身速率', value: num1(b.turnRate) },
      { label: '生命恢复', value: `${num1(s.healthRegen)}/秒` },
      { label: '魔法恢复', value: `${num1(s.manaRegen)}/秒` },
      { label: '视野（昼 / 夜）', value: `${b.dayVision || '—'} / ${b.nightVision || '—'}` },
      { label: '攻击类型', value: (info && info.attackType) || '—' }
    ]
  };
}

// 技能图标行的一项：图标地址（字段名用 iconUrl，utils/imageCache.js 才会把它下载到本地）、右下角的快捷键、是否先天 / 次级（图标小一号）
function abilityIcon(ab, i) {
  const innate = Boolean(ab && ab.innate);
  const type = (ab && ab.type) || '';
  return {
    keyLabel: type === 'ultimate' ? 'R' : innate ? '先天' : type === 'sub' ? '' : (KEY_OF[i] || ''),
    isSub: innate || type === 'sub'
  };
}

// 选中技能的详情：类型标签、施法属性、按当前等级替换过数值的描述、分级数值表（当前级高亮）、冷却 / 魔耗、备注、神杖 / 魔晶、背景
function abilityDetail(ab, level) {
  if (!ab) return null;
  const levels = Math.max(1, Number(ab.maxLevel) || 1);
  const lv = Math.max(1, Math.min(levels, Math.floor(Number(level) || 1)));
  const typeTag = ab.type === 'ultimate'
    ? { text: '终极技能', cls: 'a-tag-orange' }
    : ab.innate ? { text: '先天技能', cls: 'a-tag-green' } : ab.type === 'sub' ? { text: '次级技能', cls: 'a-tag-gray' } : null;
  const props = [
    ab.behavior,
    ab.damageType ? `${ab.damageType}伤害` : '',
    ab.bkbPierce ? '无视技能免疫' : '',
    ab.dispel === 'yes' ? '可驱散' : ab.dispel === 'no' ? '不可驱散' : ab.dispel === 'strong' ? '仅强驱散' : ''
  ].filter(Boolean).join(' · ');
  return {
    key: ab.key,
    name: ab.name || '',
    typeTag,
    props,
    desc: resolveDescLevel(ab.descTemplate, ab.special, lv),
    level: lv,
    levels,
    // 表头只在多级技能时画（i 供 wx:key 用）
    head: levels > 1 ? Array.from({ length: levels }, (_, i) => ({ i, text: String(i + 1), current: i === lv - 1 })) : [],
    rows: (ab.values || []).map((v) => ({
      header: v.header || '',
      cells: (v.values || []).map((x, i) => ({ i, text: String(x), current: levels > 1 && i === lv - 1 }))
    })),
    cooldownText: (ab.cooldowns || []).length ? `冷却时间：${ab.cooldowns.join(' / ')} 秒` : '',
    manaText: (ab.mana || []).length ? `魔法消耗：${ab.mana.join(' / ')}` : '',
    notes: ab.notes || [],
    scepter: ab.scepter || '',
    shard: ab.shard || '',
    lore: ab.lore || ''
  };
}

// 天赋表：左 / 等级 / 右 三列，一行一对
function talentPairs(list) {
  const out = [];
  for (let i = 0; i < (list || []).length; i += 2) {
    const l = list[i] || null;
    const r = list[i + 1] || null;
    out.push({ idx: i / 2, left: l ? l.name : '', level: l ? l.level : '', right: r ? r.name : '' });
  }
  return out;
}

// 克制 / 被克制的一行
function counterRows(list) {
  return (list || []).map((x) => ({
    heroId: x.heroId,
    name: x.name || '',
    short: x.short || String(x.name || '').slice(0, 2),
    bg: x.bg || '',
    heroIconUrl: x.heroIconUrl || '',
    gamesText: `${Number(x.games) || 0} 场样本`,
    winRate: Number(x.winRate) || 0
  }));
}

// 出装 / 配件片：{ id, name, iconUrl, cost, shareText }（shareText：最常见 / 占比，只有出装统计里有）
function itemChip(it, withShare) {
  const share = Number(it && it.share) || 0;
  return {
    id: it ? it.id : 0,
    name: (it && it.name) || `#${it ? it.id : '?'}`,
    iconUrl: (it && it.iconUrl) || '',
    cost: Number(it && it.cost) || 0,
    share,
    shareText: withShare ? (share >= 100 ? '最常见' : `${share}%`) : ''
  };
}

// 攻略：出门 / 前期 / 中期 / 后期各取最常见的几件 + 胜率随时长（场次条按最多的一段算比例）
function buildView(b) {
  const durations = (b && b.durations) || [];
  const maxGame = Math.max(1, ...durations.map((d) => Number(d.games) || 0));
  return {
    stages: ((b && b.stages) || []).map((s) => ({
      key: s.key || '',
      label: s.label || '',
      countText: `${(s.items || []).length} 件`,
      items: (s.items || []).map((it) => itemChip(it, true))
    })),
    durations: durations.map((d) => {
      const winRate = Number(d.winRate) || 0;
      return {
        from: Number(d.from) || 0,
        label: `${Math.floor((Number(d.from) || 0) / 60)} 分钟`,
        pct: Math.max(3, Math.min(100, Math.round(((Number(d.games) || 0) / maxGame) * 100))),
        winRate,
        cls: winRate >= 50 ? 't-win' : 't-loss'
      };
    })
  };
}

// 克制 / 攻略 / 改动三个接口 → 页签数据
function partView(part, d) {
  if (!d) return null;
  if (part === 'counters') return { good: counterRows(d.good), bad: counterRows(d.bad) };
  if (part === 'builds') return buildView(d);
  if (part === 'changes') return { patches: Array.isArray(d.patches) ? d.patches : [] };
  return null;
}

// ==================== 物品 ====================
// 胜率只在有样本时才算有（消耗品 / 配方不会出现在出装统计里，服务端给 null 或 0 场，都显示 --）
const ratesOf = (it) => {
  const r = it && it.rates;
  return r && Number(r.games) > 0 ? r : null;
};

// 物品格：图标、名字、价格、胜率（或 --）、推荐标记（出门 / 前期 / 后期）
function itemCard(it) {
  const r = ratesOf(it);
  const cost = Number(it && it.cost) || 0;
  return {
    id: it ? it.id : 0,
    name: (it && it.name) || `#${it ? it.id : '?'}`,
    iconUrl: (it && it.iconUrl) || '',
    costText: cost ? String(cost) : '',
    rateText: r ? `${r.winRate}%` : '--',
    rateCls: r ? (Number(r.winRate) >= 50 ? 'up' : 'low') : '',
    hasRate: Boolean(r),
    sug: it && it.early ? '前期' : it && it.late ? '后期' : it && it.pregame ? '出门' : ''
  };
}

// 当前页签下的分区（过滤搜索词、去掉空分区）
function itemSections(groups, tab, query) {
  const group = (groups || []).find((g) => g.key === tab) || { sections: [] };
  return (group.sections || [])
    .map((s) => {
      const items = (s.items || []).filter((it) => matchesQuery(query, it.name, it.nameEn)).map(itemCard);
      return { key: s.key || '', label: s.label || '', countText: `${items.length} 件`, items };
    })
    .filter((s) => s.items.length);
}

// 物品详情：头部（分类 / 中立等级 / 价格 / 胜率）、描述、属性行、冷却 / 魔耗 / 施法方式、背景、合成需要（配件合计）、可以合成、改动
function itemView(it) {
  if (!it) return null;
  const r = ratesOf(it);
  // 配件 / 可以合成的胶囊带上价格
  const chip = (c) => ({ ...itemChip(c, false), costText: c && c.cost ? String(c.cost) : '' });
  const comps = (it.components || []).map(chip);
  const total = comps.reduce((n, c) => n + (Number(c.cost) || 0), 0);
  return {
    id: it.id,
    name: it.name || '',
    nameEn: it.nameEn || '',
    iconUrl: it.iconUrl || '',
    categoryLabel: it.categoryLabel || '',
    tierText: it.tier ? `${it.tier} 级中立` : '',
    costText: it.cost ? `${it.cost} 金币` : '不可购买',
    rateText: r ? `${r.winRate}%` : '',
    rateCls: r ? (Number(r.winRate) >= 50 ? 't-win' : 't-loss') : '',
    desc: String(it.desc || ''),
    values: (it.values || []).map((v) => ({ header: v.header || '', text: (v.values || []).join(' / ') })),
    extraText: [
      it.cooldown && it.cooldown !== '0' ? `冷却 ${it.cooldown} 秒` : '',
      it.mana && it.mana !== '0' ? `魔法消耗 ${it.mana}` : '',
      it.behavior || ''
    ].filter(Boolean).join(' · '),
    lore: it.lore || '',
    components: comps,
    componentsTotalText: comps.some((c) => Number(c.cost) > 0) ? `配件合计 ${total} 金币` : '',
    builds: (it.builds || []).map(chip),
    changes: Array.isArray(it.changes) ? it.changes : []
  };
}

// ==================== 内置物品表兜底 ====================
// 断网且没有缓存时用发版时带的物品表（utils/itemInfo.js，服务端也是用它）先摆出来：没有胜率和改动，其余一样
const tableIcon = (info) => (info && info.icon ? `${ITEM_ICON_BASE}${info.icon}` : '');
const tableCard = (info) => ({ ...info, iconUrl: tableIcon(info), rates: null });

function tableGroups() {
  const all = Object.values(ITEM_INFO).map(tableCard);
  const by = (category) => all.filter((i) => i.category === category).sort((a, b) => a.cost - b.cost || a.id - b.id);
  const neutral = by('neutral');
  return [
    { key: 'basic', label: '基础物品', sections: [
      { key: 'consumable', label: '消耗品', items: by('consumable') },
      { key: 'component', label: '基础配件', items: by('component') },
      { key: 'secret', label: '神秘商店', items: by('secret') }
    ].filter((s) => s.items.length) },
    { key: 'upgrade', label: '升级物品', sections: [{ key: 'upgrade', label: '升级物品', items: by('upgrade') }] },
    { key: 'neutral', label: '中立物品', sections: [1, 2, 3, 4, 5].map((t) => ({ key: `tier${t}`, label: `${t} 级`, items: neutral.filter((i) => i.tier === t) })).filter((s) => s.items.length) }
  ];
}

function tableItem(id) {
  const info = ITEM_INFO[Number(id)];
  if (!info) return null;
  const brief = (iid) => {
    const c = ITEM_INFO[iid] || { id: iid, name: `#${iid}`, icon: '', cost: 0 };
    return { id: c.id, name: c.name, iconUrl: tableIcon(c), cost: c.cost };
  };
  return { ...tableCard(info), components: (info.components || []).map(brief), builds: (info.builds || []).map(brief), changes: [] };
}

// ==================== v1.5.1 每周战报 / 迷乱奇境 ====================
// 两个接口都在玩家的前缀下（/api/players/{id}/…），"刷新失败"的提示和玩家页共用同一个前缀
const weeklyPath = (id) => `/api/players/${normId(id)}/weekly`;
const eventPath = (id) => `/api/players/${normId(id)}/event`;

const pad2 = (n) => (n < 10 ? '0' : '') + n;
// 秒 → m:ss（满一小时是 h:mm:ss）
function fmtClock(sec) {
  const t = Math.max(0, Math.floor(Number(sec) || 0));
  const h = Math.floor(t / 3600);
  const m = Math.floor((t % 3600) / 60);
  return h ? `${h}:${pad2(m)}:${pad2(t % 60)}` : `${m}:${pad2(t % 60)}`;
}
// 秒 → "x 小时 y 分"（不到一小时只写分钟）
function fmtHours(sec) {
  const s = Math.max(0, Number(sec) || 0);
  const h = Math.floor(s / 3600);
  const m = Math.floor((s % 3600) / 60);
  return h ? `${h} 小时 ${m} 分` : `${m} 分钟`;
}
// 月日按本机时区写（国内机器就是北京时间，和周标签对得上）
function fmtDate(unixSec) {
  const d = new Date(Number(unixSec) * 1000);
  return `${d.getMonth() + 1}月${d.getDate()}日`;
}

// 接口里的英雄对象和其它接口一致（heroIconUrl / heroFallbackUrl），这里只留格子要用的字段
const heroTile = (h) => ({
  heroId: h.heroId,
  name: h.name || '',
  short: h.short || String(h.name || '').slice(0, 2),
  bg: h.bg || '',
  heroIconUrl: h.heroIconUrl || '',
  heroFallbackUrl: h.heroFallbackUrl || ''
});
// "4胜8负"
const recordText = (h) => `${Number(h.wins) || 0}胜${(Number(h.games) || 0) - (Number(h.wins) || 0)}负`;

const usableWeekly = (d) => Boolean(d) && Array.isArray(d.weeks);
const usableEvent = (d) => Boolean(d) && typeof d.games === 'number';

// 一周的摘要（卡片头）：标签、本周标记、场次、胜率条、前三个英雄
function weekCard(w) {
  const games = Number(w.games) || 0;
  const wins = Number(w.wins) || 0;
  const winRate = Number(w.winRate) || 0;
  return {
    key: w.key || '',
    label: w.label || '',
    monthLabel: w.monthLabel || '',
    start: Number(w.start) || 0,
    current: Boolean(w.current),
    games,
    wins,
    losses: games - wins,
    winRate,
    winCls: winRate >= 50 ? 't-win' : 't-loss',
    winPct: Math.max(0, Math.min(100, Math.round(winRate))),
    topHeroes: (w.topHeroes || []).map((h) => ({ ...heroTile(h), recordText: recordText(h) }))
  };
}

// 展开后的一周细节：胜负、最长连胜 / 连败、KDA、总时长、天梯场次 + 场均时长、英雄池、最佳英雄、段位（起 → 止 + 变化）、最长一场
function weekDetail(w) {
  const card = weekCard(w);
  const rank = (r) => (r && r.rankTier !== null && r.rankTier !== undefined ? { medal: medal(r.rankTier), text: r.rankShort || '未定级' } : null);
  const delta = w.rankDelta;
  const lg = w.longestGame;
  return {
    ...card,
    kdaText: num1(w.kda),
    durationText: fmtHours(w.durationTotal),
    bestWinStreak: Number(w.bestWinStreak) || 0,
    worstLoseStreak: Number(w.worstLoseStreak) || 0,
    modeText: `天梯 ${Number(w.rankedGames) || 0} 场${Number(w.turboGames) ? ` · 加速 ${Number(w.turboGames)} 场` : ''} · 场均 ${fmtClock(w.avgDuration)}`,
    // 英雄池写全名："风行者 4胜8负"
    heroes: card.topHeroes.map((h) => ({ ...h, recordText: `${h.name} ${h.recordText}` })),
    bestHeroText: w.bestHero ? `${w.bestHero.name}（${Number(w.bestHero.wins) || 0} 胜）` : '',
    rankStart: rank(w.rankStart),
    rankEnd: rank(w.rankEnd),
    // 段位变化：null = 这周没有段位记录；0 = 不变
    rankDeltaTag: delta === null || delta === undefined
      ? null
      : delta === 0 ? { text: '段位不变', cls: 'a-tag-gray' } : { text: `段位 ${delta > 0 ? '+' : ''}${delta} 星`, cls: delta > 0 ? 'a-tag-green' : 'a-tag-red' },
    longestGame: lg && lg.matchId
      ? { matchId: String(lg.matchId), durationText: fmtClock(lg.duration), win: Boolean(lg.win), winCls: lg.win ? 't-win' : 't-loss', resultText: lg.win ? '胜' : '负', hero: heroTile(lg.hero || {}) }
      : null
  };
}

// 每周战报页：周已按新 → 旧排好，相邻的同月归为一组。open 由页面切换（展开细节）
function weeklyView(report) {
  const weeks = (usableWeekly(report) ? report.weeks : []).map((w) => ({ ...weekCard(w), detail: weekDetail(w), open: false }));
  const months = [];
  weeks.forEach((w) => {
    const m = months[months.length - 1];
    if (m && m.label === w.monthLabel) m.weeks.push(w);
    else months.push({ label: w.monthLabel, weeks: [w] });
  });
  const total = (report && report.total) || {};
  const winRate = Number(total.winRate) || 0;
  return {
    accountId: report ? report.accountId : '',
    months,
    weekCount: weeks.length,
    total: { games: Number(total.games) || 0, winRate, winCls: winRate >= 50 ? 't-win' : 't-loss' },
    timezone: (report && report.timezone) || ''
  };
}

// 玩家页的入口卡：最近一周；一周都没有就不摆
function weeklyCard(report) {
  if (!usableWeekly(report) || !report.weeks.length) return null;
  return weekCard(report.weeks[0]);
}

// 迷乱奇境：场次 / 通关 / 通关率 + 最长连通关 + 总用时（入口卡）；没有活动局返回 null
function eventCard(ev) {
  if (!usableEvent(ev) || !(Number(ev.games) > 0)) return null;
  const winRate = Number(ev.winRate) || 0;
  return {
    name: ev.name || '',
    nameEn: ev.nameEn || '',
    games: ev.games,
    wins: Number(ev.wins) || 0,
    winRate,
    winCls: winRate >= 50 ? 't-win' : 't-loss',
    bestWinStreak: Number(ev.bestWinStreak) || 0,
    durationText: fmtHours(ev.durationTotal)
  };
}

// 迷乱奇境页：横幅数字、用时、常用英雄（最多 6 个）、最近比赛（最多 10 场）
function eventView(ev) {
  const base = eventCard(ev) || { name: (ev && ev.name) || '', nameEn: (ev && ev.nameEn) || '', games: 0, wins: 0, winRate: 0, winCls: 't-loss', bestWinStreak: 0 };
  return {
    ...base,
    losses: Number(ev.losses) || 0,
    winRateText: `${base.winRate}%`,
    avgDurationText: fmtClock(ev.avgDuration),
    durationText: fmtHours(ev.durationTotal),
    bestWinStreak: Number(ev.bestWinStreak) || 0,
    worstLoseStreak: Number(ev.worstLoseStreak) || 0,
    hasGames: base.games > 0,
    heroes: (ev.heroes || []).slice(0, 6).map((h) => {
      const winRate = Number(h.winRate) || 0;
      return { ...heroTile(h), subText: `${Number(h.games) || 0} 场 · 通关 ${Number(h.wins) || 0} 次`, winRateText: `${winRate}%`, cls: winRate >= 50 ? 'good' : 'bad' };
    }),
    recent: (ev.recent || []).map((m) => {
      const hero = heroTile(m.hero || {});
      return {
        matchId: String(m.matchId || ''),
        win: Boolean(m.win),
        name: hero.name,
        hero,
        subText: `${fmtDate(m.startTime)} · 用时 ${fmtClock(m.duration)}`,
        resultText: m.win ? '通关' : '失败',
        resultCls: m.win ? 'a-tag-green' : 'a-tag-red'
      };
    })
  };
}

// ==================== v1.5.2 Steam 物品库存 ====================
// Key 存在服务端（按用户），接口 /api/settings/steam 和 /api/steam/inventory/:accountId
const STEAM_SETTINGS_PATH = '/api/settings/steam';
const steamInventoryPath = (accountId) => `/api/steam/inventory/${encodeURIComponent(String(accountId === undefined || accountId === null ? '' : accountId).trim())}`;
// Steam 发的 Key 是 32 位十六进制；页面上先查一遍，省得白白请求
const looksLikeSteamKey = (key) => /^[0-9A-Fa-f]{32}$/.test(String(key === undefined || key === null ? '' : key).trim());
const STEAM_CATS = [{ key: 'all', label: '全部' }, { key: 'hero', label: '英雄饰品' }, { key: 'courier', label: '信使' }, { key: 'ward', label: '守卫' }, { key: 'other', label: '其它' }];
const usableInventory = (d) => Boolean(d) && Array.isArray(d.items);
const usableSteamSettings = (d) => Boolean(d) && typeof d.hasKey === 'boolean';

// 「我的」页入口行的副标题
function steamSubText(settings) {
  if (!usableSteamSettings(settings)) return '饰品 / 信使 / 守卫';
  return settings.hasKey ? `已配置 Key ${settings.masked || ''}`.trim() : '还没有填写 Steam Web API Key';
}

// 一件库存物品：图标、品质色条、名字、英雄名 / 类型、数量
function steamCard(it) {
  const color = String((it && it.rarityColor) || '');
  return {
    id: String((it && it.id) || ''),
    name: String((it && it.name) || ''),
    iconUrl: (it && it.iconUrl) || '',
    rarity: (it && it.rarity) || '',
    // 品质色是 Steam 给的 6 位十六进制；不是的话用灰色，别把任意字符串拼进 style
    rarityColor: /^[0-9A-Fa-f]{6}$/.test(color) ? `#${color}` : '#86909c',
    subText: (it && (it.heroName || it.type)) || '',
    countText: Number(it && it.count) > 1 ? ` ×${it.count}` : ''
  };
}

// 库存页：分类片（带数量）、搜索（物品名 / 英雄名）、按分类分段的 3 列格子（顺序固定：英雄饰品 → 信使 → 守卫 → 其它）
function steamView(data, cat, query) {
  const d = usableInventory(data) ? data : {};
  const byCategory = d.byCategory || {};
  const items = (d.items || []).filter((it) => (cat === 'all' || it.category === cat) && matchesQuery(query, it.name, it.heroName));
  const sections = STEAM_CATS.filter((c) => c.key !== 'all')
    .map((c) => ({ key: c.key, label: c.label, items: items.filter((it) => it.category === c.key) }))
    .filter((s) => s.items.length);
  return {
    total: Number(d.total) || 0,
    slots: Number(d.slots) || 0,
    count: items.length,
    fetchedAt: Number(d.fetchedAt) || 0,
    cats: STEAM_CATS.map((c) => ({ key: c.key, label: c.label, countText: c.key !== 'all' && byCategory[c.key] ? String(byCategory[c.key]) : '' })),
    sections: sections.map((s) => ({ key: s.key, label: s.label, countText: `${s.items.length} 件`, items: s.items.map(steamCard) })),
    summaryText: `共 ${Number(d.total) || 0} 件（背包 ${Number(d.slots) || 0} 格）· Key 只能查看它自己所属账号的库存`
  };
}

// 内置物品图标 URL 列表（供「我的 → 图片缓存」预缓存）
function staticItemIconUrls() {
  const seen = {};
  const out = [];
  Object.keys(ITEM_INFO).forEach((k) => {
    const it = ITEM_INFO[k];
    if (!it || !it.icon) return;
    const u = `${ITEM_ICON_BASE}${it.icon}`;
    if (!seen[u]) { seen[u] = 1; out.push(u); }
  });
  return out;
}

module.exports = {
  STALE_PREFIX,
  BOARD_PATH,
  ITEMS_PATH,
  RANK_DIR,
  BRACKET_LABELS,
  ROMAN_NUM,
  POSITION_LABELS,
  PART_LABELS,
  ITEM_TABS,
  BRACKETS,
  POSITIONS,
  normId,
  boardPath,
  heroPath,
  heroPartPath,
  itemPath,
  medal,
  withMedal,
  num1,
  num2,
  trendText,
  fmtPicks,
  statsAtLevel,
  resolveDescLevel,
  boardRows,
  usableHero,
  heroHead,
  heroStats,
  abilityIcon,
  abilityDetail,
  talentPairs,
  counterRows,
  itemChip,
  buildView,
  partView,
  itemCard,
  itemSections,
  itemView,
  ratesOf,
  tableGroups,
  tableItem,
  weeklyPath,
  eventPath,
  fmtClock,
  fmtHours,
  fmtDate,
  heroTile,
  usableWeekly,
  usableEvent,
  weekCard,
  weekDetail,
  weeklyView,
  weeklyCard,
  eventCard,
  eventView,
  STEAM_SETTINGS_PATH,
  steamInventoryPath,
  looksLikeSteamKey,
  STEAM_CATS,
  usableInventory,
  usableSteamSettings,
  steamSubText,
  steamCard,
  steamView,
  staticItemIconUrls
};
