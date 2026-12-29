import Foundation

/// 段位走势的一个点。mmr 只在 OpenDota 记录到真实天梯分时才有
struct RankTrendPoint {
    let time: Int64
    let rankTier: Int
    let rankShort: String
    let estimatedMmr: Int
    let mmr: Int?
}

/// 段位 / 天梯分走势。source：history = 段位升降记录（每次变化一个点，可能补一个"段位未变"的末点）；matches = 按对局平均段位估算；none = 没有可用数据
struct RankTrend {
    static let sourceHistory = "history"
    static let sourceMatches = "matches"
    static let sourceNone = "none"

    let source: String
    let points: [RankTrendPoint]
    /// history 时 = 段位变化的次数（points 的最后一个可能是补的"段位未变"点）
    var changes: Int = 0

    var hasData: Bool { points.count >= 2 }
}

/**
 * 段位 / 天梯分走势的两种来源（按可靠程度）：
 *
 * 1. `/players/{id}/ratings`：段位变化历史，只有部分玩家有；
 * 2. 天梯对局列表里的 `average_rank`（对局平均段位）。匹配按分数排队，平均段位接近玩家当时的段位；
 *    同一天的多场取平均（保留小数：一天里打了多场时，平均值能反映出在这颗星里的位置），时间记当天最早的一场。
 *
 * 注意：对局详情里玩家的 `rank_tier` 是"当前"段位而不是当时的快照，不能用来还原历史。
 */
enum RankTrendBuilder {
    private static let daySec: Int64 = 86_400
    private static let minPoints = 2

    /// ratings 的 time 是 ISO-8601 字符串（2025-12-07T06:17:44.920Z）；个别情况下是秒数。
    /// 每周战报取某个时间点的段位（Reports.rankAt）也用它
    static func parseTime(_ raw: Any?) -> Int64? {
        guard let s = raw as? String else {
            if let n = raw as? NSNumber { return n.int64Value }
            return nil
        }
        let trimmed = s.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        // 去掉毫秒，ISO8601DateFormatter 默认不带小数秒
        let normalized = trimmed.replacingOccurrences(of: "\\.\\d+", with: "", options: .regularExpression)
        if let date = formatter.date(from: normalized) { return Int64(date.timeIntervalSince1970) }
        return Int64(trimmed)
    }

    private static let formatter: ISO8601DateFormatter = {
        let f = ISO8601DateFormatter()
        f.formatOptions = [.withInternetDateTime]
        return f
    }()

    /// tierNumber 可以带小数（对局平均段位）：rankTier 取整，estimatedMmr 按小数部分在星内取位置（见 MmrEstimator.mmrOfTier）
    private static func point(_ tierNumber: Double, _ time: Int64) -> RankTrendPoint? {
        guard tierNumber.isFinite, tierNumber >= 10, tierNumber < 100, time > 0 else { return nil }
        let rankTier = Int(tierNumber.rounded())
        let rank = DotaMeta.decodeRankTier(rankTier)
        return RankTrendPoint(time: time, rankTier: rankTier, rankShort: rank.rankShort, estimatedMmr: MmrEstimator.mmrOfTier(tierNumber) ?? 0, mmr: nil)
    }

    private static func intVal(_ any: Any?) -> Int? {
        if let v = any as? Int { return v }
        if let v = any as? NSNumber { return v.intValue }
        if let s = any as? String { return Int(s) }
        return nil
    }

    /// 来源 1：段位变化历史。老数据里带真实天梯分时一并保留
    static func fromRatings(_ ratings: [[String: Any]]?) -> [RankTrendPoint] {
        guard let ratings = ratings else { return [] }
        return ratings.compactMap { o -> RankTrendPoint? in
            guard let time = parseTime(o["time"]),
                  var p = point(Double(intVal(o["rank_tier"]) ?? 0), time) else { return nil }
            let real = intVal(o["solo_competitive_rank"]) ?? intVal(o["competitive_rank"]) ?? 0
            if real > 0 { p = RankTrendPoint(time: p.time, rankTier: p.rankTier, rankShort: p.rankShort, estimatedMmr: p.estimatedMmr, mmr: real) }
            return p
        }
        .sorted { $0.time < $1.time }
    }

    /// 来源 2：天梯对局的平均段位，按天归并
    static func fromMatches(_ matches: [[String: Any]]?) -> [RankTrendPoint] {
        guard let matches = matches else { return [] }
        struct DayAggregate {
            var sum = 0
            var count = 0
            var earliest: Int64 = 0
        }
        var byDay: [Int64: DayAggregate] = [:]
        for o in matches {
            guard let tier = intVal(o["average_rank"]), tier >= 10,
                  let rawTime = o["start_time"] as? NSNumber else { continue }
            let time = rawTime.int64Value
            guard time > 0 else { continue }
            let day = time / daySec
            if var cur = byDay[day] {
                cur.sum += tier
                cur.count += 1
                cur.earliest = min(cur.earliest, time)
                byDay[day] = cur
            } else {
                byDay[day] = DayAggregate(sum: tier, count: 1, earliest: time)
            }
        }
        return byDay.values.compactMap { agg -> RankTrendPoint? in
            point(Double(agg.sum) / Double(agg.count), agg.earliest)
        }
        .sorted { $0.time < $1.time }
    }

    /// 段位变化历史只在升星 / 掉星时记一条。最近一次变化之后如果还在打天梯，补一个点（时间 = 最近一场天梯对局，段位不变），
    /// 折线一直画到最近，而不是停在最后一次变化的那天。
    static func withUnchangedTail(_ points: [RankTrendPoint], _ matches: [[String: Any]]?) -> [RankTrendPoint] {
        guard let last = points.last else { return points }
        var lastMatchTime: Int64 = 0
        for o in matches ?? [] {
            if let t = o["start_time"] as? NSNumber, t.int64Value > lastMatchTime { lastMatchTime = t.int64Value }
        }
        // 变化当天晚些时候还在打：不需要补点（图本来就算到了那天）
        guard lastMatchTime >= last.time + daySec else { return points }
        return points + [RankTrendPoint(time: lastMatchTime, rankTier: last.rankTier, rankShort: last.rankShort, estimatedMmr: last.estimatedMmr, mmr: last.mmr)]
    }

    /// 组合两种来源：至少 2 个点才画得出来。history 时 changes = 段位变化的次数（points 的最后一个可能是补的"段位未变"点）
    static func build(ratings: [[String: Any]]?, matches: [[String: Any]]?) -> RankTrend {
        let fromRatings = self.fromRatings(ratings)
        if fromRatings.count >= minPoints { return RankTrend(source: RankTrend.sourceHistory, points: withUnchangedTail(fromRatings, matches), changes: fromRatings.count) }
        let fromMatches = self.fromMatches(matches)
        if fromMatches.count >= minPoints { return RankTrend(source: RankTrend.sourceMatches, points: fromMatches) }
        return RankTrend(source: RankTrend.sourceNone, points: [])
    }
}
