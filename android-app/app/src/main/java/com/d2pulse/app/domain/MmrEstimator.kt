package com.d2pulse.app.domain

import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 天梯分的自动估算（OpenDota 不再提供真实天梯分，所以也不需要手动记录）。
 *
 * 1. 以当前段位为准绳：每颗星对应 154 分，段位只能把分数限定在一颗星的范围内；
 * 2. 用最近天梯对局的"对局平均段位"（average_rank：10 名玩家段位编号的平均值）修正在这颗星里的位置。
 *    匹配按分数排队，对局平均段位比本颗星高，说明分数靠星的上沿。越近的场权重越大，段位刚变化时估算能更快跟上；
 * 3. 冠绝（Immortal）没有星的划分：有排行榜名次时按名次估算，否则沿用固定值。
 */
object MmrEstimator {
    const val SOURCE_LEADERBOARD = "leaderboard"
    const val SOURCE_MATCHES = "matches"
    const val SOURCE_RANK = "rank"
    const val SOURCE_NONE = "none"

    /** 一颗星对应的分数范围 */
    const val STAR_SPAN = 154
    /** 参考最近多少场天梯对局 */
    const val SAMPLE_SIZE = 10
    /** 越近的场权重越大：每 5 场权重减半 */
    private const val HALF_LIFE = 5.0

    /** source：leaderboard / matches / rank / none，含义见类注释 */
    data class Estimate(val mmr: Int?, val source: String, val sample: Int)

    /**
     * 一个（可以带小数的）段位编号对应的参考分：整数编号就是 [DotaMeta.decodeRankTier] 的星中点，
     * 小数部分按比例在星内移动。冠绝没有星的划分，不做小数修正。
     */
    fun mmrOfTier(tierNumber: Double): Int? {
        // 段位编号最大是 80 多（冠绝），超出这个范围的数不可能是段位
        if (tierNumber.isNaN() || tierNumber.isInfinite() || tierNumber < 10.0 || tierNumber >= 100.0) return null
        val whole = floor(tierNumber).toInt()
        val base = DotaMeta.decodeRankTier(whole).estimatedMmr ?: return null
        if (whole / 10 >= 8) return base
        return (base + (tierNumber - whole) * STAR_SPAN).roundToInt()
    }

    /**
     * [rankedAvgRanks]：最近的天梯对局（越近越靠前）的 average_rank，最多参考最近 [SAMPLE_SIZE] 场。
     * 没有可用的对局时只按段位取星的中点。
     */
    fun estimate(rankTier: Int?, leaderboardRank: Int?, rankedAvgRanks: List<Int?>): Estimate {
        val tier = (rankTier ?: 0).coerceAtLeast(0)
        val base = DotaMeta.decodeRankTier(tier, leaderboardRank).estimatedMmr
            ?: return Estimate(null, SOURCE_NONE, 0)
        if (tier / 10 == 8) {
            return Estimate(base, if (leaderboardRank != null && leaderboardRank > 0) SOURCE_LEADERBOARD else SOURCE_RANK, 0)
        }
        val samples = rankedAvgRanks.filterNotNull().filter { it >= 10 }.take(SAMPLE_SIZE)
        if (samples.isEmpty()) return Estimate(base, SOURCE_RANK, 0)
        var weightSum = 0.0
        var weighted = 0.0
        samples.forEachIndexed { k, value ->
            val w = 0.5.pow(k / HALF_LIFE)
            weightSum += w
            weighted += value * w
        }
        // 对局平均段位等于本颗星（比如 74）时取星的中点；每高出 0.1 星上移约 15 分。限制在本颗星内
        val shift = (weighted / weightSum - tier).coerceIn(-0.45, 0.5) * STAR_SPAN
        return Estimate((base + shift).roundToInt(), SOURCE_MATCHES, samples.size)
    }
}
