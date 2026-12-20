package com.d2pulse.app.domain

import com.d2pulse.app.model.RankTrend
import com.d2pulse.app.model.RankTrendPoint
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.time.Instant
import kotlin.math.roundToInt

/**
 * 段位 / 天梯分走势。OpenDota 不提供真实天梯分，只有两种来源（按可靠程度）：
 *
 * 1. `/players/{id}/ratings`：段位变化历史，只有部分玩家有；
 * 2. 天梯对局列表里的 `average_rank`（对局平均段位）。匹配按分数排队，平均段位接近玩家当时的段位；
 *    同一天的多场取平均（保留小数：一天里打了多场时，平均值能反映出在这颗星里的位置），时间记当天最早的一场。
 *
 * 注意：对局详情里玩家的 `rank_tier` 是"当前"段位而不是当时的快照，不能用来还原历史。
 */
object RankTrendBuilder {
    const val SOURCE_HISTORY = "history"
    const val SOURCE_MATCHES = "matches"
    const val SOURCE_NONE = "none"

    private const val DAY_SEC = 86_400L
    private const val MIN_POINTS = 2

    private fun JsonObject.primitive(key: String): JsonPrimitive? = (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }

    /** tierNumber 可以带小数（对局平均段位）：rankTier 取整，estimatedMmr 按小数部分在星内取位置（见 MmrEstimator.mmrOfTier） */
    private fun point(tierNumber: Double, timeSec: Long): RankTrendPoint? {
        if (tierNumber.isNaN() || tierNumber < 10.0 || tierNumber >= 100.0 || timeSec <= 0L) return null
        val rankTier = tierNumber.roundToInt()
        val rank = DotaMeta.decodeRankTier(rankTier)
        return RankTrendPoint(timeSec, rankTier, rank.rankShort, MmrEstimator.mmrOfTier(tierNumber) ?: 0)
    }

    // ratings 的 time 是 ISO-8601 字符串（2025-12-07T06:17:44.920Z）；个别情况下是秒数
    private fun parseTime(raw: String?): Long? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return null
        return try {
            Instant.parse(s).epochSecond
        } catch (_: Exception) {
            s.toLongOrNull()
        }
    }

    /** 来源 1：段位变化历史。老数据里带真实天梯分时一并保留 */
    fun fromRatings(ratings: JsonArray?): List<RankTrendPoint> {
        if (ratings == null) return emptyList()
        return ratings.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val time = parseTime(o.primitive("time")?.contentOrNull) ?: return@mapNotNull null
            val p = point((o.primitive("rank_tier")?.intOrNull ?: 0).toDouble(), time) ?: return@mapNotNull null
            val real = o.primitive("solo_competitive_rank")?.intOrNull ?: o.primitive("competitive_rank")?.intOrNull ?: 0
            if (real > 0) p.copy(mmr = real) else p
        }.sortedBy { it.time }
    }

    /** 来源 2：天梯对局的平均段位，按天归并 */
    fun fromMatches(matches: JsonArray?): List<RankTrendPoint> {
        if (matches == null) return emptyList()
        // day -> [段位之和, 场数, 当天最早的一场]
        val byDay = LinkedHashMap<Long, LongArray>()
        for (el in matches) {
            val o = el as? JsonObject ?: continue
            val tier = o.primitive("average_rank")?.intOrNull ?: 0
            val time = o.primitive("start_time")?.longOrNull ?: 0L
            if (tier < 10 || time <= 0L) continue
            val day = time / DAY_SEC
            val cur = byDay[day]
            byDay[day] = if (cur == null) longArrayOf(tier.toLong(), 1L, time)
            else longArrayOf(cur[0] + tier, cur[1] + 1L, minOf(cur[2], time))
        }
        return byDay.values.mapNotNull { agg ->
            point(agg[0].toDouble() / agg[1], agg[2])
        }.sortedBy { it.time }
    }

    /** 组合两种来源：至少 2 个点才画得出来 */
    fun build(ratings: JsonArray?, matches: JsonArray?): RankTrend {
        val fromRatings = fromRatings(ratings)
        if (fromRatings.size >= MIN_POINTS) return RankTrend(SOURCE_HISTORY, fromRatings)
        val fromMatches = fromMatches(matches)
        if (fromMatches.size >= MIN_POINTS) return RankTrend(SOURCE_MATCHES, fromMatches)
        return RankTrend(SOURCE_NONE, emptyList())
    }
}
