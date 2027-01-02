package com.d2pulse.app.domain

import com.d2pulse.app.model.MatchSummary
import com.d2pulse.app.model.RadarData
import com.d2pulse.app.model.RadarMetrics
import com.d2pulse.app.model.RecentEvaluation
import java.math.BigInteger
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class HeroMeta(val id: Int, val name: String, val short: String, val colorHex: Long)
data class RankInfo(val rankName: String, val rankShort: String, val tag: String, val estimatedMmr: Int?)
data class RankReference(val name: String, val mmr: String, val tag: String)

/** 装备：[icon] 是图标文件名（完整地址用 DotaMeta.itemIconUrl 拼），为空表示没有图标 */
data class ItemMeta(val id: Int, val name: String, val icon: String)

/** 一名玩家在一局里的评分：[rating] 保留一位小数（1.0 ~ 9.9），[tier] 是档位（red / orange / normal / green / gold），决定界面上的颜色 */
data class PerformanceRating(val rating: Double, val tier: String)

object DotaMeta {
    private val STEAM64_BASE = BigInteger("76561197960265728")
    private val MAX_UINT32 = BigInteger("4294967295")

    // 推荐的职业选手不再写死在这里：名单每天从 OpenDota 同步（见 ProSceneBuilder），断网时用 ProSceneSnapshot

    val RANK_TABLE = listOf(
        RankReference("先锋 Herald", "0 ~ 770", "gray"),
        RankReference("卫士 Guardian", "770 ~ 1540", "green"),
        RankReference("中军 Crusader", "1540 ~ 2310", "blue"),
        RankReference("统帅 Archon", "2310 ~ 3080", "blue"),
        RankReference("传奇 Legend", "3080 ~ 3850", "purple"),
        RankReference("万古流芳 Ancient", "3850 ~ 4620", "orange"),
        RankReference("超凡入圣 Divine", "4620 ~ 5620", "blue"),
        RankReference("冠绝一世 Immortal", "5620+", "red")
    )

    private val HERO_MAP: Map<Int, HeroMeta> = mapOf(
        1 to HeroMeta(1, "敌法师", "敌法", 0xFF4E3E94),
        2 to HeroMeta(2, "斧王", "斧王", 0xFFA12727),
        3 to HeroMeta(3, "祸乱之源", "痛苦", 0xFF4A336E),
        4 to HeroMeta(4, "血魔", "血魔", 0xFF8E1E24),
        5 to HeroMeta(5, "水晶室女", "冰女", 0xFF3B82B6),
        6 to HeroMeta(6, "卓尔游侠", "小黑", 0xFF2B5B84),
        7 to HeroMeta(7, "撼地者", "牛头", 0xFF8C5E2A),
        8 to HeroMeta(8, "主宰", "剑圣", 0xFFB55E22),
        9 to HeroMeta(9, "米拉娜", "白虎", 0xFF3E6E9E),
        10 to HeroMeta(10, "变体精灵", "水人", 0xFF1D7EA8),
        11 to HeroMeta(11, "影魔", "影魔", 0xFF7E1F1F),
        12 to HeroMeta(12, "幻影长矛手", "猴子", 0xFF2F7D8A),
        13 to HeroMeta(13, "帕克", "帕克", 0xFF3D78B8),
        14 to HeroMeta(14, "帕吉", "屠夫", 0xFF586E2A),
        15 to HeroMeta(15, "雷泽", "电棍", 0xFF2C649E),
        16 to HeroMeta(16, "沙王", "沙王", 0xFFA67C2E),
        17 to HeroMeta(17, "风暴之灵", "蓝猫", 0xFF2563EB),
        18 to HeroMeta(18, "斯温", "斯温", 0xFF3A6B9C),
        19 to HeroMeta(19, "小小", "小小", 0xFF5C6962),
        20 to HeroMeta(20, "复仇之魂", "VS", 0xFF4B4C8C),
        21 to HeroMeta(21, "风行者", "风行", 0xFF3E8A47),
        22 to HeroMeta(22, "宙斯", "宙斯", 0xFF2B6CB0),
        23 to HeroMeta(23, "昆卡", "船长", 0xFF2E6985),
        25 to HeroMeta(25, "莉娜", "火女", 0xFFC24124),
        26 to HeroMeta(26, "莱恩", "莱恩", 0xFF8C2836),
        27 to HeroMeta(27, "暗影萨满", "萨满", 0xFF8C5B1A),
        28 to HeroMeta(28, "斯拉达", "大鱼", 0xFF2F5C8F),
        29 to HeroMeta(29, "潮汐猎人", "潮汐", 0xFF2C7A68),
        30 to HeroMeta(30, "巫医", "巫医", 0xFF5B3F8A),
        31 to HeroMeta(31, "巫妖", "巫妖", 0xFF2B6E9E),
        32 to HeroMeta(32, "力丸", "隐刺", 0xFF4B528C),
        33 to HeroMeta(33, "谜团", "谜团", 0xFF3C3678),
        34 to HeroMeta(34, "修补匠", "TK", 0xFF6E5A3A),
        35 to HeroMeta(35, "狙击手", "火枪", 0xFF7A543E),
        36 to HeroMeta(36, "瘟疫法师", "死灵", 0xFF3C7A47),
        37 to HeroMeta(37, "术士", "术士", 0xFF8F3624),
        38 to HeroMeta(38, "兽王", "兽王", 0xFF855A32),
        39 to HeroMeta(39, "痛苦女王", "女王", 0xFF732D5E),
        40 to HeroMeta(40, "剧毒术士", "剧毒", 0xFF5C8228),
        41 to HeroMeta(41, "虚空假面", "虚空", 0xFF563D85),
        42 to HeroMeta(42, "冥魂大帝", "骷髅", 0xFF2E7D5E),
        43 to HeroMeta(43, "死亡先知", "DP", 0xFF4D6B5E),
        44 to HeroMeta(44, "幻影刺客", "PA", 0xFF355E7A),
        45 to HeroMeta(45, "帕格纳", "骨法", 0xFF55802B),
        46 to HeroMeta(46, "圣堂刺客", "TA", 0xFF7A3E7A),
        47 to HeroMeta(47, "冥界亚龙", "毒龙", 0xFF2E7D4A),
        48 to HeroMeta(48, "露娜", "露娜", 0xFF3B5C9E),
        49 to HeroMeta(49, "龙骑士", "龙骑", 0xFF993326),
        50 to HeroMeta(50, "戴泽", "暗牧", 0xFF7D3B6E),
        51 to HeroMeta(51, "发条技师", "发条", 0xFFA65224),
        52 to HeroMeta(52, "拉席克", "老鹿", 0xFF3A74A8),
        53 to HeroMeta(53, "先知", "先知", 0xFF3D7A3B),
        54 to HeroMeta(54, "噬魂鬼", "小狗", 0xFF7A3030),
        55 to HeroMeta(55, "黑暗贤者", "黑贤", 0xFF543C80),
        56 to HeroMeta(56, "克林克兹", "骨弓", 0xFFA84B1E),
        57 to HeroMeta(57, "全能骑士", "全能", 0xFFA88228),
        58 to HeroMeta(58, "魅惑魔女", "小鹿", 0xFF4E8A42),
        59 to HeroMeta(59, "哈斯卡", "神灵", 0xFF9E3828),
        60 to HeroMeta(60, "暗夜魔王", "夜魔", 0xFF2E3C75),
        61 to HeroMeta(61, "育母蜘蛛", "蜘蛛", 0xFF52404A),
        62 to HeroMeta(62, "赏金猎人", "赏金", 0xFF9E6A26),
        63 to HeroMeta(63, "编织者", "蚂蚁", 0xFF2B6E8C),
        64 to HeroMeta(64, "杰奇洛", "双头", 0xFF3A6E8C),
        65 to HeroMeta(65, "蝙蝠骑士", "蝙蝠", 0xFFA64622),
        66 to HeroMeta(66, "陈", "陈", 0xFF8C7438),
        67 to HeroMeta(67, "幽鬼", "幽鬼", 0xFF523B78),
        68 to HeroMeta(68, "远古冰魄", "冰魂", 0xFF2272A8),
        69 to HeroMeta(69, "末日使者", "末日", 0xFF992822),
        70 to HeroMeta(70, "熊战士", "拍拍", 0xFF7A4C32),
        71 to HeroMeta(71, "裂魂人", "白牛", 0xFF2E6B85),
        72 to HeroMeta(72, "矮人直升机", "飞机", 0xFF8F6A34),
        73 to HeroMeta(73, "炼金术士", "炼金", 0xFF9E7828),
        74 to HeroMeta(74, "祈求者", "卡尔", 0xFF6E4A8F),
        75 to HeroMeta(75, "沉默术士", "沉默", 0xFF843866),
        76 to HeroMeta(76, "殁境神蚀者", "黑鸟", 0xFF266E68),
        77 to HeroMeta(77, "狼人", "狼人", 0xFF7A322E),
        78 to HeroMeta(78, "酒仙", "熊猫", 0xFF8C6232),
        79 to HeroMeta(79, "暗影恶魔", "毒狗", 0xFF7A2836),
        80 to HeroMeta(80, "德鲁伊", "熊德", 0xFF785832),
        81 to HeroMeta(81, "混沌骑士", "混沌", 0xFF8C2424),
        82 to HeroMeta(82, "米波", "米波", 0xFF3E6E85),
        83 to HeroMeta(83, "树精卫士", "大树", 0xFF3A7842),
        84 to HeroMeta(84, "食人魔魔法师", "蓝胖", 0xFF356E9E),
        85 to HeroMeta(85, "不朽尸王", "尸王", 0xFF4E7A48),
        86 to HeroMeta(86, "拉比克", "拉比", 0xFF2F8254),
        87 to HeroMeta(87, "干扰者", "萨尔", 0xFF2C72A6),
        88 to HeroMeta(88, "司夜刺客", "小强", 0xFF6A4E85),
        89 to HeroMeta(89, "娜迦海妖", "小娜", 0xFF2E7D8C),
        90 to HeroMeta(90, "光之守卫", "光法", 0xFF9C8A3A),
        91 to HeroMeta(91, "艾欧", "小精", 0xFF3B82C4),
        92 to HeroMeta(92, "维萨吉", "死灵龙", 0xFF346E80),
        93 to HeroMeta(93, "斯拉克", "小鱼", 0xFF2D6E7A),
        94 to HeroMeta(94, "美杜莎", "一姐", 0xFF3C7D56),
        95 to HeroMeta(95, "巨魔战将", "巨魔", 0xFF963A2E),
        96 to HeroMeta(96, "半人马战行者", "人马", 0xFF914127),
        97 to HeroMeta(97, "马格纳斯", "猛犸", 0xFF426B7A),
        98 to HeroMeta(98, "伐木机", "伐木", 0xFF7A5E42),
        99 to HeroMeta(99, "钢背兽", "钢背", 0xFF8C6834),
        100 to HeroMeta(100, "巨牙海民", "海民", 0xFF3C729E),
        101 to HeroMeta(101, "天怒法师", "天怒", 0xFF4A72A6),
        102 to HeroMeta(102, "亚巴顿", "LOA", 0xFF2E6A7E),
        103 to HeroMeta(103, "上古巨神", "大牛", 0xFF6E5C42),
        104 to HeroMeta(104, "军团指挥官", "军团", 0xFF9E3228),
        105 to HeroMeta(105, "工程师", "炸弹", 0xFF946C2E),
        106 to HeroMeta(106, "灰烬之灵", "火猫", 0xFFC2461E),
        107 to HeroMeta(107, "大地之灵", "土猫", 0xFF2F7D5A),
        108 to HeroMeta(108, "孽主", "大屁", 0xFF3A7048),
        109 to HeroMeta(109, "恐怖利刃", "TB", 0xFF2C5C85),
        110 to HeroMeta(110, "凤凰", "凤凰", 0xFFC7581E),
        111 to HeroMeta(111, "神谕者", "神谕", 0xFF3E6EA6),
        112 to HeroMeta(112, "寒冬飞龙", "冰龙", 0xFF3A82B6),
        113 to HeroMeta(113, "天穹守望者", "电狗", 0xFF325E9E),
        114 to HeroMeta(114, "齐天大圣", "大圣", 0xFFB06A22),
        119 to HeroMeta(119, "邪影芳灵", "花仙", 0xFF7A3E82),
        120 to HeroMeta(120, "石鳞剑士", "滚滚", 0xFF8F3E34),
        121 to HeroMeta(121, "天涯墨客", "墨客", 0xFF6E323A),
        123 to HeroMeta(123, "森海飞霞", "松鼠", 0xFF4E8544),
        126 to HeroMeta(126, "虚无之灵", "紫猫", 0xFF6B3E9E),
        128 to HeroMeta(128, "电炎绝手", "老奶", 0xFFB55228),
        129 to HeroMeta(129, "玛尔斯", "马尔", 0xFFA63A24),
        131 to HeroMeta(131, "百戏大王", "大王", 0xFF8C3E6B),
        135 to HeroMeta(135, "破晓辰星", "大锤", 0xFFB58028),
        136 to HeroMeta(136, "玛西", "玛西", 0xFF5A6894),
        137 to HeroMeta(137, "獸", "獸", 0xFF8C4E32),
        138 to HeroMeta(138, "琼英碧灵", "奶绿", 0xFF2E826E),
        145 to HeroMeta(145, "凯", "凯", 0xFF356E8C)
    )

    /**
     * 装备信息。内置表（见 [ItemTable]）优先；表里没有的装备（通常是新版本刚加入的）用运行时清单兜底：
     * [catalog] 为 编号 -> (英文名, 图标文件)，来自 OpenDota 的 /constants/items。都没有时显示 "#编号"（无图标）。
     */
    fun getItemMeta(itemId: Int, catalog: Map<Int, Pair<String, String>>? = null): ItemMeta {
        ItemTable.items[itemId]?.let { return it }
        catalog?.get(itemId)?.let { (name, icon) -> return ItemMeta(itemId, name, icon) }
        return ItemMeta(itemId, "#$itemId", "")
    }

    fun itemIconUrl(icon: String): String = ItemTable.iconUrl(icon)

    private val HERO_SLUG_MAP: Map<Int, String> = mapOf(
        1 to "antimage", 2 to "axe", 3 to "bane", 4 to "bloodseeker", 5 to "crystal_maiden",
        6 to "drow_ranger", 7 to "earthshaker", 8 to "juggernaut", 9 to "mirana", 10 to "morphling",
        11 to "nevermore", 12 to "phantom_lancer", 13 to "puck", 14 to "pudge", 15 to "razor",
        16 to "sand_king", 17 to "storm_spirit", 18 to "sven", 19 to "tiny", 20 to "vengefulspirit",
        21 to "windrunner", 22 to "zuus", 23 to "kunkka", 25 to "lina", 26 to "lion",
        27 to "shadow_shaman", 28 to "slardar", 29 to "tidehunter", 30 to "witch_doctor", 31 to "lich",
        32 to "riki", 33 to "enigma", 34 to "tinker", 35 to "sniper", 36 to "necrolyte",
        37 to "warlock", 38 to "beastmaster", 39 to "queenofpain", 40 to "venomancer", 41 to "faceless_void",
        42 to "skeleton_king", 43 to "death_prophet", 44 to "phantom_assassin", 45 to "pugna", 46 to "templar_assassin",
        47 to "viper", 48 to "luna", 49 to "dragon_knight", 50 to "dazzle", 51 to "rattletrap",
        52 to "leshrac", 53 to "furion", 54 to "life_stealer", 55 to "dark_seer", 56 to "clinkz",
        57 to "omniknight", 58 to "enchantress", 59 to "huskar", 60 to "night_stalker", 61 to "broodmother",
        62 to "bounty_hunter", 63 to "weaver", 64 to "jakiro", 65 to "batrider", 66 to "chen",
        67 to "spectre", 68 to "ancient_apparition", 69 to "doom_bringer", 70 to "ursa", 71 to "spirit_breaker",
        72 to "gyrocopter", 73 to "alchemist", 74 to "invoker", 75 to "silencer", 76 to "obsidian_destroyer",
        77 to "lycan", 78 to "brewmaster", 79 to "shadow_demon", 80 to "lone_druid", 81 to "chaos_knight",
        82 to "meepo", 83 to "treant", 84 to "ogre_magi", 85 to "undying", 86 to "rubick",
        87 to "disruptor", 88 to "nyx_assassin", 89 to "naga_siren", 90 to "keeper_of_the_light", 91 to "wisp",
        92 to "visage", 93 to "slark", 94 to "medusa", 95 to "troll_warlord", 96 to "centaur",
        97 to "magnataur", 98 to "shredder", 99 to "bristleback", 100 to "tusk", 101 to "skywrath_mage",
        102 to "abaddon", 103 to "elder_titan", 104 to "legion_commander", 105 to "techies", 106 to "ember_spirit",
        107 to "earth_spirit", 108 to "abyssal_underlord", 109 to "terrorblade", 110 to "phoenix", 111 to "oracle",
        112 to "winter_wyvern", 113 to "arc_warden", 114 to "monkey_king", 119 to "dark_willow", 120 to "pangolier",
        121 to "grimstroke", 123 to "hoodwink", 126 to "void_spirit", 128 to "snapfire", 129 to "mars",
        131 to "ringmaster", 135 to "dawnbreaker", 136 to "marci", 137 to "primal_beast", 138 to "muerta",
        145 to "kez", 150 to "bex", 155 to "largo"
    )

    fun heroIconUrl(heroId: Int): String {
        val slug = HERO_SLUG_MAP[heroId] ?: return ""
        return "https://cdn.cloudflare.steamstatic.com/apps/dota2/images/dota_react/heroes/$slug.png"
    }

    /** 全部内置英雄与物品的图标地址（去重，英雄在前），供应用启动后低并发预缓存到本地磁盘 */
    fun allStaticIconUrls(): List<String> {
        val out = LinkedHashSet<String>()
        for (id in HERO_SLUG_MAP.keys.sorted()) {
            val u = heroIconUrl(id)
            if (u.isNotEmpty()) out.add(u)
        }
        for (id in ItemTable.items.keys.sorted()) {
            val meta = ItemTable.items[id] ?: continue
            val u = ItemTable.iconUrl(meta.icon)
            if (u.isNotEmpty()) out.add(u)
        }
        return out.toList()
    }

    fun compareSemVer(remote: String, local: String): Int {
        val r = remote.removePrefix("v").split(".").map { it.toIntOrNull() ?: 0 }
        val l = local.removePrefix("v").split(".").map { it.toIntOrNull() ?: 0 }
        val n = max(r.size, l.size)
        for (i in 0 until n) {
            val rv = r.getOrElse(i) { 0 }
            val lv = l.getOrElse(i) { 0 }
            if (rv != lv) return rv.compareTo(lv)
        }
        return 0
    }

    fun getHero(heroId: Int, fallbackName: String? = null): HeroMeta {
        HERO_MAP[heroId]?.let { return it }
        val clean = (fallbackName ?: "英雄#$heroId").removePrefix("npc_dota_hero_")
        return HeroMeta(heroId, clean, clean.take(2).uppercase(), 0xFF4E5969)
    }

    /** 内置英雄表里有这个英雄时返回它；新版本刚加入、表里还没有的英雄返回 null（名字用 Valve 的英雄列表兜底） */
    fun knownHero(heroId: Int): HeroMeta? = HERO_MAP[heroId]

    /** 英雄的内部名（npc_dota_hero_ 后面那一段）：OpenDota 的 hero_abilities 按它分组 */
    fun heroSlug(heroId: Int): String? = HERO_SLUG_MAP[heroId]

    /** 英雄在 OpenDota 常量里的键，例如 npc_dota_hero_ember_spirit */
    fun heroKey(heroId: Int): String? = HERO_SLUG_MAP[heroId]?.let { "npc_dota_hero_$it" }

    /** [heroKey] 的反查：npc_dota_hero_axe → 2。Steam 的饰品标签里给的就是这种键；表里没有的英雄返回 null */
    fun heroIdForKey(key: String): Int? = HERO_SLUG_MAP.entries.firstOrNull { "npc_dota_hero_${it.value}" == key }?.key

    // ---- 段位徽章 ----
    // 段位图片内置在 drawable-nodpi（rank_1..8，冠绝百名 / 十名以内用 rank_8b / rank_8c）+ 星图 rank_star_1..5，不依赖网络。
    // rankTier = 阶数 × 10 + 星数（74 = 超凡 IV）；< 10 是未定级，不显示徽章；冠绝（80+）没有星，显示名次。

    val BRACKET_NAMES = listOf("先锋", "卫士", "中军", "统帅", "传奇", "万古", "超凡", "冠绝")
    private val ROMAN_NUM = listOf("", "I", "II", "III", "IV", "V")

    /** 徽章的阶数（1 先锋 … 8 冠绝，超过 8 也按 8 算）；未定级（< 10 或没有）时为 null */
    fun rankMedalTier(rankTier: Int?): Int? {
        val t = rankTier ?: return null
        if (t < 10) return null
        return min(8, t / 10)
    }

    /** 徽章上沿的星数（0~5）；冠绝没有星（显示名次），未定级为 0 */
    fun rankMedalStars(rankTier: Int?): Int {
        val tier = rankMedalTier(rankTier) ?: return 0
        return if (tier == 8) 0 else min(5, (rankTier ?: 0) % 10)
    }

    /** 冠绝高阶徽章后缀：名次 1~10 返回 "c"，11~100 返回 "b"，其余 / 非冠绝返回 "" */
    fun rankMedalVariant(rankTier: Int?, leaderboardRank: Int? = null): String {
        val tier = rankMedalTier(rankTier) ?: return ""
        val rank = leaderboardRank?.takeIf { it > 0 } ?: return ""
        return if (tier == 8) (if (rank <= 10) "c" else if (rank <= 100) "b" else "") else ""
    }

    /** 徽章的文字说明（无障碍描述、悬停提示）："超凡 IV" / "冠绝 #12" */
    fun rankMedalLabel(rankTier: Int?, leaderboardRank: Int? = null): String {
        val tier = rankMedalTier(rankTier) ?: return ""
        val name = BRACKET_NAMES[tier - 1]
        if (tier == 8) return if (leaderboardRank != null && leaderboardRank > 0) "$name #$leaderboardRank" else name
        return "$name ${ROMAN_NUM.getOrElse(rankMedalStars(rankTier)) { "" }}".trim()
    }

    fun normalizeAccountId(raw: String): String? {
        val cleaned = raw.trim()
        if (cleaned.isEmpty() || !cleaned.all { it.isDigit() }) return null
        return try {
            val big = BigInteger(cleaned)
            if (big > STEAM64_BASE) {
                val id32 = big.subtract(STEAM64_BASE)
                if (id32 > BigInteger.ZERO && id32 < MAX_UINT32) id32.toString() else null
            } else if (big > BigInteger.ZERO && big < MAX_UINT32) {
                big.toString()
            } else null
        } catch (_: Exception) {
            null
        }
    }

    /** 每颗星对应的分数跨度：先锋~万古 154 分/星，超凡入圣 200 分/星（4620~5620 共 1000 分） */
    fun starSpan(major: Int): Int = if (major == 7) 200 else 154

    /** 当前段位对应的固定参考分区间文字（如超凡 V → "5420~5620"，冠绝 → "5620+"） */
    fun rankRangeText(rankTier: Int?): String {
        val t = rankTier ?: return ""
        if (t < 10) return ""
        val major = t / 10
        val baseMmr = when (major) {
            1 -> 0
            2 -> 770
            3 -> 1540
            4 -> 2310
            5 -> 3080
            6 -> 3850
            7 -> 4620
            8 -> return "5620+"
            else -> return ""
        }
        val star = min(5, t % 10)
        val span = starSpan(major)
        val floor = baseMmr + max(0, star - 1) * span
        return "$floor~${floor + span}"
    }

    fun decodeRankTier(rankTier: Int?, leaderboardRank: Int? = null): RankInfo {
        val t = rankTier ?: return RankInfo("未定级", "未定级", "gray", null)
        if (t < 10) return RankInfo("未定级", "未定级", "gray", null)
        val major = t / 10
        val star = t % 10
        val roman = listOf("", "I", "II", "III", "IV", "V").getOrElse(star) { "" }
        val span = starSpan(major)
        val offset = max(0, min(5, star) - 1) * span + span / 2
        return when (major) {
            1 -> RankInfo("先锋 $roman".trim(), "先锋$roman", "gray", 0 + offset)
            2 -> RankInfo("卫士 $roman".trim(), "卫士$roman", "green", 770 + offset)
            3 -> RankInfo("中军 $roman".trim(), "中军$roman", "blue", 1540 + offset)
            4 -> RankInfo("统帅 $roman".trim(), "统帅$roman", "blue", 2310 + offset)
            5 -> RankInfo("传奇 $roman".trim(), "传奇$roman", "purple", 3080 + offset)
            6 -> RankInfo("万古流芳 $roman".trim(), "万古$roman", "orange", 3850 + offset)
            7 -> RankInfo("超凡入圣 $roman".trim(), "超凡$roman", "blue", 4620 + offset)
            8 -> {
                val suffix = if (leaderboardRank != null) " #$leaderboardRank" else ""
                val short = if (leaderboardRank != null) "冠绝#$leaderboardRank" else "冠绝"
                val est = if (leaderboardRank != null) max(6000, 10000 - min(3500, leaderboardRank * 2)) else 5800
                RankInfo("冠绝一世$suffix", short, "red", est)
            }
            else -> RankInfo("未定级", "未定级", "gray", null)
        }
    }

    fun formatDuration(seconds: Int): String {
        val s = max(0, seconds)
        val m = s / 60
        val r = s % 60
        return "$m:${r.toString().padStart(2, '0')}"
    }

    fun formatRelativeTime(unixSec: Long, nowSec: Long = System.currentTimeMillis() / 1000L): String {
        if (unixSec <= 0L) return "-"
        val diff = max(0L, nowSec - unixSec)
        return when {
            diff < 3600L -> "${max(1L, diff / 60L)}分钟前"
            diff < 86400L -> "${diff / 3600L}小时前"
            diff < 86400L * 30L -> "${diff / 86400L}天前"
            else -> "${diff / (86400L * 30L)}月前"
        }
    }

    /**
     * 界面上显示的"xx前"：有开始时间就按当前时间现算，没有才退回解析数据时写好的文字。
     * 数据来自缓存、或在页面上停留了很久时，写死的文字会过期。
     */
    fun whenText(startTimeSec: Long, fallback: String): String =
        if (startTimeSec > 0L) formatRelativeTime(startTimeSec) else fallback

    /** 缓存时长文案（N 分钟前 / N 小时前…），用于"当前显示的是多久以前的数据" */
    fun cacheAgeText(ageMs: Long): String = if (ageMs <= 0L) "刚刚" else formatRelativeTime(System.currentTimeMillis() / 1000L - ageMs / 1000L)

    /** 全部英雄（按编号排序），对局列表按英雄筛选时用 */
    val ALL_HEROES: List<HeroMeta> = HERO_MAP.values.sortedBy { it.id }

    /** 对局是否刚结束不久（OpenDota 可能在几分钟后才补齐部分字段） */
    fun isRecentMatch(startTimeSec: Long, durationSec: Long, nowSec: Long = System.currentTimeMillis() / 1000L): Boolean =
        startTimeSec + durationSec > nowSec - 15 * 60L

    private fun clamp(v: Double, lo: Double, hi: Double): Double = max(lo, min(hi, v))
    private fun round1(v: Double): Double = (v * 10.0).roundToInt() / 10.0

    fun fmt1(v: Double): String = String.format(java.util.Locale.US, "%.1f", v)
    fun fmtPct(v: Double): String = String.format(java.util.Locale.US, "%.1f%%", v)
    fun calcPct(part: Int, total: Int): Double = if (total > 0) (part * 100.0 / total) else 0.0

    fun computeRadar(totalsMap: Map<String, Double>, winRatePct: Double): RadarData {
        val avgGpm = totalsMap["gold_per_min"] ?: 420.0
        val avgXpm = totalsMap["xp_per_min"] ?: 500.0
        val avgKills = totalsMap["kills"] ?: 6.0
        val avgDeaths = totalsMap["deaths"] ?: 7.0
        val avgAssists = totalsMap["assists"] ?: 12.0
        val avgHeroDmg = totalsMap["hero_damage"] ?: 16000.0
        val avgTowerDmg = totalsMap["tower_damage"] ?: 1600.0
        val avgDurMin = max(15.0, (totalsMap["duration"] ?: 2100.0) / 60.0)

        val farm = clamp((avgGpm / 680.0) * 60.0 + (avgXpm / 760.0) * 40.0, 12.0, 99.0)
        val kdaVal = (avgKills + avgAssists) / max(avgDeaths, 1.0)
        val kda = clamp((kdaVal / 5.5) * 92.0, 12.0, 99.0)
        val push = clamp((avgTowerDmg / 4200.0) * 95.0, 10.0, 99.0)
        val survival = clamp(100.0 - avgDeaths * 7.8, 12.0, 96.0)
        val damage = clamp(((avgHeroDmg / avgDurMin) / 760.0) * 95.0, 12.0, 99.0)
        val wrBonus = clamp((winRatePct - 50.0) * 0.7, -12.0, 14.0)
        val overall = clamp((farm + kda + push + survival + damage) / 5.0 + wrBonus, 12.0, 99.0)

        return RadarData(
            labels = listOf("综合", "发育", "KDA", "推进", "生存", "输出"),
            values = listOf(round1(overall), round1(farm), round1(kda), round1(push), round1(survival), round1(damage)),
            metrics = RadarMetrics(
                avgGpm = avgGpm.roundToInt(),
                avgXpm = avgXpm.roundToInt(),
                avgKda = round1(kdaVal),
                avgDeaths = round1(avgDeaths),
                avgHeroDmg = avgHeroDmg.roundToInt(),
                avgTowerDmg = avgTowerDmg.roundToInt()
            )
        )
    }

    /** 当前连胜 / 连败：从最近一场往回数，连续 2 场起才算；返回 (场数, 是否连胜) */
    fun currentStreak(matches: List<MatchSummary>): Pair<Int, Boolean>? {
        if (matches.isEmpty()) return null
        val win = matches.first().win
        var n = 1
        while (n < matches.size && matches[n].win == win) n++
        return if (n >= 2) n to win else null
    }

    /** 对局列表（新→旧）里的连胜 / 连败标记：一段连续同结果的最新那一场标上 "N 连胜 / N 连败"（2 场起） */
    fun matchStreaks(matches: List<MatchSummary>): Map<String, Pair<String, Boolean>> {
        val out = mutableMapOf<String, Pair<String, Boolean>>()
        var i = 0
        while (i < matches.size) {
            val win = matches[i].win
            var n = 1
            while (i + n < matches.size && matches[i + n].win == win) n++
            if (n >= 2) out[matches[i].matchId] = ("$n ${if (win) "连胜" else "连败"}") to win
            i += n
        }
        return out
    }

    fun evaluateRecent(matches: List<MatchSummary>): RecentEvaluation {
        if (matches.isEmpty()) {
            return RecentEvaluation(0.0, "0.0", 0, 0, "暂无近期公开对局")
        }
        var wins = 0
        var totalK = 0
        var totalD = 0
        var totalA = 0
        var streak = 0
        val firstWin = matches.first().win
        matches.forEachIndexed { idx, m ->
            if (m.win) wins++
            totalK += m.kills
            totalD += m.deaths
            totalA += m.assists
            if (idx == streak && m.win == firstWin) streak++
        }
        val losses = matches.size - wins
        val wr = wins.toDouble() / matches.size
        val avgKda = (totalK + totalA).toDouble() / max(totalD, 1)
        val avgDeaths = totalD.toDouble() / matches.size

        val raw = 1.6 + wr * 2.1 + min(avgKda, 5.5) * 0.28 - max(0.0, avgDeaths - 7.5) * 0.14
        val rating = round1(clamp(raw, 1.0, 5.0))
        // 点评要和战绩对得上：先看连胜连败，再看胜率落在哪一档（不能 9 胜 11 负还写"稳步上分"）
        val comment = when {
            firstWin && streak >= 4 -> "${streak} 连胜，手感火热"
            !firstWin && streak >= 4 -> "遭遇 ${streak} 连败，建议歇一局再打"
            avgDeaths >= 9.5 && wr < 0.5 -> "阵亡偏多，注意团战站位与视野"
            wr >= 0.6 -> if (avgKda >= 4.2) "胜率和输出都很亮眼，保持这个节奏" else "近期胜率亮眼，团队核心节奏点"
            wr >= 0.55 -> "近期胜率不错，继续保持"
            wr >= 0.45 -> "胜率接近五成，状态平稳"
            wr > 0.35 -> "近期胜率偏低，可以先打几场匹配找找手感"
            else -> "近期局势偏逆风，多与队友沟通联动"
        }
        return RecentEvaluation(rating, String.format("%.1f", avgKda), wins, losses, comment)
    }

    // ---- 单局评分 ----
    // 对局战报里每名玩家这一局的表现分，满分 9.9（参考 MAX+ 的"评分"）。
    // 以 OpenDota 的 benchmarks 为主：每一项是"同英雄玩家里该数据的百分位"，所以辅助不会因为经济低而吃亏；
    // 再看 KDA（体现阵亡多少）和胜负。没有 benchmarks 的对局退回 KDA + 参战率。
    //
    // 算法：
    //   kda    = (kills + assists) / max(deaths, 1)
    //   kScore = clamp(kda / 8 * 100, 0, 100)
    //   benchSum / benchW = 各项百分位（clamp 到 0~100）按权重求和 / 出现的项的权重和
    //   权重：经济 15、经验 15、每分钟击杀 15、每分钟助攻 10、每分钟补刀 10、每分钟英雄伤害 20、建筑伤害 15
    //   benchW >= 40（百分位够多；只有两项时最多 35，不算数）时 base = 0.75 * benchSum / benchW + 0.25 * kScore；
    //   否则有击杀 / 死亡 / 助攻任一数据时 base = 0.7 * kScore + 0.3 * clamp(参战率, 0, 100)；都没有返回 null
    //   adjusted = clamp(base + (赢 ? 8 : -8), 0, 107.4)
    //   rating = round1(clamp(2.6 + 0.068 * adjusted, 1, 9.9))
    //
    // 服务端（server/src/services/analytics.js 的 ratePerformance）和 iOS 各有一份同样的实现，公式改动时三处同步。
    // 运算顺序和服务端保持一致，小数才能逐位相同（[round1] 和 JS 的 Math.round 一样是四舍五入，不是银行家舍入）；
    // 对照向量见 RatingVectors。

    /** 评分满分 */
    const val RATING_MAX = 9.9

    /**
     * 各项百分位在评分里的权重（键和 OpenDota benchmarks 一致）。
     * 注意推塔这一项 OpenDota 叫 tower_damage（没有 _per_min 后缀），写成 tower_damage_per_min 会永远取不到。
     */
    private val RATING_WEIGHTS: Map<String, Int> = mapOf(
        "gold_per_min" to 15,
        "xp_per_min" to 15,
        "kills_per_min" to 15,
        "assists_per_min" to 10,
        "last_hits_per_min" to 10,
        "hero_damage_per_min" to 20,
        "tower_damage" to 15
    )

    /** 评分的档位，决定界面上的颜色：red / orange / normal / green / gold */
    fun ratingTier(rating: Double): String = when {
        rating >= 8.5 -> "gold"
        rating >= 7.0 -> "green"
        rating >= 5.5 -> "normal"
        rating >= 4.0 -> "orange"
        else -> "red"
    }

    /**
     * 一名玩家在一局里的评分（算见本段开头的注释）。
     * [benchmarks] 是同英雄玩家里的数据百分位（0~100，键见 [RATING_WEIGHTS]），[killParticipation] 是参战率（百分数），
     * [win] 是这名玩家所在的队伍这一局是否赢了。数据不足以评分时（没有对局数据）返回 null。
     */
    fun ratePerformance(
        kills: Int,
        deaths: Int,
        assists: Int,
        benchmarks: Map<String, Int>,
        killParticipation: Double,
        win: Boolean
    ): PerformanceRating? {
        val kda = (kills + assists).toDouble() / max(deaths, 1)
        val kScore = clamp((kda / 8.0) * 100.0, 0.0, 100.0)
        var benchSum = 0.0
        var benchW = 0.0
        for ((key, weight) in RATING_WEIGHTS) {
            val pct = benchmarks[key] ?: continue
            benchSum += weight * clamp(pct.toDouble(), 0.0, 100.0)
            benchW += weight.toDouble()
        }
        val base = if (benchW >= 40.0) {
            0.75 * (benchSum / benchW) + 0.25 * kScore
        } else if (kills + deaths + assists > 0) {
            // 服务端解析战报时参战率已经保留了一位小数（本机解析的还没有），这里同样处理，两端的输入才一致
            0.7 * kScore + 0.3 * clamp(round1(killParticipation), 0.0, 100.0)
        } else {
            return null
        }
        val adjusted = clamp(base + (if (win) 8.0 else -8.0), 0.0, 107.4)
        val rating = round1(clamp(2.6 + 0.068 * adjusted, 1.0, RATING_MAX))
        return PerformanceRating(rating, ratingTier(rating))
    }
}
