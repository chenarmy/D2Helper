package com.d2pulse.app

import com.d2pulse.app.domain.SteamItems
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Steam 物品库存的整理规则：服务端 steam.js 是准绳，期望值逐条对应 d2h-work/unit-test-steam.mjs 的 helper 部分
 * （接口部分的错误路径在 network/SteamClient 里，这里没有真实 Key，不测）。
 */
class SteamItemsTest {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private fun obj(s: String): JsonObject = json.parseToJsonElement(s).jsonObject

    @Test
    fun toSteam64_turnsA32BitIdIntoThe64BitOne() {
        // JS 用 BigInt：76561197960265728 + 162160167
        assertEquals("76561198122425895", SteamItems.toSteam64("162160167"))
        assertEquals("76561198122425895", SteamItems.toSteam64(162160167))
        assertEquals("76561198122425895", SteamItems.toSteam64(" 162160167 "))
        assertEquals("76561197960265729", SteamItems.toSteam64(1))
        assertEquals("76561202255233022", SteamItems.toSteam64(4294967294L.toString()))
    }

    @Test
    fun toSteam64_rejectsJunk() {
        assertNull(SteamItems.toSteam64("abc"))
        assertNull(SteamItems.toSteam64("0"))
        assertNull(SteamItems.toSteam64(""))
        assertNull(SteamItems.toSteam64(null))
        assertNull(SteamItems.toSteam64("76561198122425895"))
        assertNull(SteamItems.toSteam64("4294967295"))
        assertNull(SteamItems.toSteam64("-5"))
        assertNull(SteamItems.toSteam64("162160167.0"))
    }

    @Test
    fun looksLikeSteamKey_acceptsExactly32HexCharacters() {
        assertTrue(SteamItems.looksLikeSteamKey("0123456789ABCDEF0123456789abcdef"))
        assertTrue(SteamItems.looksLikeSteamKey(" 0123456789ABCDEF0123456789abcdef "))
        assertFalse(SteamItems.looksLikeSteamKey("abc"))
        assertFalse(SteamItems.looksLikeSteamKey(""))
        assertFalse(SteamItems.looksLikeSteamKey(null))
        // 33 位 / 31 位都不行
        assertFalse(SteamItems.looksLikeSteamKey("0123456789ABCDEF0123456789abcdef0"))
        assertFalse(SteamItems.looksLikeSteamKey("0123456789ABCDEF0123456789abcde"))
        assertFalse(SteamItems.looksLikeSteamKey("0123456789ABCDEF0123456789abcdegg"))
    }

    @Test
    fun keyMask_showsOnlyBothEnds() {
        assertEquals("0123…cdef", SteamItems.keyMask("0123456789ABCDEF0123456789abcdef"))
        assertEquals("", SteamItems.keyMask(""))
    }

    @Test
    fun shapeItem_nameRarityHeroIconAndCategory() {
        val info = obj(
            """{"classid":"1049034736","name":"Inscribed 龙寂宝藏","type":"Belt",
                "icon_url":"fWFc82js0fmoRAP-qOIPu5THSWqfSmTELLqc7yw4kViVumZgH9D8ajbWiD0ma7H0VY7w8w8w8w8",
                "tradable":1,"marketable":1,
                "descriptions":[{"type":"Rarity","value":"Mythical","color":"8847ff"}],
                "tags":[{"category":"hero","internal_name":"npc_dota_hero_axe","localized_tag_name":"斧王"}]}"""
        )
        val it = SteamItems.shapeItem(obj("""{"id":"123","classid":"1049034736","defindex":5,"quantity":1}"""), info)
        assertEquals("Inscribed 龙寂宝藏", it.name)
        assertEquals("Mythical", it.rarity)
        assertEquals("8847ff", it.rarityColor)
        assertEquals("斧王", it.heroName)
        assertEquals(2, it.heroId)
        assertEquals("hero", it.category)
        assertTrue(it.iconUrl.startsWith("https://community.cloudflare.steamstatic.com/economy/image/"))
        assertEquals(SteamItems.ICON_BASE + "fWFc82js0fmoRAP-qOIPu5THSWqfSmTELLqc7yw4kViVumZgH9D8ajbWiD0ma7H0VY7w8w8w8w8", it.iconUrl)
        assertTrue(it.tradable)
        assertTrue(it.marketable)
        assertEquals("123", it.id)
        assertEquals("1049034736", it.classId)
        assertEquals("Belt", it.type)
        assertEquals(1, it.count)
    }

    @Test
    fun shapeItem_couriersWardsOthersAndMissingIcons() {
        val courier = SteamItems.shapeItem(obj("""{"id":"9","classid":"c1"}"""), obj("""{"classid":"c1","name":"小信使","type":"Courier","icon_url":""}"""))
        assertEquals("courier", courier.category)
        assertEquals("", courier.iconUrl)
        assertFalse(courier.tradable)
        assertFalse(courier.marketable)
        assertEquals("c1", courier.classId)
        assertEquals("ward", SteamItems.shapeItem(obj("""{"id":"1","classid":"w"}"""), obj("""{"classid":"w","type":"Ward"}""")).category)
        assertEquals("other", SteamItems.shapeItem(obj("""{"id":"2","classid":"x"}"""), obj("""{"classid":"x","type":"HUD Skin"}""")).category)
        // 分类只看 type（不看名字）：中文的类型名也认
        assertEquals("courier", SteamItems.shapeItem(obj("""{"id":"2","classid":"x"}"""), obj("""{"classid":"x","name":"某件东西","type":"飞行信使"}""")).category)
        assertEquals("ward", SteamItems.shapeItem(obj("""{"id":"2","classid":"x"}"""), obj("""{"classid":"x","name":"某件东西","type":"真视守卫"}""")).category)
        // 没有类型（名字叫信使也不算）
        assertEquals("other", SteamItems.shapeItem(obj("""{"id":"2","classid":"x"}"""), obj("""{"classid":"x","name":"信使","type":"Other"}""")).category)
        assertEquals("物品 #?", SteamItems.shapeItem(obj("""{"id":"3","classid":"nope"}"""), null).name)
        // class 信息里没有品质：颜色为空（界面用默认灰），名字退回 market_hash_name / defindex
        val plain = SteamItems.shapeItem(obj("""{"id":"7","classid":"k","defindex":5}"""), obj("""{"classid":"k","market_hash_name":"Market Name","tradable":0,"marketable":0}"""))
        assertEquals("Market Name", plain.name)
        assertEquals("", plain.rarityColor)
        assertEquals("other", plain.category)
        assertFalse(plain.tradable)
        assertEquals("k", plain.classId)
        assertEquals("物品 #5", SteamItems.shapeItem(obj("""{"id":"7","classid":"k","defindex":5}"""), null).name)
        // defindex 为 0 / 缺失时写 ?
        assertEquals("物品 #?", SteamItems.shapeItem(obj("""{"id":"7","classid":"k","defindex":0}"""), null).name)
        // 数量：0 / 没有按 1 算；数字字符串也认
        assertEquals(3, SteamItems.shapeItem(obj("""{"id":"7","classid":"k","quantity":"3"}"""), null).count)
        assertEquals(1, SteamItems.shapeItem(obj("""{"id":"7","classid":"k","quantity":0}"""), null).count)
    }

    @Test
    fun categoryLabels_areInDisplayOrder() {
        assertEquals("hero,courier,ward,other", SteamItems.CATEGORY_LABELS.keys.joinToString(","))
        assertEquals(listOf("hero", "courier", "ward", "other"), SteamItems.CATEGORY_ORDER)
        assertEquals("英雄饰品", SteamItems.CATEGORY_LABELS["hero"])
    }

    @Test
    fun parseAndBuild_inventoryCountsByCategory() {
        val classInfo = obj(
            """{"result":{"success":1,"1049034736":{"classid":"1049034736","name":"Inscribed 龙寂宝藏","type":"Belt","tradable":1,"marketable":1,
                   "tags":[{"category":"hero","internal_name":"npc_dota_hero_axe","localized_tag_name":"斧王"}]},
                 "c1":{"classid":"c1","name":"小信使","type":"Courier","icon_url":""}}}"""
        )
        val infos = SteamItems.parseClassInfo(classInfo)
        assertEquals(setOf("1049034736", "c1"), infos.keys)
        assertTrue(SteamItems.parseClassInfo(null).isEmpty())
        val raw = JsonArray(
            listOf(
                obj("""{"id":"1","classid":"1049034736","defindex":5}"""),
                obj("""{"id":"2","classid":"1049034736","defindex":5}"""),
                obj("""{"id":"3","classid":"c1"}"""),
                obj("""{"id":"4","classid":"missing"}""")
            )
        )
        val inv = SteamItems.buildInventory("162160167", "76561198122425895", raw, slots = 108, infos, fetchedAt = 123L)
        assertEquals("162160167", inv.accountId)
        assertEquals("76561198122425895", inv.steamId64)
        assertEquals(4, inv.total)
        assertEquals(108, inv.slots)
        assertEquals(123L, inv.fetchedAt)
        assertEquals(mapOf("hero" to 2, "courier" to 1, "other" to 1), inv.byCategory)
        assertEquals("斧王", inv.items[0].heroName)
        assertEquals("物品 #?", inv.items[3].name)
        assertTrue(SteamItems.buildInventory("1", "2", null, 0, emptyMap()).items.isEmpty())
    }

    @Test
    fun displayColor_onlyTrustsSixHexDigits() {
        assertEquals("8847ff", SteamItems.displayColor("8847ff"))
        assertEquals(SteamItems.DEFAULT_RARITY_COLOR, SteamItems.displayColor(""))
        assertEquals(SteamItems.DEFAULT_RARITY_COLOR, SteamItems.displayColor("8847f"))
        assertEquals(SteamItems.DEFAULT_RARITY_COLOR, SteamItems.displayColor("#8847ff"))
        assertEquals(SteamItems.DEFAULT_RARITY_COLOR, SteamItems.displayColor("zzzzzz"))
        assertEquals(0xFF8847FFL, SteamItems.displayColorArgb("8847ff"))
        assertEquals(0xFF86909CL, SteamItems.displayColorArgb(""))
    }

    /** class 信息里偶尔用数字给 classid / tradable / quantity：按 JS 的 String() / Boolean() 读 */
    @Test
    fun shapeItem_readsNumbersLikeJsDoes() {
        val info = buildJsonObject {
            put("classid", 1049034736)
            put("name", "Numbered")
            put("type", "Belt")
            put("tradable", 1)
            put("marketable", 0)
            put("tags", JsonArray(listOf(buildJsonObject { put("category", "hero"); put("internal_name", "npc_dota_hero_axe") })))
        }
        val it = SteamItems.shapeItem(buildJsonObject { put("id", 55L); put("classid", 1049034736); put("quantity", 2) }, info)
        assertEquals("55", it.id)
        assertEquals("1049034736", it.classId)
        assertEquals("Numbered", it.name)
        assertTrue(it.tradable)
        assertFalse(it.marketable)
        assertEquals(2, it.count)
        assertEquals("斧王", it.heroName)
    }
}
