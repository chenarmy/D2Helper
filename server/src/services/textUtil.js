// Valve 文本的通用处理（英雄 / 物品共用，也供 tools 下的生成脚本使用）。没有副作用，三个原生端各有一份同样的实现。

// ---- 定位 / 位置 / 段位的中文标签 ----
export const ROLE_LABELS = ['核心', '辅助', '爆发', '控制', '打野', '耐久', '逃生', '先手'];
export const OD_ROLE_LABELS = { Carry: '核心', Support: '辅助', Nuker: '爆发', Disabler: '控制', Jungler: '打野', Durable: '耐久', Escape: '逃生', Initiator: '先手' };
export const POSITION_LABELS = { 1: '优势路', 2: '中路', 3: '劣势路', 4: '半辅助', 5: '纯辅助' };
export const BRACKET_LABELS = { all: '全部段位', 1: '先锋', 2: '卫士', 3: '中军', 4: '统帅', 5: '传奇', 6: '万古', 7: '超凡', 8: '冠绝' };

/** 去掉 Valve 文本里的 HTML 标签，换行保留成 \n */
export function stripHtml(text) {
  return String(text || '')
    .replace(/<\s*br\s*\/?\s*>/gi, '\n')
    .replace(/<\/(p|div|h\d|li)>/gi, '\n')
    .replace(/<[^>]+>/g, '')
    .replace(/&nbsp;/g, ' ')
    .replace(/&amp;/g, '&')
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&quot;/g, '"')
    // Valve 文本里的 %% 是转义的百分号
    .replace(/%%/g, '%')
    .replace(/[ \t]*\n[ \t]*/g, '\n')
    .replace(/\n{3,}/g, '\n\n')
    .trim();
}

/** 数值写成界面上的样子：整数不带小数，其余保留一位 */
export function fmtNum(v) {
  const n = Number(v);
  if (!Number.isFinite(n)) return '';
  if (Number.isInteger(n)) return String(n);
  return String(Math.round(n * 10) / 10);
}

/**
 * 等级 1~30 的属性（三个原生端有一份同样的实现）。
 * base 来自英雄资料的一级数值（Valve 的数据，伤害已经包含一级时的主属性）：
 *   每点力量 +22 生命 +0.1 生命恢复；每点智力 +12 魔法 +0.05 魔法恢复；每点敏捷 +1/6 护甲 +1 攻速
 *   主属性每点 +1 攻击；攻击间隔 = 基础攻击间隔 ÷ (1 + 额外攻速 / 100)
 */
export function statsAtLevel(base, level) {
  const lv = Math.max(1, Math.min(30, Math.floor(Number(level) || 1)));
  const k = lv - 1;
  const str = base.str + base.strGain * k;
  const agi = base.agi + base.agiGain * k;
  const int = base.int + base.intGain * k;
  const primary = base.primaryAttr === 'str' ? str : base.primaryAttr === 'agi' ? agi : int;
  const primaryBase = base.primaryAttr === 'str' ? base.str : base.primaryAttr === 'agi' ? base.agi : base.int;
  const bonus = primary - primaryBase;
  const bonusAs = agi - base.agi;
  const r1 = (n) => Math.round(n * 10) / 10;
  return {
    level: lv,
    str: r1(str), agi: r1(agi), int: r1(int),
    health: Math.round(base.health + (str - base.str) * 22),
    healthRegen: r1(base.healthRegen + (str - base.str) * 0.1),
    mana: Math.round(base.mana + (int - base.int) * 12),
    manaRegen: r1(base.manaRegen + (int - base.int) * 0.05),
    damageMin: Math.round(base.damageMin + bonus),
    damageMax: Math.round(base.damageMax + bonus),
    armor: r1(base.armor + bonusAs / 6),
    magicResist: base.magicResist,
    attackPerSec: Math.round((1 / base.attackRate) * (1 + bonusAs / 100) * 100) / 100,
    moveSpeed: base.moveSpeed
  };
}

/**
 * Valve 的属性标题里可以用 $key 引用同一个技能 / 物品的其它数值（"+$damage" → "+9"）。
 * 引用的名字找不到时用这条数值自己的值，再找不到就去掉 $
 */
export function resolveHeader(header, specialValues, self) {
  return String(header || '').replace(/\$([a-zA-Z_0-9]+)/g, (m, key) => {
    const s = (specialValues || []).find((x) => x.name === key) || (self && self.name === key ? self : null);
    if (s && (s.values_float || []).length) return fmtNum(s.values_float[0]) + (s.is_percentage ? '%' : '');
    return (self && (self.values_float || []).length) ? fmtNum(self.values_float[0]) : '';
  });
}

/** 天赋 / 技能文本里的 {s:key} 占位：先看天赋自己的数值，再看它在哪个技能的加成里，最后看同名数值 */
export function talentValue(talent, key, abilities) {
  const own = (talent.special_values || []).find((s) => s.name === key);
  if (own && own.values_float && own.values_float.length) return own.values_float[0];
  for (const a of abilities) {
    for (const s of (a.special_values || [])) {
      const hit = (s.bonuses || []).find((b) => b && b.name === talent.name);
      if (hit && hit.value !== undefined) return hit.value;
    }
  }
  for (const a of abilities) {
    const s = (a.special_values || []).find((x) => x.name === key);
    if (s && s.values_float && s.values_float.length) return s.values_float[0];
  }
  return null;
}

/** 天赋文字："+{s:value} 攻击力" → "+12 攻击力"；找不到数值时占位换成 ? */
export function resolveTalentText(talent, abilities) {
  return String(talent.name_loc || '').replace(/\{s:([^}]+)\}/g, (m, key) => {
    const v = talentValue(talent, key, abilities);
    return v === null ? '?' : fmtNum(v);
  });
}

/** 技能 / 物品描述里的 %key% 占位（按选中的等级取值；等级超出范围按最高级）。名字不区分大小写 */
export function resolveDesc(template, specialValues, level = 1) {
  const lv = Math.max(1, Math.floor(Number(level) || 1));
  const list = (specialValues || []).map((x) => [String(x.name || '').toLowerCase(), x]);
  return String(template || '').replace(/%([a-zA-Z_0-9]+)%/g, (m, key) => {
    const s = list.find(([k]) => k === key.toLowerCase());
    if (!s) return m;
    const v = s[1].values_float && s[1].values_float.length ? s[1].values_float[Math.min(lv, s[1].values_float.length) - 1] : null;
    if (v === null) return m;
    return fmtNum(v) + (s[1].is_percentage ? '%' : '');
  });
}

/** Valve 物品属性标题里 $后面 的统计类型 → 中文（"+$str" 这一行显示成 "+30 力量"） */
export const ITEM_STAT_LABELS = {
  str: '力量', agi: '敏捷', int: '智力', all: '全属性', selected_attrib: '所选属性',
  damage: '攻击力', armor: '护甲', health: '生命值', hp_regen: '生命恢复', hp_regen_amp: '生命恢复',
  mana: '魔法值', mana_regen: '魔法恢复', attack: '攻击速度', attack_speed: '攻击速度',
  move_speed: '移动速度', spell_resist: '魔法抗性', lifesteal: '吸血', spell_lifesteal: '技能吸血',
  evasion: '闪避', cast_range: '施法距离', attack_range: '攻击距离', attack_range_melee: '攻击距离（近战英雄）',
  cooldown_reduction: '冷却时间减少', restoration_amp: '恢复增强', projectile_speed: '弹道速度',
  aoe_bonus: '作用范围加成', bonus_aoe: '作用范围加成'
};

/**
 * 物品的一行属性整理成 { label, values }：去掉标签 / 冒号 / 加号（加号挪到数值前面），
 * "+$str" 这种只有统计类型的标题换成中文名，"$xxx" 出现在文字中间时换成数值
 */
export function itemStatRow(s, specialValues) {
  const raw = stripHtml(s.heading_loc || '');
  const onlyToken = /^\+?\$([a-zA-Z_0-9]+)$/.exec(raw);
  const plus = raw.startsWith('+');
  if (onlyToken) {
    return { label: ITEM_STAT_LABELS[onlyToken[1]] || onlyToken[1], values: (s.values_float || []).map((v) => (plus ? '+' : '') + fmtNum(v) + (s.is_percentage ? '%' : '')) };
  }
  const label = resolveHeader(raw, specialValues, s).replace(/^\+/, '').replace(/[:：]$/, '').trim();
  const values = (s.values_float || []).map((v) => (plus && !/^[+-]/.test(String(v)) ? '+' : '') + fmtNum(v) + (s.is_percentage ? '%' : ''));
  return { label, values };
}

const BEHAVIOR_ZH = [['Unit Target', '单位目标'], ['Point Target', '点目标'], ['Vector Target', '矢量目标'], ['No Target', '无目标'], ['AOE', '范围'], ['Aura', '光环'], ['Channelled', '持续施法'], ['Toggled', '切换'], ['Passive', '被动']];
const DMG_ZH = { Physical: '物理', Magical: '魔法', Pure: '纯粹' };

/** OpenDota 的英文施法方式（"Point Target"、"Passive"…）→ 中文，多个用 · 连接 */
export function behaviorZh(behavior) {
  const s = String(behavior || '');
  if (!s) return '';
  const out = [];
  BEHAVIOR_ZH.forEach(([en, zh]) => { if (s.includes(en)) out.push(zh); });
  return out.join(' · ');
}

export function damageTypeZh(dmgType) {
  return DMG_ZH[dmgType] || '';
}
