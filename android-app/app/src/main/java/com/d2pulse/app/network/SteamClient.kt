package com.d2pulse.app.network

import com.d2pulse.app.domain.SteamInventory
import com.d2pulse.app.domain.SteamItems
import com.d2pulse.app.domain.arr
import com.d2pulse.app.domain.asObjectOrNull
import com.d2pulse.app.domain.numOrNull
import com.d2pulse.app.domain.obj
import com.d2pulse.app.domain.strOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Steam 物品库存（Dota 2 饰品）。Steam 已经不允许匿名读取库存，只能用用户自己的 Steam Web API Key：
 *   IEconItems_570/GetPlayerItems  -> 背包里的每件物品（只有 defindex / classid，没有名字和图标）
 *   ISteamEconomy/GetAssetClassInfo -> 按 classid 批量取名字 / 图标 / 类型 / 品质 / 英雄标签
 * Key 只能查看它自己所属账号的库存（status 15 = 不是自己的号）。规则和服务端 services/steam.js 一致。
 *
 * - Key 只存在本机（LocalStore 的设置里），请求地址里带着它发给 Steam，别处不去；缓存键只用 Key 的 SHA256 前 16 位 —— Key 本身不落盘。
 * - 库存（GetPlayerItems 的原始响应）缓存 10 分钟；class 信息（GetAssetClassInfo，每批 100 个）缓存 7 天；
 *   都是内存 → 磁盘 → 网络，只有网络不通时才退回磁盘上的旧数据（Key 无效之类的错误不拿旧数据遮掩）。
 * - result.status：1 = 成功；15 = 这个 Key 无权查看该账号；其它 = 失败。失败的响应不缓存。
 */
class SteamClient(cacheDir: File? = null) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    // cacheDir 为 null 时只有内存缓存（单元测试用）
    private val cache = ApiCache(cacheDir, json)

    // 服务端 fetch 的超时是 20 秒：连接、读、整次调用都按它限时
    private val http = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()

    /** 错误码和服务端的 statusCode 一致：400 = 输入 / Key 的问题，403 = 无权查看，502 = Steam 那边的问题 */

    /**
     * 整个库存。apiKey 是用户自己的 Steam Web API Key，accountId 是 32 位游戏 ID。
     * force = true（下拉刷新）时跳过缓存重新请求。
     */
    suspend fun getInventory(apiKey: String, accountId: String, force: Boolean = false): SteamInventory {
        if (!SteamItems.looksLikeSteamKey(apiKey)) throw HttpException(400, "请先填写 Steam Web API Key")
        val steamId64 = SteamItems.toSteam64(accountId) ?: throw HttpException(400, "账号 ID 格式不对")
        val invKey = "steam:inv:${keyHash(apiKey)}:$steamId64"
        // status 不是 1 的响应不缓存（15 = 这个 Key 只能看自己的号）：交给下面报具体的错，下次也不拿它兜底
        val data = fetch(
            invKey,
            url("IEconItems_570/GetPlayerItems/v1/", mapOf("key" to apiKey, "steamid" to steamId64, "language" to "schinese")),
            ttlMs = INVENTORY_TTL_MS, force = force,
            validate = { it.asObjectOrNull()?.obj("result")?.numOrNull("status") == 1.0 }
        )
        val result = data.asObjectOrNull()?.obj("result")
        val status = result?.numOrNull("status")?.toInt() ?: 0
        if (status == 15) throw HttpException(403, "这个 Key 只能查看它自己所属 Steam 账号的库存")
        if (status != 1) throw HttpException(502, "Steam 没有返回库存（status $status）")
        val rawItems = result?.arr("items") ?: JsonArray(emptyList())
        val slots = result?.numOrNull("num_backpack_slots")?.toInt() ?: 0
        val classIds = rawItems.mapNotNull { it.asObjectOrNull()?.strOrNull("classid") }
        val infos = fetchClassInfo(apiKey, classIds)
        return SteamItems.buildInventory(accountId, steamId64, rawItems, slots, infos)
    }

    /**
     * 背包里的物品（GetPlayerItems 的原始行）和背包格数。页面用 [getInventory]；单独拿出来是为了和 steam.js 的 fetchPlayerItems 对得上。
     */
    suspend fun fetchPlayerItems(apiKey: String, steamId64: String): Pair<JsonArray, Int> {
        val data = steamGet(
            url("IEconItems_570/GetPlayerItems/v1/", mapOf("key" to apiKey, "steamid" to steamId64, "language" to "schinese"))
        )
        val result = data.asObjectOrNull()?.obj("result")
        val status = result?.numOrNull("status")?.toInt() ?: 0
        if (status == 15) throw HttpException(403, "这个 Key 只能查看它自己所属 Steam 账号的库存")
        if (status != 1) throw HttpException(502, "Steam 没有返回库存（status $status）")
        return (result?.arr("items") ?: JsonArray(emptyList())) to (result?.numOrNull("num_backpack_slots")?.toInt() ?: 0)
    }

    /** classid -> 名字 / 图标 / 类型 / 品质 / 英雄（每批 100 个，缓存 7 天）。缓存键 = Key 的哈希 + 这一批 classid 的哈希 */
    suspend fun fetchClassInfo(apiKey: String, classIds: List<String>): Map<String, JsonObject> {
        val ids = classIds.filter { it.isNotBlank() }.distinct()
        val out = HashMap<String, JsonObject>()
        var start = 0
        while (start < ids.size) {
            val batch = ids.subList(start, minOf(start + CLASS_BATCH, ids.size))
            val query = LinkedHashMap<String, String>()
            query["key"] = apiKey
            query["appid"] = "570"
            query["language"] = "schinese"
            query["class_count"] = batch.size.toString()
            batch.forEachIndexed { k, id -> query["classid$k"] = id }
            val cacheKey = "steam:class:${keyHash(apiKey)}:${digest(batch.joinToString(","), 12)}"
            val data = fetch(cacheKey, url("ISteamEconomy/GetAssetClassInfo/v1/", query), ttlMs = CLASS_TTL_MS, force = false)
            out.putAll(SteamItems.parseClassInfo(data.asObjectOrNull()))
            start += CLASS_BATCH
        }
        return out
    }

    // ==================== 内部 ====================

    /**
     * 读接口：新鲜的缓存 → 网络（[validate] 通过才写缓存）；只有网络不通（超时、断网）才退回过期缓存，
     * Key 无效、Steam 报错（[HttpException]）照常抛给页面——否则换了一个错的 Key，页面还会显示上一个 Key 的库存。
     */
    private suspend fun fetch(
        key: String,
        url: String,
        ttlMs: Long,
        force: Boolean,
        validate: (JsonElement) -> Boolean = { true }
    ): JsonElement = withContext(Dispatchers.IO) {
        // force 时缓存只留作"网络不通"的兜底，不直接返回
        val entry = cache.get(key)
        if (!force && entry != null && entry.isFresh()) return@withContext entry.value
        try {
            val value = steamGet(url)
            if (validate(value)) {
                try {
                    cache.put(key, value.toString(), ttlMs)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // 磁盘写不进去只影响下次冷启动
                }
            }
            value
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            entry?.value ?: throw e
        }
    }

    /** Steam Web API 的 GET：401 / 403 = Key 无效；其它非 2xx = Steam 那边的问题；返回的 JSON 解析不了也按 502 报 */
    private fun steamGet(url: String): JsonElement = http.newCall(
        Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .get()
            .build()
    ).execute().use { resp ->
        if (resp.code == 401 || resp.code == 403) {
            throw HttpException(400, "Steam Web API Key 无效，请到 steamcommunity.com/dev/apikey 重新申请")
        }
        if (!resp.isSuccessful) throw HttpException(502, "Steam 接口返回错误 (${resp.code})")
        val text = resp.body?.string().orEmpty()
        try {
            json.parseToJsonElement(text)
        } catch (_: Exception) {
            throw HttpException(502, "Steam 接口返回了无法解析的内容")
        }
    }

    private fun url(path: String, query: Map<String, String>): String {
        val builder = "$STEAM_API/$path".toHttpUrl().newBuilder()
        query.forEach { (k, v) -> builder.addQueryParameter(k, v) }
        return builder.build().toString()
    }

    /** Key 的指纹（缓存键里只放它） */
    private fun keyHash(key: String): String = sha256Hex(key).take(16)

    private fun digest(s: String, length: Int): String = sha256Hex(s).take(length)

    private fun sha256Hex(s: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) sb.append(String.format("%02x", b))
        return sb.toString()
    }

    companion object {
        const val STEAM_API = "https://api.steampowered.com"
        /** 库存缓存 10 分钟 */
        private val INVENTORY_TTL_MS = 10 * 60_000L
        /** class 信息缓存 7 天 */
        private val CLASS_TTL_MS = 7L * 24 * 3600_000
        /** GetAssetClassInfo 一批最多 100 个 classid */
        private const val CLASS_BATCH = 100
    }
}
