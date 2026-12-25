package com.d2pulse.app

/**
 * 单局评分的对照向量：由服务端实现（server/src/services/analytics.js 的 ratePerformance）生成，
 * Android 的 DotaMeta.ratePerformance 必须逐条算出完全相同的结果（保留一位小数）。
 * 重新生成：d2h-work/gen-rating-vectors.mjs + rating-vectors-kt.cjs
 */
object RatingVectors {
    data class Case(
        val name: String,
        val win: Boolean,
        val kills: Int,
        val deaths: Int,
        val assists: Int,
        val killParticipation: Double,
        val benchmarks: Map<String, Int>,
        val rating: Double?,
        val tier: String?
    )

    val all: List<Case> = listOf(
        Case("real 1 pudge 5/12/15 win", true, 5, 12, 15, 33.3, mapOf("gold_per_min" to 50, "xp_per_min" to 66, "kills_per_min" to 29, "assists_per_min" to 40, "last_hits_per_min" to 25, "hero_damage_per_min" to 8), 5.3, "orange"),
        Case("real 2 slark 11/7/16 win", true, 11, 7, 16, 45.0, mapOf("gold_per_min" to 72, "xp_per_min" to 58, "kills_per_min" to 60, "assists_per_min" to 78, "last_hits_per_min" to 71, "hero_damage_per_min" to 78), 7.5, "green"),
        Case("real 3 kay 32/8/11 win", true, 32, 8, 11, 71.7, mapOf("gold_per_min" to 100, "xp_per_min" to 100, "kills_per_min" to 99, "assists_per_min" to 55, "last_hits_per_min" to 77, "hero_damage_per_min" to 98), 8.9, "gold"),
        Case("real 4 magnus 8/6/29 win", true, 8, 6, 29, 61.7, mapOf("gold_per_min" to 65, "xp_per_min" to 92, "kills_per_min" to 65, "assists_per_min" to 91, "last_hits_per_min" to 48, "hero_damage_per_min" to 54), 7.9, "green"),
        Case("real 5 lion 4/11/25 win", true, 4, 11, 25, 48.3, mapOf("gold_per_min" to 36, "xp_per_min" to 31, "kills_per_min" to 28, "assists_per_min" to 90, "last_hits_per_min" to 9, "hero_damage_per_min" to 40), 5.6, "normal"),
        Case("real 6 witch doctor 12/17/15 loss", false, 12, 17, 15, 61.4, mapOf("gold_per_min" to 54, "xp_per_min" to 16, "kills_per_min" to 86, "assists_per_min" to 40, "last_hits_per_min" to 27, "hero_damage_per_min" to 55), 4.9, "orange"),
        Case("real 7 mars 8/8/20 loss", false, 8, 8, 20, 63.6, mapOf("gold_per_min" to 59, "xp_per_min" to 88, "kills_per_min" to 69, "assists_per_min" to 62, "last_hits_per_min" to 51, "hero_damage_per_min" to 78), 6.4, "normal"),
        Case("real 8 invoker 5/15/14 loss", false, 5, 15, 14, 43.2, mapOf("gold_per_min" to 65, "xp_per_min" to 47, "kills_per_min" to 25, "assists_per_min" to 44, "last_hits_per_min" to 83, "hero_damage_per_min" to 36), 4.8, "orange"),
        Case("real 9 windranger 8/9/20 loss", false, 8, 9, 20, 63.6, mapOf("gold_per_min" to 25, "xp_per_min" to 78, "kills_per_min" to 44, "assists_per_min" to 82, "last_hits_per_min" to 8, "hero_damage_per_min" to 47), 5.1, "orange"),
        Case("real 10 void spirit 11/11/14 loss", false, 11, 11, 14, 56.8, mapOf("gold_per_min" to 43, "xp_per_min" to 27, "kills_per_min" to 51, "assists_per_min" to 59, "last_hits_per_min" to 82, "hero_damage_per_min" to 56), 5.1, "orange"),
        Case("perfect, win -> capped at 9.9", true, 20, 0, 20, 100.0, mapOf("gold_per_min" to 100, "xp_per_min" to 100, "kills_per_min" to 100, "assists_per_min" to 100, "last_hits_per_min" to 100, "hero_damage_per_min" to 100, "tower_damage" to 100), 9.9, "gold"),
        Case("perfect, loss", false, 20, 0, 20, 100.0, mapOf("gold_per_min" to 100, "xp_per_min" to 100, "kills_per_min" to 100, "assists_per_min" to 100, "last_hits_per_min" to 100, "hero_damage_per_min" to 100, "tower_damage" to 100), 8.9, "gold"),
        Case("worst, loss", false, 0, 12, 2, 4.0, mapOf("gold_per_min" to 0, "xp_per_min" to 0, "kills_per_min" to 0, "assists_per_min" to 0, "last_hits_per_min" to 0, "hero_damage_per_min" to 0, "tower_damage" to 0), 2.6, "red"),
        Case("worst, win", true, 0, 12, 2, 4.0, mapOf("gold_per_min" to 0, "xp_per_min" to 0, "kills_per_min" to 0, "assists_per_min" to 0, "last_hits_per_min" to 0, "hero_damage_per_min" to 0, "tower_damage" to 0), 3.2, "red"),
        Case("all 50, 5/5/10, win", true, 5, 5, 10, 60.0, mapOf("gold_per_min" to 50, "xp_per_min" to 50, "kills_per_min" to 50, "assists_per_min" to 50, "last_hits_per_min" to 50, "hero_damage_per_min" to 50, "tower_damage" to 50), 6.3, "normal"),
        Case("all 50, 5/5/10, loss", false, 5, 5, 10, 60.0, mapOf("gold_per_min" to 50, "xp_per_min" to 50, "kills_per_min" to 50, "assists_per_min" to 50, "last_hits_per_min" to 50, "hero_damage_per_min" to 50, "tower_damage" to 50), 5.2, "orange"),
        Case("no benchmarks: 5/5/10 kp 60, win (fallback)", true, 5, 5, 10, 60.0, emptyMap(), 6.2, "normal"),
        Case("no benchmarks: 5/5/10 kp 60, loss (fallback)", false, 5, 5, 10, 60.0, emptyMap(), 5.1, "orange"),
        Case("only two stats (weight 30 < 40): fallback", false, 5, 5, 10, 60.0, mapOf("gold_per_min" to 80, "xp_per_min" to 80), 5.1, "orange"),
        Case("three stats (weight 45 >= 40): benchmarks", false, 5, 5, 10, 60.0, mapOf("gold_per_min" to 80, "xp_per_min" to 80, "tower_damage" to 20), 5.8, "normal"),
        Case("no data at all -> null", true, 0, 0, 0, 0.0, emptyMap(), null, null),
        Case("zero deaths counts as one", true, 10, 0, 10, 80.0, mapOf("gold_per_min" to 70, "xp_per_min" to 70, "kills_per_min" to 70, "assists_per_min" to 70, "last_hits_per_min" to 70, "hero_damage_per_min" to 70, "tower_damage" to 70), 8.4, "green"),
        Case("random 1", false, 13, 9, 13, 3.6, mapOf("gold_per_min" to 80, "xp_per_min" to 12, "kills_per_min" to 48, "assists_per_min" to 12, "last_hits_per_min" to 50, "hero_damage_per_min" to 63, "tower_damage" to 82), 5.3, "orange"),
        Case("random 2", true, 20, 12, 0, 19.8, mapOf("gold_per_min" to 80, "xp_per_min" to 89, "kills_per_min" to 13, "assists_per_min" to 39, "last_hits_per_min" to 43, "hero_damage_per_min" to 48, "tower_damage" to 71), 6.3, "normal"),
        Case("random 3", false, 21, 13, 29, 47.0, mapOf("gold_per_min" to 42, "xp_per_min" to 78, "kills_per_min" to 82, "assists_per_min" to 0, "last_hits_per_min" to 37, "hero_damage_per_min" to 95, "tower_damage" to 86), 6.2, "normal"),
        Case("random 4", false, 0, 2, 15, 4.4, mapOf("gold_per_min" to 46, "xp_per_min" to 94, "kills_per_min" to 46, "assists_per_min" to 99, "last_hits_per_min" to 9, "hero_damage_per_min" to 13, "tower_damage" to 83), 6.4, "normal"),
        Case("random 5", true, 16, 11, 15, 12.7, mapOf("gold_per_min" to 25, "xp_per_min" to 31, "kills_per_min" to 74, "assists_per_min" to 85, "last_hits_per_min" to 73, "hero_damage_per_min" to 52, "tower_damage" to 57), 6.5, "normal"),
        Case("random 6", false, 28, 2, 14, 61.9, mapOf("gold_per_min" to 57, "xp_per_min" to 35, "kills_per_min" to 54, "assists_per_min" to 41, "last_hits_per_min" to 24, "hero_damage_per_min" to 7, "tower_damage" to 11), 5.4, "orange"),
        Case("random 7", false, 18, 2, 28, 48.7, mapOf("gold_per_min" to 50, "xp_per_min" to 70, "kills_per_min" to 100, "assists_per_min" to 70, "last_hits_per_min" to 32, "hero_damage_per_min" to 45, "tower_damage" to 100), 7.2, "green"),
        Case("random 8", false, 25, 7, 28, 15.9, mapOf("gold_per_min" to 78, "xp_per_min" to 27, "kills_per_min" to 93, "assists_per_min" to 93, "last_hits_per_min" to 2, "hero_damage_per_min" to 94, "tower_damage" to 74), 7.2, "green"),
        Case("random 9", false, 26, 2, 10, 53.0, mapOf("gold_per_min" to 33, "xp_per_min" to 28, "kills_per_min" to 32, "assists_per_min" to 63, "last_hits_per_min" to 39, "hero_damage_per_min" to 26, "tower_damage" to 4), 5.3, "orange"),
        Case("random 10", true, 11, 2, 24, 21.5, mapOf("gold_per_min" to 15, "xp_per_min" to 17, "kills_per_min" to 15, "assists_per_min" to 43, "last_hits_per_min" to 34, "hero_damage_per_min" to 42, "tower_damage" to 74), 6.6, "normal"),
        Case("random 11", true, 22, 13, 20, 82.9, mapOf("gold_per_min" to 87, "xp_per_min" to 1, "kills_per_min" to 49, "assists_per_min" to 74, "last_hits_per_min" to 52, "hero_damage_per_min" to 9, "tower_damage" to 99), 6.4, "normal"),
        Case("random 12", true, 21, 11, 31, 43.4, mapOf("gold_per_min" to 57, "xp_per_min" to 40, "kills_per_min" to 54, "assists_per_min" to 68, "last_hits_per_min" to 7, "hero_damage_per_min" to 21, "tower_damage" to 11), 6.0, "normal"),
        Case("random 13", false, 15, 4, 19, 48.0, mapOf("gold_per_min" to 94, "xp_per_min" to 52, "kills_per_min" to 40, "assists_per_min" to 44, "last_hits_per_min" to 53, "hero_damage_per_min" to 9, "tower_damage" to 65), 6.3, "normal"),
        Case("random 14", true, 26, 1, 12, 44.5, mapOf("gold_per_min" to 52, "xp_per_min" to 76, "kills_per_min" to 41, "assists_per_min" to 7, "last_hits_per_min" to 13, "hero_damage_per_min" to 19, "tower_damage" to 61), 6.9, "normal"),
        Case("random 15", false, 0, 0, 25, 86.5, mapOf("gold_per_min" to 95, "xp_per_min" to 69, "kills_per_min" to 42, "assists_per_min" to 39, "last_hits_per_min" to 32, "hero_damage_per_min" to 54, "tower_damage" to 70), 6.8, "normal"),
        Case("random 16", false, 3, 3, 31, 30.6, mapOf("gold_per_min" to 38, "xp_per_min" to 77, "kills_per_min" to 79, "assists_per_min" to 6, "last_hits_per_min" to 97, "hero_damage_per_min" to 76, "tower_damage" to 35), 6.8, "normal"),
        Case("random 17", true, 10, 9, 14, 4.7, mapOf("gold_per_min" to 26, "xp_per_min" to 19, "kills_per_min" to 98, "assists_per_min" to 22, "last_hits_per_min" to 78, "hero_damage_per_min" to 89, "tower_damage" to 28), 6.4, "normal"),
        Case("random 18", true, 2, 10, 3, 57.0, mapOf("gold_per_min" to 57, "xp_per_min" to 19, "kills_per_min" to 45, "assists_per_min" to 86, "last_hits_per_min" to 4, "hero_damage_per_min" to 26, "tower_damage" to 68), 5.4, "orange"),
        Case("random 19", true, 13, 2, 22, 71.3, mapOf("gold_per_min" to 36, "xp_per_min" to 88, "kills_per_min" to 71, "assists_per_min" to 46, "last_hits_per_min" to 12, "hero_damage_per_min" to 15, "tower_damage" to 69), 7.3, "green"),
        Case("random 20", false, 23, 9, 9, 21.4, mapOf("gold_per_min" to 70, "xp_per_min" to 5, "kills_per_min" to 2, "assists_per_min" to 10, "last_hits_per_min" to 66, "hero_damage_per_min" to 34, "tower_damage" to 60), 4.6, "orange"),
        Case("random 21", true, 19, 4, 11, 21.9, mapOf("gold_per_min" to 81, "xp_per_min" to 90, "kills_per_min" to 81, "assists_per_min" to 55, "last_hits_per_min" to 81, "hero_damage_per_min" to 27, "tower_damage" to 44), 8.0, "green"),
        Case("random 22", false, 29, 12, 12, 74.8, mapOf("gold_per_min" to 74, "xp_per_min" to 22, "kills_per_min" to 62, "assists_per_min" to 94, "last_hits_per_min" to 67, "hero_damage_per_min" to 66, "tower_damage" to 88), 6.2, "normal"),
        Case("random 23", true, 9, 0, 1, 55.7, mapOf("gold_per_min" to 52, "xp_per_min" to 36, "kills_per_min" to 93, "assists_per_min" to 34, "last_hits_per_min" to 100, "hero_damage_per_min" to 70, "tower_damage" to 49), 8.0, "green"),
        Case("random 24", true, 24, 0, 18, 54.5, mapOf("gold_per_min" to 6, "xp_per_min" to 97, "kills_per_min" to 28, "assists_per_min" to 20, "last_hits_per_min" to 45, "hero_damage_per_min" to 26, "tower_damage" to 49), 6.8, "normal"),
    )
}
