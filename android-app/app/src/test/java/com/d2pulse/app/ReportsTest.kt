package com.d2pulse.app

import com.d2pulse.app.domain.Reports
import com.d2pulse.app.domain.WeekBucket
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * 每周战报 / 迷乱奇境的整理规则：服务端 reports.js 是准绳，期望值逐条对应 d2h-work/unit-test-reports.mjs（12 条）
 * 外加两条分桶 / 活动报告的补充检查。
 */
class ReportsTest {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private fun utc(y: Int, m: Int, d: Int, h: Int = 0, min: Int = 0): Long =
        LocalDateTime.of(y, m, d, h, min, 0).toEpochSecond(ZoneOffset.UTC)

    /** unit-test-reports.mjs 的 mk：一场对局在 /players/{id}/matches 里的一行 */
    private fun mk(
        startTime: Long,
        win: Boolean,
        heroId: Int,
        duration: Int = 1800,
        kills: Int = 5,
        deaths: Int = 3,
        assists: Int = 8,
        gameMode: Int = 22,
        lobbyType: Int = 7
    ): JsonObject = buildJsonObject {
        put("match_id", "$startTime")
        put("start_time", startTime)
        put("player_slot", if (win) 0 else 128)
        put("radiant_win", true)
        put("hero_id", heroId)
        put("duration", duration)
        put("kills", kills)
        put("deaths", deaths)
        put("assists", assists)
        put("game_mode", gameMode)
        put("lobby_type", lobbyType)
    }

    private fun rows(vararg list: JsonObject): JsonArray = JsonArray(list.toList())

    // ==================== weekOf ====================

    // 2026-12-28 is a Monday; 2026-12-27 23:30 Beijing (= 15:30 UTC) belongs to the previous week (12.21 – 12.27)

    @Test
    fun weekOf_mondayUtcStartsTheWeek() {
        val mon = Reports.weekOf(utc(2026, 12, 28, 0, 0)) // 2026-12-28 08:00 Beijing
        assertEquals("2026-W53", mon.key)
        assertEquals("12.28 – 1.3", mon.label)
        assertEquals("2026年12月", mon.monthLabel)
        assertEquals(utc(2026, 12, 27, 16, 0), mon.start)
    }

    @Test
    fun weekOf_sundayNightBeijingIsStillThePreviousWeek() {
        val sunNight = Reports.weekOf(utc(2026, 12, 27, 15, 30))
        assertEquals("2026-W52", sunNight.key)
        assertEquals("12.21 – 12.27", sunNight.label)
        assertEquals("2026年12月", sunNight.monthLabel)
    }

    @Test
    fun weekOf_mondayMidnightBeijingExactlyStartsTheNewWeek() {
        val monEarly = Reports.weekOf(utc(2026, 12, 27, 16, 0)) // Monday 00:00 Beijing
        assertEquals("2026-W53", monEarly.key)
        assertEquals(utc(2026, 12, 27, 16, 0), monEarly.start)
    }

    @Test
    fun weekOf_jan1BelongsToTheIsoWeekOfItsThursday() {
        val jan1 = Reports.weekOf(utc(2027, 1, 1))
        assertEquals("2026-W53", jan1.key)
    }

    @Test
    fun weekOf_isoWeekNumberForYearsNotStartingOnAThursday() {
        // unit-test-reports.mjs：1 月 1 日是星期几的年份都要算对（第 1 周 = 包含 1 月 4 日的那一周）
        listOf(
            Triple(2027, 1, 4) to "2027-W01",
            Triple(2027, 11, 1) to "2027-W44",
            Triple(2028, 1, 3) to "2028-W01",
            Triple(2028, 10, 2) to "2028-W40",
            Triple(2033, 1, 3) to "2033-W01",
            Triple(2034, 1, 2) to "2034-W01",
            Triple(2029, 1, 1) to "2029-W01",
            Triple(2030, 1, 7) to "2030-W02"
        ).forEach { (date, key) ->
            val (y, m, d) = date
            assertEquals("$y-$m-$d", key, Reports.weekOf(utc(y, m, d)).key)
        }
        // 周的标签跟着周四所在的年份 / 月份走：2027-01-01（周五）在 2026 年 12 月的那一周里
        val w = Reports.weekOf(utc(2027, 1, 1))
        assertEquals("12.28 – 1.3", w.label)
        assertEquals("2026年12月", w.monthLabel)
    }

    // ==================== summarizeWeek ====================

    private val week: WeekBucket = Reports.weekOf(utc(2026, 12, 22)) // Tuesday 12.22
    private val base: Long = week.start
    private val matches: List<JsonObject> = listOf(
        mk(base + 86400L * 2, true, 106),
        mk(base + 86400L * 2 + 100, true, 106),
        mk(base + 86400L * 3, false, 74, gameMode = 23, lobbyType = 0),
        mk(base + 86400L * 4, true, 74),
        mk(base + 86400L * 5, true, 1, duration = 3600, kills = 12, deaths = 2, assists = 9),
        mk(base + 86400L * 6, false, 1),
        mk(base + 86400L * 6 + 50, false, 1)
    )
    // 和 unit-test-reports.mjs 一样：base 之前 10 天 73、周中 74、之后 20 天 75（时间是 toISOString() 的写法）
    private val ratings: JsonArray = json.parseToJsonElement(
        """[
            {"time":"2026-12-10T16:00:00.000Z","rank_tier":73},
            {"time":"2026-12-23T16:00:00.000Z","rank_tier":74},
            {"time":"2027-01-09T16:00:00.000Z","rank_tier":75}
        ]"""
    ) as JsonArray

    private fun ratingsList(): List<JsonObject> = ratings.map { it as JsonObject }

    @Test
    fun summary_gamesWinsWinRateRankedTurbo() {
        val s = Reports.summarizeWeek(week, matches.shuffled(java.util.Random(7)), ratingsList())
        assertEquals(7, s.games)
        assertEquals(4, s.wins)
        assertEquals(3, s.losses)
        assertEquals(57.1, s.winRate, 0.0)
        assertEquals(6, s.rankedGames)
        assertEquals(1, s.turboGames)
        assertEquals("2026-W52", s.key)
    }

    @Test
    fun summary_kdaDurationsStreaks() {
        val s = Reports.summarizeWeek(week, matches, ratingsList())
        assertEquals(4.95, s.kda, 0.0)
        assertEquals(7 * 1800 + 1800, s.durationTotal)
        assertEquals(2057, s.avgDuration)
        // W W L W W L L -> best 2, worst 2
        assertEquals(2, s.bestWinStreak)
        assertEquals(2, s.worstLoseStreak)
        assertEquals(42, s.kills)
        assertEquals(20, s.deaths)
        assertEquals(57, s.assists)
    }

    @Test
    fun summary_heroesSortedByGamesBestHeroByWinsMostPlayed() {
        val s = Reports.summarizeWeek(week, matches, ratingsList())
        assertEquals(1, s.mostPlayedHero!!.heroId)
        assertEquals(3, s.mostPlayedHero!!.games)
        assertEquals(106, s.bestHero!!.heroId)
        assertEquals(2, s.bestHero!!.wins)
        assertEquals("1,106,74", s.topHeroes.joinToString(",") { "${it.heroId}" })
        assertEquals(33.3, s.topHeroes[0].winRate, 0.0)
        assertEquals(100.0, s.topHeroes[1].winRate, 0.0)
        assertEquals("敌法师", s.topHeroes[0].name)
        assertEquals("火猫", s.topHeroes[1].short)
        assertTrue(s.topHeroes[0].heroIconUrl.endsWith("/antimage.png"))
    }

    @Test
    fun summary_rankStartEndDeltaFromTheRatingsHistory() {
        val s = Reports.summarizeWeek(week, matches, ratingsList())
        assertEquals(73, s.rankStart!!.rankTier)
        assertEquals(74, s.rankEnd!!.rankTier)
        assertEquals(1, s.rankDelta)
        assertEquals("超凡IV", s.rankEnd!!.rankShort)
        assertEquals("超凡III", s.rankStart!!.rankShort)
    }

    @Test
    fun summary_longestGame() {
        val s = Reports.summarizeWeek(week, matches, ratingsList())
        val g = s.longestGame!!
        assertEquals(3600, g.duration)
        assertTrue(g.win)
        assertEquals(1, g.hero.heroId)
        assertEquals("${base + 86400L * 5}", g.matchId)
    }

    @Test
    fun summary_noRatingsHistoryGivesNullRankFields() {
        val noRank = Reports.summarizeWeek(week, matches, emptyList())
        assertNull(noRank.rankStart)
        assertNull(noRank.rankEnd)
        assertNull(noRank.rankDelta)
        // 解析不了的时间（服务端 new Date(x) 是 Invalid Date）按跳过处理
        val bad = rows(buildJsonObject { put("time", "not a date"); put("rank_tier", 80) })
        assertNull(Reports.summarizeWeek(week, matches, bad.map { it as JsonObject }).rankStart)
    }

    @Test
    fun summary_emptyWeek() {
        val empty = Reports.summarizeWeek(week, emptyList(), emptyList())
        assertEquals(0, empty.games)
        assertEquals(0.0, empty.winRate, 0.0)
        assertEquals(0.0, empty.kda, 0.0)
        assertNull(empty.mostPlayedHero)
        assertNull(empty.longestGame)
        assertNull(empty.bestHero)
        assertEquals(0, empty.bestWinStreak)
        assertEquals(0, empty.worstLoseStreak)
        assertTrue(empty.topHeroes.isEmpty())
    }

    @Test
    fun excludedModesAndEventDefinition() {
        assertTrue(19 in Reports.EXCLUDED_MODES)
        assertEquals(setOf(6, 7, 9, 10, 11, 15, 18, 19, 20, 21, 25), Reports.EXCLUDED_MODES)
        assertEquals(19, Reports.EVENT_MODE)
        assertEquals("迷乱奇境", Reports.EVENT_NAME)
        assertEquals(1795507200L, Reports.EVENT_START)
    }

    // ==================== 分桶 / 活动报告（补充） ====================

    @Test
    fun buildWeeklyReport_bucketsByWeekNewestFirstAndSkipsExcludedModes() {
        val w2 = Reports.weekOf(base - 7 * 86400L)
        val w3 = Reports.weekOf(base - 14 * 86400L)
        val all = rows(
            // 乱序给：分桶后按周的起点排，周内按开赛时间排
            mk(w2.start + 200, false, 5), mk(w3.start + 100, false, 8, gameMode = 19), mk(base + 86400L * 6, false, 1),
            mk(w3.start + 100, false, 8, gameMode = 4), mk(base + 86400L * 2, true, 106), mk(w2.start + 100, true, 5),
            mk(base + 86400L * 3, false, 74), mk(base + 86400L * 4, true, 74), mk(base + 86400L * 2 + 100, true, 106),
            mk(base + 86400L * 5, true, 1, duration = 3600, kills = 12, deaths = 2, assists = 9), mk(base + 86400L * 6 + 50, false, 1)
        )
        // "本周"按 now 判断：12.27 中午看，W52 还没过完
        val report = Reports.buildWeeklyReport("123", all, ratings, nowSec = utc(2026, 12, 27, 12))!!
        assertEquals("123", report.accountId)
        assertEquals(listOf("2026-W52", "2026-W51", "2026-W50"), report.weeks.map { it.key })
        assertEquals(listOf("2026年12月", "2026年12月", "2026年12月"), report.weeks.map { it.monthLabel })
        assertEquals(listOf(7, 2, 1), report.weeks.map { it.games })
        assertEquals(listOf(4, 1, 0), report.weeks.map { it.wins })
        assertEquals(listOf(true, false, false), report.weeks.map { it.current })
        assertEquals(10, report.totalGames)
        assertEquals(5, report.totalWins)
        assertEquals(50.0, report.totalWinRate, 0.0)
        // 只列最近两周
        val two = Reports.buildWeeklyReport("123", all, ratings, nowSec = utc(2026, 12, 27, 12), maxWeeks = 2)!!
        assertEquals(2, two.weeks.size)
        assertEquals(9, two.totalGames)
        assertEquals(5, two.totalWins)
        // 没有对局列表（接口没拿到）→ null；空列表 → 没有任何一周
        assertNull(Reports.buildWeeklyReport("123", null, ratings))
        assertTrue(Reports.buildWeeklyReport("123", rows(), null)!!.weeks.isEmpty())
        assertEquals(0.0, Reports.buildWeeklyReport("123", rows(), null)!!.totalWinRate, 0.0)
        // 全是不计入的模式 → 没有任何一周
        assertTrue(Reports.buildWeeklyReport("123", rows(mk(base + 10, true, 1, gameMode = 19)), null)!!.weeks.isEmpty())
    }

    @Test
    fun buildEventReport_countsOnlyGamesAfterTheEventStarted() {
        val evRows = rows(
            mk(Reports.EVENT_START - 10, true, 5), mk(base + 86400L * 3, false, 74),
            mk(Reports.EVENT_START, true, 5), mk(base + 86400L * 2, true, 106), mk(base + 86400L * 2 + 100, true, 106),
            mk(base + 86400L * 4, true, 74), mk(base + 86400L * 5, true, 1, duration = 3600, kills = 12, deaths = 2, assists = 9),
            mk(base + 86400L * 6, false, 1), mk(base + 86400L * 6 + 50, false, 1)
        )
        val ev = Reports.buildEventReport(evRows)!!
        assertEquals("迷乱奇境", ev.name)
        assertEquals("THE MIDWAY OF MADNESS", ev.nameEn)
        assertEquals(Reports.EVENT_START, ev.since)
        // 活动开始前的那场不算
        assertEquals(8, ev.games)
        assertEquals(5, ev.wins)
        assertEquals(3, ev.losses)
        assertEquals(62.5, ev.winRate, 0.0)
        // 活动开始的那场赢了，接着 W W L W W L L：最长连通关 3、最长连败 2
        assertEquals(3, ev.bestWinStreak)
        assertEquals(2, ev.worstLoseStreak)
        assertEquals(16200, ev.durationTotal)
        assertEquals(2025, ev.avgDuration)
        assertEquals(listOf(1, 106, 74), ev.heroes.map { it.heroId })
        // 最近比赛：新 → 旧，最多 10 场
        assertEquals(8, ev.recent.size)
        assertEquals("${base + 86400L * 6 + 50}", ev.recent[0].matchId)
        assertFalse(ev.recent[0].win)
        assertEquals("${Reports.EVENT_START}", ev.recent[7].matchId)
        assertEquals("水晶室女", ev.recent[7].hero.name)
        assertEquals(1800, ev.recent[7].duration)
        assertNull(Reports.buildEventReport(null))
        // 没有活动局
        val none = Reports.buildEventReport(rows(mk(Reports.EVENT_START - 10, true, 5)))!!
        assertEquals(0, none.games)
        assertTrue(none.recent.isEmpty())
        assertTrue(none.heroes.isEmpty())
    }

    @Test
    fun formatting_hoursAndDate() {
        assertEquals("42 分钟", Reports.fmtHours(42 * 60))
        assertEquals("1 小时 0 分", Reports.fmtHours(3600))
        assertEquals("18 小时 17 分", Reports.fmtHours(18 * 3600 + 17 * 60 + 59))
        assertEquals("0 分钟", Reports.fmtHours(-5))
        assertEquals("0 分钟", Reports.fmtHours(0))
        assertEquals("12月28日", Reports.fmtDate(utc(2026, 12, 28, 0, 0), ZoneOffset.UTC))
        assertNotNull(Reports.fmtDate(utc(2026, 12, 28)))
    }
}
