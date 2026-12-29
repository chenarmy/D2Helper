import Foundation

/// 物品资料库的整理（纯函数）：内置的物品表（ItemInfo）分组、出装时段统计 → 胜率、补丁改动。规则和服务端的 itemInfo.js 一致
enum ItemLibrary {
    /// 一行属性：名称 + 各等级的值（已经写成界面上的样子）
    struct Value {
        let header: String
        let values: [String]
    }

    struct Section: Identifiable {
        var id: String { key }
        let key: String
        let label: String
        let items: [ItemInfo.Info]
    }

    struct Group: Identifiable {
        var id: String { key }
        let key: String
        let label: String
        let sections: [Section]
    }

    /// 一件物品的胜率样本：OpenDota itemTimings 各行 games / wins 加总（只覆盖会"做出来"的装备；消耗品没有样本 → nil）
    struct Rate: Equatable {
        let games: Int
        let winRate: Double
    }

    /// 这件物品在一个补丁里的改动
    struct ChangePatch: Identifiable {
        var id: String { version }
        let version: String
        let date: String
        let notes: [String]
    }

    /// 列表的三个页签：basic（消耗品 / 基础配件 / 神秘商店）、upgrade、neutral（按等级）
    static let groups: [Group] = buildGroups()

    /// 物品胜率要一件一件请求，列表里一次最多取这么多件（其余显示 --，见 ItemRateLoader）
    static let maxRateItems = 40

    private static func buildGroups() -> [Group] {
        func by(_ category: String) -> [ItemInfo.Info] {
            ItemInfo.items.values.filter { $0.category == category }.sorted { a, b in
                if a.cost != b.cost { return a.cost < b.cost }
                return a.id < b.id
            }
        }
        let basic = [
            Section(key: "consumable", label: "消耗品", items: by("consumable")),
            Section(key: "component", label: "基础配件", items: by("component")),
            Section(key: "secret", label: "神秘商店", items: by("secret"))
        ].filter { !$0.items.isEmpty }
        let neutral = by("neutral")
        let tiers = [1, 2, 3, 4, 5].map { t in
            Section(key: "tier\(t)", label: "\(t) 级", items: neutral.filter { $0.tier == t })
        }.filter { !$0.items.isEmpty }
        return [
            Group(key: "basic", label: "基础物品", sections: basic),
            Group(key: "upgrade", label: "升级物品", sections: [Section(key: "upgrade", label: "升级物品", items: by("upgrade"))]),
            Group(key: "neutral", label: "中立物品", sections: tiers)
        ]
    }

    /// 某个页签（groupKey：basic / upgrade / neutral）下的分区；query 非空时只留名字（中 / 英）包含它的物品，空分区不返回
    static func sections(groupKey: String, query: String) -> [Section] {
        let group = groups.first { $0.key == groupKey }
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return (group?.sections ?? []).compactMap { s in
            let items = q.isEmpty ? s.items : s.items.filter { $0.name.lowercased().contains(q) || $0.nameEn.lowercased().contains(q) }
            return items.isEmpty ? nil : Section(key: s.key, label: s.label, items: items)
        }
    }

    /// 这件物品会不会出现在出装统计里（消耗品、配方不会）：不会的不用去请求胜率
    static func canHaveRate(_ info: ItemInfo.Info) -> Bool {
        !info.key.isEmpty && info.category != "consumable"
    }

    /// 各行 games / wins 加总；没有样本返回 nil（别显示成 0%）
    static func summarizeRate(_ rows: Any?) -> Rate? {
        var games = 0
        var wins = 0
        for r in (rows as? [[String: Any]]) ?? [] {
            games += Int(doubleValue(r["games"]) ?? 0)
            wins += Int(doubleValue(r["wins"]) ?? 0)
        }
        guard games > 0 else { return nil }
        return Rate(games: games, winRate: jsRound(Double(wins) / Double(games) * 1000) / 10)
    }

    /// 列表卡片上的推荐标记：前期 / 后期 / 出门（和网页的顺序一致，一件只标一个）
    static func suggestLabel(_ info: ItemInfo.Info) -> String {
        if info.early { return "前期" }
        if info.late { return "后期" }
        if info.pregame { return "出门" }
        return ""
    }

    static func categoryLabel(_ info: ItemInfo.Info) -> String {
        ItemInfo.categoryLabels[info.category] ?? info.category
    }

    static func iconUrl(_ info: ItemInfo.Info) -> String {
        ItemInfo.iconUrl(info.icon)
    }

    /// 一个补丁说明里这件物品的改动（物品栏 / 中立物品栏）；没有时返回 []
    static func shapeItemChanges(itemId: Int, notes: [String: Any]) -> [String] {
        let entries = ((notes["items"] as? [[String: Any]]) ?? []) + ((notes["neutral_items"] as? [[String: Any]]) ?? [])
        guard let entry = entries.first(where: { (doubleValue($0["ability_id"]) ?? -1) == Double(itemId) }) else { return [] }
        return ((entry["ability_notes"] as? [[String: Any]]) ?? [])
            .map { stripTags($0["note"]) }
            .filter { !$0.isEmpty }
    }

    private static func stripTags(_ v: Any?) -> String {
        guard let s = v as? String else { return "" }
        return s.replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression)
    }

    private static func doubleValue(_ v: Any?) -> Double? {
        if let n = v as? NSNumber { return n.doubleValue }
        if let s = v as? String { return Double(s) }
        return nil
    }
}
