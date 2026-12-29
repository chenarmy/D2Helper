package com.d2pulse.app.network

import com.d2pulse.app.domain.ChangeNote
import com.d2pulse.app.domain.DotaMeta
import com.d2pulse.app.domain.HeroBoard
import com.d2pulse.app.domain.HeroBoardRow
import com.d2pulse.app.domain.HeroBuilds
import com.d2pulse.app.domain.HeroCounters
import com.d2pulse.app.domain.HeroInfo
import com.d2pulse.app.domain.HeroInfoBuilder
import com.d2pulse.app.domain.ItemInfo
import com.d2pulse.app.domain.ItemRate
import com.d2pulse.app.domain.PatchChanges
import com.d2pulse.app.domain.asArrayOrNull
import com.d2pulse.app.domain.asObjectOrNull
import com.d2pulse.app.domain.arr
import com.d2pulse.app.domain.intOrNull
import com.d2pulse.app.domain.longOrNull
import com.d2pulse.app.domain.numOrNull
import com.d2pulse.app.domain.obj
import com.d2pulse.app.domain.strOrNull
import com.d2pulse.app.domain.textOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * 英雄资料 / 英雄榜 / 物品胜率：把 OpenDota（[OpenDotaClient]）和 Valve（[ValveClient]）的数据交给 [HeroInfoBuilder] 拼成页面要的结构。
 *
 * - 英雄榜：/heroStats（4 小时）+ 位置统计（/scenarios/laneRoles，128 个英雄各一次请求，第一次在后台慢慢算，12 小时）
 * - 英雄详情：Valve herodata（中文，7 天）+ OpenDota 常量（技能顺序 / 图标 / 英文兜底，7 天）+ /heroStats；
 *   克制 / 出装 / 改动三个页签用到时才取（12 小时 / 1 天 / 1 天）
 * - 物品胜率：/scenarios/itemTimings，只取当前页签看得见的那几十件，每 1.2 秒一件
 */
class HeroInfoClient(private val od: OpenDotaClient, private val valve: ValveClient) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // OpenDota 常量的进程内缓存：abilities 有 1.3 MB，ApiCache 只把它落盘不进内存，每次都从磁盘解析要几十毫秒。
    // 记下取回的时间：过期了（走后台刷新的那一趟）就重新读一遍，平时直接用
    private val constantsMemory = ConcurrentHashMap<String, Pair<Long, JsonElement>>()

    private suspend fun constants(scope: OpenDotaClient.LoadScope, name: String): JsonElement {
        val now = System.currentTimeMillis()
        constantsMemory[name]?.let { (at, value) -> if (scope.allowStale || now - at < TTL_CONSTANTS) return value }
        val value = od.getJson(scope, "/constants/$name", ttlMs = TTL_CONSTANTS)
        constantsMemory[name] = now to value
        return value
    }

    private suspend fun heroStats(scope: OpenDotaClient.LoadScope): JsonArray? =
        od.getJson(scope, "/heroStats", ttlMs = TTL_HEROSTATS).asArrayOrNull()

    /** Valve 英雄列表里的中文名：编号 → 名字。内置表已覆盖全部英雄时不请求 */
    private suspend fun valveZhNames(ids: Collection<Int>): Map<Int, String> {
        if (ids.all { DotaMeta.knownHero(it) != null }) return emptyMap()
        val list = tryOrNull { valve.heroListZh() } ?: return emptyMap()
        return list.mapNotNull { el ->
            val h = el.asObjectOrNull() ?: return@mapNotNull null
            val id = h.intOrNull("id") ?: return@mapNotNull null
            h.strOrNull("name_loc")?.takeIf { it.isNotBlank() }?.let { id to it }
        }.toMap()
    }

    private suspend fun <T> tryOrNull(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /** 一次加载的结果：拿到的值 + 失败时的错误（三份数据全失败时页面要显示原因） */
    private class Attempt<T>(val value: T?, val error: Throwable?)

    private suspend fun <T> attempt(block: suspend () -> T): Attempt<T> = try {
        Attempt(block(), null)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Attempt(null, e)
    }

    // ==================== 英雄榜 ====================

    /**
     * 版本英雄榜。bracket：all / 1~8；position：0 不限 / 1~5；sort：win | pick。
     * 位置统计没算好之前先用定位猜的（[HeroBoard.positionsReady] = false），算好后 [positionVersion] 会加一，页面重新加载一次。
     */
    suspend fun loadHeroBoard(
        bracket: String,
        position: Int,
        sort: String,
        onRefreshed: ((HeroBoard) -> Unit)? = null,
        onStatus: ((LoadStatus) -> Unit)? = null
    ): HeroBoard = od.loadCached(onRefreshed, onStatus) { scope ->
        val raw = heroStats(scope)
        val rows = raw.orEmpty().mapNotNull { it.asObjectOrNull() }
        val (positions, ready) = positionMap(rows)
        val zh = tryOrNull { valveZhNames(rows.mapNotNull { it.intOrNull("id") }) }.orEmpty()
        withContext(Dispatchers.Default) { HeroInfoBuilder.buildHeroBoard(raw, bracket, position, sort, positions, zh, ready) }
    }

    private data class StoredPositions(val positions: Map<Int, Int>, val complete: Boolean)

    @Volatile
    private var positionJob: Deferred<Unit>? = null

    /** 算好的位置统计在进程内直接用，不再读磁盘 */
    @Volatile
    private var positionsMemo: Map<Int, Int>? = null

    private val _positionVersion = MutableStateFlow(0)

    /** 位置统计每算完一批加一：英雄榜据此重新加载（算好之前显示的是按定位猜的位置） */
    val positionVersion: StateFlow<Int> = _positionVersion

    /**
     * 位置（1 优势路 / 2 中路 / 3 劣势路 / 4 半辅助 / 5 纯辅助）：OpenDota 的 laneRoles 统计里这个英雄走得最多的那条路，
     * 辅助英雄再按英雄定位区分半辅助 / 纯辅助（走优势路的是纯辅助，走劣势路 / 游走的是半辅助）。
     * 128 个英雄各要一次请求，所以第一次在后台慢慢算（每 2.5 秒一个），算好之前先用定位猜一个；
     * 算好的结果落盘（12 小时），没算完的那部分下次打开接着算。
     */
    private suspend fun positionMap(rows: List<JsonObject>): Pair<Map<Int, Int>, Boolean> {
        positionsMemo?.let { return it to true }
        val stored = od.cachePeek(POS_KEY)?.let { parsePositions(it.value) to it.isFresh() }
        if (stored != null && stored.second && stored.first.complete) {
            positionsMemo = stored.first.positions
            return stored.first.positions to true
        }
        if (positionJob == null) {
            val resume = if (stored?.second == true) stored.first.positions else emptyMap()
            val job = scope.async { computePositions(rows, resume) }
            positionJob = job
            job.invokeOnCompletion { if (positionJob === job) positionJob = null }
        }
        // 过期但完整的结果也比猜的准，先用着
        val ready = stored?.first?.takeIf { it.complete }?.positions
        return (ready ?: fallbackPositions(rows)) to (ready != null)
    }

    private fun parsePositions(value: JsonElement): StoredPositions {
        val o = value.asObjectOrNull() ?: return StoredPositions(emptyMap(), false)
        val map = o.obj("positions")?.mapNotNull { (k, v) ->
            val id = k.toIntOrNull() ?: return@mapNotNull null
            id to (v.numOrNull()?.toInt() ?: 0)
        }?.toMap()
        return StoredPositions(map ?: emptyMap(), (o["complete"].numOrNull()?.toInt() ?: 0) == 1)
    }

    private fun positionsJson(map: Map<Int, Int>, complete: Boolean): String = buildJsonObject {
        put("complete", if (complete) 1 else 0)
        put("positions", buildJsonObject { map.forEach { (k, v) -> put(k.toString(), v) } })
    }.toString()

    private fun fallbackPositions(rows: List<JsonObject>): Map<Int, Int> =
        rows.mapNotNull { h -> h.intOrNull("id")?.let { id -> id to if (isSupport(h)) 5 else 1 } }.toMap()

    private fun isSupport(h: JsonObject): Boolean {
        val roles = h.arr("roles").orEmpty().mapNotNull { it.textOrNull() }
        return roles.contains("Support") && !roles.contains("Carry")
    }

    /** 走得最多的那条路 → 位置编号 */
    private fun lanePosition(h: JsonObject, laneRows: JsonArray): Int {
        val games = HashMap<Int, Int>()
        for (r in laneRows.mapNotNull { it.asObjectOrNull() }) {
            val role = r.intOrNull("lane_role") ?: continue
            games[role] = (games[role] ?: 0) + (r.intOrNull("games") ?: 0)
        }
        val main = games.entries.sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenBy { it.key }).firstOrNull()?.key ?: 0
        return when {
            isSupport(h) -> if (main == 1) 5 else 4
            main == 2 -> 2
            main == 3 -> 3
            else -> 1
        }
    }

    private suspend fun computePositions(rows: List<JsonObject>, base: Map<Int, Int>) {
        val map = HashMap(base)
        val ls = OpenDotaClient.LoadScope(allowStale = false)
        var unpersisted = 0
        for (h in rows) {
            val id = h.intOrNull("id") ?: continue
            if (DotaMeta.heroSlug(id) == null || map.containsKey(id)) continue
            val laneRows = try {
                val before = ls.fetched
                val el = od.getJson(ls, "/scenarios/laneRoles", mapOf("hero_id" to id.toString()), TTL_POSITIONS)
                // 慢慢来（约 24 次 / 分钟）：别把 OpenDota 每分钟 60 次的额度占满，留给页面上的请求
                if (ls.fetched > before) delay(2500L)
                el.asArrayOrNull()
            } catch (e: CancellationException) {
                throw e
            } catch (e: HttpException) {
                // 被限流了：等一分钟再继续
                if (e.code == 429) delay(60_000L)
                null
            } catch (_: Exception) {
                null
            }
            if (laneRows != null) {
                map[id] = lanePosition(h, laneRows)
                unpersisted++
                if (unpersisted >= 16) {
                    od.cacheStore(POS_KEY, positionsJson(map, false), TTL_POSITIONS)
                    unpersisted = 0
                    _positionVersion.value = _positionVersion.value + 1
                }
            }
        }
        val complete = rows.all { DotaMeta.heroSlug(it.intOrNull("id") ?: 0) == null || map.containsKey(it.intOrNull("id")) }
        od.cacheStore(POS_KEY, positionsJson(map, complete), TTL_POSITIONS)
        if (complete) positionsMemo = map
        _positionVersion.value = _positionVersion.value + 1
    }

    // ==================== 英雄详情 ====================

    /**
     * 英雄详情（概况）。Valve 的中文资料和 OpenDota 常量并行取；Valve 拿不到时用 OpenDota 的英文兜底（[HeroInfo.fromValve] = false），
     * 三样都拿不到（离线且没有缓存）才失败。
     */
    suspend fun loadHeroInfo(
        heroId: Int,
        onRefreshed: ((HeroInfo) -> Unit)? = null,
        onStatus: ((LoadStatus) -> Unit)? = null
    ): HeroInfo = od.loadCached(onRefreshed, onStatus) { scope ->
        val parts = coroutineScope {
            val v = async { attempt { valve.heroData(heroId) } }
            val ha = async { attempt { constants(scope, "hero_abilities").asObjectOrNull() } }
            val ab = async { attempt { constants(scope, "abilities").asObjectOrNull() } }
            val st = async { attempt { heroStats(scope) } }
            val zh = async { if (DotaMeta.knownHero(heroId) == null) attempt { valveZhNames(listOf(heroId))[heroId] } else Attempt<String?>(null, null) }
            val vr = v.await()
            val hr = ha.await()
            val ar = ab.await()
            val sr = st.await()
            HeroInfoParts(
                valve = vr.value, heroAbilities = hr.value, abilities = ar.value, statsRows = sr.value, zhName = zh.await().value,
                error = listOf(vr.error, hr.error, ar.error, sr.error).firstOrNull { it != null }
            )
        }
        val info = withContext(Dispatchers.Default) {
            HeroInfoBuilder.buildHeroInfo(heroId, parts.valve, parts.heroAbilities, parts.abilities, parts.statsRows, parts.zhName)
        }
        // Valve 的资料和 OpenDota 的常量都没拿到：页面没有技能可画，按失败处理（只有胜率时也显示，不留一片空白）
        if (!info.fromValve && info.abilities.isEmpty() && info.base.str == 0.0) {
            throw parts.error ?: IOException("英雄资料获取失败，请检查网络")
        }
        info
    }

    private class HeroInfoParts(
        val valve: JsonObject?,
        val heroAbilities: JsonObject?,
        val abilities: JsonObject?,
        val statsRows: JsonArray?,
        val zhName: String?,
        val error: Throwable?
    )

    /** 克制：OpenDota matchups（12 小时） */
    suspend fun loadHeroCounters(heroId: Int, onStatus: ((LoadStatus) -> Unit)? = null): HeroCounters = od.loadCached(onRefreshed = null, onStatus) { scope ->
        val rows = od.getJson(scope, "/heroes/$heroId/matchups", ttlMs = TTL_MATCHUPS).asArrayOrNull()
        HeroInfoBuilder.buildHeroCounters(rows)
    }

    /** 攻略：出装统计 + 胜率随时长（1 天）。时长拿不到不影响出装 */
    suspend fun loadHeroBuilds(heroId: Int, onStatus: ((LoadStatus) -> Unit)? = null): HeroBuilds = od.loadCached(onRefreshed = null, onStatus) { scope ->
        coroutineScope {
            val popDef = async { tryOrNull { od.getJson(scope, "/heroes/$heroId/itemPopularity", ttlMs = TTL_BUILDS).asObjectOrNull() } }
            val durDef = async { tryOrNull { od.getJson(scope, "/heroes/$heroId/durations", ttlMs = TTL_BUILDS).asArrayOrNull() } }
            HeroInfoBuilder.buildHeroBuilds(popDef.await(), durDef.await())
        }
    }

    /**
     * 改动：最近 14 个补丁里这个英雄的改动，最多列 8 个有改动的（Valve 补丁说明，1 天）。
     * 补丁列表拿不到（离线且没有缓存）才算失败。
     */
    suspend fun loadHeroChanges(heroId: Int): List<PatchChanges> {
        val patches = patchListOrThrow()
        val scope = OpenDotaClient.LoadScope(allowStale = true)
        val abilityIds = tryOrNull { constants(scope, "ability_ids").asObjectOrNull() }
        val abilities = tryOrNull { constants(scope, "abilities").asObjectOrNull() }
        val valveHero = tryOrNull { valve.heroData(heroId) }
        val out = ArrayList<PatchChanges>()
        for ((version, ts) in patches.asReversed().take(14)) {
            if (out.size >= 8) break
            val notes = tryOrNull { valve.patchNotes(version) } ?: continue
            val heroNotes = HeroInfoBuilder.heroNotes(heroId, notes, abilityIds, abilities, valveHero) ?: continue
            out += PatchChanges(version, HeroInfoBuilder.patchDate(ts), heroNotes)
        }
        return out
    }

    /** (版本, 发布时间) 列表，旧 → 新 */
    private suspend fun patchListOrThrow(): List<Pair<String, Long>> {
        val list = tryOrNull { valve.patchList() } ?: throw IOException("补丁说明获取失败，请检查网络")
        return list.mapNotNull { el ->
            val p = el.asObjectOrNull() ?: return@mapNotNull null
            p.strOrNull("patch_number")?.let { it to (p.longOrNull("patch_timestamp") ?: 0L) }
        }
    }

    // ==================== 物品 ====================

    private val _itemRates = MutableStateFlow<Map<Int, ItemRate>>(emptyMap())

    /** 已经算出的物品胜率：编号 → 胜率。页面订阅它，后台逐件取胜率时列表原地更新 */
    val itemRates: StateFlow<Map<Int, ItemRate>> = _itemRates

    private val _itemRateDone = MutableStateFlow<Set<Int>>(emptySet())

    /** 已经查过的物品（有样本的进 [itemRates]，没样本的什么也不进）：页面据此判断"后台还在统计"还是"这件就是没有样本" */
    val itemRateDone: StateFlow<Set<Int>> = _itemRateDone

    /**
     * 一件物品的胜率（最多一次 OpenDota 请求，缓存 1 天）。消耗品 / 没有样本返回 null（页面上显示 --）。
     * 返回是否真的发了请求（[warmItemRates] 据此留间隔）。
     */
    private suspend fun loadItemRate(itemId: Int): Pair<ItemRate?, Boolean> {
        _itemRates.value[itemId]?.let { return it to false }
        val info = ItemInfo.items[itemId] ?: return null to false
        if (info.key.isEmpty() || info.category == "consumable") return null to false
        val ls = OpenDotaClient.LoadScope(allowStale = true)
        val rows = tryOrNull { od.getJson(ls, "/scenarios/itemTimings", mapOf("item" to info.key), TTL_ITEM_RATE) }
        val fetched = ls.fetched > 0
        // 拿到了接口的答复（哪怕是空数组）就算查过：这件今天不再请求
        if (rows != null) _itemRateDone.value = _itemRateDone.value + itemId
        val rate = HeroInfoBuilder.itemRate(rows.asArrayOrNull()) ?: return null to fetched
        _itemRates.value = _itemRates.value + (itemId to rate)
        return rate to fetched
    }

    /** 等一件物品的胜率（物品详情页用）；拿不到为 null */
    suspend fun itemRate(itemId: Int): ItemRate? = loadItemRate(itemId).first

    /**
     * 后台逐件取物品胜率：每 1.2 秒最多一次请求（OpenDota 每分钟 60 次），算出一辆就发布到 [itemRates]。
     * 只取调用方给的这几件（当前页签看得见的，最多 [limit] 件），已经查过的不再请求；调用方的协程取消时（切页签 / 离开页面）随之停止。
     */
    suspend fun warmItemRates(itemIds: List<Int>, limit: Int = 40) {
        var sent = 0
        for (id in itemIds.distinct()) {
            val info = ItemInfo.items[id] ?: continue
            if (info.key.isEmpty() || info.category == "consumable" || id in _itemRateDone.value) continue
            if (sent >= limit) break
            val (_, fetched) = loadItemRate(id)
            if (fetched) {
                sent++
                delay(1200L)
            }
        }
    }

    /** 这件物品在最近 12 个补丁里的改动，最多 6 个（1 天） */
    suspend fun loadItemChanges(itemId: Int): List<PatchChanges> {
        val patches = patchListOrThrow()
        val out = ArrayList<PatchChanges>()
        for ((version, ts) in patches.asReversed().take(12)) {
            if (out.size >= 6) break
            val notes = tryOrNull { valve.patchNotes(version) } ?: continue
            val lines = HeroInfoBuilder.itemNotes(itemId, notes)
            if (lines.isEmpty()) continue
            out += PatchChanges(version, HeroInfoBuilder.patchDate(ts), listOf(ChangeNote("", "", lines)))
        }
        return out
    }

    companion object {
        private const val POS_KEY = "d2pulse://hero-positions"
        private val TTL_POSITIONS = 12L * 3600_000
        private val TTL_HEROSTATS = 4L * 3600_000
        private val TTL_CONSTANTS = 7L * 24 * 3600_000
        private val TTL_MATCHUPS = 12L * 3600_000
        private val TTL_BUILDS = 24L * 3600_000
        private val TTL_ITEM_RATE = 24L * 3600_000
    }
}
