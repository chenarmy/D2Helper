package com.d2pulse.app.domain

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

/*
 * 每周战报 + 迷乱奇境（活动模式）统计：都从 OpenDota 的对局列表算出来。规则和服务端 reports.js 一致
 * （weekOf / summarizeWeek / buildWeeklyReport / buildEventReport / EXCLUDED_MODES / EVENT），四个端用同一套，
 * 纯函数、不发请求（接口在 network/OpenDotaClient 的 loadWeeklyReport / loadEventReport）。
 *
 * - 一周从周一 00:00（北京时间）开始；四个端都不依赖时区库，统一按 UTC+8 算（java.time 只用来换算年月日）。
 * - 不计入战报的模式：教学 / 活动 / 技能征召 / 1v1 / 教练等。
 * - 迷乱奇境：OpenDota 把活动局记成 game_mode 19，只算活动开始时间之后的。
 * 输入是接口的原始 JSON（/players/{id}/matches 的一行、/players/{id}/ratings 的一行），字段有时是数字、有时是字符串，统一按 JS 的 Number() 读。
 */

/** 一场比赛所属的周（时间为 UTC 秒；start 是周一 00:00 北京时间，end 是周日 23:59:59） */
data class WeekBucket(
    /** ISO 周：2026-W53 */
    val key: String,
    val start: Long,
    val end: Long,
    /** 12.21 – 12.27（按北京时间写，不然周一 00:00 ~ 08:00 的比赛会显示成周日） */
    val label: String,
    /** 2026年12月（这一周的周四所在月份） */
    val monthLabel: String
)

/** 战报里的一名英雄（英雄图 + 场次） */
data class ReportHero(
    val heroId: Int,
    val name: String,
    val short: String,
    val colorHex: Long,
    val heroIconUrl: String,
    val games: Int,
    val wins: Int,
    val winRate: Double
)

/** 段位变化历史里某个时间点的段位 */
data class ReportRankPoint(val rankTier: Int, val rankShort: String)

data class ReportLongestGame(val matchId: String, val duration: Int, val win: Boolean, val hero: ReportHero)

/** 一周的战报 */
data class WeekSummary(
    val key: String,
    val start: Long,
    val end: Long,
    val label: String,
    val monthLabel: String,
    val games: Int,
    val wins: Int,
    val losses: Int,
    val winRate: Double,
    /** 天梯场数（lobby_type 5 / 6 / 7） */
    val rankedGames: Int,
    val turboGames: Int,
    val durationTotal: Int,
    val avgDuration: Int,
    val kills: Int,
    val deaths: Int,
    val assists: Int,
    val kda: Double,
    val bestWinStreak: Int,
    val worstLoseStreak: Int,
    val topHeroes: List<ReportHero>,
    val bestHero: ReportHero?,
    val mostPlayedHero: ReportHero?,
    val rankStart: ReportRankPoint?,
    val rankEnd: ReportRankPoint?,
    /** 这一周里段位升了几颗星（负数 = 掉星）；周初 / 周末任一个没有段位记录时为 null */
    val rankDelta: Int?,
    val longestGame: ReportLongestGame?,
    /** 这一周还没过完 */
    val current: Boolean = false
)

/** 每周战报：最近若干个有对局的周（新 → 旧） */
data class WeeklyReport(
    val accountId: String,
    val weeks: List<WeekSummary>,
    val totalGames: Int,
    val totalWins: Int,
    val totalWinRate: Double
) {
    companion object {
        const val TIMEZONE = "UTC+8（周一为一周的开始）"
    }
}

/** 迷乱奇境里的一场 */
data class EventMatch(
    val matchId: String,
    val win: Boolean,
    val duration: Int,
    val startTime: Long,
    val hero: ReportHero
)

/** 迷乱奇境：活动模式的场次 / 通关 / 连胜 / 常用英雄 / 最近比赛 */
data class EventReport(
    val name: String,
    val nameEn: String,
    val since: Long,
    val games: Int,
    val wins: Int,
    val losses: Int,
    val winRate: Double,
    val avgDuration: Int,
    val durationTotal: Int,
    val bestWinStreak: Int,
    val worstLoseStreak: Int,
    val heroes: List<ReportHero>,
    val recent: List<EventMatch>
)

object Reports {
    /** 周一 00:00（北京时间）为一周的开始 */
    const val WEEK_TZ_OFFSET = 8 * 3600L
    /** 不计入战报的模式：教学 / 活动 / 技能征召 / 1v1 / 教练 etc.（game_mode 编号见 OpenDota constants/game_mode） */
    val EXCLUDED_MODES: Set<Int> = setOf(6, 7, 9, 10, 11, 15, 18, 19, 20, 21, 25)
    /** 最近一次活动（迷乱奇境）：OpenDota 把活动局记成 game_mode 19，只算这个开始时间之后的 */
    const val EVENT_MODE = 19
    const val EVENT_NAME = "迷乱奇境"
    const val EVENT_NAME_EN = "THE MIDWAY OF MADNESS"
    const val EVENT_START = 1_795_507_200L
    /** 最多列几个周 */
    const val MAX_WEEKS = 8

    private const val DAY_SEC = 86_400L
    private val RANKED_LOBBIES = setOf(5, 6, 7)

    /** 一个周的对局（分桶时用） */
    private class WeekMatches(val week: WeekBucket, val matches: MutableList<JsonObject>)

    // ---------------- 取值的小工具（JS 语义，实现在 TextUtil.kt 顶部） ----------------

    /** JS 的 Number(v) || 0：不是数字按 0 算 */
    private fun num(v: JsonElement?): Double = jsNum(v)

    private fun int(v: JsonElement?): Int = num(v).toInt()

    /** JS 的 Math.floor(Number(v) || 0)：时间戳（秒）用 Long 接，免得 2038 年以后溢出 */
    private fun floorSec(v: JsonElement?): Long = Math.floor(num(v)).toLong()

    /** JS 的 String(v)：数字写成整数（match_id 在 OpenDota 里是数字）；没有这个字段时和服务端一样是 "undefined" */
    private fun str(v: JsonElement?): String = v.jsStringOrNull() ?: "undefined"

    private fun objects(arr: JsonArray?): List<JsonObject> = arr.orEmpty().mapNotNull { it as? JsonObject }

    private fun r1(n: Double): Double = jsRound(n * 10.0) / 10.0
    private fun r2(n: Double): Double = jsRound(n * 100.0) / 100.0

    // ---------------- 周 ----------------

    /**
     * 一场比赛所属的周。
     *
     * 对照向量（d2h-work/unit-test-reports.mjs）：
     * - 2026-12-28 00:00 UTC（北京时间周一 08:00）→ 2026-W53，12.28 – 1.3，2026年12月
     * - 2026-12-27 15:30 UTC（周日 23:30 北京）→ 还是 2026-W52，12.21 – 12.27
     * - 2026-12-27 16:00 UTC（正好周一 00:00 北京）→ 2026-W53，start = 那一刻
     * - 2027-01-01（周五）→ 2026-W53（按这一周周四所在的年份）
     */
    fun weekOf(startTime: JsonElement?): WeekBucket {
        val local = Math.floor(num(startTime)) + WEEK_TZ_OFFSET
        val day = Math.floor(local / DAY_SEC).toLong()
        val dow = (day + 3) % 7 // 0 = 周一（1970-01-01 是周四）
        val start = (day - dow) * DAY_SEC - WEEK_TZ_OFFSET
        val end = start + 7 * DAY_SEC - 1
        // 标签按北京时间写：start + 8h 正好是周一 00:00（86400 的整数倍），end + 8h 是周日 23:59:59（向下取整就是周日）
        val d = LocalDate.ofEpochDay(Math.floorDiv(start + WEEK_TZ_OFFSET, DAY_SEC))
        val e = LocalDate.ofEpochDay(Math.floorDiv(end + WEEK_TZ_OFFSET, DAY_SEC))
        // ISO 周号：按这一周周四所在年份；第 1 周是包含 1 月 4 日的那一周
        val thursday = d.plusDays(3)
        val year = thursday.year
        val jan1 = LocalDate.of(year, 1, 1)
        val jan1IsoDow = jan1.dayOfWeek.value // 周一 = 1 … 周日 = 7
        val week1Thursday = jan1.toEpochDay() + (if (jan1IsoDow <= 4) 4 - jan1IsoDow else 11 - jan1IsoDow)
        val weekNo = ((thursday.toEpochDay() - week1Thursday) / 7 + 1).toInt()
        return WeekBucket(
            key = "$year-W${pad(weekNo)}",
            start = start,
            end = end,
            label = "${d.monthValue}.${d.dayOfMonth} – ${e.monthValue}.${e.dayOfMonth}",
            monthLabel = "${year}年${thursday.monthValue}月"
        )
    }

    /** 一场比赛所属的周（开赛时间，UTC 秒） */
    fun weekOf(startSec: Long): WeekBucket = weekOf(JsonPrimitive(startSec))

    private fun pad(n: Int): String = if (n < 10) "0$n" else "$n"

    // ---------------- 一周的战报 ----------------

    /** 这一场是否赢了：天辉（player_slot < 128）赢了、或夜魇输了（服务端：Boolean(radiant_win)，见 [jsTruthy]） */
    private fun won(m: JsonObject): Boolean = (num(m["player_slot"]) < 128) == m["radiant_win"].jsTruthy()

    private fun isRanked(m: JsonObject): Boolean = int(m["lobby_type"]) in RANKED_LOBBIES

    private fun isTurbo(m: JsonObject): Boolean = int(m["game_mode"]) == 23

    /** 英雄字段和其它接口一致（名字 / 简称 / 图标来自内置英雄表） */
    private fun heroCard(heroId: Int, games: Int = 0, wins: Int = 0, winRate: Double = 0.0): ReportHero {
        val meta = DotaMeta.getHero(heroId)
        return ReportHero(
            heroId = meta.id, name = meta.name, short = meta.short, colorHex = meta.colorHex,
            heroIconUrl = DotaMeta.heroIconUrl(meta.id), games = games, wins = wins, winRate = winRate
        )
    }

    /** 每个英雄的场次 / 胜场（按第一次出现的顺序） */
    private fun heroAgg(matches: List<JsonObject>): List<ReportHero> {
        // LinkedHashMap 保持第一次出现的顺序，排序结果才和服务端（JS 的 Map）一致
        val games = LinkedHashMap<Int, IntArray>()
        for (m in matches) {
            val id = int(m["hero_id"])
            if (id == 0) continue
            val agg = games.getOrPut(id) { IntArray(2) }
            agg[0] += 1
            if (won(m)) agg[1] += 1
        }
        return games.map { (id, agg) -> heroCard(id, agg[0], agg[1], r1(agg[1].toDouble() / agg[0] * 100.0)) }
    }

    /** 最长连胜 / 连败：按时间顺序，赢了 +1、输了 −1。返回 (最长连胜, 最长连败) */
    private fun streaks(matchesAsc: List<JsonObject>): Pair<Int, Int> {
        var best = 0
        var worst = 0
        var cur = 0
        for (m in matchesAsc) {
            cur = if (won(m)) maxOf(1, cur + 1) else minOf(-1, cur - 1)
            best = maxOf(best, cur)
            worst = minOf(worst, cur)
        }
        return best to -worst
    }

    // ratings 的 time 是 ISO-8601 字符串（2025-12-07T06:17:44.920Z）；解析不了的条目和服务端一样跳过。
    // 先按 Instant 读（Android 8~11 自带的 java.time 只认 Z），再按带时区偏移的写法读一次
    private fun ratingTime(raw: JsonElement?): Long? {
        val s = raw.jsStringOrNull()?.trim().orEmpty()
        if (s.isEmpty()) return null
        return try {
            Instant.parse(s).epochSecond
        } catch (_: Exception) {
            try {
                OffsetDateTime.parse(s).toInstant().epochSecond
            } catch (_: Exception) {
                null
            }
        }
    }

    /** 段位变化历史里，某个时间点（UTC 秒）之前的最新段位；没有返回 null */
    fun rankAt(ratings: List<JsonObject>, timeSec: Long): ReportRankPoint? {
        var hitT = 0L
        var hitTier = 0
        var found = false
        for (r in ratings) {
            val t = ratingTime(r["time"]) ?: continue
            if (t <= timeSec && (!found || t > hitT)) {
                hitT = t
                hitTier = int(r["rank_tier"])
                found = true
            }
        }
        if (!found) return null
        return ReportRankPoint(hitTier, DotaMeta.decodeRankTier(hitTier).rankShort)
    }

    /**
     * 把一周的对局（任意顺序）整理成战报。
     *
     * 对照向量（unit-test-reports.mjs：7 场 4 胜 3 负）→ 胜率 57.1、天梯 6 场、加速 1 场、KDA 4.95、连胜 2 / 连败 2、
     * 英雄池 1(3 场) / 106(2 场) / 74(2 场)、最佳英雄 106、段位 73 → 74（+1）、最长一场 3600 秒
     */
    fun summarizeWeek(week: WeekBucket, matches: List<JsonObject>, ratings: List<JsonObject> = emptyList()): WeekSummary {
        // sortedBy 是稳定排序：同一时间开的几场保持接口给的顺序（和 JS 的 sort 一致）
        val asc = matches.sortedBy { num(it["start_time"]) }
        val games = asc.size
        val wins = asc.count(::won)
        val heroes = heroAgg(asc).sortedWith(compareByDescending<ReportHero> { it.games }.thenByDescending { it.wins })
        var durationTotal = 0
        var kills = 0
        var deaths = 0
        var assists = 0
        for (m in asc) {
            durationTotal += int(m["duration"])
            kills += int(m["kills"])
            deaths += int(m["deaths"])
            assists += int(m["assists"])
        }
        val st = streaks(asc)
        // 最佳英雄：赢过场里胜场最多的（一样的看场次少的）；没有赢过的英雄时为 null
        val bestHero = heroes.filter { it.wins > 0 }
            .sortedWith(compareByDescending<ReportHero> { it.wins }.thenBy { it.games })
            .firstOrNull()
        val rankStart = rankAt(ratings, week.start)
        val rankEnd = rankAt(ratings, week.end)
        // 最长的一场：时长严格更长的才替换（一样的保留先打的那场）
        var longestGame: JsonObject? = null
        for (m in asc) {
            if (longestGame == null || num(m["duration"]) > num(longestGame["duration"])) longestGame = m
        }
        return WeekSummary(
            key = week.key,
            start = week.start,
            end = week.end,
            label = week.label,
            monthLabel = week.monthLabel,
            games = games,
            wins = wins,
            losses = games - wins,
            winRate = if (games > 0) r1(wins.toDouble() / games * 100.0) else 0.0,
            rankedGames = asc.count(::isRanked),
            turboGames = asc.count(::isTurbo),
            durationTotal = durationTotal,
            avgDuration = if (games > 0) jsRound(durationTotal.toDouble() / games).toInt() else 0,
            kills = kills,
            deaths = deaths,
            assists = assists,
            kda = r2((kills + assists).toDouble() / maxOf(1, deaths)),
            bestWinStreak = st.first,
            worstLoseStreak = st.second,
            topHeroes = heroes.take(3),
            bestHero = bestHero,
            mostPlayedHero = heroes.firstOrNull(),
            rankStart = rankStart,
            rankEnd = rankEnd,
            rankDelta = if (rankStart != null && rankEnd != null) rankEnd.rankTier - rankStart.rankTier else null,
            longestGame = longestGame?.let {
                ReportLongestGame(
                    matchId = str(it["match_id"]),
                    duration = int(it["duration"]),
                    win = won(it),
                    hero = heroCard(int(it["hero_id"]))
                )
            }
        )
    }

    /**
     * 每周战报：最近 500 场按周一（北京时间）分桶，最近 [maxWeeks] 个有对局的周（新 → 旧）。
     * [matches] 是 /players/{id}/matches?limit=500（拿不到传 null），[ratings] 是 /players/{id}/ratings（拿不到按空算）。
     * [nowSec] 用来判断哪一周是"本周"（测试时固定）。
     */
    fun buildWeeklyReport(
        accountId: String,
        matches: JsonArray?,
        ratings: JsonArray?,
        nowSec: Long = System.currentTimeMillis() / 1000L,
        maxWeeks: Int = MAX_WEEKS
    ): WeeklyReport? {
        if (matches == null) return null
        val ratingList = objects(ratings)
        val buckets = LinkedHashMap<String, WeekMatches>()
        for (m in objects(matches)) {
            if (int(m["game_mode"]) in EXCLUDED_MODES) continue
            val w = weekOf(m["start_time"])
            buckets.getOrPut(w.key) { WeekMatches(w, ArrayList()) }.matches.add(m)
        }
        // sortedWith 是稳定排序：同一周（同一 start）的桶保持第一次出现的顺序
        val weeks = buckets.values
            .sortedByDescending { it.week.start }
            .take(maxWeeks)
            .map { summarizeWeek(it.week, it.matches, ratingList).copy(current = it.week.end >= nowSec) }
        val totalGames = weeks.sumOf { it.games }
        val totalWins = weeks.sumOf { it.wins }
        return WeeklyReport(
            accountId = accountId,
            weeks = weeks,
            totalGames = totalGames,
            totalWins = totalWins,
            totalWinRate = if (totalGames > 0) r1(totalWins.toDouble() / totalGames * 100.0) else 0.0
        )
    }

    /**
     * 迷乱奇境：活动模式（game_mode 19）的场次 / 通关 / 连胜 / 常用英雄 / 最近比赛。
     * [rows] 是 /players/{id}/matches?game_mode=19&limit=100&significant=0，只算活动开始之后的。
     */
    fun buildEventReport(rows: JsonArray?): EventReport? {
        if (rows == null) return null
        val matches = objects(rows).filter { floorSec(it["start_time"]) >= EVENT_START }
        val summary = summarizeWeek(WeekBucket(EVENT_NAME, 0L, 0L, "", ""), matches)
        val recent = matches
            .sortedByDescending { num(it["start_time"]) }
            .take(10)
            .map { m ->
                EventMatch(
                    matchId = str(m["match_id"]),
                    win = won(m),
                    duration = int(m["duration"]),
                    startTime = floorSec(m["start_time"]),
                    hero = heroCard(int(m["hero_id"]))
                )
            }
        return EventReport(
            name = EVENT_NAME,
            nameEn = EVENT_NAME_EN,
            since = EVENT_START,
            games = summary.games,
            wins = summary.wins,
            losses = summary.losses,
            winRate = summary.winRate,
            avgDuration = summary.avgDuration,
            durationTotal = summary.durationTotal,
            bestWinStreak = summary.bestWinStreak,
            worstLoseStreak = summary.worstLoseStreak,
            heroes = summary.topHeroes,
            recent = recent
        )
    }

    // ---------------- 界面上的写法 ----------------

    /** 秒 → "18 小时 17 分" / "42 分钟"（和 H5 的 fmtHours 一致） */
    fun fmtHours(sec: Int): String {
        val s = maxOf(0, sec)
        val h = s / 3600
        val m = (s % 3600) / 60
        return if (h > 0) "$h 小时 $m 分" else "$m 分钟"
    }

    /** 对局时间 → "12月28日"（按本机时区，和网页的 fmtDate 一致） */
    fun fmtDate(unixSec: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val d = Instant.ofEpochSecond(unixSec).atZone(zone).toLocalDate()
        return "${d.monthValue}月${d.dayOfMonth}日"
    }
}
