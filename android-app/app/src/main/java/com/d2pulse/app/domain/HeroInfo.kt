package com.d2pulse.app.domain

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.time.Instant
import java.time.ZoneOffset
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/*
 * 英雄资料 / 英雄榜：把 Valve 官方数据（简体中文的技能 / 天赋 / 背景）、OpenDota 常量（技能顺序、图标、克制、出装）
 * 和补丁改动说明拼成页面直接能画的结构。纯函数、不发请求；规则和服务端 heroInfo.js / heroBoard.js 一致（见 docs/hero-item-data.md）。
 * 输入是接口的原始 JSON（JsonObject / JsonArray），网络部分在 network/HeroInfoClient.kt。
 */

/** 技能的一条数值：[values] 按等级排列，已经是格式化好的文字（百分数自带 %） */
data class SpecialValue(val key: String, val header: String, val values: List<String>, val pct: Boolean)

/**
 * 一个技能。[type]：basic 基础 / ultimate 终极 / innate 先天 / sub 次级。
 * [descTemplate] 是去掉标签的描述模板，配合 [special] 按等级替换 %key%（见 [TextUtil.resolveDescLevel]）；
 * [values] 是表格里要列出的几行（已去掉冷却 / 魔耗这类重复项）。
 */
data class HeroAbility(
    val key: String,
    val name: String,
    val img: String,
    val type: String,
    val innate: Boolean,
    val maxLevel: Int,
    val descTemplate: String,
    val descMax: String,
    val lore: String,
    val notes: List<String>,
    val scepter: String,
    val shard: String,
    val hasScepter: Boolean,
    val hasShard: Boolean,
    val values: List<SpecialValue>,
    val special: List<SpecialValue>,
    val cooldowns: List<String>,
    val mana: List<String>,
    val behavior: String,
    val damageType: String,
    val bkbPierce: Boolean,
    /** yes 可驱散 / no 不可驱散 / strong 仅强驱散 / "" 未知 */
    val dispel: String
)

data class HeroTalent(val key: String, val name: String, val level: Int, val side: String)
data class HeroRole(val key: Int, val label: String, val level: Int)
data class HeroFacet(val name: String, val desc: String)

/** 一级数值（[statsAtLevel] 的输入）。伤害已经包含一级时的主属性 */
data class HeroBase(
    val str: Double = 0.0,
    val agi: Double = 0.0,
    val int: Double = 0.0,
    val strGain: Double = 0.0,
    val agiGain: Double = 0.0,
    val intGain: Double = 0.0,
    val health: Double = 0.0,
    val healthRegen: Double = 0.0,
    val mana: Double = 0.0,
    val manaRegen: Double = 0.0,
    val damageMin: Double = 0.0,
    val damageMax: Double = 0.0,
    val armor: Double = 0.0,
    val magicResist: Double = 0.0,
    val attackRate: Double = 0.0,
    val attackRange: Int = 0,
    val projectileSpeed: Int = 0,
    val moveSpeed: Int = 0,
    val turnRate: Double = 0.0,
    val dayVision: Int = 0,
    val nightVision: Int = 0,
    val primaryAttr: String = "str"
)

/** 某个等级的属性（[HeroInfoBuilder.statsAtLevel] 的输出） */
data class LevelStats(
    val level: Int,
    val str: Double,
    val agi: Double,
    val int: Double,
    val health: Int,
    val healthRegen: Double,
    val mana: Int,
    val manaRegen: Double,
    val damageMin: Int,
    val damageMax: Int,
    val armor: Double,
    val magicResist: Double,
    val attackPerSec: Double,
    val moveSpeed: Int
)

data class BracketStat(val bracket: Int, val picks: Int, val wins: Int, val winRate: Double)

data class HeroStats(
    val picks: Int,
    val wins: Int,
    val winRate: Double,
    val pickRate: Double,
    /** 胜率变化（百分点）/ 选择率变化（%），只在"全部段位"有；没有样本时为 null */
    val winTrend: Double?,
    val pickTrend: Double?,
    val brackets: List<BracketStat>
)

data class HeroInfo(
    val heroId: Int,
    val name: String,
    val short: String,
    val colorHex: Long,
    val heroIconUrl: String,
    val nameEn: String,
    val bio: String,
    val hype: String,
    val npe: String,
    val complexity: Int,
    val attackType: String,
    val primaryAttr: String,
    val primaryAttrLabel: String,
    val roles: List<HeroRole>,
    val base: HeroBase,
    val abilities: List<HeroAbility>,
    val talents: List<HeroTalent>,
    val facets: List<HeroFacet>,
    val stats: HeroStats,
    /** false = Valve 的中文资料没拿到，技能 / 天赋 / 描述是 OpenDota 的英文兜底 */
    val fromValve: Boolean
)

data class CounterRow(
    val heroId: Int,
    val name: String,
    val short: String,
    val colorHex: Long,
    val heroIconUrl: String,
    val games: Int,
    val winRate: Double,
    val advantage: Double
)

data class HeroCounters(val good: List<CounterRow>, val bad: List<CounterRow>)

data class BuildItem(val id: Int, val name: String, val iconUrl: String, val count: Int, val share: Int)
data class BuildStage(val key: String, val label: String, val items: List<BuildItem>)
/** 一个时长区间的胜率：[from] 是区间起点（秒） */
data class DurationBin(val from: Int, val games: Int, val winRate: Double)
data class HeroBuilds(val stages: List<BuildStage>, val durations: List<DurationBin>)

data class ChangeNote(val key: String, val name: String, val lines: List<String>)
data class PatchChanges(val version: String, val date: String, val notes: List<ChangeNote>)

/** 英雄榜的一行。[tier]：T0~T3，场次不足不分级（""） */
data class HeroBoardRow(
    val heroId: Int,
    val name: String = "",
    val nameEn: String = "",
    val colorHex: Long = 0xFF4E5969,
    val heroIconUrl: String = "",
    val position: Int = 1,
    val positionLabel: String = "",
    val roleLabel: String = "核心",
    val roles: List<String> = emptyList(),
    val picks: Int = 0,
    val wins: Int = 0,
    val winRate: Double = 0.0,
    val pickRate: Double = 0.0,
    val winTrend: Double? = null,
    val pickTrend: Double? = null,
    val minPicks: Int = 200,
    val tier: String = ""
)

data class HeroBoard(
    val bracket: String,
    val bracketLabel: String,
    val position: Int,
    val sort: String,
    val list: List<HeroBoardRow>,
    /** false = 位置还在后台统计，先用定位猜的（辅助 → 纯辅助，其余 → 优势路） */
    val positionsReady: Boolean
)

/** 物品的胜率样本：所有英雄在各个时间点做出这件装备的对局 */
data class ItemRate(val games: Int, val wins: Int, val winRate: Double)

object HeroInfoBuilder {
    const val ABILITY_ICON_BASE = "https://cdn.cloudflare.steamstatic.com/apps/dota2/images/dota_react/abilities/"
    private const val CDN = "https://cdn.cloudflare.steamstatic.com"
    private const val DEFAULT_BG = 0xFF4E5969L

    /** 技能图标右下角的按键：前三个 Q W E，第四个 R（大招），先天 / 次级技能不写 */
    private val KEY_OF = listOf("Q", "W", "E", "R", "D", "F", "G")

    fun abilityKeyLabel(list: List<HeroAbility>, index: Int): String {
        val a = list.getOrNull(index) ?: return ""
        return when {
            a.type == "ultimate" -> "R"
            a.innate -> "先天"
            a.type == "sub" -> ""
            else -> KEY_OF.getOrElse(index) { "" }
        }
    }

    // ---------------- 数值 / 文字 ----------------

    /**
     * 等级 1~30 的属性（三个原生端有一份同样的实现）。
     * base 来自英雄资料的一级数值（Valve 的数据，伤害已经包含一级时的主属性）：
     *   每点力量 +22 生命 +0.1 生命恢复；每点智力 +12 魔法 +0.05 魔法恢复；每点敏捷 +1/6 护甲 +1 攻速
     *   主属性每点 +1 攻击；攻击间隔 = 基础攻击间隔 ÷ (1 + 额外攻速 / 100)
     * 等级超出 1~30 按边界算，不是数字按 1 级算。
     */
    fun statsAtLevel(base: HeroBase, level: Any?): LevelStats {
        val n = jsNumber(level)
        val lv = max(1, min(30, floor(if (n.isNaN() || n == 0.0) 1.0 else n).toInt()))
        val k = lv - 1
        val str = base.str + base.strGain * k
        val agi = base.agi + base.agiGain * k
        val int = base.int + base.intGain * k
        val primary = when (base.primaryAttr) {
            "str" -> str
            "agi" -> agi
            else -> int
        }
        val primaryBase = when (base.primaryAttr) {
            "str" -> base.str
            "agi" -> base.agi
            else -> base.int
        }
        val bonus = primary - primaryBase
        val bonusAs = agi - base.agi
        return LevelStats(
            level = lv,
            str = round1(str), agi = round1(agi), int = round1(int),
            health = Math.round(base.health + (str - base.str) * 22.0).toInt(),
            healthRegen = round1(base.healthRegen + (str - base.str) * 0.1),
            mana = Math.round(base.mana + (int - base.int) * 12.0).toInt(),
            manaRegen = round1(base.manaRegen + (int - base.int) * 0.05),
            damageMin = Math.round(base.damageMin + bonus).toInt(),
            damageMax = Math.round(base.damageMax + bonus).toInt(),
            armor = round1(base.armor + bonusAs / 6.0),
            magicResist = base.magicResist,
            attackPerSec = if (base.attackRate > 0.0) Math.round((1.0 / base.attackRate) * (1.0 + bonusAs / 100.0) * 100.0) / 100.0 else 0.0,
            moveSpeed = base.moveSpeed
        )
    }

    private fun intNum(v: JsonElement?): Int = v.numOrNull()?.let { if (it.isNaN()) 0 else it.toInt() } ?: 0

    /** 某个段位（all = 1~8 加总）的场次 / 胜场 / 胜率 */
    fun bracketStats(row: JsonObject?, bracket: Any?): BracketStat {
        var picks = 0
        var wins = 0
        val key = bracket?.toString() ?: "all"
        if (key == "all" || key.isEmpty()) {
            for (b in 1..8) {
                picks += intNum(row?.get("${b}_pick"))
                wins += intNum(row?.get("${b}_win"))
            }
        } else {
            picks = intNum(row?.get("${key}_pick"))
            wins = intNum(row?.get("${key}_win"))
        }
        return BracketStat(key.toIntOrNull() ?: 0, picks, wins, if (picks > 0) rate1(wins, picks) else 0.0)
    }

    /** JS 的 Number(v) || 0：不是数字按 0 算 */
    private fun num(v: JsonElement?): Double = v.numOrNull()?.takeIf { !it.isNaN() } ?: 0.0

    /** 趋势天数：只看前 6 个完整天（7 天数组的最后一个是没过完的当天） */
    private const val TREND_DAYS = 6

    /**
     * 最近 3 个完整天 vs 前 3 天的变化（英雄编号 → 胜率变化 to 选择率变化），和服务端 heroBoard.js 的 computeTrends 一致。
     * OpenDota 的 pub_win_trend / pub_pick_trend 是最近 7 天每天的胜场 / 场次（最后一个是没过完的当天，不算）：
     * 胜率变化 = 两段胜率之差（百分点，保留一位）；选择率变化 = 该英雄占全部英雄场次的比例的相对变化（%，保留一位）。
     * 两个数组任一个不足 6 个（没有样本）时为 null。
     */
    fun computeTrends(rows: JsonArray?): Map<Int, Pair<Double?, Double?>> {
        val list = rows.orEmpty().mapNotNull { it.asObjectOrNull() }
        // 每一天全部英雄的场次之和：选择率变化按"占全部英雄场次的比例"算，不是按这个英雄自己的场次
        val totalPicks = DoubleArray(TREND_DAYS)
        for (r in list) {
            val t = r.arr("pub_pick_trend").orEmpty()
            for (i in 0 until TREND_DAYS) totalPicks[i] += num(t.getOrNull(i))
        }
        val out = HashMap<Int, Pair<Double?, Double?>>(list.size)
        for (r in list) {
            val id = r.intOrNull("id") ?: 0
            val picks = r.arr("pub_pick_trend").orEmpty().map(::num)
            val wins = r.arr("pub_win_trend").orEmpty().map(::num)
            if (picks.size < TREND_DAYS || wins.size < TREND_DAYS) {
                out[id] = null to null
                continue
            }
            // p = 前 3 天（previous），r = 最近 3 天（recent）
            var rp = 0.0
            var pp = 0.0
            var rw = 0.0
            var pw = 0.0
            var rt = 0.0
            var pt = 0.0
            for (i in 0 until 3) {
                pp += picks[i]; pw += wins[i]; pt += totalPicks[i]
            }
            for (i in 3 until TREND_DAYS) {
                rp += picks[i]; rw += wins[i]; rt += totalPicks[i]
            }
            // 运算顺序和服务端逐字一致，小数才完全相同
            val winTrend = if (rp != 0.0 && pp != 0.0) jsRound(((rw / rp) - (pw / pp)) * 1000.0) / 10.0 else null
            val pickTrend = if (rp != 0.0 && pp != 0.0 && rt != 0.0 && pt != 0.0) jsRound(((rp / rt) / (pp / pt) - 1.0) * 1000.0) / 10.0 else null
            out[id] = winTrend to pickTrend
        }
        return out
    }

    /** 按胜率分级：前 10% T0，再 25% T1，再 35% T2，其余 T3；场次太少的英雄不分级 */
    fun assignTiers(rows: List<HeroBoardRow>, minPicks: Int = 200): List<HeroBoardRow> {
        val ranked = rows.filter { it.picks >= minPicks }.sortedWith(compareByDescending<HeroBoardRow> { it.winRate }.thenByDescending { it.picks })
        val n = ranked.size
        val t0 = ceil(n * 0.1).toInt()
        val t1 = ceil(n * 0.25).toInt()
        val t2 = floor(n * 0.35).toInt()
        val tierOf = HashMap<Int, String>(n)
        ranked.forEachIndexed { i, r ->
            tierOf[r.heroId] = when {
                i < t0 -> "T0"
                i < t0 + t1 -> "T1"
                i < t0 + t1 + t2 -> "T2"
                else -> "T3"
            }
        }
        return rows.map { it.copy(tier = tierOf[it.heroId] ?: "") }
    }

    /**
     * 英雄榜。bracket：all / 1~8；position：0 不限 / 1~5；sort：win（胜率，默认）| pick（选择率）。
     * [positions] 是英雄编号 → 位置（见 HeroInfoClient 的位置统计），没有的英雄按优势路算。
     */
    fun buildHeroBoard(
        raw: JsonArray?,
        bracket: String,
        position: Int,
        sort: String,
        positions: Map<Int, Int>,
        zhNames: Map<Int, String> = emptyMap(),
        positionsReady: Boolean = true
    ): HeroBoard {
        val minPicks = if ((bracket.toIntOrNull() ?: 0) >= 5) 30 else 200
        // 趋势要按全部英雄算（选择率变化看的是占全部英雄场次的比例），所以先整体算一遍
        val trends = computeTrends(raw)
        var list = raw.orEmpty().mapNotNull { it.asObjectOrNull() }.map { h ->
            val id = h.intOrNull("id") ?: 0
            val known = DotaMeta.knownHero(id)
            val pos = positions[id] ?: 1
            val s = bracketStats(h, bracket)
            val (winTrend, pickTrend) = trends[id] ?: (null to null)
            HeroBoardRow(
                heroId = id,
                name = known?.name ?: zhNames[id] ?: h.strOrNull("localized_name") ?: "英雄#$id",
                nameEn = h.strOrNull("localized_name").orEmpty(),
                colorHex = known?.colorHex ?: DEFAULT_BG,
                heroIconUrl = DotaMeta.heroIconUrl(id),
                position = pos,
                positionLabel = TextUtil.POSITION_LABELS[pos] ?: "",
                roleLabel = if (pos >= 4) "辅助" else "核心",
                roles = h.arr("roles").orEmpty().mapNotNull { TextUtil.OD_ROLE_LABELS[it.textOrNull()] },
                picks = s.picks,
                wins = s.wins,
                winRate = s.winRate,
                // 胜率变化只在"全部段位"提供
                winTrend = if (bracket == "all") winTrend else null,
                pickTrend = if (bracket == "all") pickTrend else null,
                minPicks = minPicks
            )
        }
        val totalPicks = list.sumOf { it.picks }
        list = list.map { it.copy(pickRate = if (totalPicks > 0) rate1(it.picks, totalPicks) else 0.0, tier = "") }
        list = assignTiers(list, minPicks)
        val filtered = list
            .filter { position == 0 || it.position == position }
            .sortedByDescending { if (sort == "pick") it.pickRate else it.winRate }
        return HeroBoard(bracket, TextUtil.bracketLabel(bracket), position, sort, filtered, positionsReady)
    }

    // ---------------- 英雄详情 ----------------

    private val TRAILING_COLON = Regex("[:：]$")
    private val ABILITY_SKIP_RE = Regex("^ability(castrange|castpoint|channeltime|duration|cooldown|manacost|damage|charge)")

    /** Valve 的数组字段有时是 [[13,12]]、[13,12]、13 或缺失：统一成一维 */
    private fun flat(v: JsonElement?): List<JsonElement> = when (v) {
        null, is JsonNull -> emptyList()
        is JsonArray -> if (v.isNotEmpty() && v[0] is JsonArray) (v[0] as JsonArray).toList() else v.toList()
        else -> listOf(v)
    }

    /** 把一列数值写成界面的文字，去掉 0 和空值（冷却 0 秒 / 不耗魔的不列） */
    private fun flatNums(v: JsonElement?): List<String> =
        flat(v).mapNotNull { it.numOrNull() }.map { TextUtil.fmtNum(it) }.filter { it.isNotEmpty() && it != "0" }

    /** 一个技能整理成界面用的结构。[valve] 为 null 时用 OpenDota 的英文资料兜底 */
    private fun shapeAbility(key: String, valve: JsonObject?, od: JsonObject?): HeroAbility {
        val name = valve?.strOrNull("name_loc")?.takeIf { it.isNotEmpty() }
            ?: od?.strOrNull("dname")?.takeIf { it.isNotEmpty() } ?: key
        val valveSpecial = valve?.arr("special_values")
        val special: List<SpecialValue> = if (valve != null) {
            valveSpecial.orEmpty().mapNotNull { el ->
                val s = el.asObjectOrNull() ?: return@mapNotNull null
                val pct = s.boolOrNull("is_percentage") == true
                SpecialValue(
                    key = s.strOrNull("name").orEmpty(),
                    header = TextUtil.stripHtml(TextUtil.resolveHeader(s.strOrNull("heading_loc"), valveSpecial, s))
                        .replace(TRAILING_COLON, "").trim(),
                    values = s.arr("values_float").orEmpty().mapNotNull { it.numOrNull() }
                        .map { TextUtil.fmtNum(it) + if (pct) "%" else "" },
                    pct = pct
                )
            }
        } else {
            // OpenDota 的 attrib：值已经是文字（百分数自带 %）
            od?.arr("attrib").orEmpty().mapNotNull { el ->
                val a = el.asObjectOrNull() ?: return@mapNotNull null
                SpecialValue(
                    key = a.strOrNull("key").orEmpty(),
                    header = TextUtil.stripHtml(a.strOrNull("header")).replace(TRAILING_COLON, "").trim(),
                    values = when (val v = a["value"]) {
                        is JsonArray -> v.mapNotNull { it.textOrNull() }
                        is JsonPrimitive -> listOfNotNull(v.contentOrNull)
                        else -> emptyList()
                    },
                    pct = false
                )
            }
        }
        val values = special.filter { it.header.isNotEmpty() && it.values.isNotEmpty() && !ABILITY_SKIP_RE.containsMatchIn(it.key) }
        // 冷却 / 魔耗：Valve 给了就用 Valve 的（哪怕是空数组），没给才看 OpenDota（它的 cd 有时是数组、有时是 "13/12/11"）
        val odCd = when (val cd = od?.get("cd")) {
            is JsonArray -> cd.mapNotNull { it.textOrNull() }.joinToString("/")
            is JsonPrimitive -> cd.contentOrNull
            else -> null
        }?.takeIf { it.isNotEmpty() }?.split('/')?.let { JsonArray(it.map { v -> JsonPrimitive(v) }) }
        val odMc = when (val mc = od?.get("mc")) {
            is JsonArray -> mc
            is JsonPrimitive -> if (mc.flagOrNull() == false || mc.contentOrNull.isNullOrEmpty()) null else JsonArray(listOf(mc))
            else -> null
        }
        val cooldowns = flatNums(valve?.get("cooldowns")?.takeUnless { it is JsonNull } ?: odCd)
        val mana = flatNums(valve?.get("mana_costs")?.takeUnless { it is JsonNull } ?: odMc)
        val castRange = flat(valve?.get("cast_ranges")?.takeUnless { it is JsonNull }).firstOrNull()?.numOrNull()
        val allValues = if (castRange != null && castRange != 0.0) {
            values + SpecialValue("cast_range", "施法距离", listOf(TextUtil.fmtNum(castRange)), false)
        } else values
        val innate = valve?.boolOrNull("ability_is_innate") == true || od?.boolOrNull("is_innate") == true
        var maxLevel = max(1, (valve?.numOrNull("max_level")?.takeIf { it != 0.0 } ?: od?.numOrNull("max_level"))?.toInt() ?: 1)
        if (valve == null && maxLevel <= 1) maxLevel = max(1, special.maxOfOrNull { it.values.size } ?: 1)
        val desc = TextUtil.stripHtml(valve?.strOrNull("desc_loc")?.takeIf { it.isNotEmpty() } ?: od?.strOrNull("desc"))
        val dispelRaw = od?.strOrNull("dispellable").orEmpty()
        // OpenDota 的 behavior 可能是 "No Target" 或 ["Point Target","AOE"]：数组和 JS 的 String() 一样用逗号连起来
        val behavior = when (val b = od?.get("behavior")) {
            is JsonArray -> b.mapNotNull { it.textOrNull() }.joinToString(",")
            is JsonPrimitive -> b.contentOrNull
            else -> null
        }
        return HeroAbility(
            key = key,
            name = name,
            img = od?.strOrNull("img")?.takeIf { it.isNotEmpty() }?.let { CDN + it } ?: "$ABILITY_ICON_BASE$key.png",
            type = if (innate) "innate" else "",
            innate = innate,
            maxLevel = maxLevel,
            descTemplate = desc,
            descMax = TextUtil.resolveDesc(desc, valveSpecial, 99),
            lore = TextUtil.stripHtml(valve?.strOrNull("lore_loc")?.takeIf { it.isNotEmpty() } ?: od?.strOrNull("lore")),
            notes = valve?.arr("notes_loc").orEmpty()
                .mapNotNull { TextUtil.resolveDesc(TextUtil.stripHtml(it.textOrNull()), valveSpecial, 99) }
                .filter { it.isNotEmpty() },
            scepter = TextUtil.resolveDesc(TextUtil.stripHtml(valve?.strOrNull("scepter_loc")), valveSpecial, 99),
            shard = TextUtil.resolveDesc(TextUtil.stripHtml(valve?.strOrNull("shard_loc")), valveSpecial, 99),
            hasScepter = valve?.boolOrNull("ability_has_scepter") == true,
            hasShard = valve?.boolOrNull("ability_has_shard") == true,
            values = allValues,
            special = special,
            cooldowns = cooldowns,
            mana = mana,
            behavior = TextUtil.behaviorZh(behavior),
            damageType = TextUtil.damageTypeZh(od?.strOrNull("dmg_type")),
            bkbPierce = od?.strOrNull("bkbpierce").orEmpty().matches(Regex("^yes", RegexOption.IGNORE_CASE)),
            dispel = when {
                dispelRaw.matches(Regex("^yes", RegexOption.IGNORE_CASE)) -> "yes"
                dispelRaw.matches(Regex("^no", RegexOption.IGNORE_CASE)) -> "no"
                dispelRaw.isNotEmpty() -> "strong"
                else -> ""
            }
        )
    }

    /** Valve 没拿到时，一级数值从 OpenDota 的 heroStats 还原（它的 base_* 不含一级属性加成：生命 = 200 + 力量 × 20 等） */
    private fun odBase(row: JsonObject?): HeroBase {
        val r = row ?: return HeroBase()
        val str = r.numOrNull("base_str") ?: 0.0
        val agi = r.numOrNull("base_agi") ?: 0.0
        val int = r.numOrNull("base_int") ?: 0.0
        val primary = r.strOrNull("primary_attr") ?: "str"
        val primaryBase = when (primary) {
            "agi" -> agi
            "int" -> int
            else -> str
        }
        return HeroBase(
            str = str, agi = agi, int = int,
            strGain = r.numOrNull("str_gain") ?: 0.0, agiGain = r.numOrNull("agi_gain") ?: 0.0, intGain = r.numOrNull("int_gain") ?: 0.0,
            health = (r.numOrNull("base_health") ?: 0.0) + str * 20.0,
            healthRegen = (r.numOrNull("base_health_regen") ?: 0.0) + str * 0.1,
            mana = (r.numOrNull("base_mana") ?: 0.0) + int * 12.0,
            manaRegen = (r.numOrNull("base_mana_regen") ?: 0.0) + int * 0.05,
            damageMin = (r.numOrNull("base_attack_min") ?: 0.0) + primaryBase,
            damageMax = (r.numOrNull("base_attack_max") ?: 0.0) + primaryBase,
            armor = (r.numOrNull("base_armor") ?: 0.0) + agi / 6.0,
            magicResist = r.numOrNull("base_mr") ?: 0.0,
            attackRate = r.numOrNull("attack_rate") ?: 0.0,
            attackRange = r.intOrNull("attack_range") ?: 0,
            projectileSpeed = r.intOrNull("projectile_speed") ?: 0,
            moveSpeed = r.intOrNull("move_speed") ?: 0,
            turnRate = r.numOrNull("turn_rate") ?: 0.0,
            dayVision = r.intOrNull("day_vision") ?: 0,
            nightVision = r.intOrNull("night_vision") ?: 0,
            primaryAttr = primary
        )
    }

    /**
     * 英雄详情（概况）。
     * [valve]：Valve herodata 里的 heroes[0]（简体中文）；[heroAbilities] / [abilities]：OpenDota 常量（技能顺序、图标、英文兜底）；
     * [statsRows]：/heroStats；[zhName]：Valve 英雄列表里的中文名（内置表没有的新英雄用）。
     * Valve 没拿到（[valve] 为 null）时用 OpenDota 的英文资料和一级属性兜底，页面照常显示。
     */
    fun buildHeroInfo(
        heroId: Int,
        valve: JsonObject?,
        heroAbilities: JsonObject?,
        abilities: JsonObject?,
        statsRows: JsonArray?,
        zhName: String? = null
    ): HeroInfo {
        val id = heroId
        val known = DotaMeta.knownHero(id)
        val row = statsRows.orEmpty().mapNotNull { it.asObjectOrNull() }.firstOrNull { it.intOrNull("id") == id }
        val name = known?.name ?: zhName?.takeIf { it.isNotBlank() } ?: row?.strOrNull("localized_name") ?: "英雄#$id"

        fun odAbility(key: String): JsonObject? = abilities?.get(key)?.takeUnless { it is JsonNull }?.asObjectOrNull()
        val odHero = DotaMeta.heroKey(id)?.let { heroAbilities?.obj(it) } ?: JsonObject(emptyMap())
        val valveAbilities = valve?.arr("abilities").orEmpty().mapNotNull { it.asObjectOrNull() }
        val valveByKey = valveAbilities.associateBy { it.strOrNull("name").orEmpty() }
        val allValveAbilities = JsonArray(valveAbilities)

        // 技能：按 OpenDota 的顺序（Q W E R + 先天 / 次级技能）；第 4 个是大招，其余非先天的标成次级技能
        val abilityKeys = odHero.arr("abilities").orEmpty().mapNotNull { it.textOrNull() }.filter { odAbility(it) != null }
        var list = abilityKeys.mapIndexed { i, key ->
            val shaped = shapeAbility(key, valveByKey[key], odAbility(key))
            if (shaped.type.isEmpty()) shaped.copy(type = if (i == 3) "ultimate" else if (i < 3) "basic" else "sub") else shaped
        }
        // Valve 有、OpenDota 顺序里没有的（新技能）也补上，放在最后
        for (a in valveAbilities) {
            val key = a.strOrNull("name") ?: continue
            if (list.none { it.key == key } && odAbility(key) != null) {
                list = list + shapeAbility(key, a, odAbility(key))
                    .copy(type = if (a.boolOrNull("ability_is_innate") == true) "innate" else "sub")
            }
        }

        // OpenDota 给的天赋等级是 1~4（第几个天赋），对应 10 / 15 / 20 / 25 级
        val talentLevelOf = mapOf(1 to 10, 2 to 15, 3 to 20, 4 to 25)
        val odTalents = odHero.arr("talents").orEmpty().mapNotNull { it.asObjectOrNull() }
        val talentLevels = odTalents.mapNotNull { t -> t.strOrNull("name")?.let { it to (talentLevelOf[t.intOrNull("level") ?: 0] ?: 0) } }.toMap()
        val talents = ArrayList<HeroTalent>()
        if (valve != null) {
            valve.arr("talents").orEmpty().mapNotNull { it.asObjectOrNull() }.forEachIndexed { i, t ->
                val key = t.strOrNull("name").orEmpty()
                talents += HeroTalent(
                    key = key,
                    name = TextUtil.resolveTalentText(t, allValveAbilities),
                    level = talentLevels[key]?.takeIf { it > 0 } ?: listOf(10, 15, 20, 25, 10, 15, 20, 25).getOrNull(i) ?: 10,
                    side = if (i % 2 == 0) "left" else "right"
                )
            }
        }
        // 兜底：Valve 没给天赋时用 OpenDota 的名字（英文）
        if (talents.isEmpty()) {
            odTalents.forEachIndexed { i, t ->
                val key = t.strOrNull("name").orEmpty()
                talents += HeroTalent(
                    key = key,
                    name = odAbility(key)?.strOrNull("dname")?.takeIf { it.isNotEmpty() } ?: key,
                    level = talentLevelOf[t.intOrNull("level") ?: 0] ?: 10,
                    side = if (i % 2 == 0) "left" else "right"
                )
            }
        }

        val primaryAttr = when {
            valve == null -> row?.strOrNull("primary_attr") ?: "str"
            valve.intOrNull("primary_attr") == 0 -> "str"
            valve.intOrNull("primary_attr") == 1 -> "agi"
            else -> "int"
        }
        val base = if (valve != null) HeroBase(
            str = valve.numOrNull("str_base") ?: 0.0, agi = valve.numOrNull("agi_base") ?: 0.0, int = valve.numOrNull("int_base") ?: 0.0,
            strGain = valve.numOrNull("str_gain") ?: 0.0, agiGain = valve.numOrNull("agi_gain") ?: 0.0, intGain = valve.numOrNull("int_gain") ?: 0.0,
            health = valve.numOrNull("max_health") ?: 0.0, healthRegen = valve.numOrNull("health_regen") ?: 0.0,
            mana = valve.numOrNull("max_mana") ?: 0.0, manaRegen = valve.numOrNull("mana_regen") ?: 0.0,
            damageMin = valve.numOrNull("damage_min") ?: 0.0, damageMax = valve.numOrNull("damage_max") ?: 0.0,
            armor = valve.numOrNull("armor") ?: 0.0, magicResist = valve.numOrNull("magic_resistance") ?: 0.0,
            attackRate = valve.numOrNull("attack_rate") ?: 0.0, attackRange = valve.intOrNull("attack_range") ?: 0,
            projectileSpeed = valve.intOrNull("projectile_speed") ?: 0, moveSpeed = valve.intOrNull("movement_speed") ?: 0,
            turnRate = valve.numOrNull("turn_rate") ?: 0.0, dayVision = valve.intOrNull("sight_range_day") ?: 0,
            nightVision = valve.intOrNull("sight_range_night") ?: 0, primaryAttr = primaryAttr
        ) else odBase(row)
        val roles = if (valve != null) {
            valve.arr("role_levels").orEmpty().take(TextUtil.ROLE_LABELS.size).mapIndexed { i, lv ->
                HeroRole(i, TextUtil.ROLE_LABELS[i], (lv.numOrNull() ?: 0.0).toInt())
            }.filter { it.level > 0 }
        } else {
            row?.arr("roles").orEmpty().mapNotNull { r -> TextUtil.OD_ROLE_LABELS[r.textOrNull()]?.let { HeroRole(TextUtil.ROLE_LABELS.indexOf(it), it, 1) } }
        }

        val all = bracketStats(row, "all")
        val totalPicks = statsRows.orEmpty().mapNotNull { it.asObjectOrNull() }.sumOf { bracketStats(it, "all").picks }
        val (winTrend, pickTrend) = computeTrends(statsRows)[id] ?: (null to null)
        return HeroInfo(
            heroId = id,
            name = name,
            short = known?.short ?: name.take(2),
            colorHex = known?.colorHex ?: DEFAULT_BG,
            heroIconUrl = DotaMeta.heroIconUrl(id),
            nameEn = row?.strOrNull("localized_name") ?: valve?.strOrNull("name").orEmpty().removePrefix("npc_dota_hero_"),
            bio = TextUtil.stripHtml(valve?.strOrNull("bio_loc")),
            hype = TextUtil.stripHtml(valve?.strOrNull("hype_loc")),
            npe = TextUtil.stripHtml(valve?.strOrNull("npe_desc_loc")),
            complexity = (valve?.numOrNull("complexity")?.takeIf { it > 0 }?.toInt()) ?: 1,
            attackType = when {
                valve != null -> if (valve.intOrNull("attack_capability") == 2) "远程" else "近战"
                row?.strOrNull("attack_type") == "Ranged" -> "远程"
                else -> "近战"
            },
            primaryAttr = primaryAttr,
            primaryAttrLabel = when (primaryAttr) {
                "agi" -> "敏捷"
                "int" -> "智力"
                else -> "力量"
            },
            roles = roles,
            base = base,
            abilities = list,
            talents = talents,
            facets = valve?.arr("facets").orEmpty().mapNotNull { it.asObjectOrNull() }.map { f ->
                HeroFacet(f.strOrNull("name_loc")?.takeIf { it.isNotEmpty() } ?: f.strOrNull("name").orEmpty(), TextUtil.stripHtml(f.strOrNull("desc_loc")))
            },
            stats = HeroStats(
                picks = all.picks, wins = all.wins, winRate = all.winRate,
                pickRate = if (totalPicks > 0) rate1(all.picks, totalPicks) else 0.0,
                winTrend = winTrend, pickTrend = pickTrend,
                brackets = (1..8).map { b -> bracketStats(row, b) }
            ),
            fromValve = valve != null
        )
    }

    /** 克制关系：OpenDota matchups 的 advantage，高的是这个英雄好打的，低的是克制这个英雄的 */
    fun buildHeroCounters(rows: JsonArray?): HeroCounters {
        val usable = rows.orEmpty().mapNotNull { it.asObjectOrNull() }.filter {
            (it.intOrNull("games_played") ?: 0) >= 30 && DotaMeta.heroSlug(it.intOrNull("hero_id") ?: 0) != null
        }
        fun shape(r: JsonObject): CounterRow {
            val id = r.intOrNull("hero_id") ?: 0
            val known = DotaMeta.knownHero(id)
            val games = r.intOrNull("games_played") ?: 0
            return CounterRow(
                heroId = id, name = known?.name ?: "英雄#$id", short = known?.short ?: "?",
                colorHex = known?.colorHex ?: DEFAULT_BG, heroIconUrl = DotaMeta.heroIconUrl(id), games = games,
                winRate = rate1(r.intOrNull("wins") ?: 0, games),
                advantage = r.numOrNull("advantage") ?: 0.0
            )
        }
        val sorted = usable.sortedByDescending { it.numOrNull("advantage") ?: 0.0 }
        return HeroCounters(good = sorted.take(6).map(::shape), bad = sorted.takeLast(6).reversed().map(::shape))
    }

    /** 一件物品的名字和图标：内置物品资料表优先，表里没有的用装备清单兜底 */
    fun itemBrief(itemId: Int): Pair<String, String>? {
        ItemInfo.items[itemId]?.let { return it.name to ItemInfo.iconUrl(it.icon) }
        val meta = DotaMeta.getItemMeta(itemId)
        return meta.name to DotaMeta.itemIconUrl(meta.icon)
    }

    private val EXCLUDED_BUILD_RE = Regex("不朽之守护|阿哈利姆的赐福|魔晶|刷新碎片|经验书")

    /** 攻略：OpenDota 的出装统计（出门 / 前期 / 中期 / 后期各取最常见的 8 件）+ 胜率随时长 */
    fun buildHeroBuilds(pop: JsonObject?, durations: JsonArray?): HeroBuilds {
        val stages = listOf(
            Triple("start_game_items", "start", "出门装"), Triple("early_game_items", "early", "前期"),
            Triple("mid_game_items", "mid", "中期"), Triple("late_game_items", "late", "后期")
        ).map { (field, key, label) ->
            val entries = pop?.obj(field)?.mapNotNull { (k, v) ->
                val id = k.toIntOrNull() ?: return@mapNotNull null
                id to (v.numOrNull()?.toInt() ?: 0)
            }.orEmpty()
                // 卷轴、肉山掉落物这类不出现在出装栏里的不算
                .filter { (id, _) ->
                    val brief = itemBrief(id)
                    id != 0 && brief != null && brief.second.isNotEmpty() && brief.first != "卷轴" && !EXCLUDED_BUILD_RE.containsMatchIn(brief.first)
                }
                .sortedByDescending { it.second }
                .take(8)
            val max = entries.firstOrNull()?.second ?: 0
            BuildStage(
                key = key, label = label,
                items = entries.map { (id, count) ->
                    val brief = itemBrief(id)!!
                    BuildItem(id, brief.first, brief.second, count, if (max > 0) Math.round(count.toDouble() / max * 100.0).toInt() else 0)
                }
            )
        }
        val bins = durations.orEmpty().mapNotNull { it.asObjectOrNull() }.map { d ->
            val games = d.intOrNull("games_played") ?: 0
            DurationBin(d.intOrNull("duration_bin") ?: 0, games, rate1(d.intOrNull("wins") ?: 0, maxOf(1, games)))
        }
        return HeroBuilds(stages, bins)
    }

    // ---------------- 改动 ----------------

    /** 补丁发布日（UTC，yyyy-MM-dd，和页面地址里的日期一致） */
    fun patchDate(timestampSec: Long): String = Instant.ofEpochSecond(timestampSec).atZone(ZoneOffset.UTC).toLocalDate().toString()

    /**
     * 一个补丁说明里这个英雄的改动（技能 / 天赋）；这个补丁没改这个英雄时返回 null。
     * [abilityIds]：OpenDota /constants/ability_ids（编号 → 内部名）；[valve]：这个英雄的 Valve 资料（技能 / 天赋的中文名）。
     */
    fun heroNotes(heroId: Int, notes: JsonObject?, abilityIds: JsonObject?, abilities: JsonObject?, valve: JsonObject?): List<ChangeNote>? {
        val entry = notes?.arr("heroes")?.mapNotNull { it.asObjectOrNull() }?.firstOrNull { it.intOrNull("hero_id") == heroId }
        val patchAbilities = entry?.arr("abilities")?.mapNotNull { it.asObjectOrNull() }
        if (entry == null || patchAbilities.isNullOrEmpty()) return null
        val valveByKey = valve?.arr("abilities").orEmpty().mapNotNull { it.asObjectOrNull() }.associateBy { it.strOrNull("name").orEmpty() }
        val talents = valve?.arr("talents").orEmpty().mapNotNull { it.asObjectOrNull() }.associateBy { it.strOrNull("name").orEmpty() }
        val valveAbilities = valve?.arr("abilities") ?: JsonArray(emptyList())
        fun odName(key: String) = abilities?.obj(key)?.strOrNull("dname")?.takeIf { it.isNotEmpty() } ?: key
        val out = patchAbilities.mapNotNull { a ->
            val aid = a.intOrNull("ability_id") ?: return@mapNotNull null
            val key = abilityIds?.strOrNull(aid.toString())?.takeIf { it.isNotEmpty() } ?: "ability_$aid"
            val v = valveByKey[key]
            val t = talents[key]
            val name = when {
                v != null -> v.strOrNull("name_loc")?.takeIf { it.isNotEmpty() } ?: odName(key)
                t != null -> TextUtil.resolveTalentText(t, valveAbilities)
                else -> odName(key)
            }
            val lines = a.arr("ability_notes").orEmpty().mapNotNull { TextUtil.stripHtml(it.asObjectOrNull()?.strOrNull("note")) }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) null else ChangeNote(key, name, lines)
        }
        return if (out.isEmpty()) null else out
    }

    /** 一个补丁说明里这件物品的改动（物品栏 / 中立物品栏；ability_id 就是物品编号） */
    fun itemNotes(itemId: Int, notes: JsonObject?): List<String> {
        val entries = (notes?.arr("items").orEmpty() + notes?.arr("neutral_items").orEmpty()).mapNotNull { it.asObjectOrNull() }
        val entry = entries.firstOrNull { it.intOrNull("ability_id") == itemId } ?: return emptyList()
        return entry.arr("ability_notes").orEmpty()
            .mapNotNull { it.asObjectOrNull()?.strOrNull("note")?.replace(HTML_TAG_RE, "") }
            .filter { it.isNotEmpty() }
    }

    private val HTML_TAG_RE = Regex("<[^>]+>")

    /** 物品胜率：出装时段统计的各行加总。消耗品不会出现在出装统计里：没有样本就是 null，别显示成 0% */
    fun itemRate(rows: JsonArray?): ItemRate? {
        var games = 0
        var wins = 0
        for (r in rows.orEmpty().mapNotNull { it.asObjectOrNull() }) {
            games += intNum(r["games"])
            wins += intNum(r["wins"])
        }
        return if (games > 0) ItemRate(games, wins, rate1(wins, games)) else null
    }
}
