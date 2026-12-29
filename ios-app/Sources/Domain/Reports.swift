import Foundation

/*
 * 每周战报 + 迷乱奇境（活动模式）统计：都从 OpenDota 的对局列表算出来。规则和服务端的 reports.js 一致
 * （weekOf / summarizeWeek / buildWeeklyReport / buildEventReport / EXCLUDED_MODES / EVENT），四个端用同一套，
 * 纯函数、不碰网络（接口在 OpenDotaClient 里）。
 *
 * - 一周从周一 00:00（北京时间）开始；四个端都没有时区库，统一按 UTC+8 算（Date 只用来换算年月日）。
 * - 不计入战报的模式：教学 / 活动 / 技能征召 / 1v1 / 教练等。
 * - 迷乱奇境：OpenDota 把活动局记成 game_mode 19，只算活动开始时间之后的。
 */

/// 一场比赛所属的周（时间为 UTC 秒；start 是周一 00:00 北京时间，end 是周日 23:59:59）
struct WeekBucket {
    /// ISO 周：2026-W53
    let key: String
    let start: Int64
    let end: Int64
    /// 12.21 – 12.27（按北京时间写，不然周一 00:00 ~ 08:00 的比赛会显示成周日）
    let label: String
    /// 2026年12月（这一周的周四所在月份）
    let monthLabel: String
}

/// 战报里的一名英雄（英雄图 + 场次）
struct ReportHero: Identifiable {
    var id: Int { heroId }
    let heroId: Int
    let name: String
    let short: String
    let colorHex: UInt32
    let heroIconUrl: String
    let heroFallbackUrl: String
    var games: Int
    var wins: Int
    var winRate: Double

    init(heroId: Int, games: Int = 0, wins: Int = 0, winRate: Double = 0) {
        let meta = DotaMeta.getHero(heroId)
        self.heroId = meta.id
        name = meta.name
        short = meta.short
        colorHex = meta.colorHex
        heroIconUrl = DotaMeta.heroIconUrl(meta.id)
        heroFallbackUrl = DotaMeta.heroFallbackIconUrl(meta.id)
        self.games = games
        self.wins = wins
        self.winRate = winRate
    }
}

/// 段位变化历史里某个时间点的段位
struct ReportRankPoint {
    let rankTier: Int
    let rankShort: String
}

struct ReportLongestGame {
    let matchId: String
    let duration: Int
    let win: Bool
    let hero: ReportHero
}

/// 一周的战报
struct WeekSummary: Identifiable {
    var id: String { key }
    let key: String
    let start: Int64
    let end: Int64
    let label: String
    let monthLabel: String
    let games: Int
    let wins: Int
    let losses: Int
    let winRate: Double
    let rankedGames: Int
    let turboGames: Int
    let durationTotal: Int
    let avgDuration: Int
    let kills: Int
    let deaths: Int
    let assists: Int
    let kda: Double
    let bestWinStreak: Int
    let worstLoseStreak: Int
    let topHeroes: [ReportHero]
    let bestHero: ReportHero?
    let mostPlayedHero: ReportHero?
    let rankStart: ReportRankPoint?
    let rankEnd: ReportRankPoint?
    let rankDelta: Int?
    let longestGame: ReportLongestGame?
    /// 这一周还没过完
    var current: Bool = false
}

/// 每周战报：最近若干个有对局的周（新 → 旧）
struct WeeklyReport {
    static let timezone = "UTC+8（周一为一周的开始）"

    let accountId: String
    let weeks: [WeekSummary]
    let totalGames: Int
    let totalWins: Int
    let totalWinRate: Double
}

/// 战报页的一个月份分组（见 Reports.months）
struct MonthGroup: Identifiable {
    /// 同名月份不相邻时会有两组，id 带上第一周的 key 区分
    var id: String { "\(label)|\(weeks.first?.key ?? "")" }
    let label: String
    var weeks: [WeekSummary]
}

struct EventMatch: Identifiable {
    var id: String { matchId }
    let matchId: String
    let win: Bool
    let duration: Int
    let startTime: Int64
    let hero: ReportHero
}

/// 迷乱奇境：活动模式的场次 / 通关 / 连胜 / 常用英雄 / 最近比赛
struct EventReport {
    /// 这个账号的战报（玩家页的入口卡跳转时要用）
    let accountId: String
    let name: String
    let nameEn: String
    let since: Int64
    let games: Int
    let wins: Int
    let losses: Int
    let winRate: Double
    let avgDuration: Int
    let durationTotal: Int
    let bestWinStreak: Int
    let worstLoseStreak: Int
    let heroes: [ReportHero]
    let recent: [EventMatch]
}

enum Reports {
    /// 周一 00:00（北京时间）为一周的开始
    static let weekTzOffset: Int64 = 8 * 3600
    /// 不计入战报的模式：教学 / 活动 / 技能征召 / 1v1 / 教练等（game_mode 编号见 OpenDota constants/game_mode）
    static let excludedModes: Set<Int> = [6, 7, 9, 10, 11, 15, 18, 19, 20, 21, 25]
    /// 最近一次活动：OpenDota 把活动局记成 game_mode 19，只算这个开始时间之后的
    static let eventMode = 19
    static let eventName = "迷乱奇境"
    static let eventNameEn = "THE MIDWAY OF MADNESS"
    static let eventStart: Int64 = 1_795_507_200
    /// 最多列几个周
    static let maxWeeks = 8

    private static let daySec: Int64 = 86_400

    // MARK: - 周

    /// 一场比赛所属的周。
    ///
    /// 向量（和 unit-test-reports.mjs 一致）：
    /// - 2026-12-28 00:00 UTC（北京时间周一 08:00）→ 2026-W53，12.28 – 1.3，2026年12月
    /// - 2026-12-27 15:30 UTC（周日 23:30 北京）→ 还是 2026-W52，12.21 – 12.27
    /// - 2026-12-27 16:00 UTC（正好周一 00:00 北京）→ 2026-W53，start = 2026-12-27T16:00Z
    /// - 2027-01-01（周五）→ 2026-W53（按这一周周四所在的年份）
    static func weekOf(_ startTime: Int64) -> WeekBucket {
        let local = startTime + weekTzOffset
        let day = local >= 0 ? local / daySec : (local - (daySec - 1)) / daySec
        // 0 = 周一（1970-01-01 是周四）
        let dow = (day + 3) % 7
        let start = (day - dow) * daySec - weekTzOffset
        let end = start + 7 * daySec - 1
        // 标签按北京时间写；start + 8h 正好是周一 00:00，是 86400 的整数倍
        let mondayDay = (start + weekTzOffset) / daySec
        let sundayDay = (end + weekTzOffset) / daySec
        let d = utcDate(mondayDay)
        let e = utcDate(sundayDay)
        // ISO 周号：按这一周周四所在的年份；第 1 周是包含 1 月 4 日的那一周
        let thursdayDay = mondayDay + 3
        let thursday = utcDate(thursdayDay)
        let year = thursday.year
        let jan1 = dayIndex(year: year, month: 1, day: 1)
        let jan1IsoDow = Int((jan1 + 3) % 7) + 1   // 周一 = 1 … 周日 = 7
        let week1Thursday = jan1 + Int64(jan1IsoDow <= 4 ? 4 - jan1IsoDow : 11 - jan1IsoDow)
        let weekNo = Int((thursdayDay - week1Thursday) / 7) + 1
        return WeekBucket(
            key: "\(year)-W\(weekNo < 10 ? "0\(weekNo)" : String(weekNo))",
            start: start,
            end: end,
            label: "\(d.month).\(d.day) – \(e.month).\(e.day)",
            monthLabel: "\(year)年\(thursday.month)月"
        )
    }

    /// UTC 的"第几天"（1970-01-01 = 0）→ 年月日
    private static func utcDate(_ dayIndex: Int64) -> (year: Int, month: Int, day: Int) {
        let comps = utcCalendar.dateComponents([.year, .month, .day], from: Date(timeIntervalSince1970: TimeInterval(dayIndex * daySec)))
        return (comps.year ?? 1970, comps.month ?? 1, comps.day ?? 1)
    }

    /// 年月日 → UTC 的第几天
    private static func dayIndex(year: Int, month: Int, day: Int) -> Int64 {
        let date = utcCalendar.date(from: DateComponents(year: year, month: month, day: day)) ?? Date(timeIntervalSince1970: 0)
        return Int64(date.timeIntervalSince1970 / TimeInterval(daySec))
    }

    private static let utcCalendar: Calendar = {
        var c = Calendar(identifier: .gregorian)
        c.timeZone = TimeZone(identifier: "UTC") ?? TimeZone(secondsFromGMT: 0)!
        return c
    }()

    // MARK: - 一周的战报

    /// 这一场是不是赢了：天辉（player_slot < 128）看 radiant_win，夜魇取反。
    /// 服务端写成 `(slot < 128) === Boolean(radiant_win)`（两个布尔相等），不能写成 `&&`——那样夜魇赢的局也会算输。
    /// 向量：slot 0 + radiant_win true → 胜；slot 128 + radiant_win true → 负；slot 132 + radiant_win false → 胜；slot 3 + radiant_win false → 负
    private static func won(_ m: [String: Any]) -> Bool {
        (num(m["player_slot"]) < 128) == boolValue(m["radiant_win"])
    }

    private static func isRanked(_ m: [String: Any]) -> Bool {
        let lobby = num(m["lobby_type"])
        return lobby == 5 || lobby == 6 || lobby == 7
    }

    private static func isTurbo(_ m: [String: Any]) -> Bool {
        num(m["game_mode"]) == 23
    }

    /// 每个英雄的场次 / 胜场（按第一次出现的顺序）
    private static func heroAgg(_ matches: [[String: Any]]) -> [ReportHero] {
        var order: [Int] = []
        var games: [Int: Int] = [:]
        var wins: [Int: Int] = [:]
        for m in matches {
            let id = num(m["hero_id"])
            guard id != 0 else { continue }
            if games[id] == nil {
                order.append(id)
                games[id] = 0
                wins[id] = 0
            }
            games[id]! += 1
            if won(m) { wins[id]! += 1 }
        }
        return order.map { id in
            let g = games[id] ?? 0
            let w = wins[id] ?? 0
            return ReportHero(heroId: id, games: g, wins: w, winRate: r1(Double(w) / Double(g) * 100))
        }
    }

    /// 最长连胜 / 连败：按时间顺序，赢了 +1、输了 −1
    private static func streaks(_ matchesAsc: [[String: Any]]) -> (best: Int, worst: Int) {
        var best = 0
        var worst = 0
        var cur = 0
        for m in matchesAsc {
            cur = won(m) ? max(1, cur + 1) : min(-1, cur - 1)
            best = max(best, cur)
            worst = min(worst, cur)
        }
        return (best, -worst)
    }

    /// 段位变化历史里，某个时间点（UTC 秒）之前的最新段位；没有返回 nil
    static func rankAt(_ ratings: [[String: Any]], _ timeSec: Int64) -> ReportRankPoint? {
        var hit: (t: Int64, tier: Int)? = nil
        for r in ratings {
            guard let t = RankTrendBuilder.parseTime(r["time"]), t <= timeSec else { continue }
            if let h = hit, h.t >= t { continue }
            hit = (t, num(r["rank_tier"]))
        }
        guard let h = hit else { return nil }
        return ReportRankPoint(rankTier: h.tier, rankShort: DotaMeta.decodeRankTier(h.tier).rankShort)
    }

    /// 把一周的对局（任意顺序）整理成战报
    ///
    /// 向量（unit-test-reports.mjs：7 场 4 胜 3 负）→ 胜率 57.1、天梯 6 场、加速 1 场、KDA 4.95、连胜 2 / 连败 2、
    /// 英雄池 1(3 场) / 106(2 场) / 74(2 场)、最佳英雄 106、段位 73 → 74（+1）、最长一场 3600 秒
    static func summarizeWeek(_ week: WeekBucket, matches: [[String: Any]], ratings: [[String: Any]]) -> WeekSummary {
        let asc = stableSorted(matches) { num64($0["start_time"]) < num64($1["start_time"]) }
        let games = asc.count
        let wins = asc.filter(won).count
        let heroes = stableSorted(heroAgg(asc)) { a, b in
            if a.games != b.games { return a.games > b.games }
            return a.wins > b.wins
        }
        var durationTotal = 0
        var kills = 0
        var deaths = 0
        var assists = 0
        for m in asc {
            durationTotal += num(m["duration"])
            kills += num(m["kills"])
            deaths += num(m["deaths"])
            assists += num(m["assists"])
        }
        let st = streaks(asc)
        let bestHero = stableSorted(heroes.filter { $0.wins > 0 }) { a, b in
            if a.wins != b.wins { return a.wins > b.wins }
            return a.games < b.games
        }.first
        let rankStart = rankAt(ratings, week.start)
        let rankEnd = rankAt(ratings, week.end)
        var rankDelta: Int? = nil
        if let rs = rankStart, let re = rankEnd { rankDelta = re.rankTier - rs.rankTier }
        // 最长的一场：时长严格更长的才替换（一样的保留先打的那场）
        var longest: [String: Any]? = nil
        for m in asc {
            if let cur = longest, num(cur["duration"]) >= num(m["duration"]) { continue }
            longest = m
        }
        return WeekSummary(
            key: week.key,
            start: week.start,
            end: week.end,
            label: week.label,
            monthLabel: week.monthLabel,
            games: games,
            wins: wins,
            losses: games - wins,
            winRate: games > 0 ? r1(Double(wins) / Double(games) * 100) : 0,
            rankedGames: asc.filter(isRanked).count,
            turboGames: asc.filter(isTurbo).count,
            durationTotal: durationTotal,
            avgDuration: games > 0 ? Int(jsRound(Double(durationTotal) / Double(games))) : 0,
            kills: kills,
            deaths: deaths,
            assists: assists,
            kda: jsRound(Double(kills + assists) / Double(max(1, deaths)) * 100) / 100,
            bestWinStreak: st.best,
            worstLoseStreak: st.worst,
            topHeroes: Array(heroes.prefix(3)),
            bestHero: bestHero,
            mostPlayedHero: heroes.first,
            rankStart: rankStart,
            rankEnd: rankEnd,
            rankDelta: rankDelta,
            longestGame: longest.map { m in
                ReportLongestGame(matchId: matchIdText(m["match_id"]), duration: num(m["duration"]), win: won(m), hero: ReportHero(heroId: num(m["hero_id"])))
            }
        )
    }

    /// 每周战报：最近 500 场按周一（北京时间）分桶，最近 maxWeeks 个有对局的周（新 → 旧）。
    /// matches 是 /players/{id}/matches?limit=500，ratings 是 /players/{id}/ratings（拿不到按空算）
    static func buildWeeklyReport(accountId: String, matches: [[String: Any]]?, ratings: [[String: Any]]?, nowSec: Int64 = Int64(Date().timeIntervalSince1970), maxWeeks: Int = Reports.maxWeeks) -> WeeklyReport? {
        guard let list = matches else { return nil }
        var order: [String] = []
        var weeksByKey: [String: WeekBucket] = [:]
        var buckets: [String: [[String: Any]]] = [:]
        for m in list {
            if excludedModes.contains(num(m["game_mode"])) { continue }
            let w = weekOf(num64(m["start_time"]))
            if buckets[w.key] == nil {
                order.append(w.key)
                weeksByKey[w.key] = w
                buckets[w.key] = []
            }
            buckets[w.key]?.append(m)
        }
        let sorted = order.map { key -> (week: WeekBucket, matches: [[String: Any]]) in
            (weeksByKey[key]!, buckets[key] ?? [])
        }.sorted { $0.week.start > $1.week.start }
        let weeks: [WeekSummary] = sorted.prefix(maxWeeks).map { b in
            var s = summarizeWeek(b.week, matches: b.matches, ratings: ratings ?? [])
            s.current = b.week.end >= nowSec
            return s
        }
        let totalGames = weeks.reduce(0) { $0 + $1.games }
        let totalWins = weeks.reduce(0) { $0 + $1.wins }
        return WeeklyReport(
            accountId: accountId,
            weeks: weeks,
            totalGames: totalGames,
            totalWins: totalWins,
            totalWinRate: totalGames > 0 ? r1(Double(totalWins) / Double(totalGames) * 100) : 0
        )
    }

    /// 迷乱奇境：活动模式（game_mode 19）的场次 / 通关 / 连胜 / 常用英雄 / 最近比赛。
    /// rows 是 /players/{id}/matches?game_mode=19&limit=100&significant=0，只算活动开始之后的
    static func buildEventReport(accountId: String, rows: [[String: Any]]?) -> EventReport? {
        guard let list = rows else { return nil }
        let matches = list.filter { num64($0["start_time"]) >= eventStart }
        let summary = summarizeWeek(WeekBucket(key: eventName, start: 0, end: 0, label: "", monthLabel: ""), matches: matches, ratings: [])
        let recent = stableSorted(matches) { num64($0["start_time"]) > num64($1["start_time"]) }
            .prefix(10)
            .map { m in
                EventMatch(matchId: matchIdText(m["match_id"]), win: won(m), duration: num(m["duration"]), startTime: num64(m["start_time"]), hero: ReportHero(heroId: num(m["hero_id"])))
            }
        return EventReport(
            accountId: accountId,
            name: eventName,
            nameEn: eventNameEn,
            since: eventStart,
            games: summary.games,
            wins: summary.wins,
            losses: summary.losses,
            winRate: summary.winRate,
            avgDuration: summary.avgDuration,
            durationTotal: summary.durationTotal,
            bestWinStreak: summary.bestWinStreak,
            worstLoseStreak: summary.worstLoseStreak,
            heroes: summary.topHeroes,
            recent: recent
        )
    }

    // MARK: - 格式

    /// 秒 → "18 小时 17 分" / "42 分钟"（网页的 fmtHours）。
    /// 向量：66420 → "18 小时 17 分"；2520 → "42 分钟"；0 → "0 分钟"
    static func fmtHours(_ sec: Int) -> String {
        let s = max(0, sec)
        let h = s / 3600
        let m = (s % 3600) / 60
        return h > 0 ? "\(h) 小时 \(m) 分" : "\(m) 分钟"
    }

    /// 秒 → "1:15:00" / "34:17"（网页的 fmtClock；DotaMeta.formatDuration 只给"分:秒"，超过一小时会写成 75:00）。
    /// 向量：4500 → "1:15:00"；2057 → "34:17"；59 → "0:59"
    static func fmtClock(_ sec: Int) -> String {
        let s = max(0, sec)
        let h = s / 3600
        let m = (s % 3600) / 60
        let r = s % 60
        return h > 0 ? String(format: "%d:%02d:%02d", h, m, r) : String(format: "%d:%02d", m, r)
    }

    /// 对局时间 → "12月28日"（按本机时区，和网页的 fmtDate 一致）
    static func fmtDate(_ unixSec: Int64) -> String {
        let comps = Calendar.current.dateComponents([.month, .day], from: Date(timeIntervalSince1970: TimeInterval(unixSec)))
        return "\(comps.month ?? 0)月\(comps.day ?? 0)日"
    }

    // MARK: - 页面整理

    /// 战报页按月份分组：weeks 已经是"新 → 旧"，连续的同名月份并成一组（跨月的周各归各的月份，不合并同名但不相邻的组）。
    /// 向量：[2026年12月, 2026年12月, 2026年11月, 2026年12月] → 3 组，各组 2 / 1 / 1 周
    static func months(_ weeks: [WeekSummary]) -> [MonthGroup] {
        var out: [MonthGroup] = []
        for w in weeks {
            if let last = out.indices.last, out[last].label == w.monthLabel {
                out[last].weeks.append(w)
            } else {
                out.append(MonthGroup(label: w.monthLabel, weeks: [w]))
            }
        }
        return out
    }

    /// 段位变化的标记："段位 +3 星"（绿）/ "段位 -2 星"（红）/ "段位不变"（灰）；没有段位记录时没有标记
    static func rankDeltaTag(_ delta: Int?) -> (text: String, tone: String)? {
        guard let delta = delta else { return nil }
        if delta == 0 { return ("段位不变", "gray") }
        return ("段位 \(delta > 0 ? "+" : "")\(delta) 星", delta > 0 ? "green" : "red")
    }

    // MARK: - 小工具

    private static func r1(_ n: Double) -> Double { jsRound(n * 10) / 10 }

    /// 稳定排序：相等时保持原来的先后顺序（JS 的稳定排序结果一致）
    private static func stableSorted<T>(_ items: [T], by less: (T, T) -> Bool) -> [T] {
        items.enumerated().sorted { a, b in
            if less(a.element, b.element) { return true }
            if less(b.element, a.element) { return false }
            return a.offset < b.offset
        }.map { $0.element }
    }

    private static func matchIdText(_ v: Any?) -> String {
        if let s = v as? String { return s }
        if let n = v as? NSNumber { return Double(n.int64Value) == n.doubleValue ? String(n.int64Value) : String(n.doubleValue) }
        return ""
    }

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

    /// JS 的"真值"（服务端用 Boolean(radiant_win)）
    private static func boolValue(_ v: Any?) -> Bool {
        guard let v = v, !(v is NSNull) else { return false }
        if let s = v as? String { return !s.isEmpty }
        if let n = v as? NSNumber { return n.boolValue }
        return true
    }
}
