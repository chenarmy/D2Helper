import Foundation

/*
 * 英雄资料 / 英雄榜的数据整理（纯函数，不碰网络和缓存）。规则和服务端的 heroInfo.js / heroBoard.js / textUtil.js 一致，
 * 网页 / 小程序 / Android 用的是同一套。输入是 Valve 数据接口、OpenDota 常量解析后的 JSON（[String: Any]），输出是页面直接能画的结构。
 *
 * 几个要点：
 * - 技能的中文描述、天赋、背景故事来自 Valve（简体中文）；技能顺序、图标、英文兜底来自 OpenDota 常量。
 *   Valve 拿不到（被墙 / 超时）时整份资料用 OpenDota 的英文拼一份，页面不会空。
 * - Valve 文本里有三种占位：%key%（技能描述，按等级取值）、{s:key}（天赋数值）、$key（属性标题引用），各自有一套查找规则（见下面各函数）。
 * - 数值的写法、四舍五入都按 JS 的来：Math.round 是"向正无穷取整"，和 Swift 的 .rounded() 只在负数的一半上不同（见 jsRound）。
 */

/// JS 的 Math.round：向正无穷取整。-1.25 × 10 → -12（Swift 的 .rounded() 会给 -13），三端显示才一致
func jsRound(_ x: Double) -> Double {
    floor(x + 0.5)
}

// MARK: - 数据结构

/// 等级 1~30 的属性（见 HeroLibrary.statsAtLevel）
struct HeroStatsAtLevel: Equatable {
    let level: Int
    let str: Double
    let agi: Double
    let int: Double
    let health: Int
    let healthRegen: Double
    let mana: Int
    let manaRegen: Double
    let damageMin: Int
    let damageMax: Int
    let armor: Double
    let magicResist: Double
    let attackPerSec: Double
    let moveSpeed: Double
}

/// 英雄的一级数值（Valve 的口径：伤害已经包含一级时的主属性，生命 / 魔法已经包含一级时的力量 / 智力）
struct HeroBase {
    let str: Double
    let agi: Double
    let int: Double
    let strGain: Double
    let agiGain: Double
    let intGain: Double
    let health: Double
    let healthRegen: Double
    let mana: Double
    let manaRegen: Double
    let damageMin: Double
    let damageMax: Double
    let armor: Double
    let magicResist: Double
    let attackRate: Double
    let attackRange: Double
    let projectileSpeed: Double
    let moveSpeed: Double
    let turnRate: Double
    let dayVision: Double
    let nightVision: Double
    /// str / agi / int
    let primaryAttr: String
}

/// 技能 / 天赋里的一条数值：名称 + 各等级的值（已经写成界面上的样子，百分比带 %）
struct HeroSpecialValue {
    let key: String
    let header: String
    let values: [String]
    let pct: Bool
}

/// 一个技能整理成界面用的结构（见 HeroLibrary.shapeAbility）
struct HeroAbility {
    let key: String
    let name: String
    let img: String
    /// basic 基础 / ultimate 终极 / innate 先天 / sub 次级
    let type: String
    let innate: Bool
    let maxLevel: Int
    /// 描述模板（%key% 没替换），界面按选中的等级现算
    let descTemplate: String
    /// 按最高等级替换好的描述
    let descMax: String
    let lore: String
    let notes: [String]
    let scepter: String
    let shard: String
    let hasScepter: Bool
    let hasShard: Bool
    /// 表格里列出来的数值（冷却 / 魔耗 / 施法距离这类不在这里）
    let values: [HeroSpecialValue]
    /// 全部数值（描述里的 %key% 按它替换）
    let special: [HeroSpecialValue]
    let cooldowns: [String]
    let mana: [String]
    let behavior: String
    let damageType: String
    let bkbPierce: Bool
    /// "" 没说 / yes 可驱散 / no 不可驱散 / strong 仅强驱散
    let dispel: String
}

struct HeroTalent {
    let key: String
    /// 已经把 {s:key} 换成数值的文字
    let name: String
    /// 10 / 15 / 20 / 25
    let level: Int
    /// left / right
    let side: String
}

struct HeroRole {
    let key: Int
    let label: String
    /// 1~3
    let level: Int
}

struct HeroFacet {
    let name: String
    let desc: String
}

struct HeroBracketStat {
    /// 0 = 全部（1~8 加总）
    let bracket: Int
    let picks: Int
    let wins: Int
    let winRate: Double
}

struct HeroStatsSummary {
    let picks: Int
    let wins: Int
    let winRate: Double
    let pickRate: Double
    let winTrend: Double?
    let pickTrend: Double?
    let brackets: [HeroBracketStat]
}

/// 英雄资料（概况页）：Valve 的中文数据 + OpenDota 常量 + heroStats 的胜率
struct HeroInfo: Identifiable {
    var id: Int { heroId }
    let heroId: Int
    let name: String
    let short: String
    let colorHex: UInt32
    let heroIconUrl: String
    let heroFallbackUrl: String
    let nameEn: String
    let bio: String
    let hype: String
    let npe: String
    /// 1~3
    let complexity: Int
    /// 近战 / 远程
    let attackType: String
    let primaryAttr: String
    let primaryAttrLabel: String
    let roles: [HeroRole]
    let base: HeroBase
    let abilities: [HeroAbility]
    let talents: [HeroTalent]
    let facets: [HeroFacet]
    let stats: HeroStatsSummary
}

/// 克制关系里的一行（好打 / 被克的一个英雄）
struct HeroCounter: Identifiable {
    var id: Int { heroId }
    let heroId: Int
    let name: String
    let short: String
    let colorHex: UInt32
    let heroIconUrl: String
    let games: Int
    let winRate: Double
    let advantage: Double
}

struct HeroCounters {
    let good: [HeroCounter]
    let bad: [HeroCounter]
}

struct HeroBuildItem: Identifiable {
    var id: Int { itemId }
    let itemId: Int
    let name: String
    let iconUrl: String
    let cost: Int
    let count: Int
    /// 相对这一阶段最常见那件的百分比（100 = 最常见）
    let share: Int
}

struct HeroBuildStage {
    /// start / early / mid / late
    let key: String
    let label: String
    let items: [HeroBuildItem]
}

/// 胜率随时长的一格（from = 对局时长上限，秒）
struct HeroDurationBin: Identifiable {
    var id: Int { from }
    let from: Int
    let games: Int
    let winRate: Double
}

struct HeroBuilds {
    let stages: [HeroBuildStage]
    let durations: [HeroDurationBin]
}

struct HeroChangeNote: Identifiable {
    var id: String { key }
    let key: String
    let name: String
    let lines: [String]
}

struct HeroChangePatch: Identifiable {
    var id: String { version }
    let version: String
    let date: String
    let notes: [HeroChangeNote]
}

struct HeroChanges {
    let patches: [HeroChangePatch]
}

/// 英雄榜的一行
struct HeroBoardRow: Identifiable {
    var id: Int { heroId }
    let heroId: Int
    let name: String
    let nameEn: String
    let short: String
    let colorHex: UInt32
    let heroIconUrl: String
    /// 1 优势路 / 2 中路 / 3 劣势路 / 4 半辅助 / 5 纯辅助
    let position: Int
    let positionLabel: String
    let roleLabel: String
    let roles: [String]
    let picks: Int
    let wins: Int
    let winRate: Double
    let pickRate: Double
    let winTrend: Double?
    let pickTrend: Double?
    /// 场次 ≥ 这个数才分级（全部段位 200，5 段位以上 30）
    let minPicks: Int
    /// T0 / T1 / T2 / T3；场次不足没分级时是 ""
    var tier: String
}

struct HeroBoard {
    /// all 或 1~8
    let bracket: String
    let bracketLabel: String
    let position: Int
    /// win / pick
    let sort: String
    let list: [HeroBoardRow]
}

// MARK: - 整理规则

enum HeroLibrary {
    // ---- 标签 ----
    static let roleLabels = ["核心", "辅助", "爆发", "控制", "打野", "耐久", "逃生", "先手"]
    static let odRoleLabels = ["Carry": "核心", "Support": "辅助", "Nuker": "爆发", "Disabler": "控制", "Jungler": "打野", "Durable": "耐久", "Escape": "逃生", "Initiator": "先手"]
    static let positionLabels = [1: "优势路", 2: "中路", 3: "劣势路", 4: "半辅助", 5: "纯辅助"]
    static let bracketLabels = [1: "先锋", 2: "卫士", 3: "中军", 4: "统帅", 5: "传奇", 6: "万古", 7: "超凡", 8: "冠绝"]
    static let allBracketLabel = "全部段位"
    static let abilityIconBase = "https://cdn.cloudflare.steamstatic.com/apps/dota2/images/dota_react/abilities/"
    private static let cdn = "https://cdn.cloudflare.steamstatic.com"
    private static let primaryAttrLabels = ["str": "力量", "agi": "敏捷", "int": "智力"]
    private static let behaviorZhTable: [(String, String)] = [
        ("Unit Target", "单位目标"), ("Point Target", "点目标"), ("Vector Target", "矢量目标"), ("No Target", "无目标"),
        ("AOE", "范围"), ("Aura", "光环"), ("Channelled", "持续施法"), ("Toggled", "切换"), ("Passive", "被动")
    ]
    private static let dmgZh = ["Physical": "物理", "Magical": "魔法", "Pure": "纯粹"]
    /// Valve 物品属性标题里 $ 后面的统计类型 → 中文
    static let itemStatLabels = [
        "str": "力量", "agi": "敏捷", "int": "智力", "all": "全属性", "selected_attrib": "所选属性",
        "damage": "攻击力", "armor": "护甲", "health": "生命值", "hp_regen": "生命恢复", "hp_regen_amp": "生命恢复",
        "mana": "魔法值", "mana_regen": "魔法恢复", "attack": "攻击速度", "attack_speed": "攻击速度",
        "move_speed": "移动速度", "spell_resist": "魔法抗性", "lifesteal": "吸血", "spell_lifesteal": "技能吸血",
        "evasion": "闪避", "cast_range": "施法距离", "attack_range": "攻击距离", "attack_range_melee": "攻击距离（近战英雄）",
        "cooldown_reduction": "冷却时间减少", "restoration_amp": "恢复增强", "projectile_speed": "弹道速度",
        "aoe_bonus": "作用范围加成", "bonus_aoe": "作用范围加成"
    ]

    // MARK: - 文本（对应 textUtil.js）

    private static let reBr = try! NSRegularExpression(pattern: "<\\s*br\\s*/?\\s*>", options: .caseInsensitive)
    private static let reBlockEnd = try! NSRegularExpression(pattern: "</(p|div|h\\d|li)>", options: .caseInsensitive)
    private static let reTag = try! NSRegularExpression(pattern: "<[^>]+>")
    private static let reAroundNewline = try! NSRegularExpression(pattern: "[ \\t]*\\n[ \\t]*")
    private static let reBlankRuns = try! NSRegularExpression(pattern: "\n{3,}")
    private static let reTalent = try! NSRegularExpression(pattern: "\\{s:([^}]+)\\}")
    private static let reDesc = try! NSRegularExpression(pattern: "%([a-zA-Z_0-9]+)%")
    private static let reHeader = try! NSRegularExpression(pattern: "\\$([a-zA-Z_0-9]+)")
    private static let reAbilityMeta = try! NSRegularExpression(pattern: "^Ability(CastRange|CastPoint|ChannelTime|Duration|Cooldown|ManaCost|Damage|Charge)")
    private static let reOnlyToken = try! NSRegularExpression(pattern: "^\\+?\\$([a-zA-Z_0-9]+)$")

    /// 去掉 Valve 文本里的 HTML 标签，换行保留成 \n；实体解码；%% 是转义的百分号
    static func stripHtml(_ raw: Any?) -> String {
        var s = text(raw)
        s = reBr.stringByReplacingMatches(in: s, range: NSRange(location: 0, length: (s as NSString).length), withTemplate: "\n")
        s = reBlockEnd.stringByReplacingMatches(in: s, range: NSRange(location: 0, length: (s as NSString).length), withTemplate: "\n")
        s = reTag.stringByReplacingMatches(in: s, range: NSRange(location: 0, length: (s as NSString).length), withTemplate: "")
        s = s.replacingOccurrences(of: "&nbsp;", with: " ")
        s = s.replacingOccurrences(of: "&amp;", with: "&")
        s = s.replacingOccurrences(of: "&lt;", with: "<")
        s = s.replacingOccurrences(of: "&gt;", with: ">")
        s = s.replacingOccurrences(of: "&quot;", with: "\"")
        s = s.replacingOccurrences(of: "%%", with: "%")
        s = reAroundNewline.stringByReplacingMatches(in: s, range: NSRange(location: 0, length: (s as NSString).length), withTemplate: "\n")
        s = reBlankRuns.stringByReplacingMatches(in: s, range: NSRange(location: 0, length: (s as NSString).length), withTemplate: "\n\n")
        return s.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /// 数值写成界面上的样子：整数不带小数，其余保留一位
    static func fmtNum(_ v: Any?) -> String {
        guard let n = dbl(v) else { return "" }
        return fmtNum(n)
    }

    static func fmtNum(_ n: Double) -> String {
        guard n.isFinite else { return "" }
        let r = jsRound(n * 10) / 10
        if let i = Int(exactly: r) { return String(i) }
        return String(r)
    }

    /// 等级 1~30 的属性（三个原生端和服务端是同一份公式）。
    /// base 来自英雄资料的一级数值（Valve 的口径，伤害已经包含一级时的主属性）：
    ///   每点力量 +22 生命 +0.1 生命恢复；每点智力 +12 魔法 +0.05 魔法恢复；每点敏捷 +1/6 护甲 +1 攻速
    ///   主属性每点 +1 攻击；攻击次数 / 秒 = (1 / 基础攻击间隔) × (1 + 额外攻速 / 100)
    /// level 夹到 1~30（向下取整；不是数字按 1 级算）
    ///
    /// 向量（灰烬之灵 str 21 / agi 21 / int 20，成长 2.5 / 3.2 / 2.2，生命 620，魔法 315，伤害 51~55，护甲 3.5，攻速 1.7，主敏捷）：
    ///   1 级 → 生命 620 魔法 315 伤害 51 护甲 3.5 每秒 0.59；10 级 → 力量 43.5 生命 1115 恢复 4.9 魔法 553 恢复 2 伤害 80~84 护甲 8.3 每秒 0.76
    static func statsAtLevel(_ base: HeroBase, _ level: Double) -> HeroStatsAtLevel {
        let asked = level.isFinite && level != 0 ? level : 1
        let lv = max(1, min(30, Int(asked.rounded(.down))))
        let k = Double(lv - 1)
        let str = base.str + base.strGain * k
        let agi = base.agi + base.agiGain * k
        let int = base.int + base.intGain * k
        let primary = base.primaryAttr == "str" ? str : (base.primaryAttr == "agi" ? agi : int)
        let primaryBase = base.primaryAttr == "str" ? base.str : (base.primaryAttr == "agi" ? base.agi : base.int)
        let bonus = primary - primaryBase
        let bonusAs = agi - base.agi
        func r1(_ n: Double) -> Double { jsRound(n * 10) / 10 }
        return HeroStatsAtLevel(
            level: lv,
            str: r1(str), agi: r1(agi), int: r1(int),
            health: Int(jsRound(base.health + (str - base.str) * 22)),
            healthRegen: r1(base.healthRegen + (str - base.str) * 0.1),
            mana: Int(jsRound(base.mana + (int - base.int) * 12)),
            manaRegen: r1(base.manaRegen + (int - base.int) * 0.05),
            damageMin: Int(jsRound(base.damageMin + bonus)),
            damageMax: Int(jsRound(base.damageMax + bonus)),
            armor: r1(base.armor + bonusAs / 6),
            magicResist: base.magicResist,
            attackPerSec: jsRound((1 / base.attackRate) * (1 + bonusAs / 100) * 100) / 100,
            moveSpeed: base.moveSpeed
        )
    }

    static func statsAtLevel(_ base: HeroBase, level: Int) -> HeroStatsAtLevel {
        statsAtLevel(base, Double(level))
    }

    /// Valve 的属性标题里可以用 $key 引用同一个技能 / 物品的其它数值（"+$damage" → "+9"）。
    /// 引用的名字找不到时用这条数值自己的值，再找不到就去掉 $（换成空）
    static func resolveHeader(_ header: String, specialValues: [[String: Any]]?, own: [String: Any]?) -> String {
        replaceMatches(reHeader, in: header) { groups in
            let key = groups[1]
            var hit: [String: Any]? = (specialValues ?? []).first { text(field($0, "name")) == key }
            if hit == nil, let own = own, text(field(own, "name")) == key { hit = own }
            if let hit = hit, let values = field(hit, "values_float") as? [Any], let first = values.first {
                let pct = (field(hit, "is_percentage") as? Bool) ?? false
                return fmtNum(first) + (pct ? "%" : "")
            }
            if let own = own, let values = field(own, "values_float") as? [Any], let first = values.first {
                return fmtNum(first)
            }
            return ""
        }
    }

    /// 天赋 / 技能文本里的 {s:key} 占位：先看天赋自己的数值，再看它在哪个技能的加成里（按天赋 name 匹配 bonuses），最后看同名数值
    static func talentValue(talent: [String: Any], key: String, abilities: [[String: Any]]) -> Double? {
        let own = ((talent["special_values"] as? [[String: Any]]) ?? []).first { text(field($0, "name")) == key }
        if let own = own, let values = field(own, "values_float") as? [Any], !values.isEmpty {
            return dbl(values.first)
        }
        let talentName = text(field(talent, "name"))
        for a in abilities {
            for s in (a["special_values"] as? [[String: Any]]) ?? [] {
                for b in (s["bonuses"] as? [[String: Any]]) ?? [] {
                    guard let bv = field(b, "value") else { continue }
                    if text(field(b, "name")) == talentName { return dbl(bv) }
                }
            }
        }
        for a in abilities {
            if let s = (a["special_values"] as? [[String: Any]])?.first(where: { text(field($0, "name")) == key }),
               let values = field(s, "values_float") as? [Any], !values.isEmpty {
                return dbl(values.first)
            }
        }
        return nil
    }

    /// 天赋文字："+{s:value} 攻击力" → "+12 攻击力"；找不到数值时占位换成 ?
    static func resolveTalentText(talent: [String: Any], abilities: [[String: Any]]) -> String {
        let template = text(field(talent, "name_loc"))
        return replaceMatches(reTalent, in: template) { groups in
            guard let v = talentValue(talent: talent, key: groups[1], abilities: abilities) else { return "?" }
            return fmtNum(v)
        }
    }

    /// 技能描述里的 %key% 占位（按选中的等级取值；等级超出最高级按最高级）。名字不区分大小写；找不到的占位原样保留
    static func resolveDesc(_ template: String, specialValues: [[String: Any]]?, level: Int) -> String {
        let lv = max(1, level)
        let list = (specialValues ?? []).map { (text(field($0, "name")).lowercased(), $0) }
        return replaceMatches(reDesc, in: template) { groups in
            let key = groups[1].lowercased()
            guard let s = list.first(where: { $0.0 == key })?.1 else { return groups[0] }
            let values = (field(s, "values_float") as? [Any]) ?? []
            guard !values.isEmpty, let v = dbl(values[min(lv, values.count) - 1]) else { return groups[0] }
            return fmtNum(v) + (((field(s, "is_percentage") as? Bool) ?? false) ? "%" : "")
        }
    }

    /// 同上，但输入是整理好的数值（页面按选中的等级现算描述时用）；values 里已经是带 % 的文字
    static func resolveDescLevel(_ template: String, special: [HeroSpecialValue], level: Int) -> String {
        let lv = max(1, level)
        let list = special.map { ($0.key.lowercased(), $0) }
        return replaceMatches(reDesc, in: template) { groups in
            let key = groups[1].lowercased()
            guard let s = list.first(where: { $0.0 == key })?.1, !s.values.isEmpty else { return groups[0] }
            return s.values[min(lv, s.values.count) - 1]
        }
    }

    /// 物品的一行属性整理成 { label, values }：去掉标签 / 冒号 / 加号（加号挪到数值前面），
    /// "+$str" 这种只有统计类型的标题换成中文名，"$xxx" 出现在文字中间时换成数值
    static func itemStatRow(_ s: [String: Any], specialValues: [[String: Any]]?) -> ItemLibrary.Value {
        let raw = stripHtml(field(s, "heading_loc"))
        let pct = (field(s, "is_percentage") as? Bool) ?? false
        let floats = (field(s, "values_float") as? [Any]) ?? []
        let plus = raw.hasPrefix("+")
        if let m = reOnlyToken.firstMatch(in: raw, range: NSRange(location: 0, length: (raw as NSString).length)) {
            let token = (raw as NSString).substring(with: m.range(at: 1))
            let label = itemStatLabels[token] ?? token
            let values = floats.map { (plus ? "+" : "") + fmtNum($0) + (pct ? "%" : "") }
            return ItemLibrary.Value(header: label, values: values)
        }
        var label = resolveHeader(raw, specialValues: specialValues, own: s)
        if label.hasPrefix("+") { label.removeFirst() }
        if label.hasSuffix(":") || label.hasSuffix("：") { label.removeLast() }
        let values = floats.map { v -> String in
            let t = fmtNum(v)
            let signed = t.hasPrefix("+") || t.hasPrefix("-")
            return (plus && !signed ? "+" : "") + t + (pct ? "%" : "")
        }
        return ItemLibrary.Value(header: label.trimmingCharacters(in: .whitespacesAndNewlines), values: values)
    }

    /// OpenDota 的英文施法方式（"Point Target"、"Passive"…）→ 中文，多个用 · 连接
    static func behaviorZh(_ behavior: Any?) -> String {
        let s = text(behavior)
        guard !s.isEmpty else { return "" }
        return behaviorZhTable.filter { s.contains($0.0) }.map { $0.1 }.joined(separator: " · ")
    }

    static func damageTypeZh(_ dmgType: Any?) -> String {
        dmgZh[text(dmgType)] ?? ""
    }

    // MARK: - 英雄榜（对应 heroBoard.js）

    /// 某个段位（nil = 1~8 加总）的场次 / 胜场 / 胜率
    ///
    /// 向量：{ 1_pick 100, 1_win 50, 2_pick 300, 2_win 150, 7_pick 1000, 7_win 530, 8_pick 100, 8_win 50 }
    ///   → 全部 picks 1500 wins 780 胜率 52；7 段位 53；3 段位 0
    static func bracketStats(_ row: [String: Any], _ bracket: Int?) -> HeroBracketStat {
        var picks = 0
        var wins = 0
        if let b = bracket {
            picks = num(field(row, "\(b)_pick"))
            wins = num(field(row, "\(b)_win"))
        } else {
            for b in 1...8 {
                picks += num(field(row, "\(b)_pick"))
                wins += num(field(row, "\(b)_win"))
            }
        }
        let rate = picks > 0 ? jsRound(Double(wins) / Double(picks) * 1000) / 10 : 0
        return HeroBracketStat(bracket: bracket ?? 0, picks: picks, wins: wins, winRate: rate)
    }

    /// 按胜率分级：前 10% T0，再 25% T1，再 35% T2，其余 T3；场次太少的英雄不分级（tier = ""）。
    ///
    /// 向量：9 个 5000 场的英雄（胜率 55 … 48）+ 1 个 50 场的 → T0 1 个、T1 3 个、T2 3 个、T3 2 个，50 场的那个不分级
    static func assignTiers(_ rows: [HeroBoardRow]) -> [HeroBoardRow] {
        var out = rows
        let ranked = rows.enumerated()
            .filter { $0.element.picks >= $0.element.minPicks }
            .sorted { a, b in
                if a.element.winRate != b.element.winRate { return a.element.winRate > b.element.winRate }
                if a.element.picks != b.element.picks { return a.element.picks > b.element.picks }
                return a.offset < b.offset
            }
        let n = ranked.count
        let t0 = Int((Double(n) * 0.1).rounded(.up))
        let t1 = Int((Double(n) * 0.25).rounded(.up))
        let t2 = Int((Double(n) * 0.35).rounded(.down))
        for (i, r) in ranked.enumerated() {
            let tier = i < t0 ? "T0" : (i < t0 + t1 ? "T1" : (i < t0 + t1 + t2 ? "T2" : "T3"))
            out[r.offset].tier = tier
        }
        return out
    }

    /// OpenDota 的 pub_win_trend / pub_pick_trend 是最近 7 天每天的胜场 / 场次（最后一个是没过完的当天，不算）。
    /// 胜率变化 = 最近 3 个完整天（下标 3~5）的胜率 − 前 3 天（0~2）的胜率，单位百分点；
    /// 选择率变化 = 该英雄占全部英雄场次的比例在两段之间的相对变化（%）。任一数组不足 6 个数 → 都是 nil
    /// （规则和服务端 heroBoard.js 的 computeTrends 一致）
    ///
    /// 向量：英雄 A 场次 [100,100,100,120,120,120,50] 胜场 [50,50,50,60,60,60,20]，英雄 B 场次 [100,100,100,80,80,80,30] 胜场 [50,50,50,36,36,36,10]
    ///   → A 胜率变化 0.0、选择率变化 +20.0；B 胜率变化 −5.0、选择率变化 −20.0
    struct Trend {
        let winTrend: Double?
        let pickTrend: Double?
    }

    static func computeTrends(_ rows: [[String: Any]]) -> [Int: Trend] {
        let days = 6
        var totalPicks = [Int](repeating: 0, count: days)
        for r in rows {
            let t = (field(r, "pub_pick_trend") as? [Any]) ?? []
            for i in 0..<days where i < t.count { totalPicks[i] += num(t[i]) }
        }
        var out: [Int: Trend] = [:]
        for r in rows {
            let id = num(field(r, "id"))
            let picks = ((field(r, "pub_pick_trend") as? [Any]) ?? []).map { num($0) }
            let wins = ((field(r, "pub_win_trend") as? [Any]) ?? []).map { num($0) }
            if picks.count < days || wins.count < days {
                out[id] = Trend(winTrend: nil, pickTrend: nil)
                continue
            }
            var rp = 0, pp = 0, rw = 0, pw = 0, rt = 0, pt = 0
            for i in 0..<3 {
                pp += picks[i]
                pw += wins[i]
                pt += totalPicks[i]
            }
            for i in 3..<6 {
                rp += picks[i]
                rw += wins[i]
                rt += totalPicks[i]
            }
            let winTrend: Double? = (rp != 0 && pp != 0) ? jsRound((Double(rw) / Double(rp) - Double(pw) / Double(pp)) * 1000) / 10 : nil
            let pickTrend: Double? = (rp != 0 && pp != 0 && rt != 0 && pt != 0) ? jsRound((Double(rp) / Double(rt) / (Double(pp) / Double(pt)) - 1) * 1000) / 10 : nil
            out[id] = Trend(winTrend: winTrend, pickTrend: pickTrend)
        }
        return out
    }

    /// 英雄榜。bracket：nil 全部 / 1~8；position：0 不限 / 1~5；sort：win 胜率（默认）| pick 选择率。
    /// positions 是位置表（见 OpenDotaClient.positionTable），zhNames 是内置表没有的英雄的中文名（Valve 英雄列表）
    static func buildHeroBoard(rows: [[String: Any]], positions: [Int: Int], zhNames: [Int: String], bracket: Int?, position: Int, sort: String) -> HeroBoard {
        let minPicks = (bracket ?? 0) >= 5 ? 30 : 200
        let trends = computeTrends(rows)
        var totalPicks = 0
        for h in rows { totalPicks += bracketStats(h, bracket).picks }
        var list: [HeroBoardRow] = rows.map { h in
            let id = num(field(h, "id"))
            let en = text(field(h, "localized_name"))
            let meta = DotaMeta.getHero(id, fallback: en)
            // 内置表有的用表里的中文名；没有的（新英雄）用 Valve 的中文名，再没有就用英文名
            let name = DotaMeta.hasHero(id) ? meta.name : (zhNames[id] ?? meta.name)
            let pos = positions[id] ?? 1
            let s = bracketStats(h, bracket)
            let roles = (field(h, "roles") as? [Any] ?? []).map { odRoleLabels[text($0)] ?? "" }.filter { !$0.isEmpty }
            let pickRate = totalPicks > 0 ? jsRound(Double(s.picks) / Double(totalPicks) * 1000) / 10 : 0
            return HeroBoardRow(
                heroId: id,
                name: name,
                nameEn: en,
                short: meta.short,
                colorHex: meta.colorHex,
                heroIconUrl: DotaMeta.heroIconUrl(id),
                position: pos,
                positionLabel: positionLabels[pos] ?? "",
                roleLabel: pos >= 4 ? "辅助" : "核心",
                roles: roles,
                picks: s.picks,
                wins: s.wins,
                winRate: s.winRate,
                pickRate: pickRate,
                // 胜率变化只在"全部段位"提供
                winTrend: bracket == nil ? trends[id]?.winTrend : nil,
                pickTrend: bracket == nil ? trends[id]?.pickTrend : nil,
                minPicks: minPicks,
                tier: ""
            )
        }
        list = assignTiers(list)
        let byPick = sort == "pick"
        let filtered = list.enumerated()
            .filter { position == 0 || $0.element.position == position }
            .sorted { a, b in
                let av = byPick ? a.element.pickRate : a.element.winRate
                let bv = byPick ? b.element.pickRate : b.element.winRate
                if av != bv { return av > bv }
                return a.offset < b.offset
            }
            .map { $0.element }
        let bracketText = bracket.map(String.init) ?? "all"
        let bracketLabel = bracket.flatMap { bracketLabels[$0] } ?? (bracket == nil ? allBracketLabel : bracketText)
        return HeroBoard(bracket: bracketText, bracketLabel: bracketLabel, position: position, sort: sort, list: filtered)
    }

    // MARK: - 英雄详情（对应 heroInfo.js）

    /// 一个技能整理成界面用的结构。valve 是 Valve 的技能数据（可能没有），od 是 OpenDota 常量里的同名技能；
    /// fallbackType 是不是先天技能时的类型（调用方按顺序决定：第 4 个是大招，前 3 个基础，其余次级）
    private static func shapeAbility(key: String, valve: [String: Any]?, od: [String: Any]?, fallbackType: String) -> HeroAbility {
        let v = valve ?? [:]
        let o = od ?? [:]
        let specialValues = (field(v, "special_values") as? [[String: Any]]) ?? []
        var special: [HeroSpecialValue] = []
        for s in specialValues {
            var header = stripHtml(resolveHeader(text(field(s, "heading_loc")), specialValues: specialValues, own: s))
            if header.hasSuffix(":") || header.hasSuffix("：") { header.removeLast() }
            let pct = (field(s, "is_percentage") as? Bool) ?? false
            let values = (field(s, "values_float") as? [Any] ?? []).map { fmtNum($0) + (pct ? "%" : "") }
            special.append(HeroSpecialValue(key: text(field(s, "name")), header: header.trimmingCharacters(in: .whitespacesAndNewlines), values: values, pct: pct))
        }
        // 表格里列出来的数值：有标题、有值，且不是冷却 / 魔耗 / 施法距离这类单独显示的
        var values = special.filter { sv in
            !sv.header.isEmpty && !sv.values.isEmpty && !isAbilityMeta(sv.key)
        }
        func cleaned(_ list: [Any]) -> [String] {
            list.map { fmtNum($0) }.filter { !$0.isEmpty && $0 != "0" }
        }
        let valveCooldowns = field(v, "cooldowns").map { flat($0) } ?? odList(field(o, "cd"))
        let cooldowns = cleaned(valveCooldowns)
        let valveMana = field(v, "mana_costs").map { flat($0) } ?? odList(field(o, "mc"))
        let mana = cleaned(valveMana)
        if let castRange = flat(field(v, "cast_ranges")).first, let n = dbl(castRange), n != 0 {
            values.append(HeroSpecialValue(key: "cast_range", header: "施法距离", values: [fmtNum(n)], pct: false))
        }
        let innate = (field(v, "ability_is_innate") as? Bool) ?? (field(o, "is_innate") as? Bool) ?? false
        let img = text(field(o, "img"))
        let descTemplate = stripHtml(orText(field(v, "desc_loc"), field(o, "desc")))
        let dispelRaw = text(field(o, "dispellable"))
        var name = orText(field(v, "name_loc"), field(o, "dname"))
        if name.isEmpty { name = key }
        let maxLevel = max(1, Int(orDouble(field(v, "max_level"), field(o, "max_level")) ?? 0))
        let notes = (field(v, "notes_loc") as? [Any] ?? []).map { resolveDesc(stripHtml($0), specialValues: specialValues, level: 99) }.filter { !$0.isEmpty }
        return HeroAbility(
            key: key,
            name: name,
            img: img.isEmpty ? Self.abilityIconBase + key + ".png" : cdn + img,
            type: innate ? "innate" : fallbackType,
            innate: innate,
            maxLevel: maxLevel,
            descTemplate: descTemplate,
            descMax: resolveDesc(descTemplate, specialValues: specialValues, level: 99),
            lore: stripHtml(orText(field(v, "lore_loc"), field(o, "lore"))),
            notes: notes,
            scepter: resolveDesc(stripHtml(field(v, "scepter_loc")), specialValues: specialValues, level: 99),
            shard: resolveDesc(stripHtml(field(v, "shard_loc")), specialValues: specialValues, level: 99),
            hasScepter: (field(v, "ability_has_scepter") as? Bool) ?? false,
            hasShard: (field(v, "ability_has_shard") as? Bool) ?? false,
            values: values,
            special: special,
            cooldowns: cooldowns,
            mana: mana,
            behavior: behaviorZh(field(o, "behavior")),
            damageType: damageTypeZh(field(o, "dmg_type")),
            bkbPierce: text(field(o, "bkbpierce")).lowercased().hasPrefix("yes"),
            dispel: dispelRaw.lowercased().hasPrefix("yes") ? "yes" : (dispelRaw.lowercased().hasPrefix("no") ? "no" : (dispelRaw.isEmpty ? "" : "strong"))
        )
    }

    /// 英雄详情（概况）。valve 是 Valve 的英雄资料（拿不到时传 nil，用 OpenDota 的英文兜底），heroAbilities / abilities 是 OpenDota 常量，
    /// statsRows 是 /heroStats，zhName 是内置表没有的英雄的中文名。两边都没有这个英雄的数据时返回 nil
    static func buildHeroInfo(heroId: Int, valve: [String: Any]?, heroAbilities: Any?, abilities: Any?, statsRows: Any?, zhName: String?) -> HeroInfo? {
        let meta = DotaMeta.getHero(heroId)
        let heroKey = DotaMeta.heroKey(heroId) ?? ""
        let constants = abilities as? [String: Any]
        let odHero: [String: Any] = heroKey.isEmpty ? [:] : ((heroAbilities as? [String: Any])?[heroKey] as? [String: Any] ?? [:])
        let allValveAbilities = (valve?["abilities"] as? [[String: Any]]) ?? []
        var valveByKey: [String: [String: Any]] = [:]
        for a in allValveAbilities { valveByKey[text(field(a, "name"))] = a }
        let statsList = (statsRows as? [[String: Any]]) ?? []
        let row = statsList.first { num(field($0, "id")) == heroId } ?? [:]

        // 技能：按 OpenDota 的顺序（Q W E R + 先天 / 次级技能）；第 4 个是大招，其余非先天的标成次级技能。
        // OpenDota 的顺序里没有它（常量拿不到）而 Valve 有：按 Valve 的顺序
        var abilityList: [String] = (field(odHero, "abilities") as? [Any] ?? []).map { text($0) }.filter { constants?[$0] != nil }
        if abilityList.isEmpty, !allValveAbilities.isEmpty { abilityList = allValveAbilities.map { text(field($0, "name")) } }
        var list: [HeroAbility] = []
        for (i, key) in abilityList.enumerated() {
            let fallbackType = i == 3 ? "ultimate" : (i < 3 ? "basic" : "sub")
            list.append(shapeAbility(key: key, valve: valveByKey[key], od: constants?[key] as? [String: Any], fallbackType: fallbackType))
        }
        // Valve 有、OpenDota 顺序里没有的（新技能）也补上，放在最后
        let listed = Set(list.map { $0.key })
        for a in allValveAbilities {
            let key = text(field(a, "name"))
            if !listed.contains(key) {
                list.append(shapeAbility(key: key, valve: a, od: constants?[key] as? [String: Any], fallbackType: "sub"))
            }
        }

        // 天赋：OpenDota 给的天赋等级是 1~4（第几个天赋），对应 10 / 15 / 20 / 25 级
        let talentLevelOf = [1: 10, 2: 15, 3: 20, 4: 25]
        let talentLevelsByOrder = [10, 15, 20, 25]
        var talentLevels: [String: Int] = [:]
        for t in (field(odHero, "talents") as? [[String: Any]]) ?? [] {
            talentLevels[text(field(t, "name"))] = talentLevelOf[num(field(t, "level"))] ?? 0
        }
        var talents: [HeroTalent] = []
        for (i, t) in ((field(valve ?? [:], "talents") as? [[String: Any]]) ?? []).enumerated() {
            let key = text(field(t, "name"))
            let level: Int
            if let known = talentLevels[key], known > 0 {
                level = known
            } else {
                // OpenDota 没给这个天赋的等级：按它排在第几对算（10 / 15 / 20 / 25）
                level = talentLevelsByOrder[min(i / 2, 3)]
            }
            talents.append(HeroTalent(
                key: key,
                name: resolveTalentText(talent: t, abilities: allValveAbilities),
                level: level,
                side: i % 2 == 0 ? "left" : "right"
            ))
        }
        // 兜底：Valve 没给天赋时用 OpenDota 的名字
        if talents.isEmpty {
            for (i, t) in ((field(odHero, "talents") as? [[String: Any]]) ?? []).enumerated() {
                let key = text(field(t, "name"))
                let odName = (constants?[key] as? [String: Any]).map { text(field($0, "dname")) } ?? ""
                talents.append(HeroTalent(key: key, name: odName.isEmpty ? key : odName, level: talentLevelOf[num(field(t, "level"))] ?? 10, side: i % 2 == 0 ? "left" : "right"))
            }
        }

        let v = valve ?? [:]
        // 内置表没有的英雄（新英雄）：中文名用 Valve 英雄列表里的
        let zh = (zhName?.isEmpty == false) ? zhName : nil
        let name = zh ?? meta.name
        let short = zh != nil ? String(name.prefix(2)) : meta.short
        let pa = num(field(v, "primary_attr"))
        let primaryAttr: String = {
            if valve != nil { return pa == 0 ? "str" : (pa == 1 ? "agi" : "int") }
            let p = text(field(row, "primary_attr"))
            return (p == "agi" || p == "int") ? p : "str"
        }()

        // 一级数值：Valve 的口径。Valve 不可用时用 heroStats 拼：它的 base_* 不含属性加成（伤害不含主属性、生命不含力量），这里加回去
        let base: HeroBase
        if valve != nil {
            base = HeroBase(
                str: dbl(field(v, "str_base")) ?? 0, agi: dbl(field(v, "agi_base")) ?? 0, int: dbl(field(v, "int_base")) ?? 0,
                strGain: dbl(field(v, "str_gain")) ?? 0, agiGain: dbl(field(v, "agi_gain")) ?? 0, intGain: dbl(field(v, "int_gain")) ?? 0,
                health: dbl(field(v, "max_health")) ?? 0, healthRegen: dbl(field(v, "health_regen")) ?? 0,
                mana: dbl(field(v, "max_mana")) ?? 0, manaRegen: dbl(field(v, "mana_regen")) ?? 0,
                damageMin: dbl(field(v, "damage_min")) ?? 0, damageMax: dbl(field(v, "damage_max")) ?? 0,
                armor: dbl(field(v, "armor")) ?? 0, magicResist: dbl(field(v, "magic_resistance")) ?? 0,
                attackRate: dbl(field(v, "attack_rate")) ?? 0, attackRange: dbl(field(v, "attack_range")) ?? 0,
                projectileSpeed: dbl(field(v, "projectile_speed")) ?? 0, moveSpeed: dbl(field(v, "movement_speed")) ?? 0,
                turnRate: dbl(field(v, "turn_rate")) ?? 0, dayVision: dbl(field(v, "sight_range_day")) ?? 0, nightVision: dbl(field(v, "sight_range_night")) ?? 0,
                primaryAttr: primaryAttr
            )
        } else if !row.isEmpty {
            let str = dbl(field(row, "base_str")) ?? 0
            let agi = dbl(field(row, "base_agi")) ?? 0
            let int = dbl(field(row, "base_int")) ?? 0
            let primaryBase = primaryAttr == "str" ? str : (primaryAttr == "agi" ? agi : int)
            base = HeroBase(
                str: str, agi: agi, int: int,
                strGain: dbl(field(row, "str_gain")) ?? 0, agiGain: dbl(field(row, "agi_gain")) ?? 0, intGain: dbl(field(row, "int_gain")) ?? 0,
                health: (dbl(field(row, "base_health")) ?? 0) + str * 22, healthRegen: (dbl(field(row, "base_health_regen")) ?? 0) + str * 0.1,
                mana: (dbl(field(row, "base_mana")) ?? 0) + int * 12, manaRegen: (dbl(field(row, "base_mana_regen")) ?? 0) + int * 0.05,
                damageMin: (dbl(field(row, "base_attack_min")) ?? 0) + primaryBase, damageMax: (dbl(field(row, "base_attack_max")) ?? 0) + primaryBase,
                armor: (dbl(field(row, "base_armor")) ?? 0) + agi / 6, magicResist: dbl(field(row, "base_mr")) ?? 0,
                attackRate: dbl(field(row, "attack_rate")) ?? 0, attackRange: dbl(field(row, "attack_range")) ?? 0,
                projectileSpeed: dbl(field(row, "projectile_speed")) ?? 0, moveSpeed: dbl(field(row, "move_speed")) ?? 0,
                turnRate: dbl(field(row, "turn_rate")) ?? 0, dayVision: dbl(field(row, "day_vision")) ?? 0, nightVision: dbl(field(row, "night_vision")) ?? 0,
                primaryAttr: primaryAttr
            )
        } else {
            return nil
        }

        let roles: [HeroRole] = valve != nil
            ? (field(v, "role_levels") as? [Any] ?? []).prefix(roleLabels.count).enumerated().compactMap { i, lv in
                let level = num(lv)
                return level > 0 ? HeroRole(key: i, label: roleLabels[i], level: level) : nil
            }
            : (field(row, "roles") as? [Any] ?? []).enumerated().compactMap { i, r in
                let label = odRoleLabels[text(r)] ?? ""
                return label.isEmpty ? nil : HeroRole(key: i, label: label, level: 1)
            }
        let all = bracketStats(row, nil)
        let trends = computeTrends(statsList)[heroId]
        var totalPicks = 0
        for h in statsList { totalPicks += bracketStats(h, nil).picks }
        let pickRate = totalPicks > 0 ? jsRound(Double(all.picks) / Double(totalPicks) * 1000) / 10 : 0
        let attackType: String = valve != nil
            ? (num(field(v, "attack_capability")) == 2 ? "远程" : "近战")
            : (text(field(row, "attack_type")) == "Ranged" ? "远程" : "近战")
        let nameEn = orText(field(row, "localized_name"), text(field(v, "name")).replacingOccurrences(of: "^npc_dota_hero_", with: "", options: .regularExpression))

        return HeroInfo(
            heroId: heroId,
            name: name,
            short: short,
            colorHex: meta.colorHex,
            heroIconUrl: DotaMeta.heroIconUrl(heroId),
            heroFallbackUrl: DotaMeta.heroFallbackIconUrl(heroId),
            nameEn: nameEn,
            bio: stripHtml(field(v, "bio_loc")),
            hype: stripHtml(field(v, "hype_loc")),
            npe: stripHtml(field(v, "npe_desc_loc")),
            complexity: max(1, num(field(v, "complexity"))),
            attackType: attackType,
            primaryAttr: primaryAttr,
            primaryAttrLabel: primaryAttrLabels[primaryAttr] ?? "",
            roles: Array(roles),
            base: base,
            abilities: list,
            talents: talents,
            facets: (field(v, "facets") as? [[String: Any]] ?? []).map { f in
                HeroFacet(name: orText(field(f, "name_loc"), field(f, "name")), desc: stripHtml(field(f, "desc_loc")))
            },
            stats: HeroStatsSummary(
                picks: all.picks, wins: all.wins, winRate: all.winRate, pickRate: pickRate,
                winTrend: trends?.winTrend,
                pickTrend: trends?.pickTrend,
                brackets: (1...8).map { bracketStats(row, $0) }
            )
        )
    }

    /// 克制关系：OpenDota matchups 的 advantage，高的是这个英雄好打的，低的是克制这个英雄的（各取前 6 个）
    static func buildCounters(rows: Any?) -> HeroCounters {
        let usable = ((rows as? [[String: Any]]) ?? []).filter {
            num(field($0, "games_played")) >= 30 && DotaMeta.heroKey(num(field($0, "hero_id"))) != nil
        }
        let sorted = usable.enumerated().sorted { a, b in
            let av = dbl(field(a.element, "advantage")) ?? 0
            let bv = dbl(field(b.element, "advantage")) ?? 0
            if av != bv { return av > bv }
            return a.offset < b.offset
        }.map { $0.element }
        func shape(_ r: [String: Any]) -> HeroCounter {
            let id = num(field(r, "hero_id"))
            let meta = DotaMeta.getHero(id)
            let games = num(field(r, "games_played"))
            let wins = num(field(r, "wins"))
            return HeroCounter(
                heroId: id, name: meta.name, short: meta.short, colorHex: meta.colorHex, heroIconUrl: DotaMeta.heroIconUrl(id),
                games: games,
                winRate: games > 0 ? jsRound(Double(wins) / Double(games) * 1000) / 10 : 0,
                advantage: dbl(field(r, "advantage")) ?? 0
            )
        }
        return HeroCounters(good: sorted.prefix(6).map(shape), bad: Array(sorted.suffix(6).reversed()).map(shape))
    }

    /// 出装统计里不出现在出装栏里的（卷轴、肉山掉落物）不算
    private static let buildExcludedNames = ["不朽之守护", "阿哈利姆的赐福", "魔晶", "刷新碎片", "经验书"]
    private static let buildStages = [("start_game_items", "start", "出门装"), ("early_game_items", "early", "前期"), ("mid_game_items", "mid", "中期"), ("late_game_items", "late", "后期")]

    private static func buildItemMeta(_ id: Int) -> (name: String, icon: String, cost: Int)? {
        guard id != 0 else { return nil }
        let name: String
        let icon: String
        let cost: Int
        if let info = ItemInfo.items[id] {
            name = info.name
            icon = info.icon
            cost = info.cost
        } else if let m = ItemTable.items[id] {
            name = m.name
            icon = m.icon
            cost = 0
        } else {
            return nil
        }
        guard !icon.isEmpty, !name.isEmpty, name != "卷轴", !buildExcludedNames.contains(where: { name.contains($0) }) else { return nil }
        return (name, icon, cost)
    }

    /// 攻略：OpenDota 的出装统计（出门 / 前期 / 中期 / 后期各取最常见的 8 件）+ 胜率随时长
    static func buildBuilds(popularity: Any?, durations: Any?) -> HeroBuilds {
        let pop = (popularity as? [String: Any]) ?? [:]
        var stages: [HeroBuildStage] = []
        for (fieldKey, key, label) in buildStages {
            var entries = ((pop[fieldKey] as? [String: Any]) ?? [:]).compactMap { itemId, count -> (itemId: Int, count: Int)? in
                let id = Int(itemId) ?? 0
                guard buildItemMeta(id) != nil else { return nil }
                return (id, num(count))
            }
            entries.sort { a, b in
                if a.count != b.count { return a.count > b.count }
                return a.itemId < b.itemId
            }
            entries = Array(entries.prefix(8))
            let maxCount = entries.first?.count ?? 0
            let items = entries.map { e -> HeroBuildItem in
                let m = buildItemMeta(e.itemId)!
                return HeroBuildItem(
                    itemId: e.itemId, name: m.name, iconUrl: ItemInfo.iconUrl(m.icon), cost: m.cost, count: e.count,
                    share: maxCount > 0 ? Int(jsRound(Double(e.count) / Double(maxCount) * 100)) : 0
                )
            }
            stages.append(HeroBuildStage(key: key, label: label, items: items))
        }
        let bins = ((durations as? [[String: Any]]) ?? []).map { d -> HeroDurationBin in
            let games = num(field(d, "games_played"))
            let wins = num(field(d, "wins"))
            return HeroDurationBin(
                from: num(field(d, "duration_bin")), games: games,
                winRate: jsRound(Double(wins) / Double(max(1, games)) * 1000) / 10
            )
        }
        return HeroBuilds(stages: stages, durations: bins)
    }

    private static let patchDateFormatter: DateFormatter = {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.timeZone = TimeZone(identifier: "UTC")
        f.dateFormat = "yyyy-MM-dd"
        return f
    }()

    /// 补丁的日期（和 JS 的 toISOString().slice(0, 10) 一致，按 UTC 算）
    static func patchDate(_ unixSec: Int64) -> String {
        patchDateFormatter.string(from: Date(timeIntervalSince1970: TimeInterval(unixSec)))
    }

    /// 一个补丁说明里这个英雄的改动（技能 / 天赋），只留有改动的技能；没有时返回 []
    static func shapeHeroChanges(heroId: Int, notes: [String: Any], abilityIds: [String: Any], abilities: [String: Any], valveHero: [String: Any]?) -> [HeroChangeNote] {
        let entry = ((notes["heroes"] as? [[String: Any]]) ?? []).first { num(field($0, "hero_id")) == heroId }
        guard let entry = entry, let abilityNotes = field(entry, "abilities") as? [[String: Any]], !abilityNotes.isEmpty else { return [] }
        let allValveAbilities = (valveHero?["abilities"] as? [[String: Any]]) ?? []
        var valveByKey: [String: [String: Any]] = [:]
        for a in allValveAbilities { valveByKey[text(field(a, "name"))] = a }
        var talents: [String: [String: Any]] = [:]
        for t in (valveHero?["talents"] as? [[String: Any]]) ?? [] { talents[text(field(t, "name"))] = t }
        var out: [HeroChangeNote] = []
        for a in abilityNotes {
            let id = num(field(a, "ability_id"))
            let key = orText(field(abilityIds, String(id)), "ability_\(id)")
            var name = (abilities[key] as? [String: Any]).map { text(field($0, "dname")) } ?? ""
            if name.isEmpty { name = key }
            // 中文用 herodata 里的技能名 / 天赋文字
            if let valveAbility = valveByKey[key] {
                let n = text(field(valveAbility, "name_loc"))
                if !n.isEmpty { name = n }
            } else if let t = talents[key] {
                name = resolveTalentText(talent: t, abilities: allValveAbilities)
            }
            let lines = ((a["ability_notes"] as? [[String: Any]]) ?? []).map { stripHtml(field($0, "note")) }.filter { !$0.isEmpty }
            if lines.isEmpty { continue }
            out.append(HeroChangeNote(key: key, name: name, lines: lines))
        }
        return out
    }

    // MARK: - 小工具

    /// 和 JS 的 String.replace(re, fn) 一样：按正则逐个匹配，用 fn(整段匹配, 各捕获组…) 的返回值替换
    private static func replaceMatches(_ regex: NSRegularExpression, in text: String, replacement: ([String]) -> String) -> String {
        let ns = text as NSString
        let full = NSRange(location: 0, length: ns.length)
        let matches = regex.matches(in: text, range: full)
        guard !matches.isEmpty else { return text }
        var out = ""
        var last = 0
        for m in matches {
            var groups: [String] = []
            for i in 0..<m.numberOfRanges {
                let r = m.range(at: i)
                groups.append(r.location == NSNotFound ? "" : ns.substring(with: r))
            }
            out += ns.substring(with: NSRange(location: last, length: m.range.location - last))
            out += replacement(groups)
            last = m.range.location + m.range.length
        }
        out += ns.substring(from: last)
        return out
    }

    private static func isAbilityMeta(_ key: String) -> Bool {
        reAbilityMeta.firstMatch(in: key, range: NSRange(location: 0, length: (key as NSString).length)) != nil
    }

    /// 对应 JS 的 flat()：嵌一层的数组摊平成一层；不是数组（单个值）当成一个元素的数组；没有 → []
    private static func flat(_ v: Any?) -> [Any] {
        guard let v = v, !(v is NSNull) else { return [] }
        if let arr = v as? [Any] {
            if let inner = arr.first as? [Any] { return inner }
            return arr
        }
        return [v]
    }

    /// OpenDota 常量里的冷却 / 魔耗：数组（["13", "12"]）直接用，字符串（"13/12"）按斜线拆开
    private static func odList(_ v: Any?) -> [Any] {
        guard let v = v, !(v is NSNull) else { return [] }
        if let arr = v as? [Any] { return arr }
        if let s = v as? String { return s.split(separator: "/").map(String.init) }
        return [v]
    }

    /// JSON 里的一个字段：null 和缺字段都算没有
    private static func field(_ obj: [String: Any]?, _ key: String) -> Any? {
        guard let v = obj?[key], !(v is NSNull) else { return nil }
        return v
    }

    /// 数字 / 数字字符串 → 整数，其余 → 0（对应 JS 的 Number(v) || 0）
    private static func num(_ v: Any?) -> Int {
        if let n = v as? NSNumber { return n.intValue }
        if let s = v as? String { return Int(s.trimmingCharacters(in: .whitespacesAndNewlines)) ?? 0 }
        return 0
    }

    /// 数字 / 数字字符串 → Double；其余 → nil
    private static func dbl(_ v: Any?) -> Double? {
        if let n = v as? NSNumber { return n.doubleValue }
        if let s = v as? String { return Double(s.trimmingCharacters(in: .whitespacesAndNewlines)) }
        return nil
    }

    /// 字符串原样；数字写成整数；null / 缺字段 → ""
    private static func text(_ v: Any?) -> String {
        if let s = v as? String { return s }
        if let n = v as? NSNumber { return String(n.int64Value) }
        return ""
    }

    /// JS 的 `a || b`（空串、null 都算没有）
    private static func orText(_ a: Any?, _ b: Any) -> String {
        let s = text(a)
        return s.isEmpty ? text(b) : s
    }

    /// JS 的 `Number(a) || Number(b)`（0、null、不是数字都算没有）
    private static func orDouble(_ a: Any?, _ b: Any?) -> Double? {
        if let x = dbl(a), x != 0 { return x }
        return dbl(b)
    }
}
