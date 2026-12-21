package com.d2pulse.app.domain

import com.d2pulse.app.model.ProPlayer
import com.d2pulse.app.model.ProScene
import com.d2pulse.app.model.ProTeam
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.math.roundToInt

/**
 * 职业选手榜的计算（纯函数，不碰网络和缓存）：哪些队伍和选手"现在"还在打职业。
 *
 * OpenDota 的队伍评分不会随退役衰减（十年前的强队至今还排在前面），所以不能直接取评分榜：
 * 先按"最近 [ACTIVE_DAYS] 天内打过职业比赛"过滤，再按评分从高到低取队伍，直到凑够 [TARGET_PLAYERS] 名现役选手。
 * 阵容来自 /teams/{id}/players 的现役成员标记，换人后会跟着变。网页端和小程序用的是服务端同一套逻辑
 * （server/src/services/proSceneCore.js），三处的规则保持一致。
 */
object ProSceneBuilder {
    const val ACTIVE_DAYS = 120L
    const val TARGET_PLAYERS = 100
    const val MAX_TEAMS = 45
    /** /teams 每页 1000 支、按评分从高到低。平时第一页就够；休赛期阵容完整的活跃队少，凑不够人时再翻一页 */
    const val MAX_PAGES = 2
    private const val DAY = 86400L

    /** /teams 里的一支队伍 */
    data class TeamRow(
        val teamId: Long,
        val name: String,
        val tag: String,
        val logoUrl: String,
        val rating: Int,
        val wins: Int,
        val losses: Int,
        val lastMatchTime: Long
    )

    /** /teams/{id}/players 里的一名现役成员 */
    data class Member(val accountId: String, val name: String, val games: Int, val wins: Int)

    /** 队伍榜的一页里"最近还在打比赛"的队伍，按评分从高到低 */
    fun parseTeamsPage(page: JsonElement, nowSec: Long): List<TeamRow> {
        val arr = page as? JsonArray ?: return emptyList()
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val id = o.longOrNull("team_id") ?: return@mapNotNull null
            val name = o.str("name")
            val last = o.longOrNull("last_match_time") ?: 0L
            if (name.isBlank() || nowSec - last > ACTIVE_DAYS * DAY) return@mapNotNull null
            TeamRow(
                teamId = id,
                name = name,
                tag = o.str("tag"),
                logoUrl = o.str("logo_url"),
                rating = o.double("rating").roundToInt(),
                wins = o.intOrNull("wins") ?: 0,
                losses = o.intOrNull("losses") ?: 0,
                lastMatchTime = last
            )
        }.sortedByDescending { it.rating }
    }

    /** 一支队的现役阵容（出场数多的在前）。不是数组时返回 null（接口没取到） */
    fun parseRoster(roster: JsonElement): List<Member>? {
        val arr = roster as? JsonArray ?: return null
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            if (o["is_current_team_member"]?.jsonPrimitive?.booleanOrNull != true) return@mapNotNull null
            val id = o.longOrNull("account_id") ?: return@mapNotNull null
            Member(id.toString(), o.str("name"), o.intOrNull("games_played") ?: 0, o.intOrNull("wins") ?: 0)
        }.sortedByDescending { it.games }
    }

    /**
     * 从队伍榜（已按页排好）里挑出阵容完整的现役强队，直到凑够 [TARGET_PLAYERS] 人。
     * [rosterOf] 取一支队的阵容，返回 null 表示取不到。
     * 现役阵容一般是 5 人；不到 4 人的多半是阵容已经散了。每一页先只要 4 人以上的，凑不够再放宽到 3 人。
     */
    suspend fun select(
        pages: List<List<TeamRow>>,
        rosterOf: suspend (Long) -> List<Member>?
    ): List<Pair<TeamRow, List<Member>>> {
        val picked = ArrayList<Pair<TeamRow, List<Member>>>()
        val chosen = HashSet<Long>()
        var total = 0
        for (rows in pages) {
            if (total >= TARGET_PLAYERS) break
            for (minMembers in listOf(4, 3)) {
                for (team in rows) {
                    if (picked.size >= MAX_TEAMS || total >= TARGET_PLAYERS) break
                    if (team.teamId in chosen) continue
                    val members = rosterOf(team.teamId) ?: continue
                    if (members.size < minMembers) continue
                    chosen.add(team.teamId)
                    picked.add(team to members)
                    total += members.size
                }
                if (total >= TARGET_PLAYERS) break
            }
        }
        return picked
    }

    /** 拼成榜单：每个选手只算一次，归到评分更高的那支队伍；队伍按评分从高到低并编上名次 */
    fun compose(
        picked: List<Pair<TeamRow, List<Member>>>,
        avatars: Map<String, String>,
        nowSec: Long
    ): ProScene {
        val seen = HashSet<String>()
        val teams = picked
            .sortedByDescending { it.first.rating }
            .mapNotNull { (team, members) ->
                val players = members
                    .filter { seen.add(it.accountId) }
                    .map { m ->
                        val games = m.games
                        ProPlayer(
                            accountId = m.accountId,
                            name = m.name.ifBlank { "玩家 ${m.accountId}" },
                            avatarUrl = avatars[m.accountId].orEmpty(),
                            games = games,
                            wins = m.wins,
                            winRate = if (games > 0) Math.round(m.wins * 1000.0 / games) / 10.0 else 0.0
                        )
                    }
                if (players.isEmpty()) return@mapNotNull null
                ProTeam(
                    rank = 0,
                    teamId = team.teamId.toString(),
                    name = team.name,
                    tag = team.tag,
                    logoUrl = team.logoUrl,
                    rating = team.rating,
                    wins = team.wins,
                    losses = team.losses,
                    lastMatchTime = team.lastMatchTime,
                    players = players
                )
            }
            .mapIndexed { i, t -> t.copy(rank = i + 1) }
        return ProScene(generatedAt = nowSec, activeDays = ACTIVE_DAYS.toInt(), teams = teams, fromSnapshot = false)
    }

    /** /proPlayers 只用来补头像（它的分队和位置字段 OpenDota 已不再维护，不能当名单来源）：账号 → 头像地址 */
    fun parseAvatars(pros: JsonElement): Map<String, String> {
        val arr = pros as? JsonArray ?: return emptyMap()
        val map = HashMap<String, String>()
        for (el in arr) {
            val o = el as? JsonObject ?: continue
            val id = o.longOrNull("account_id") ?: continue
            val avatar = o.str("avatarmedium").ifBlank { o.str("avatar") }
            if (avatar.isNotBlank()) map[id.toString()] = avatar
        }
        return map
    }

    /** 头像表存成 JSON，下次不用再拉 5 MB 的 /proPlayers */
    fun avatarsToJson(avatars: Map<String, String>): JsonElement = buildJsonObject {
        avatars.forEach { (id, url) -> put(id, url) }
    }

    fun avatarsFromJson(el: JsonElement?): Map<String, String> {
        val o = el as? JsonObject ?: return emptyMap()
        return o.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }?.let { k to it } }.toMap()
    }

    /** 内置快照 / 服务端格式的榜单（{ generatedAt, activeDays, teams: [...] }）；结构不对时返回 null */
    fun parseScene(scene: JsonElement, fromSnapshot: Boolean): ProScene? {
        val o = scene as? JsonObject ?: return null
        val teams = (o["teams"] as? JsonArray)?.mapNotNull { el ->
            val t = el as? JsonObject ?: return@mapNotNull null
            val players = (t["players"] as? JsonArray)?.mapNotNull { p ->
                val po = p as? JsonObject ?: return@mapNotNull null
                val id = po.str("accountId").ifBlank { po.longOrNull("accountId")?.toString().orEmpty() }
                if (id.isBlank()) return@mapNotNull null
                ProPlayer(
                    accountId = id,
                    name = po.str("name").ifBlank { "玩家 $id" },
                    avatarUrl = po.str("avatarUrl"),
                    games = po.intOrNull("games") ?: 0,
                    wins = po.intOrNull("wins") ?: 0,
                    winRate = po.double("winRate")
                )
            } ?: return@mapNotNull null
            if (players.isEmpty()) return@mapNotNull null
            ProTeam(
                rank = t.intOrNull("rank") ?: 0,
                teamId = t.str("teamId").ifBlank { t.longOrNull("teamId")?.toString().orEmpty() },
                name = t.str("name"),
                tag = t.str("tag"),
                logoUrl = t.str("logoUrl"),
                rating = t.intOrNull("rating") ?: 0,
                wins = t.intOrNull("wins") ?: 0,
                losses = t.intOrNull("losses") ?: 0,
                lastMatchTime = t.longOrNull("lastMatchTime") ?: 0L,
                players = players
            )
        } ?: return null
        if (teams.isEmpty()) return null
        return ProScene(
            generatedAt = o.longOrNull("generatedAt") ?: 0L,
            activeDays = o.intOrNull("activeDays") ?: ACTIVE_DAYS.toInt(),
            teams = teams,
            fromSnapshot = fromSnapshot
        )
    }

    /** OpenDota 的百分位（超过了多少同英雄玩家）换算成"前 x%"，限定在 1~99 */
    fun topPct(percentile: Int): Int = (100 - percentile).coerceIn(1, 99)

    // ---- 小工具 ----
    private fun JsonObject.str(k: String): String = (this[k] as? JsonPrimitive)?.contentOrNull ?: ""
    private fun JsonObject.double(k: String): Double = (this[k] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull() ?: 0.0
    private fun JsonObject.intOrNull(k: String): Int? = (this[k] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
    private fun JsonObject.longOrNull(k: String): Long? = (this[k] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
}
