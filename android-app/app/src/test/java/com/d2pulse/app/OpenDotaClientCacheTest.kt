package com.d2pulse.app

import com.d2pulse.app.model.BoundAccount
import com.d2pulse.app.model.GameModeFilter
import com.d2pulse.app.model.MatchDetail
import com.d2pulse.app.model.PlayerOverview
import com.d2pulse.app.network.HttpException
import com.d2pulse.app.network.LoadStatus
import com.d2pulse.app.network.OpenDotaClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * OpenDotaClient 的本地缓存行为（纯 JVM，不依赖 Android）。
 * 用本地的假 OpenDota 服务验证：新鲜缓存不联网、过期缓存先返回再后台刷新、断网兜底、并发请求合并。
 */
class OpenDotaClientCacheTest {
    @get:Rule
    val timeout: Timeout = Timeout(90, TimeUnit.SECONDS)

    private lateinit var server: FakeServer
    private lateinit var cacheDir: File
    private val totalRequests = AtomicInteger()
    private val hits = ConcurrentHashMap<String, AtomicInteger>()
    private val parsedMatches = ConcurrentHashMap.newKeySet<Long>()
    // path -> 每次请求的查询串（不含问号）
    private val queries = ConcurrentHashMap<String, MutableList<String>>()

    /** 这些账号的资料接口返回 404（OpenDota 对不存在或未收录的账号就是这样） */
    private val notFoundAccounts = ConcurrentHashMap.newKeySet<String>()

    /** 路径以这些后缀结尾的接口返回 500 */
    private val failSuffixes = ConcurrentHashMap.newKeySet<String>()

    /** /players/{id}/ratings 的返回 */
    @Volatile
    private var ratingsJson = "[]"

    /** 带查询串的 /players/{id}/matches 的返回（段位走势 / 对局列表），为空时用默认的一条 */
    @Volatile
    private var matchesJson: String? = null

    /** 查询串带 lobby_type=7 的 /players/{id}/matches（天梯对局）的返回，为空时退回 matchesJson / 默认 */
    @Volatile
    private var rankedMatchesJson: String? = null

    /** /players/{id} 的返回，为空时用默认的（统帅 I） */
    @Volatile
    private var profileJson: String? = null

    /** 对局详情是否带 BP / 段位 / 中立物品等新字段 */
    @Volatile
    private var richMatch = false

    @Volatile
    private var matchStartTime = 1_700_000_000L

    @Volatile
    private var version = 1

    @Volatile
    private var failAll = false

    @Volatile
    private var failCatalog = false

    @Volatile
    private var delayMs = 0L

    private fun newClient(apiKey: String = "") =
        OpenDotaClient({ "http://127.0.0.1:${server.port}/api" }, { apiKey }, cacheDir)

    private fun matchJson(id: Long): String {
        if (richMatch) return richMatchJson(id)
        val parsed = id in parsedMatches
        val taken = if (parsed) ""","damage_taken":{"npc_dota_hero_axe":100},"teamfight_participation":0.5""" else ""
        return """{"match_id":$id,"radiant_win":true,"start_time":$matchStartTime,"duration":1800,"radiant_score":20,"dire_score":10,
            ${if (parsed) """"teamfights":[],"objectives":[],"chat":[],"radiant_gold_adv":[1,2],""" else ""}
            "players":[
              {"player_slot":0,"account_id":11,"personaname":"A","hero_id":1,"level":20,"kills":10,"deaths":1,"assists":5,"gold_per_min":600,"net_worth":20000,"hero_damage":30000,"tower_damage":2000,"item_0":1,"item_1":2,"item_2":99999,"item_3":88888,"item_4":0,"aghanims_shard":1$taken},
              {"player_slot":128,"account_id":null,"hero_id":2,"level":18,"kills":3,"deaths":8,"assists":4,"gold_per_min":400,"net_worth":15000,"hero_damage":12000,"tower_damage":500$taken}
            ]}"""
    }

    /** OpenDota 新版对局详情的结构：没有 teamfights / 承伤，但有 BP、段位、开黑人数、背包、中立物品、百分位 */
    private fun richMatchJson(id: Long): String = """{"match_id":$id,"radiant_win":true,"start_time":$matchStartTime,"duration":1800,"radiant_score":20,"dire_score":10,
        "picks_bans":[{"is_pick":true,"hero_id":75,"team":1,"order":0},{"is_pick":false,"hero_id":21,"team":0,"order":1},{"is_pick":true,"hero_id":1,"team":0,"order":2}],
        "players":[
          {"player_slot":0,"account_id":11,"personaname":"A","hero_id":1,"level":20,"kills":10,"deaths":1,"assists":5,"gold_per_min":600,"net_worth":20000,"hero_damage":30000,"tower_damage":2000,"item_0":1,"item_2":63,"backpack_0":34,"backpack_1":0,"item_neutral":0,"rank_tier":74,"party_size":0,"benchmarks":{"gold_per_min":{"pct":0.876,"raw":600},"hero_damage_per_min":{"pct":0.5,"raw":900}}},
          {"player_slot":128,"account_id":null,"hero_id":2,"level":18,"kills":3,"deaths":8,"assists":4,"gold_per_min":400,"net_worth":15000,"hero_damage":12000,"tower_damage":500,"item_0":116,"backpack_1":1,"item_neutral":1882,"rank_tier":null,"party_size":3,"benchmarks":{}}
        ]}"""

    /** 假的 OpenDota 接口：按路径返回预设 JSON；failAll 时全部返回 500（模拟断网/服务不可用） */
    private fun handle(method: String, target: String): Pair<Int, String> {
        totalRequests.incrementAndGet()
        val path = target.substringBefore('?')
        val query = target.substringAfter('?', "")
        hits.computeIfAbsent(path) { AtomicInteger() }.incrementAndGet()
        // 值用 computeIfAbsent + 同步列表：同一个路径的两个请求（例如两次 /wl）是并发到达的
        queries.computeIfAbsent(path) { Collections.synchronizedList(mutableListOf()) }.add(query)
        if (delayMs > 0) Thread.sleep(delayMs)
        if (failAll) return 500 to "{}"
        if (failSuffixes.any { path.endsWith(it) }) return 500 to "{}"
        val accountMatch = Regex("^/api/players/(\\d+)(/.*)?$").matchEntire(path)
        if (accountMatch != null && accountMatch.groupValues[1] in notFoundAccounts) return 404 to """{"error":"Not Found"}"""
        val body = when {
            method == "POST" -> "{}"
            // OpenDota 的装备清单：只列一个"内置表里没有的新装备"，用来验证兜底
            path == "/api/constants/items" ->
                if (failCatalog) return 500 to "{}" else """[{"id":99999,"dname":"Brand New Item","img":"/apps/dota2/images/dota_react/items/brand_new.png?t=1"}]"""
            Regex("^/api/players/\\d+$").matches(path) ->
                profileJson ?: """{"profile":{"account_id":100,"personaname":"P"},"rank_tier":40}"""
            path.endsWith("/ratings") -> ratingsJson
            path.endsWith("/wl") -> """{"win":${version * 10},"lose":3}"""
            path.endsWith("/matches") -> {
                // 带查询串（段位走势 / 对局列表）时用专门的样本；天梯对局（lobby_type=7）可以单独指定
                val ranked = if (rankedMatchesJson != null && query.split('&').contains("lobby_type=7")) rankedMatchesJson else null
                val custom = ranked ?: matchesJson
                if (custom != null && query.isNotEmpty()) custom
                else """[{"match_id":1,"player_slot":0,"radiant_win":true,"kills":1,"deaths":2,"assists":3,"hero_id":1,"duration":600,"start_time":1700000000,"party_size":2}]"""
            }
            path.endsWith("/totals") -> "[]"
            Regex("^/api/matches/\\d+$").matches(path) -> matchJson(path.substringAfterLast('/').toLong())
            else -> "{}"
        }
        return 200 to body
    }

    @Before
    fun setUp() {
        server = FakeServer { method, path -> handle(method, path) }
        cacheDir = createTempDir("d2pulse-cache-test")
    }

    @After
    fun tearDown() {
        server.close()
        cacheDir.deleteRecursively()
    }

    /** 把缓存目录里所有记录的"新鲜截止时间"改到过去，模拟 TTL 过期 */
    private fun expireAll() {
        cacheDir.listFiles { f -> f.name.endsWith(".json") }?.forEach { file ->
            val text = file.readText()
            file.writeText(Regex(""""f":\d+""").replace(text, "\"f\":1"))
        }
    }

    private suspend fun awaitUntil(timeoutMs: Long = 20_000, condition: () -> Boolean) {
        withTimeout(timeoutMs) {
            while (!condition()) delay(20)
        }
    }

    @Test
    fun coldLoad_hitsNetworkAndWritesToDisk() = runBlocking<Unit> {
        val overview = newClient().loadPlayerOverview("100", GameModeFilter.RANKED, null)

        assertEquals("概览需要 4 个接口", 4, totalRequests.get())
        assertEquals(10, overview.wins)
        assertEquals("P", overview.personaName)
        val cachedFiles = cacheDir.listFiles { f -> f.name.endsWith(".json") }?.size ?: 0
        assertEquals("接口响应应全部落盘", 4, cachedFiles)
    }

    /** 清空磁盘缓存和请求计数，让下一个客户端重新联网 */
    private fun forgetCache() {
        cacheDir.deleteRecursively()
        cacheDir = createTempDir("d2pulse-cache-test")
        totalRequests.set(0)
        queries.clear()
    }

    @Test
    fun mmr_isAutoEstimated_fromTheMedalPlusTheTenMostRecentRankedMatches() = runBlocking<Unit> {
        profileJson = """{"profile":{"account_id":100,"personaname":"P"},"rank_tier":74}"""
        // 默认对局列表里有 1 场无 average_rank 的胜利（player_slot=0, radiant_win=true）：超凡IV 中点 5320 + 25 = 5345
        val singleWin = newClient().loadPlayerOverview("100", GameModeFilter.RANKED, null)
        assertEquals(5345, singleWin.displayMmr)
        assertEquals("5220~5420", singleWin.mmrRefRange)
        assertEquals(25, singleWin.recentMmrDelta)

        // 最近 12 场天梯全胜且前 10 场 average_rank=75：估算推到超凡IV 上沿，但不出星（5220 ~ 5419）
        rankedMatchesJson = "[" + (1..12).joinToString(",") { i ->
            """{"match_id":$i,"player_slot":0,"radiant_win":true,"kills":1,"deaths":2,"assists":3,"hero_id":1,"duration":600,"start_time":${1700000000 + i},"party_size":2,"average_rank":${if (i <= 10) 75 else 73}}"""
        } + "]"
        forgetCache()
        val ranked = newClient().loadPlayerOverview("100", GameModeFilter.RANKED, null)
        assertEquals(5419, ranked.displayMmr)
        assertEquals(250, ranked.recentMmrDelta)
        assertEquals("天梯页签直接用页面的对局列表，不多发请求", 4, totalRequests.get())

        // 其他模式页面的对局列表没有天梯样本：另外取最近 20 场天梯对局来估算，结果和天梯页签一致
        forgetCache()
        val normal = newClient().loadPlayerOverview("100", GameModeFilter.NORMAL, null)
        assertEquals(ranked.displayMmr, normal.displayMmr)
        assertEquals(ranked.recentMmrDelta, normal.recentMmrDelta)
        assertEquals("匹配模式的对局列表不受影响", 1, normal.matches.size)
        assertEquals("比平时多取一次天梯对局", 5, totalRequests.get())
        assertTrue(
            "取的是和天梯页签相同的请求: ${queries["/api/players/100/matches"]}",
            queries["/api/players/100/matches"]!!.any { it.split('&').toSet() == setOf("lobby_type=7", "limit=20") }
        )

        // 首页账号卡片：取同样的最近 20 场天梯，估算分数与玩家页完全一致
        forgetCache()
        val card = newClient().loadBoundAccountCards(listOf(BoundAccount("100"))).single()
        assertEquals(5419, card.displayMmr)

        // 取不到天梯对局（空数组）：退回星的中点（超凡IV = 5320），不报错
        rankedMatchesJson = "[]"
        forgetCache()
        assertEquals(5320, newClient().loadPlayerOverview("100", GameModeFilter.NORMAL, null).displayMmr)
    }

    @Test
    fun homeCardMmr_equalsThePlayerPageMmr_forTheSameTenMatches() = runBlocking<Unit> {
        profileJson = """{"profile":{"account_id":100,"personaname":"P"},"rank_tier":74}"""
        // 超凡IV（74），最新 1 场刚打完未解析（average_rank=null）+ 10 场有效样本 + 2 场更早对局
        val avgRanks = listOf(74, 74, 74, 75, 74, 74, 74, 75, 74, 74)
        val rows: List<Int?> = listOf(null) + avgRanks + listOf(40, 40)
        rankedMatchesJson = rows.mapIndexed { i, avg ->
            val avgField = avg?.let { ""","average_rank":$it""" }.orEmpty()
            """{"match_id":${i + 1},"player_slot":0,"radiant_win":true,"kills":1,"deaths":2,"assists":3,"hero_id":1,"duration":600,"start_time":${1700000000 + i},"party_size":2$avgField}"""
        }.joinToString(prefix = "[", postfix = "]")

        val overview = newClient().loadPlayerOverview("100", GameModeFilter.RANKED, null)
        forgetCache()
        val card = newClient().loadBoundAccountCards(listOf(BoundAccount("100"))).single()

        assertEquals(5419, overview.displayMmr)
        assertEquals("首页卡片和玩家页参考同样的天梯样本，分数必须一致", overview.displayMmr, card.displayMmr)
        assertEquals(
            "首页卡片取的是和玩家页「天梯」页签相同的最近 20 场天梯（同一个请求，共用缓存）",
            listOf(setOf("lobby_type=7", "limit=20")),
            queries["/api/players/100/matches"]!!.map { it.split('&').toSet() }
        )
    }

    @Test
    fun freshCache_skipsNetworkAndDoesNotRefresh() = runBlocking<Unit> {
        val client = newClient()
        client.loadPlayerOverview("100", GameModeFilter.RANKED, null)
        val before = totalRequests.get()
        version = 2
        var refreshed: PlayerOverview? = null

        val overview = client.loadPlayerOverview("100", GameModeFilter.RANKED, null, onRefreshed = { refreshed = it })

        assertEquals("新鲜缓存应直接返回", 10, overview.wins)
        delay(500)
        assertEquals("新鲜缓存不应再请求网络", before, totalRequests.get())
        assertNull("新鲜缓存不应触发后台刷新", refreshed)
    }

    @Test
    fun staleCache_returnsOldDataFirstThenRefreshesInBackground() = runBlocking<Unit> {
        val client = newClient()
        client.loadPlayerOverview("100", GameModeFilter.RANKED, null)
        version = 2
        client.refreshPlayer("100")
        var refreshed: PlayerOverview? = null

        // 新建 client 模拟进程重启：内存为空，只能从磁盘读到已过期的记录
        val overview = newClient().loadPlayerOverview("100", GameModeFilter.RANKED, null, onRefreshed = { refreshed = it })

        assertEquals("过期数据应先立即返回", 10, overview.wins)
        awaitUntil { refreshed != null }
        assertEquals("后台刷新应带来最新数据", 20, refreshed!!.wins)
    }

    @Test
    fun refreshPlayer_invalidatesAllEndpointsWhenApiKeyConfigured() = runBlocking<Unit> {
        // 配置了 api_key 后每个接口地址的查询参数各不相同，刷新仍要把该玩家名下的全部接口标记为过期
        val client = newClient(apiKey = "secret")
        client.loadPlayerOverview("100", GameModeFilter.RANKED, null)
        version = 2
        client.refreshPlayer("100")
        var refreshed: PlayerOverview? = null

        // 新建 client 模拟进程重启：内存为空，只能从磁盘读到已过期的记录
        val overview = newClient(apiKey = "secret").loadPlayerOverview("100", GameModeFilter.RANKED, null, onRefreshed = { refreshed = it })

        assertEquals("过期数据应先立即返回", 10, overview.wins)
        awaitUntil { refreshed != null }
        assertEquals("后台刷新应取到该玩家名下每个接口的最新数据", 20, refreshed!!.wins)
    }

    @Test
    fun staleCache_withoutCallback_loadsLatestFromNetwork() = runBlocking<Unit> {
        val client = newClient()
        client.loadPlayerOverview("100", GameModeFilter.RANKED, null)
        version = 2
        client.refreshPlayer("100")

        // 不传 onRefreshed：过期数据只在网络失败时兜底，正常情况下同步取最新数据
        val overview = client.loadPlayerOverview("100", GameModeFilter.RANKED, null)

        assertEquals(20, overview.wins)
    }

    @Test
    fun offline_fallsBackToStaleCache() = runBlocking<Unit> {
        val client = newClient()
        client.loadPlayerOverview("100", GameModeFilter.RANKED, null)
        failAll = true
        client.refreshPlayer("100")
        var refreshed: PlayerOverview? = null

        val stale = client.loadPlayerOverview("100", GameModeFilter.RANKED, null, onRefreshed = { refreshed = it })

        assertEquals("断网时应返回缓存数据", 10, stale.wins)
        delay(1000)
        assertNull("后台刷新失败时不应回调", refreshed)
        assertEquals("断网且无回调时应退回过期缓存", 10, client.loadPlayerOverview("100", GameModeFilter.RANKED, null).wins)
        val error = runCatching { client.loadPlayerOverview("999", GameModeFilter.RANKED, null) }.exceptionOrNull()
        assertNotNull("断网且没有缓存时应抛错", error)
    }

    @Test
    fun matchDetail_isNotConfusedWithMatchList() = runBlocking<Unit> {
        val detail = newClient().loadMatchDetail("777")

        assertEquals(1, detail.radiant.size)
        assertEquals(1, detail.dire.size)
        assertTrue(hits.containsKey("/api/matches/777"))
        assertFalse(hits.containsKey("/api/players/777/matches"))
    }

    @Test
    fun matchDetail_expiredEntry_isRefreshedInBackground() = runBlocking<Unit> {
        val first = newClient().loadMatchDetail("777")
        assertNull("这份样本没有承伤数据", first.radiant[0].damageTaken)

        expireAll()
        parsedMatches.add(777L)
        var refreshed: MatchDetail? = null

        // 新建 client 模拟进程重启，从磁盘读到已过期的记录
        val stale = newClient().loadMatchDetail("777", onRefreshed = { refreshed = it })

        assertNull("先显示的是旧数据", stale.radiant[0].damageTaken)
        awaitUntil { refreshed != null }
        assertEquals("后台应重取到带承伤的数据", 100, refreshed!!.radiant[0].damageTaken)
    }

    /** 读出某条缓存记录的"新鲜窗口"（写入时间到过期时间），用于核对 TTL */
    private fun freshWindow(matchId: String): Long? {
        val marker = "/api/matches/$matchId\""
        cacheDir.listFiles { f -> f.name.endsWith(".json") }!!.forEach { file ->
            val head = file.readLines().first()
            if (head.contains(marker)) {
                val s = Regex("\"s\":(\\d+)").find(head)!!.groupValues[1].toLong()
                val f = Regex("\"f\":(\\d+)").find(head)!!.groupValues[1].toLong()
                return f - s
            }
        }
        return null
    }

    @Test
    fun matchDetail_cacheLifeDependsOnWhenTheMatchEnded_notOnTeamfights() = runBlocking<Unit> {
        // OpenDota 对新对局已经不返回 teamfights：不能再用"有没有这个字段"决定缓存多久（否则每场对局 10 分钟后都会被反复重取）
        val now = System.currentTimeMillis() / 1000
        matchStartTime = now - 5 * 60
        newClient().loadMatchDetail("801")
        matchStartTime = now - 3 * 86_400L
        newClient().loadMatchDetail("802")

        val recent = freshWindow("801")!!
        val old = freshWindow("802")!!
        assertTrue("刚结束的对局只缓存 10 分钟: $recent", recent in (9 * 60_000L)..(11 * 60_000L))
        assertTrue("老对局缓存 30 天: $old", old in (29L * 24 * 3600_000)..(31L * 24 * 3600_000))
    }

    @Test
    fun matchDetail_forceBypassesTheCache() = runBlocking<Unit> {
        val client = newClient()
        client.loadMatchDetail("900")
        val afterFirst = totalRequests.get()
        client.loadMatchDetail("900")
        assertEquals("新鲜缓存不应再请求", afterFirst, totalRequests.get())

        client.loadMatchDetail("900", force = true)
        assertEquals("下拉刷新（force）应重新向 OpenDota 拉取", afterFirst + 1, totalRequests.get())
    }

    /** 读出某个接口缓存记录的"新鲜窗口"（毫秒），核对 TTL；[marker] 是缓存键（接口地址）里独一无二的片段 */
    private fun freshWindowOf(marker: String): Long? {
        cacheDir.listFiles { f -> f.name.endsWith(".json") }!!.forEach { file ->
            val head = file.readLines().first()
            if (head.contains(marker)) {
                val s = Regex("\"s\":(\\d+)").find(head)!!.groupValues[1].toLong()
                val f = Regex("\"f\":(\\d+)").find(head)!!.groupValues[1].toLong()
                return f - s
            }
        }
        return null
    }

    @Test
    fun esportsEndpoints_areCachedOnlyAsLongAsTheirDataStaysValid() = runBlocking<Unit> {
        newClient().loadEsportsOverview()
        // 进行中的对局只缓存 1 分钟（再长会把已经打完的对局当成"直播中"）
        assertEquals(60_000L, freshWindowOf("/api/live\""))
        assertEquals(5 * 60_000L, freshWindowOf("/api/proMatches\""))
        assertEquals("赛事名录基本不变，缓存 1 天", 24 * 3600_000L, freshWindowOf("/api/leagues\""))
        newClient().loadLeagueDetail("5")
        assertEquals("赛事历史列表缓存 10 分钟", 10 * 60_000L, freshWindowOf("/api/leagues/5/matches\""))
    }

    @Test
    fun esportsOverview_failsOnlyWhenTheResultsCannotBeLoaded() = runBlocking<Unit> {
        // /live 拿不到：只是没有"进行中"，赛果和赛事照常
        failSuffixes.add("/live")
        val overview = newClient().loadEsportsOverview()
        assertTrue(overview.live.isEmpty())

        // 赛果拿不到：整页都是空的，应当报错让页面提示重试，而不是显示"最近没有比赛"
        failSuffixes.add("/proMatches")
        forgetCache()
        val error = runCatching { newClient().loadEsportsOverview() }.exceptionOrNull()
        assertTrue("赛果拉取失败不能被当成'没有比赛': $error", error is HttpException && error.code == 500)

        // 赛事详情：历史列表拿不到同样报错（否则会把一个赛事显示成"还没有打完的比赛"）
        failSuffixes.remove("/proMatches")
        failSuffixes.add("/matches")
        forgetCache()
        val leagueError = runCatching { newClient().loadLeagueDetail("5") }.exceptionOrNull()
        assertTrue("赛事历史拉取失败不能被当成'没有比赛': $leagueError", leagueError is HttpException && leagueError.code == 500)
    }

    @Test
    fun matchDetail_parsesDraftRankPartyItemsAndBenchmarks() = runBlocking<Unit> {
        richMatch = true
        val d = newClient().loadMatchDetail("910")

        assertEquals(3, d.draft.size)
        assertEquals(listOf(0, 1, 2), d.draft.map { it.order })
        assertEquals(listOf(true, false, true), d.draft.map { it.isPick })
        assertEquals(listOf(false, true, true), d.draft.map { it.radiant })
        assertEquals("沉默术士", d.draft[0].heroName)
        assertEquals("沉默", d.draft[0].heroShort)
        assertTrue(d.draft[0].heroIconUrl.contains("silencer"))
        assertEquals("风行者", d.draft[1].heroName)

        val a = d.radiant[0]
        assertEquals(74, a.rankTier)
        assertEquals("超凡IV", a.rankShort)
        assertEquals(5320, a.estimatedMmr)
        assertEquals("party_size = 0 也按 1 人（单排）处理", 1, a.partySize)
        assertEquals(listOf("跳刀", "假腿"), a.items.map { it.name })
        assertEquals(listOf("小魔棒"), a.backpack.map { it.name })
        assertNull(a.neutralItem)
        assertEquals(mapOf("gold_per_min" to 88, "hero_damage_per_min" to 50), a.benchmarks)
        assertNull("OpenDota 不再提供承伤", a.damageTaken)

        val b = d.dire[0]
        assertEquals("", b.rankShort)
        assertNull(b.estimatedMmr)
        assertEquals(3, b.partySize)
        assertEquals(listOf("BKB"), b.items.map { it.name })
        assertEquals(listOf("跳刀"), b.backpack.map { it.name })
        assertEquals("污秽小瓶", b.neutralItem!!.name)
        assertTrue(b.neutralItem!!.iconUrl.contains("vile_phial"))
        assertEquals(emptyMap<String, Int>(), b.benchmarks)
        assertEquals(1_700_000_000L, d.startTime)
    }

    @Test
    fun overview_unknownAccount_isReportedAsNotFound_insteadOfFailing() = runBlocking<Unit> {
        notFoundAccounts.add("404")
        val ov = newClient().loadPlayerOverview("404", GameModeFilter.RANKED, null)
        assertTrue(!ov.hasProfile)
        assertTrue(!ov.isPublic)
        assertTrue(ov.matches.isEmpty())
    }

    @Test
    fun overview_matchListFailure_isAnError_notAnEmptyList() = runBlocking<Unit> {
        failSuffixes.add("/matches")
        val error = runCatching { newClient().loadPlayerOverview("100", GameModeFilter.RANKED, null) }.exceptionOrNull()
        assertTrue("对局列表拉取失败不能被当成'没有对局': $error", error is HttpException && error.code == 500)
    }

    @Test
    fun matchList_passesFiltersAndPagingToOpenDota() = runBlocking<Unit> {
        val page = newClient().loadMatchList("100", GameModeFilter.RANKED, offset = 20, heroId = 101, days = 30)

        val q = queries["/api/players/100/matches"]!!.single()
        for (expected in listOf("lobby_type=7", "limit=20", "offset=20", "hero_id=101", "date=30")) {
            assertTrue("缺少参数 $expected: $q", q.split('&').contains(expected))
        }
        assertEquals(1, page.matches.size)
        assertFalse("返回条数少于 limit 说明没有下一页", page.hasMore)
        val m = page.matches[0]
        assertEquals(1_700_000_000L, m.startTime)
        assertEquals(2, m.partySize)
        assertEquals(1, m.heroId)
        assertEquals("2人开黑", m.party)
    }

    @Test
    fun rankTrend_prefersRatingsHistory_thenFallsBackToMatchAverageRank() = runBlocking<Unit> {
        val day0 = System.currentTimeMillis() / 1000 / 86_400 * 86_400
        matchesJson = """[
            {"match_id":1,"start_time":${day0 + 3600},"average_rank":73,"hero_id":1,"player_slot":0,"radiant_win":true,"kills":1,"deaths":1,"assists":1,"duration":600},
            {"match_id":2,"start_time":${day0 + 600},"average_rank":75,"hero_id":1,"player_slot":0,"radiant_win":true,"kills":1,"deaths":1,"assists":1,"duration":600},
            {"match_id":3,"start_time":${day0 - 86_400 + 100},"average_rank":74,"hero_id":1,"player_slot":0,"radiant_win":true,"kills":1,"deaths":1,"assists":1,"duration":600}
        ]"""
        val fromMatches = newClient().loadRankTrend("100")
        assertEquals("没有段位历史时按对局平均段位估算", "matches", fromMatches.source)
        assertEquals(2, fromMatches.points.size)
        assertEquals(74, fromMatches.points[0].rankTier)
        assertTrue(queries["/api/players/100/ratings"]!!.single().isEmpty())

        ratingsJson = """[{"time":"2025-12-07T06:17:44.920Z","rank_tier":65},{"time":"2026-11-27T12:15:02.735Z","rank_tier":74}]"""
        // 换一个缓存目录：段位历史缓存 1 小时，不换会读到上一次的空数组
        cacheDir.deleteRecursively()
        val fromHistory = newClient().loadRankTrend("100")
        assertEquals("history", fromHistory.source)
        // 最近一次变化（11-27）之后还在打天梯：补一个"段位未变"的点，时间 = 最近一场对局
        assertEquals(2, fromHistory.changes)
        assertEquals(3, fromHistory.points.size)
        assertEquals("超凡IV", fromHistory.points[1].rankShort)
        assertEquals(day0 + 3600, fromHistory.points[2].time)
        assertEquals("超凡IV", fromHistory.points[2].rankShort)
        assertTrue(fromHistory.hasData)
    }

    @Test
    fun loadStatus_reportsStaleThenRefreshed_andRefreshFailedWhenOffline() = runBlocking<Unit> {
        val client = newClient()
        client.loadPlayerOverview("100", GameModeFilter.RANKED, null)
        client.refreshPlayer("100")
        version = 2
        val statuses = Collections.synchronizedList(mutableListOf<LoadStatus>())
        var refreshed = 0

        val first = newClient().loadPlayerOverview(
            "100", GameModeFilter.RANKED, null,
            onRefreshed = { refreshed++ },
            onStatus = { statuses.add(it) }
        )
        assertEquals(10, first.wins)
        awaitUntil { statuses.contains(LoadStatus.Refreshed) }
        assertTrue("第一个状态是 Stale（先返回了过期缓存）: $statuses", statuses[0] is LoadStatus.Stale)
        assertEquals("刷新成功后交给页面最新数据", 1, refreshed)

        // 断网：后台刷新失败 → RefreshFailed，页面继续显示旧数据（上一步刷新后的 20 胜），且不会误报"已刷新"
        expireAll()
        version = 3
        failAll = true
        val offline = Collections.synchronizedList(mutableListOf<LoadStatus>())
        var offlineRefreshed = 0
        val second = newClient().loadPlayerOverview(
            "100", GameModeFilter.RANKED, null,
            onRefreshed = { offlineRefreshed++ },
            onStatus = { offline.add(it) }
        )
        assertEquals(20, second.wins)
        awaitUntil { offline.lastOrNull() is LoadStatus.RefreshFailed }
        assertTrue("断网时不应出现 Refreshed: $offline", offline.none { it is LoadStatus.Refreshed })
        assertEquals(0, offlineRefreshed)
        assertTrue(offline.first() is LoadStatus.Stale)
        val failed = offline.last() as LoadStatus.RefreshFailed
        assertTrue("失败时会带上缓存年龄: $failed", failed.ageMs > 0L)

        // 没开"先旧后新"的调用：断网直接拿到缓存，同时被告知这是刷新失败的旧数据
        val plain = Collections.synchronizedList(mutableListOf<LoadStatus>())
        val third = newClient().loadPlayerOverview("100", GameModeFilter.RANKED, null, onStatus = { plain.add(it) })
        assertEquals(20, third.wins)
        assertTrue(plain.toString(), plain.single() is LoadStatus.RefreshFailed)
    }

    @Test
    fun matchDetail_itemsHaveNamesAndIcons() = runBlocking<Unit> {
        val detail = newClient().loadMatchDetail("777")
        val items = detail.radiant[0].items

        // 空格(0)被跳过；内置表里的用中文名，表里没有的用运行时清单，清单里也没有的退回 "#编号"；魔晶补在末尾
        assertEquals(listOf("跳刀", "利刃", "Brand New Item", "#88888", "魔晶"), items.map { it.name })
        assertTrue(items[0].iconUrl.endsWith("/items/blink.png"))
        assertTrue(items[2].iconUrl.endsWith("/items/brand_new.png"))
        assertEquals("", items[3].iconUrl)
        assertTrue(items[4].iconUrl.endsWith("/items/aghanims_shard.png"))
        assertEquals("装备清单应只请求一次", 1, hits["/api/constants/items"]?.get() ?: 0)
    }

    @Test
    fun matchDetail_stillLoadsWhenTheItemCatalogIsUnavailable() = runBlocking<Unit> {
        failCatalog = true
        val items = newClient().loadMatchDetail("777").radiant[0].items

        assertEquals(listOf("跳刀", "利刃", "#99999", "#88888", "魔晶"), items.map { it.name })
        assertEquals("", items[2].iconUrl)
        assertTrue(items[0].iconUrl.isNotBlank())
    }

    @Test
    fun concurrentIdenticalLoads_shareOneRequestPerUrl() = runBlocking<Unit> {
        val client = newClient()
        delayMs = 300
        val results = (1..8).map {
            async(Dispatchers.Default) { client.loadPlayerOverview("555", GameModeFilter.RANKED, null) }
        }.awaitAll()
        delayMs = 0

        assertEquals("8 个并发加载同一玩家，每个接口只应请求一次", 4, totalRequests.get())
        assertTrue(results.all { it.wins == version * 10 })
    }

    private fun createTempDir(prefix: String): File {
        val dir = File.createTempFile(prefix, "").let { file ->
            file.delete()
            file.mkdir()
            file
        }
        return dir
    }

    /**
     * 极简 HTTP/1.1 假服务。只用 JDK / Android 都有的 java.net（Android 单元测试是针对 android.jar 编译的，
     * 没有 com.sun.net.httpserver 之类 JDK 内部模块）。每个连接处理一个请求后关闭。
     */
    private class FakeServer(private val handle: (method: String, path: String) -> Pair<Int, String>) {
        private val serverSocket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))

        init {
            thread(isDaemon = true, name = "fake-opendota") {
                while (!serverSocket.isClosed) {
                    val socket = try {
                        serverSocket.accept()
                    } catch (_: SocketException) {
                        break
                    }
                    thread(isDaemon = true) { serve(socket) }
                }
            }
        }

        val port: Int
            get() = serverSocket.localPort

        private fun serve(socket: Socket) {
            try {
                socket.soTimeout = 15_000
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.US_ASCII))
                val output = socket.getOutputStream()
                val requestLine = reader.readLine() ?: return
                val parts = requestLine.split(' ')
                val method = parts.getOrNull(0) ?: "GET"
                // 保留查询串：接口的筛选 / 分页参数要能在测试里核对
                val target = parts.getOrNull(1) ?: "/"
                var contentLength = 0
                while (true) {
                    val line = reader.readLine() ?: return
                    if (line.isEmpty()) break
                    if (line.substringBefore(':').trim().equals("Content-Length", ignoreCase = true)) {
                        contentLength = line.substringAfter(':').trim().toIntOrNull() ?: 0
                    }
                }
                repeat(contentLength) { if (reader.read() == -1) return }

                val (code, body) = handle(method, target)
                val bytes = body.toByteArray(Charsets.UTF_8)
                val head = "HTTP/1.1 $code ${if (code == 200) "OK" else "Error"}\r\n" +
                    "Content-Type: application/json\r\n" +
                    "Content-Length: ${bytes.size}\r\n" +
                    "Connection: close\r\n" +
                    "\r\n"
                output.write(head.toByteArray(Charsets.US_ASCII))
                output.write(bytes)
                output.flush()
            } catch (_: IOException) {
                // 客户端提前断开等情况，直接忽略
            } finally {
                try {
                    socket.close()
                } catch (_: IOException) {
                }
            }
        }

        fun close() {
            try {
                serverSocket.close()
            } catch (_: IOException) {
            }
        }
    }
}
