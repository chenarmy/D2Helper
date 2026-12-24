package com.d2pulse.app

import com.d2pulse.app.domain.DotaMeta
import com.d2pulse.app.domain.MmrEstimator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 天梯分的自动估算：以段位为准绳，用最近天梯对局的平均段位修正在这颗星里的位置 */
class MmrEstimatorTest {
    private fun mmr(rankTier: Int?, vararg avgRanks: Int?, leaderboard: Int? = null) =
        MmrEstimator.estimate(rankTier, leaderboard, avgRanks.toList())

    @Test
    fun unrankedHasNoEstimate() {
        assertEquals(MmrEstimator.Estimate(null, MmrEstimator.SOURCE_NONE, 0), mmr(null, 74, 74))
        assertEquals(MmrEstimator.SOURCE_NONE, mmr(0).source)
        assertEquals(MmrEstimator.SOURCE_NONE, mmr(7, 74).source)
    }

    @Test
    fun rankOnlyIsTheStarMidpoint() {
        // 超凡IV：4620 + 3 * 154 + 75
        assertEquals(MmrEstimator.Estimate(5157, MmrEstimator.SOURCE_RANK, 0), mmr(74))
        assertEquals(MmrEstimator.Estimate(5157, MmrEstimator.SOURCE_RANK, 0), mmr(74, null, 0, 9))
    }

    @Test
    fun lobbyAverageEqualToTheOwnStarKeepsTheMidpoint() {
        assertEquals(MmrEstimator.Estimate(5157, MmrEstimator.SOURCE_MATCHES, 5), mmr(74, 74, 74, 74, 74, 74))
    }

    @Test
    fun higherAndLowerLobbyAveragesMoveInsideTheCurrentStar() {
        // 超凡IV = 5082 ~ 5236
        val hi = mmr(74, 75, 75, 75, 75, 75, 75, 75, 75, 75, 75)
        val lo = mmr(74, 73, 73, 73, 73, 73, 73, 73, 73, 73, 73)
        assertEquals(5234, hi.mmr)
        assertEquals(5088, lo.mmr)
        assertTrue("估算不能跑出当前这颗星: $hi / $lo", hi.mmr!! < 5236 && lo.mmr!! >= 5082)
        assertEquals(MmrEstimator.SOURCE_MATCHES, hi.source)
    }

    @Test
    fun moreRecentMatchesWeighMore() {
        val recentHigh = mmr(74, 75, 75, 74, 74, 74, 74, 74, 74, 74, 74).mmr!!
        val recentLow = mmr(74, 74, 74, 74, 74, 74, 74, 74, 75, 75).mmr!!
        assertTrue("recentHigh=$recentHigh recentLow=$recentLow", recentHigh > recentLow && recentLow > 5157)
        // 近处的场全是个位数时，估算略低于中点（这个账号的真实数据形态）
        val real = mmr(74, 74, 74, 74, 73, 74, 74, 74, 74, 74, 74).mmr!!
        assertTrue("$real", real < 5157 && real > 5088)
    }

    @Test
    fun onlyTheTenMostRecentMatchesAreUsed() {
        // 15 场：最近 10 场都是 74，更早的 5 场是 75（不应该参与）
        val e = mmr(74, 74, 74, 74, 74, 74, 74, 74, 74, 74, 74, 75, 75, 75, 75, 75)
        assertEquals(10, e.sample)
        assertEquals(5157, e.mmr)
    }

    @Test
    fun theAuditedAccountsTenMatchesGiveTheServerNumber() {
        // 账号 200136356：超凡IV，最近 10 场天梯对局的平均段位（越近越靠前）。服务端按同样的 10 场估算是 5185
        val ten = mmr(74, 74, 74, 74, 75, 74, 74, 74, 75, 74, 74)
        assertEquals(MmrEstimator.Estimate(5185, MmrEstimator.SOURCE_MATCHES, 10), ten)
        // 只参考前 8 场会多 3 分（首页卡片原来就是这么估的）：首页和玩家页必须用同样的样本
        val eight = MmrEstimator.estimate(74, null, listOf(74, 74, 74, 75, 74, 74, 74, 75))
        assertEquals(5188, eight.mmr)
    }

    @Test
    fun immortalUsesTheLeaderboardRankOrAFixedValue() {
        assertEquals(MmrEstimator.Estimate(8000, MmrEstimator.SOURCE_LEADERBOARD, 0), mmr(80, leaderboard = 1000))
        val fixed = mmr(80, 85, 85)
        assertEquals(MmrEstimator.SOURCE_RANK, fixed.source)
        assertEquals(DotaMeta.decodeRankTier(80).estimatedMmr, fixed.mmr)
    }

    @Test
    fun lowerMedalsCalibrateTheSameWay() {
        // 中军II = 1540 + 154 ~ 1848
        assertEquals(1846, mmr(32, 33, 33, 33).mmr)
        assertEquals(1700, mmr(32, 31, 31, 31).mmr)
    }

    @Test
    fun mmrOfTierKeepsIntegersAndInterpolatesFractions() {
        assertEquals(5157, MmrEstimator.mmrOfTier(74.0))
        assertEquals(5157 + 77, MmrEstimator.mmrOfTier(74.5))
        assertEquals(DotaMeta.decodeRankTier(73).estimatedMmr!! + 77, MmrEstimator.mmrOfTier(73.5))
        assertNull(MmrEstimator.mmrOfTier(9.0))
        assertNull(MmrEstimator.mmrOfTier(Double.NaN))
        // 冠绝没有星的划分
        assertEquals(DotaMeta.decodeRankTier(84).estimatedMmr, MmrEstimator.mmrOfTier(84.5))
    }
}
