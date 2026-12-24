package com.d2pulse.app

import com.d2pulse.app.domain.Esports
import com.d2pulse.app.model.EsportsHeroes
import com.d2pulse.app.model.EsportsTeam
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 赛事中心的数据整理：系列赛归组和大比分、进行中比赛的筛选、看直播的平台地址、赛事卡片的排序。
 * 规则和服务端 esports.js 一致（系列赛里两边会换边，所以胜者按队名算）。
 */
class EsportsTest {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun obj(s: String): JsonElement = json.parseToJsonElement(s)
    private fun arr(vararg items: String): String = items.joinToString(prefix = "[", postfix = "]")

    /** /proMatches 里的一场（队名字段是 radiant_name / dire_name，没有队伍时为 null） */
    private fun proMatch(
        id: Int,
        start: Long,
        radiant: String?,
        dire: String?,
        radiantWin: Boolean,
        seriesId: Int = 0,
        seriesType: Int = 0,
        leagueId: Int = 5,
        leagueName: String = "Cup",
        radiantId: Int = 10,
        direId: Int = 20
    ): String = """{"match_id":$id,"start_time":$start,"duration":1800,"radiant_team_id":$radiantId,"dire_team_id":$direId,
        "radiant_name":${radiant?.let { "\"$it\"" } ?: "null"},"dire_name":${dire?.let { "\"$it\"" } ?: "null"},
        "leagueid":$leagueId,"league_name":"$leagueName","series_id":$seriesId,"series_type":$seriesType,
        "radiant_score":30,"dire_score":12,"radiant_win":$radiantWin}"""

    // ==================== 系列赛 ====================

    @Test
    fun seriesWinnerAndScoreFollowTheTeamName_whenTheSidesSwap() {
        // 一局 X 在天辉，下一局换到夜魇：胜者是 A 还是 B 只能按队名算
        val proMatches = arr(
            proMatch(1, 1000, radiant = "X", dire = "Y", radiantWin = true, seriesId = 77, seriesType = 1),   // X 胜（天辉）
            proMatch(3, 1500, radiant = "X", dire = "Y", radiantWin = false, seriesId = 77, seriesType = 1),  // Y 胜（夜魇）
            proMatch(2, 2000, radiant = "Y", dire = "X", radiantWin = false, seriesId = 77, seriesType = 1, radiantId = 20, direId = 10) // 最新一局：X 胜（夜魇）
        )
        val o = Esports.buildOverview(null, obj(proMatches), obj("""[{"leagueid":5,"tier":"premium","name":"  The Cup  "}]"""), nowSec = 5000)

        val s = o.series.single()
        assertEquals("s77", s.seriesKey)
        assertEquals("5", s.leagueId)
        assertEquals("赛事名用名录里的（去掉首尾空格）", "The Cup", s.leagueName)
        assertEquals("premium", s.leagueTier)
        assertEquals("顶级赛事", s.tierLabel)
        // A / B = 最新一局的天辉 / 夜魇
        assertEquals(EsportsTeam("20", "Y", "Y"), s.teamA)
        assertEquals(EsportsTeam("10", "X", "X"), s.teamB)
        // X 赢了两局、Y 赢了一局：接口给的 radiant_score / dire_score（30 / 12）是击杀数，没有用上
        assertEquals(1, s.scoreA)
        assertEquals(2, s.scoreB)
        // 各局新 → 旧，局号在界面上倒着数（最新一局是第 3 局）
        assertEquals(listOf("2", "3", "1"), s.games.map { it.matchId })
        assertEquals(listOf("B", "A", "B"), s.games.map { it.winner })
        assertEquals(listOf(2000L, 1500L, 1000L), s.games.map { it.startTime })
        assertEquals(listOf(1800L, 1800L, 1800L), s.games.map { it.duration })
        assertEquals("series_type 1 = BO3", 3, s.bestOf)
        assertEquals(2000L, s.lastTime)
    }

    @Test
    fun bestOf_comesFromTheSeriesType() {
        val proMatches = arr(
            proMatch(1, 1000, "A", "B", true, seriesId = 1, seriesType = 2),
            proMatch(2, 1000, "C", "D", true, seriesId = 2, seriesType = 1),
            proMatch(3, 1000, "E", "F", true, seriesId = 3, seriesType = 0),
            proMatch(4, 1000, "G", "H", true, seriesId = 4)
        )
        val bestOf = Esports.buildOverview(null, obj(proMatches), null, 5000).series.associate { it.seriesKey to it.bestOf }
        assertEquals(mapOf("s1" to 5, "s2" to 3, "s3" to 1, "s4" to 1), bestOf)
    }

    @Test
    fun gamesWithoutASeriesNumber_areGroupedByLeagueMatchupAndDay() {
        val day = 86_400L * 100
        val proMatches = arr(
            proMatch(1, day + 100, "A", "B", true),
            proMatch(2, day + 5000, "B", "A", false, radiantId = 20, direId = 10),      // 同一天、换了边：同一个系列
            proMatch(3, day + 86_400, "A", "B", false),                                  // 第二天：另一个系列
            proMatch(4, day + 100, "A", "B", false, leagueId = 6, leagueName = "Other")  // 另一个赛事
        )
        val series = Esports.buildOverview(null, obj(proMatches), null, 5000).series

        assertEquals(listOf("5|A|B|101", "5|A|B|100", "6|A|B|100"), series.map { it.seriesKey })
        val sameDay = series.first { it.seriesKey == "5|A|B|100" }
        assertEquals(listOf("2", "1"), sameDay.games.map { it.matchId })
        // 最新一局 B 是天辉：B 是 A 队。两局都是队伍 "A" 赢
        assertEquals(0, sameDay.scoreA)
        assertEquals(2, sameDay.scoreB)
        assertEquals(listOf("B", "B"), sameDay.games.map { it.winner })
        assertEquals("没有 series_type 的按单场算", 1, sameDay.bestOf)
        assertEquals("Other", series.last().leagueName)
    }

    @Test
    fun proMatchesWithoutBothTeamNames_areLeftOut() {
        val proMatches = arr(
            proMatch(1, 1000, "A", null, true),
            proMatch(2, 1100, null, "B", true),
            proMatch(3, 1200, "A", "B", true)
        )
        val o = Esports.buildOverview(null, obj(proMatches), null, 5000)

        assertEquals(listOf("3"), o.series.flatMap { it.games }.map { it.matchId })
        assertEquals(listOf(1 to 1), o.leagues.map { it.matchCount to it.seriesCount })
    }

    @Test
    fun aSeriesWithATeamlessWinner_doesNotCountThatGameInTheScore() {
        // groupSeries 本身不筛队名：这一局的胜者没有名字，就说不清是 A 队还是 B 队赢了，不计入大比分
        val top = Esports.normalizeGame(obj(proMatch(1, 2000, "A", "", true)))!!
        val g = Esports.normalizeGame(obj(proMatch(2, 1000, "", "A", true, radiantId = 30, direId = 10)))!!
        val s = Esports.groupSeries(listOf(g, top)) { _, fallback -> Esports.LeagueRef(fallback, "") }.single()

        // 最新一局：A 是天辉，没有名字的那队是夜魇（B）
        assertEquals("A", s.teamA.name)
        assertEquals("", s.teamB.name)
        assertEquals(listOf("1", "2"), s.games.map { it.matchId })
        assertEquals(listOf("A", ""), s.games.map { it.winner })
        assertEquals(1, s.scoreA)
        assertEquals(0, s.scoreB)
        assertEquals("Cup", s.leagueName)
    }

    // ==================== 进行中的比赛 ====================

    @Test
    fun live_keepsOnlyRunningLeagueGames_andSortsThemBySpectators() {
        val now = 1_800_000_000L
        fun live(
            id: String, league: Int, rad: String?, dire: String?, spectators: Int = 10,
            deactivate: Int = 0, updatedAgo: Long = 30, extra: String = ""
        ) = """{"match_id":"$id","league_id":$league,"team_name_radiant":${rad?.let { "\"$it\"" } ?: "null"},
            "team_name_dire":${dire?.let { "\"$it\"" } ?: "null"},"team_id_radiant":10282730,"team_id_dire":10376071,
            "deactivate_time":$deactivate,"last_update_time":${now - updatedAgo},"spectators":$spectators,"game_time":2488,
            "radiant_score":24,"dire_score":28,"activate_time":${now - 2500},"average_mmr":4200,
            "players":[{"account_id":1,"hero_id":1,"team":0},{"account_id":2,"hero_id":79,"team":0},
            {"account_id":3,"hero_id":30,"team":1},{"account_id":4,"hero_id":49,"team":1},{"account_id":5,"hero_id":63}]$extra}"""

        val live = arr(
            live("8001", 19635, "ggsel", "LVL UP", spectators = 281, extra = ""","series_id":1181426,"series_type":2"""),
            live("8002", 19635, "Alpha", "Beta", spectators = 900, updatedAgo = 700),       // 10 分钟没更新：已经打完
            live("8003", 0, "路人甲", "路人乙", spectators = 5000),                         // 天梯路人局
            live("8004", 5, "Gamma", "Delta", spectators = 400, deactivate = 1798034353),  // 已标记结束时间
            live("8005", 5, "Epsilon", null, spectators = 50),                              // 只有一边有队名：算
            live("8006", 7, "Zeta", "Eta", spectators = 5000, extra = ""","series_type":1,"game_time":-5"""),
            live("8007", 5, "Theta", "Iota", spectators = 60, updatedAgo = 599),             // 差一秒到 10 分钟：还算进行中
            // 没有阵容数据、没有游戏内时间
            """{"match_id":"8009","league_id":5,"team_name_radiant":"K","team_name_dire":"L","deactivate_time":0,"last_update_time":${now - 5},"spectators":1}""",
            """{"match_id":"8008","league_id":5}"""                                        // 没有队名、没有更新时间
        )
        val proMatches = arr(
            proMatch(1, now - 9000, "ggsel", "LVL UP", true, seriesId = 1181426, seriesType = 2, leagueId = 19635),
            proMatch(2, now - 8000, "LVL UP", "ggsel", true, seriesId = 1181426, seriesType = 2, leagueId = 19635),
            proMatch(3, now - 7000, "ggsel", "Other", true, seriesId = 999, seriesType = 2, leagueId = 19635),
            proMatch(4, now - 6000, "ggsel", "LVL UP", true, seriesId = 0, seriesType = 0, leagueId = 19635)
        )
        val leagues = arr("""{"leagueid":19635,"tier":"premium","name":" ESL Pro Tour "}""")
        val o = Esports.buildOverview(obj(live), obj(proMatches), obj(leagues), nowSec = now)

        assertEquals("按观看人数从多到少", listOf("8006", "8001", "8007", "8005", "8009"), o.live.map { it.matchId })
        assertEquals(now, o.generatedAt)

        val g = o.live.first { it.matchId == "8001" }
        assertEquals("8001", g.matchId)
        assertEquals("19635", g.leagueId)
        assertEquals("ESL Pro Tour", g.leagueName)
        assertEquals("premium", g.leagueTier)
        assertEquals("顶级赛事", g.tierLabel)
        assertEquals(EsportsTeam("10282730", "ggsel", "GGSE"), g.teamRadiant)
        assertEquals(EsportsTeam("10376071", "LVL UP", "LU"), g.teamDire)
        // 大比分：同一个系列里已经打完的各赢了几局（换过边的也算），别的系列不算
        assertEquals(1, g.scoreRadiant)
        assertEquals(1, g.scoreDire)
        // 这一局的击杀、游戏内时间
        assertEquals(24, g.killsRadiant)
        assertEquals(28, g.killsDire)
        assertEquals(2488L, g.gameClock)
        assertEquals(281, g.spectators)
        assertEquals(4200, g.avgMmr)
        assertEquals(now - 2500, g.startedAt)
        assertEquals(1181426L, g.seriesId)
        assertEquals(5, g.bestOf)
        // 没写 team 的玩家算天辉
        assertEquals(listOf(1, 79, 63), g.heroes.radiant)
        assertEquals(listOf(30, 49), g.heroes.dire)
        assertEquals("ggsel vs LVL UP", g.streamKeyword)

        val oneSided = o.live.first { it.matchId == "8005" }
        assertEquals(EsportsTeam("10376071", "", "?"), oneSided.teamDire)
        assertEquals("只有一边有队名：用赛事名搜（这个赛事不在名录里，所以只剩 Dota2）", "Dota2", oneSided.streamKeyword)
        assertEquals("", oneSided.tierLabel)
        assertEquals(0, oneSided.bestOf)

        val unknownLeague = o.live.first { it.matchId == "8006" }
        assertEquals("", unknownLeague.leagueName)
        assertEquals("", unknownLeague.leagueTier)
        assertEquals("", unknownLeague.tierLabel)
        assertEquals("没有 series_id 时大比分是 0 : 0", 0 to 0, unknownLeague.scoreRadiant to unknownLeague.scoreDire)
        assertEquals("series_type 1 = BO3", 3, unknownLeague.bestOf)
        assertEquals("游戏内时间不小于 0", 0L, unknownLeague.gameClock)
        assertEquals(listOf(1, 79, 63), unknownLeague.heroes.radiant)

        val noPlayers = o.live.first { it.matchId == "8009" }
        assertEquals("没有 players 数据时阵容是空的", EsportsHeroes(), noPlayers.heroes)
        assertEquals(0L, noPlayers.gameClock)
    }

    @Test
    fun live_acceptsNullsAndStringsLikeOpenDotaSendsThem() {
        val now = 1_800_000_000L
        val live = arr(
            """{"match_id":8001,"league_id":"19635","team_name_radiant":"A","team_name_dire":"B","team_id_radiant":null,"team_id_dire":null,
                "deactivate_time":null,"last_update_time":"${now - 10}","spectators":null,"game_time":null,"radiant_score":null,"dire_score":null,
                "average_mmr":null,"activate_time":null,"series_id":null,"series_type":null}"""
        )
        val g = Esports.buildOverview(obj(live), null, null, nowSec = now).live.single()

        assertEquals("8001", g.matchId)
        assertEquals("19635", g.leagueId)
        assertEquals(EsportsTeam("0", "A", "A"), g.teamRadiant)
        assertEquals(0, g.killsRadiant)
        assertEquals(0L, g.gameClock)
        assertEquals(0, g.spectators)
        assertEquals(0, g.bestOf)
        assertEquals(listOf<Int>(), g.heroes.radiant)
        assertEquals("A vs B", g.streamKeyword)
    }

    // ==================== 近期赛事 ====================

    @Test
    fun leagueCards_areSortedByTheirLatestMatch_andTrimmedToTwenty() {
        val now = 1_800_000_000L
        val games = (1..25).joinToString(",") { i ->
            val name = if (i == 3) "" else "Fallback $i"
            proMatch(i, now - i * 3600L, "A$i", "B$i", true, leagueId = i, leagueName = name)
        }
        // 赛事 1 的同一个系列（同一天、同一对阵）里再补一局
        val extra = proMatch(100, now - 3700L, "B1", "A1", false, leagueId = 1)
        val leagues = (1..25).joinToString(prefix = "[", postfix = "]") { i ->
            val tier = when (i) { 1 -> "premium"; 2 -> "professional"; 4 -> "amateur"; else -> "excluded" }
            val name = when (i) { 3 -> "null"; 7 -> "null"; else -> "\" League $i \"" }
            """{"leagueid":$i,"tier":"$tier","name":$name,"ticket":null,"banner":null}"""
        }
        val o = Esports.buildOverview(null, obj("[$games,$extra]"), obj(leagues), nowSec = now)

        assertEquals("按最近一场比赛从新到旧，最多 20 个；没有名字的赛事（3）不列出", (1..21).filter { it != 3 }, o.leagues.map { it.leagueId.toInt() })
        val first = o.leagues.first()
        assertEquals("League 1", first.name)
        assertEquals("premium", first.tier)
        assertEquals("顶级赛事", first.tierLabel)
        assertEquals("1 个系列赛 2 局", 1 to 2, first.seriesCount to first.matchCount)
        assertEquals(now - 3600L, first.lastTime)
        assertEquals(3600L, first.ageSec)
        assertEquals("职业赛事", o.leagues.first { it.leagueId == "2" }.tierLabel)
        assertEquals("amateur / excluded 不给标签", "", o.leagues.first { it.leagueId == "4" }.tierLabel)
        val unknown = o.leagues.first { it.leagueId == "7" }
        assertEquals("名录里没有名字的赛事（7）用比赛里带的赛事名", "Fallback 7", unknown.name)
        assertEquals("excluded", unknown.tier)
        assertEquals("", unknown.tierLabel)
    }

    @Test
    fun overviewListsAtMostSixtySeries() {
        val proMatches = arr(*(1..70).map { proMatch(it, 1000L * it, "A", "B", true, seriesId = it) }.toTypedArray())
        val o = Esports.buildOverview(null, obj(proMatches), null, 5000)
        assertEquals(60, o.series.size)
        assertEquals("最新的排在前面", "s70", o.series.first().seriesKey)
        // 赛事卡片按全部系列赛统计，不受 60 条上限影响
        assertEquals(70, o.leagues.single().matchCount)
    }

    // ==================== 赛事详情 ====================

    @Test
    fun leagueDetail_mergesRecentMatchesAndHistory_andReadsBothTeamFieldNames() {
        val proMatches = arr(
            """{"match_id":1,"start_time":1000,"duration":1800,"radiant_win":true,"radiant_team_id":10,"dire_team_id":20,"radiant_name":"A","dire_name":"B","leagueid":5,"league_name":"Cup","series_id":9,"series_type":1}""",
            """{"match_id":8,"start_time":900,"duration":1800,"radiant_win":true,"radiant_team_id":10,"dire_team_id":20,"radiant_name":"A","dire_name":"B","leagueid":6,"league_name":"Other","series_id":0,"series_type":0}"""
        )
        val history = arr(
            // /leagues/{id}/matches 用 radiant_team_name / dire_team_name
            """{"match_id":2,"radiant_win":false,"start_time":2000,"duration":2769,"leagueid":5,"radiant_score":67,"dire_score":55,"radiant_team_id":20,"dire_team_id":10,"radiant_team_name":"A","dire_team_name":"B","series_id":9,"series_type":1}""",
            // 和 /proMatches 里重复的一场
            """{"match_id":1,"radiant_win":true,"start_time":1000,"duration":1800,"leagueid":5,"radiant_team_id":10,"dire_team_id":20,"radiant_team_name":"A","dire_team_name":"B","series_id":9,"series_type":1}""",
            // 没有队名
            """{"match_id":3,"radiant_win":false,"start_time":1500,"duration":2000,"leagueid":5,"radiant_team_id":8642728,"dire_team_id":8607589,"radiant_team_name":null,"dire_team_name":null,"series_id":633568,"series_type":1}""",
            // 别的赛事
            """{"match_id":4,"radiant_win":false,"start_time":1600,"duration":2000,"leagueid":6,"radiant_team_id":1,"dire_team_id":2,"radiant_team_name":"P","dire_team_name":"Q","series_id":1,"series_type":1}"""
        )
        val leagues = arr("""{"leagueid":5,"tier":"professional","name":" Cup "}""")
        val d = Esports.buildLeagueDetail("5", obj(proMatches), obj(history), obj(leagues), nowSec = 5000)

        assertEquals("5", d.league.leagueId)
        assertEquals("Cup", d.league.name)
        assertEquals("professional", d.league.tier)
        assertEquals("职业赛事", d.league.tierLabel)
        assertEquals(2, d.league.matchCount)
        assertEquals(1, d.league.seriesCount)
        assertEquals(2000L, d.league.lastTime)
        assertEquals(5000L, d.generatedAt)

        val s = d.series.single()
        assertEquals("s9", s.seriesKey)
        assertEquals(listOf("2", "1"), s.games.map { it.matchId })
        // 最新一局 A 是天辉、B 是夜魇：A 是 A 队（队伍编号跟着那一局的 radiant_team_id 走）。最新一局 B 赢、老的一局 A 赢
        assertEquals(listOf("B", "A"), s.games.map { it.winner })
        assertEquals(1, s.scoreA)
        assertEquals(1, s.scoreB)
        assertEquals(EsportsTeam("20", "A", "A"), s.teamA)
        assertEquals(EsportsTeam("10", "B", "B"), s.teamB)
    }

    @Test
    fun leagueDetail_listsAtMostTwoHundredSeries_andCountsThemAll() {
        val history = arr(*(1..201).map { i ->
            """{"match_id":$i,"radiant_win":true,"start_time":${1000L * i},"duration":1000,"leagueid":5,"radiant_team_id":10,"dire_team_id":20,"radiant_team_name":"A","dire_team_name":"B","series_id":$i,"series_type":0}"""
        }.toTypedArray())
        val d = Esports.buildLeagueDetail("5", null, obj(history), null, nowSec = 5000)

        assertEquals(200, d.series.size)
        assertEquals("概要按全部系列赛统计", 201, d.league.seriesCount)
        assertEquals(201, d.league.matchCount)
        assertEquals("最新的排在前面", 201L * 1000, d.series.first().lastTime)
        // 名录里没有这个赛事：名称为空，不编造
        assertEquals("", d.league.name)
        assertEquals("", d.league.tierLabel)
    }

    @Test
    fun leagueDetail_withoutAnyMatchedGame_isEmpty() {
        val d = Esports.buildLeagueDetail("5", obj(arr(proMatch(1, 1000, "A", "B", true, leagueId = 6))), obj("[]"), obj("[]"), 5000)
        assertEquals(0, d.league.matchCount)
        assertEquals(0, d.league.seriesCount)
        assertEquals(0L, d.league.lastTime)
        assertTrue(d.series.isEmpty())
    }

    // ==================== 看直播 ====================

    @Test
    fun streamKeyword_usesTheMatchup_orFallsBackToTheLeagueName() {
        assertEquals("Team X vs Team Y", Esports.streamKeyword("Cup", "Team X", "Team Y"))
        assertEquals("Dota2 Cup", Esports.streamKeyword("Cup", "", null))
        assertEquals("Dota2", Esports.streamKeyword(null, null, null))
        assertEquals("Dota2", Esports.streamKeyword("   ", "A", null))
    }

    @Test
    fun streamChoices_buildPlatformUrls_inOrder() {
        val choices = Esports.streamChoices(null, "Team Spirit", "PSG.LGD")

        assertEquals(listOf("斗鱼", "虎牙", "B站直播", "抖音", "Twitch", "YouTube"), choices.map { it.name })
        assertEquals("国内在前，国外在后", listOf("国内", "国内", "国内", "国内", "国外", "国外"), choices.map { it.region })
        assertEquals(listOf("douyu", "huya", "bilibili", "douyin", "twitch", "youtube"), choices.map { it.id })
        assertEquals("https://www.douyu.com/search?keyword=Team%20Spirit%20vs%20PSG.LGD", choices[0].url)
        assertEquals("https://www.huya.com/search?searchKeyword=Team%20Spirit%20vs%20PSG.LGD", choices[1].url)
        assertEquals("https://search.bilibili.com/live?keyword=Team%20Spirit%20vs%20PSG.LGD", choices[2].url)
        assertEquals("抖音的关键词在路径里", "https://www.douyin.com/search/Team%20Spirit%20vs%20PSG.LGD?type=live", choices[3].url)
        assertEquals("Twitch 固定跳到 Dota 2 直播分区", "https://www.twitch.tv/directory/game/Dota%202", choices[4].url)
        assertEquals("YouTube 多加一个 live", "https://www.youtube.com/results?search_query=Team%20Spirit%20vs%20PSG.LGD%20live", choices[5].url)

        // 只有赛事名：中文按 UTF-8 转义
        val byLeague = Esports.streamChoices("护鼠宝", null, null)
        assertEquals("https://www.douyu.com/search?keyword=Dota2%20%E6%8A%A4%E9%BC%A0%E5%AE%9D", byLeague[0].url)
        assertEquals("https://www.youtube.com/results?search_query=Dota2%20%E6%8A%A4%E9%BC%A0%E5%AE%9D%20live", byLeague[5].url)
    }

    @Test
    fun uriComponentEncoding_matchesJavascriptEncodeURIComponent() {
        // 空格是 %20（不是 +）；! ~ * ' ( ) 不转义；& ? # = / % + 会被转义
        assertEquals("a%20b%26c!~'*()_", Esports.encodeUriComponent("a b&c!~'*()_"))
        assertEquals("%3F%23%3D%2F%20%25%2B", Esports.encodeUriComponent("?#=/ %+"))
        assertEquals("Team%20A%20vs%20Team%20B", Esports.encodeUriComponent("Team A vs Team B"))
        // 和 encodeURIComponent 的结果逐个对过：西里尔文、表情、保留字符
        assertEquals("%D0%9A%D0%B8%D0%B1%D0%B5%D1%80%20%D0%A1%D1%82%D0%AB%D1%87%D0%9A%D0%B0", Esports.encodeUriComponent("Кибер СтЫчКа"))
        assertEquals("emoji%20%F0%9F%98%80%20x", Esports.encodeUriComponent("emoji 😀 x"))
        assertEquals("a%2Bb%2Fc%3Fd%3De%26f%23g", Esports.encodeUriComponent("a+b/c?d=e&f#g"))
        assertEquals("100%25%20-%20_%20.", Esports.encodeUriComponent("100% - _ ."))
    }

    // ==================== 小工具 ====================

    @Test
    fun shortName_takesInitialsOrTheFirstFourLetters() {
        assertEquals("TS", Esports.shortName("Team Spirit"))
        assertEquals("TL", Esports.shortName("  Team Liquid "))
        assertEquals("PSG.", Esports.shortName("psg.lgd"))
        assertEquals("ABCD", Esports.shortName("A B C D E F"))
        assertEquals("X", Esports.shortName("x"))
        assertEquals("?", Esports.shortName(""))
        assertEquals("?", Esports.shortName("   "))
    }

    @Test
    fun tierLabels_areOnlyGivenToPremiumAndProfessional() {
        assertEquals("顶级赛事", Esports.tierLabel("premium"))
        assertEquals("职业赛事", Esports.tierLabel("professional"))
        assertEquals("", Esports.tierLabel("amateur"))
        assertEquals("", Esports.tierLabel("excluded"))
        assertEquals("", Esports.tierLabel(null))
    }

    @Test
    fun clockText_addsTheHourOnlyWhenNeeded() {
        assertEquals("0:00", Esports.clockText(0))
        assertEquals("5:03", Esports.clockText(303))
        assertEquals("59:59", Esports.clockText(3599))
        assertEquals("1:00:00", Esports.clockText(3600))
        assertEquals("1:05:00", Esports.clockText(3900))
        assertEquals("0:00", Esports.clockText(-5))
    }

    // ==================== 对阵下面的小字 ====================

    @Test
    fun liveNote_namesTheGameTheClockAndTheFormat() {
        assertEquals("第 3 局 · 23:45 · BO5", Esports.liveNote(3, "23:45", 5))
        // 没有赛制信息时不留结尾的间隔点
        assertEquals("第 1 局 · 12:05", Esports.liveNote(1, "12:05", 0))
    }

    @Test
    fun seriesNote_joinsLeagueFormatAndTime_andSkipsBlankParts() {
        assertEquals("ESL One · BO3 · 3小时前", Esports.seriesNote("ESL One", 3, "3小时前"))
        assertEquals("DreamLeague · 单场 · 5分钟前", Esports.seriesNote("DreamLeague", 1, "5分钟前"))
        // 赛事详情页里都是同一个赛事：不再重复赛事名
        assertEquals("BO3 · 3小时前", Esports.seriesNote("ESL One", 3, "3小时前", withLeague = false))
        // 没有赛事名 / 时间的那部分跳过，不留 " · " 的空档
        assertEquals("BO5", Esports.seriesNote("", 5, ""))
        assertEquals("BO5 · 刚刚", Esports.seriesNote("   ", 5, "刚刚"))
    }
}
