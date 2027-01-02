package com.d2pulse.app

import com.d2pulse.app.domain.DotaMeta
import com.d2pulse.app.domain.MmrEstimator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 天梯分的自动估算：以段位参考区间为准绳，结合近期天梯胜负（±25/场）与对局平均段位估算 */
class MmrEstimatorTest {
    private fun mmr(rankTier: Int?, vararg avgRanks: Int?, leaderboard: Int? = null) =
        MmrEstimator.estimate(rankTier, leaderboard, avgRanks.toList())

    private fun mmrMatches(rankTier: Int?, samples: List<MmrEstimator.MatchSample>, leaderboard: Int? = null) =
        MmrEstimator.estimateFromMatches(rankTier, leaderboard, samples)

    @Test
    fun unrankedHasNoEstimate() {
        assertEquals(MmrEstimator.Estimate(null, MmrEstimator.SOURCE_NONE, 0, null, ""), mmr(null, 74, 74))
        assertEquals(MmrEstimator.SOURCE_NONE, mmr(0).source)
        assertEquals(MmrEstimator.SOURCE_NONE, mmr(7, 74).source)
    }

    @Test
    fun rankOnlyIsTheStarMidpoint_andDivineUses200PerStar() {
        // 超凡IV：4620 + 3 * 200 + 100 = 5320（区间 5220~5420）
        assertEquals(MmrEstimator.Estimate(5320, MmrEstimator.SOURCE_RANK, 0, null, "5220~5420"), mmr(74))
        assertEquals(MmrEstimator.Estimate(5320, MmrEstimator.SOURCE_RANK, 0, null, "5220~5420"), mmr(74, null, 0, 9))
        // 超凡V：4620 + 4 * 200 + 100 = 5520（区间 5420~5620）
        assertEquals(MmrEstimator.Estimate(5520, MmrEstimator.SOURCE_RANK, 0, null, "5420~5620"), mmr(75))
    }

    @Test
    fun lobbyAverageEqualToTheOwnStarKeepsTheMidpoint() {
        assertEquals(MmrEstimator.Estimate(5320, MmrEstimator.SOURCE_MATCHES, 5, null, "5220~5420"), mmr(74, 74, 74, 74, 74, 74))
    }

    @Test
    fun higherAndLowerLobbyAveragesMoveInsideTheCurrentStar() {
        // 超凡IV = 5220 ~ 5420
        val hi = mmr(74, 75, 75, 75, 75, 75, 75, 75, 75, 75, 75)
        val lo = mmr(74, 73, 73, 73, 73, 73, 73, 73, 73, 73, 73)
        assertEquals(5362, hi.mmr)
        assertEquals(5278, lo.mmr)
        assertTrue("估算不能跑出当前这颗星: $hi / $lo", hi.mmr!! < 5420 && lo.mmr!! >= 5220)
        assertEquals(MmrEstimator.SOURCE_MATCHES, hi.source)
    }

    @Test
    fun everyWinAndLossMovesScoreByRoughly25_evenBeforeAverageRankIsParsed() {
        val balanced = List(10) { i -> MmrEstimator.MatchSample(win = i % 2 == 0, averageRank = 75) }
        val base = mmrMatches(75, balanced)
        val afterWin = mmrMatches(75, listOf(MmrEstimator.MatchSample(win = true, averageRank = null)) + balanced)
        val afterLoss = mmrMatches(75, listOf(MmrEstimator.MatchSample(win = false, averageRank = null)) + balanced)

        val winDiff = afterWin.mmr!! - base.mmr!!
        val lossDiff = afterLoss.mmr!! - base.mmr!!
        assertTrue("赢一局应明显涨分 (~+25): winDiff=$winDiff", winDiff in 15..30)
        assertTrue("输一局应明显掉分 (~-25): lossDiff=$lossDiff", lossDiff in -30..-15)
        assertEquals(0, base.recentDelta)
        assertEquals(50, afterWin.recentDelta)
        assertEquals("5420~5620", base.refRange)
        // 即使连胜/连败，估算分仍约束在超凡V区间 5420~5619 内
        val allWins = mmrMatches(75, List(15) { MmrEstimator.MatchSample(win = true, averageRank = 75) })
        val allLosses = mmrMatches(75, List(15) { MmrEstimator.MatchSample(win = false, averageRank = 75) })
        assertEquals(5619, allWins.mmr)
        assertEquals(5420, allLosses.mmr)
        assertEquals(250, allWins.recentDelta)
        assertEquals(-250, allLosses.recentDelta)
    }

    @Test
    fun moreRecentMatchesWeighMore() {
        val recentHigh = mmr(74, 75, 75, 74, 74, 74, 74, 74, 74, 74, 74).mmr!!
        val recentLow = mmr(74, 74, 74, 74, 74, 74, 74, 74, 75, 75).mmr!!
        assertTrue("recentHigh=$recentHigh recentLow=$recentLow", recentHigh > recentLow && recentLow > 5320)
        val real = mmr(74, 74, 74, 74, 73, 74, 74, 74, 74, 74, 74).mmr!!
        assertTrue("$real", real < 5320 && real > 5220)
    }

    @Test
    fun onlyTheTenMostRecentAvgRanksAreUsedWhenWinIsAbsent() {
        // 15 场无胜负信息：最近 10 场都是 74，更早的 5 场是 75（不应该参与）
        val e = mmr(74, 74, 74, 74, 74, 74, 74, 74, 74, 74, 74, 75, 75, 75, 75, 75)
        assertEquals(10, e.sample)
        assertEquals(5320, e.mmr)
    }

    @Test
    fun immortalLeaderboardStaysFixed_whileUnrankedImmortalRespondsToWinsAndLosses() {
        val lb = mmrMatches(80, listOf(MmrEstimator.MatchSample(win = true)), leaderboard = 1000)
        assertEquals(MmrEstimator.Estimate(8000, MmrEstimator.SOURCE_LEADERBOARD, 0, 25, "5620+"), lb)
        val noMatches = mmr(80, 85, 85)
        assertEquals(MmrEstimator.SOURCE_RANK, noMatches.source)
        assertEquals(DotaMeta.decodeRankTier(80).estimatedMmr, noMatches.mmr)
        val threeWins = mmrMatches(80, List(3) { MmrEstimator.MatchSample(win = true) })
        val threeLosses = mmrMatches(80, List(3) { MmrEstimator.MatchSample(win = false) })
        assertEquals(MmrEstimator.SOURCE_MATCHES, threeWins.source)
        assertTrue("无名次冠绝连胜应高于 5800: $threeWins", threeWins.mmr!! > 5800)
        assertTrue("无名次冠绝连败应低于 5800 且不低于 5620: $threeLosses", threeLosses.mmr!! in 5620..5799)
    }

    @Test
    fun lowerMedalsCalibrateTheSameWay() {
        // 中军II = 1540 + 154 = 1694 ~ 1848（中点 1771）
        assertEquals(1803, mmr(32, 33, 33, 33).mmr)
        assertEquals(1739, mmr(32, 31, 31, 31).mmr)
        assertEquals("1694~1848", DotaMeta.rankRangeText(32))
    }

    @Test
    fun mmrOfTierKeepsIntegersAndInterpolatesFractions() {
        assertEquals(5320, MmrEstimator.mmrOfTier(74.0))
        assertEquals(5420, MmrEstimator.mmrOfTier(74.5))
        assertEquals(DotaMeta.decodeRankTier(73).estimatedMmr!! + 100, MmrEstimator.mmrOfTier(73.5))
        assertNull(MmrEstimator.mmrOfTier(9.0))
        assertNull(MmrEstimator.mmrOfTier(Double.NaN))
        // 冠绝没有星的划分
        assertEquals(DotaMeta.decodeRankTier(84).estimatedMmr, MmrEstimator.mmrOfTier(84.5))
    }
}
