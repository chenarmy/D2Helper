import Foundation

/// 物品库列表里的胜率：OpenDota 的 itemTimings 要一件物品请求一次，列表里有两百多件，不能一口气全取。
/// 列表里每出现一件就登记一件，按先后一件一件取（客户端在每次真发请求后留 1.2 秒，别占满 OpenDota 每分钟 60 次的额度），
/// 一次最多取 limit 件；没取到之前界面显示 "--"。取过的结果客户端有磁盘缓存（1 天），下次打开直接命中、不占名额。
@MainActor
final class ItemRateLoader: ObservableObject {
    @Published private(set) var rates: [Int: ItemLibrary.Rate] = [:]

    /// 取一件物品的胜率（OpenDotaClient.loadItemRate，页面在 task 里接上）。列表里的卡片可能比页面的 task 先出现，
    /// 所以接上之前只排队、不开始取
    var fetch: ((Int) async -> ItemLibrary.Rate?)? = nil {
        didSet { startIfNeeded() }
    }

    private let limit: Int
    private var requested: Set<Int> = []
    private var queue: [Int] = []
    private var running = false

    init(limit: Int = ItemLibrary.maxRateItems) {
        self.limit = limit
    }

    /// 登记一件物品（同一件只登记一次；超过上限的忽略）。消耗品不会出现在出装统计里，不登记
    func request(_ info: ItemInfo.Info) {
        guard !requested.contains(info.id), requested.count < limit, ItemLibrary.canHaveRate(info) else { return }
        requested.insert(info.id)
        queue.append(info.id)
        startIfNeeded()
    }

    private func startIfNeeded() {
        guard fetch != nil, !running, !queue.isEmpty else { return }
        running = true
        Task { await run() }
    }

    private func run() async {
        while !queue.isEmpty {
            let id = queue.removeFirst()
            if let rate = await fetch?(id) {
                rates[id] = rate
            }
        }
        running = false
    }
}
