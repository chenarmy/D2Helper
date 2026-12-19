package com.d2pulse.app

import com.d2pulse.app.model.GameModeFilter
import com.d2pulse.app.model.MatchDetail
import com.d2pulse.app.model.PlayerOverview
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
        val parsed = id in parsedMatches
        val taken = if (parsed) ""","damage_taken":{"npc_dota_hero_axe":100},"teamfight_participation":0.5""" else ""
        return """{"match_id":$id,"radiant_win":true,"start_time":1700000000,"duration":1800,"radiant_score":20,"dire_score":10,
            ${if (parsed) """"teamfights":[],"objectives":[],"chat":[],"radiant_gold_adv":[1,2],""" else ""}
            "players":[
              {"player_slot":0,"account_id":11,"personaname":"A","hero_id":1,"level":20,"kills":10,"deaths":1,"assists":5,"gold_per_min":600,"net_worth":20000,"hero_damage":30000,"tower_damage":2000,"item_0":1,"item_1":2,"item_2":99999,"item_3":88888,"item_4":0,"aghanims_shard":1$taken},
              {"player_slot":128,"account_id":null,"hero_id":2,"level":18,"kills":3,"deaths":8,"assists":4,"gold_per_min":400,"net_worth":15000,"hero_damage":12000,"tower_damage":500$taken}
            ]}"""
    }

    /** 假的 OpenDota 接口：按路径返回预设 JSON；failAll 时全部返回 500（模拟断网/服务不可用） */
    private fun handle(method: String, path: String): Pair<Int, String> {
        totalRequests.incrementAndGet()
        hits.getOrPut(path) { AtomicInteger() }.incrementAndGet()
        if (delayMs > 0) Thread.sleep(delayMs)
        if (failAll) return 500 to "{}"
        val body = when {
            method == "POST" -> "{}"
            // OpenDota 的装备清单：只列一个"内置表里没有的新装备"，用来验证兜底
            path == "/api/constants/items" ->
                if (failCatalog) return 500 to "{}" else """[{"id":99999,"dname":"Brand New Item","img":"/apps/dota2/images/dota_react/items/brand_new.png?t=1"}]"""
            Regex("^/api/players/\\d+$").matches(path) ->
                """{"profile":{"account_id":100,"personaname":"P"},"rank_tier":40}"""
            path.endsWith("/wl") -> """{"win":${version * 10},"lose":3}"""
            path.endsWith("/matches") ->
                """[{"match_id":1,"player_slot":0,"radiant_win":true,"kills":1,"deaths":2,"assists":3,"hero_id":1,"duration":600,"start_time":1700000000}]"""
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
        val overview = newClient().loadPlayerOverview("100", GameModeFilter.RANKED, null, null)

        assertEquals("概览需要 4 个接口", 4, totalRequests.get())
        assertEquals(10, overview.wins)
        assertEquals("P", overview.personaName)
        val cachedFiles = cacheDir.listFiles { f -> f.name.endsWith(".json") }?.size ?: 0
        assertEquals("接口响应应全部落盘", 4, cachedFiles)
    }

    @Test
    fun freshCache_skipsNetworkAndDoesNotRefresh() = runBlocking<Unit> {
        val client = newClient()
        client.loadPlayerOverview("100", GameModeFilter.RANKED, null, null)
        val before = totalRequests.get()
        version = 2
        var refreshed: PlayerOverview? = null

        val overview = client.loadPlayerOverview("100", GameModeFilter.RANKED, null, null, onRefreshed = { refreshed = it })

        assertEquals("新鲜缓存应直接返回", 10, overview.wins)
        delay(500)
        assertEquals("新鲜缓存不应再请求网络", before, totalRequests.get())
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
    fun refreshPlayer_invalidatesAllEndpointsWhenApiKeyConfigured() = runBlocking<Unit> {
        // 配置了 api_key 后每个接口地址的查询参数各不相同，刷新仍要把该玩家名下的全部接口标记为过期
        val client = newClient(apiKey = "secret")
        client.loadPlayerOverview("100", GameModeFilter.RANKED, null, null)
        version = 2
        client.refreshPlayer("100")
        var refreshed: PlayerOverview? = null

        // 新建 client 模拟进程重启：内存为空，只能从磁盘读到已过期的记录
        val overview = newClient(apiKey = "secret").loadPlayerOverview("100", GameModeFilter.RANKED, null, null, onRefreshed = { refreshed = it })

        assertEquals("过期数据应先立即返回", 10, overview.wins)
        awaitUntil { refreshed != null }
        assertEquals("后台刷新应取到该玩家名下每个接口的最新数据", 20, refreshed!!.wins)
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
            async(Dispatchers.Default) { client.loadPlayerOverview("555", GameModeFilter.RANKED, null, null) }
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
                val path = (parts.getOrNull(1) ?: "/").substringBefore('?')
                var contentLength = 0
                while (true) {
                    val line = reader.readLine() ?: return
                    if (line.isEmpty()) break
                    if (line.substringBefore(':').trim().equals("Content-Length", ignoreCase = true)) {
                        contentLength = line.substringAfter(':').trim().toIntOrNull() ?: 0
                    }
                }
                repeat(contentLength) { if (reader.read() == -1) return }

                val (code, body) = handle(method, path)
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
