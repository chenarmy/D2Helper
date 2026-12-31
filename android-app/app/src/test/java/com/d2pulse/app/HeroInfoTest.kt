package com.d2pulse.app

import com.d2pulse.app.domain.DotaMeta
import com.d2pulse.app.domain.HeroBoardRow
import com.d2pulse.app.domain.HeroBase
import com.d2pulse.app.domain.HeroInfoBuilder
import com.d2pulse.app.domain.ItemCatalog
import com.d2pulse.app.domain.ItemInfo
import com.d2pulse.app.domain.TextUtil
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 英雄资料 / 物品资料的拼装规则：服务端是准绳（textUtil.js / heroInfo.js / heroBoard.js / itemInfo.js），
 * 这里的期望值逐条对应 d2h-work/unit-test-meta.mjs。样本是灰烬之灵的真实抓包（[HeroInfoFixtures]）。
 */
class HeroInfoTest {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private fun obj(s: String): JsonObject = json.parseToJsonElement(s).jsonObject
    private fun arr(s: String): JsonArray = json.parseToJsonElement(s).jsonArray

    private val ember: JsonObject = obj(HeroInfoFixtures.emberHeroData)["result"]!!.jsonObject["data"]!!.jsonObject["heroes"]!!.jsonArray[0].jsonObject
    private val emberAbilities: JsonArray = ember["abilities"]!!.jsonArray

    /** /constants/hero_abilities 的样子：npc_dota_hero_xxx → { abilities, talents } */
    private val heroAbilitiesMap: JsonObject = buildJsonObject { put("npc_dota_hero_ember_spirit", obj(HeroInfoFixtures.emberHeroAbilities)) }

    private fun talentText(i: Int): String = TextUtil.resolveTalentText(ember["talents"]!!.jsonArray[i].jsonObject, emberAbilities)

    private fun sv(name: String, vararg values: Double, pct: Boolean = false, heading: String = ""): JsonObject = buildJsonObject {
        put("name", name)
        put("values_float", JsonArray(values.map { JsonPrimitive(it) }))
        put("is_percentage", pct)
        put("heading_loc", heading)
    }

    // ==================== 文本 ====================

    @Test
    fun stripHtml_removesTagsEntitiesAndEscapedPercent() {
        assertEquals(
            "主动：闪烁\n传送到最远1200距离\n\n受到 20% 吸血 & 18% 攻击力 加成",
            TextUtil.stripHtml("<h1>主动：闪烁</h1>传送到最远<b>1200</b>距离<br><br>受到 20%% 吸血 &amp; 18%% 攻击力&nbsp;加成")
        )
    }

    @Test
    fun fmtNum_integersWithoutDecimalsOthersWithOne() {
        assertEquals("12", TextUtil.fmtNum(12.0))
        assertEquals("2.5", TextUtil.fmtNum(2.5))
        assertEquals("0.3", TextUtil.fmtNum(0.30000000000000004))
        assertEquals("", TextUtil.fmtNum("abc"))
        // JS 的 Math.round(-12.5) = -12（.5 向正无穷取整），kotlin.math.round 会给 -1.3
        assertEquals("-1.2", TextUtil.fmtNum(-1.25))
        assertEquals("1.7", TextUtil.fmtNum(1.7))
        // 四舍五入后正好是整数：不带 .0
        assertEquals("2", TextUtil.fmtNum(1.96))
    }

    @Test
    fun talentText_ownValueBonusOnAnAbilityAndPercentBonus() {
        assertEquals("+12 攻击力", talentText(0))
        assertEquals("+165 烈火罩护盾数值", talentText(1))
        assertEquals("+70% 烈火罩每秒伤害", talentText(2))
    }

    @Test
    fun talentText_everyEmberTalentResolvesToANumber() {
        val texts = (0 until ember["talents"]!!.jsonArray.size).map { talentText(it) }
        texts.forEach { t ->
            assertFalse("还有未替换的占位：$t", t.contains("{s:"))
            assertFalse("有找不到数值的占位：$t", t.contains("?"))
        }
        // 能量点数取的是 AbilityCharges 上的加成（2），不是 AbilityCooldown 上同名天赋的 0
        assertEquals("2 无影拳能量点数", talentText(6))
        assertEquals("-12秒 残焰充能", talentText(7))
    }

    @Test
    fun talentText_withoutPlaceholderStays() {
        val talent = buildJsonObject { put("name", "x"); put("name_loc", "环形超震声波") }
        assertEquals("环形超震声波", TextUtil.resolveTalentText(talent, JsonArray(emptyList())))
    }

    @Test
    fun talentText_unknownPlaceholderBecomesQuestionMark() {
        val talent = buildJsonObject { put("name", "x"); put("name_loc", "+{s:nothing} 攻击力"); put("special_values", JsonArray(emptyList())) }
        assertEquals("+? 攻击力", TextUtil.resolveTalentText(talent, JsonArray(emptyList())))
    }

    @Test
    fun resolveDesc_isCaseInsensitiveAndPicksTheLevel() {
        val fg = emberAbilities[2].jsonObject
        assertEquals("伤害 15 持续 500", TextUtil.resolveDesc(TextUtil.stripHtml("伤害 %Duration% 持续 %radius%"), fg["special_values"]!!.jsonArray, 3))
    }

    @Test
    fun resolveDesc_levelAboveMaxClampsAndPercentGetsSign() {
        val fg = emberAbilities[2].jsonObject
        assertEquals("70% / 300", TextUtil.resolveDesc("%shield_pct_absorb% / %absorb_amount%", fg["special_values"]!!.jsonArray, 99))
    }

    @Test
    fun resolveDesc_unknownPlaceholderUntouched() {
        val fg = emberAbilities[2].jsonObject
        assertEquals("a %nope% b", TextUtil.resolveDesc("a %nope% b", fg["special_values"]!!.jsonArray, 1))
    }

    @Test
    fun resolveHeader_dollarKeyInsideAHeadingBecomesTheValue() {
        val damage = sv("damage", 9.0)
        assertEquals("+9", TextUtil.resolveHeader("+\$damage", JsonArray(listOf(damage)), damage))
        // 引用不到时用这条数值自己的值，再没有就去掉 $
        assertEquals("+9", TextUtil.resolveHeader("+\$nope", JsonArray(emptyList()), damage))
        assertEquals("+", TextUtil.resolveHeader("+\$nope", JsonArray(emptyList()), null))
    }

    @Test
    fun behaviorAndDamageTypeChinese() {
        assertEquals("点目标", TextUtil.behaviorZh("Point Target"))
        assertEquals("单位目标 · 点目标", TextUtil.behaviorZh("Unit Target / Point Target"))
        assertEquals("被动", TextUtil.behaviorZh("Passive"))
        assertEquals("", TextUtil.behaviorZh(""))
        assertEquals("纯粹", TextUtil.damageTypeZh("Pure"))
        assertEquals("", TextUtil.damageTypeZh("x"))
    }

    @Test
    fun itemStatRow_labelsValuesAndPlusSigns() {
        fun row(name: String, heading: String, values: List<Double>, pct: Boolean = false): TextUtil.ItemStatRow = TextUtil.itemStatRow(
            buildJsonObject {
                put("name", name)
                put("heading_loc", heading)
                put("values_float", JsonArray(values.map { JsonPrimitive(it) }))
                put("is_percentage", pct)
            },
            JsonArray(emptyList())
        )
        val r1 = row("bonus_strength", "+\$str", listOf(30.0))
        val r2 = row("bonus_movement_speed", "+\$move_speed", listOf(25.0, 50.0))
        val r3 = row("use_cooldown", "冷却时间：", listOf(15.0))
        val r4 = row("slow_resistance", "+<font color='#9ec8e3'>减速抗性</font>", listOf(20.0), pct = true)
        assertEquals("力量", r1.label)
        assertEquals("+30", r1.values.joinToString(""))
        assertEquals("移动速度", r2.label)
        assertEquals("+25,+50", r2.values.joinToString(","))
        assertEquals("冷却时间", r3.label)
        assertEquals("15", r3.values.joinToString(""))
        assertEquals("减速抗性", r4.label)
        assertEquals("+20%", r4.values.joinToString(""))
    }

    // ==================== 等级属性 ====================

    private val base = HeroBase(
        str = 21.0, agi = 21.0, int = 20.0, strGain = 2.5, agiGain = 3.2, intGain = 2.2,
        health = 620.0, healthRegen = 2.6, mana = 315.0, manaRegen = 1.0, damageMin = 51.0, damageMax = 55.0,
        armor = 3.5, magicResist = 25.0, attackRate = 1.7, primaryAttr = "agi", moveSpeed = 295
    )

    @Test
    fun statsAtLevel_level1IsTheBaseValues() {
        val l1 = HeroInfoBuilder.statsAtLevel(base, 1)
        assertEquals(620, l1.health)
        assertEquals(315, l1.mana)
        assertEquals(51, l1.damageMin)
        assertEquals(3.5, l1.armor, 0.0)
        assertEquals(0.59, l1.attackPerSec, 0.0)
        assertEquals(295, l1.moveSpeed)
        assertEquals(21.0, l1.str, 0.0)
    }

    @Test
    fun statsAtLevel_level10FollowsThePerPointFormulas() {
        val l10 = HeroInfoBuilder.statsAtLevel(base, 10)
        // +22 生命 / +0.1 恢复每点力量，+12 魔法 / +0.05 恢复每点智力，+1 攻击每点主属性，+1/6 护甲 / +1 攻速每点敏捷
        assertEquals(43.5, l10.str, 0.0)
        assertEquals(1115, l10.health)
        assertEquals(4.9, l10.healthRegen, 0.0)
        assertEquals(553, l10.mana)
        assertEquals(2.0, l10.manaRegen, 0.0)
        assertEquals(80, l10.damageMin)
        assertEquals(84, l10.damageMax)
        assertEquals(8.3, l10.armor, 0.0)
        assertEquals(0.76, l10.attackPerSec, 0.0)
    }

    @Test
    fun statsAtLevel_clampsTo1To30AndNonNumbersBecomeLevel1() {
        assertEquals(30, HeroInfoBuilder.statsAtLevel(base, 99).level)
        assertEquals(1, HeroInfoBuilder.statsAtLevel(base, 0).level)
        assertEquals(1, HeroInfoBuilder.statsAtLevel(base, "x").level)
        assertEquals(1, HeroInfoBuilder.statsAtLevel(base, null).level)
        // 小数向下取整
        assertEquals(23.5, HeroInfoBuilder.statsAtLevel(base, 2.9).str, 0.0)
    }

    @Test
    fun statsAtLevel_strengthHeroUsesStrengthAsPrimary() {
        assertEquals(54, HeroInfoBuilder.statsAtLevel(base.copy(primaryAttr = "str"), 2).damageMin)
    }

    // ==================== 英雄榜 ====================

    @Test
    fun tiers_top10PercentT0Next25T1Next35T2RestT3_lowPickHeroesUnranked() {
        fun mk(id: Int, winRate: Double, picks: Int) = HeroBoardRow(heroId = id, winRate = winRate, picks = picks, minPicks = 200)
        val tiered = HeroInfoBuilder.assignTiers(
            listOf(
                mk(1, 55.0, 5000), mk(2, 54.0, 5000), mk(3, 53.5, 5000), mk(4, 53.0, 5000), mk(5, 52.0, 5000),
                mk(6, 51.0, 5000), mk(7, 50.0, 5000), mk(8, 49.0, 5000), mk(9, 48.0, 5000), mk(10, 60.0, 50)
            )
        )
        fun tier(id: Int) = tiered.first { it.heroId == id }.tier
        assertEquals(1, tiered.count { it.tier == "T0" })
        assertEquals(3, tiered.count { it.tier == "T1" })
        assertEquals(3, tiered.count { it.tier == "T2" })
        assertEquals(2, tiered.count { it.tier == "T3" })
        assertEquals("", tier(10))
        assertEquals("T0", tier(1))
        assertEquals("T1", tier(2))
        assertEquals("T2", tier(5))
        assertEquals("T3", tier(8))
        assertEquals(10, tiered.size)
    }

    @Test
    fun bracketStats_sumsAllBracketsOrOneAndRoundsToOneDecimal() {
        val row = buildJsonObject {
            put("1_pick", 100); put("1_win", 50); put("2_pick", 300); put("2_win", 150)
            put("7_pick", 1000); put("7_win", 530); put("8_pick", 100); put("8_win", 50)
        }
        val all = HeroInfoBuilder.bracketStats(row, "all")
        assertEquals(1500, all.picks)
        assertEquals(780, all.wins)
        assertEquals(52.0, all.winRate, 0.0)
        assertEquals(53.0, HeroInfoBuilder.bracketStats(row, 7).winRate, 0.0)
        assertEquals(0.0, HeroInfoBuilder.bracketStats(row, 3).winRate, 0.0)
        assertEquals("全部段位", TextUtil.bracketLabel("all"))
        assertEquals("冠绝", TextUtil.bracketLabel(8))
    }

    @Test
    fun heroBoard_buildsRowsWithPositionPickRateAndTiers() {
        val positions = mapOf(106 to 1, 1 to 1, 5 to 5)
        val board = HeroInfoBuilder.buildHeroBoard(arr(HeroInfoFixtures.heroStatsRows), "all", 0, "win", positions)
        assertEquals("全部段位", board.bracketLabel)
        // 按胜率：水晶室女 52.1% > 敌法师 47.7% > 灰烬之灵 47.3%
        assertEquals(listOf(5, 1, 106), board.list.map { it.heroId })
        assertEquals(listOf("水晶室女", "敌法师", "灰烬之灵"), board.list.map { it.name })
        assertEquals("Ember Spirit", board.list[2].nameEn)
        assertEquals(listOf("核心", "逃生", "爆发", "控制", "先手"), board.list[2].roles)
        assertEquals("优势路", board.list[2].positionLabel)
        assertEquals("核心", board.list[2].roleLabel)
        assertEquals("纯辅助", board.list[0].positionLabel)
        assertEquals("辅助", board.list[0].roleLabel)
        // 场次：1~8 段位加总；胜率 / 选择率保留一位
        val emberRow = board.list[2]
        assertEquals(104966, emberRow.picks)
        assertEquals(49667, emberRow.wins)
        assertEquals(47.3, emberRow.winRate, 0.0)
        assertEquals(13.0, emberRow.pickRate, 0.0)
        // 三个都够 200 场：按胜率分级，前 10% T0（3 个 → ceil(0.3) = 1），再 25% T1，其余 T2
        assertEquals(listOf("T0", "T1", "T2"), board.list.map { it.tier })
        // 趋势：最近 3 个完整天 vs 前 3 天（和全部英雄的场次一起算；期望值 = 服务端 computeTrends 跑同一份样本的结果）
        assertEquals(-0.8, emberRow.winTrend!!, 0.0)
        assertEquals(1.6, emberRow.pickTrend!!, 0.0)
        assertEquals(-0.6, board.list[1].winTrend!!, 0.0)
        assertEquals(-1.0, board.list[1].pickTrend!!, 0.0)
        assertEquals(-0.1, board.list[0].winTrend!!, 0.0)
        assertEquals(0.6, board.list[0].pickTrend!!, 0.0)
        // 按选择率排序
        assertEquals(listOf(5, 1, 106), HeroInfoBuilder.buildHeroBoard(arr(HeroInfoFixtures.heroStatsRows), "all", 0, "pick", positions).list.map { it.heroId })
        // 按位置筛选
        assertEquals(listOf(5), HeroInfoBuilder.buildHeroBoard(arr(HeroInfoFixtures.heroStatsRows), "all", 5, "win", positions).list.map { it.heroId })
        // 单个段位：5 段位以上场次门槛是 30，胜率变化只在"全部段位"提供
        val divine = HeroInfoBuilder.buildHeroBoard(arr(HeroInfoFixtures.heroStatsRows), "7", 0, "pick", positions)
        assertEquals("超凡", divine.bracketLabel)
        assertEquals(30, divine.list[0].minPicks)
        assertEquals(15587, divine.list.first { it.heroId == 106 }.picks)
        assertNull(divine.list.first { it.heroId == 106 }.winTrend)
        assertNull(divine.list.first { it.heroId == 106 }.pickTrend)
    }

    @Test
    fun computeTrends_winChangeInPointsPickChangeRelativeToTheDailyTotal() {
        // 7 天数组（旧 → 新，最后一个是没过完的当天，不算）
        fun row(id: Int, picks: List<Int>, wins: List<Int>) = buildJsonObject {
            put("id", id)
            put("pub_pick_trend", JsonArray(picks.map { JsonPrimitive(it) }))
            put("pub_win_trend", JsonArray(wins.map { JsonPrimitive(it) }))
        }
        val tr = HeroInfoBuilder.computeTrends(
            JsonArray(
                listOf(
                    row(1, listOf(100, 100, 100, 120, 120, 120, 50), listOf(50, 50, 50, 60, 60, 60, 20)),
                    row(2, listOf(100, 100, 100, 80, 80, 80, 30), listOf(50, 50, 50, 36, 36, 36, 10))
                )
            )
        )
        // 胜率：两段都是 50% / 50% → 0；36/80 = 45% vs 50% → -5 个百分点
        assertEquals(0.0, tr[1]!!.first!!, 0.0)
        assertEquals(-5.0, tr[2]!!.first!!, 0.0)
        // 选择率：占全部英雄场次的比例 120/200 = 60% vs 100/200 = 50% → +20%；80/200 = 40% vs 50% → -20%（没过完的 50 / 30 不算）
        assertEquals(20.0, tr[1]!!.second!!, 0.0)
        assertEquals(-20.0, tr[2]!!.second!!, 0.0)
    }

    @Test
    fun computeTrends_missingArraysGiveNull() {
        fun row(id: Int, picks: List<Int>? = null, wins: List<Int>? = null) = buildJsonObject {
            put("id", id)
            picks?.let { put("pub_pick_trend", JsonArray(it.map { v -> JsonPrimitive(v) })) }
            wins?.let { put("pub_win_trend", JsonArray(it.map { v -> JsonPrimitive(v) })) }
        }
        val tr = HeroInfoBuilder.computeTrends(
            JsonArray(
                listOf(
                    row(3),
                    row(4, picks = listOf(1, 2), wins = listOf(1, 2, 3, 4, 5, 6))
                )
            )
        )
        assertNull(tr[3]!!.first)
        assertNull(tr[3]!!.second)
        assertNull(tr[4]!!.first)
        assertNull(tr[4]!!.second)
        // 样本齐全的一个英雄：两段的胜率、占全部场次的比例都一样 → 都是 0（0 不是 null，页面上只是不显示）
        val even = HeroInfoBuilder.computeTrends(
            JsonArray(listOf(row(5, picks = listOf(10, 10, 10, 10, 10, 10, 1), wins = listOf(5, 5, 5, 5, 5, 5, 1))))
        )[5]!!
        assertEquals(0.0, even.first!!, 0.0)
        assertEquals(0.0, even.second!!, 0.0)
        // 最近 3 天一场都没有：胜率变化算不出来；那几天别的英雄也没打（全部场次为 0）时选择率变化也算不出来
        val idle = HeroInfoBuilder.computeTrends(
            JsonArray(listOf(row(6, picks = listOf(10, 10, 10, 0, 0, 0), wins = listOf(5, 5, 5, 0, 0, 0)), row(7, picks = listOf(10, 10, 10, 0, 0, 0), wins = listOf(5, 5, 5, 0, 0, 0))))
        )
        assertNull(idle[6]!!.first)
        assertNull(idle[6]!!.second)
        // 别的英雄最近 3 天有打：全部场次不为 0，但自己最近 3 天是 0 场 → 两个变化都算不出来（服务端 rp 为 0 时直接给 null）
        val mixed = HeroInfoBuilder.computeTrends(
            JsonArray(listOf(row(6, picks = listOf(10, 10, 10, 0, 0, 0), wins = listOf(5, 5, 5, 0, 0, 0)), row(7, picks = listOf(10, 10, 10, 10, 10, 10), wins = listOf(5, 5, 5, 5, 5, 5))))
        )
        assertNull(mixed[6]!!.first)
        assertNull(mixed[6]!!.second)
        // 另一个英雄：占全部场次的比例从 50% 涨到 100% → +100%
        assertEquals(100.0, mixed[7]!!.second!!, 0.0)
        assertEquals(0.0, mixed[7]!!.first!!, 0.0)
        assertTrue(HeroInfoBuilder.computeTrends(null).isEmpty())
    }

    // ==================== 英雄详情 ====================

    @Test
    fun buildHeroInfo_emberFromValveData() {
        val info = HeroInfoBuilder.buildHeroInfo(
            106, ember, heroAbilitiesMap, obj(HeroInfoFixtures.emberAbilities), arr(HeroInfoFixtures.heroStatsRows)
        )
        assertTrue(info.fromValve)
        assertEquals("灰烬之灵", info.name)
        assertEquals("火猫", info.short)
        assertEquals("敏捷", info.primaryAttrLabel)
        assertEquals("近战", info.attackType)
        assertEquals(2, info.complexity)
        // role_levels 2,0,1,1,0,0,3,0,1 → 核心爆发控制逃生
        assertEquals(listOf("核心", "爆发", "控制", "逃生"), info.roles.map { it.label })
        assertEquals(listOf(2, 1, 1, 3), info.roles.map { it.level })
        assertTrue(info.bio.startsWith("悲叹山脉"))
        // 一级数值
        assertEquals(21.0, info.base.str, 0.0)
        assertEquals(1.7, info.base.attackRate, 0.0)
        assertEquals(150, info.base.attackRange)
        assertEquals(1800, info.base.dayVision)
        assertEquals(800, info.base.nightVision)
        // 胜率 / 选择率
        assertEquals(104966, info.stats.picks)
        assertEquals(47.3, info.stats.winRate, 0.0)
        assertEquals(13.0, info.stats.pickRate, 0.0)
        assertEquals(8, info.stats.brackets.size)
        // 头部的胜率 / 选择率变化和英雄榜同一套算法（按全部英雄算）
        assertEquals(-0.8, info.stats.winTrend!!, 0.0)
        assertEquals(1.6, info.stats.pickTrend!!, 0.0)
        // 技能：OpenDota 的顺序，第 4 个是大招，先天的标先天，其余排在前三之后的标次级
        assertEquals(listOf("炎阳索", "无影拳", "烈火罩", "激活残焰", "献祭心", "残焰"), info.abilities.map { it.name })
        assertEquals(listOf("basic", "basic", "basic", "ultimate", "innate", "sub"), info.abilities.map { it.type })
        assertEquals(listOf("Q", "W", "E", "R", "先天", ""), (0 until 6).map { HeroInfoBuilder.abilityKeyLabel(info.abilities, it) })
        val fg = info.abilities[2]
        assertEquals("https://cdn.cloudflare.steamstatic.com/apps/dota2/images/dota_react/abilities/ember_spirit_flame_guard.png", fg.img)
        assertEquals(4, fg.maxLevel)
        assertEquals(listOf("32"), fg.cooldowns)
        assertEquals(listOf("65", "80", "95", "110"), fg.mana)
        assertEquals("无目标", fg.behavior)
        assertEquals("魔法", fg.damageType)
        assertEquals("yes", fg.dispel)
        assertFalse(fg.bkbPierce)
        // 表格里的行：去掉冷却 / 魔耗这类重复项，补上施法距离
        assertEquals(listOf("持续时间", "每秒伤害", "作用范围", "吸收百分比", "魔法护盾", "施法距离"), fg.values.map { it.header })
        assertEquals(listOf("9", "12", "15", "18"), fg.values[0].values)
        assertEquals(listOf("70%"), fg.values[3].values)
        // 描述按等级替换：3 级的持续时间 / 护盾；超过最高级按最高级
        assertEquals("持续时间：15秒 护盾：220", TextUtil.resolveDescLevel("持续时间：%duration%秒 护盾：%absorb_amount%", fg.special, 3))
        assertEquals("持续时间：18秒 护盾：300", TextUtil.resolveDescLevel("持续时间：%duration%秒 护盾：%absorb_amount%", fg.special, 99))
        val sleight = info.abilities[1]
        assertEquals("点目标 · 范围", sleight.behavior)
        assertEquals("物理", sleight.damageType)
        assertTrue(sleight.bkbPierce)
        val remnant = info.abilities[5]
        assertTrue(remnant.scepter.startsWith("提升施法距离"))
        assertTrue(remnant.shard.startsWith("灰烬之灵附近"))
        assertTrue(info.abilities[4].shard.startsWith("使残焰获得献祭心"))
        // 天赋：文字已解析，等级 10 / 15 / 20 / 25，左右交替
        assertEquals(listOf(10, 10, 15, 15, 20, 20, 25, 25), info.talents.map { it.level })
        assertEquals("left", info.talents[0].side)
        assertEquals("right", info.talents[1].side)
        assertEquals("+12 攻击力", info.talents[0].name)
        assertEquals("-12秒 残焰充能", info.talents[7].name)
    }

    @Test
    fun buildHeroInfo_fallsBackToOpenDotaEnglishWhenValveIsUnavailable() {
        val info = HeroInfoBuilder.buildHeroInfo(
            106, null, heroAbilitiesMap, obj(HeroInfoFixtures.emberAbilities), arr(HeroInfoFixtures.heroStatsRows)
        )
        assertFalse(info.fromValve)
        assertEquals("灰烬之灵", info.name)
        assertEquals(listOf("Searing Chains", "Sleight of Fist", "Flame Guard", "Activate Fire Remnant", "Immolation", "Fire Remnant"), info.abilities.map { it.name })
        assertEquals(listOf("basic", "basic", "basic", "ultimate", "innate", "sub"), info.abilities.map { it.type })
        // OpenDota 的 cd / mc 有时是数组；等级数从 attrib 的列数推
        assertEquals(listOf("13", "12", "11", "10"), info.abilities[0].cooldowns)
        assertEquals(listOf("80", "90", "100", "110"), info.abilities[0].mana)
        assertEquals(4, info.abilities[0].maxLevel)
        assertEquals(1, info.abilities[4].maxLevel)
        // 天赋用 OpenDota 的英文名
        assertEquals("+12 Damage", info.talents[0].name)
        assertEquals(listOf(10, 10, 15, 15, 20, 20, 25, 25), info.talents.map { it.level })
        // 一级数值从 heroStats 还原：生命 = 200 + 力量 × 20，伤害 = 基础 + 主属性，护甲 = 基础 + 敏捷 / 6
        assertEquals(21.0, info.base.str, 0.0)
        assertEquals(620.0, info.base.health, 0.0)
        assertEquals(2.6, info.base.healthRegen, 1e-9)
        assertEquals(315.0, info.base.mana, 0.0)
        assertEquals(51.0, info.base.damageMin, 0.0)
        assertEquals(55.0, info.base.damageMax, 0.0)
        assertEquals(3.5, info.base.armor, 1e-9)
        assertEquals(25.0, info.base.magicResist, 0.0)
        assertEquals("近战", info.attackType)
        assertEquals("敏捷", info.primaryAttrLabel)
        assertEquals(listOf("核心", "逃生", "爆发", "控制", "先手"), info.roles.map { it.label })
        assertEquals("", info.bio)
        assertEquals(47.3, info.stats.winRate, 0.0)
    }

    @Test
    fun buildHeroInfo_withoutAnyDataStillProducesAnEmptyHero() {
        val info = HeroInfoBuilder.buildHeroInfo(106, null, null, null, null)
        assertFalse(info.fromValve)
        assertEquals("灰烬之灵", info.name)
        assertTrue(info.abilities.isEmpty())
        assertTrue(info.talents.isEmpty())
        assertEquals(0, info.stats.picks)
        assertEquals(0, HeroInfoBuilder.statsAtLevel(info.base, 30).health)
    }

    @Test
    fun buildHeroCounters_sortsByAdvantageAndFiltersSmallSamples() {
        fun row(heroId: Int, games: Int, wins: Int, advantage: Int) = buildJsonObject {
            put("hero_id", heroId); put("games_played", games); put("wins", wins); put("advantage", advantage)
        }
        // 场次不到 30 的（2）不算；其余按 advantage 从高到低：前 6 个是克制的，后 6 个反过来是被克制的
        val c = HeroInfoBuilder.buildHeroCounters(
            JsonArray(
                listOf(
                    row(86, 364, 187, 47), row(19, 359, 209, 54), row(17, 353, 189, 49), row(123, 334, 200, 55),
                    row(21, 290, 177, 56), row(5, 40, 20, 10), row(1, 60, 30, -5), row(2, 12, 6, 99)
                )
            )
        )
        assertEquals(listOf(21, 123, 19, 17, 86, 5), c.good.map { it.heroId })
        assertEquals(listOf(1, 5, 86, 17, 19, 123), c.bad.map { it.heroId })
        assertTrue(c.good[0].advantage >= c.good[1].advantage)
        assertTrue(c.bad[0].advantage <= c.bad[1].advantage)
        // 一行的数值：场次、胜率保留一位、名字和图标来自内置英雄表
        val rubick = c.good.first { it.heroId == 86 }
        assertEquals("拉比克", rubick.name)
        assertEquals(364, rubick.games)
        assertEquals(51.4, rubick.winRate, 0.0)
        assertEquals(47.0, rubick.advantage, 0.0)
        assertTrue(rubick.heroIconUrl.endsWith("/rubick.png"))
        assertEquals("风行者", c.good[0].name)
        assertEquals(61.0, c.good[0].winRate, 0.0)
        assertTrue(HeroInfoBuilder.buildHeroCounters(null).good.isEmpty())
        assertTrue(HeroInfoBuilder.buildHeroCounters(arr(HeroInfoFixtures.emberMatchups)).good.all { it.games >= 30 })
        assertTrue(HeroInfoBuilder.buildHeroCounters(arr(HeroInfoFixtures.emberMatchups)).bad.all { it.games >= 30 })
    }

    @Test
    fun buildHeroBuilds_stagesExcludeRecipesAndRoshanDrops() {
        val b = HeroInfoBuilder.buildHeroBuilds(obj(HeroInfoFixtures.emberItemPopularity), arr(HeroInfoFixtures.emberDurations))
        assertEquals(listOf("出门装", "前期", "中期", "后期"), b.stages.map { it.label })
        assertEquals(listOf("start", "early", "mid", "late"), b.stages.map { it.key })
        // 每个时段取最常见的 8 件，按次数排序（次数相同的保持接口给的顺序）
        assertEquals(listOf(16, 44, 42, 237, 11, 43, 34, 20), b.stages[0].items.map { it.id })
        assertEquals("树枝", b.stages[0].items[0].name)
        assertEquals(100, b.stages[0].items[0].share)
        assertEquals(362, b.stages[0].items[0].count)
        assertEquals(5, b.stages[0].items[4].share)
        assertEquals(17, b.stages[0].items[4].count)
        assertEquals(listOf("草鞋", "瓶子", "锁子甲"), b.stages[1].items.take(3).map { it.name })
        val mid = b.stages[2]
        assertEquals(listOf(267, 21, 1122, 23, 8, 116, 259, 69), mid.items.map { it.id })
        assertEquals("大骨灰", mid.items[0].name)
        assertEquals("食人魔斧", mid.items[1].name)
        assertEquals("魔力杖", mid.items[3].name)
        assertEquals(91, mid.items[1].share)
        assertEquals(8, mid.items.size)
        // 卷轴、魔晶、肉山掉落物不算（中期的 609 魔晶 57 次被排除，同次数的 23 魔力杖排第 4）
        assertTrue(b.stages.all { s -> s.items.none { it.name == "卷轴" || it.name == "魔晶" } })
        assertEquals(8, b.stages[0].items.size)
        assertTrue(b.stages.all { s -> s.items.all { it.iconUrl.startsWith("https://cdn.cloudflare.steamstatic.com/") } })
        // 胜率随时长
        assertEquals(300, b.durations[0].from)
        assertEquals(50, b.durations[0].games)
        assertEquals(56.0, b.durations[0].winRate, 0.0)
        assertEquals(1200, b.durations[3].from)
        assertEquals(53.4, b.durations[3].winRate, 0.0)
        assertTrue(HeroInfoBuilder.buildHeroBuilds(null, null).stages.all { it.items.isEmpty() })
    }

    @Test
    fun heroNotes_and_itemNotes_readThePatchNotes() {
        val notes = obj(HeroInfoFixtures.patch742)
        val abilityIds = obj(HeroInfoFixtures.abilityIds)
        val abilities = obj(HeroInfoFixtures.emberAbilities)
        val heroNotes = HeroInfoBuilder.heroNotes(106, notes, abilityIds, abilities, ember)!!
        assertEquals(listOf("无影拳", "烈火罩", "残焰"), heroNotes.map { it.name })
        assertEquals(listOf("ember_spirit_sleight_of_fist", "ember_spirit_flame_guard", "ember_spirit_fire_remnant"), heroNotes.map { it.key })
        assertEquals(listOf("现在拥有80%物品威力", "魔法消耗从75点降低至60点"), heroNotes[0].lines)
        assertEquals("持续时间从12/14/16/18秒减少至9/12/15/18秒", heroNotes[1].lines[0])
        // 没有中文名时退回 OpenDota 的英文名；连编号表也没有时用 ability_编号
        assertEquals(listOf("Sleight of Fist", "Flame Guard", "Fire Remnant"), HeroInfoBuilder.heroNotes(106, notes, abilityIds, abilities, null)!!.map { it.name })
        assertEquals(listOf("ability_5604", "ability_5605", "ability_5606"), HeroInfoBuilder.heroNotes(106, notes, null, abilities, ember)!!.map { it.name })
        assertNull(HeroInfoBuilder.heroNotes(1, notes, abilityIds, abilities, ember))
        assertNull(HeroInfoBuilder.heroNotes(106, null, abilityIds, abilities, ember))
        // 物品：ability_id 就是物品编号，标签去掉、实体不解码
        assertEquals(
            listOf("被动：致命一击。下一次攻击得到强化，必定暴击，造成130%伤害。冷却时间：7秒", "休眠珍品会把致命一击伤害提升至169%"),
            HeroInfoBuilder.itemNotes(334, notes)
        )
        assertEquals("休眠珍品会把致命一击伤害提升至169%", HeroInfoBuilder.itemNotes(334, notes)[1])
        assertTrue(HeroInfoBuilder.itemNotes(1, notes).isEmpty())
        assertEquals("2026-11-18", HeroInfoBuilder.patchDate(1794988800L))
    }

    @Test
    fun itemRate_sumsTheTimingsRows() {
        val rows = JsonArray(
            listOf(
                buildJsonObject { put("games", "24"); put("wins", "15") },
                buildJsonObject { put("games", 10); put("wins", 6) },
                buildJsonObject { put("games", "0"); put("wins", "0") }
            )
        )
        val rate = HeroInfoBuilder.itemRate(rows)!!
        assertEquals(34, rate.games)
        assertEquals(21, rate.wins)
        assertEquals(61.8, rate.winRate, 0.0)
        assertNull(HeroInfoBuilder.itemRate(JsonArray(emptyList())))
        assertNull(HeroInfoBuilder.itemRate(null))
    }

    // ==================== 物品资料表 ====================

    private val items get() = ItemCatalog.all

    @Test
    fun itemTable_has248CompleteItems() {
        assertEquals(248, items.size)
        assertTrue(items.filter { it.name.isBlank() || it.icon.isBlank() }.map { it.key }.toString(), items.all { it.name.isNotBlank() && it.icon.isNotBlank() })
        val known = setOf("consumable", "component", "secret", "upgrade", "neutral")
        assertTrue(items.all { it.category in known && ItemCatalog.categoryLabel(it).isNotBlank() })
    }

    @Test
    fun itemTable_noRecipesPricesAndNeutralTiers() {
        assertFalse(items.any { it.key.contains("recipe") || it.name == "卷轴" })
        assertTrue(items.filter { it.category != "neutral" && it.key != "ward_observer" }.all { it.cost > 0 })
        assertEquals(0, items.first { it.key == "ward_observer" }.cost)
        assertTrue(items.filter { it.category == "neutral" }.all { it.tier in 1..5 })
        assertTrue(items.filter { it.category != "neutral" }.all { it.tier == 0 })
    }

    @Test
    fun itemTable_blinkDagger() {
        val blink = ItemInfo.items[1]!!
        assertEquals("跳刀", blink.name)
        assertEquals(2250, blink.cost)
        assertEquals("15", blink.cooldown)
        assertEquals("点目标", blink.behavior)
        assertTrue(blink.desc.contains("最远1200距离"))
        assertTrue(blink.desc.contains("3秒内无法使用"))
        assertFalse(Regex("%[a-z_]+%", RegexOption.IGNORE_CASE).containsMatchIn(blink.desc))
        assertTrue(blink.lore.isNotEmpty())
        assertTrue(blink.late)
    }

    @Test
    fun itemTable_buildsComeFromTheComponentsOfOtherItems() {
        val blink = ItemInfo.items[1]!!
        assertEquals(3, blink.builds.size)
        assertTrue(blink.builds.map { ItemInfo.items[it]?.name }.toString(), blink.builds.all { ItemInfo.items[it]?.category == "upgrade" })
    }

    @Test
    fun itemTable_aghanimsScepterComponentsAndStatRows() {
        val aghs = ItemInfo.items[108]!!
        assertEquals("A杖", aghs.name)
        assertEquals(4, aghs.components.size)
        assertTrue(aghs.components.all { ItemInfo.items.containsKey(it) })
        assertTrue(aghs.values.toString(), aghs.values.any { it.header == "全属性" && it.values.joinToString() == "+10" })
        assertTrue(aghs.values.toString(), aghs.values.any { it.header == "生命值" && it.values.joinToString() == "+175" })
        assertEquals(4200, aghs.cost)
    }

    @Test
    fun itemTable_bladesOfAttackIsPlus9Damage() {
        val blades = ItemInfo.items[2]!!
        assertEquals(1, blades.values.size)
        assertEquals("攻击力", blades.values[0].header)
        assertEquals("+9", blades.values[0].values.joinToString())
    }

    @Test
    fun itemTable_everyComponentAndBuildIdExists() {
        assertTrue(items.all { it.components.all { id -> ItemInfo.items.containsKey(id) } && it.builds.all { id -> ItemInfo.items.containsKey(id) } })
    }

    @Test
    fun itemTable_neutralItemsExistForEveryTier() {
        val tiers = items.filter { it.category == "neutral" }.map { it.tier }.distinct().sorted()
        assertEquals(listOf(1, 2, 3, 4), tiers)
        assertTrue(tiers.all { t -> items.count { it.tier == t } >= 10 })
        // 已移除旧物品不再混入物品资料库
        val removed = setOf("necronomicon", "necronomicon_2", "necronomicon_3", "stout_shield", "wraith_pact", "diffusal_blade_2", "trident", "courier", "flying_courier")
        assertTrue(items.none { it.key in removed })
        // 红杖 5 级描述取对应等级（800 伤害），绿杖描述无多余负号
        assertTrue(ItemInfo.items[204]!!.desc.contains("伤害：800"))
        assertFalse(ItemInfo.items[37]!!.desc.contains("增加-30%"))
    }

    @Test
    fun itemCatalog_groupsBasicUpgradeAndNeutral() {
        val groups = ItemCatalog.groups
        assertEquals(listOf("basic", "upgrade", "neutral"), groups.map { it.key })
        assertEquals(listOf("基础物品", "升级物品", "中立物品"), groups.map { it.label })
        assertEquals("consumable,component,secret", groups[0].sections.joinToString(",") { it.key })
        assertTrue(groups[1].sections[0].items.size >= 115)
        val tiers = items.filter { it.category == "neutral" }.map { it.tier }.distinct().sorted()
        assertEquals(tiers.size, groups[2].sections.size)
        assertTrue(groups.all { g -> g.sections.all { it.items.isNotEmpty() } })
        // 区块内按价格排序（价格相同按编号）
        assertTrue(groups.all { g -> g.sections.all { s -> s.items.zipWithNext().all { (a, b) -> a.cost < b.cost || (a.cost == b.cost && a.id < b.id) } } })
        assertEquals(248, groups.sumOf { g -> g.sections.sumOf { it.items.size } })
        assertEquals("前期", ItemCatalog.suggestLabel(ItemInfo.items[36]!!))
        assertEquals("后期", ItemCatalog.suggestLabel(ItemInfo.items[1]!!))
        assertEquals("出门", ItemCatalog.suggestLabel(ItemInfo.items[16]!!))
        // 搜索：中文名 / 英文名，不区分大小写
        val blink = ItemCatalog.search(items, "BLINK").map { it.id }
        assertTrue(blink.containsAll(listOf(1, 600, 603, 604)))
        assertFalse(blink.contains(2))
        assertTrue(ItemCatalog.search(items, "跳刀").any { it.id == 1 })
        assertEquals(items.size, ItemCatalog.search(items, "  ").size)
        assertEquals(0, ItemCatalog.search(items, "zzzz").size)
        assertEquals(121, ItemCatalog.itemsOfGroup("upgrade").size)
        assertEquals(48, ItemCatalog.itemsOfGroup("neutral").size)
        assertEquals(248, ItemCatalog.groups.sumOf { ItemCatalog.itemsOfGroup(it.key).size })
        // A 杖 = 精气球 1200 + 魔力杖 1000 + 食人魔斧 1000 + 欢欣刃 1000
        assertEquals(4200, ItemCatalog.componentTotal(ItemInfo.items[108]!!))
        assertEquals(0, ItemCatalog.componentTotal(ItemInfo.items[2]!!))
    }

    // ==================== 段位徽章 ====================

    @Test
    fun rankMedal_tierStarsAndLabel() {
        // 74 = 超凡 IV → rank_7 + 4 颗星
        assertEquals(7, DotaMeta.rankMedalTier(74))
        assertEquals(4, DotaMeta.rankMedalStars(74))
        assertEquals("超凡 IV", DotaMeta.rankMedalLabel(74))
        // 未定级不显示徽章
        assertNull(DotaMeta.rankMedalTier(9))
        assertNull(DotaMeta.rankMedalTier(null))
        assertNull(DotaMeta.rankMedalTier(0))
        assertEquals(0, DotaMeta.rankMedalStars(9))
        assertEquals("", DotaMeta.rankMedalLabel(9))
        // 冠绝（80+）：没有星，显示名次；超过 8 阶也按 8 算
        assertEquals(8, DotaMeta.rankMedalTier(80))
        assertEquals(8, DotaMeta.rankMedalTier(85))
        assertEquals(0, DotaMeta.rankMedalStars(80))
        assertEquals(0, DotaMeta.rankMedalStars(85))
        assertEquals("冠绝 #123", DotaMeta.rankMedalLabel(80, 123))
        assertEquals("冠绝", DotaMeta.rankMedalLabel(80, null))
        assertEquals("冠绝", DotaMeta.rankMedalLabel(80, 0))
        // 冠绝高阶徽章后缀：仅冠绝且名次 > 0 时区分 b（11~100）/ c（1~10）
        assertEquals("", DotaMeta.rankMedalVariant(80, null))
        assertEquals("", DotaMeta.rankMedalVariant(80, 0))
        assertEquals("", DotaMeta.rankMedalVariant(80, 101))
        assertEquals("b", DotaMeta.rankMedalVariant(80, 100))
        assertEquals("b", DotaMeta.rankMedalVariant(80, 11))
        assertEquals("c", DotaMeta.rankMedalVariant(80, 10))
        assertEquals("c", DotaMeta.rankMedalVariant(80, 1))
        assertEquals("", DotaMeta.rankMedalVariant(74, 3))
        // 旧赛季可能出现超过 5 星的记录，星数夹到 5
        assertEquals(5, DotaMeta.rankMedalStars(76))
        assertEquals(5, DotaMeta.rankMedalStars(77))
        // 其它阶：1 星 ~ 5 星
        assertEquals(1, DotaMeta.rankMedalTier(10))
        assertEquals(0, DotaMeta.rankMedalStars(10))
        assertEquals("先锋", DotaMeta.rankMedalLabel(10))
        assertEquals("卫士 V", DotaMeta.rankMedalLabel(25))
        assertEquals(5, DotaMeta.rankMedalStars(25))
        assertEquals("中军 II", DotaMeta.rankMedalLabel(32))
    }
}
