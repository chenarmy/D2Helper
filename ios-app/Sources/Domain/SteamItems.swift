import Foundation

/*
 * Steam 物品库存的整理规则（纯函数），和服务端 services/steam.js 一致：
 * - Steam 已经不允许匿名读取库存，只能用用户自己的 Steam Web API Key（Key 只能查看它自己所属账号的库存）；
 * - IEconItems_570/GetPlayerItems → 背包里的每件物品（只有 defindex / classid，没有名字和图标）；
 * - ISteamEconomy/GetAssetClassInfo → 按 classid 批量取名字 / 图标 / 类型 / 品质 / 英雄标签。
 * 网络和缓存在 Services/SteamClient.swift。
 */

/// 背包里的一件物品（已整理成界面用的结构）
struct SteamItem: Identifiable {
    let id: String
    let classId: String
    let name: String
    let type: String
    /// 品质（Mythical …）
    let rarity: String
    /// 品质颜色（6 位十六进制，不带 #）；没有时为空串
    let rarityColor: String
    /// hero 英雄饰品 / courier 信使 / ward 守卫 / other 其它
    let category: String
    let heroId: Int
    let heroName: String
    let iconUrl: String
    let tradable: Bool
    let marketable: Bool
    let count: Int
}

/// 整个库存
struct SteamInventory {
    let accountId: String
    let steamId64: String
    let total: Int
    /// 背包格数
    let slots: Int
    let byCategory: [String: Int]
    let items: [SteamItem]
    /// 取回时间（秒）
    let fetchedAt: Double
}

enum SteamItems {
    static let categoryLabels = ["hero": "英雄饰品", "courier": "信使", "ward": "守卫", "other": "其它"]
    /// 列表里分区的顺序
    static let categoryOrder = ["hero", "courier", "ward", "other"]
    static let iconBase = "https://community.cloudflare.steamstatic.com/economy/image/"
    /// 没有品质颜色时的灰色
    static let defaultRarityColor = "86909c"
    private static let steam64Base: UInt64 = 76_561_197_960_265_728

    /// 32 位账号 ID → Steam64；不是数字或超出范围返回 nil。
    /// 向量：162160167 → 76561198122425895；"abc" / "0" / "" → nil
    static func toSteam64(_ accountId: String?) -> String? {
        let s = (accountId ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        guard !s.isEmpty, s.range(of: "^[0-9]+$", options: .regularExpression) != nil, let id = UInt64(s) else { return nil }
        guard id > 0, id < 4_294_967_295 else { return nil }
        return String(id + steam64Base)
    }

    /// Key 是否像样（Steam 发的是 32 位十六进制）
    static func looksLikeSteamKey(_ key: String?) -> Bool {
        let s = (key ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        return s.range(of: "^[0-9A-Fa-f]{32}$", options: .regularExpression) != nil
    }

    /// 界面上显示的 Key：前 4 位…后 4 位（和服务端 steamKeyMask 一致）
    static func keyMask(_ key: String) -> String {
        guard !key.isEmpty else { return "" }
        return "\(key.prefix(4))…\(key.suffix(4))"
    }

    /// GetAssetClassInfo 的响应：classid → 条目
    static func parseClassInfo(_ data: Any?) -> [String: [String: Any]] {
        var out: [String: [String: Any]] = [:]
        let result = ((data as? [String: Any])?["result"] as? [String: Any]) ?? [:]
        for (_, v) in result {
            if let entry = v as? [String: Any], !text(entry["classid"]).isEmpty {
                out[text(entry["classid"])] = entry
            }
        }
        return out
    }

    /// 一件库存物品 + 它的 class 信息 → 界面用的结构。
    /// 向量（unit-test-steam.mjs）：classid 1049034736，name "Inscribed …"，type Belt，品质 Mythical / 8847ff，
    /// 标签 hero npc_dota_hero_axe → heroId 2、heroName 斧王、category hero、可交易可出售；type "Courier" → courier，"Ward" → ward，
    /// "HUD Skin" → other；没有 class 信息 → name "物品 #?"、图标为空
    static func shapeItem(_ raw: [String: Any], _ info: [String: Any]?) -> SteamItem {
        let i = info ?? [:]
        let tags = (i["tags"] as? [[String: Any]]) ?? []
        let heroTag = tags.first { text($0["category"]) == "hero" && !text($0["internal_name"]).isEmpty }
        let heroId = heroTag.flatMap { DotaMeta.heroId(forKey: text($0["internal_name"])) } ?? 0
        let rarityDesc = ((i["descriptions"] as? [[String: Any]]) ?? []).first { text($0["type"]) == "Rarity" } ?? [:]
        let type = orText(i["type"], raw["type"])
        var category = "other"
        if heroId != 0 {
            category = "hero"
        } else if type.range(of: "courier", options: .caseInsensitive) != nil || type.contains("信使") {
            category = "courier"
        } else if type.range(of: "ward", options: .caseInsensitive) != nil || type.contains("守卫") {
            category = "ward"
        }
        var heroName = ""
        if DotaMeta.hasHero(heroId) {
            heroName = DotaMeta.getHero(heroId).name
        } else if let tag = heroTag {
            heroName = text(tag["localized_tag_name"])
        }
        var name = orText(i["name"], i["market_hash_name"])
        if name.isEmpty { name = "物品 #\(orText(raw["defindex"], "?"))" }
        let icon = text(i["icon_url"])
        return SteamItem(
            id: text(raw["id"]),
            classId: orText(raw["classid"], i["classid"]),
            name: name,
            type: type,
            rarity: orText(rarityDesc["value"], raw["rarity"]),
            rarityColor: text(rarityDesc["color"]),
            category: category,
            heroId: heroId,
            heroName: heroName,
            iconUrl: icon.isEmpty ? "" : iconBase + icon,
            tradable: truthy(i["tradable"]),
            marketable: truthy(i["marketable"]),
            count: max(1, num(raw["quantity"]))
        )
    }

    /// 整个库存：原始物品 + class 信息 → 结构化，并按分类计数
    static func buildInventory(accountId: String, steamId64: String, rawItems: [[String: Any]], slots: Int, infos: [String: [String: Any]], fetchedAt: Double = Date().timeIntervalSince1970) -> SteamInventory {
        let items = rawItems.map { shapeItem($0, infos[text($0["classid"])]) }
        var byCategory: [String: Int] = [:]
        for it in items { byCategory[it.category, default: 0] += 1 }
        return SteamInventory(accountId: accountId, steamId64: steamId64, total: items.count, slots: slots, byCategory: byCategory, items: items, fetchedAt: fetchedAt)
    }

    /// 没有品质颜色、或不是 6 位十六进制时的颜色（网页同样只认 6 位）
    static func displayColor(_ hex: String) -> String {
        hex.range(of: "^[0-9A-Fa-f]{6}$", options: .regularExpression) != nil ? hex : defaultRarityColor
    }

    // MARK: - 小工具

    /// JS 的 String()：字符串原样；数字写成整数
    private static func text(_ v: Any?) -> String {
        if let s = v as? String { return s }
        if let n = v as? NSNumber { return String(n.int64Value) }
        return ""
    }

    /// JS 的 `a || b`：null、空串、数字 0 都算没有（JS 的假值；"0" 这种非空字符串算有）。
    /// 服务端写的是 `物品 #${raw.defindex || '?'}`：defindex 为 0 时也显示 "物品 #?"
    private static func orText(_ a: Any?, _ b: Any?) -> String {
        if let a = a, !(a is NSNull), truthy(a) { return text(a) }
        return text(b)
    }

    /// JS 的 Number(v) || 0
    private static func num(_ v: Any?) -> Int {
        if let n = v as? NSNumber { return n.intValue }
        if let s = v as? String { return Int(s.trimmingCharacters(in: .whitespacesAndNewlines)) ?? 0 }
        return 0
    }

    /// JS 的"真值"（服务端用 Boolean(info.tradable)，Steam 给的是 0 / 1）
    private static func truthy(_ v: Any?) -> Bool {
        guard let v = v, !(v is NSNull) else { return false }
        if let s = v as? String { return !s.isEmpty }
        if let n = v as? NSNumber { return n.boolValue }
        return true
    }
}
