package com.d2pulse.app.network

import com.d2pulse.app.domain.DotaMeta
import com.d2pulse.app.domain.Esports
import com.d2pulse.app.domain.MmrEstimator
import com.d2pulse.app.domain.ProSceneBuilder
import com.d2pulse.app.domain.ProSceneSnapshot
import com.d2pulse.app.domain.RankTrendBuilder
import com.d2pulse.app.domain.EventReport
import com.d2pulse.app.domain.Reports
import com.d2pulse.app.domain.WeeklyReport
import com.d2pulse.app.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.roundToInt

/** 接口返回了错误状态码。[message] 是可以直接展示给用户的中文说明 */
class HttpException(val code: Int, message: String) : RuntimeException(message)

/**
 * 一次加载里数据的"新鲜程度"，页面据此在顶部给出提示：
 * - [Stale]：先返回了过期缓存，正在后台刷新；
 * - [Refreshed]：返回的是最新数据（或后台刷新成功）；
 * - [RefreshFailed]：后台刷新失败，页面仍在显示旧数据。
 * ageMs = 这份数据是多久以前保存的。
 */
sealed interface LoadStatus {
    data class Stale(val ageMs: Long) : LoadStatus
    data object Refreshed : LoadStatus
    data class RefreshFailed(val ageMs: Long) : LoadStatus
}

class OpenDotaClient(
    private val baseUrlProvider: () -> String,
    private val apiKeyProvider: () -> String,
    cacheDir: File? = null
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    // /proPlayers 约 5 MB、/leagues 约 1 MB，慢网络下 15 秒读不完：只有这两个接口用更长的读超时
    private val slowClient by lazy { client.newBuilder().readTimeout(60, TimeUnit.SECONDS).build() }
    private fun httpFor(url: String) = if (url.contains("/proPlayers") || url.contains("/leagues")) slowClient else client

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    // cacheDir 为 null 时只有内存缓存（单元测试用）；App 内传入后接口响应落盘，杀进程也不丢
    private val cache = ApiCache(cacheDir, json)

    /** 一次页面加载的上下文：allowStale=true 时允许直接用过期缓存，由调用方随后后台刷新 */
    class LoadScope internal constructor(val allowStale: Boolean) {
        @Volatile
        var usedStale = false

        /** 网络失败后退回了过期缓存（没有发起后台刷新的那种） */
        @Volatile
        var usedFallback = false

        /** 用到的过期缓存里最早的一份保存于何时（毫秒时间戳），没用到过期缓存时为 0 */
        @Volatile
        var oldestSavedAt = 0L

        /** 本次加载中真正从网络取到数据的次数 */
        @Volatile
        var fetched = 0

        fun markStale(savedAt: Long) {
            usedStale = true
            oldestSavedAt = if (oldestSavedAt == 0L) savedAt else minOf(oldestSavedAt, savedAt)
        }

        fun ageMs(now: Long = System.currentTimeMillis()): Long = if (oldestSavedAt == 0L) 0L else (now - oldestSavedAt).coerceAtLeast(0L)
    }

    // 网络请求放在客户端自己的作用域里：页面退出不打断请求，结果照样进缓存，下次打开直接可用
    private val fetchScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inflight = ConcurrentHashMap<String, Deferred<JsonElement>>()

    private fun buildUrl(path: String, query: Map<String, String> = emptyMap()): String {
        val rawBase = baseUrlProvider().trim().trimEnd('/').ifBlank { "https://api.opendota.com/api" }
        val urlBuilder = "$rawBase$path".toHttpUrlOrNull()?.newBuilder()
            ?: throw IllegalArgumentException("无效的 API 地址: $rawBase")
        query.forEach { (k, v) -> if (v.isNotBlank()) urlBuilder.addQueryParameter(k, v) }
        val key = apiKeyProvider().trim()
        if (key.isNotBlank()) urlBuilder.addQueryParameter("api_key", key)
        return urlBuilder.build().toString()
    }

    // 是否为单场对局详情（/matches/{id}），区别于 /players/{id}/matches 列表
    private fun isMatchDetail(url: String): Boolean {
        val segments = url.toHttpUrlOrNull()?.pathSegments ?: return false
        return segments.size >= 2 && segments[segments.size - 2] == "matches"
    }

    // 某个路径名下所有接口的缓存键前缀。配置了 api_key 时各接口地址的查询参数不同（api_key 排在最后），
    // 所以去掉查询参数、只留到路径为止，才能匹配到该路径下的全部接口
    private fun urlPrefix(path: String): String =
        buildUrl(path).toHttpUrlOrNull()?.newBuilder()?.query(null)?.build()?.toString() ?: buildUrl(path)

    /**
     * 读接口：新鲜缓存 → 过期缓存（允许时）→ 网络；网络失败再退回过期缓存。
     * 同一 URL 的并发请求只会真正发一次。force=true 时跳过缓存直接请求（例如下拉刷新）。
     * 英雄资料 / 物品资料（HeroInfoClient）也走这里：和其它页面共用同一份磁盘缓存。
     */
    internal suspend fun getJson(
        scope: LoadScope,
        path: String,
        query: Map<String, String> = emptyMap(),
        ttlMs: Long = 240_000L,
        force: Boolean = false
    ): JsonElement = withContext(Dispatchers.IO) {
        val url = buildUrl(path, query)
        val now = System.currentTimeMillis()
        val cached = if (force) null else cache.get(url)
        if (cached != null && (cached.isFresh(now) || scope.allowStale)) {
            if (!cached.isFresh(now)) scope.markStale(cached.savedAt)
            return@withContext cached.value
        }
        try {
            fetchAsync(url, ttlMs).await().also { scope.fetched++ }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 网络失败：有过期缓存就先用着（离线也能看）
            if (cached == null) throw e
            scope.markStale(cached.savedAt)
            scope.usedFallback = true
            cached.value
        }
    }

    // 同一 URL 同时只保留一个进行中的请求（computeIfAbsent 是原子的，并发未命中时不会各发一次）
    private fun fetchAsync(url: String, ttlMs: Long): Deferred<JsonElement> {
        val task = inflight.computeIfAbsent(url) {
            fetchScope.async { fetchAndStore(url, ttlMs) }
        }
        task.invokeOnCompletion { inflight.remove(url, task) }
        return task
    }

    private suspend fun fetchAndStore(url: String, ttlMs: Long): JsonElement =
        httpFor(url).newCall(
            Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .header("User-Agent", "D2Pulse-Android/1.0")
                .get()
                .build()
        ).execute().use { resp ->
            if (resp.code == 429) throw HttpException(429, "OpenDota 请求频率受限，请稍后再试")
            if (resp.code == 404) throw HttpException(404, "接口请求失败 (404)")
            if (!resp.isSuccessful) throw HttpException(resp.code, "接口请求失败 (${resp.code})")
            val text = resp.body?.string().orEmpty()
            val value = json.parseToJsonElement(text)
            if (isMatchDetail(url)) {
                if (value !is JsonObject || !value.containsKey("match_id")) throw HttpException(404, "未找到该场对局记录")
                // 对局结果不会变，缓存很久；刚结束的对局 OpenDota 可能在几分钟后才补齐字段，只缓存 10 分钟
                cache.put(url, text, matchTtlMs(value, System.currentTimeMillis()))
            } else if (ttlMs > 0) {
                cache.put(url, text, ttlMs)
            }
            value
        }

    /**
     * 统一的缓存加载策略：
     * 1. 本地有缓存就立即返回（过期的也算），页面先显示；
     * 2. 如果用到过期数据，后台重新请求一遍，成功后通过 onRefreshed 把最新结果交给调用方。
     * 不传 onRefreshed 时，过期数据只在网络失败时兜底使用。
     * onStatus 用来告诉页面"现在显示的数据有多旧 / 刷新是否失败"。
     */
    internal suspend fun <T> loadCached(
        onRefreshed: ((T) -> Unit)? = null,
        onStatus: ((LoadStatus) -> Unit)? = null,
        loader: suspend (LoadScope) -> T
    ): T {
        val scope = LoadScope(allowStale = onRefreshed != null)
        val result = loader(scope)
        if (scope.usedFallback) {
            // 没开"先旧后新"时网络失败：直接返回了旧数据，也不会再刷新
            onStatus?.invoke(LoadStatus.RefreshFailed(scope.ageMs()))
            return result
        }
        if (!scope.usedStale) {
            onStatus?.invoke(LoadStatus.Refreshed)
            return result
        }
        onStatus?.invoke(LoadStatus.Stale(scope.ageMs()))
        if (onRefreshed != null) {
            fetchScope.launch {
                val refreshScope = LoadScope(allowStale = false)
                runCatching { loader(refreshScope) }
                    .onSuccess { fresh ->
                        if (refreshScope.usedFallback) {
                            // 刷新阶段有接口失败：页面仍含有旧数据。成功取回的那部分照样交给页面
                            onStatus?.invoke(LoadStatus.RefreshFailed(refreshScope.ageMs()))
                            if (refreshScope.fetched > 0 && fresh != result) onRefreshed(fresh)
                        } else {
                            onStatus?.invoke(LoadStatus.Refreshed)
                            // 数据没变化时不必再通知页面
                            if (refreshScope.fetched > 0 || fresh != result) onRefreshed(fresh)
                        }
                    }
                    .onFailure { onStatus?.invoke(LoadStatus.RefreshFailed(scope.ageMs())) }
            }
        }
        return result
    }

    /** 只看缓存（内存 / 磁盘），没有就返回 null，不发请求。给"算好一份存起来"的数据用（例如英雄榜的位置统计） */
    internal suspend fun cachePeek(key: String): ApiCache.Entry? = cache.get(key)

    /** 把算好的结果写进缓存（[ttlMs] 内视为新鲜）。写不进去只影响下次冷启动 */
    internal suspend fun cacheStore(key: String, body: String, ttlMs: Long) {
        try {
            cache.put(key, body, ttlMs)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // 磁盘写入失败不影响本次请求的返回
        }
    }

    private fun matchTtlMs(match: JsonObject, nowMs: Long): Long {
        val start = match.longOrNull("start_time") ?: 0L
        val duration = match.longOrNull("duration") ?: 0L
        val recent = DotaMeta.isRecentMatch(start, duration, nowMs / 1000L)
        return if (recent) TTL_RECENT_MATCH_MS else TTL_MATCH_MS
    }

    suspend fun refreshPlayer(accountId: String) = withContext(Dispatchers.IO) {
        val url = buildUrl("/players/$accountId/refresh")
        val req = Request.Builder()
            .url(url)
            .post(ByteArray(0).toRequestBody(null))
            .build()
        runCatching { client.newCall(req).execute().close() }
        // 不删除缓存、只标记为过期：页面先显示旧数据再后台刷新，刷新失败时也有数据可看
        cache.markStale(urlPrefix("/players/$accountId"))
    }

    private fun modeQuery(mode: GameModeFilter): Map<String, String> = when (mode) {
        GameModeFilter.RANKED -> mapOf("lobby_type" to "7")
        GameModeFilter.NORMAL -> mapOf("lobby_type" to "0")
        GameModeFilter.TURBO -> mapOf("game_mode" to "23", "significant" to "0")
        GameModeFilter.LEAGUE -> mapOf("lobby_type" to "1")
    }

    suspend fun loadBoundAccountCards(
        accounts: List<BoundAccount>,
        onRefreshed: ((List<BoundAccountCard>) -> Unit)? = null,
        onStatus: ((LoadStatus) -> Unit)? = null
    ): List<BoundAccountCard> = loadCached(onRefreshed, onStatus) { scope -> fetchBoundAccountCards(accounts, scope) }

    private suspend fun fetchBoundAccountCards(accounts: List<BoundAccount>, scope: LoadScope): List<BoundAccountCard> = coroutineScope {
        accounts.map { acc ->
            async {
                val profDef = async { runCatching { getJson(scope, "/players/${acc.accountId}") }.getOrNull() }
                val wlDef = async {
                    runCatching { getJson(scope, "/players/${acc.accountId}/wl", mapOf("date" to "7", "lobby_type" to "7")) }.getOrNull()
                }
                val matchDef = async {
                    // 和玩家页"天梯"页签是同一个请求（最近 20 场天梯）：两处共用一份缓存，估算样本也才完全一样
                    runCatching { getJson(scope, "/players/${acc.accountId}/matches", modeQuery(GameModeFilter.RANKED) + ("limit" to "20")) }.getOrNull()
                }
                val prof = profDef.await()?.jsonObject
                val wl = wlDef.await()?.jsonObject
                val matches = matchDef.await()?.jsonArray ?: JsonArray(emptyList())

                val profileObj = prof?.get("profile")?.jsonObject
                val rankTier = prof?.intOrNull("rank_tier")
                val rank = DotaMeta.decodeRankTier(rankTier, prof?.intOrNull("leaderboard_rank"))
                // 天梯分自动估算（见 MmrEstimator）：段位为准绳，最近天梯对局的平均段位修正。
                // 样本和玩家页完全一样：最近 20 场天梯里最靠前的 10 场有效样本（估算器最多只取 10 个）。
                // 刚打完还没解析的那场没有 average_rank，会被自动跳过——首页卡片和玩家页显示的天梯分才一定一致
                val mmr = MmrEstimator.estimate(rankTier, prof?.intOrNull("leaderboard_rank"), matches.map { it.jsonObject.intOrNull("average_rank") })
                // 近期胜负序列只给 AI 周报当上下文（不是估算样本），取最近 8 场
                val outcomes = matches.take(8).mapNotNull { el ->
                    val o = el.jsonObject
                    val slot = o.intOrNull("player_slot") ?: return@mapNotNull null
                    val radWin = o.boolOrNull("radiant_win") ?: false
                    if (slot < 128) radWin else !radWin
                }

                BoundAccountCard(
                    account = acc,
                    personaName = profileObj?.strOrNull("personaname") ?: "玩家 ${acc.accountId}",
                    rankShort = rank.rankShort,
                    rankTag = rank.tag,
                    displayMmr = mmr.mmr,
                    weekWin = wl?.intOrNull("win") ?: 0,
                    weekLose = wl?.intOrNull("lose") ?: 0,
                    recentOutcomes = outcomes,
                    avatarUrl = profileObj?.strOrNull("avatarfull").orEmpty(),
                    recentMatches = matches.take(10).mapNotNull { parseMatchSummary(it.jsonObject) },
                    // 段位阶数：首页卡片画段位徽章用
                    rankTier = rankTier,
                    leaderboardRank = prof?.intOrNull("leaderboard_rank")
                )
            }
        }.awaitAll()
    }

    suspend fun loadRelationsEnriched(
        items: List<RelationItem>,
        onRefreshed: ((List<EnrichedRelation>) -> Unit)? = null,
        onStatus: ((LoadStatus) -> Unit)? = null
    ): List<EnrichedRelation> = loadCached(onRefreshed, onStatus) { scope -> fetchRelationsEnriched(items, scope) }

    private suspend fun fetchRelationsEnriched(items: List<RelationItem>, scope: LoadScope): List<EnrichedRelation> = coroutineScope {
        items.map { item ->
            async {
                val prof = runCatching { getJson(scope, "/players/${item.accountId}") }.getOrNull()?.jsonObject
                val rank = DotaMeta.decodeRankTier(prof?.intOrNull("rank_tier"), prof?.intOrNull("leaderboard_rank"))
                val name = prof?.get("profile")?.jsonObject?.strOrNull("personaname") ?: "玩家 ${item.accountId}"
                EnrichedRelation(item, name, rank.rankShort, rank.tag, prof?.intOrNull("rank_tier"))
            }
        }.awaitAll()
    }

    suspend fun searchPlayers(query: String): List<SearchCandidate> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val scope = LoadScope(allowStale = false)
        val directId = DotaMeta.normalizeAccountId(q)
        if (directId != null) {
            val prof = runCatching { getJson(scope, "/players/$directId") }.getOrNull()?.jsonObject
            val rank = DotaMeta.decodeRankTier(prof?.intOrNull("rank_tier"), prof?.intOrNull("leaderboard_rank"))
            val name = prof?.get("profile")?.jsonObject?.strOrNull("personaname") ?: "玩家 $directId"
            return listOf(SearchCandidate(directId, name, rank.rankShort, exact = true))
        }
        val arr = getJson(scope, "/search", mapOf("q" to q), ttlMs = 120_000L).jsonArray
        return arr.take(12).mapNotNull { el ->
            val o = el.jsonObject
            val id = o.longOrNull("account_id")?.toString() ?: return@mapNotNull null
            val name = o.strOrNull("personaname") ?: "玩家 $id"
            SearchCandidate(id, name, exact = false)
        }
    }

    suspend fun loadPlayerOverview(
        accountId: String,
        mode: GameModeFilter,
        primaryAccountId: String?,
        onRefreshed: ((PlayerOverview) -> Unit)? = null,
        onStatus: ((LoadStatus) -> Unit)? = null
    ): PlayerOverview = loadCached(onRefreshed, onStatus) {
        scope -> fetchPlayerOverview(accountId, mode, primaryAccountId, scope)
    }

    // OpenDota 对不存在（或还没收录）的账号返回 404：把它变成 null，由调用方决定怎么展示；其他错误照常抛出
    private suspend fun <T> notFoundAsNull(block: suspend () -> T): T? = try {
        block()
    } catch (e: HttpException) {
        if (e.code == 404) null else throw e
    }

    private suspend fun fetchPlayerOverview(
        accountId: String,
        mode: GameModeFilter,
        primaryAccountId: String?,
        scope: LoadScope
    ): PlayerOverview = coroutineScope {
        val q = modeQuery(mode)
        val profDef = async { notFoundAsNull { getJson(scope, "/players/$accountId") } }
        val modeWlDef = async { runCatching { getJson(scope, "/players/$accountId/wl", q) }.getOrNull() }
        val allWlDef = async { runCatching { getJson(scope, "/players/$accountId/wl") }.getOrNull() }
        // 对局列表拉取失败不能当成"没有对局"（页面会把它当成真相）：让错误抛出，页面继续显示本地缓存
        val matchesDef = async { notFoundAsNull { getJson(scope, "/players/$accountId/matches", q + ("limit" to "20")) } }
        // 天梯分的自动估算要用天梯对局（见 MmrEstimator）：天梯页签直接用页面的对局列表，
        // 其他模式另外取最近 20 场天梯对局（和天梯页签是同一个请求，有缓存）；失败就只按段位估算
        val rankedDef = async {
            if (mode == GameModeFilter.RANKED) null
            else runCatching { getJson(scope, "/players/$accountId/matches", modeQuery(GameModeFilter.RANKED) + ("limit" to "20")) }.getOrNull()?.jsonArray
        }
        val peerDef = async {
            if (!primaryAccountId.isNullOrBlank() && primaryAccountId != accountId) {
                runCatching {
                    getJson(scope, "/players/$primaryAccountId/wl", mapOf("included_account_id" to accountId))
                }.getOrNull()
            } else null
        }

        val prof = profDef.await()?.jsonObject
        val profileObj = prof?.get("profile")?.jsonObject
        val rankTier = prof?.intOrNull("rank_tier")
        val leaderboardRank = prof?.intOrNull("leaderboard_rank")
        val rank = DotaMeta.decodeRankTier(rankTier, leaderboardRank)

        val mWl = modeWlDef.await()?.jsonObject
        val aWl = allWlDef.await()?.jsonObject
        val modeWin = mWl?.intOrNull("win") ?: 0
        val modeLose = mWl?.intOrNull("lose") ?: 0
        val modeTotal = modeWin + modeLose
        val modeWr = if (modeTotal > 0) ((modeWin * 1000.0 / modeTotal).roundToInt() / 10.0) else 0.0

        val allTotal = (aWl?.intOrNull("win") ?: 0) + (aWl?.intOrNull("lose") ?: 0)
        val rawMatches = matchesDef.await()?.jsonArray ?: JsonArray(emptyList())
        val matches = rawMatches.mapNotNull { parseMatchSummary(it.jsonObject) }
        val evaluation = DotaMeta.evaluateRecent(matches)
        val rankedRaw = if (mode == GameModeFilter.RANKED) rawMatches else (rankedDef.await() ?: JsonArray(emptyList()))
        val mmr = MmrEstimator.estimate(rankTier, leaderboardRank, rankedRaw.map { it.jsonObject.intOrNull("average_rank") })

        val hasProfile = profileObj?.longOrNull("account_id") != null
        val isPublic = hasProfile && (allTotal > 0 || matches.isNotEmpty())

        val peerObj = peerDef.await()?.jsonObject
        val peerWithMe = if (peerObj != null) {
            val pw = peerObj.intOrNull("win") ?: 0
            val pl = peerObj.intOrNull("lose") ?: 0
            if (pw + pl > 0) {
                PeerWithMe(pw, pl, pw + pl, ((pw * 1000.0 / (pw + pl)).roundToInt() / 10.0))
            } else null
        } else null

        PlayerOverview(
            accountId = accountId,
            isPublic = isPublic,
            hasProfile = hasProfile,
            personaName = profileObj?.strOrNull("personaname") ?: "玩家 $accountId",
            rankName = rank.rankName,
            rankShort = rank.rankShort,
            rankTag = rank.tag,
            // 天梯分是自动估算的（段位 + 最近天梯对局），页面上显示为 ≈ 数值
            displayMmr = mmr.mmr,
            totalMatches = modeTotal,
            wins = modeWin,
            winRate = modeWr,
            evaluation = evaluation,
            matches = matches,
            peerWithMe = peerWithMe,
            avatarUrl = profileObj?.strOrNull("avatarfull").orEmpty(),
            rankTier = rankTier,
            leaderboardRank = leaderboardRank
        )
    }

    suspend fun loadPlayerRadar(
        accountId: String,
        mode: GameModeFilter,
        range: String,
        onRefreshed: ((RadarData) -> Unit)? = null,
        onStatus: ((LoadStatus) -> Unit)? = null
    ): RadarData = loadCached(onRefreshed, onStatus) { scope -> fetchPlayerRadar(accountId, mode, range, scope) }

    private suspend fun fetchPlayerRadar(accountId: String, mode: GameModeFilter, range: String, scope: LoadScope): RadarData = coroutineScope {
        val base = modeQuery(mode).toMutableMap()
        if (range != "all") base["limit"] = range
        val totalsDef = async { runCatching { getJson(scope, "/players/$accountId/totals", base, 600_000L) }.getOrNull() }
        val wlDef = async { runCatching { getJson(scope, "/players/$accountId/wl", base, 600_000L) }.getOrNull() }

        val totalsArr = totalsDef.await()?.jsonArray ?: JsonArray(emptyList())
        val map = mutableMapOf<String, Double>()
        for (el in totalsArr) {
            val o = el.jsonObject
            val field = o.strOrNull("field") ?: continue
            val n = o.doubleOrNull("n") ?: 0.0
            val sum = o.doubleOrNull("sum") ?: 0.0
            if (n > 0) map[field] = sum / n
        }
        val wl = wlDef.await()?.jsonObject
        val w = wl?.intOrNull("win") ?: 0
        val l = wl?.intOrNull("lose") ?: 0
        val wr = if (w + l > 0) (w * 100.0 / (w + l)) else 50.0
        DotaMeta.computeRadar(map, wr)
    }

    suspend fun loadPlayerHeroes(
        accountId: String,
        mode: GameModeFilter,
        onRefreshed: ((List<HeroStatItem>) -> Unit)? = null,
        onStatus: ((LoadStatus) -> Unit)? = null
    ): List<HeroStatItem> = loadCached(onRefreshed, onStatus) { scope -> fetchPlayerHeroes(accountId, mode, scope) }

    private suspend fun fetchPlayerHeroes(accountId: String, mode: GameModeFilter, scope: LoadScope): List<HeroStatItem> {
        val arr = getJson(scope, "/players/$accountId/heroes", modeQuery(mode), 600_000L).jsonArray
        return arr.mapNotNull { el ->
            val o = el.jsonObject
            val heroId = o.intOrNull("hero_id") ?: return@mapNotNull null
            val games = o.intOrNull("games") ?: 0
            if (games <= 0) return@mapNotNull null
            val win = o.intOrNull("win") ?: 0
            val meta = DotaMeta.getHero(heroId)
            HeroStatItem(
                heroId = heroId,
                name = meta.name,
                short = meta.short,
                colorHex = meta.colorHex,
                heroIconUrl = DotaMeta.heroIconUrl(heroId),
                games = games,
                wins = win,
                winRate = ((win * 1000.0 / games).roundToInt() / 10.0)
            )
        }.take(20)
    }

    suspend fun loadPlayerPeers(
        accountId: String,
        onRefreshed: ((List<PeerStatItem>) -> Unit)? = null,
        onStatus: ((LoadStatus) -> Unit)? = null
    ): List<PeerStatItem> = loadCached(onRefreshed, onStatus) { scope -> fetchPlayerPeers(accountId, scope) }

    private suspend fun fetchPlayerPeers(accountId: String, scope: LoadScope): List<PeerStatItem> {
        val arr = getJson(scope, "/players/$accountId/peers", emptyMap(), 600_000L).jsonArray
        return arr.take(20).mapNotNull { el ->
            val o = el.jsonObject
            val id = o.longOrNull("account_id")?.toString() ?: return@mapNotNull null
            val games = o.intOrNull("with_games") ?: 0
            val wins = o.intOrNull("with_win") ?: 0
            val wr = if (games > 0) ((wins * 1000.0 / games).roundToInt() / 10.0) else 0.0
            val ag = o.intOrNull("against_games") ?: 0
            val aw = o.intOrNull("against_win") ?: 0
            val awr = if (ag > 0) ((aw * 1000.0 / ag).roundToInt() / 10.0) else 0.0
            // peers 接口只给段位阶数、不给名次：冠绝的徽章上没有 #名次
            PeerStatItem(id, o.strOrNull("personaname") ?: "玩家 $id", games, wins, wr, ag, aw, awr, rankTier = o.intOrNull("rank_tier"))
        }
    }

    /**
     * 对局详情。force=true（下拉刷新）时跳过本地缓存重新向 OpenDota 拉取。
     */
    suspend fun loadMatchDetail(
        matchId: String,
        force: Boolean = false,
        onRefreshed: ((MatchDetail) -> Unit)? = null,
        onStatus: ((LoadStatus) -> Unit)? = null
    ): MatchDetail = loadCached(onRefreshed, onStatus) { scope -> fetchMatchDetail(matchId, scope, force) }

    private suspend fun fetchMatchDetail(matchId: String, scope: LoadScope, force: Boolean = false): MatchDetail {
        // 对局详情和装备清单并行取；清单拿不到（离线且从未缓存过）也不影响对局展示
        val (o, catalog) = coroutineScope {
            val detailDef = async { getJson(scope, "/matches/$matchId", emptyMap(), ttlMs = TTL_MATCH_MS, force = force).jsonObject }
            val catalogDef = async { runCatching { itemCatalog(scope) }.getOrNull() }
            detailDef.await() to catalogDef.await()
        }
        val players = o["players"]?.jsonArray ?: JsonArray(emptyList())
        val radScoreRaw = o.intOrNull("radiant_score")
        val direScoreRaw = o.intOrNull("dire_score")
        val radWin = o.boolOrNull("radiant_win") ?: false

        val rawList = players.map { el ->
            val p = el.jsonObject
            val slot = p.intOrNull("player_slot") ?: 0
            val heroId = p.intOrNull("hero_id") ?: 0
            val hero = DotaMeta.getHero(heroId)
            val accId = p.longOrNull("account_id")?.toString()
            fun itemOf(id: Int): MatchItem {
                val meta = DotaMeta.getItemMeta(id, catalog)
                return MatchItem(meta.id, meta.name, DotaMeta.itemIconUrl(meta.icon))
            }
            // 空格为 0；A 杖 / 魔晶不占装备格，用玩家身上的标记补上（108 = A杖，609 = 魔晶）
            val itemIds = listOf("item_0", "item_1", "item_2", "item_3", "item_4", "item_5")
                .mapNotNull { p.intOrNull(it)?.takeIf { id -> id > 0 } }
                .take(6)
                .toMutableList()
            if ((p.intOrNull("aghanims_scepter") ?: 0) > 0) itemIds.add(108)
            if ((p.intOrNull("aghanims_shard") ?: 0) > 0) itemIds.add(609)
            val items = itemIds.map { itemOf(it) }
            // 中立物品和背包道具不占身上的 6 格
            val neutralItem = p.intOrNull("item_neutral")?.takeIf { it > 0 }?.let { itemOf(it) }
            val backpack = listOf("backpack_0", "backpack_1", "backpack_2")
                .mapNotNull { p.intOrNull(it)?.takeIf { id -> id > 0 } }
                .map { itemOf(it) }
            // 同英雄玩家里的数据百分位（OpenDota benchmarks，0~1 → 0~100 的整数）
            val benchObj = p["benchmarks"] as? JsonObject
            val benchmarks = BENCHMARK_KEYS.mapNotNull { key ->
                val pct = (benchObj?.get(key) as? JsonObject)?.doubleOrNull("pct") ?: return@mapNotNull null
                key to (pct * 100.0).roundToInt().coerceIn(0, 100)
            }.toMap()
            // 段位是玩家"当前"的段位（OpenDota 查询时关联出来的）；party_size 是所在开黑组的人数
            val rankTier = p.intOrNull("rank_tier")
            val rank = DotaMeta.decodeRankTier(rankTier, p.intOrNull("leaderboard_rank"))

            val dmgTakenObj = p["damage_taken"] as? JsonObject
            val dmgTaken: Int? = dmgTakenObj?.values?.sumOf { (it as? JsonPrimitive)?.intOrNull ?: 0 }
            val tfp = p.doubleOrNull("teamfight_participation")?.let { it * 100.0 }

            Triple(
                slot,
                tfp,
                MatchPlayerDetail(
                    accountId = accId,
                    isPublic = accId != null,
                    name = p.strOrNull("personaname") ?: (if (accId != null) "玩家 $accId" else "匿名玩家"),
                    heroId = heroId,
                    heroName = hero.name,
                    heroShort = hero.short,
                    heroColorHex = hero.colorHex,
                    heroIconUrl = DotaMeta.heroIconUrl(heroId),
                    level = p.intOrNull("level") ?: 1,
                    kills = p.intOrNull("kills") ?: 0,
                    deaths = p.intOrNull("deaths") ?: 0,
                    assists = p.intOrNull("assists") ?: 0,
                    gpm = p.intOrNull("gold_per_min") ?: 0,
                    xpm = p.intOrNull("xp_per_min") ?: 0,
                    netWorth = p.intOrNull("net_worth") ?: (p.intOrNull("total_gold") ?: 0),
                    lastHits = p.intOrNull("last_hits") ?: 0,
                    denies = p.intOrNull("denies") ?: 0,
                    heroDamage = p.intOrNull("hero_damage") ?: 0,
                    damageTaken = dmgTaken,
                    towerDamage = p.intOrNull("tower_damage") ?: 0,
                    heroHealing = p.intOrNull("hero_healing") ?: 0,
                    obsPlaced = p.intOrNull("obs_placed") ?: 0,
                    senPlaced = p.intOrNull("sen_placed") ?: 0,
                    items = items,
                    rankTier = rankTier,
                    rankShort = if (rankTier != null && rankTier >= 10) rank.rankShort else "",
                    estimatedMmr = if (rankTier != null && rankTier >= 10) rank.estimatedMmr else null,
                    partySize = (p.intOrNull("party_size") ?: 1).coerceAtLeast(1),
                    neutralItem = neutralItem,
                    backpack = backpack,
                    benchmarks = benchmarks
                )
            )
        }

        val radRaw = rawList.filter { it.first < 128 }
        val direRaw = rawList.filter { it.first >= 128 }
        val radScore = radScoreRaw ?: radRaw.sumOf { it.third.kills }
        val direScore = direScoreRaw ?: direRaw.sumOf { it.third.kills }
        val radTotalDmg = radRaw.sumOf { it.third.heroDamage }.coerceAtLeast(1)
        val direTotalDmg = direRaw.sumOf { it.third.heroDamage }.coerceAtLeast(1)

        val allPlayersTmp = rawList.map { (slot, tfp, pl) ->
            val teamScore = (if (slot < 128) radScore else direScore).coerceAtLeast(1)
            val teamDmg = if (slot < 128) radTotalDmg else direTotalDmg
            val kp = tfp ?: (((pl.kills + pl.assists) * 100.0) / teamScore).coerceAtMost(100.0)
            val share = (pl.heroDamage * 100.0) / teamDmg
            slot to pl.copy(killParticipation = kp, dmgSharePct = share)
        }

        val maxHeroDmg = allPlayersTmp.maxOfOrNull { it.second.heroDamage } ?: 0
        val maxDmgTaken = allPlayersTmp.mapNotNull { it.second.damageTaken }.maxOrNull() ?: 0
        val maxTowerDmg = allPlayersTmp.maxOfOrNull { it.second.towerDamage } ?: 0

        fun scorePerf(p: MatchPlayerDetail): Double {
            val kda = (p.kills + p.assists).toDouble() / max(p.deaths, 1)
            return kda * 12.0 + p.heroDamage / 2500.0 + p.towerDamage / 1200.0 + p.killParticipation * 0.25 + p.gpm / 80.0
        }
        val winSide = allPlayersTmp.filter { (it.first < 128) == radWin }
        val loseSide = allPlayersTmp.filter { (it.first < 128) != radWin }
        val mvpSlot = winSide.maxByOrNull { scorePerf(it.second) }?.first
        val soulSlot = loseSide.maxByOrNull { scorePerf(it.second) }?.first

        val badged = allPlayersTmp.map { (slot, pl) ->
            val tags = mutableListOf<String>()
            if (slot == mvpSlot) tags.add("MVP")
            if (slot == soulSlot) tags.add("魂")
            if (maxHeroDmg > 0 && pl.heroDamage == maxHeroDmg) tags.add("输出王")
            if (maxDmgTaken > 0 && pl.damageTaken == maxDmgTaken) tags.add("承伤王")
            if (maxTowerDmg > 1500 && pl.towerDamage == maxTowerDmg) tags.add("推塔王")
            slot to pl.copy(badges = tags.take(2))
        }

        val radiant = badged.filter { it.first < 128 }.map { it.second }
        val dire = badged.filter { it.first >= 128 }.map { it.second }
        val lobby = o.intOrNull("lobby_type") ?: 0
        val gm = o.intOrNull("game_mode") ?: 0
        val modeLabel = when {
            lobby == 7 -> "天梯匹配"
            gm == 23 -> "加速模式"
            else -> "普通对局"
        }
        // BP：OpenDota 的 picks_bans 按顺序给出选人和禁用（team 0 = 天辉）
        val draft = (o["picks_bans"] as? JsonArray)?.mapIndexedNotNull { index, el ->
            val e = el as? JsonObject ?: return@mapIndexedNotNull null
            val heroId = e.intOrNull("hero_id") ?: return@mapIndexedNotNull null
            val hero = DotaMeta.getHero(heroId)
            DraftEntry(
                isPick = e.boolOrNull("is_pick") ?: ((e.intOrNull("is_pick") ?: 0) == 1),
                radiant = (e.intOrNull("team") ?: 0) == 0,
                order = e.intOrNull("order") ?: index,
                heroId = hero.id,
                heroName = hero.name,
                heroShort = hero.short,
                heroColorHex = hero.colorHex,
                heroIconUrl = DotaMeta.heroIconUrl(hero.id)
            )
        }?.sortedBy { it.order } ?: emptyList()
        return MatchDetail(
            matchId = matchId,
            radiantWin = radWin,
            radiantScore = radScore,
            direScore = direScore,
            duration = DotaMeta.formatDuration(o.intOrNull("duration") ?: 0),
            ago = DotaMeta.formatRelativeTime(o.longOrNull("start_time") ?: 0L),
            mode = modeLabel,
            startTime = o.longOrNull("start_time") ?: 0L,
            radiantNetWorth = radiant.sumOf { it.netWorth },
            direNetWorth = dire.sumOf { it.netWorth },
            radiantHeroDamage = radiant.sumOf { it.heroDamage },
            direHeroDamage = dire.sumOf { it.heroDamage },
            radiantTowerDamage = radiant.sumOf { it.towerDamage },
            direTowerDamage = dire.sumOf { it.towerDamage },
            radiant = radiant,
            dire = dire,
            draft = draft
        )
    }

    suspend fun loadMetaHeroes(
        roleFilter: String,
        onRefreshed: ((List<MetaHeroItem>) -> Unit)? = null,
        onStatus: ((LoadStatus) -> Unit)? = null
    ): List<MetaHeroItem> = loadCached(onRefreshed, onStatus) { scope -> fetchMetaHeroes(roleFilter, scope) }

    private suspend fun fetchMetaHeroes(roleFilter: String, scope: LoadScope): List<MetaHeroItem> {
        val arr = getJson(scope, "/heroStats", emptyMap(), ttlMs = 3_600_000L * 4).jsonArray
        return arr.mapNotNull { el ->
            val o = el.jsonObject
            val id = o.intOrNull("id") ?: return@mapNotNull null
            val meta = DotaMeta.getHero(id, o.strOrNull("localized_name"))
            val roles = o["roles"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull } ?: emptyList()
            val role = if (roles.contains("Support") && !roles.contains("Carry")) "辅助" else "核心"
            val picks = (o.intOrNull("7_pick") ?: 0) + (o.intOrNull("8_pick") ?: 0)
            val wins = (o.intOrNull("7_win") ?: 0) + (o.intOrNull("8_win") ?: 0)
            if (picks < 200) return@mapNotNull null
            MetaHeroItem(
                heroId = id,
                name = meta.name,
                short = meta.short,
                colorHex = meta.colorHex,
                heroIconUrl = DotaMeta.heroIconUrl(id),
                role = role,
                picks = picks,
                winRate = ((wins * 1000.0 / picks).roundToInt() / 10.0)
            )
        }
            .filter { roleFilter == "all" || (roleFilter == "core" && it.role == "核心") || (roleFilter == "support" && it.role == "辅助") }
            .sortedByDescending { it.winRate }
            .take(30)
    }

    /**
     * 对局列表的一页：按模式 / 英雄 / 天数筛选，offset 分页。
     * OpenDota 不支持按开黑人数筛选，那一项由调用方在结果里过滤。
     */
    suspend fun loadMatchList(
        accountId: String,
        mode: GameModeFilter,
        offset: Int,
        limit: Int = 20,
        heroId: Int? = null,
        days: Int? = null,
        onStatus: ((LoadStatus) -> Unit)? = null
    ): MatchPage = loadCached(onRefreshed = null, onStatus = onStatus) { scope ->
        fetchMatchList(accountId, mode, offset, limit, heroId, days, scope)
    }

    private suspend fun fetchMatchList(
        accountId: String,
        mode: GameModeFilter,
        offset: Int,
        limit: Int,
        heroId: Int?,
        days: Int?,
        scope: LoadScope
    ): MatchPage {
        val safeLimit = limit.coerceIn(1, 100)
        val q = modeQuery(mode).toMutableMap()
        q["limit"] = safeLimit.toString()
        q["offset"] = offset.coerceAtLeast(0).toString()
        heroId?.let { q["hero_id"] = it.toString() }
        days?.let { q["date"] = it.toString() }
        val arr = getJson(scope, "/players/$accountId/matches", q).jsonArray
        val list = arr.mapNotNull { parseMatchSummary(it.jsonObject) }
        return MatchPage(list, offset, hasMore = list.size >= safeLimit)
    }

    /**
     * 段位 / 参考分走势（见 RankTrendBuilder）：有段位变化历史就用它，否则用最近天梯对局的平均段位估算。
     */
    suspend fun loadRankTrend(
        accountId: String,
        onStatus: ((LoadStatus) -> Unit)? = null
    ): RankTrend = loadCached(onRefreshed = null, onStatus = onStatus) { scope -> fetchRankTrend(accountId, scope) }

    private suspend fun fetchRankTrend(accountId: String, scope: LoadScope): RankTrend = coroutineScope {
        // 段位历史一天内不会变，缓存 1 小时；大多数玩家没有历史，OpenDota 返回空数组，不算失败
        val ratingsRes = async { runCatching { getJson(scope, "/players/$accountId/ratings", emptyMap(), TTL_RATINGS_MS).jsonArray } }
        val matchesRes = async { runCatching { getJson(scope, "/players/$accountId/matches", mapOf("lobby_type" to "7", "limit" to "100")).jsonArray } }
        val ratings = ratingsRes.await().getOrNull()
        val matches = matchesRes.await()
        // 两个都失败（没有段位历史的玩家靠对局估算，对局列表也拿不到就真的没数据可画）：把错误抛给页面
        if (ratings == null && matches.isFailure) throw matches.exceptionOrNull() ?: IllegalStateException("段位走势获取失败，请稍后再试")
        RankTrendBuilder.build(ratings, matches.getOrNull())
    }

    // ==================== 每周战报 / 迷乱奇境（v1.5.1） ====================

    /**
     * 每周战报（整理规则见 [Reports.buildWeeklyReport]）：最近 500 场对局（全部模式，缓存 4 分钟，和其它对局列表接口一样）
     * + 段位变化历史 /ratings（缓存 1 小时，和段位走势共用一份缓存）。对局列表拿不到才算失败；段位历史拿不到按空算。
     */
    suspend fun loadWeeklyReport(
        accountId: String,
        onRefreshed: ((WeeklyReport) -> Unit)? = null,
        onStatus: ((LoadStatus) -> Unit)? = null
    ): WeeklyReport = loadCached(onRefreshed, onStatus) { scope -> fetchWeeklyReport(accountId, scope) }

    private suspend fun fetchWeeklyReport(accountId: String, scope: LoadScope): WeeklyReport = coroutineScope {
        val matchesDef = async { getJson(scope, "/players/$accountId/matches", mapOf("limit" to "500"), TTL_REPORT_MATCHES_MS).jsonArray }
        // 段位历史拿不到不影响战报：只是周初 / 周末的段位显示成"无段位记录"
        val ratingsDef = async { runCatching { getJson(scope, "/players/$accountId/ratings", emptyMap(), TTL_RATINGS_MS).jsonArray }.getOrNull() }
        val matches = matchesDef.await()
        val ratings = ratingsDef.await()
        // 500 场分桶 + 统计放到后台线程
        withContext(Dispatchers.Default) {
            Reports.buildWeeklyReport(accountId, matches, ratings) ?: throw HttpException(502, "战报整理失败，请稍后再试")
        }
    }

    /**
     * 迷乱奇境（整理规则见 [Reports.buildEventReport]）：活动模式（game_mode 19）最近 100 场，缓存 4 分钟。
     * 不带 significant=0 OpenDota 不返回活动局。
     */
    suspend fun loadEventReport(
        accountId: String,
        onRefreshed: ((EventReport) -> Unit)? = null,
        onStatus: ((LoadStatus) -> Unit)? = null
    ): EventReport = loadCached(onRefreshed, onStatus) { scope ->
        val rows = getJson(
            scope, "/players/$accountId/matches",
            mapOf("game_mode" to Reports.EVENT_MODE.toString(), "limit" to "100", "significant" to "0"),
            TTL_REPORT_MATCHES_MS
        ).jsonArray
        withContext(Dispatchers.Default) { Reports.buildEventReport(rows) ?: throw HttpException(502, "活动数据整理失败，请稍后再试") }
    }

    /**
     * 运行时装备清单（OpenDota /constants/items）：编号 -> (名称, 图标文件)。
     * 内置装备表没有的装备（通常是新版本刚加入的）用它兜底；内容基本不变，缓存 7 天。
     */
    private suspend fun itemCatalog(scope: LoadScope): Map<Int, Pair<String, String>> {
        val el = getJson(scope, "/constants/items", emptyMap(), ttlMs = TTL_ITEM_CATALOG_MS)
        val arr = (el as? JsonArray) ?: (el as? JsonObject)?.values?.let { JsonArray(it.toList()) } ?: JsonArray(emptyList())
        val map = mutableMapOf<Int, Pair<String, String>>()
        for (entry in arr) {
            val o = entry as? JsonObject ?: continue
            val id = o.intOrNull("id") ?: continue
            val name = o.strOrNull("dname") ?: o.strOrNull("localized_name") ?: o.strOrNull("key") ?: "#$id"
            val icon = o.strOrNull("img")?.substringBefore('?')?.substringAfterLast('/') ?: ""
            map[id] = name to icon
        }
        return map
    }

    private fun parseMatchSummary(o: JsonObject): MatchSummary? {
        val matchId = o.longOrNull("match_id")?.toString() ?: return null
        val slot = o.intOrNull("player_slot") ?: 0
        val radWin = o.boolOrNull("radiant_win") ?: false
        val win = if (slot < 128) radWin else !radWin
        val k = o.intOrNull("kills") ?: 0
        val d = o.intOrNull("deaths") ?: 0
        val a = o.intOrNull("assists") ?: 0
        val kda = (k + a).toDouble() / max(d, 1)
        val hero = DotaMeta.getHero(o.intOrNull("hero_id") ?: 0)
        val partySize = o.intOrNull("party_size") ?: 1
        val avgRank = DotaMeta.decodeRankTier(o.intOrNull("average_rank"))
        return MatchSummary(
            matchId = matchId,
            win = win,
            heroId = hero.id,
            heroName = hero.name,
            heroShort = hero.short,
            heroColorHex = hero.colorHex,
            heroIconUrl = DotaMeta.heroIconUrl(hero.id),
            kills = k,
            deaths = d,
            assists = a,
            kdaText = String.format("%.1f", kda),
            duration = DotaMeta.formatDuration(o.intOrNull("duration") ?: 0),
            ago = DotaMeta.formatRelativeTime(o.longOrNull("start_time") ?: 0L),
            party = if (partySize <= 1) "单排" else "${partySize}人开黑",
            avgRankShort = if (avgRank.rankShort == "未定级") "-" else avgRank.rankShort,
            mvp = win && kda >= 6.5 && (k + a) >= 16,
            startTime = o.longOrNull("start_time") ?: 0L,
            partySize = partySize.coerceAtLeast(1)
        )
    }

    private fun JsonObject.strOrNull(k: String): String? =
        (this[k] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull

    private fun JsonObject.intOrNull(k: String): Int? =
        (this[k] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.intOrNull

    private fun JsonObject.longOrNull(k: String): Long? =
        (this[k] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.longOrNull

    private fun JsonObject.doubleOrNull(k: String): Double? =
        (this[k] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.doubleOrNull

    private fun JsonObject.boolOrNull(k: String): Boolean? =
        (this[k] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.booleanOrNull

    // ==================== 职业选手榜 ====================
    @Volatile
    private var proScene: ProScene? = null

    @Volatile
    private var proSyncing: Deferred<Unit>? = null

    /**
     * 职业选手榜：最近还在打职业比赛的强队 + 现役阵容（约 100 人）。
     * 先给内置快照，同时开始向 OpenDota 同步（几十个请求，在后台逐个发），同步完成后通过 [onSynced] 交给页面。
     * 之后各接口走本地缓存（队伍榜 1 天、阵容 7 天），过期才会再同步。
     */
    suspend fun loadProScene(onSynced: ((ProScene) -> Unit)? = null): ProScene {
        proScene?.let { return it }
        val snapshot = runCatching {
            ProSceneBuilder.parseScene(json.parseToJsonElement(ProSceneSnapshot.json), fromSnapshot = true)
        }.getOrNull() ?: ProScene(generatedAt = 0L, activeDays = ProSceneBuilder.ACTIVE_DAYS.toInt(), teams = emptyList(), fromSnapshot = true)
        val task = proSyncing ?: fetchScope.async { syncProScene() }.also { proSyncing = it }
        if (onSynced != null) {
            fetchScope.launch {
                runCatching { task.await() }
                proScene?.let(onSynced)
            }
        }
        // 本地已有缓存时几秒内就能拼好，直接给同步后的；否则先用快照
        return try {
            withTimeoutOrNull(3500L) { task.await() }
            proScene ?: snapshot
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            snapshot
        }
    }

    private suspend fun syncProScene() {
        val scope = LoadScope(allowStale = true)
        val nowSec = System.currentTimeMillis() / 1000L
        // 请求一个一个发并留出间隔，避开 OpenDota 每分钟 60 次的限制（命中本地缓存的不算）
        suspend fun paced(path: String, ttlMs: Long): JsonElement? {
            val before = scope.fetched
            val value = runCatching { getJson(scope, path, emptyMap(), ttlMs = ttlMs) }.getOrNull() ?: return null
            if (scope.fetched > before) delay(1100L)
            return value
        }
        val rosters = HashMap<Long, List<ProSceneBuilder.Member>?>()
        suspend fun rosterOf(id: Long): List<ProSceneBuilder.Member>? {
            if (!rosters.containsKey(id)) {
                rosters[id] = paced("/teams/$id/players", TTL_PRO_ROSTER_MS)?.let { ProSceneBuilder.parseRoster(it) }
            }
            return rosters[id]
        }
        // /teams 每页 1000 支、按评分从高到低。平时第一页就够；休赛期阵容完整的活跃队少，凑不够人时再翻一页
        val pages = ArrayList<List<ProSceneBuilder.TeamRow>>()
        while (pages.size < ProSceneBuilder.MAX_PAGES) {
            val next = pages.size + 1
            val rows = paced(if (next == 1) "/teams" else "/teams?page=$next", TTL_PRO_TEAMS_MS)
                ?.let { ProSceneBuilder.parseTeamsPage(it, nowSec) } ?: break
            if (rows.isEmpty()) break
            pages.add(rows)
            // 阵容取过一次就记住了，翻页后重算不会再发请求
            val picked = ProSceneBuilder.select(pages) { id -> rosterOf(id) }
            if (picked.sumOf { it.second.size } >= ProSceneBuilder.TARGET_PLAYERS) {
                finishProScene(picked, scope, nowSec)
                return
            }
            if (pages.size == ProSceneBuilder.MAX_PAGES) {
                finishProScene(picked, scope, nowSec)
                return
            }
        }
    }

    private suspend fun finishProScene(
        picked: List<Pair<ProSceneBuilder.TeamRow, List<ProSceneBuilder.Member>>>,
        scope: LoadScope,
        nowSec: Long
    ) {
        if (picked.isEmpty()) return
        proScene = ProSceneBuilder.compose(picked, loadProAvatars(scope), nowSec)
    }

    /** /proPlayers 只用来补头像（它的分队和位置字段 OpenDota 已不再维护）。只缓存抽出来的头像表，不缓存那 5 MB 原文 */
    private suspend fun loadProAvatars(scope: LoadScope): Map<String, String> {
        cache.get(PRO_AVATAR_KEY)?.let { if (it.isFresh()) return ProSceneBuilder.avatarsFromJson(it.value) }
        val pros = runCatching { getJson(scope, "/proPlayers", emptyMap(), ttlMs = 0L) }.getOrNull()
        if (pros != null) {
            val avatars = ProSceneBuilder.parseAvatars(pros)
            if (avatars.isNotEmpty()) runCatching { cache.put(PRO_AVATAR_KEY, ProSceneBuilder.avatarsToJson(avatars).toString(), TTL_PRO_PLAYERS_MS) }
            if (avatars.isNotEmpty()) return avatars
        }
        // 没取到：有过期的头像表也先用着，只是新选手暂时没有头像
        return ProSceneBuilder.avatarsFromJson(cache.get(PRO_AVATAR_KEY)?.value)
    }

    // ==================== 赛事中心 ====================
    /**
     * 赛事中心：进行中的职业比赛 + 近期赛果 + 近期赛事（整理规则见 Esports）。
     * 三个接口一起取：赛果（/proMatches）拿不到才算失败——否则整页都是空的，页面应该提示重试；
     * 进行中的对局和赛事名录拿不到时按空处理，页面照常显示其余部分。
     * force=true（下拉刷新）时 /live 和 /proMatches 跳过缓存重新拉取。
     */
    suspend fun loadEsportsOverview(
        force: Boolean = false,
        onRefreshed: ((EsportsOverview) -> Unit)? = null,
        onStatus: ((LoadStatus) -> Unit)? = null
    ): EsportsOverview = loadCached(onRefreshed, onStatus) { scope -> fetchEsportsOverview(scope, force) }

    private suspend fun fetchEsportsOverview(scope: LoadScope, force: Boolean): EsportsOverview = coroutineScope {
        // /live 只缓存 60 秒：过期后每次打开都会重新请求；先显示的旧数据里，超过 10 分钟没更新的对局不算进行中
        val liveDef = async { runCatching { getJson(scope, "/live", emptyMap(), TTL_ESPORTS_LIVE_MS, force) }.getOrNull() }
        val leaguesDef = async { runCatching { getJson(scope, "/leagues", emptyMap(), TTL_ESPORTS_LEAGUES_MS) }.getOrNull() }
        val proMatches = getJson(scope, "/proMatches", emptyMap(), TTL_ESPORTS_PRO_MATCHES_MS, force)
        // 赛事名录有一万多条，整理放到后台线程
        withContext(Dispatchers.Default) { Esports.buildOverview(liveDef.await(), proMatches, leaguesDef.await()) }
    }

    /**
     * 赛事详情：一个赛事的全部系列赛（/proMatches 里的最近几场 + 赛事自己的历史列表，去重后新 → 旧）。
     * 历史列表拿不到算失败：只靠 /proMatches 里碰巧有的几场，会把一个赛事显示成"还没有打完的比赛"。
     * force=true（下拉刷新）时跳过缓存重新拉取。
     */
    suspend fun loadLeagueDetail(
        leagueId: String,
        force: Boolean = false,
        onRefreshed: ((LeagueDetail) -> Unit)? = null,
        onStatus: ((LoadStatus) -> Unit)? = null
    ): LeagueDetail = loadCached(onRefreshed, onStatus) { scope -> fetchLeagueDetail(leagueId, scope, force) }

    private suspend fun fetchLeagueDetail(leagueId: String, scope: LoadScope, force: Boolean): LeagueDetail = coroutineScope {
        val proDef = async { runCatching { getJson(scope, "/proMatches", emptyMap(), TTL_ESPORTS_PRO_MATCHES_MS, force) }.getOrNull() }
        val leaguesDef = async { runCatching { getJson(scope, "/leagues", emptyMap(), TTL_ESPORTS_LEAGUES_MS) }.getOrNull() }
        val history = getJson(scope, "/leagues/$leagueId/matches", emptyMap(), TTL_ESPORTS_LEAGUE_MATCHES_MS, force)
        withContext(Dispatchers.Default) { Esports.buildLeagueDetail(leagueId, proDef.await(), history, leaguesDef.await()) }
    }

    companion object {
        private const val TTL_MATCH_MS = 30L * 24 * 3600_000
        /** 段位变化历史（/ratings）：一天内不会变 */
        private const val TTL_RATINGS_MS = 60 * 60_000L
        /** 每周战报 / 迷乱奇境用的对局列表（最近 500 场 / 活动模式 100 场）：和其它对局列表接口一样 4 分钟 */
        private const val TTL_REPORT_MATCHES_MS = 240_000L
        private const val TTL_PRO_TEAMS_MS = 24 * 3600_000L
        private const val TTL_PRO_ROSTER_MS = 7L * 24 * 3600_000
        private const val TTL_PRO_PLAYERS_MS = 7L * 24 * 3600_000
        private const val PRO_AVATAR_KEY = "d2pulse://pro-avatars"
        // 刚结束的对局 OpenDota 可能在几分钟后才补齐字段：只缓存 10 分钟，过期后会自动重取
        private const val TTL_RECENT_MATCH_MS = 10 * 60_000L
        private const val TTL_ITEM_CATALOG_MS = 7L * 24 * 3600_000
        // 赛事中心：进行中的对局只缓存 1 分钟，最近职业比赛 5 分钟，赛事名录 1 天，赛事历史列表 10 分钟
        private const val TTL_ESPORTS_LIVE_MS = 60_000L
        private const val TTL_ESPORTS_PRO_MATCHES_MS = 5 * 60_000L
        private const val TTL_ESPORTS_LEAGUES_MS = 24 * 3600_000L
        private const val TTL_ESPORTS_LEAGUE_MATCHES_MS = 10 * 60_000L
        // 展示用到的 benchmarks 指标（OpenDota 给的是同英雄玩家里的百分位）
        private val BENCHMARK_KEYS = listOf(
            "gold_per_min", "xp_per_min", "kills_per_min", "assists_per_min",
            "last_hits_per_min", "hero_damage_per_min", "tower_damage"
        )
    }
}
