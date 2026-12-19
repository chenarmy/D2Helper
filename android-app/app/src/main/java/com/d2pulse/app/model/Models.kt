package com.d2pulse.app.model

import kotlinx.serialization.Serializable

@Serializable
data class BoundAccount(
    val accountId: String,
    val alias: String = "主号",
    val isPrimary: Boolean = false,
    val manualMmr: Int? = null,
    val createdAt: Long = System.currentTimeMillis()
)

@Serializable
data class RelationItem(
    val accountId: String,
    val type: String, // "FRIEND" | "FOLLOW" | "BLACKLIST"
    val remark: String = "",
    val tag: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Serializable
data class ViewHistoryItem(
    val accountId: String,
    val personaName: String = "",
    val rankShort: String = "",
    val viewedAt: Long = System.currentTimeMillis()
)

@Serializable
data class LlmProfile(
    val id: String,
    val name: String,
    val baseUrl: String,
    val apiKey: String = "",
    val model: String
)

@Serializable
data class AppSettings(
    val darkMode: Boolean = false,
    val openDotaBaseUrl: String = "https://api.opendota.com/api",
    val openDotaApiKey: String = "",
    val activeAiProvider: String = "deepseek", // "deepseek" | "zhipu"
    val deepseek: LlmProfile = LlmProfile(
        id = "deepseek",
        name = "DeepSeek（主力）",
        baseUrl = "https://api.deepseek.com",
        apiKey = "",
        model = "deepseek-chat"
    ),
    val zhipu: LlmProfile = LlmProfile(
        id = "zhipu",
        name = "智谱 GLM Coding Plan",
        baseUrl = "https://open.bigmodel.cn/api/coding/paas/v4",
        apiKey = "",
        model = "glm-4.7"
    )
) {
    fun currentAiProfile(): LlmProfile = if (activeAiProvider == "zhipu") zhipu else deepseek
}

@Serializable
data class LocalStoreData(
    val boundAccounts: List<BoundAccount> = emptyList(),
    val relations: List<RelationItem> = emptyList(),
    val viewHistory: List<ViewHistoryItem> = emptyList(),
    val settings: AppSettings = AppSettings()
)

enum class GameModeFilter(val key: String, val label: String) {
    RANKED("ranked", "天梯"),
    NORMAL("normal", "匹配"),
    TURBO("turbo", "加速"),
    LEAGUE("league", "联赛")
}

data class BoundAccountCard(
    val account: BoundAccount,
    val personaName: String,
    val rankShort: String,
    val rankTag: String,
    val displayMmr: Int?,
    val weekWin: Int,
    val weekLose: Int,
    val recentOutcomes: List<Boolean>
)

data class EnrichedRelation(
    val item: RelationItem,
    val personaName: String,
    val rankShort: String,
    val rankTag: String
)

data class SearchCandidate(
    val accountId: String,
    val personaName: String,
    val rankShort: String = "",
    val exact: Boolean = false
)

data class MatchSummary(
    val matchId: String,
    val win: Boolean,
    val heroId: Int,
    val heroName: String,
    val heroShort: String,
    val heroColorHex: Long,
    val heroIconUrl: String = "",
    val kills: Int,
    val deaths: Int,
    val assists: Int,
    val kdaText: String,
    val duration: String,
    val ago: String,
    val party: String,
    val avgRankShort: String,
    val mvp: Boolean
)

data class RecentEvaluation(
    val rating: Double,
    val kdaText: String,
    val wins: Int,
    val losses: Int,
    val comment: String
)

data class PeerWithMe(
    val wins: Int,
    val losses: Int,
    val total: Int,
    val winRate: Double
)

data class PlayerOverview(
    val accountId: String,
    val isPublic: Boolean,
    val personaName: String,
    val rankName: String,
    val rankShort: String,
    val rankTag: String,
    val displayMmr: Int?,
    val manualMmr: Int?,
    val totalMatches: Int,
    val wins: Int,
    val winRate: Double,
    val evaluation: RecentEvaluation,
    val matches: List<MatchSummary>,
    val peerWithMe: PeerWithMe?
)

data class RadarMetrics(
    val avgGpm: Int = 0,
    val avgXpm: Int = 0,
    val avgKda: Double = 0.0,
    val avgDeaths: Double = 0.0,
    val avgHeroDmg: Int = 0,
    val avgTowerDmg: Int = 0
)

data class RadarData(
    val labels: List<String>,
    val values: List<Double>,
    val metrics: RadarMetrics = RadarMetrics()
)

data class HeroStatItem(
    val heroId: Int,
    val name: String,
    val short: String,
    val colorHex: Long,
    val heroIconUrl: String = "",
    val games: Int,
    val wins: Int,
    val winRate: Double
)

data class PeerStatItem(
    val accountId: String,
    val personaName: String,
    val withGames: Int,
    val withWins: Int,
    val winRate: Double,
    val againstGames: Int = 0,
    val againstWins: Int = 0,
    val againstWinRate: Double = 0.0
)

/** 一件装备：[name] 用于显示，[iconUrl] 为空或加载失败时界面回退成文字 */
data class MatchItem(
    val id: Int,
    val name: String,
    val iconUrl: String = ""
)

data class MatchPlayerDetail(
    val accountId: String?,
    val isPublic: Boolean,
    val name: String,
    val heroName: String,
    val heroShort: String,
    val heroColorHex: Long,
    val heroIconUrl: String = "",
    val level: Int = 1,
    val kills: Int,
    val deaths: Int,
    val assists: Int,
    val gpm: Int,
    val xpm: Int = 0,
    val netWorth: Int = 0,
    val lastHits: Int = 0,
    val denies: Int = 0,
    val heroDamage: Int,
    val damageTaken: Int? = null,
    val towerDamage: Int = 0,
    val heroHealing: Int = 0,
    val killParticipation: Double = 0.0,
    val dmgSharePct: Double = 0.0,
    val obsPlaced: Int = 0,
    val senPlaced: Int = 0,
    val badges: List<String> = emptyList(),
    val items: List<MatchItem>
)

data class MatchDetail(
    val matchId: String,
    val radiantWin: Boolean,
    val radiantScore: Int,
    val direScore: Int,
    val duration: String,
    val ago: String,
    val mode: String,
    val radiantNetWorth: Int = 0,
    val direNetWorth: Int = 0,
    val radiantHeroDamage: Int = 0,
    val direHeroDamage: Int = 0,
    val radiantTowerDamage: Int = 0,
    val direTowerDamage: Int = 0,
    val radiant: List<MatchPlayerDetail>,
    val dire: List<MatchPlayerDetail>
)

data class MetaHeroItem(
    val heroId: Int,
    val name: String,
    val short: String,
    val colorHex: Long,
    val heroIconUrl: String = "",
    val role: String,
    val picks: Int,
    val winRate: Double
)

data class AppReleaseInfo(
    val version: String,
    val tag: String,
    val releaseNotes: String,
    val apkUrl: String,
    val ipaUrl: String,
    val releaseUrl: String,
    val hasUpdate: Boolean
)
