package com.d2pulse.app.domain

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/*
 * Steam 物品库存的整理规则（纯函数），和服务端 services/steam.js 一致：
 * - Steam 已经不允许匿名读取库存，只能用用户自己的 Steam Web API Key（Key 只能查看它自己所属账号的库存）；
 * - IEconItems_570/GetPlayerItems → 背包里的每件物品（只有 defindex / classid，没有名字和图标）；
 * - ISteamEconomy/GetAssetClassInfo → 按 classid 批量取名字 / 图标 / 类型 / 品质 / 英雄标签。
 * 网络和缓存在 network/SteamClient.kt；Key 存在本机（LocalStore 的设置里），只发给 Steam。
 */

/** 背包里的一件物品（已整理成界面用的结构） */
data class SteamItem(
    val id: String,
    val classId: String,
    val name: String,
    val type: String,
    /** 品质（Mythical …） */
    val rarity: String,
    /** 品质颜色（6 位十六进制，不带 #）；没有时为空串 */
    val rarityColor: String,
    /** hero 英雄饰品 / courier 信使 / ward 守卫 / other 其它 */
    val category: String,
    val heroId: Int,
    val heroName: String,
    val iconUrl: String,
    val tradable: Boolean,
    val marketable: Boolean,
    /** 同一件物品堆叠的数量 */
    val count: Int
)

/** 整个库存 */
data class SteamInventory(
    val accountId: String,
    val steamId64: String,
    val total: Int,
    /** 背包格数 */
    val slots: Int,
    val byCategory: Map<String, Int>,
    val items: List<SteamItem>,
    /** 取回时间（毫秒） */
    val fetchedAt: Long
)

// ---- JS 语义的小工具（真值 / 取值的定义在 TextUtil.kt 顶部）----

/** JS 的 `String(x || "")`：x 是假值（null / "" / 0 / false）时为 null */
private fun JsonElement?.jsText(): String? = if (jsTruthy()) jsStringOrNull() else null

private fun JsonObject?.jsText(key: String): String? = this?.get(key).jsText()

object SteamItems {
    val CATEGORY_LABELS: Map<String, String> = linkedMapOf("hero" to "英雄饰品", "courier" to "信使", "ward" to "守卫", "other" to "其它")

    /** 列表里分区的顺序 */
    val CATEGORY_ORDER: List<String> = listOf("hero", "courier", "ward", "other")

    const val ICON_BASE = "https://community.cloudflare.steamstatic.com/economy/image/"

    /** 没有品质颜色、或不是 6 位十六进制时的灰色（网页同样只认 6 位） */
    const val DEFAULT_RARITY_COLOR = "86909c"

    private const val STEAM64_BASE = 76561197960265728L
    private const val MAX_UINT32 = 4294967295L

    private val DIGITS_RE = Regex("^[0-9]+$")
    private val KEY_RE = Regex("^[0-9A-Fa-f]{32}$")
    private val HEX6_RE = Regex("^[0-9A-Fa-f]{6}$")
    private val COURIER_RE = Regex("courier|信使", RegexOption.IGNORE_CASE)
    private val WARD_RE = Regex("ward|守卫", RegexOption.IGNORE_CASE)

    /**
     * 32 位账号 ID → Steam64；不是数字或超出范围返回 null。
     * 向量：162160167 → 76561198122425895；"abc" / "0" / "" → null
     */
    fun toSteam64(accountId: Any?): String? {
        val s = accountId?.toString().orEmpty().trim()
        if (!DIGITS_RE.matches(s)) return null
        // 10 位以上的数一定 ≥ 4294967295：先按长度挡掉，免得 toLongOrNull 溢出成 null 之后分不清原因
        if (s.length > 10) return null
        val id = s.toLongOrNull() ?: return null
        if (id <= 0L || id >= MAX_UINT32) return null
        return (id + STEAM64_BASE).toString()
    }

    /** Key 是否像样（Steam 发的是 32 位十六进制） */
    fun looksLikeSteamKey(key: String?): Boolean = KEY_RE.matches(key.orEmpty().trim())

    /** 界面上显示的 Key：前 4 位…后 4 位（和网页 / 服务端的 steamKeyMask 一致）；没填时为空串 */
    fun keyMask(key: String): String = if (key.isEmpty()) "" else key.take(4) + "…" + key.takeLast(4)

    /** GetAssetClassInfo 的响应：classid → 条目 */
    fun parseClassInfo(data: JsonObject?): Map<String, JsonObject> {
        val out = HashMap<String, JsonObject>()
        for (v in data?.obj("result").orEmpty().values) {
            val entry = v as? JsonObject ?: continue
            val classId = entry.strOrNull("classid")?.takeIf { it.isNotEmpty() } ?: continue
            out[classId] = entry
        }
        return out
    }

    /**
     * 一件库存物品 + 它的 class 信息 → 界面用的结构。
     * 向量（unit-test-steam.mjs）：classid 1049034736，name "Inscribed …"，type Belt，品质 Mythical / 8847ff，
     * 标签 hero npc_dota_hero_axe → heroId 2、heroName 斧王、category hero、可交易可出售；type "Courier" → courier，"Ward" → ward，
     * "HUD Skin" → other；没有 class 信息 → name "物品 #?"、图标为空
     */
    fun shapeItem(raw: JsonObject?, info: JsonObject?): SteamItem {
        val r = raw ?: JsonObject(emptyMap())
        val tags = info?.arr("tags").orEmpty().mapNotNull { it as? JsonObject }
        val heroTag = tags.firstOrNull { it.strOrNull("category") == "hero" && it.jsText("internal_name") != null }
        val heroId = heroTag?.let { DotaMeta.heroIdForKey(it.strOrNull("internal_name").orEmpty()) } ?: 0
        val rarityDesc = info?.arr("descriptions").orEmpty().mapNotNull { it as? JsonObject }.firstOrNull { it.strOrNull("type") == "Rarity" }
        val type = info.jsText("type") ?: r.jsText("type") ?: ""
        // 有英雄标签的先是英雄饰品，再看类型里有没有信使 / 守卫，其余都算"其它"
        val category = when {
            heroId != 0 -> "hero"
            COURIER_RE.containsMatchIn(type) -> "courier"
            WARD_RE.containsMatchIn(type) -> "ward"
            else -> "other"
        }
        return SteamItem(
            id = r["id"].jsStringOrNull() ?: "undefined",
            classId = r.jsText("classid") ?: info.jsText("classid") ?: "",
            name = info.jsText("name") ?: info.jsText("market_hash_name") ?: "物品 #${r.jsText("defindex") ?: "?"}",
            type = type,
            rarity = rarityDesc.jsText("value") ?: r.jsText("rarity") ?: "",
            rarityColor = rarityDesc.jsText("color") ?: "",
            category = category,
            heroId = heroId,
            heroName = DotaMeta.knownHero(heroId)?.name ?: heroTag.jsText("localized_tag_name") ?: "",
            iconUrl = info.jsText("icon_url")?.let { ICON_BASE + it } ?: "",
            // Steam 给的是 0 / 1：JS 的 Boolean(1) 为真、Boolean(0) 为假
            tradable = info?.get("tradable").jsTruthy(),
            marketable = info?.get("marketable").jsTruthy(),
            count = jsNum(r["quantity"]).takeIf { it != 0.0 }?.toInt() ?: 1
        )
    }

    /** 整个库存：原始物品 + class 信息 → 结构化，并按分类计数 */
    fun buildInventory(
        accountId: String,
        steamId64: String,
        rawItems: JsonArray?,
        slots: Int,
        infos: Map<String, JsonObject>,
        fetchedAt: Long = System.currentTimeMillis()
    ): SteamInventory {
        val items = rawItems.orEmpty().mapNotNull { it as? JsonObject }
            .map { shapeItem(it, infos[it.strOrNull("classid").orEmpty()]) }
        val byCategory = HashMap<String, Int>()
        for (it in items) byCategory[it.category] = (byCategory[it.category] ?: 0) + 1
        return SteamInventory(accountId, steamId64, items.size, slots, byCategory, items, fetchedAt)
    }

    /** 品质颜色条的颜色：6 位十六进制才认，否则用默认灰 */
    fun displayColor(hex: String): String = if (HEX6_RE.matches(hex)) hex else DEFAULT_RARITY_COLOR

    /** 颜色条用的 ARGB：[displayColor] 前面补上不透明 */
    fun displayColorArgb(hex: String): Long = 0xFF000000L or displayColor(hex).toLong(16)
}
