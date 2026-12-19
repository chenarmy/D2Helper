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

struct AppSettings: Codable, Equatable {
    var darkMode: Bool = false
    var openDotaBaseUrl: String = "https://api.opendota.com/api"
    var openDotaApiKey: String = ""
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
}

struct EnrichedRelation: Identifiable {
    var id: String { item.id }
    let item: RelationItem
    let personaName: String
    let rankShort: String
    let rankTag: String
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
    let personaName: String
    let rankName: String
    let rankShort: String
    let rankTag: String
    let displayMmr: Int?
    let manualMmr: Int?
    let totalMatches: Int
    let wins: Int
    let winRate: Double
    let evaluation: RecentEvaluation
    let matches: [MatchSummary]
    let peerWithMe: PeerWithMe?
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
}

/// 一件装备：name 用于显示，iconUrl 为空或加载失败时界面回退成文字
struct MatchItem {
    let id: Int
    let name: String
    let iconUrl: String = ""
}

struct MatchDetail {
    let matchId: String
    let radiantWin: Bool
    let radiantScore: Int
    let direScore: Int
    let duration: String
    let ago: String
    let mode: String
    let radiantNetWorth: Int
    let direNetWorth: Int
    let radiantHeroDamage: Int
    let direHeroDamage: Int
    let radiantTowerDamage: Int
    let direTowerDamage: Int
    let radiant: [MatchPlayerDetail]
    let dire: [MatchPlayerDetail]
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

struct ProSample: Identifiable {
    let id: String
    let name: String
    let desc: String
}
