import Foundation

/// Valve 官方数据接口（www.dota2.com/datafeed）的客户端：英雄的中文技能描述 / 天赋 / 背景故事、补丁改动说明。
/// 规则和服务端的 webCache.js 一致，缓存策略和 OpenDotaClient 一样：内存里新鲜的 → 磁盘上新鲜的 → 网络；
/// 网络失败时退回磁盘上的旧数据（离线也能看）。和 OpenDota 不同的两点：
/// - 请求要带浏览器的 User-Agent、Referer（https://www.dota2.com/heroes/）和 Accept-Language: zh-CN，否则拿不到简体中文数据；
/// - Valve 出错时 HTTP 状态码也是 200，只在 result.status 里体现：1 或没有这个字段 = 成功，8 = 没有这份数据。
actor ValveClient {
    static let base = "https://www.dota2.com/datafeed"

    /// 英雄资料 / 英雄列表基本不变，缓存 7 天
    static let heroTTL: TimeInterval = 7 * 86_400
    /// 补丁列表和补丁说明缓存 1 天（新补丁发布后一天内就能看到改动）
    static let patchTTL: TimeInterval = 86_400

    private struct CacheEntry {
        let data: Data
        let expiresAt: Date
    }

    private var cache: [String: CacheEntry] = [:]
    private let session: URLSession
    private let disk: DiskCache

    init() {
        let cfg = URLSessionConfiguration.default
        // 补丁说明一份近 200 KB，慢网络下要读一会儿；但不能让页面等太久（拿不到会用 OpenDota 的英文兜底）
        cfg.timeoutIntervalForRequest = 15
        cfg.timeoutIntervalForResource = 30
        self.session = URLSession(configuration: cfg)
        let caches = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        self.disk = DiskCache(
            directory: caches.appendingPathComponent("valve_cache", isDirectory: true),
            maxBytes: 48 * 1024 * 1024
        )
    }

    private static func error(_ code: Int, _ message: String) -> NSError {
        NSError(domain: "D2Pulse", code: code, userInfo: [NSLocalizedDescriptionKey: message])
    }

    private func request(url: URL) async throws -> Data {
        var req = URLRequest(url: url)
        req.httpMethod = "GET"
        req.setValue("application/json, text/plain, */*", forHTTPHeaderField: "Accept")
        req.setValue("zh-CN,zh;q=0.9", forHTTPHeaderField: "Accept-Language")
        req.setValue("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36", forHTTPHeaderField: "User-Agent")
        req.setValue("https://www.dota2.com/heroes/", forHTTPHeaderField: "Referer")
        let (data, resp) = try await session.data(for: req)
        if let http = resp as? HTTPURLResponse, !(200...299).contains(http.statusCode) {
            throw Self.error(http.statusCode, "Valve 数据接口返回错误 (\(http.statusCode))")
        }
        return data
    }

    /// 这份响应是不是一份有效数据：result.status 为 1（或 0 / 没有这个字段）才算，8 = 没有这份数据
    private func resultCode(of data: Data) -> Int {
        guard let obj = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any],
              let result = obj["result"] as? [String: Any],
              let raw = result["status"] as? NSNumber else { return 1 }
        return raw.intValue
    }

    /**
     读接口：新鲜缓存（内存 → 磁盘）→ 网络；网络失败再退回磁盘上的过期数据。
     force=true（下拉刷新）时跳过缓存直接请求。
     */
    private func fetch(path: String, query: [String: String], ttl: TimeInterval, force: Bool = false) async throws -> Any {
        guard var comps = URLComponents(string: Self.base + path) else {
            throw Self.error(400, "无效的 Valve 数据地址")
        }
        // 查询参数按名字排序：同一个接口的缓存键才稳定
        comps.queryItems = query.sorted { $0.key < $1.key }.map { URLQueryItem(name: $0.key, value: $0.value) }
        guard let url = comps.url else {
            throw Self.error(400, "Valve 数据地址构建失败")
        }
        let key = url.absoluteString
        let now = Date()
        if !force, let hit = cache[key], now < hit.expiresAt {
            return try JSONSerialization.jsonObject(with: hit.data)
        }
        if !force, let hit = disk.get(key) {
            if now < hit.freshUntil {
                cache[key] = CacheEntry(data: hit.data, expiresAt: hit.freshUntil)
                return try JSONSerialization.jsonObject(with: hit.data)
            }
            // 过期数据留在磁盘上：下面网络失败时兜底
        }
        do {
            let data = try await request(url: url)
            let status = resultCode(of: data)
            if status != 0 && status != 1 {
                throw Self.error(404, "Valve 数据接口没有这份数据 (status \(status))")
            }
            cache[key] = CacheEntry(data: data, expiresAt: now.addingTimeInterval(ttl))
            disk.put(key, data: data, freshFor: ttl)
            return try JSONSerialization.jsonObject(with: data)
        } catch {
            if let hit = disk.get(key), let obj = try? JSONSerialization.jsonObject(with: hit.data) {
                return obj
            }
            throw error
        }
    }

    // MARK: - 接口

    /// 一个英雄的完整资料（简体中文）：基础属性、技能描述、天赋、背景故事。没有这份数据时抛 404。
    /// 注意参数是 hero_id（数字编号）；用 hero_key（内部名）Valve 返回 status 8
    func heroData(heroId: Int, force: Bool = false) async throws -> [String: Any] {
        let data = try await fetch(path: "/herodata", query: ["language": "schinese", "hero_id": String(heroId)], ttl: Self.heroTTL, force: force) as? [String: Any]
        let heroes = ((data?["result"] as? [String: Any])?["data"] as? [String: Any])?["heroes"] as? [[String: Any]]
        guard let hero = heroes?.first else {
            throw Self.error(404, "没有这个英雄的资料")
        }
        return hero
    }

    /// 全部英雄的中文名（内置表还没有的新英雄用）
    func heroListZh() async throws -> [[String: Any]] {
        let data = try await fetch(path: "/herolist", query: ["language": "schinese"], ttl: Self.heroTTL) as? [String: Any]
        return ((data?["result"] as? [String: Any])?["data"] as? [String: Any])?["heroes"] as? [[String: Any]] ?? []
    }

    /// 全部补丁版本（旧 → 新）
    func patchList() async throws -> [[String: Any]] {
        let data = try await fetch(path: "/patchnoteslist", query: ["language": "schinese"], ttl: Self.patchTTL) as? [String: Any]
        return data?["patches"] as? [[String: Any]] ?? []
    }

    /// 某个补丁的改动说明（简体中文）
    func patchNotes(version: String) async throws -> [String: Any] {
        try await fetch(path: "/patchnotes", query: ["version": version, "language": "schinese"], ttl: Self.patchTTL) as? [String: Any] ?? [:]
    }
}
