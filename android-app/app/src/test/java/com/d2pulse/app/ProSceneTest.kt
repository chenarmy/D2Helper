package com.d2pulse.app

import com.d2pulse.app.domain.ProSceneBuilder
import com.d2pulse.app.domain.ProSceneSnapshot
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 职业选手榜：选队规则、快照解析、"前 x%"的换算（规则和网页端 / 小程序的服务端保持一致） */
class ProSceneTest {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Test
    fun builtInSnapshotParsesIntoACurrentProList() {
        val scene = ProSceneBuilder.parseScene(json.parseToJsonElement(ProSceneSnapshot.json), fromSnapshot = true)!!
        assertTrue("about 100 pros, got ${scene.total}", scene.total >= 50)
        assertTrue("at least 10 teams, got ${scene.teams.size}", scene.teams.size >= 10)
        assertTrue(scene.fromSnapshot)
        // sorted by rating with consecutive ranks, and every player is listed exactly once
        assertTrue(scene.teams.zipWithNext().all { (a, b) -> a.rating >= b.rating })
        assertEquals(scene.teams.indices.map { it + 1 }, scene.teams.map { it.rank })
        assertEquals(scene.total, scene.players.map { it.accountId }.toSet().size)
        assertTrue(scene.teams.all { t -> t.players.size >= 3 && t.players.all { it.accountId.isNotBlank() && it.name.isNotBlank() } })
        // every team played inside the active window
        assertTrue(scene.teams.all { it.lastMatchTime > 0 && scene.generatedAt - it.lastMatchTime <= (scene.activeDays + 1) * 86400L })
    }

    @Test
    fun badSnapshotIsRejectedInsteadOfCrashing() {
        assertNull(ProSceneBuilder.parseScene(json.parseToJsonElement("""{"teams":[]}"""), fromSnapshot = true))
        assertNull(ProSceneBuilder.parseScene(json.parseToJsonElement("""[]"""), fromSnapshot = true))
    }

    @Test
    fun teamsPageKeepsOnlyTeamsThatStillPlayAndSortsThemByRating() {
        val now = 1_800_000_000L
        fun team(id: Long, rating: Double, daysAgo: Long) =
            """{"team_id":$id,"name":"T$id","rating":$rating,"last_match_time":${now - daysAgo * 86400},"wins":10,"losses":5}"""
        val page = json.parseToJsonElement("[${team(1, 1500.0, 5)},${team(2, 1600.0, 400)},${team(3, 1400.4, 100)},${team(4, 1550.0, 1)}]")
        val rows = ProSceneBuilder.parseTeamsPage(page, now)
        assertEquals(listOf(4L, 1L, 3L), rows.map { it.teamId })
        assertEquals(1400, rows[2].rating)
    }

    @Test
    fun rosterKeepsCurrentMembersOnlyMostExperiencedFirst() {
        val roster = json.parseToJsonElement(
            """[
                {"account_id":11,"name":"a","games_played":40,"wins":20,"is_current_team_member":true},
                {"account_id":12,"name":"b","games_played":90,"wins":50,"is_current_team_member":true},
                {"account_id":13,"name":"c","games_played":900,"wins":500,"is_current_team_member":false}
            ]"""
        )
        assertEquals(listOf("12", "11"), ProSceneBuilder.parseRoster(roster)!!.map { it.accountId })
        assertNull(ProSceneBuilder.parseRoster(json.parseToJsonElement("""{"error":"x"}""")))
    }

    @Test
    fun selectionStopsAtTheTargetAndSkipsTeamsWhoseRosterIsGone() = runBlocking {
        val rows = (1..30).map { ProSceneBuilder.TeamRow(it.toLong(), "T$it", "", "", 2000 - it, 0, 0, 0) }
        val asked = mutableListOf<Long>()
        val picked = ProSceneBuilder.select(listOf(rows)) { id ->
            asked.add(id)
            // team 2 has a dead line-up, team 3 is unreachable
            when (id) {
                2L -> listOf(ProSceneBuilder.Member("200", "x", 1, 0))
                3L -> null
                else -> (1..5).map { ProSceneBuilder.Member("$id-$it", "p$it", 10 * it, it) }
            }
        }
        val total = picked.sumOf { it.second.size }
        assertTrue("reaches the target: $total", total >= ProSceneBuilder.TARGET_PLAYERS)
        assertTrue("does not fetch beyond what is needed: ${asked.size}", asked.size <= 23)
        assertEquals(listOf(1L, 4L, 5L), picked.take(3).map { it.first.teamId })

        val scene = ProSceneBuilder.compose(picked, mapOf("1-1" to "https://img/1.jpg"), 1_800_000_000L)
        assertEquals(scene.total, scene.teams.sumOf { it.players.size })
        assertEquals(1, scene.teams.first().rank)
        assertFalse(scene.fromSnapshot)
        assertEquals("https://img/1.jpg", scene.teams.first().players.first { it.accountId == "1-1" }.avatarUrl)
        assertEquals(10.0, scene.teams.first().players.first { it.accountId == "1-4" }.winRate, 0.001)
    }

    @Test
    fun aThreeManRosterIsOnlyUsedWhenTheFullOnesAreNotEnough() = runBlocking {
        val rows = listOf(
            ProSceneBuilder.TeamRow(1, "Strong", "", "", 1500, 0, 0, 0),
            ProSceneBuilder.TeamRow(2, "Three", "", "", 1400, 0, 0, 0),
            ProSceneBuilder.TeamRow(3, "Two", "", "", 1300, 0, 0, 0)
        )
        val picked = ProSceneBuilder.select(listOf(rows)) { id ->
            when (id) {
                1L -> (1..5).map { ProSceneBuilder.Member("1-$it", "p", it, 0) }
                2L -> (1..3).map { ProSceneBuilder.Member("2-$it", "p", it, 0) }
                else -> (1..2).map { ProSceneBuilder.Member("3-$it", "p", it, 0) }
            }
        }
        assertEquals(listOf(1L, 2L), picked.map { it.first.teamId })
    }

    @Test
    fun avatarsAreExtractedAndThePercentileBecomesAnHonestTopPercentage() {
        val pros = json.parseToJsonElement(
            """[{"account_id":5,"avatarmedium":"https://img/m.jpg","avatar":"https://img/s.jpg"},{"account_id":6,"avatar":"https://img/6.jpg"},{"account_id":7}]"""
        )
        val avatars = ProSceneBuilder.parseAvatars(pros)
        assertEquals(mapOf("5" to "https://img/m.jpg", "6" to "https://img/6.jpg"), avatars)
        assertEquals(avatars, ProSceneBuilder.avatarsFromJson(ProSceneBuilder.avatarsToJson(avatars)))
        assertEquals(28, ProSceneBuilder.topPct(72))
        assertEquals(1, ProSceneBuilder.topPct(100))
        assertEquals(99, ProSceneBuilder.topPct(0))
    }
}
