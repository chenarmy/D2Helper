package com.d2pulse.app.domain

import com.d2pulse.app.model.EsportsHeroes
import com.d2pulse.app.model.EsportsOverview
import com.d2pulse.app.model.EsportsTeam
import com.d2pulse.app.model.LeagueCard
import com.d2pulse.app.model.LeagueDetail
import com.d2pulse.app.model.LeagueInfo
import com.d2pulse.app.model.LiveGame
import com.d2pulse.app.model.Series
import com.d2pulse.app.model.SeriesGame
import com.d2pulse.app.model.StreamChoice
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.UnsupportedEncodingException
import java.net.URLEncoder
import kotlin.math.max

/** 按赛事编号查名称和级别；查不到时名称退回比赛里带的赛事名 */
private typealias LeagueLookup = (id: String, fallbackName: String) -> Esports.LeagueRef

/**
 * 赛事中心的数据整理（纯函数，不碰网络和缓存）：进行中的职业比赛 + 近期赛果 + 近期赛事。
 *
 * 数据都来自 OpenDota 的公开接口：/live（正在进行的对局）、/proMatches（最近 100 场职业比赛）、
 * /leagues（赛事名录）。OpenDota 没有预告 / 赛程接口，所以只有"进行中"和"已结束"，不编造还没打的赛程。
 * 规则和服务端（server/src/services/esports.js）保持一致，网页 / 小程序用的是那一套。
 */
object Esports {
    /** 赛事级别 → 标签。没有登记的级别（amateur / excluded / 空）不给标签 */
    private val TIER_LABEL = mapOf("premium" to "顶级赛事", "professional" to "职业赛事")

    private const val DAY = 86400L
    /** 进行中的对局超过这么久（秒）没有更新，就不再算进行中 */
    private const val LIVE_STALE_SEC = 600.0
    /** 赛事中心最多列出这么多系列赛 / 赛事；赛事详情页的系列赛上限 */
    const val MAX_OVERVIEW_SERIES = 60
    const val MAX_LEAGUE_CARDS = 20
    const val MAX_LEAGUE_SERIES = 200

    /** 一个直播平台：[url] 把搜索关键词拼成跳转地址 */
    data class StreamPlatform(val id: String, val name: String, val region: String, val url: (String) -> String)

    /** 看直播：跳到各平台的搜索结果（国内在前）。关键词 = 对阵，没有队名时用赛事名 */
    val STREAM_PLATFORMS: List<StreamPlatform> = listOf(
        StreamPlatform("douyu", "斗鱼", "国内") { kw -> "https://www.douyu.com/search?keyword=${encodeUriComponent(kw)}" },
        StreamPlatform("huya", "虎牙", "国内") { kw -> "https://www.huya.com/search?searchKeyword=${encodeUriComponent(kw)}" },
        StreamPlatform("bilibili", "B站直播", "国内") { kw -> "https://search.bilibili.com/live?keyword=${encodeUriComponent(kw)}" },
        StreamPlatform("douyin", "抖音", "国内") { kw -> "https://www.douyin.com/search/${encodeUriComponent(kw)}?type=live" },
        StreamPlatform("twitch", "Twitch", "国外") { _ -> "https://www.twitch.tv/directory/game/Dota%202" },
        StreamPlatform("youtube", "YouTube", "国外") { kw ->
            "https://www.youtube.com/results?search_query=${encodeUriComponent("$kw live")}"
        }
    )

    /** 一场已经打完的职业比赛（整理后的中间结构，[normalizeGame] 的输出） */
    data class Game(
        val matchId: String,
        val startTime: Long,
        val duration: Long,
        val radiantWin: Boolean,
        val teamRadiant: EsportsTeam,
        val teamDire: EsportsTeam,
        val leagueId: String,
        val leagueName: String,
        val seriesId: Long,
        /** 0 = 单场（这时的 radiant_score / dire_score 是击杀数），1 = BO3，2 = BO5（这时是大比分） */
        val seriesType: Long
    )

    /** 赛事名录里查到的一条 */
    data class LeagueRef(val name: String, val tier: String)

    fun tierLabel(tier: String?): String = TIER_LABEL[tier] ?: ""

    /** 直播搜索关键词：有对阵用对阵，否则用赛事名 */
    fun streamKeyword(leagueName: String?, teamA: String?, teamB: String?): String {
        if (!teamA.isNullOrEmpty() && !teamB.isNullOrEmpty()) return "$teamA vs $teamB"
        return "Dota2 ${leagueName.orEmpty()}".jsTrim()
    }

    /** 看直播的各个平台：[url] 已经带上了搜索关键词 */
    fun streamChoices(leagueName: String?, teamA: String?, teamB: String?): List<StreamChoice> {
        val kw = streamKeyword(leagueName, teamA, teamB)
        return STREAM_PLATFORMS.map { StreamChoice(it.id, it.name, it.region, it.url(kw)) }
    }

    /** 游戏内时间 / 对局时长：不到一小时是 m:ss，超过是 h:mm:ss */
    fun clockText(sec: Long): String {
        val t = max(0L, sec)
        val h = t / 3600
        val m = t % 3600 / 60
        val r = t % 60
        return if (h > 0) "$h:${m.toString().padStart(2, '0')}:${r.toString().padStart(2, '0')}"
        else "$m:${r.toString().padStart(2, '0')}"
    }

    /**
     * 进行中比赛对阵下面的小字：第几局 · 游戏内时间 · 赛制（BO3 / BO5；没有赛制信息时省略），
     * 例如"第 3 局 · 23:45 · BO5"。
     */
    fun liveNote(gameNo: Int, clockText: String, bestOf: Int): String =
        "第 $gameNo 局 · $clockText" + if (bestOf > 0) " · BO$bestOf" else ""

    /**
     * 系列赛对阵下面的小字：赛事 · 赛制（BO3 / 单场）· 多久以前，空的部分跳过，例如"ESL One · BO3 · 3小时前"。
     * 赛事详情页里每个系列赛都是同一个赛事，[withLeague] 为 false 时不再重复赛事名（"BO3 · 3小时前"）。
     */
    fun seriesNote(leagueName: String, bestOf: Int, whenText: String, withLeague: Boolean = true): String =
        listOf(if (withLeague) leagueName else "", if (bestOf > 1) "BO$bestOf" else "单场", whenText)
            .filter { it.isNotBlank() }
            .joinToString(" · ")

    /** 队名缩写：一个单词取前 4 个字母，多个单词取各单词首字母（都转大写）；没有名字是 "?" */
    fun shortName(name: String): String {
        val words = name.jsTrim().split(JS_SPACE).filter { it.isNotEmpty() }
        if (words.isEmpty()) return "?"
        if (words.size == 1) return words[0].take(4).uppercase()
        return words.joinToString("") { it.take(1) }.uppercase().take(4)
    }

    /**
     * 赛事中心：进行中的职业比赛 + 近期赛果 + 近期赛事。
     * [live] / [proMatches] / [leagues] 是 OpenDota 原样返回的 JSON（拿不到的接口传 null，按空列表处理）。
     */
    fun buildOverview(
        live: JsonElement?,
        proMatches: JsonElement?,
        leagues: JsonElement?,
        nowSec: Long = System.currentTimeMillis() / 1000L
    ): EsportsOverview {
        val leagueOf = leagueLookup(leagues)
        // 有队名的对局才进赛果榜（没有队名的是平台自办的水友赛，看不出谁是谁）
        val finished = proMatches.asList().mapNotNull { normalizeGame(it) }.filter(::hasTeams).sortedByDescending { it.startTime }

        // 进行中的职业比赛：league_id > 0 且有队名（/live 里绝大多数是天梯路人局）；
        // 刚打完的对局会在列表里再挂一会儿（deactivate_time > 0 或很久没更新），这些不算进行中
        val liveGames = live.asList()
            .mapNotNull { it as? JsonObject }
            .filter { it.num("league_id") > 0 && (it.str("team_name_radiant").isNotEmpty() || it.str("team_name_dire").isNotEmpty()) }
            .filter { it.num("deactivate_time") == 0.0 && nowSec - it.num("last_update_time") < LIVE_STALE_SEC }
            .map { toLiveGame(it, leagueOf, finished) }
            .sortedByDescending { it.spectators }

        val series = groupSeries(finished, leagueOf).sortedByDescending { it.lastTime }

        // 近期赛事：按最近一场比赛的时间排
        val byLeague = LinkedHashMap<String, LeagueCard>()
        for (s in series) {
            val card = byLeague[s.leagueId]
                ?: LeagueCard(s.leagueId, s.leagueName, s.leagueTier, s.tierLabel, 0, 0, 0L, 0L)
            byLeague[s.leagueId] = card.copy(
                seriesCount = card.seriesCount + 1,
                matchCount = card.matchCount + s.games.size,
                lastTime = max(card.lastTime, s.lastTime)
            )
        }
        val leagueCards = byLeague.values
            .filter { it.name.isNotEmpty() }
            .sortedByDescending { it.lastTime }
            .take(MAX_LEAGUE_CARDS)
            .map { it.copy(ageSec = max(0L, nowSec - it.lastTime)) }

        return EsportsOverview(generatedAt = nowSec, live = liveGames, leagues = leagueCards, series = series.take(MAX_OVERVIEW_SERIES))
    }

    /** 一个赛事的全部系列赛：/proMatches 里的最近几场 + 赛事自己的历史列表（去重后新 → 旧） */
    fun buildLeagueDetail(
        leagueId: String,
        proMatches: JsonElement?,
        history: JsonElement?,
        leagues: JsonElement?,
        nowSec: Long = System.currentTimeMillis() / 1000L
    ): LeagueDetail {
        val leagueOf = leagueLookup(leagues)
        val seen = HashSet<String>()
        val games = ArrayList<Game>()
        for (el in proMatches.asList() + history.asList()) {
            val o = el as? JsonObject ?: continue
            if (jsString(o.coalesce("leagueid", "league_id")) != leagueId) continue
            val g = normalizeGame(o) ?: continue
            if (!hasTeams(g) || !seen.add(g.matchId)) continue
            games.add(g)
        }
        val sorted = games.sortedByDescending { it.startTime }
        val series = groupSeries(sorted, leagueOf).sortedByDescending { it.lastTime }
        val info = leagueOf(leagueId, "")
        return LeagueDetail(
            league = LeagueInfo(
                leagueId = leagueId,
                name = info.name,
                tier = info.tier,
                tierLabel = tierLabel(info.tier),
                matchCount = sorted.size,
                seriesCount = series.size,
                lastTime = series.firstOrNull()?.lastTime ?: 0L
            ),
            series = series.take(MAX_LEAGUE_SERIES),
            generatedAt = nowSec
        )
    }

    /**
     * 把对局按系列赛归组。有系列赛编号的按编号；没有的按"同一赛事 + 同一对阵 + 同一天"。
     * [leagueOf] 按赛事编号查名称和级别，返回的每一项新 → 旧。
     */
    fun groupSeries(games: List<Game>, leagueOf: LeagueLookup): List<Series> {
        val groups = LinkedHashMap<String, MutableList<Game>>()
        for (g in games) {
            val names = listOf(g.teamRadiant.name, g.teamDire.name).sorted().joinToString("|")
            val key = if (g.seriesId > 0) "s${g.seriesId}" else "${g.leagueId}|$names|${Math.floorDiv(g.startTime, DAY)}"
            groups.getOrPut(key) { mutableListOf() }.add(g)
        }
        return groups.map { (seriesKey, list) ->
            // 新 → 旧：第一场（最新一局）决定 A / B（A = 天辉，B = 夜魇），顺序稳定
            val ordered = list.sortedByDescending { it.startTime }
            val top = ordered.first()
            val info = leagueOf(top.leagueId, top.leagueName)
            // 系列赛大比分 = 这个系列里各自赢了几局（接口给的 radiant_score 在职业比赛里是击杀数，不能用）
            val letters = ordered.map { teamLetter(it, top) }
            Series(
                seriesKey = seriesKey,
                leagueId = top.leagueId,
                leagueName = info.name.ifEmpty { top.leagueName },
                leagueTier = info.tier,
                tierLabel = tierLabel(info.tier),
                teamA = top.teamRadiant,
                teamB = top.teamDire,
                scoreA = letters.count { it == "A" },
                scoreB = letters.count { it == "B" },
                bestOf = if (top.seriesType == 2L) 5 else if (top.seriesType == 1L) 3 else 1,
                // 胜者是 A 还是 B 按队伍算（系列赛里两边会换天辉 / 夜魇）
                games = ordered.mapIndexed { i, g -> SeriesGame(g.matchId, g.startTime, g.duration, letters[i]) },
                lastTime = top.startTime
            )
        }
    }

    /**
     * 一局的胜者是系列赛的 A 队还是 B 队。A / B = 最新一局（[top]）的天辉 / 夜魇；
     * 系列赛里两边会换边，所以不能看这一局的天辉 / 夜魇，要按队名比。胜者没有队名、或和两边都对不上时返回空串。
     */
    private fun teamLetter(g: Game, top: Game): String {
        val winner = if (g.radiantWin) g.teamRadiant else g.teamDire
        if (winner.name.isNotEmpty()) {
            if (winner.name == top.teamRadiant.name) return "A"
            if (winner.name == top.teamDire.name) return "B"
        }
        return ""
    }

    private fun hasTeams(g: Game): Boolean = g.teamRadiant.name.isNotEmpty() && g.teamDire.name.isNotEmpty()

    /** 进行中的一场职业比赛。[finished] 是已经打完的职业比赛，用来数出系列赛大比分 */
    private fun toLiveGame(g: JsonObject, leagueOf: LeagueLookup, finished: List<Game>): LiveGame {
        val info = leagueOf(g.str("league_id"), "")
        val radiantHeroes = ArrayList<Int>()
        val direHeroes = ArrayList<Int>()
        for (el in g.raw("players").asList()) {
            val p = el as? JsonObject ?: continue
            (if (isStrictOne(p.raw("team"))) direHeroes else radiantHeroes).add(p.int("hero_id"))
        }
        val heroes = EsportsHeroes(radiantHeroes, direHeroes)
        val teamRadiant = teamOf(g.raw("team_id_radiant"), g.raw("team_name_radiant"))
        val teamDire = teamOf(g.raw("team_id_dire"), g.raw("team_name_dire"))
        var scoreRadiant = 0
        var scoreDire = 0
        val seriesId = g.long("series_id")
        // 系列赛大比分：同一系列里已经打完的各赢了几局
        if (seriesId > 0) {
            for (f in finished) {
                if (f.seriesId != seriesId) continue
                val winner = if (f.radiantWin) f.teamRadiant else f.teamDire
                if (winner.name == teamRadiant.name) scoreRadiant += 1
                else if (winner.name == teamDire.name) scoreDire += 1
            }
        }
        val seriesType = g.num("series_type")
        return LiveGame(
            matchId = g.str("match_id"),
            leagueId = g.numText("league_id"),
            leagueName = info.name,
            leagueTier = info.tier,
            tierLabel = tierLabel(info.tier),
            teamRadiant = teamRadiant,
            teamDire = teamDire,
            scoreRadiant = scoreRadiant,
            scoreDire = scoreDire,
            // 这一局的击杀和游戏内时间
            killsRadiant = g.int("radiant_score"),
            killsDire = g.int("dire_score"),
            seriesId = seriesId,
            bestOf = if (seriesType == 2.0) 5 else if (seriesType == 1.0) 3 else 0,
            gameClock = max(0L, g.long("game_time")),
            spectators = g.int("spectators"),
            avgMmr = g.int("average_mmr"),
            startedAt = g.long("activate_time"),
            heroes = heroes,
            streamKeyword = streamKeyword(info.name, g.str("team_name_radiant"), g.str("team_name_dire"))
        )
    }

    /**
     * 整理一场打完的比赛。两个接口的队伍字段不一样，都要认：
     * /proMatches 用 radiant_name / dire_name（没有队伍时是 null），/leagues/{id}/matches 用 radiant_team_name / dire_team_name。
     */
    fun normalizeGame(el: JsonElement?): Game? {
        val m = el as? JsonObject ?: return null
        return Game(
            matchId = m.str("match_id"),
            startTime = m.long("start_time"),
            duration = m.long("duration"),
            radiantWin = truthy(m.raw("radiant_win")),
            teamRadiant = teamOf(m.coalesce("radiant_team_id", "team_id_radiant"), m.coalesce("radiant_name", "radiant_team_name", "team_name_radiant")),
            teamDire = teamOf(m.coalesce("dire_team_id", "team_id_dire"), m.coalesce("dire_name", "dire_team_name", "team_name_dire")),
            leagueId = m.coalesce("leagueid", "league_id")?.let(::text) ?: "0",
            leagueName = m.str("league_name").jsTrim(),
            seriesId = m.long("series_id"),
            seriesType = m.long("series_type")
        )
    }

    private fun teamOf(id: JsonElement?, name: JsonElement?): EsportsTeam {
        val n = (if (truthy(name)) text(name) else "").jsTrim()
        return EsportsTeam(teamId = if (truthy(id)) text(id) else "0", name = n, short = shortName(n))
    }

    /** 赛事名录：编号 → (名称, 级别)。查不到时名称退回比赛里带的赛事名，级别为空 */
    private fun leagueLookup(leagues: JsonElement?): LeagueLookup {
        val map = HashMap<String, LeagueRef>()
        for (el in leagues.asList()) {
            val o = el as? JsonObject ?: continue
            map[jsString(o.raw("leagueid"))] = LeagueRef(o.str("name").jsTrim(), o.str("tier"))
        }
        return { id, fallbackName ->
            val found = map[id.ifEmpty { "0" }]
            LeagueRef(found?.name?.takeIf { it.isNotEmpty() } ?: fallbackName.jsTrim(), found?.tier ?: "")
        }
    }

    // ---- 小工具：按 JS 的语义读 JSON 字段（服务端是 JS，两边结果要一致）----

    private fun JsonElement?.asList(): List<JsonElement> = (this as? JsonArray)?.toList() ?: emptyList()

    /** `m[k] ?? null`：字段缺失或为 null 时返回 null */
    private fun JsonObject.raw(k: String): JsonElement? = this[k]?.takeUnless { it is JsonNull }

    /** `m[a] ?? m[b] ?? …`：第一个存在（不为 null）的字段 */
    private fun JsonObject.coalesce(vararg keys: String): JsonElement? = keys.firstNotNullOfOrNull { raw(it) }

    /** JS 的真值判断：null / false / 0 / 空串为假 */
    private fun truthy(el: JsonElement?): Boolean = when (el) {
        null, is JsonNull -> false
        is JsonPrimitive -> if (el.isString) el.content.isNotEmpty() else el.num() != 0.0
        else -> true
    }

    /** JS 的 `String(x)`（x 不是 null / undefined）：字符串取内容，数字 / 布尔原样 */
    private fun text(el: JsonElement?): String = when (el) {
        null, is JsonNull -> ""
        is JsonPrimitive -> el.content
        else -> ""
    }

    /** JS 的 `String(x)`，包括 null → "null"、字段缺失 → "undefined" */
    private fun jsString(el: JsonElement?): String = when {
        el == null -> "undefined"
        el is JsonNull -> "null"
        el is JsonPrimitive -> el.content
        else -> ""
    }

    /** JS 的 num()：转不成有限数字的（null / 空 / 非数字）都算 0 */
    private fun JsonElement?.num(): Double {
        val p = this as? JsonPrimitive ?: return 0.0
        if (p is JsonNull) return 0.0
        val s = if (p.isString) p.content.jsTrim() else p.content
        val n = when (s) {
            "" -> 0.0
            "true" -> 1.0
            "false" -> 0.0
            else -> s.toDoubleOrNull() ?: 0.0
        }
        return if (n.isFinite()) n else 0.0
    }

    /** JS 的 `x === 1`：只认数字 1（字符串 "1" 不算） */
    private fun isStrictOne(el: JsonElement?): Boolean =
        el is JsonPrimitive && !el.isString && el.content == "1"

    private fun JsonObject.num(k: String): Double = raw(k).num()
    private fun JsonObject.long(k: String): Long = num(k).toLong()
    private fun JsonObject.int(k: String): Int = num(k).toInt()

    /** `String(m[k] || '')`：没有值（null / 空 / 0）时是空串 */
    private fun JsonObject.str(k: String): String {
        val el = raw(k)
        return if (truthy(el)) text(el) else ""
    }

    /** `String(m[k] ?? 0)` */
    private fun JsonObject.numText(k: String): String = raw(k)?.let(::text) ?: "0"

    // ---- 小工具：字符串 ----

    // JS 的 \s：制表 / 换行、Unicode 空白（含不换行空格 U+00A0）和 BOM
    private val JS_SPACE = Regex("[\\s\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]+")

    private fun isJsSpace(c: Char): Boolean = c == '\uFEFF' || c.isWhitespace()

    /** JS 的 trim()：和 JS_SPACE 是同一套空白 */
    private fun String.jsTrim(): String {
        var start = 0
        var end = length
        while (start < end && isJsSpace(this[start])) start++
        while (end > start && isJsSpace(this[end - 1])) end--
        return substring(start, end)
    }

    /** 和 JS 的 encodeURIComponent 一致。java.net.URLEncoder 是表单编码：空格写成 +，! ~ ' ( ) 会被转义，这里改回来 */
    fun encodeUriComponent(s: String): String = try {
        URLEncoder.encode(s, "UTF-8")
            .replace("+", "%20")
            .replace("%21", "!")
            .replace("%7E", "~")
            .replace("%27", "'")
            .replace("%28", "(")
            .replace("%29", ")")
    } catch (_: UnsupportedEncodingException) {
        s
    }
}
