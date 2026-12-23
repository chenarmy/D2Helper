import Foundation

/*
 * 赛事中心的数据整理（纯函数，不碰网络和缓存），规则和服务端的 esports.js 一致
 * （buildEsportsOverview / buildLeagueDetail / groupSeries），网页 / 小程序 / Android 用的是同一套。
 * 字段名和网页端拿到的 JSON 保持一致。
 *
 * OpenDota 的几个要点：
 * - /proMatches、/leagues/{id}/matches 里，radiant_score / dire_score 在职业比赛里是击杀数，不能当大比分；
 *   系列赛大比分 = 这个系列里各自赢了几局。
 * - 系列赛里两边会换天辉 / 夜魇，所以"谁赢了"要按队名比，不能按每一局的天辉 / 夜魇。
 * - 有队名的对局才进赛果榜（没有队名的是平台自办的水友赛，看不出谁是谁）。
 * - OpenDota 没有预告 / 赛程接口，所以只有"进行中"和"已结束"，不编造还没打的赛程。
 */

/// 赛事名录（/leagues）里的一条：名称 + 级别
private struct LeagueRef {
    let name: String
    let tier: String
}

/// 归一化以后的一场职业比赛（系列赛归组的输入）
private struct ProGame {
    let matchId: String
    let startTime: Int64
    let duration: Int
    let radiantWin: Bool
    let teamRadiant: EsportsTeam
    let teamDire: EsportsTeam
    let leagueId: String
    let leagueName: String
    let seriesId: Int
    /// 0 = 单场，1 = BO3，2 = BO5
    let seriesType: Int
}

enum Esports {
    // MARK: - 看直播

    /// 看直播：跳到各平台的搜索结果（国内在前）。关键词 = 对阵或赛事名
    static let streamPlatforms: [StreamPlatform] = [
        StreamPlatform(id: "douyu", name: "斗鱼", region: "国内") { kw in
            "https://www.douyu.com/search?keyword=\(Esports.encodeURIComponent(kw))"
        },
        StreamPlatform(id: "huya", name: "虎牙", region: "国内") { kw in
            "https://www.huya.com/search?searchKeyword=\(Esports.encodeURIComponent(kw))"
        },
        StreamPlatform(id: "bilibili", name: "B站直播", region: "国内") { kw in
            "https://search.bilibili.com/live?keyword=\(Esports.encodeURIComponent(kw))"
        },
        StreamPlatform(id: "douyin", name: "抖音", region: "国内") { kw in
            "https://www.douyin.com/search/\(Esports.encodeURIComponent(kw))?type=live"
        },
        StreamPlatform(id: "twitch", name: "Twitch", region: "国外") { _ in
            "https://www.twitch.tv/directory/game/Dota%202"
        },
        StreamPlatform(id: "youtube", name: "YouTube", region: "国外") { kw in
            let query = Esports.encodeURIComponent(kw + " live")
            return "https://www.youtube.com/results?search_query=\(query)"
        }
    ]

    /// encodeURIComponent 保留的字符：字母、数字和 - _ . ! ~ * ' ( )
    private static let unreserved = CharacterSet(charactersIn: "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_.!~*'()")

    /// 和 JS 的 encodeURIComponent 一致：其余字符（中文、空格、冒号等）都写成 %XX
    static func encodeURIComponent(_ value: String) -> String {
        value.addingPercentEncoding(withAllowedCharacters: unreserved) ?? value
    }

    /// 直播搜索关键词：有对阵用对阵，否则用 Dota2 + 赛事名
    static func streamKeyword(leagueName: String, teamA: String, teamB: String) -> String {
        if !teamA.isEmpty, !teamB.isEmpty {
            return "\(teamA) vs \(teamB)"
        }
        return "Dota2 \(leagueName)".trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /// 每个平台针对这个关键词的跳转地址（顺序和 streamPlatforms 一致）
    static func streamChoices(keyword: String) -> [StreamChoice] {
        streamPlatforms.compactMap { platform in
            guard let url = URL(string: platform.url(keyword)) else { return nil }
            return StreamChoice(id: platform.id, name: platform.name, region: platform.region, url: url)
        }
    }

    /// 游戏内时间 / 对局时长：mm:ss，一小时以上写成 h:mm:ss
    static func fmtClock(_ seconds: Int) -> String {
        let t = max(0, seconds)
        let h = t / 3600
        let m = (t % 3600) / 60
        let s = t % 60
        return h > 0 ? String(format: "%d:%02d:%02d", h, m, s) : String(format: "%d:%02d", m, s)
    }

    // MARK: - 数据整理

    /// 赛事级别 → 标签（premium 顶级赛事、professional 职业赛事）；其他级别没有标签
    static func tierLabel(_ tier: String) -> String {
        switch tier {
        case "premium": return "顶级赛事"
        case "professional": return "职业赛事"
        default: return ""
        }
    }

    /// 队名简称：一个词的取前四个字，多个词取每个词的第一个字，都转成大写；没有名字时是 "?"
    static func shortName(_ name: String) -> String {
        let words = name.split(whereSeparator: { $0.isWhitespace })
        guard let first = words.first else { return "?" }
        if words.count == 1 {
            return String(first.prefix(4)).uppercased()
        }
        let initials = words.map { String($0.prefix(1)) }.joined()
        return String(initials.prefix(4)).uppercased()
    }

    /// 赛事中心一页：进行中的职业比赛 + 最近的系列赛 + 近期赛事。
    /// live / proMatches / leagues 是 OpenDota 三个接口的原始数组，没取到的传 nil。
    static func buildOverview(live: Any?, proMatches: Any?, leagues: Any?, nowSec: Int64) -> EsportsOverview {
        let index = leagueIndex(leagues)
        let leagueOf: (String, String) -> LeagueRef = { id, fallback in
            lookupLeague(id, fallback: fallback, in: index)
        }

        // 有队名的对局才进赛果榜，新 → 旧
        let proRows: [[String: Any]] = (proMatches as? [[String: Any]]) ?? []
        let finished = sortedDesc(proRows.map { normalizeGame($0) }.filter { hasTeams($0) }) { $0.startTime }

        // 进行中的职业比赛：league_id > 0 且有队名（/live 里绝大多数是天梯路人局）；
        // 刚打完的对局会在列表里再挂一会儿（deactivate_time > 0 或很久没更新），这些不算进行中
        let liveRows: [[String: Any]] = (live as? [[String: Any]]) ?? []
        let active = liveRows.filter { g -> Bool in
            let isPro = num(field(g, "league_id")) > 0
            let hasName = truthy(field(g, "team_name_radiant")) || truthy(field(g, "team_name_dire"))
            let running = num(field(g, "deactivate_time")) == 0 && nowSec - num64(field(g, "last_update_time")) < 600
            return isPro && hasName && running
        }
        let liveGames = sortedDesc(active.map { liveGame($0, finished: finished, leagueOf: leagueOf) }) { Int64($0.spectators) }

        let series = sortedDesc(groupSeries(finished, leagueOf: leagueOf)) { $0.lastTime }

        // 近期赛事：按最近一场比赛的时间排，只列最近 20 个
        var cards: [String: LeagueCard] = [:]
        var cardOrder: [String] = []
        for s in series {
            if cards[s.leagueId] == nil {
                cardOrder.append(s.leagueId)
            }
            var card = cards[s.leagueId] ?? LeagueCard(
                leagueId: s.leagueId,
                name: s.leagueName,
                tier: s.leagueTier,
                tierLabel: s.tierLabel
            )
            card.seriesCount += 1
            card.matchCount += s.games.count
            card.lastTime = max(card.lastTime, s.lastTime)
            cards[s.leagueId] = card
        }
        let leagueCards = sortedDesc(cardOrder.compactMap { cards[$0] }) { $0.lastTime }
            .filter { !$0.name.isEmpty }
            .prefix(20)
            .map { card -> LeagueCard in
                var card = card
                card.ageSec = max(0, nowSec - card.lastTime)
                return card
            }

        return EsportsOverview(
            generatedAt: nowSec,
            live: liveGames,
            leagues: leagueCards,
            series: Array(series.prefix(60))
        )
    }

    /// 一个赛事的全部系列赛：proMatches 里属于它的对局 + history（/leagues/{id}/matches），去重后新 → 旧
    static func buildLeagueDetail(leagueId: String, proMatches: Any?, history: Any?, leagues: Any?, nowSec: Int64) -> LeagueDetail {
        let index = leagueIndex(leagues)
        let leagueOf: (String, String) -> LeagueRef = { id, fallback in
            lookupLeague(id, fallback: fallback, in: index)
        }

        var seen: Set<String> = []
        var games: [ProGame] = []
        let proRows: [[String: Any]] = (proMatches as? [[String: Any]]) ?? []
        let historyRows: [[String: Any]] = (history as? [[String: Any]]) ?? []
        for raw in proRows + historyRows {
            guard text(field(raw, "leagueid") ?? field(raw, "league_id")) == leagueId else { continue }
            let g = normalizeGame(raw)
            guard hasTeams(g), !seen.contains(g.matchId) else { continue }
            seen.insert(g.matchId)
            games.append(g)
        }
        games = sortedDesc(games) { $0.startTime }
        let series = sortedDesc(groupSeries(games, leagueOf: leagueOf)) { $0.lastTime }
        // 赛事名和级别以赛事名录为准，名录里没有时名称为空（页面显示"赛事"）
        let info = lookupLeague(leagueId, fallback: "", in: index)
        let league = LeagueSummary(
            leagueId: leagueId,
            name: info.name,
            tier: info.tier,
            tierLabel: tierLabel(info.tier),
            matchCount: games.count,
            seriesCount: series.count,
            lastTime: series.first?.lastTime ?? 0
        )
        return LeagueDetail(league: league, series: Array(series.prefix(200)), generatedAt: nowSec)
    }

    /// 把对局按系列赛归组。有系列赛编号的按编号；没有的按"同一赛事 + 同一对阵 + 同一天"。
    /// 每个系列新 → 旧，最新的一局决定 A / B（A = 天辉，B = 夜魇）。
    private static func groupSeries(_ games: [ProGame], leagueOf: (String, String) -> LeagueRef) -> [Series] {
        var groups: [String: [ProGame]] = [:]
        var order: [String] = []
        for g in games {
            let key = seriesKey(of: g)
            if groups[key] == nil {
                groups[key] = []
                order.append(key)
            }
            groups[key]?.append(g)
        }
        return order.compactMap { key -> Series? in
            guard let bucket = groups[key] else { return nil }
            let list = sortedDesc(bucket) { $0.startTime }
            guard let top = list.first else { return nil }
            let info = leagueOf(top.leagueId, top.leagueName)
            // 系列赛大比分 = 这个系列里各自赢了几局
            var winsA = 0
            var winsB = 0
            for g in list {
                let letter = teamLetter(g, top: top)
                if letter == "A" {
                    winsA += 1
                } else if letter == "B" {
                    winsB += 1
                }
            }
            return Series(
                seriesKey: key,
                leagueId: top.leagueId,
                leagueName: info.name.isEmpty ? top.leagueName : info.name,
                leagueTier: info.tier,
                tierLabel: tierLabel(info.tier),
                teamA: top.teamRadiant,
                teamB: top.teamDire,
                scoreA: winsA,
                scoreB: winsB,
                bestOf: top.seriesType == 2 ? 5 : (top.seriesType == 1 ? 3 : 1),
                games: list.map { g in
                    SeriesGame(matchId: g.matchId, startTime: g.startTime, duration: g.duration, winner: teamLetter(g, top: top))
                },
                lastTime: top.startTime
            )
        }
    }

    /// 一局的胜者是系列赛的 A 队还是 B 队（两边会换天辉 / 夜魇，所以按队名比）；认不出队伍时是空串
    private static func teamLetter(_ g: ProGame, top: ProGame) -> String {
        let winner = g.radiantWin ? g.teamRadiant : g.teamDire
        if !winner.name.isEmpty {
            if winner.name == top.teamRadiant.name { return "A" }
            if winner.name == top.teamDire.name { return "B" }
        }
        return ""
    }

    /// 有系列赛编号的用编号；没有的按"同一赛事 + 同一对阵（队名排序）+ 同一天"
    private static func seriesKey(of g: ProGame) -> String {
        if g.seriesId > 0 {
            return "s\(g.seriesId)"
        }
        let names = [g.teamRadiant.name, g.teamDire.name].sorted().joined(separator: "|")
        return "\(g.leagueId)|\(names)|\(floorDiv(g.startTime, 86400))"
    }

    /// 向下取整的除法（对应 JS 的 Math.floor(a / b)）
    private static func floorDiv(_ a: Int64, _ b: Int64) -> Int64 {
        let q = a / b
        return (a % b != 0 && (a < 0) != (b < 0)) ? q - 1 : q
    }

    /// 进行中的一场职业比赛
    private static func liveGame(_ g: [String: Any], finished: [ProGame], leagueOf: (String, String) -> LeagueRef) -> LiveGame {
        let info = leagueOf(text(field(g, "league_id")), "")
        var radiant: [Int] = []
        var dire: [Int] = []
        for p in (field(g, "players") as? [[String: Any]]) ?? [] {
            // team：0 = 天辉，1 = 夜魇
            if num(field(p, "team")) == 1 {
                dire.append(num(field(p, "hero_id")))
            } else {
                radiant.append(num(field(p, "hero_id")))
            }
        }
        let seriesId = num(field(g, "series_id"))
        let seriesType = num(field(g, "series_type"))
        let teamRadiant = teamOf(id: field(g, "team_id_radiant"), name: field(g, "team_name_radiant"))
        let teamDire = teamOf(id: field(g, "team_id_dire"), name: field(g, "team_name_dire"))
        // 系列赛大比分：同一系列里已经打完的各赢了几局
        var scoreRadiant = 0
        var scoreDire = 0
        if seriesId > 0 {
            for f in finished where f.seriesId == seriesId {
                let winner = f.radiantWin ? f.teamRadiant : f.teamDire
                if winner.name == teamRadiant.name {
                    scoreRadiant += 1
                } else if winner.name == teamDire.name {
                    scoreDire += 1
                }
            }
        }
        let nameRadiant = text(field(g, "team_name_radiant"))
        let nameDire = text(field(g, "team_name_dire"))
        return LiveGame(
            matchId: text(field(g, "match_id")),
            leagueId: text(field(g, "league_id")),
            leagueName: info.name,
            leagueTier: info.tier,
            tierLabel: tierLabel(info.tier),
            teamRadiant: teamRadiant,
            teamDire: teamDire,
            scoreRadiant: scoreRadiant,
            scoreDire: scoreDire,
            killsRadiant: num(field(g, "radiant_score")),
            killsDire: num(field(g, "dire_score")),
            seriesId: seriesId,
            bestOf: seriesType == 2 ? 5 : (seriesType == 1 ? 3 : 0),
            gameClock: max(0, num(field(g, "game_time"))),
            spectators: num(field(g, "spectators")),
            avgMmr: num(field(g, "average_mmr")),
            startedAt: num64(field(g, "activate_time")),
            heroes: LiveHeroes(radiant: radiant, dire: dire),
            streamKeyword: streamKeyword(leagueName: info.name, teamA: nameRadiant, teamB: nameDire)
        )
    }

    /// 一场已结束的职业比赛的归一化。
    /// /proMatches 用 radiant_name / dire_name（没有队伍时是 null），/leagues/{id}/matches 用 radiant_team_name，两种都认
    private static func normalizeGame(_ m: [String: Any]) -> ProGame {
        ProGame(
            matchId: text(field(m, "match_id")),
            startTime: num64(field(m, "start_time")),
            duration: num(field(m, "duration")),
            radiantWin: (field(m, "radiant_win") as? Bool) ?? false,
            teamRadiant: teamOf(
                id: field(m, "radiant_team_id") ?? field(m, "team_id_radiant"),
                name: field(m, "radiant_name") ?? field(m, "radiant_team_name") ?? field(m, "team_name_radiant")
            ),
            teamDire: teamOf(
                id: field(m, "dire_team_id") ?? field(m, "team_id_dire"),
                name: field(m, "dire_name") ?? field(m, "dire_team_name") ?? field(m, "team_name_dire")
            ),
            leagueId: leagueIdText(field(m, "leagueid") ?? field(m, "league_id")),
            leagueName: trimmed(field(m, "league_name")),
            seriesId: num(field(m, "series_id")),
            seriesType: num(field(m, "series_type"))
        )
    }

    /// 有队名的对局才进赛果榜
    private static func hasTeams(_ g: ProGame) -> Bool {
        !g.teamRadiant.name.isEmpty && !g.teamDire.name.isEmpty
    }

    /// 赛事编号：接口没给时记作 "0"
    private static func leagueIdText(_ v: Any?) -> String {
        guard let v = v else { return "0" }
        let s = text(v)
        return s.isEmpty ? "0" : s
    }

    /// 赛事名录（/leagues）：编号 → 名称 + 级别
    private static func leagueIndex(_ leagues: Any?) -> [String: LeagueRef] {
        var map: [String: LeagueRef] = [:]
        for league in (leagues as? [[String: Any]]) ?? [] {
            map[text(field(league, "leagueid"))] = LeagueRef(
                name: trimmed(field(league, "name")),
                tier: (field(league, "tier") as? String) ?? ""
            )
        }
        return map
    }

    /// 赛事名和级别：名录里有就用名录的，没有（或名录里没名字）用接口自带的赛事名
    private static func lookupLeague(_ leagueId: String, fallback: String, in index: [String: LeagueRef]) -> LeagueRef {
        // 对应服务端的 String(id || 0)：没有编号时按 "0" 查
        let known = index[leagueId.isEmpty ? "0" : leagueId]
        if let known = known, !known.name.isEmpty {
            return known
        }
        return LeagueRef(
            name: fallback.trimmingCharacters(in: .whitespacesAndNewlines),
            tier: known?.tier ?? ""
        )
    }

    /// 按 key 从大到小排；key 相同的保持原来的先后顺序（和服务端 JS 的稳定排序结果一致）
    private static func sortedDesc<T>(_ items: [T], _ key: (T) -> Int64) -> [T] {
        let keyed: [(index: Int, key: Int64, item: T)] = items.enumerated().map { pair in
            (index: pair.offset, key: key(pair.element), item: pair.element)
        }
        return keyed.sorted { a, b in
            if a.key != b.key { return a.key > b.key }
            return a.index < b.index
        }.map { $0.item }
    }

    // MARK: - 小工具（对应服务端的 num() / String(x || '')）

    /// JSON 里的一个字段：null 和缺字段都算没有（对应 JS 的 ?? 只跳过 null / undefined）
    private static func field(_ obj: [String: Any], _ key: String) -> Any? {
        guard let v = obj[key], !(v is NSNull) else { return nil }
        return v
    }

    /// 数字 / 数字字符串 → 整数，其余（null、缺字段、不是数字）→ 0
    private static func num(_ v: Any?) -> Int {
        if let n = v as? NSNumber { return n.intValue }
        if let s = v as? String { return Int(s.trimmingCharacters(in: .whitespacesAndNewlines)) ?? 0 }
        return 0
    }

    private static func num64(_ v: Any?) -> Int64 {
        if let n = v as? NSNumber { return n.int64Value }
        if let s = v as? String { return Int64(s.trimmingCharacters(in: .whitespacesAndNewlines)) ?? 0 }
        return 0
    }

    /// 字符串原样；数字写成整数（JS 的 String(number)）；null / 缺字段 / 空串 → ""
    private static func text(_ v: Any?) -> String {
        if let s = v as? String { return s }
        if let n = v as? NSNumber { return String(n.int64Value) }
        return ""
    }

    private static func trimmed(_ v: Any?) -> String {
        text(v).trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /// JS 的"真值"判断（服务端用 `a || b` 在两个候选值里挑）
    private static func truthy(_ v: Any?) -> Bool {
        guard let v = v, !(v is NSNull) else { return false }
        if let s = v as? String { return !s.isEmpty }
        if let n = v as? NSNumber { return n.doubleValue != 0 }
        return true
    }

    /// 对应服务端的 teamOf()：队名去掉首尾空白，再算一个简称；没有队伍编号时记作 "0"
    private static func teamOf(id: Any?, name: Any?) -> EsportsTeam {
        let n = trimmed(name)
        let tid = text(id)
        return EsportsTeam(teamId: tid.isEmpty ? "0" : tid, name: n, short: shortName(n))
    }
}
