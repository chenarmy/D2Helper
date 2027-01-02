package com.d2pulse.app

import com.d2pulse.app.domain.RankTrendBuilder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 段位 / 天梯分走势的两种来源与优先级（样本取自 OpenDota 的真实返回结构） */
class RankTrendBuilderTest {
    private fun arr(text: String): JsonArray = Json.parseToJsonElement(text) as JsonArray

    private val day0 = 1_797_000_000L / 86_400L * 86_400L

    @Test
    fun ratingsHistory_isParsedWithIsoTimes_andKeepsRealMmrWhenPresent() {
        val ratings = arr(
            """[
            {"time":"2026-11-27T12:15:02.735Z","rank_tier":74},
            {"time":"2025-12-07T06:17:44.920Z","rank_tier":65,"solo_competitive_rank":3200},
            {"time":"2026-01-01T00:00:00Z","rank_tier":3},
            {"time":"","rank_tier":70}
        ]"""
        )
        val pts = RankTrendBuilder.fromRatings(ratings)
        // 段位低于 10（未定级）和没有时间的点被丢弃；结果按时间升序
        assertEquals(2, pts.size)
        assertEquals("万古V", pts[0].rankShort)
        assertEquals(3200, pts[0].mmr)
        assertEquals("超凡IV", pts[1].rankShort)
        assertNull(pts[1].mmr)
        assertTrue(pts[0].time < pts[1].time)
        assertTrue(pts.all { it.estimatedMmr > 0 })
    }

    @Test
    fun matchesAreAveragedPerDay_withTheEarliestMatchAsTheTime() {
        val matches = arr(
            """[
            {"match_id":1,"start_time":${day0 + 3600},"average_rank":73},
            {"match_id":2,"start_time":${day0 + 600},"average_rank":75},
            {"match_id":3,"start_time":${day0 - 86_400 + 100},"average_rank":74},
            {"match_id":4,"start_time":${day0 - 86_400 + 200},"average_rank":75},
            {"match_id":5,"start_time":${day0 - 86_400 + 300},"average_rank":74},
            {"match_id":6,"start_time":${day0 + 900},"average_rank":null},
            {"match_id":7,"start_time":${day0 + 900}}
        ]"""
        )
        val pts = RankTrendBuilder.fromMatches(matches)
        assertEquals(2, pts.size)
        // 前一天：74, 75, 74 → 平均 74.33 → 四舍五入 74；参考分按小数部分在星内取位置：5320 + 0.333 * 200
        assertEquals(day0 - 86_400 + 100, pts[0].time)
        assertEquals(74, pts[0].rankTier)
        assertEquals("超凡IV", pts[0].rankShort)
        assertEquals(5387, pts[0].estimatedMmr)
        // 当天：73, 75 → 74（没有 average_rank 的对局被忽略），正好是星的中点
        assertEquals(day0 + 600, pts[1].time)
        assertEquals(74, pts[1].rankTier)
        assertEquals(5320, pts[1].estimatedMmr)
    }

    @Test
    fun historyGetsAnUnchangedTailUpToTheLatestRankedMatch() {
        val ratings = arr(
            """[
            {"time":${day0 - 40 * 86_400},"rank_tier":72},
            {"time":${day0 - 5 * 86_400},"rank_tier":74}
        ]"""
        )
        val played = arr(
            """[
            {"start_time":${day0 + 3600},"average_rank":74},
            {"start_time":${day0 - 86_400},"average_rank":75}
        ]"""
        )
        val t = RankTrendBuilder.build(ratings, played)
        assertEquals(RankTrendBuilder.SOURCE_HISTORY, t.source)
        assertEquals(2, t.changes)
        // 段位变化历史只在升星 / 掉星时记一条：最近一次变化之后还在打天梯，补一个"段位未变"的点，时间 = 最近一场对局
        assertEquals(3, t.points.size)
        assertEquals(day0 + 3600, t.points[2].time)
        assertEquals(74, t.points[2].rankTier)
        assertEquals(5320, t.points[2].estimatedMmr)
        // 最后一次变化就在最近（最近一场对局的半小时前）：不补点；没有对局列表也不补
        val justChanged = arr(
            """[
            {"time":${day0 - 40 * 86_400},"rank_tier":72},
            {"time":${day0 + 1800},"rank_tier":74}
        ]"""
        )
        assertEquals(2, RankTrendBuilder.build(justChanged, played).points.size)
        assertEquals(2, RankTrendBuilder.build(ratings, null).points.size)
        assertEquals(2, RankTrendBuilder.build(ratings, arr("[]")).points.size)
    }

    @Test
    fun historyWinsOverMatches_andTwoPointsAreTheMinimum() {
        val one = arr("""[{"time":"2026-11-27T12:15:02Z","rank_tier":74}]""")
        val two = arr("""[{"time":"2026-11-27T12:15:02Z","rank_tier":74},{"time":"2026-10-11T00:00:00Z","rank_tier":73}]""")
        val matches = arr("""[{"start_time":${day0 + 1},"average_rank":70},{"start_time":${day0 - 86_400 + 1},"average_rank":71}]""")

        assertEquals(RankTrendBuilder.SOURCE_HISTORY, RankTrendBuilder.build(two, matches).source)
        // 只有 1 个历史点：退回对局估算
        val fallback = RankTrendBuilder.build(one, matches)
        assertEquals(RankTrendBuilder.SOURCE_MATCHES, fallback.source)
        assertEquals(2, fallback.points.size)
        // 两种来源都不够 2 个点
        val none = RankTrendBuilder.build(arr("[]"), arr("""[{"start_time":${day0},"average_rank":70}]"""))
        assertEquals(RankTrendBuilder.SOURCE_NONE, none.source)
        assertTrue(none.points.isEmpty())
        assertTrue(!none.hasData)
        // 输入缺失也不崩
        assertEquals(RankTrendBuilder.SOURCE_NONE, RankTrendBuilder.build(null, null).source)
    }
}
