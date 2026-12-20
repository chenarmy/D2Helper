import Foundation

/**
 * 天梯分的自动估算（OpenDota 不再提供真实天梯分，所以也不需要手动记录）。
 *
 * 1. 以当前段位为准绳：每颗星对应 154 分，段位只能把分数限定在一颗星的范围内；
 * 2. 用最近天梯对局的"对局平均段位"（average_rank：10 名玩家段位编号的平均值）修正在这颗星里的位置。
 *    匹配按分数排队，对局平均段位比本颗星高，说明分数靠星的上沿。越近的场权重越大，段位刚变化时估算能更快跟上；
 * 3. 冠绝（Immortal）没有星的划分：有排行榜名次时按名次估算，否则沿用固定值。
 *
 * 与服务端的 estimateMmr、Android 的 MmrEstimator 是同一套算法，三端的数字保持一致。
 */
enum MmrEstimator {
    static let sourceLeaderboard = "leaderboard"
    static let sourceMatches = "matches"
    static let sourceRank = "rank"
    static let sourceNone = "none"

    /// 一颗星对应的分数范围
    static let starSpan = 154.0
    /// 参考最近多少场天梯对局
    static let sampleSize = 10
    /// 越近的场权重越大：每 5 场权重减半
    private static let halfLife = 5.0

    /// source：leaderboard / matches / rank / none，含义见类注释
    struct Estimate: Equatable {
        let mmr: Int?
        let source: String
        let sample: Int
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
        if whole / 10 >= 8 { return base }
        return Int((Double(base) + (tierNumber - Double(whole)) * starSpan).rounded())
    }

    /// rankedAvgRanks：最近的天梯对局（越近越靠前）的 average_rank，最多参考最近 sampleSize 场。
    /// 没有可用的对局时只按段位取星的中点。
    static func estimate(rankTier: Int?, leaderboardRank: Int?, rankedAvgRanks: [Int?]) -> Estimate {
        let tier = max(rankTier ?? 0, 0)
        guard let base = DotaMeta.decodeRankTier(tier, leaderboardRank: leaderboardRank).estimatedMmr else {
            return Estimate(mmr: nil, source: sourceNone, sample: 0)
        }
        if tier / 10 == 8 {
            let hasRank = (leaderboardRank ?? 0) > 0
            return Estimate(mmr: base, source: hasRank ? sourceLeaderboard : sourceRank, sample: 0)
        }
        let samples = rankedAvgRanks.compactMap { $0 }.filter { $0 >= 10 }.prefix(sampleSize)
        guard !samples.isEmpty else { return Estimate(mmr: base, source: sourceRank, sample: 0) }
        var weightSum = 0.0
        var weighted = 0.0
        for (k, value) in samples.enumerated() {
            let w = pow(0.5, Double(k) / halfLife)
            weightSum += w
            weighted += Double(value) * w
        }
        // 对局平均段位等于本颗星（比如 74）时取星的中点；每高出 0.1 星上移约 15 分。限制在本颗星内
        let shift = min(0.5, max(-0.45, weighted / weightSum - Double(tier))) * starSpan
        return Estimate(mmr: Int((Double(base) + shift).rounded()), source: sourceMatches, sample: samples.count)
    }
}
