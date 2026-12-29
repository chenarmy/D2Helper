import CryptoKit
import Foundation

/// Steam 物品库存的客户端（网络 + 缓存），规则和服务端 services/steam.js 一致。
/// - Key 只存在本机（LocalStore 的设置里），请求地址里带着它，但缓存键只用 Key 的 SHA256 前 16 位 —— Key 本身不落盘。
/// - 库存（GetPlayerItems 的原始响应）缓存 10 分钟；class 信息（GetAssetClassInfo，每批 100 个）缓存 7 天；
///   都是内存 → 磁盘 → 网络，只有网络不通时才退回磁盘上的旧数据（Key 无效之类的错误不拿旧数据遮掩）。
/// - result.status：1 = 成功；15 = 这个 Key 无权查看该账号（不是自己的号）；其它 = 失败。失败的响应不缓存。
actor SteamClient {
    static let shared = SteamClient()

    static let api = "https://api.steampowered.com"
    static let inventoryTTL: TimeInterval = 10 * 60
    static let classTTL: TimeInterval = 7 * 86_400

    private struct CacheEntry {
        let data: Data
        let expiresAt: Date
    }

    private var cache: [String: CacheEntry] = [:]
    private let session: URLSession
    private let disk: DiskCache

    init() {
        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 20
        cfg.timeoutIntervalForResource = 40
        self.session = URLSession(configuration: cfg)
        let caches = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        self.disk = DiskCache(
            directory: caches.appendingPathComponent("steam_cache", isDirectory: true),
            maxBytes: 16 * 1024 * 1024
        )
    }

    /// 错误码和服务端的 statusCode 一致：400 = 输入 / Key 的问题，403 = 无权查看，502 = Steam 那边的问题
    private static func error(_ code: Int, _ message: String) -> NSError {
        NSError(domain: "D2Pulse", code: code, userInfo: [NSLocalizedDescriptionKey: message])
    }

    /// 整个库存。apiKey 是用户自己的 Steam Web API Key，accountId 是 32 位游戏 ID
    func inventory(apiKey: String, accountId: String, force: Bool = false) async throws -> SteamInventory {
        guard SteamItems.looksLikeSteamKey(apiKey) else { throw Self.error(400, "请先填写 Steam Web API Key") }
        guard let steamId64 = SteamItems.toSteam64(accountId) else { throw Self.error(400, "账号 ID 格式不对") }
        let invKey = "steam:inv:\(Self.keyHash(apiKey)):\(steamId64)"
        let invUrl = Self.url("IEconItems_570/GetPlayerItems/v1/", ["key": apiKey, "steamid": steamId64, "language": "schinese"])
        // status 不是 1 的响应不缓存（15 = 这个 Key 只能看自己的号），交给下面报具体的错
        let data = try await fetch(key: invKey, url: invUrl, ttl: Self.inventoryTTL, force: force) { obj in
            let status = ((obj as? [String: Any])?["result"] as? [String: Any])?["status"] as? NSNumber
            return status?.intValue == 1
        }
        let result = (data as? [String: Any])?["result"] as? [String: Any] ?? [:]
        let status = (result["status"] as? NSNumber)?.intValue ?? 0
        if status == 15 { throw Self.error(403, "这个 Key 只能查看它自己所属 Steam 账号的库存") }
        if status != 1 { throw Self.error(502, "Steam 没有返回库存（status \(status)）") }
        let rawItems = (result["items"] as? [[String: Any]]) ?? []
        let slots = (result["num_backpack_slots"] as? NSNumber)?.intValue ?? 0
        var classIds: [String] = []
        for item in rawItems {
            if let s = item["classid"] as? String {
                classIds.append(s)
            } else if let n = item["classid"] as? NSNumber {
                classIds.append(String(n.int64Value))
            }
        }
        let infos = try await classInfo(apiKey: apiKey, classIds: classIds)
        return SteamItems.buildInventory(accountId: accountId, steamId64: steamId64, rawItems: rawItems, slots: slots, infos: infos)
    }

    /// classid → 名字 / 图标 / 类型 / 品质 / 英雄（每批 100 个，缓存 7 天）。
    /// 缓存键 = Key 的哈希 + 这一批 classid 的哈希（服务端同样按批缓存）
    private func classInfo(apiKey: String, classIds: [String]) async throws -> [String: [String: Any]] {
        var seen: Set<String> = []
        let ids = classIds.filter { !$0.isEmpty && seen.insert($0).inserted }
        var out: [String: [String: Any]] = [:]
        var start = 0
        while start < ids.count {
            let batch = Array(ids[start..<min(start + 100, ids.count)])
            var query = ["key": apiKey, "appid": "570", "language": "schinese", "class_count": String(batch.count)]
            for (k, id) in batch.enumerated() { query["classid\(k)"] = id }
            let cacheKey = "steam:class:\(Self.keyHash(apiKey)):\(Self.digest(batch.joined(separator: ","), 12))"
            let data = try await fetch(key: cacheKey, url: Self.url("ISteamEconomy/GetAssetClassInfo/v1/", query), ttl: Self.classTTL, force: false, validate: nil)
            for (k, v) in SteamItems.parseClassInfo(data) { out[k] = v }
            start += 100
        }
        return out
    }

    // MARK: - 内部

    /// 读接口：内存里新鲜的 → 磁盘上新鲜的 → 网络（validate 返回 true 才写入缓存）；网络不通时退回磁盘上的旧数据
    private func fetch(key: String, url: URL?, ttl: TimeInterval, force: Bool, validate: ((Any) -> Bool)?) async throws -> Any {
        guard let url = url else { throw Self.error(400, "Steam 接口地址构建失败") }
        let now = Date()
        if !force, let hit = cache[key], now < hit.expiresAt {
            if let obj = try? JSONSerialization.jsonObject(with: hit.data) { return obj }
        }
        if !force, let hit = disk.get(key) {
            if now < hit.freshUntil, let obj = try? JSONSerialization.jsonObject(with: hit.data) {
                cache[key] = CacheEntry(data: hit.data, expiresAt: hit.freshUntil)
                return obj
            }
        }
        do {
            var req = URLRequest(url: url)
            req.setValue("application/json", forHTTPHeaderField: "Accept")
            let (data, resp) = try await session.data(for: req)
            if let http = resp as? HTTPURLResponse {
                if http.statusCode == 401 || http.statusCode == 403 {
                    throw Self.error(400, "Steam Web API Key 无效，请到 steamcommunity.com/dev/apikey 重新申请")
                }
                if !(200...299).contains(http.statusCode) {
                    throw Self.error(502, "Steam 接口返回错误 (\(http.statusCode))")
                }
            }
            guard let obj = try? JSONSerialization.jsonObject(with: data) else {
                throw Self.error(502, "Steam 接口返回了无法解析的内容")
            }
            if validate?(obj) ?? true {
                cache[key] = CacheEntry(data: data, expiresAt: now.addingTimeInterval(ttl))
                disk.put(key, data: data, freshFor: ttl)
            }
            return obj
        } catch {
            // 只有网络不通（超时、断网）才用旧数据兜底；Key 无效、Steam 报错照常抛给页面
            if (error as? URLError) != nil, let hit = disk.get(key), let obj = try? JSONSerialization.jsonObject(with: hit.data) {
                return obj
            }
            throw error
        }
    }

    private static func url(_ path: String, _ query: [String: String]) -> URL? {
        guard var comps = URLComponents(string: api + "/" + path) else { return nil }
        comps.queryItems = query.sorted { $0.key < $1.key }.map { URLQueryItem(name: $0.key, value: $0.value) }
        return comps.url
    }

    private static func sha256Hex(_ s: String) -> String {
        SHA256.hash(data: Data(s.utf8)).map { String(format: "%02x", $0) }.joined()
    }

    /// Key 的指纹（缓存键里只放它）
    private static func keyHash(_ key: String) -> String {
        String(sha256Hex(key).prefix(16))
    }

    private static func digest(_ s: String, _ length: Int) -> String {
        String(sha256Hex(s).prefix(length))
    }
}
