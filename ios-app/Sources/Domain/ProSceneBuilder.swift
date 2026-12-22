import Foundation

/// /teams 里的一支队伍
struct ProTeamRow {
    let teamId: Int64
    let name: String
    let tag: String
    let logoUrl: String
    let rating: Int
    let wins: Int
    let losses: Int
    let lastMatchTime: Int64
}

/// /teams/{id}/players 里的一名现役成员
struct ProRosterMember {
    let accountId: String
    let name: String
    let games: Int
    let wins: Int
}

/// 职业选手榜的计算（纯函数，不碰网络和缓存）：哪些队伍和选手"现在"还在打职业。
///
/// OpenDota 的队伍评分不会随退役衰减（十年前的强队至今还排在前面），所以不能直接取评分榜：
/// 先按"最近 activeDays 天内打过职业比赛"过滤，再按评分从高到低取队伍，直到凑够 targetPlayers 名现役选手。
/// 阵容来自 /teams/{id}/players 的现役成员标记，换人后会跟着变。
/// 网页端和小程序用的是服务端同一套逻辑（server/src/services/proSceneCore.js），Android 也一样，规则保持一致。
enum ProSceneBuilder {
    static let activeDays: Int64 = 120
    static let targetPlayers = 100
    static let maxTeams = 45
    /// /teams 每页 1000 支、按评分从高到低。平时第一页就够；休赛期阵容完整的活跃队少，凑不够人时再翻一页
    static let maxPages = 2
    private static let day: Int64 = 86400

    /// 队伍榜的一页里"最近还在打比赛"的队伍，按评分从高到低
    static func parseTeamsPage(_ page: Any, nowSec: Int64) -> [ProTeamRow] {
        guard let arr = page as? [[String: Any]] else { return [] }
        return arr.compactMap { o -> ProTeamRow? in
            guard let id = int64(o["team_id"]) else { return nil }
            let name = str(o["name"])
            let last = int64(o["last_match_time"]) ?? 0
            if name.isEmpty || nowSec - last > activeDays * day { return nil }
            return ProTeamRow(
                teamId: id,
                name: name,
                tag: str(o["tag"]),
                logoUrl: str(o["logo_url"]),
                rating: Int((double(o["rating"]) ?? 0).rounded()),
                wins: int(o["wins"]) ?? 0,
                losses: int(o["losses"]) ?? 0,
                lastMatchTime: last
            )
        }
        .sorted { $0.rating > $1.rating }
    }

    /// 一支队的现役阵容（出场数多的在前）。不是数组时返回 nil（接口没取到）
    static func parseRoster(_ roster: Any) -> [ProRosterMember]? {
        guard let arr = roster as? [[String: Any]] else { return nil }
        return arr.compactMap { o -> ProRosterMember? in
            if (o["is_current_team_member"] as? Bool) != true { return nil }
            guard let id = int64(o["account_id"]) else { return nil }
            return ProRosterMember(
                accountId: String(id),
                name: str(o["name"]),
                games: int(o["games_played"]) ?? 0,
                wins: int(o["wins"]) ?? 0
            )
        }
        .sorted { $0.games > $1.games }
    }

    /// 拼成榜单：每个选手只算一次；队伍按评分从高到低并编上名次
    static func compose(picked: [(team: ProTeamRow, members: [ProRosterMember])], avatars: [String: String], nowSec: Int64) -> ProScene {
        var seen: Set<String> = []
        var teams: [ProTeam] = []
        for entry in picked.sorted(by: { $0.team.rating > $1.team.rating }) {
            var players: [ProPlayer] = []
            for m in entry.members where !seen.contains(m.accountId) {
                seen.insert(m.accountId)
                players.append(ProPlayer(
                    accountId: m.accountId,
                    name: m.name.isEmpty ? "玩家 \(m.accountId)" : m.name,
                    avatarUrl: avatars[m.accountId] ?? "",
                    games: m.games,
                    wins: m.wins,
                    winRate: m.games > 0 ? (Double(m.wins) * 1000.0 / Double(m.games)).rounded() / 10.0 : 0
                ))
            }
            if players.isEmpty { continue }
            teams.append(ProTeam(
                rank: teams.count + 1,
                teamId: String(entry.team.teamId),
                name: entry.team.name,
                tag: entry.team.tag,
                logoUrl: entry.team.logoUrl,
                rating: entry.team.rating,
                wins: entry.team.wins,
                losses: entry.team.losses,
                lastMatchTime: entry.team.lastMatchTime,
                players: players,
                fromSnapshot: false
            ))
        }
        return ProScene(generatedAt: nowSec, activeDays: Int(activeDays), teams: teams, fromSnapshot: false)
    }

    /// /proPlayers 只用来补头像（它的分队和位置字段 OpenDota 已不再维护，不能当名单来源）：账号 → 头像地址
    static func parseAvatars(_ pros: Any) -> [String: String] {
        guard let arr = pros as? [[String: Any]] else { return [:] }
        var map: [String: String] = [:]
        for o in arr {
            guard let id = int64(o["account_id"]) else { continue }
            let avatar = str(o["avatarmedium"]).isEmpty ? str(o["avatar"]) : str(o["avatarmedium"])
            if !avatar.isEmpty { map[String(id)] = avatar }
        }
        return map
    }

    /// 头像表存成 JSON，下次不用再拉 5 MB 的 /proPlayers
    static func avatarsJSON(_ avatars: [String: String]) -> Data? {
        try? JSONSerialization.data(withJSONObject: avatars)
    }

    static func avatarsFromJSON(_ data: Data?) -> [String: String] {
        guard let data = data, let obj = try? JSONSerialization.jsonObject(with: data) as? [String: String] else { return [:] }
        return obj
    }

    /// OpenDota 的百分位（超过了多少同英雄玩家）换算成"前 x%"，限定在 1~99
    static func topPct(_ percentile: Int) -> Int {
        min(99, max(1, 100 - percentile))
    }

    // ---- 小工具 ----
    private static func str(_ v: Any?) -> String { v as? String ?? "" }
    private static func int(_ v: Any?) -> Int? { (v as? NSNumber)?.intValue }
    private static func int64(_ v: Any?) -> Int64? { (v as? NSNumber)?.int64Value }
    private static func double(_ v: Any?) -> Double? { (v as? NSNumber)?.doubleValue }
}
