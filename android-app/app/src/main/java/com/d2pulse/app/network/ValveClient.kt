package com.d2pulse.app.network

import com.d2pulse.app.domain.asArrayOrNull
import com.d2pulse.app.domain.asObjectOrNull
import com.d2pulse.app.domain.arr
import com.d2pulse.app.domain.numOrNull
import com.d2pulse.app.domain.obj
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Valve 官方数据接口（www.dota2.com/datafeed）：英雄的中文资料（基础属性 / 技能 / 天赋 / 背景）和补丁改动说明。
 *
 * 缓存和 [OpenDotaClient] 一样走 [ApiCache]（内存 + 磁盘）：新鲜 → 过期（先返回旧数据、后台刷新一次）→ 网络；
 * 网络失败再退回过期缓存。只是过期时间更长：英雄资料 7 天、补丁说明 1 天，磁盘上 45 天内的数据都能兜底。
 *
 * 这些数据都是"锦上添花"：拿不到时各方法返回 null，页面用 OpenDota 的英文资料兜底，不弹错误。
 * Valve 出错时也是 200，只是 result.status 不是成功值（成功是 1 或没有这个字段；8 = 没有这份数据，15 = 无权访问）。
 */
class ValveClient(cacheDir: File? = null) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    // cacheDir 为 null 时只有内存缓存（单元测试用）
    private val cache = ApiCache(cacheDir, json)

    // 补丁说明一次 200 KB，慢网络下要多等一会儿：按整次调用限时
    private val clients = ConcurrentHashMap<Long, OkHttpClient>()

    private fun httpFor(timeoutMs: Long): OkHttpClient = clients.getOrPut(timeoutMs) {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .build()
    }

    // 后台刷新跑在客户端自己的作用域里：页面退出不打断请求，结果照样进缓存，下次打开直接可用
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inflight = ConcurrentHashMap<String, Deferred<JsonElement>>()

    /** 一个英雄的完整资料（简体中文）：herodata 里的 heroes[0]。没有这份数据、或网络不通且没有缓存时为 null */
    suspend fun heroData(heroId: Int): JsonObject? {
        val data = cachedJson("valve:herodata:$heroId", "$BASE/herodata?language=schinese&hero_id=$heroId", TTL_LONG) ?: return null
        return data.asObjectOrNull()?.obj("result")?.obj("data")?.arr("heroes")?.firstOrNull().asObjectOrNull()
    }

    /** 全部英雄的中文名（内置表没有的新英雄用） */
    suspend fun heroListZh(): JsonArray {
        val data = cachedJson("valve:herolist", "$BASE/herolist?language=schinese", TTL_LONG)
        return data.asObjectOrNull()?.obj("result")?.obj("data")?.arr("heroes") ?: JsonArray(emptyList())
    }

    /** 全部物品的中文名 / 神杖等级等基础信息 */
    suspend fun itemListZh(): JsonArray {
        val data = cachedJson("valve:itemlist", "$BASE/itemlist?language=schinese", TTL_LONG)
        return data.asObjectOrNull()?.obj("result")?.obj("data")?.arr("itemabilities") ?: JsonArray(emptyList())
    }

    /** 全部补丁版本（旧 → 新）；拿不到（离线且没有缓存）时为 null */
    suspend fun patchList(): JsonArray? =
        cachedJson("valve:patchnoteslist", "$BASE/patchnoteslist?language=schinese", TTL_DAY)?.asObjectOrNull()?.arr("patches")

    /** 某个补丁的改动说明（简体中文）；拿不到时为 null */
    suspend fun patchNotes(version: String): JsonObject? = cachedJson(
        "valve:patchnotes:$version",
        "$BASE/patchnotes?version=${URLEncoder.encode(version, "UTF-8")}&language=schinese",
        TTL_DAY,
        timeoutMs = 40_000L
    )?.asObjectOrNull()

    /**
     * 带缓存的 Valve 数据接口请求。
     * ttlMs：视为新鲜的时间；磁盘上过了 ttlMs 的数据仍可兜底（先返回旧的，同时后台刷新）。
     */
    private suspend fun cachedJson(key: String, url: String, ttlMs: Long, timeoutMs: Long = 20_000L): JsonElement? {
        val cached = cache.get(key)
        val now = System.currentTimeMillis()
        if (cached != null) {
            if (cached.isFresh(now)) return cached.value
            if (now - cached.savedAt < MAX_STALE_MS) {
                refresh(key, url, ttlMs, timeoutMs)
                return cached.value
            }
        }
        inflight[url]?.let { return tryOrNull { it.await() } }
        return tryOrNull { fetch(key, url, ttlMs, timeoutMs) }
    }

    private fun refresh(key: String, url: String, ttlMs: Long, timeoutMs: Long): Deferred<JsonElement> {
        val task = inflight.computeIfAbsent(url) { scope.async { fetch(key, url, ttlMs, timeoutMs) } }
        task.invokeOnCompletion { inflight.remove(url, task) }
        return task
    }

    private suspend fun fetch(key: String, url: String, ttlMs: Long, timeoutMs: Long): JsonElement = withContext(Dispatchers.IO) {
        httpFor(timeoutMs).newCall(
            Request.Builder()
                .url(url)
                .header("Accept", "application/json, text/plain, */*")
                .header("Accept-Language", "zh-CN,zh;q=0.9")
                .header("User-Agent", USER_AGENT)
                .header("Referer", "https://www.dota2.com/heroes/")
                .get()
                .build()
        ).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw HttpException(if (resp.code >= 500) 502 else resp.code, "Valve 数据接口返回错误 (${resp.code})")
            }
            val text = resp.body?.string().orEmpty()
            val value = json.parseToJsonElement(text)
            val status = value.asObjectOrNull()?.obj("result")?.get("status").numOrNull() ?: 1.0
            if (status != 0.0 && status != 1.0) {
                throw HttpException(404, "Valve 数据接口没有这份数据 (status ${status.toInt()})")
            }
            try {
                cache.put(key, text, ttlMs)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // 磁盘写不进去只影响下次冷启动
            }
            value
        }
    }

    private suspend fun <T> tryOrNull(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    companion object {
        const val BASE = "https://www.dota2.com/datafeed"
        private const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36"
        /** 英雄资料 / 物品列表：7 天 */
        private val TTL_LONG = 7L * 24 * 3600_000
        /** 补丁列表 / 补丁说明：1 天 */
        private val TTL_DAY = 24L * 3600_000
        private val MAX_STALE_MS = 45L * 24 * 3600_000
    }
}
