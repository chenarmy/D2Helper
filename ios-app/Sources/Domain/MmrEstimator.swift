import Foundation

/**
 * 天梯分的自动估算（OpenDota 不再提供真实天梯分，所以也不需要手动记录）。
 *
 * 1. 先按当前段位确定固定参考区间：先锋~万古 每颗星 154 分，超凡入圣 每颗星 200 分（4620~5620），冠绝 5620+；
 * 2. 每场天梯胜负按 ±25 分（指数衰减，越近权重越高）即时反映到估算分上，刚打完还没解析的对局也会立刻生效；
 * 3. 结合最近天梯对局的 average_rank 做轻量锚定，并将结果约束在当前星的区间内，既随胜负变化又不脱离段位参考；
 * 4. 冠绝有排行榜名次时按名次估算，无名次冠绝同样响应近期胜负（5620~6800）。
 *
 * 与服务端的 estimateMmr、Android 的 MmrEstimator 是同一套算法，三端的数字保持一致。
 */
enum MmrEstimator {
    static let sourceLeaderboard = "leaderboard"
    static let sourceMatches = "matches"
    static let sourceRank = "rank"
    static let sourceNone = "none"

    /// 默认每颗星跨度（超凡入圣为 200，见 DotaMeta.starSpan）
    static let starSpan = 154.0
    /// 每场天梯胜负的标准分值变动
    static let stepPerMatch = 25.0
    /// 胜负指数衰减系数（越近越接近 ±25，消除窗口滑出时的跳变）
    static let outcomeDecay = 0.85
    /// 参与胜负估算的最多最近场次
    static let outcomeWindow = 20
    /// 参考最近多少场天梯对局的 average_rank
    static let sampleSize = 10
    /// average_rank 权重半衰期
    private static let halfLife = 5.0
    /// average_rank 对星内位置的轻量锚定权重
    private static let lobbyWeight = 0.6
    /// 净胜负展示窗口（近 10 场 (胜 - 负) × 25）
    static let recentDeltaWindow = 10

    /// 一场天梯对局的估算样本：胜负 + 可选的对局平均段位
    struct MatchSample: Equatable {
        let win: Bool?
        let averageRank: Int?
    }

    /// source：leaderboard / matches / rank / none，含义见类注释
    struct Estimate: Equatable {
        let mmr: Int?
        let source: String
        let sample: Int
        let recentDelta: Int?
        let refRange: String
    }

    /// 天梯分在页面上的显示形式：估算值前面加 ≈，未定级时显示 --
    static func text(_ mmr: Int?) -> String {
        mmr.map { "≈\($0)" } ?? "--"
    }

    /// 一个（可以带小数的）段位编号对应的参考分：整数编号就是 decodeRankTier 的星中点，
    /// 小数部分按比例在星内移动。冠绝没有星的划分，不做小数修正。
    static func mmrOfTier(_ tierNumber: Double) -> Int? {
        // 段位编号最大是80多（冠绝），超出这个范围的数不可能是段位
        guard tierNumber.isFinite, tierNumber >= 10, tierNumber < 100 else { return nil }
        let whole = Int(floor(tierNumber))
        guard let base = DotaMeta.decodeRankTier(whole).estimatedMmr else { return nil }
        let major = whole / 10
        if major >= 8 { return base }
        let span = Double(DotaMeta.starSpan(major: major))
        return Int((Double(base) + (tierNumber - Double(whole)) * span).rounded())
    }

    /// rankedMatches：最近的天梯对局样本（越近越靠前），包含胜负和可选的 average_rank。
    static func estimate(rankTier: Int?, leaderboardRank: Int?, rankedMatches: [MatchSample]) -> Estimate {
        let tier = max(rankTier ?? 0, 0)
        let refRange = DotaMeta.rankRangeText(tier)
        guard let base = DotaMeta.decodeRankTier(tier, leaderboardRank: leaderboardRank).estimatedMmr else {
            return Estimate(mmr: nil, source: sourceNone, sample: 0, recentDelta: nil, refRange: "")
        }

        let outcomes = rankedMatches.compactMap(\.win).prefix(outcomeWindow)
        let recent10 = outcomes.prefix(recentDeltaWindow)
        let recentDelta: Int? = recent10.isEmpty ? nil : recent10.reduce(0) { $0 + ($1 ? Int(stepPerMatch) : -Int(stepPerMatch)) }

        var winDelta = 0.0
        for (k, win) in outcomes.enumerated() {
            winDelta += (win ? 1.0 : -1.0) * stepPerMatch * pow(outcomeDecay, Double(k))
        }

        let major = tier / 10
        if major == 8 {
            if let lb = leaderboardRank, lb > 0 {
                return Estimate(mmr: base, source: sourceLeaderboard, sample: 0, recentDelta: recentDelta, refRange: refRange)
            }
            guard !outcomes.isEmpty else {
                return Estimate(mmr: base, source: sourceRank, sample: 0, recentDelta: nil, refRange: refRange)
            }
            let est = min(6800, max(5620, Int((Double(base) + winDelta).rounded())))
            return Estimate(mmr: est, source: sourceMatches, sample: outcomes.count, recentDelta: recentDelta, refRange: refRange)
        }

        let avgSamples = rankedMatches.compactMap(\.averageRank).filter { $0 >= 10 }.prefix(sampleSize)
        if outcomes.isEmpty && avgSamples.isEmpty {
            return Estimate(mmr: base, source: sourceRank, sample: 0, recentDelta: nil, refRange: refRange)
        }

        let span = DotaMeta.starSpan(major: major)
        let floorMmr = base - span / 2
        let ceilMmr = floorMmr + span

        var lobbyShift = 0.0
        if !avgSamples.isEmpty {
            var weightSum = 0.0
            var weighted = 0.0
            for (k, value) in avgSamples.enumerated() {
                let w = pow(0.5, Double(k) / halfLife)
                weightSum += w
                weighted += Double(value) * w
            }
            lobbyShift = min(0.35, max(-0.35, weighted / weightSum - Double(tier))) * Double(span) * lobbyWeight
        }

        let raw = Int((Double(base) + lobbyShift + winDelta).rounded())
        let clamped = min(ceilMmr - 1, max(floorMmr, raw))
        return Estimate(
            mmr: clamped,
            source: sourceMatches,
            sample: outcomes.isEmpty ? avgSamples.count : outcomes.count,
            recentDelta: recentDelta,
            refRange: refRange
        )
    }

    /// 兼容仅传入 average_rank 数组的旧签名
    static func estimate(rankTier: Int?, leaderboardRank: Int?, rankedAvgRanks: [Int?]) -> Estimate {
        estimate(
            rankTier: rankTier,
            leaderboardRank: leaderboardRank,
            rankedMatches: rankedAvgRanks.map { MatchSample(win: nil, averageRank: $0) }
        )
    }
}
