import Foundation

struct HeroMeta {
    let id: Int
    let name: String
    let short: String
    let colorHex: UInt32
}

struct RankInfo {
    let rankName: String
    let rankShort: String
    let tag: String
    let estimatedMmr: Int?
}

struct RankReference: Identifiable {
    var id: String { name }
    let name: String
    let mmr: String
    let tag: String
}

/// 一名玩家在一局里的评分（见 DotaMeta.ratePerformance）：rating 保留一位小数，满分 9.9；tier 是档位，决定界面上的颜色
struct PerformanceRating: Equatable {
    let rating: Double
    let tier: String
}

enum DotaMeta {
    static let steam64Base: UInt64 = 76561197960265728

    static let rankTable: [RankReference] = [
        RankReference(name: "先锋 Herald", mmr: "0 ~ 770", tag: "gray"),
        RankReference(name: "卫士 Guardian", mmr: "770 ~ 1540", tag: "green"),
        RankReference(name: "中军 Crusader", mmr: "1540 ~ 2310", tag: "blue"),
        RankReference(name: "统帅 Archon", mmr: "2310 ~ 3080", tag: "blue"),
        RankReference(name: "传奇 Legend", mmr: "3080 ~ 3850", tag: "purple"),
        RankReference(name: "万古流芳 Ancient", mmr: "3850 ~ 4620", tag: "orange"),
        RankReference(name: "超凡入圣 Divine", mmr: "4620 ~ 5620", tag: "blue"),
        RankReference(name: "冠绝一世 Immortal", mmr: "5620+", tag: "red")
    ]

    private static let heroMap: [Int: HeroMeta] = [
        1: HeroMeta(id: 1, name: "敌法师", short: "敌法", colorHex: 0x4E3E94),
        2: HeroMeta(id: 2, name: "斧王", short: "斧王", colorHex: 0xA12727),
        3: HeroMeta(id: 3, name: "祸乱之源", short: "痛苦", colorHex: 0x4A336E),
        4: HeroMeta(id: 4, name: "血魔", short: "血魔", colorHex: 0x8E1E24),
        5: HeroMeta(id: 5, name: "水晶室女", short: "冰女", colorHex: 0x3B82B6),
        6: HeroMeta(id: 6, name: "卓尔游侠", short: "小黑", colorHex: 0x2B5B84),
        7: HeroMeta(id: 7, name: "撼地者", short: "牛头", colorHex: 0x8C5E2A),
        8: HeroMeta(id: 8, name: "主宰", short: "剑圣", colorHex: 0xB55E22),
        9: HeroMeta(id: 9, name: "米拉娜", short: "白虎", colorHex: 0x3E6E9E),
        10: HeroMeta(id: 10, name: "变体精灵", short: "水人", colorHex: 0x1D7EA8),
        11: HeroMeta(id: 11, name: "影魔", short: "影魔", colorHex: 0x7E1F1F),
        12: HeroMeta(id: 12, name: "幻影长矛手", short: "猴子", colorHex: 0x2F7D8A),
        13: HeroMeta(id: 13, name: "帕克", short: "帕克", colorHex: 0x3D78B8),
        14: HeroMeta(id: 14, name: "帕吉", short: "屠夫", colorHex: 0x586E2A),
        15: HeroMeta(id: 15, name: "雷泽", short: "电棍", colorHex: 0x2C649E),
        16: HeroMeta(id: 16, name: "沙王", short: "沙王", colorHex: 0xA67C2E),
        17: HeroMeta(id: 17, name: "风暴之灵", short: "蓝猫", colorHex: 0x2563EB),
        18: HeroMeta(id: 18, name: "斯温", short: "斯温", colorHex: 0x3A6B9C),
        19: HeroMeta(id: 19, name: "小小", short: "小小", colorHex: 0x5C6962),
        20: HeroMeta(id: 20, name: "复仇之魂", short: "VS", colorHex: 0x4B4C8C),
        21: HeroMeta(id: 21, name: "风行者", short: "风行", colorHex: 0x3E8A47),
        22: HeroMeta(id: 22, name: "宙斯", short: "宙斯", colorHex: 0x2B6CB0),
        23: HeroMeta(id: 23, name: "昆卡", short: "船长", colorHex: 0x2E6985),
        25: HeroMeta(id: 25, name: "莉娜", short: "火女", colorHex: 0xC24124),
        26: HeroMeta(id: 26, name: "莱恩", short: "莱恩", colorHex: 0x8C2836),
        27: HeroMeta(id: 27, name: "暗影萨满", short: "萨满", colorHex: 0x8C5B1A),
        28: HeroMeta(id: 28, name: "斯拉达", short: "大鱼", colorHex: 0x2F5C8F),
        29: HeroMeta(id: 29, name: "潮汐猎人", short: "潮汐", colorHex: 0x2C7A68),
        30: HeroMeta(id: 30, name: "巫医", short: "巫医", colorHex: 0x5B3F8A),
        31: HeroMeta(id: 31, name: "巫妖", short: "巫妖", colorHex: 0x2B6E9E),
        32: HeroMeta(id: 32, name: "力丸", short: "隐刺", colorHex: 0x4B528C),
        33: HeroMeta(id: 33, name: "谜团", short: "谜团", colorHex: 0x3C3678),
        34: HeroMeta(id: 34, name: "修补匠", short: "TK", colorHex: 0x6E5A3A),
        35: HeroMeta(id: 35, name: "狙击手", short: "火枪", colorHex: 0x7A543E),
        36: HeroMeta(id: 36, name: "瘟疫法师", short: "死灵", colorHex: 0x3C7A47),
        37: HeroMeta(id: 37, name: "术士", short: "术士", colorHex: 0x8F3624),
        38: HeroMeta(id: 38, name: "兽王", short: "兽王", colorHex: 0x855A32),
        39: HeroMeta(id: 39, name: "痛苦女王", short: "女王", colorHex: 0x732D5E),
        40: HeroMeta(id: 40, name: "剧毒术士", short: "剧毒", colorHex: 0x5C8228),
        41: HeroMeta(id: 41, name: "虚空假面", short: "虚空", colorHex: 0x563D85),
        42: HeroMeta(id: 42, name: "冥魂大帝", short: "骷髅", colorHex: 0x2E7D5E),
        43: HeroMeta(id: 43, name: "死亡先知", short: "DP", colorHex: 0x4D6B5E),
        44: HeroMeta(id: 44, name: "幻影刺客", short: "PA", colorHex: 0x355E7A),
        45: HeroMeta(id: 45, name: "帕格纳", short: "骨法", colorHex: 0x55802B),
        46: HeroMeta(id: 46, name: "圣堂刺客", short: "TA", colorHex: 0x7A3E7A),
        47: HeroMeta(id: 47, name: "冥界亚龙", short: "毒龙", colorHex: 0x2E7D4A),
        48: HeroMeta(id: 48, name: "露娜", short: "露娜", colorHex: 0x3B5C9E),
        49: HeroMeta(id: 49, name: "龙骑士", short: "龙骑", colorHex: 0x993326),
        50: HeroMeta(id: 50, name: "戴泽", short: "暗牧", colorHex: 0x7D3B6E),
        51: HeroMeta(id: 51, name: "发条技师", short: "发条", colorHex: 0xA65224),
        52: HeroMeta(id: 52, name: "拉席克", short: "老鹿", colorHex: 0x3A74A8),
        53: HeroMeta(id: 53, name: "先知", short: "先知", colorHex: 0x3D7A3B),
        54: HeroMeta(id: 54, name: "噬魂鬼", short: "小狗", colorHex: 0x7A3030),
        55: HeroMeta(id: 55, name: "黑暗贤者", short: "黑贤", colorHex: 0x543C80),
        56: HeroMeta(id: 56, name: "克林克兹", short: "骨弓", colorHex: 0xA84B1E),
        57: HeroMeta(id: 57, name: "全能骑士", short: "全能", colorHex: 0xA88228),
        58: HeroMeta(id: 58, name: "魅惑魔女", short: "小鹿", colorHex: 0x4E8A42),
        59: HeroMeta(id: 59, name: "哈斯卡", short: "神灵", colorHex: 0x9E3828),
        60: HeroMeta(id: 60, name: "暗夜魔王", short: "夜魔", colorHex: 0x2E3C75),
        61: HeroMeta(id: 61, name: "育母蜘蛛", short: "蜘蛛", colorHex: 0x52404A),
        62: HeroMeta(id: 62, name: "赏金猎人", short: "赏金", colorHex: 0x9E6A26),
        63: HeroMeta(id: 63, name: "编织者", short: "蚂蚁", colorHex: 0x2B6E8C),
        64: HeroMeta(id: 64, name: "杰奇洛", short: "双头", colorHex: 0x3A6E8C),
        65: HeroMeta(id: 65, name: "蝙蝠骑士", short: "蝙蝠", colorHex: 0xA64622),
        66: HeroMeta(id: 66, name: "陈", short: "陈", colorHex: 0x8C7438),
        67: HeroMeta(id: 67, name: "幽鬼", short: "幽鬼", colorHex: 0x523B78),
        68: HeroMeta(id: 68, name: "远古冰魄", short: "冰魂", colorHex: 0x2272A8),
        69: HeroMeta(id: 69, name: "末日使者", short: "末日", colorHex: 0x992822),
        70: HeroMeta(id: 70, name: "熊战士", short: "拍拍", colorHex: 0x7A4C32),
        71: HeroMeta(id: 71, name: "裂魂人", short: "白牛", colorHex: 0x2E6B85),
        72: HeroMeta(id: 72, name: "矮人直升机", short: "飞机", colorHex: 0x8F6A34),
        73: HeroMeta(id: 73, name: "炼金术士", short: "炼金", colorHex: 0x9E7828),
        74: HeroMeta(id: 74, name: "祈求者", short: "卡尔", colorHex: 0x6E4A8F),
        75: HeroMeta(id: 75, name: "沉默术士", short: "沉默", colorHex: 0x843866),
        76: HeroMeta(id: 76, name: "殁境神蚀者", short: "黑鸟", colorHex: 0x266E68),
        77: HeroMeta(id: 77, name: "狼人", short: "狼人", colorHex: 0x7A322E),
        78: HeroMeta(id: 78, name: "酒仙", short: "熊猫", colorHex: 0x8C6232),
        79: HeroMeta(id: 79, name: "暗影恶魔", short: "毒狗", colorHex: 0x7A2836),
        80: HeroMeta(id: 80, name: "德鲁伊", short: "熊德", colorHex: 0x785832),
        81: HeroMeta(id: 81, name: "混沌骑士", short: "混沌", colorHex: 0x8C2424),
        82: HeroMeta(id: 82, name: "米波", short: "米波", colorHex: 0x3E6E85),
        83: HeroMeta(id: 83, name: "树精卫士", short: "大树", colorHex: 0x3A7842),
        84: HeroMeta(id: 84, name: "食人魔魔法师", short: "蓝胖", colorHex: 0x356E9E),
        85: HeroMeta(id: 85, name: "不朽尸王", short: "尸王", colorHex: 0x4E7A48),
        86: HeroMeta(id: 86, name: "拉比克", short: "拉比", colorHex: 0x2F8254),
        87: HeroMeta(id: 87, name: "干扰者", short: "萨尔", colorHex: 0x2C72A6),
        88: HeroMeta(id: 88, name: "司夜刺客", short: "小强", colorHex: 0x6A4E85),
        89: HeroMeta(id: 89, name: "娜迦海妖", short: "小娜", colorHex: 0x2E7D8C),
        90: HeroMeta(id: 90, name: "光之守卫", short: "光法", colorHex: 0x9C8A3A),
        91: HeroMeta(id: 91, name: "艾欧", short: "小精", colorHex: 0x3B82C4),
        92: HeroMeta(id: 92, name: "维萨吉", short: "死灵龙", colorHex: 0x346E80),
        93: HeroMeta(id: 93, name: "斯拉克", short: "小鱼", colorHex: 0x2D6E7A),
        94: HeroMeta(id: 94, name: "美杜莎", short: "一姐", colorHex: 0x3C7D56),
        95: HeroMeta(id: 95, name: "巨魔战将", short: "巨魔", colorHex: 0x963A2E),
        96: HeroMeta(id: 96, name: "半人马战行者", short: "人马", colorHex: 0x914127),
        97: HeroMeta(id: 97, name: "马格纳斯", short: "猛犸", colorHex: 0x426B7A),
        98: HeroMeta(id: 98, name: "伐木机", short: "伐木", colorHex: 0x7A5E42),
        99: HeroMeta(id: 99, name: "钢背兽", short: "钢背", colorHex: 0x8C6834),
        100: HeroMeta(id: 100, name: "巨牙海民", short: "海民", colorHex: 0x3C729E),
        101: HeroMeta(id: 101, name: "天怒法师", short: "天怒", colorHex: 0x4A72A6),
        102: HeroMeta(id: 102, name: "亚巴顿", short: "LOA", colorHex: 0x2E6A7E),
        103: HeroMeta(id: 103, name: "上古巨神", short: "大牛", colorHex: 0x6E5C42),
        104: HeroMeta(id: 104, name: "军团指挥官", short: "军团", colorHex: 0x9E3228),
        105: HeroMeta(id: 105, name: "工程师", short: "炸弹", colorHex: 0x946C2E),
        106: HeroMeta(id: 106, name: "灰烬之灵", short: "火猫", colorHex: 0xC2461E),
        107: HeroMeta(id: 107, name: "大地之灵", short: "土猫", colorHex: 0x2F7D5A),
        108: HeroMeta(id: 108, name: "孽主", short: "大屁", colorHex: 0x3A7048),
        109: HeroMeta(id: 109, name: "恐怖利刃", short: "TB", colorHex: 0x2C5C85),
        110: HeroMeta(id: 110, name: "凤凰", short: "凤凰", colorHex: 0xC7581E),
        111: HeroMeta(id: 111, name: "神谕者", short: "神谕", colorHex: 0x3E6EA6),
        112: HeroMeta(id: 112, name: "寒冬飞龙", short: "冰龙", colorHex: 0x3A82B6),
        113: HeroMeta(id: 113, name: "天穹守望者", short: "电狗", colorHex: 0x325E9E),
        114: HeroMeta(id: 114, name: "齐天大圣", short: "大圣", colorHex: 0xB06A22),
        119: HeroMeta(id: 119, name: "邪影芳灵", short: "花仙", colorHex: 0x7A3E82),
        120: HeroMeta(id: 120, name: "石鳞剑士", short: "滚滚", colorHex: 0x8F3E34),
        121: HeroMeta(id: 121, name: "天涯墨客", short: "墨客", colorHex: 0x6E323A),
        123: HeroMeta(id: 123, name: "森海飞霞", short: "松鼠", colorHex: 0x4E8544),
        126: HeroMeta(id: 126, name: "虚无之灵", short: "紫猫", colorHex: 0x6B3E9E),
        128: HeroMeta(id: 128, name: "电炎绝手", short: "老奶", colorHex: 0xB55228),
        129: HeroMeta(id: 129, name: "玛尔斯", short: "马尔", colorHex: 0xA63A24),
        131: HeroMeta(id: 131, name: "百戏大王", short: "大王", colorHex: 0x8C3E6B),
        135: HeroMeta(id: 135, name: "破晓辰星", short: "大锤", colorHex: 0xB58028),
        136: HeroMeta(id: 136, name: "玛西", short: "玛西", colorHex: 0x5A6894),
        137: HeroMeta(id: 137, name: "獸", short: "獸", colorHex: 0x8C4E32),
        138: HeroMeta(id: 138, name: "琼英碧灵", short: "奶绿", colorHex: 0x2E826E),
        145: HeroMeta(id: 145, name: "凯", short: "凯", colorHex: 0x356E8C)
    ]

    private static let heroSlugMap: [Int: String] = [
        1: "antimage", 2: "axe", 3: "bane", 4: "bloodseeker", 5: "crystal_maiden",
        6: "drow_ranger", 7: "earthshaker", 8: "juggernaut", 9: "mirana", 10: "morphling",
        11: "nevermore", 12: "phantom_lancer", 13: "puck", 14: "pudge", 15: "razor",
        16: "sand_king", 17: "storm_spirit", 18: "sven", 19: "tiny", 20: "vengefulspirit",
        21: "windrunner", 22: "zuus", 23: "kunkka", 25: "lina", 26: "lion",
        27: "shadow_shaman", 28: "slardar", 29: "tidehunter", 30: "witch_doctor", 31: "lich",
        32: "riki", 33: "enigma", 34: "tinker", 35: "sniper", 36: "necrolyte",
        37: "warlock", 38: "beastmaster", 39: "queenofpain", 40: "venomancer", 41: "faceless_void",
        42: "skeleton_king", 43: "death_prophet", 44: "phantom_assassin", 45: "pugna", 46: "templar_assassin",
        47: "viper", 48: "luna", 49: "dragon_knight", 50: "dazzle", 51: "rattletrap",
        52: "leshrac", 53: "furion", 54: "life_stealer", 55: "dark_seer", 56: "clinkz",
        57: "omniknight", 58: "enchantress", 59: "huskar", 60: "night_stalker", 61: "broodmother",
        62: "bounty_hunter", 63: "weaver", 64: "jakiro", 65: "batrider", 66: "chen",
        67: "spectre", 68: "ancient_apparition", 69: "doom_bringer", 70: "ursa", 71: "spirit_breaker",
        72: "gyrocopter", 73: "alchemist", 74: "invoker", 75: "silencer", 76: "obsidian_destroyer",
        77: "lycan", 78: "brewmaster", 79: "shadow_demon", 80: "lone_druid", 81: "chaos_knight",
        82: "meepo", 83: "treant", 84: "ogre_magi", 85: "undying", 86: "rubick",
        87: "disruptor", 88: "nyx_assassin", 89: "naga_siren", 90: "keeper_of_the_light", 91: "wisp",
        92: "visage", 93: "slark", 94: "medusa", 95: "troll_warlord", 96: "centaur",
        97: "magnataur", 98: "shredder", 99: "bristleback", 100: "tusk", 101: "skywrath_mage",
        102: "abaddon", 103: "elder_titan", 104: "legion_commander", 105: "techies", 106: "ember_spirit",
        107: "earth_spirit", 108: "abyssal_underlord", 109: "terrorblade", 110: "phoenix", 111: "oracle",
        112: "winter_wyvern", 113: "arc_warden", 114: "monkey_king", 119: "dark_willow", 120: "pangolier",
        121: "grimstroke", 123: "hoodwink", 126: "void_spirit", 128: "snapfire", 129: "mars",
        131: "ringmaster", 135: "dawnbreaker", 136: "marci", 137: "primal_beast", 138: "muerta",
        145: "kez", 150: "bex", 155: "largo"
    ]

    static func heroIconUrl(_ heroId: Int) -> String {
        guard let slug = heroSlugMap[heroId] else { return "" }
        return "https://cdn.cloudflare.steamstatic.com/apps/dota2/images/dota_react/heroes/\(slug).png"
    }

    // MARK: - 英雄资料（v1.5.0）

    /// 内置表里有没有这个英雄。没有的（新版本刚加入的）中文名要走 Valve 的英雄列表，OpenDota 的键也拼不出来
    static func hasHero(_ heroId: Int) -> Bool {
        heroMap[heroId] != nil
    }

    /// OpenDota 的英雄内部名（npc_dota_hero_xxx）：/constants/hero_abilities 以它为键。内置表没有的英雄返回 nil
    static func heroKey(_ heroId: Int) -> String? {
        guard let slug = heroSlugMap[heroId] else { return nil }
        return "npc_dota_hero_\(slug)"
    }

    /// 英雄竖版原图（dota2.com.cn 的悬停图）：横版图标加载失败时兜底（和服务端 getHeroIconUrls 的 fallbackIconUrl 一致）
    static func heroFallbackIconUrl(_ heroId: Int) -> String {
        guard let slug = heroSlugMap[heroId] else { return "" }
        return "https://www.dota2.com.cn/images/heroes/\(slug)_hphover.png"
    }

    /// npc_dota_hero_axe（Steam 物品标签里的英雄内部名）→ 英雄编号；内置表没有的返回 nil
    static func heroId(forKey heroKey: String) -> Int? {
        let prefix = "npc_dota_hero_"
        guard heroKey.hasPrefix(prefix) else { return nil }
        return heroIdBySlug[String(heroKey.dropFirst(prefix.count))]
    }

    private static let heroIdBySlug: [String: Int] = {
        var map: [String: Int] = [:]
        for (id, slug) in heroSlugMap { map[slug] = id }
        return map
    }()

    // MARK: - 段位徽章（v1.5.0）：内置图片 RankMedal1…8 / RankMedal8b、RankMedal8c（冠绝百名 / 十名以内）/ RankStar1…5

    /// 段位徽章的阶数、星数和冠绝徽章的样式后缀。rankTier = 阶数 × 10 + 星数（74 = 超凡 IV → (tier: 7, star: 4, variant: "")）。
    /// 冠绝（80 以上）没有星（star 为 0）；variant 按 leaderboardRank 选 OpenDota 的高阶徽章：名次 ≤ 10 "c"、≤ 100 "b"、其余 ""；
    /// 名次本身显示在徽章下方。rankTier < 10（未定级）或没有时返回 nil。和网页端 / 小程序 / Android 的 medalHtml 同一套规则。
    ///
    /// 向量：nil → nil；0 → nil；9 → nil；10 → (1, 0, "")；15 → (1, 5, "")；64 → (6, 4, "")；74 → (7, 4, "")；76 → (7, 5, "")（星数夹到 5）；
    ///       80 → (8, 0, "")；80 + 名次 137 → (8, 0, "")；80 + 名次 42 → (8, 0, "b")；80 + 名次 3 → (8, 0, "c")；
    ///       74 + 名次 3 → (7, 4, "")（只有冠绝看名次）；85 → (8, 0, "")
    static func rankMedal(rankTier: Int?, leaderboardRank: Int? = nil) -> (tier: Int, star: Int, variant: String)? {
        guard let t = rankTier, t >= 10 else { return nil }
        let tier = min(8, t / 10)
        let star = tier == 8 ? 0 : min(5, t % 10)
        let variant: String
        if tier == 8, let rank = leaderboardRank, rank > 0 {
            variant = rank <= 10 ? "c" : rank <= 100 ? "b" : ""
        } else {
            variant = ""
        }
        return (tier, star, variant)
    }

    static func compareSemVer(_ remote: String, _ local: String) -> Int {
        let r = remote.replacingOccurrences(of: "v", with: "").split(separator: ".").map { Int($0) ?? 0 }
        let l = local.replacingOccurrences(of: "v", with: "").split(separator: ".").map { Int($0) ?? 0 }
        let n = max(r.count, l.count)
        for i in 0..<n {
            let rv = i < r.count ? r[i] : 0
            let lv = i < l.count ? l[i] : 0
            if rv != lv { return rv > lv ? 1 : -1 }
        }
        return 0
    }

    static func getHero(_ heroId: Int, fallback: String? = nil) -> HeroMeta {
        if let h = heroMap[heroId] { return h }
        let clean = (fallback ?? "英雄#\(heroId)").replacingOccurrences(of: "npc_dota_hero_", with: "")
        return HeroMeta(id: heroId, name: clean, short: String(clean.prefix(2)).uppercased(), colorHex: 0x4E5969)
    }

    /// 装备信息。内置表（ItemTable）优先；表里没有的装备（通常是新版本刚加入的）用运行时清单兜底
    /// （catalog：编号 -> (名称, 图标文件)，来自 OpenDota 的 /constants/items）；都没有时显示 "#编号"（无图标）。
    static func getItemMeta(_ itemId: Int, catalog: [Int: (String, String)]? = nil) -> ItemTable.Meta {
        if let known = ItemTable.items[itemId] { return known }
        if let live = catalog?[itemId] { return ItemTable.Meta(id: itemId, name: live.0, icon: live.1) }
        return ItemTable.Meta(id: itemId, name: "#\(itemId)", icon: "")
    }

    static func itemIconUrl(_ icon: String) -> String {
        ItemTable.iconUrl(icon)
    }

    /// 全部内置英雄与物品的图标地址（去重，英雄在前），供应用启动后低并发预缓存到本地磁盘
    static let allStaticIconUrls: [URL] = {
        var seen: Set<String> = []
        var urls: [URL] = []
        for id in heroSlugMap.keys.sorted() {
            let s = heroIconUrl(id)
            if !s.isEmpty, seen.insert(s).inserted, let u = URL(string: s) { urls.append(u) }
        }
        for id in ItemTable.items.keys.sorted() {
            if let meta = ItemTable.items[id] {
                let s = ItemTable.iconUrl(meta.icon)
                if !s.isEmpty, seen.insert(s).inserted, let u = URL(string: s) { urls.append(u) }
            }
        }
        return urls
    }()

    static func normalizeAccountId(_ raw: String) -> String? {
        let cleaned = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleaned.isEmpty, let num = UInt64(cleaned) else { return nil }
        if num > steam64Base {
            let id32 = num - steam64Base
            return (id32 > 0 && id32 < UInt64(UInt32.max)) ? String(id32) : nil
        }
        return (num > 0 && num < UInt64(UInt32.max)) ? String(num) : nil
    }

    /// 每颗星对应的分数跨度：先锋~万古 154 分/星，超凡入圣 200 分/星（4620~5620 共 1000 分）
    static func starSpan(major: Int) -> Int {
        major == 7 ? 200 : 154
    }

    /// 当前段位对应的固定参考分区间文字（如超凡 V → "5420~5620"，冠绝 → "5620+"）
    static func rankRangeText(_ rankTier: Int?) -> String {
        guard let t = rankTier, t >= 10 else { return "" }
        let major = t / 10
        let baseMmr: Int
        switch major {
        case 1: baseMmr = 0
        case 2: baseMmr = 770
        case 3: baseMmr = 1540
        case 4: baseMmr = 2310
        case 5: baseMmr = 3080
        case 6: baseMmr = 3850
        case 7: baseMmr = 4620
        case 8: return "5620+"
        default: return ""
        }
        let star = min(5, t % 10)
        let span = starSpan(major: major)
        let floor = baseMmr + max(0, star - 1) * span
        return "\(floor)~\(floor + span)"
    }

    static func decodeRankTier(_ rankTier: Int?, leaderboardRank: Int? = nil) -> RankInfo {
        guard let t = rankTier, t >= 10 else {
            return RankInfo(rankName: "未定级", rankShort: "未定级", tag: "gray", estimatedMmr: nil)
        }
        let major = t / 10
        let star = t % 10
        let romans = ["", "I", "II", "III", "IV", "V"]
        let r = (star >= 0 && star < romans.count) ? romans[star] : ""
        let span = starSpan(major: major)
        let offset = max(0, min(5, star) - 1) * span + span / 2
        switch major {
        case 1: return RankInfo(rankName: "先锋 \(r)".trimmingCharacters(in: .whitespaces), rankShort: "先锋\(r)", tag: "gray", estimatedMmr: 0 + offset)
        case 2: return RankInfo(rankName: "卫士 \(r)".trimmingCharacters(in: .whitespaces), rankShort: "卫士\(r)", tag: "green", estimatedMmr: 770 + offset)
        case 3: return RankInfo(rankName: "中军 \(r)".trimmingCharacters(in: .whitespaces), rankShort: "中军\(r)", tag: "blue", estimatedMmr: 1540 + offset)
        case 4: return RankInfo(rankName: "统帅 \(r)".trimmingCharacters(in: .whitespaces), rankShort: "统帅\(r)", tag: "blue", estimatedMmr: 2310 + offset)
        case 5: return RankInfo(rankName: "传奇 \(r)".trimmingCharacters(in: .whitespaces), rankShort: "传奇\(r)", tag: "purple", estimatedMmr: 3080 + offset)
        case 6: return RankInfo(rankName: "万古流芳 \(r)".trimmingCharacters(in: .whitespaces), rankShort: "万古\(r)", tag: "orange", estimatedMmr: 3850 + offset)
        case 7: return RankInfo(rankName: "超凡入圣 \(r)".trimmingCharacters(in: .whitespaces), rankShort: "超凡\(r)", tag: "blue", estimatedMmr: 4620 + offset)
        case 8:
            let suffix = leaderboardRank != nil ? " #\(leaderboardRank!)" : ""
            let short = leaderboardRank != nil ? "冠绝#\(leaderboardRank!)" : "冠绝"
            let est = leaderboardRank != nil ? max(6000, 10000 - min(3500, leaderboardRank! * 2)) : 5800
            return RankInfo(rankName: "冠绝一世\(suffix)", rankShort: short, tag: "red", estimatedMmr: est)
        default:
            return RankInfo(rankName: "未定级", rankShort: "未定级", tag: "gray", estimatedMmr: nil)
        }
    }

    // ---- 单局评分 ----

    /// 评分满分
    static let ratingMax = 9.9

    /// 各项 benchmark 的权重：经济 15 / 经验 15 / 击杀 15 / 助攻 10 / 补刀 10 / 输出 20 / 推塔 15。
    /// 按这个固定顺序累加而不是遍历字典：累加顺序会影响浮点数的最后几位，要和服务器逐位一致
    private static let ratingWeights: [(key: String, weight: Double)] = [
        ("gold_per_min", 15), ("xp_per_min", 15), ("kills_per_min", 15), ("assists_per_min", 10),
        ("last_hits_per_min", 10), ("hero_damage_per_min", 20), ("tower_damage", 15)
    ]

    /// 评分的档位，决定界面上的颜色：red / orange / normal / green / gold
    static func ratingTier(_ rating: Double) -> String {
        if rating >= 8.5 { return "gold" }
        if rating >= 7 { return "green" }
        if rating >= 5.5 { return "normal" }
        if rating >= 4 { return "orange" }
        return "red"
    }

    /// 一名玩家在一局里的表现分（对局战报里的"评分"，参考 MAX+），满分 9.9。
    ///
    /// 以 OpenDota 的 benchmarks 为主：benchmarks 的每一项是"同英雄玩家里该数据的百分位"（0~100，见 MatchPlayerDetail.benchmarks），
    /// 所以辅助不会因为经济低而吃亏；再看 KDA（体现阵亡多少）和胜负。步骤：
    /// - `kda = (击杀 + 助攻) / max(阵亡, 1)`，`kScore = kda / 8 * 100`（封顶 100）
    /// - benchSum / benchW：字典里有百分位的那些项的加权和 / 权重和（缺的项两边都不算）
    /// - 权重和 ≥ 40：`base = 0.75 * (benchSum / benchW) + 0.25 * kScore`
    /// - 否则有击杀 / 阵亡 / 助攻数据：`base = 0.7 * kScore + 0.3 * 参战率`（没有百分位数据的对局只看 KDA 和参战率）
    /// - 都没有：返回 nil，界面显示 "--"
    /// - 胜 +8 / 负 -8 后夹到 0 ~ 107.4，`评分 = 2.6 + 0.068 * 该值`，夹到 1 ~ 9.9 并四舍五入到一位小数
    ///
    /// 服务器（server/src/services/analytics.js 的 ratePerformance）和 Android 的 DotaMeta.ratePerformance 是同一份公式，
    /// 三端的结果要精确到小数点后一位完全一致：运算顺序、取整方式（四舍五入，不是银行家舍入）都不要改，公式改动时三端同步。
    static func ratePerformance(kills: Int, deaths: Int, assists: Int, benchmarks: [String: Int], killParticipation: Double, win: Bool) -> PerformanceRating? {
        let kda = Double(kills + assists) / Double(max(deaths, 1))
        let kScore = clamp((kda / 8.0) * 100.0, 0, 100)
        var benchSum = 0.0
        var benchW = 0.0
        for (key, weight) in ratingWeights {
            // OpenDota 常常只给出其中几项：缺的项不计入分子也不计入分母
            guard let pct = benchmarks[key] else { continue }
            benchSum += weight * clamp(Double(pct), 0, 100)
            benchW += weight
        }
        let base: Double
        if benchW >= 40 {
            base = 0.75 * (benchSum / benchW) + 0.25 * kScore
        } else if kills + deaths + assists > 0 {
            // 参战率先四舍五入到一位小数：服务器是整理对局时取整好再传进来的，这里传的是原始值
            let kp = killParticipation.isFinite ? killParticipation : 0
            base = 0.7 * kScore + 0.3 * clamp(round1(kp), 0, 100)
        } else {
            return nil
        }
        let adjusted = clamp(base + (win ? 8.0 : -8.0), 0, 107.4)
        let rating = round1(clamp(2.6 + 0.068 * adjusted, 1, ratingMax))
        return PerformanceRating(rating: rating, tier: ratingTier(rating))
    }

    static func formatDuration(_ seconds: Int) -> String {
        let s = max(0, seconds)
        return String(format: "%d:%02d", s / 60, s % 60)
    }

    static func formatRelativeTime(_ unixSec: Int64) -> String {
        guard unixSec > 0 else { return "-" }
        let diff = max(0, Int64(Date().timeIntervalSince1970) - unixSec)
        if diff < 3600 { return "\(max(1, diff / 60))分钟前" }
        if diff < 86400 { return "\(diff / 3600)小时前" }
        if diff < 86400 * 30 { return "\(diff / 86400)天前" }
        return "\(diff / (86400 * 30))月前"
    }

    /// 界面上显示的"xx前"：有开始时间就按当前时间现算，没有才退回解析数据时写好的文字。
    /// 数据来自缓存、或在页面上停留了很久时，写死的文字会过期。
    static func whenText(_ startTime: Int64, fallback: String) -> String {
        startTime > 0 ? formatRelativeTime(startTime) : fallback
    }

    /// 缓存时长文案（N 分钟前 / N 小时前…），用于"当前显示的是多久以前的数据"
    static func cacheAgeText(_ ageMs: Double) -> String {
        if ageMs <= 0 { return "刚刚" }
        return formatRelativeTime(Int64(Date().timeIntervalSince1970) - Int64(ageMs / 1000.0))
    }

    /// 全部英雄（按编号排序），对局列表按英雄筛选时用
    static let allHeroes: [HeroMeta] = heroMap.values.sorted { $0.id < $1.id }

    /// 对局是否刚结束不久（OpenDota 可能在几分钟后才补齐部分字段）
    static func isRecentMatch(startTime: Int64, duration: Int64, now: Int64 = Int64(Date().timeIntervalSince1970)) -> Bool {
        startTime + duration > now - 15 * 60
    }

    private static func clamp(_ v: Double, _ lo: Double, _ hi: Double) -> Double {
        max(lo, min(hi, v))
    }

    private static func round1(_ v: Double) -> Double {
        (v * 10.0).rounded() / 10.0
    }

    static func fmt1(_ v: Double) -> String {
        String(format: "%.1f", v)
    }

    static func fmtPct(_ v: Double) -> String {
        String(format: "%.1f%%", v)
    }

    static func calcPct(_ part: Int, _ total: Int) -> Double {
        total > 0 ? (Double(part) * 100.0 / Double(total)) : 0.0
    }

    static func computeRadar(_ totals: [String: Double], winRatePct: Double) -> RadarData {
        let avgGpm = totals["gold_per_min"] ?? 420.0
        let avgXpm = totals["xp_per_min"] ?? 500.0
        let avgK = totals["kills"] ?? 6.0
        let avgD = totals["deaths"] ?? 7.0
        let avgA = totals["assists"] ?? 12.0
        let avgHD = totals["hero_damage"] ?? 16000.0
        let avgTD = totals["tower_damage"] ?? 1600.0
        let avgDurMin = max(15.0, (totals["duration"] ?? 2100.0) / 60.0)

        let farm = clamp((avgGpm / 680.0) * 60.0 + (avgXpm / 760.0) * 40.0, 12, 99)
        let kdaVal = (avgK + avgA) / max(avgD, 1.0)
        let kda = clamp((kdaVal / 5.5) * 92.0, 12, 99)
        let push = clamp((avgTD / 4200.0) * 95.0, 10, 99)
        let survival = clamp(100.0 - avgD * 7.8, 12, 96)
        let damage = clamp(((avgHD / avgDurMin) / 760.0) * 95.0, 12, 99)
        let bonus = clamp((winRatePct - 50.0) * 0.7, -12, 14)
        let overall = clamp((farm + kda + push + survival + damage) / 5.0 + bonus, 12, 99)

        return RadarData(
            labels: ["综合", "发育", "KDA", "推进", "生存", "输出"],
            values: [round1(overall), round1(farm), round1(kda), round1(push), round1(survival), round1(damage)],
            metrics: RadarMetrics(
                avgGpm: Int(avgGpm.rounded()),
                avgXpm: Int(avgXpm.rounded()),
                avgKda: round1(kdaVal),
                avgDeaths: round1(avgD),
                avgHeroDmg: Int(avgHD.rounded()),
                avgTowerDmg: Int(avgTD.rounded())
            )
        )
    }

    static func evaluateRecent(_ matches: [MatchSummary]) -> RecentEvaluation {
        guard !matches.isEmpty else {
            return RecentEvaluation(rating: 0, kdaText: "0.0", wins: 0, losses: 0, comment: "暂无近期公开对局")
        }
        var wins = 0, tk = 0, td = 0, ta = 0, streak = 0
        let firstWin = matches[0].win
        for (i, m) in matches.enumerated() {
            if m.win { wins += 1 }
            tk += m.kills; td += m.deaths; ta += m.assists
            if i == streak && m.win == firstWin { streak += 1 }
        }
        let losses = matches.count - wins
        let wr = Double(wins) / Double(matches.count)
        let avgKda = Double(tk + ta) / Double(max(td, 1))
        let avgD = Double(td) / Double(matches.count)
        let raw = 1.6 + wr * 2.1 + min(avgKda, 5.5) * 0.28 - max(0, avgD - 7.5) * 0.14
        let rating = round1(clamp(raw, 1.0, 5.0))

        // 点评要和战绩对得上：先看连胜连败，再看胜率落在哪一档（不能 9 胜 11 负还写"稳步上分"）
        let comment: String
        if firstWin && streak >= 4 { comment = "\(streak) 连胜，手感火热" }
        else if !firstWin && streak >= 4 { comment = "遭遇 \(streak) 连败，建议歇一局再打" }
        else if avgD >= 9.5 && wr < 0.5 { comment = "阵亡偏多，注意团战站位与视野" }
        else if wr >= 0.6 { comment = avgKda >= 4.2 ? "胜率和输出都很亮眼，保持这个节奏" : "近期胜率亮眼，团队核心节奏点" }
        else if wr >= 0.55 { comment = "近期胜率不错，继续保持" }
        else if wr >= 0.45 { comment = "胜率接近五成，状态平稳" }
        else if wr > 0.35 { comment = "近期胜率偏低，可以先打几场匹配找找手感" }
        else { comment = "近期局势偏逆风，多与队友沟通联动" }

        return RecentEvaluation(rating: rating, kdaText: String(format: "%.1f", avgKda), wins: wins, losses: losses, comment: comment)
    }
}
