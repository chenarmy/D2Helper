package com.d2pulse.app.model

import kotlinx.serialization.Serializable

@Serializable
data class BoundAccount(
    val accountId: String,
    val alias: String = "主号",
    val isPrimary: Boolean = false,
    // 旧版本"手动记录天梯分"留下的字段。天梯分现在是自动估算的（见 MmrEstimator），保留它只是为了旧备份还能来回导入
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

/** 保存下来的 AI 分析结果（同一个对象再次打开时直接显示，不必重新调用模型） */
@Serializable
data class AiResultEntry(
    val text: String,
    val model: String,
    val savedAt: Long = System.currentTimeMillis()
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
    val settings: AppSettings = AppSettings(),
    // 上次为已绑定账号自动提交 OpenDota 刷新的时间（毫秒），用于 10 分钟节流
    val lastAutoRefreshAt: Long = 0L,
    // AI 分析结果，键 = 分析对象（如 match:123 / player:456:ranked）；插入顺序即保存顺序，超出上限时淘汰最旧的
    val aiResults: Map<String, AiResultEntry> = emptyMap()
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
    val recentOutcomes: List<Boolean>,
    // 头像和最近 8 场天梯对局：首页的本周战绩卡直接摆出来，不用点进档案
    val avatarUrl: String = "",
    val recentMatches: List<MatchSummary> = emptyList()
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
    val mvp: Boolean,
    // 解析数据时的时间戳（秒）与开黑人数：界面上的"xx前"和按人数筛选都用它们现算，不依赖解析时写死的文字
    val startTime: Long = 0L,
    val partySize: Int = 1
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
    // OpenDota 是否有这个账号的资料。false = 账号不存在（或 OpenDota 还没收录），和"没开公开比赛数据"是两回事
    val hasProfile: Boolean = true,
    val personaName: String,
    val rankName: String,
    val rankShort: String,
    val rankTag: String,
    val displayMmr: Int?,
    val totalMatches: Int,
    val wins: Int,
    val winRate: Double,
    val evaluation: RecentEvaluation,
    val matches: List<MatchSummary>,
    val peerWithMe: PeerWithMe?,
    // 头像和段位阶数（rankTier = 阶数 × 10 + 星数）：资料卡显示段位徽章
    val avatarUrl: String = "",
    val rankTier: Int? = null,
    val leaderboardRank: Int? = null
)

/** 职业选手榜里的一名选手 */
data class ProPlayer(
    val accountId: String,
    val name: String,
    val avatarUrl: String = "",
    val games: Int = 0,
    val wins: Int = 0,
    val winRate: Double = 0.0
)

/** 职业选手榜里的一支队伍（现役阵容） */
data class ProTeam(
    val rank: Int,
    val teamId: String,
    val name: String,
    val tag: String = "",
    val logoUrl: String = "",
    val rating: Int = 0,
    val wins: Int = 0,
    val losses: Int = 0,
    val lastMatchTime: Long = 0L,
    val players: List<ProPlayer> = emptyList()
)

/** 职业选手榜：最近还在打职业比赛的强队及其现役阵容（约 100 人），每天同步一次 */
data class ProScene(
    val generatedAt: Long,
    val activeDays: Int,
    val teams: List<ProTeam>,
    /** true = 来自内置快照（还没同步成功，或网络不可用） */
    val fromSnapshot: Boolean = false
) {
    val total: Int get() = teams.sumOf { it.players.size }

    /** 展开成一维的选手列表（按队伍排名、队内出场数） */
    val players: List<ProPlayer> get() = teams.flatMap { it.players }
}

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
    val items: List<MatchItem>,
    // 段位（OpenDota 给的是玩家"当前"的段位）与所在开黑组的人数（1 = 单排）
    val rankTier: Int? = null,
    val rankShort: String = "",
    val estimatedMmr: Int? = null,
    val partySize: Int = 1,
    // 中立物品和背包道具不占身上的 6 格，单独给出
    val neutralItem: MatchItem? = null,
    val backpack: List<MatchItem> = emptyList(),
    // 同英雄玩家里的数据百分位（0~100），键如 gold_per_min / hero_damage_per_min
    val benchmarks: Map<String, Int> = emptyMap()
)

/** BP 阵容里的一条：选人或禁用 */
data class DraftEntry(
    val isPick: Boolean,
    val radiant: Boolean,
    val order: Int,
    val heroId: Int,
    val heroName: String,
    val heroShort: String,
    val heroColorHex: Long,
    val heroIconUrl: String = ""
)

data class MatchDetail(
    val matchId: String,
    val radiantWin: Boolean,
    val radiantScore: Int,
    val direScore: Int,
    val duration: String,
    val ago: String,
    val mode: String,
    // 开赛时间戳（秒）：界面上的"xx前"按它现算
    val startTime: Long = 0L,
    val radiantNetWorth: Int = 0,
    val direNetWorth: Int = 0,
    val radiantHeroDamage: Int = 0,
    val direHeroDamage: Int = 0,
    val radiantTowerDamage: Int = 0,
    val direTowerDamage: Int = 0,
    val radiant: List<MatchPlayerDetail>,
    val dire: List<MatchPlayerDetail>,
    // 双方的选人与禁用（OpenDota 的 picks_bans）
    val draft: List<DraftEntry> = emptyList()
)

/** 段位走势的一个点。mmr 只在 OpenDota 记录到真实天梯分时才有 */
data class RankTrendPoint(
    val time: Long,
    val rankTier: Int,
    val rankShort: String,
    val estimatedMmr: Int,
    val mmr: Int? = null
)

/** 段位 / 天梯分走势。source：history = 段位升降记录（每次变化一个点，可能补一个"段位未变"的末点）；matches = 按对局平均段位估算；none = 没有可用数据 */
data class RankTrend(val source: String, val points: List<RankTrendPoint>, val changes: Int = 0) {
    val hasData: Boolean get() = points.size >= 2
}

/** 一页对局列表 */
data class MatchPage(val matches: List<MatchSummary>, val offset: Int, val hasMore: Boolean)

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
