package com.d2pulse.app

import com.d2pulse.app.domain.DotaMeta
import com.d2pulse.app.model.MatchSummary
import com.d2pulse.app.network.AiClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DotaMetaTest {
    @Test
    fun heroIconUrl_andSemVer_workCorrectly() {
        assertEquals(
            "https://cdn.cloudflare.steamstatic.com/apps/dota2/images/dota_react/heroes/nevermore.png",
            DotaMeta.heroIconUrl(11)
        )
        assertEquals(
            "https://cdn.cloudflare.steamstatic.com/apps/dota2/images/dota_react/heroes/kez.png",
            DotaMeta.heroIconUrl(145)
        )
        assertTrue(DotaMeta.compareSemVer("1.2.0", "1.1.0") > 0)
        assertTrue(DotaMeta.compareSemVer("1.10.0", "1.2.0") > 0)
        assertEquals(0, DotaMeta.compareSemVer("v1.2.0", "1.2.0"))
    }

    @Test
    fun percentageFormatting_fixesFloatingPointDecimals() {
        assertEquals("53.7%", DotaMeta.fmtPct(53.699999999999996))
        assertEquals("50.0%", DotaMeta.fmtPct(50.00000000000001))
        assertEquals("66.7%", DotaMeta.fmtPct(DotaMeta.calcPct(2, 3)))
        assertEquals("0.0%", DotaMeta.fmtPct(DotaMeta.calcPct(0, 0)))
        assertEquals("4.1", DotaMeta.fmt1(4.1000000000000005))
    }

    @Test
    fun aiUrlNormalization_matchesReadCraftSpec() {
        assertEquals(
            "https://api.deepseek.com/v1/chat/completions",
            AiClient.chatCompletionsUrl("https://api.deepseek.com")
        )
        assertEquals(
            "https://open.bigmodel.cn/api/coding/paas/v4/chat/completions",
            AiClient.chatCompletionsUrl("https://open.bigmodel.cn/api/coding/paas/v4")
        )
        assertEquals(
            "https://open.bigmodel.cn/api/paas/v4/chat/completions",
            AiClient.chatCompletionsUrl("https://open.bigmodel.cn/api/paas/v4/")
        )
    }

    @Test
    fun normalizeAccountId_supports32BitAndSteam64() {
        assertEquals("898754153", DotaMeta.normalizeAccountId("898754153"))
        assertEquals("321580662", DotaMeta.normalizeAccountId("76561198281846390"))
        assertNull(DotaMeta.normalizeAccountId("abc"))
        assertNull(DotaMeta.normalizeAccountId(""))
    }

    @Test
    fun decodeRankTier_handlesDivineAndImmortal() {
        val divine4 = DotaMeta.decodeRankTier(74, null)
        assertEquals("超凡IV", divine4.rankShort)
        val immortal = DotaMeta.decodeRankTier(80, 81)
        assertEquals("冠绝#81", immortal.rankShort)
    }

    @Test
    fun computeRadar_returnsSixBoundedValues() {
        val radar = DotaMeta.computeRadar(
            mapOf(
                "gold_per_min" to 620.0,
                "xp_per_min" to 720.0,
                "kills" to 9.0,
                "deaths" to 4.0,
                "assists" to 14.0,
                "hero_damage" to 26000.0,
                "tower_damage" to 3200.0,
                "duration" to 2200.0
            ),
            60.0
        )
        assertEquals(6, radar.values.size)
        assertTrue(radar.values.all { it in 10.0..99.0 })
    }

    @Test
    fun evaluateRecent_calculatesWinLossAndRating() {
        val matches = List(5) { idx ->
            MatchSummary(
                matchId = "${1000 + idx}",
                win = true,
                heroId = 26,
                heroName = "莱恩",
                heroShort = "莱恩",
                heroColorHex = 0xFF8C2836,
                kills = 8,
                deaths = 3,
                assists = 18,
                kdaText = "8.7",
                duration = "32:00",
                ago = "1小时前",
                party = "单排",
                avgRankShort = "超凡IV",
                mvp = true
            )
        }
        val eval = DotaMeta.evaluateRecent(matches)
        assertEquals(5, eval.wins)
        assertEquals(0, eval.losses)
        assertTrue(eval.rating >= 4.0)
        assertTrue(eval.comment.contains("5 连胜"))
    }
}
