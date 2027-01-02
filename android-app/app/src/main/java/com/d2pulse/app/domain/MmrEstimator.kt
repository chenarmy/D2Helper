package com.d2pulse.app.domain

import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 天梯分的自动估算（OpenDota 不再提供真实天梯分，所以也不需要手动记录）。
 *
 * 1. 先按当前段位确定固定参考区间：先锋~万古 每颗星 154 分，超凡入圣 每颗星 200 分（4620~5620），冠绝 5620+；
 * 2. 每场天梯胜负按 ±25 分（指数衰减，越近权重越高）即时反映到估算分上，刚打完还没解析的对局也会立刻生效；
 * 3. 结合最近天梯对局的 average_rank 做轻量锚定，并将结果约束在当前星的区间内，既随胜负变化又不脱离段位参考；
 * 4. 冠绝有排行榜名次时按名次估算，无名次冠绝同样响应近期胜负（5620~6800）。
 */
object MmrEstimator {
    const val SOURCE_LEADERBOARD = "leaderboard"
    const val SOURCE_MATCHES = "matches"
    const val SOURCE_RANK = "rank"
    const val SOURCE_NONE = "none"

    /** 默认每颗星跨度（超凡入圣为 200，见 [DotaMeta.starSpan]） */
    const val STAR_SPAN = 154
    /** 每场天梯胜负的标准分值变动 */
    const val STEP_PER_MATCH = 25.0
    /** 胜负指数衰减系数（越近越接近 ±25，消除窗口滑出时的跳变） */
    const val OUTCOME_DECAY = 0.85
    /** 参与胜负估算的最多最近场次 */
    const val OUTCOME_WINDOW = 20
    /** 参考最近多少场天梯对局的 average_rank */
    const val SAMPLE_SIZE = 10
    /** average_rank 权重半衰期 */
    private const val HALF_LIFE = 5.0
    /** average_rank 对星内位置的轻量锚定权重 */
    private const val LOBBY_WEIGHT = 0.6
    /** 净胜负展示窗口（近 10 场 (胜 - 负) × 25） */
    const val RECENT_DELTA_WINDOW = 10

    /** 一场天梯对局的估算样本：胜负 + 可选的对局平均段位 */
    data class MatchSample(val win: Boolean?, val averageRank: Int? = null)

    /** source：leaderboard / matches / rank / none，含义见类注释 */
    data class Estimate(
        val mmr: Int?,
        val source: String,
        val sample: Int,
        val recentDelta: Int? = null,
        val refRange: String = ""
    )

    /**
     * 一个（可以带小数的）段位编号对应的参考分：整数编号就是 [DotaMeta.decodeRankTier] 的星中点，
     * 小数部分按比例在星内移动。冠绝没有星的划分，不做小数修正。
     */
    fun mmrOfTier(tierNumber: Double): Int? {
        // 段位编号最大是 80 多（冠绝），超出这个范围的数不可能是段位
        if (tierNumber.isNaN() || tierNumber.isInfinite() || tierNumber < 10.0 || tierNumber >= 100.0) return null
        val whole = floor(tierNumber).toInt()
        val base = DotaMeta.decodeRankTier(whole).estimatedMmr ?: return null
        val major = whole / 10
        if (major >= 8) return base
        val span = DotaMeta.starSpan(major)
        return (base + (tierNumber - whole) * span).roundToInt()
    }

    /**
     * [rankedMatches]：最近的天梯对局样本（越近越靠前），包含胜负和可选的 average_rank。
     */
    fun estimateFromMatches(rankTier: Int?, leaderboardRank: Int?, rankedMatches: List<MatchSample>): Estimate {
        val tier = (rankTier ?: 0).coerceAtLeast(0)
        val refRange = DotaMeta.rankRangeText(tier)
        val base = DotaMeta.decodeRankTier(tier, leaderboardRank).estimatedMmr
            ?: return Estimate(null, SOURCE_NONE, 0, null, "")

        val outcomes = rankedMatches.mapNotNull { it.win }.take(OUTCOME_WINDOW)
        val recent10 = outcomes.take(RECENT_DELTA_WINDOW)
        val recentDelta = if (recent10.isEmpty()) null else recent10.sumOf { if (it) STEP_PER_MATCH.toInt() else -STEP_PER_MATCH.toInt() }

        var winDelta = 0.0
        outcomes.forEachIndexed { k, win ->
            winDelta += (if (win) 1.0 else -1.0) * STEP_PER_MATCH * OUTCOME_DECAY.pow(k)
        }

        val major = tier / 10
        if (major == 8) {
            if (leaderboardRank != null && leaderboardRank > 0) {
                return Estimate(base, SOURCE_LEADERBOARD, 0, recentDelta, refRange)
            }
            if (outcomes.isEmpty()) {
                return Estimate(base, SOURCE_RANK, 0, null, refRange)
            }
            val est = (base + winDelta).roundToInt().coerceIn(5620, 6800)
            return Estimate(est, SOURCE_MATCHES, outcomes.size, recentDelta, refRange)
        }

        val avgSamples = rankedMatches.mapNotNull { it.averageRank }.filter { it >= 10 }.take(SAMPLE_SIZE)
        if (outcomes.isEmpty() && avgSamples.isEmpty()) {
            return Estimate(base, SOURCE_RANK, 0, null, refRange)
        }

        val span = DotaMeta.starSpan(major)
        val floorMmr = base - span / 2
        val ceilMmr = floorMmr + span

        var lobbyShift = 0.0
        if (avgSamples.isNotEmpty()) {
            var weightSum = 0.0
            var weighted = 0.0
            avgSamples.forEachIndexed { k, value ->
                val w = 0.5.pow(k / HALF_LIFE)
                weightSum += w
                weighted += value * w
            }
            lobbyShift = (weighted / weightSum - tier).coerceIn(-0.35, 0.35) * span * LOBBY_WEIGHT
        }

        val clamped = (base + lobbyShift + winDelta).roundToInt().coerceIn(floorMmr, ceilMmr - 1)
        return Estimate(
            mmr = clamped,
            source = SOURCE_MATCHES,
            sample = if (outcomes.isNotEmpty()) outcomes.size else avgSamples.size,
            recentDelta = recentDelta,
            refRange = refRange
        )
    }

    /** 兼容仅传入 average_rank 列表的旧签名 */
    fun estimate(rankTier: Int?, leaderboardRank: Int?, rankedAvgRanks: List<Int?>): Estimate =
        estimateFromMatches(rankTier, leaderboardRank, rankedAvgRanks.map { MatchSample(win = null, averageRank = it) })
}
