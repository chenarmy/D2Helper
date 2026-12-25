package com.d2pulse.app

import com.d2pulse.app.domain.DotaMeta
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 单局评分：服务端是准绳（server/src/services/analytics.js 的 ratePerformance）。
 * [RatingVectors] 是由服务端生成的对照向量，这里逐条重算，评分和档位都要完全一致。
 */
class MatchRatingTest {
    @Test
    fun ratePerformance_matchesEveryServerVector() {
        assertTrue("对照向量不应为空", RatingVectors.all.isNotEmpty())
        RatingVectors.all.forEach { c ->
            val actual = DotaMeta.ratePerformance(c.kills, c.deaths, c.assists, c.benchmarks, c.killParticipation, c.win)
            val expected = c.rating
            if (expected == null) {
                assertNull("「${c.name}」没有对局数据，应返回 null，实际是 $actual", actual)
                return@forEach
            }
            assertTrue("「${c.name}」的评分应为 $expected，实际返回 null", actual != null)
            // 两边都是保留一位小数的数，应当逐位相等，不留容差
            assertEquals("「${c.name}」的评分", expected, actual!!.rating, 0.0)
            assertEquals("「${c.name}」的档位", c.tier, actual.tier)
        }
    }

    @Test
    fun ratingTier_returnsTheFiveTiersAtTheirBoundaries() {
        // 档位按 >= 划分：边界值归到更高的那一档
        assertEquals("red", DotaMeta.ratingTier(3.9))
        assertEquals("orange", DotaMeta.ratingTier(4.0))
        assertEquals("normal", DotaMeta.ratingTier(5.5))
        assertEquals("green", DotaMeta.ratingTier(7.0))
        assertEquals("gold", DotaMeta.ratingTier(8.5))
        assertEquals("gold", DotaMeta.ratingTier(9.9))
    }

    @Test
    fun participationIsRoundedToOneDecimalLikeTheServerData() {
        // 服务端战报里的参战率已经保留一位小数（59.9），本机解析出来的还没有（例如 59.851）。
        // 参战率先同样取整再算，两端才会落在同一边：59.851 直接算是 6.1，按 59.9 算是 6.2
        assertEquals(6.2, DotaMeta.ratePerformance(5, 5, 10, emptyMap(), 59.9, true)!!.rating, 0.0)
        assertEquals(6.2, DotaMeta.ratePerformance(5, 5, 10, emptyMap(), 59.851, true)!!.rating, 0.0)
    }
}
