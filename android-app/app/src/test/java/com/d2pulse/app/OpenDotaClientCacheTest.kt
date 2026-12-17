package com.d2pulse.app

import com.d2pulse.app.model.GameModeFilter
import com.d2pulse.app.model.MatchDetail
import com.d2pulse.app.model.PlayerOverview
import com.d2pulse.app.network.OpenDotaClient
import com.sun.net.httpserver.HttpServer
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
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.TimeUnit

/**
 * OpenDotaClient 的本地缓存行为（纯 JVM，不依赖 Android）。
 * 用本地的假 OpenDota 服务验证：新鲜缓存不联网、过期缓存先返回再后台刷新、断网兜底、并发请求合并。
 */
class OpenDotaClientCacheTest {
    @get:Rule
    val timeout: Timeout = Timeout(90, TimeUnit.SECONDS)

    private lateinit var server: HttpServer
    private lateinit var cacheDir: File
    private val hits = ConcurrentHashMap<String, AtomicInteger>()
    private val parsedMatches = ConcurrentHashMap.newKeySet<Long>()

    @Volatile
    private var version = 1

    @Volatile
    private var failAll = false

    @Volatile
    private var delayMs = 0L

    private fun totalHits(): Int = hits.values.sumOf { it.get() }

    private fun newClient() = OpenDotaClient({ "http://127.0.0.1:${server.address.port}/api" }, { "" }, cacheDir)

    private fun matchJson(id: Long): String {
        val parsed = id in parsedMatches
        val taken = if (parsed) ""","damage_taken":{"npc_dota_hero_axe":100},"teamfight_participation":0.5""" else ""
        return """{"match_id":$id,"radiant_win":true,"start_time":1700000000,"duration":1800,"radiant_score":20,"dire_score":10,
            ${if (parsed) """"teamfights":[],"objectives":[],"chat":[],"radiant_gold_adv":[1,2],""" else ""}
            "players":[
              {"player_slot":0,"account_id":11,"personaname":"A","hero_id":1,"level":20,"kills":10,"deaths":1,"assists":5,"gold_per_min":600,"net_worth":20000,"hero_damage":30000,"tower_damage":2000,"item_0":1,"item_1":2$taken},
              {"player_slot":128,"account_id":null,"hero_id":2,"level":18,"kills":3,"deaths":8,"assists":4,"gold_per_min":400,"net_worth":15000,"hero_damage":12000,"tower_damage":500$taken}
            ]}"""
    }

    @Before
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/") { exchange ->
            val path = exchange.requestURI.path.orEmpty()
            hits.getOrPut(path) { AtomicInteger() }.incrementAndGet()
            if (delayMs > 0) Thread.sleep(delayMs)
            if (failAll) {
                exchange.sendResponseHeaders(500, -1)
                exchange.close()
                return@createContext
            }
            val body = when {
                path.endsWith("/refresh") -> "{}"
                Regex("^/api/players/\\d+$").matches(path) ->
                    """{"profile":{"account_id":100,"personaname":"P"},"rank_tier":40}"""
                path.endsWith("/wl") -> """{"win":${version * 10},"lose":3}"""
                path.endsWith("/matches") ->
                    """[{"match_id":1,"player_slot":0,"radiant_win":true,"kills":1,"deaths":2,"assists":3,"hero_id":1,"duration":600,"start_time":1700000000}]"""
                path.endsWith("/totals") -> "[]"
                Regex("^/api/matches/\\d+$").matches(path) -> matchJson(path.substringAfterLast('/').toLong())
                else -> "{}"
            }
            val bytes = body.toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        cacheDir = Files.createTempDirectory("d2pulse-cache-test").toFile()
    }

    @After
    fun tearDown() {
        server.stop(0)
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
        val overview = newClient().loadPlayerOverview("100", GameModeFilter.RANKED, null, null)

        assertEquals("概览需要 4 个接口", 4, totalHits())
        assertEquals(10, overview.wins)
        assertEquals("P", overview.personaName)
        val cachedFiles = cacheDir.listFiles { f -> f.name.endsWith(".json") }?.size ?: 0
        assertEquals("接口响应应全部落盘", 4, cachedFiles)
    }

    @Test
    fun freshCache_skipsNetworkAndDoesNotRefresh() = runBlocking<Unit> {
        val client = newClient()
        client.loadPlayerOverview("100", GameModeFilter.RANKED, null, null)
        val before = totalHits()
        version = 2
        var refreshed: PlayerOverview? = null

        val overview = client.loadPlayerOverview("100", GameModeFilter.RANKED, null, null, onRefreshed = { refreshed = it })

        assertEquals("新鲜缓存应直接返回", 10, overview.wins)
        delay(500)
        assertEquals("新鲜缓存不应再请求网络", before, totalHits())
        assertNull("新鲜缓存不应触发后台刷新", refreshed)
    }

    @Test
    fun staleCache_returnsOldDataFirstThenRefreshesInBackground() = runBlocking<Unit> {
        val client = newClient()
        client.loadPlayerOverview("100", GameModeFilter.RANKED, null, null)
        version = 2
        client.refreshPlayer("100")
        var refreshed: PlayerOverview? = null

        // 新建 client 模拟进程重启：内存为空，只能从磁盘读到已过期的记录
        val overview = newClient().loadPlayerOverview("100", GameModeFilter.RANKED, null, null, onRefreshed = { refreshed = it })

        assertEquals("过期数据应先立即返回", 10, overview.wins)
        awaitUntil { refreshed != null }
        assertEquals("后台刷新应带来最新数据", 20, refreshed!!.wins)
    }

    @Test
    fun staleCache_withoutCallback_loadsLatestFromNetwork() = runBlocking<Unit> {
        val client = newClient()
        client.loadPlayerOverview("100", GameModeFilter.RANKED, null, null)
        version = 2
        client.refreshPlayer("100")

        // 不传 onRefreshed：过期数据只在网络失败时兜底，正常情况下同步取最新数据
        val overview = client.loadPlayerOverview("100", GameModeFilter.RANKED, null, null)

        assertEquals(20, overview.wins)
    }

    @Test
    fun offline_fallsBackToStaleCache() = runBlocking<Unit> {
        val client = newClient()
        client.loadPlayerOverview("100", GameModeFilter.RANKED, null, null)
        failAll = true
        client.refreshPlayer("100")
        var refreshed: PlayerOverview? = null

        val stale = client.loadPlayerOverview("100", GameModeFilter.RANKED, null, null, onRefreshed = { refreshed = it })

        assertEquals("断网时应返回缓存数据", 10, stale.wins)
        delay(1000)
        assertNull("后台刷新失败时不应回调", refreshed)
        assertEquals("断网且无回调时应退回过期缓存", 10, client.loadPlayerOverview("100", GameModeFilter.RANKED, null, null).wins)
        val error = runCatching { client.loadPlayerOverview("999", GameModeFilter.RANKED, null, null) }.exceptionOrNull()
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
    fun matchDetail_unparsedEntryIsRefreshedInBackground() = runBlocking<Unit> {
        val first = newClient().loadMatchDetail("777")
        assertNull("未解析的对局没有承伤数据", first.radiant[0].damageTaken)

        expireAll()
        parsedMatches.add(777L)
        var refreshed: MatchDetail? = null

        // 新建 client 模拟进程重启，从磁盘读到过期的"未解析"记录
        val stale = newClient().loadMatchDetail("777", onRefreshed = { refreshed = it })

        assertNull("先显示的是旧数据", stale.radiant[0].damageTaken)
        awaitUntil { refreshed != null }
        assertEquals("后台应重取到已解析的数据", 100, refreshed!!.radiant[0].damageTaken)
    }

    @Test
    fun concurrentIdenticalLoads_shareOneRequestPerUrl() = runBlocking<Unit> {
        val client = newClient()
        delayMs = 300
        val results = (1..8).map {
            async(Dispatchers.Default) { client.loadPlayerOverview("555", GameModeFilter.RANKED, null, null) }
        }.awaitAll()
        delayMs = 0

        assertEquals("8 个并发加载同一玩家，每个接口只应请求一次", 4, totalHits())
        assertTrue(results.all { it.wins == version * 10 })
    }
}
