import Foundation

struct BoundAccount: Codable, Identifiable, Equatable, Hashable {
    var id: String { accountId }
    let accountId: String
    var alias: String
    var isPrimary: Bool
    var manualMmr: Int?
    var createdAt: Double

    init(accountId: String, alias: String = "主号", isPrimary: Bool = false, manualMmr: Int? = nil, createdAt: Double = Date().timeIntervalSince1970) {
        self.accountId = accountId
        self.alias = alias
        self.isPrimary = isPrimary
        self.manualMmr = manualMmr
        self.createdAt = createdAt
    }
}

struct RelationItem: Codable, Identifiable, Equatable, Hashable {
    var id: String { "\(type)_\(accountId)" }
    let accountId: String
    let type: String // "FRIEND" | "BLACKLIST"
    var remark: String
    var tag: String
    var createdAt: Double

    init(accountId: String, type: String, remark: String = "", tag: String = "", createdAt: Double = Date().timeIntervalSince1970) {
        self.accountId = accountId
        self.type = type
        self.remark = remark
        self.tag = tag
        self.createdAt = createdAt
    }
}

struct ViewHistoryItem: Codable, Identifiable, Equatable {
    var id: String { accountId }
    let accountId: String
    var personaName: String
    var rankShort: String
    var viewedAt: Double
}

struct LlmProfile: Codable, Equatable {
    var id: String
    var name: String
    var baseUrl: String
    var apiKey: String
    var model: String
}

/// 保存下来的 AI 分析结果（同一个对象再次打开时直接显示，不必重新调用模型）
struct AiResultEntry: Codable, Equatable {
    var text: String
    var model: String
    var savedAt: Double
}

struct AppSettings: Codable, Equatable {
    var darkMode: Bool = false
    var openDotaBaseUrl: String = "https://api.opendota.com/api"
    var openDotaApiKey: String = ""
    /// Steam Web API Key（32 位十六进制），只存本机：Steam 物品库存要用它读，而且只能读 Key 所属账号的库存
    var steamApiKey: String = ""
    var activeAiProvider: String = "deepseek"
    var deepseek: LlmProfile = LlmProfile(
        id: "deepseek",
        name: "DeepSeek（主力）",
        baseUrl: "https://api.deepseek.com",
        apiKey: "",
        model: "deepseek-chat"
    )
    var zhipu: LlmProfile = LlmProfile(
        id: "zhipu",
        name: "智谱 GLM Coding Plan",
        baseUrl: "https://open.bigmodel.cn/api/coding/paas/v4",
        apiKey: "",
        model: "glm-4.7"
    )

    var currentAiProfile: LlmProfile {
        activeAiProvider == "zhipu" ? zhipu : deepseek
    }

    init() {}

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        let def = AppSettings()
        self.darkMode = (try? c.decode(Bool.self, forKey: .darkMode)) ?? def.darkMode
        self.openDotaBaseUrl = (try? c.decode(String.self, forKey: .openDotaBaseUrl)) ?? def.openDotaBaseUrl
        self.openDotaApiKey = (try? c.decode(String.self, forKey: .openDotaApiKey)) ?? def.openDotaApiKey
        self.steamApiKey = (try? c.decode(String.self, forKey: .steamApiKey)) ?? def.steamApiKey
        self.activeAiProvider = (try? c.decode(String.self, forKey: .activeAiProvider)) ?? def.activeAiProvider
        self.deepseek = (try? c.decode(LlmProfile.self, forKey: .deepseek)) ?? def.deepseek
        self.zhipu = (try? c.decode(LlmProfile.self, forKey: .zhipu)) ?? def.zhipu
    }
}

struct LocalStoreData: Codable, Equatable {
    var boundAccounts: [BoundAccount] = []
    var relations: [RelationItem] = []
    var viewHistory: [ViewHistoryItem] = []
    var settings: AppSettings = AppSettings()
    /// 上次为已绑定账号自动提交 OpenDota 刷新的时间（秒），用于 10 分钟节流
    var lastAutoRefreshAt: Double = 0
    /// AI 分析结果，键 = 分析对象（如 match:123 / player:456:ranked）；超出上限时淘汰最旧的
    var aiResults: [String: AiResultEntry] = [:]

    init() {}

    // 老版本的存档没有后两个键：缺的按默认值处理
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        boundAccounts = (try? c.decode([BoundAccount].self, forKey: .boundAccounts)) ?? []
        relations = (try? c.decode([RelationItem].self, forKey: .relations)) ?? []
        viewHistory = (try? c.decode([ViewHistoryItem].self, forKey: .viewHistory)) ?? []
        settings = (try? c.decode(AppSettings.self, forKey: .settings)) ?? AppSettings()
        lastAutoRefreshAt = (try? c.decode(Double.self, forKey: .lastAutoRefreshAt)) ?? 0
        aiResults = (try? c.decode([String: AiResultEntry].self, forKey: .aiResults)) ?? [:]
    }
}

enum GameModeFilter: String, CaseIterable, Identifiable {
    case ranked = "ranked"
    case normal = "normal"
    case turbo = "turbo"
    case league = "league"

    var id: String { rawValue }
    var label: String {
        switch self {
        case .ranked: return "天梯"
        case .normal: return "匹配"
        case .turbo: return "加速"
        case .league: return "联赛"
        }
    }
}

struct BoundAccountCard: Identifiable {
    var id: String { account.accountId }
    let account: BoundAccount
    let personaName: String
    let rankShort: String
    let rankTag: String
    let displayMmr: Int?
    let weekWin: Int
    let weekLose: Int
    let recentOutcomes: [Bool]
    // 头像和最近 10 场天梯对局：首页的本周战绩卡直接摆出来，不用点进档案
    var avatarUrl: String = ""
    var recentMatches: [MatchSummary] = []
    // 段位阶数（rankTier = 阶数 × 10 + 星数）和冠绝名次：卡片上显示段位徽章
    var rankTier: Int? = nil
    var leaderboardRank: Int? = nil
}

struct EnrichedRelation: Identifiable {
    var id: String { item.id }
    let item: RelationItem
    let personaName: String
    let rankShort: String
    let rankTag: String
    // 段位阶数和冠绝名次：列表里显示段位徽章
    var rankTier: Int? = nil
    var leaderboardRank: Int? = nil
}

struct SearchCandidate: Identifiable {
    var id: String { accountId }
    let accountId: String
    let personaName: String
    let rankShort: String
    let exact: Bool
}

struct MatchSummary: Identifiable {
    var id: String { matchId }
    let matchId: String
    let win: Bool
    let heroId: Int
    let heroName: String
    let heroShort: String
    let heroColorHex: UInt32
    let heroIconUrl: String
    let kills: Int
    let deaths: Int
    let assists: Int
    let kdaText: String
    let duration: String
    let ago: String
    let party: String
    let avgRankShort: String
    let mvp: Bool
    /// 解析数据时的时间戳（秒）与开黑人数：界面上的"xx前"和按人数筛选都用它们现算，不依赖解析时写死的文字
    var startTime: Int64 = 0
    var partySize: Int = 1
}

struct RecentEvaluation {
    let rating: Double
    let kdaText: String
    let wins: Int
    let losses: Int
    let comment: String
}

struct PeerWithMe {
    let wins: Int
    let losses: Int
    let total: Int
    let winRate: Double
}

struct PlayerOverview {
    let accountId: String
    let isPublic: Bool
    /// OpenDota 是否有这个账号的资料。false = 账号不存在（或 OpenDota 还没收录），和"没开公开比赛数据"是两回事
    var hasProfile: Bool = true
    let personaName: String
    let rankName: String
    let rankShort: String
    let rankTag: String
    /// 天梯分的自动估算值（段位 + 最近天梯对局，见 MmrEstimator）；未定级时为 nil
    let displayMmr: Int?
    let totalMatches: Int
    let wins: Int
    let winRate: Double
    let evaluation: RecentEvaluation
    let matches: [MatchSummary]
    let peerWithMe: PeerWithMe?
    // 头像和段位阶数（rankTier = 阶数 × 10 + 星数）：资料卡显示段位徽章
    var avatarUrl: String = ""
    var rankTier: Int? = nil
    var leaderboardRank: Int? = nil
    /// 段位固定参考区间（如 "5420~5620" / "5620+"）与近 10 场天梯按 ±25/场估算的净分变动
    var mmrRefRange: String = ""
    var recentMmrDelta: Int? = nil
}

/// 职业选手榜里的一名选手
struct ProPlayer: Codable, Identifiable, Equatable {
    var id: String { accountId }
    let accountId: String
    let name: String
    var avatarUrl: String = ""
    var games: Int = 0
    var wins: Int = 0
    var winRate: Double = 0

    init(accountId: String, name: String, avatarUrl: String = "", games: Int = 0, wins: Int = 0, winRate: Double = 0) {
        self.accountId = accountId
        self.name = name
        self.avatarUrl = avatarUrl
        self.games = games
        self.wins = wins
        self.winRate = winRate
    }

    // 服务端 / 内置快照可能少带可选字段：缺的按默认值处理
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        accountId = (try? c.decode(String.self, forKey: .accountId)) ?? ""
        name = (try? c.decode(String.self, forKey: .name)) ?? ""
        avatarUrl = (try? c.decode(String.self, forKey: .avatarUrl)) ?? ""
        games = (try? c.decode(Int.self, forKey: .games)) ?? 0
        wins = (try? c.decode(Int.self, forKey: .wins)) ?? 0
        winRate = (try? c.decode(Double.self, forKey: .winRate)) ?? 0
    }
}

/// 职业选手榜里的一支队伍（现役阵容）
struct ProTeam: Codable, Identifiable, Equatable {
    var id: String { teamId }
    var rank: Int = 0
    let teamId: String
    let name: String
    var tag: String = ""
    var logoUrl: String = ""
    var rating: Int = 0
    var wins: Int = 0
    var losses: Int = 0
    var lastMatchTime: Int64 = 0
    var players: [ProPlayer] = []
    /// 不在 JSON 里：由解码的一方标注
    var fromSnapshot: Bool = false

    init(rank: Int = 0, teamId: String, name: String, tag: String = "", logoUrl: String = "", rating: Int = 0, wins: Int = 0, losses: Int = 0, lastMatchTime: Int64 = 0, players: [ProPlayer] = [], fromSnapshot: Bool = false) {
        self.rank = rank
        self.teamId = teamId
        self.name = name
        self.tag = tag
        self.logoUrl = logoUrl
        self.rating = rating
        self.wins = wins
        self.losses = losses
        self.lastMatchTime = lastMatchTime
        self.players = players
        self.fromSnapshot = fromSnapshot
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        rank = (try? c.decode(Int.self, forKey: .rank)) ?? 0
        if let idText = try? c.decode(String.self, forKey: .teamId) {
            teamId = idText
        } else if let idNum = try? c.decode(Int64.self, forKey: .teamId) {
            teamId = String(idNum)
        } else {
            teamId = ""
        }
        name = (try? c.decode(String.self, forKey: .name)) ?? ""
        tag = (try? c.decode(String.self, forKey: .tag)) ?? ""
        logoUrl = (try? c.decode(String.self, forKey: .logoUrl)) ?? ""
        rating = (try? c.decode(Int.self, forKey: .rating)) ?? 0
        wins = (try? c.decode(Int.self, forKey: .wins)) ?? 0
        losses = (try? c.decode(Int.self, forKey: .losses)) ?? 0
        lastMatchTime = (try? c.decode(Int64.self, forKey: .lastMatchTime)) ?? 0
        players = (try? c.decode([ProPlayer].self, forKey: .players)) ?? []
        fromSnapshot = (try? c.decode(Bool.self, forKey: .fromSnapshot)) ?? false
    }
}

/// 职业选手榜：最近还在打职业比赛的强队及其现役阵容（约 100 人），每天同步一次。
/// JSON 形状和服务端的 /api/meta/pros、内置快照一致。
struct ProScene: Codable, Equatable {
    var generatedAt: Int64
    var activeDays: Int
    var teams: [ProTeam]
    /// true = 来自内置快照（还没同步成功，或网络不可用）
    var fromSnapshot: Bool = false

    init(generatedAt: Int64, activeDays: Int, teams: [ProTeam], fromSnapshot: Bool = false) {
        self.generatedAt = generatedAt
        self.activeDays = activeDays
        self.teams = teams
        self.fromSnapshot = fromSnapshot
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        generatedAt = (try? c.decode(Int64.self, forKey: .generatedAt)) ?? 0
        activeDays = (try? c.decode(Int.self, forKey: .activeDays)) ?? 120
        teams = (try? c.decode([ProTeam].self, forKey: .teams)) ?? []
        fromSnapshot = (try? c.decode(Bool.self, forKey: .fromSnapshot)) ?? false
    }

    var total: Int { teams.reduce(0) { $0 + $1.players.count } }

    /// 展开成一维的选手列表（按队伍排名、队内出场数）
    var players: [ProPlayer] { teams.flatMap(\.players) }

    /// 一名选手所在的队伍名（榜单是按队伍分组的）
    func teamName(of accountId: String) -> String {
        teams.first { $0.players.contains { $0.accountId == accountId } }?.name ?? ""
    }

    /// 内置快照（发版时生成，见 tools/pro-scene/generate.mjs）：第一次打开、还没同步完，或断网时先显示这份
    static let snapshot: ProScene = {
        guard let data = proSceneSnapshotJSON.data(using: .utf8),
              var scene = try? JSONDecoder().decode(ProScene.self, from: data) else {
            return ProScene(generatedAt: 0, activeDays: 120, teams: [], fromSnapshot: true)
        }
        scene.fromSnapshot = true
        for i in scene.teams.indices { scene.teams[i].fromSnapshot = true }
        return scene
    }()
}

struct RadarMetrics {
    let avgGpm: Int
    let avgXpm: Int
    let avgKda: Double
    let avgDeaths: Double
    let avgHeroDmg: Int
    let avgTowerDmg: Int
}

struct RadarData {
    let labels: [String]
    let values: [Double]
    let metrics: RadarMetrics
}

struct HeroStatItem: Identifiable {
    var id: Int { heroId }
    let heroId: Int
    let name: String
    let short: String
    let colorHex: UInt32
    let heroIconUrl: String
    let games: Int
    let wins: Int
    let winRate: Double
}

struct PeerStatItem: Identifiable {
    var id: String { accountId }
    let accountId: String
    let personaName: String
    let withGames: Int
    let withWins: Int
    let winRate: Double
    let againstGames: Int
    let againstWins: Int
    let againstWinRate: Double
    // 段位阶数和冠绝名次（OpenDota peers 自带）：列表里显示段位徽章
    var rankTier: Int? = nil
    var leaderboardRank: Int? = nil
}

struct MatchPlayerDetail: Identifiable {
    let id = UUID()
    let accountId: String?
    let isPublic: Bool
    let name: String
    let heroName: String
    let heroShort: String
    let heroColorHex: UInt32
    let heroIconUrl: String
    let level: Int
    let kills: Int
    let deaths: Int
    let assists: Int
    let gpm: Int
    let xpm: Int
    let netWorth: Int
    let lastHits: Int
    let denies: Int
    let heroDamage: Int
    let damageTaken: Int?
    let towerDamage: Int
    let heroHealing: Int
    let killParticipation: Double
    let dmgSharePct: Double
    let obsPlaced: Int
    let senPlaced: Int
    let badges: [String]
    let items: [MatchItem]
    /// 段位（OpenDota 给的是玩家"当前"的段位）与所在开黑组的人数（1 = 单排）
    var rankTier: Int? = nil
    var rankShort: String = ""
    var estimatedMmr: Int? = nil
    var partySize: Int = 1
    /// 中立物品和背包道具不占身上的 6 格，单独给出
    var neutralItem: MatchItem? = nil
    var backpack: [MatchItem] = []
    /// 同英雄玩家里的数据百分位（0~100），键如 gold_per_min / hero_damage_per_min
    var benchmarks: [String: Int] = [:]
    /// 英雄编号：战报里点英雄名 / 英雄图进英雄资料
    var heroId: Int = 0
}

/// 一件装备：name 用于显示，iconUrl 为空或加载失败时界面回退成文字
struct MatchItem {
    let id: Int
    let name: String
    let iconUrl: String
}

/// BP 阵容里的一条：选人或禁用
struct DraftEntry: Identifiable {
    var id: Int { order }
    let isPick: Bool
    let radiant: Bool
    let order: Int
    let heroId: Int
    let heroName: String
    let heroShort: String
    let heroColorHex: UInt32
    let heroIconUrl: String
}

struct MatchDetail {
    let matchId: String
    let radiantWin: Bool
    let radiantScore: Int
    let direScore: Int
    let duration: String
    let ago: String
    let mode: String
    /// 开赛时间戳（秒）：界面上的"xx前"按它现算
    var startTime: Int64 = 0
    var radiantNetWorth: Int = 0
    var direNetWorth: Int = 0
    var radiantHeroDamage: Int = 0
    var direHeroDamage: Int = 0
    var radiantTowerDamage: Int = 0
    var direTowerDamage: Int = 0
    let radiant: [MatchPlayerDetail]
    let dire: [MatchPlayerDetail]
    /// 双方的选人与禁用（OpenDota 的 picks_bans），已按顺序排好
    var draft: [DraftEntry] = []
}

/// 一页对局列表
struct MatchPage {
    let matches: [MatchSummary]
    let offset: Int
    let hasMore: Bool
}

struct MetaHeroItem: Identifiable {
    var id: Int { heroId }
    let heroId: Int
    let name: String
    let short: String
    let colorHex: UInt32
    let heroIconUrl: String
    let role: String
    let picks: Int
    let winRate: Double
}

struct AppReleaseInfo: Identifiable {
    var id: String { tag }
    let version: String
    let tag: String
    let releaseNotes: String
    let apkUrl: String
    let ipaUrl: String
    let releaseUrl: String
    let altStoreSourceUrl: String
    let hasUpdate: Bool
}

// MARK: - 赛事中心（进行中的职业比赛 / 近期赛果 / 近期赛事）

/// 赛事中心里的一支队伍（进行中的比赛、系列赛共用）
struct EsportsTeam: Equatable, Hashable {
    /// OpenDota 的队伍编号；接口没给队伍时为 "0"
    let teamId: String
    let name: String
    /// 简称：一个词的取前四个字，多个词取各词的第一个字，都转成大写
    let short: String
}

/// 进行中一局里双方的英雄编号
struct LiveHeroes: Equatable {
    var radiant: [Int] = []
    var dire: [Int] = []
}

/// 一场进行中的职业比赛（OpenDota /live 里 league_id > 0 的对局）
struct LiveGame: Identifiable, Equatable {
    var id: String { matchId }
    let matchId: String
    let leagueId: String
    let leagueName: String
    let leagueTier: String
    let tierLabel: String
    let teamRadiant: EsportsTeam
    let teamDire: EsportsTeam
    /// 系列赛大比分：同一系列里已经打完的各赢了几局
    let scoreRadiant: Int
    let scoreDire: Int
    /// 这一局的击杀
    let killsRadiant: Int
    let killsDire: Int
    let seriesId: Int
    /// 0 = 接口没给系列赛类型（单场或未知），否则是 3 / 5
    let bestOf: Int
    /// 游戏内时间（秒）
    let gameClock: Int
    let spectators: Int
    let avgMmr: Int
    let startedAt: Int64
    let heroes: LiveHeroes
    /// 看直播的搜索关键词：对阵（没有队名时是 Dota2 + 赛事名）
    let streamKeyword: String
}

/// 已经打完的一局（属于某个系列赛）
struct SeriesGame: Identifiable, Equatable {
    var id: String { matchId }
    let matchId: String
    let startTime: Int64
    let duration: Int
    /// 胜者是系列赛的 A 队还是 B 队（A / B = 最新一局的天辉 / 夜魇；系列赛里两边会换边，所以按队伍算）。认不出队伍时为空串
    let winner: String
}

/// 一个系列赛（单场 / BO3 / BO5）：有系列赛编号的按编号归组，没有的按"同一赛事 + 同一对阵 + 同一天"
struct Series: Identifiable, Equatable {
    var id: String { seriesKey }
    let seriesKey: String
    let leagueId: String
    let leagueName: String
    let leagueTier: String
    let tierLabel: String
    /// A / B = 最新一局的天辉 / 夜魇
    let teamA: EsportsTeam
    let teamB: EsportsTeam
    /// 这个系列里各自赢了几局
    let scoreA: Int
    let scoreB: Int
    /// 1 / 3 / 5
    let bestOf: Int
    /// 新 → 旧
    let games: [SeriesGame]
    let lastTime: Int64
}

/// 近期赛事（"赛事"页签的一行）
struct LeagueCard: Identifiable, Equatable {
    var id: String { leagueId }
    let leagueId: String
    let name: String
    let tier: String
    let tierLabel: String
    var seriesCount: Int = 0
    var matchCount: Int = 0
    var lastTime: Int64 = 0
    /// 最近一场比赛是多久以前（秒），按整理数据时的时间算
    var ageSec: Int64 = 0
}

/// 赛事中心一页的数据
struct EsportsOverview: Equatable {
    let generatedAt: Int64
    let live: [LiveGame]
    let leagues: [LeagueCard]
    /// 最近的系列赛，新 → 旧（最多 60 个）
    let series: [Series]
}

/// 一个赛事的头部信息（赛事页）
struct LeagueSummary: Equatable {
    let leagueId: String
    let name: String
    let tier: String
    let tierLabel: String
    let matchCount: Int
    let seriesCount: Int
    let lastTime: Int64
}

/// 赛事页的数据：赛事信息 + 它的系列赛（最多 200 个）
struct LeagueDetail: Equatable {
    let league: LeagueSummary
    let series: [Series]
    let generatedAt: Int64
}

/// 看直播：一副对阵（或一个赛事）在各平台的搜索入口
struct StreamTarget: Identifiable, Equatable {
    var id: String { keyword }
    /// 弹窗副标题：对阵或赛事名
    let title: String
    /// 各平台共用的搜索关键词
    let keyword: String
}

/// 一个直播平台：name 平台名，region 国内 / 国外；url 传入搜索关键词得到跳转地址
struct StreamPlatform: Identifiable {
    let id: String
    let name: String
    let region: String
    let url: (String) -> String
}

/// 某个平台针对一个关键词的跳转地址
struct StreamChoice: Identifiable {
    let id: String
    let name: String
    let region: String
    let url: URL
}
