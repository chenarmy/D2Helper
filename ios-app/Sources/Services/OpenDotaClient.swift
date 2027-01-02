import Foundation

// 对局结果不会变，缓存很久；刚结束的对局 OpenDota 可能在几分钟后才补齐字段，只缓存 10 分钟
private let matchTTL: TimeInterval = 30 * 24 * 3600
private let recentMatchTTL: TimeInterval = 10 * 60

// 是否为单场对局详情（/matches/{id}），区别于 /players/{id}/matches 列表
private func isMatchDetail(_ url: URL) -> Bool {
    let parts = url.pathComponents
    return parts.count >= 2 && parts[parts.count - 2] == "matches"
}

// 对局详情的缓存时长取决于"什么时候结束"，而不是有没有某个字段：
// OpenDota 对新对局已经不返回 teamfights，按字段判断会让每场对局在 10 分钟后被反复重取
private func freshDuration(url: URL, data: Data, fallback: TimeInterval) -> TimeInterval {
    guard isMatchDetail(url),
          let obj = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] else { return fallback }
    let start = int64Val(obj["start_time"]) ?? 0
    let duration = int64Val(obj["duration"]) ?? 0
    return DotaMeta.isRecentMatch(startTime: start, duration: duration) ? recentMatchTTL : matchTTL
}

// 从 Any 里读整数 / 长整数 / 小数（JSON 里数字都是 NSNumber）
private func intVal(_ any: Any?) -> Int? {
    if let v = any as? Int { return v }
    if let v = any as? NSNumber { return v.intValue }
    if let s = any as? String { return Int(s) }
    return nil
}

private func int64Val(_ any: Any?) -> Int64? {
    if let v = any as? Int64 { return v }
    if let v = any as? Int { return Int64(v) }
    if let v = any as? NSNumber { return v.int64Value }
    if let s = any as? String { return Int64(s) }
    return nil
}

private func doubleVal(_ any: Any?) -> Double? {
    if let v = any as? Double { return v }
    if let v = any as? NSNumber { return v.doubleValue }
    if let s = any as? String { return Double(s) }
    return nil
}

/// 一次加载里数据的"新鲜程度"，页面据此在顶部给出提示：
/// - stale：先返回了过期缓存，正在后台刷新；
/// - refreshed：返回的是最新数据（或后台刷新成功）；
/// - refreshFailed：刷新失败，页面仍在显示旧数据。
/// ageMs = 这份数据是多久以前保存的。
enum LoadStatus {
    case stale(ageMs: Double)
    case refreshed
    case refreshFailed(ageMs: Double)
}

// OpenDota 对不存在（或还没收录）的账号返回 404。资料 / 对局列表的请求结果分三种：拿到、账号不存在（404）、其他错误。
// async let 的初始化表达式不能抛错，所以用结果类型把错误带出来
private enum FetchResult<T> {
    case ok(T)
    case notFound
    case failed(Error)
}

private func classify<T>(_ error: Error) -> FetchResult<T> {
    if (error as NSError).code == 404 { return .notFound }
    return .failed(error)
}

actor OpenDotaClient {
    private struct CacheEntry {
        let data: Data
        let expiresAt: Date
    }

    /// 一次页面加载的上下文：allowStale=true 时允许直接用过期缓存，由调用方随后后台刷新。
    /// digests 记录这次加载中每个接口返回内容的指纹，用来判断后台刷新是否真的拿到了不同的数据。
    private final class LoadScope {
        let allowStale: Bool
        private let lock = NSLock()
        private var staleUsed = false
        private var digests: [String: Int] = [:]
        // 用到的过期缓存里最早的一份保存于何时；网络失败后退回缓存时记 usedFallback
        private var oldestSavedAt: Date? = nil
        private var usedFallback = false
        // 有接口失败且没有任何缓存可用（一次加载多个接口的页面只拿到了一部分数据）
        private var partialFailure = false

        init(allowStale: Bool) {
            self.allowStale = allowStale
        }

        var usedStale: Bool {
            lock.lock()
            defer { lock.unlock() }
            return staleUsed
        }

        func markStale(savedAt: Date) {
            lock.lock()
            staleUsed = true
            if let cur = oldestSavedAt {
                if savedAt < cur { oldestSavedAt = savedAt }
            } else {
                oldestSavedAt = savedAt
            }
            lock.unlock()
        }

        func markFallback(savedAt: Date) {
            lock.lock()
            usedFallback = true
            lock.unlock()
            markStale(savedAt: savedAt)
        }

        /// 某个接口失败且没有缓存可用：页面缺了这一部分数据
        func markPartialFailure() {
            lock.lock()
            partialFailure = true
            lock.unlock()
        }

        var hasPartialFailure: Bool {
            lock.lock()
            defer { lock.unlock() }
            return partialFailure
        }

        var fallbackUsed: Bool {
            lock.lock()
            defer { lock.unlock() }
            return usedFallback
        }

        /// 这份数据是多久以前保存的（毫秒）；没用到过期缓存时为 0
        var ageMs: Double {
            lock.lock()
            defer { lock.unlock() }
            guard let savedAt = oldestSavedAt else { return 0 }
            return max(0, Date().timeIntervalSince(savedAt) * 1000.0)
        }

        func record(_ key: String, digest: Int) {
            lock.lock()
            digests[key] = digest
            lock.unlock()
        }

        func hasSameDigests(as other: LoadScope) -> Bool {
            lock.lock()
            other.lock.lock()
            defer {
                other.lock.unlock()
                lock.unlock()
            }
            return digests == other.digests
        }
    }

    private var cache: [String: CacheEntry] = [:]
    private let session: URLSession
    // /proPlayers 约 5 MB、赛事名录 /leagues 约 1 MB，慢网络下 20 秒读不完：只有这两个接口用超时更长的会话
    private let slowSession: URLSession
    // 接口响应落盘：杀进程后再次打开页面直接读缓存，不用重新等网络
    private let disk: DiskCache

    init() {
        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 15
        cfg.timeoutIntervalForResource = 20
        self.session = URLSession(configuration: cfg)
        let slowCfg = URLSessionConfiguration.default
        slowCfg.timeoutIntervalForRequest = 60
        slowCfg.timeoutIntervalForResource = 120
        self.slowSession = URLSession(configuration: slowCfg)
        let caches = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        self.disk = DiskCache(
            directory: caches.appendingPathComponent("opendota_cache", isDirectory: true),
            maxBytes: 32 * 1024 * 1024
        )
    }

    private func buildUrl(base: String, apiKey: String, path: String, query: [String: String] = [:]) throws -> URL {
        let cleanBase = base.trimmingCharacters(in: .whitespacesAndNewlines).trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let root = cleanBase.isEmpty ? "https://api.opendota.com/api" : cleanBase
        guard var comps = URLComponents(string: root + path) else {
            throw NSError(domain: "D2Pulse", code: 400, userInfo: [NSLocalizedDescriptionKey: "无效的 API 地址"])
        }
        var items = query.compactMap { k, v in v.isEmpty ? nil : URLQueryItem(name: k, value: v) }
        let key = apiKey.trimmingCharacters(in: .whitespacesAndNewlines)
        if !key.isEmpty { items.append(URLQueryItem(name: "api_key", value: key)) }
        if !items.isEmpty { comps.queryItems = items }
        guard let url = comps.url else {
            throw NSError(domain: "D2Pulse", code: 400, userInfo: [NSLocalizedDescriptionKey: "URL 构建失败"])
        }
        return url
    }

    private func store(url: URL, key: String, data: Data, ttl: TimeInterval) {
        let freshFor = freshDuration(url: url, data: data, fallback: ttl)
        cache[key] = CacheEntry(data: data, expiresAt: Date().addingTimeInterval(freshFor))
        disk.put(key, data: data, freshFor: freshFor)
    }

    /// 真正发网络请求并写入缓存
    private func loadAndStore(url: URL, key: String, ttl: TimeInterval, storeIt: Bool = true) async throws -> Data {
        var req = URLRequest(url: url)
        req.httpMethod = "GET"
        req.setValue("application/json", forHTTPHeaderField: "Accept")
        req.setValue("D2Pulse-iOS/1.0", forHTTPHeaderField: "User-Agent")

        let slow = url.path.contains("/proPlayers") || url.path.contains("/leagues")
        let (data, resp) = try await (slow ? slowSession : session).data(for: req)
        if let http = resp as? HTTPURLResponse {
            if http.statusCode == 429 {
                throw NSError(domain: "D2Pulse", code: 429, userInfo: [NSLocalizedDescriptionKey: "OpenDota 请求频率受限，请稍后再试"])
            }
            if !(200...299).contains(http.statusCode) {
                throw NSError(domain: "D2Pulse", code: http.statusCode, userInfo: [NSLocalizedDescriptionKey: "接口错误 (\(http.statusCode))"])
            }
        }
        if isMatchDetail(url) {
            guard let obj = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any], obj["match_id"] != nil else {
                throw NSError(domain: "D2Pulse", code: 404, userInfo: [NSLocalizedDescriptionKey: "未找到该场对局记录"])
            }
        }
        if storeIt {
            store(url: url, key: key, data: data, ttl: ttl)
        }
        return data
    }

    /**
     读接口：新鲜缓存 → 过期缓存（允许时）→ 网络；网络失败再退回过期缓存。
     force=true 时跳过缓存直接请求（例如下拉刷新）。
     */
    private func fetchJSON(base: String, apiKey: String, path: String, query: [String: String] = [:], ttl: TimeInterval = 240, scope: LoadScope? = nil, force: Bool = false, noCache: Bool = false) async throws -> Any {
        let url = try buildUrl(base: base, apiKey: apiKey, path: path, query: query)
        let key = url.absoluteString
        let now = Date()
        if !force, let hit = cache[key], now < hit.expiresAt {
            scope?.record(key, digest: hit.data.hashValue)
            return try JSONSerialization.jsonObject(with: hit.data)
        }
        if !force, let hit = disk.get(key) {
            if now < hit.freshUntil {
                cache[key] = CacheEntry(data: hit.data, expiresAt: hit.freshUntil)
                scope?.record(key, digest: hit.data.hashValue)
                return try JSONSerialization.jsonObject(with: hit.data)
            }
            if let scope = scope, scope.allowStale {
                // 过期数据先返回，页面立即显示。调用方（refreshInBackground）随后会再请求一遍，
                // 数据确有变化时通过 onRefreshed 写回，所以这里不再另起后台请求，避免同一接口并发两次
                scope.markStale(savedAt: hit.savedAt)
                scope.record(key, digest: hit.data.hashValue)
                return try JSONSerialization.jsonObject(with: hit.data)
            }
        }
        do {
            let data = try await loadAndStore(url: url, key: key, ttl: ttl, storeIt: !noCache)
            scope?.record(key, digest: data.hashValue)
            return try JSONSerialization.jsonObject(with: data)
        } catch {
            if force {
                // 下拉刷新失败：页面仍显示着旧数据，把错误交给调用方提示
                throw error
            }
            // 网络失败：有过期缓存就先用着（离线也能看）
            if let hit = disk.get(key) {
                scope?.record(key, digest: hit.data.hashValue)
                scope?.markFallback(savedAt: hit.savedAt)
                return try JSONSerialization.jsonObject(with: hit.data)
            }
            throw error
        }
    }

    /// 统一的缓存加载策略：
    /// 1. 本地有缓存就立即返回（过期的也算），页面先显示；
    /// 2. 如果用到了过期数据，随后后台重新请求一遍，数据确有变化时通过 onRefreshed 交给调用方。
    /// 不传 onRefreshed 时，过期数据只在网络失败时兜底使用。
    /// onStatus 用来告诉页面"现在显示的数据有多旧 / 刷新是否失败"。
    private func report(_ status: LoadStatus, to onStatus: ((LoadStatus) -> Void)?) {
        guard let onStatus = onStatus else { return }
        Task { @MainActor in onStatus(status) }
    }

    private func finish<T>(scope: LoadScope, onRefreshed: ((T) -> Void)?, onStatus: ((LoadStatus) -> Void)?, loader: @escaping (LoadScope?) async throws -> T) {
        if scope.fallbackUsed {
            // 没开"先旧后新"时网络失败：直接返回了旧数据，也不会再刷新
            report(.refreshFailed(ageMs: scope.ageMs), to: onStatus)
            return
        }
        guard scope.usedStale else {
            // 有接口没拿到数据（也没有缓存兜底）：页面缺了一部分，按刷新失败提示并给出重试入口
            report(scope.hasPartialFailure ? .refreshFailed(ageMs: scope.ageMs) : .refreshed, to: onStatus)
            return
        }
        report(.stale(ageMs: scope.ageMs), to: onStatus)
        guard let onRefreshed = onRefreshed else { return }
        refreshInBackground(scope: scope, onRefreshed: onRefreshed, onStatus: onStatus, loader: loader)
    }

    private func refreshInBackground<T>(scope: LoadScope, onRefreshed: @escaping (T) -> Void, onStatus: ((LoadStatus) -> Void)?, loader: @escaping (LoadScope?) async throws -> T) {
        Task {
            let refreshScope = LoadScope(allowStale: false)
            do {
                let fresh = try await loader(refreshScope)
                if refreshScope.fallbackUsed || refreshScope.hasPartialFailure {
                    // 刷新阶段有接口失败：页面仍含有旧数据，但成功取回的那部分照样交给页面
                    report(.refreshFailed(ageMs: refreshScope.ageMs), to: onStatus)
                    if !refreshScope.hasSameDigests(as: scope) { onRefreshed(fresh) }
                } else {
                    report(.refreshed, to: onStatus)
                    if !refreshScope.hasSameDigests(as: scope) { onRefreshed(fresh) }
                }
            } catch {
                report(.refreshFailed(ageMs: scope.ageMs), to: onStatus)
            }
        }
    }

    // MARK: - 职业选手榜

    private var proSceneValue: ProScene? = nil
    private var proSyncStarted = false
    private var proSyncWaiters: [(ProScene) -> Void] = []

    /**
     * 职业选手榜：最近还在打职业比赛的强队 + 现役阵容（约 100 人）。
     * 先返回上次同步的结果或内置快照，同时在后台向 OpenDota 同步（几十个请求，逐个发），同步完成后通过 onSynced 交给页面。
     * 之后各接口走本地缓存（队伍榜 1 天、阵容 7 天），过期才会再同步。
     */
    func loadProScene(base: String, apiKey: String, onSynced: ((ProScene) -> Void)? = nil) async -> ProScene {
        if let scene = proSceneValue { return scene }
        if let onSynced = onSynced { proSyncWaiters.append(onSynced) }
        if !proSyncStarted {
            proSyncStarted = true
            Task {
                let scene = await self.syncProScene(base: base, apiKey: apiKey)
                self.finishProSync(scene)
            }
        }
        return ProScene.snapshot
    }

    private func finishProSync(_ scene: ProScene?) {
        if let scene = scene { proSceneValue = scene }
        proSyncStarted = false
        let waiters = proSyncWaiters
        proSyncWaiters.removeAll()
        guard let scene = scene, !waiters.isEmpty else { return }
        Task { @MainActor in waiters.forEach { $0(scene) } }
    }

    /// 请求一个一个发并留出间隔，避开 OpenDota 每分钟 60 次的限制（命中本地缓存的不算）
    private func pacedJSON(base: String, apiKey: String, path: String, query: [String: String] = [:], ttl: TimeInterval) async throws -> Any {
        let url = try buildUrl(base: base, apiKey: apiKey, path: path, query: query)
        let key = url.absoluteString
        if let hit = cache[key], Date() < hit.expiresAt {
            return try JSONSerialization.jsonObject(with: hit.data)
        }
        if let hit = disk.get(key), Date() < hit.freshUntil {
            return try JSONSerialization.jsonObject(with: hit.data)
        }
        let result = try await fetchJSON(base: base, apiKey: apiKey, path: path, query: query, ttl: ttl)
        try await Task.sleep(nanoseconds: 1_100_000_000)
        return result
    }

    private func syncProScene(base: String, apiKey: String) async -> ProScene? {
        let nowSec = Int64(Date().timeIntervalSince1970)
        var rosters: [Int64: [ProRosterMember]] = [:]
        var unreachable: Set<Int64> = []

        // /teams 每页 1000 支、按评分从高到低。平时第一页就够；休赛期阵容完整的活跃队少，凑不够人时再翻一页
        var pages: [[ProTeamRow]] = []
        var picked: [(team: ProTeamRow, members: [ProRosterMember])] = []
        var total = 0
        while pages.count < ProSceneBuilder.maxPages {
            // 页码放在 query 里（不能拼在 path 上：填了 API Key 时 buildUrl 会重写 query，把页码丢掉）
            let query = pages.isEmpty ? [:] : ["page": String(pages.count + 1)]
            let page: Any
            do {
                page = try await pacedJSON(base: base, apiKey: apiKey, path: "/teams", query: query, ttl: 86_400)
            } catch {
                break
            }
            let rows = ProSceneBuilder.parseTeamsPage(page, nowSec: nowSec)
            if rows.isEmpty { break }
            pages.append(rows)
            // 阵容取过一次就记住了，翻页后重算不会再发请求。
            // 现役阵容一般是 5 人；不到 4 人的多半已经散了。每一页先只要 4 人以上的，凑不够再放宽到 3 人
            picked = []
            var chosen: Set<Int64> = []
            total = 0
            for minMembers in [4, 3] {
                for team in pages.joined() {
                    if picked.count >= ProSceneBuilder.maxTeams || total >= ProSceneBuilder.targetPlayers { break }
                    if chosen.contains(team.teamId) { continue }
                    if !rosters.keys.contains(team.teamId) && !unreachable.contains(team.teamId) {
                        var roster: [ProRosterMember]? = nil
                        do {
                            let raw = try await pacedJSON(base: base, apiKey: apiKey, path: "/teams/\(team.teamId)/players", ttl: 7 * 86_400)
                            roster = ProSceneBuilder.parseRoster(raw)
                        } catch {}
                        if let roster = roster { rosters[team.teamId] = roster } else { unreachable.insert(team.teamId) }
                    }
                    guard let members = rosters[team.teamId], members.count >= minMembers else { continue }
                    chosen.insert(team.teamId)
                    picked.append((team: team, members: members))
                    total += members.count
                }
                if total >= ProSceneBuilder.targetPlayers { break }
            }
            if total >= ProSceneBuilder.targetPlayers { break }
        }
        if picked.isEmpty { return nil }
        let avatars = await loadProAvatars(base: base, apiKey: apiKey)
        return ProSceneBuilder.compose(picked: picked, avatars: avatars, nowSec: nowSec)
    }

    /// /proPlayers 只用来补头像（它的分队和位置字段 OpenDota 已不再维护）。只缓存抽出来的头像表，不缓存那 5 MB 原文
    private func loadProAvatars(base: String, apiKey: String) async -> [String: String] {
        let key = "d2pulse://pro-avatars"
        let ttl = 7.0 * 86_400
        if let hit = cache[key], Date() < hit.expiresAt {
            return ProSceneBuilder.avatarsFromJSON(hit.data)
        }
        if let hit = disk.get(key), Date() < hit.freshUntil {
            let avatars = ProSceneBuilder.avatarsFromJSON(hit.data)
            cache[key] = CacheEntry(data: hit.data, expiresAt: hit.freshUntil)
            return avatars
        }
        do {
            let pros = try await fetchJSON(base: base, apiKey: apiKey, path: "/proPlayers", ttl: 0, noCache: true)
            let avatars = ProSceneBuilder.parseAvatars(pros)
            if !avatars.isEmpty, let data = ProSceneBuilder.avatarsJSON(avatars) {
                cache[key] = CacheEntry(data: data, expiresAt: Date().addingTimeInterval(ttl))
                disk.put(key, data: data, freshFor: ttl)
                return avatars
            }
        } catch {}
        // 没取到：有过期的头像表也先用着，只是新选手暂时没有头像
        return ProSceneBuilder.avatarsFromJSON(disk.get(key)?.data)
    }


    func refreshPlayer(base: String, apiKey: String, accountId: String) async {
        if let url = try? buildUrl(base: base, apiKey: apiKey, path: "/players/\(accountId)/refresh") {
            var req = URLRequest(url: url)
            req.httpMethod = "POST"
            _ = try? await session.data(for: req)
        }
        // 不删除磁盘缓存、只标记为过期：页面先显示旧数据再后台刷新，刷新失败时也有数据可看。
        // 配置了 api_key 时 buildUrl 会带上查询参数，而各接口的缓存键是"路径 + 各自参数 + api_key"，
        // 所以这里只取到路径为止的前缀，才能匹配到该玩家名下的所有接口
        if let url = try? buildUrl(base: base, apiKey: apiKey, path: "/players/\(accountId)") {
            var components = URLComponents(url: url, resolvingAgainstBaseURL: false)
            components?.query = nil
            components?.fragment = nil
            let prefix = components?.string ?? url.absoluteString
            cache = cache.filter { !$0.key.hasPrefix(prefix) }
            disk.markStale(prefix: prefix)
        }
    }

    private func modeQuery(_ mode: GameModeFilter) -> [String: String] {
        switch mode {
        case .ranked: return ["lobby_type": "7"]
        case .normal: return ["lobby_type": "0"]
        case .turbo:  return ["game_mode": "23", "significant": "0"]
        case .league: return ["lobby_type": "1"]
        }
    }

    // MARK: - 赛事中心

    /// 赛事中心的一个接口：单个接口失败不抛错，交给调用方汇总（服务端也是按空数组处理）
    private struct EsportsPart {
        /// 接口返回的 JSON；没拿到时为 nil
        let json: Any?
        /// 接口失败时的错误
        let error: Error?
    }

    /// 接口的缓存键（和 fetchJSON 里用的一致）
    private func cacheKey(base: String, apiKey: String, path: String) -> String? {
        guard let url = try? buildUrl(base: base, apiKey: apiKey, path: path) else { return nil }
        return url.absoluteString
    }

    private func esportsPart(base: String, apiKey: String, path: String, ttl: TimeInterval, scope: LoadScope?, force: Bool) async -> EsportsPart {
        do {
            let json = try await fetchJSON(base: base, apiKey: apiKey, path: path, ttl: ttl, scope: scope, force: force)
            return EsportsPart(json: json, error: nil)
        } catch {
            // 没取到（下拉刷新失败或断网）：先用本地缓存里的上一份——内存里的或磁盘上的（离线也能看），页面继续显示旧数据
            if let key = cacheKey(base: base, apiKey: apiKey, path: path) {
                if let mem = cache[key], let json = try? JSONSerialization.jsonObject(with: mem.data) {
                    scope?.markFallback(savedAt: mem.expiresAt.addingTimeInterval(-ttl))
                    return EsportsPart(json: json, error: error)
                }
                if let hit = disk.get(key), let json = try? JSONSerialization.jsonObject(with: hit.data) {
                    scope?.markFallback(savedAt: hit.savedAt)
                    return EsportsPart(json: json, error: error)
                }
            }
            // 既没取到也没有缓存：页面缺这一部分数据
            scope?.markPartialFailure()
            return EsportsPart(json: nil, error: error)
        }
    }

    /// 三个接口并行取（async let 只捕获不可变的值）。
    /// missing = 没拿到数据（接口失败且没有缓存，或返回的不是数组）的接口个数
    private func fetchEsportsOverview(base: String, apiKey: String, scope: LoadScope?, force: Bool) async -> (value: EsportsOverview, missing: Int, error: Error?) {
        // /live 缓存 60 秒、/proMatches 5 分钟；赛事名录约 1 MB 且很少变（缓存 1 天），下拉刷新也不重取
        async let livePart = esportsPart(base: base, apiKey: apiKey, path: "/live", ttl: 60, scope: scope, force: force)
        async let proPart = esportsPart(base: base, apiKey: apiKey, path: "/proMatches", ttl: 300, scope: scope, force: force)
        async let leaguesPart = esportsPart(base: base, apiKey: apiKey, path: "/leagues", ttl: 86_400, scope: scope, force: false)
        let live = await livePart
        let pro = await proPart
        let leagues = await leaguesPart
        let liveArr = live.json as? [[String: Any]]
        let proArr = pro.json as? [[String: Any]]
        let leaguesArr = leagues.json as? [[String: Any]]
        let missing = (liveArr == nil ? 1 : 0) + (proArr == nil ? 1 : 0) + (leaguesArr == nil ? 1 : 0)
        if missing > 0 { scope?.markPartialFailure() }
        let overview = Esports.buildOverview(
            live: liveArr,
            proMatches: proArr,
            leagues: leaguesArr,
            nowSec: Int64(Date().timeIntervalSince1970)
        )
        return (value: overview, missing: missing, error: live.error ?? pro.error ?? leagues.error)
    }

    /// 赛事中心：进行中的职业比赛 + 近期赛果 + 近期赛事（整理规则见 Domain/Esports.swift）。
    /// 本地有缓存时立即返回（过期的也算），随后后台刷新，数据有变化时在主线程通过 onRefreshed 交给页面；
    /// 刷新失败时页面继续显示缓存里的数据，并通过 onStatus 报告 refreshFailed。
    /// force=true（下拉刷新）时 /live、/proMatches 跳过缓存重新拉取。
    /// 只有三个接口都没拿到（离线，而且从没缓存过）时才抛错。
    func loadEsportsOverview(base: String, apiKey: String, force: Bool = false, onRefreshed: ((EsportsOverview) -> Void)? = nil, onStatus: ((LoadStatus) -> Void)? = nil) async throws -> EsportsOverview {
        let scope = LoadScope(allowStale: onRefreshed != nil && !force)
        let fetched = await fetchEsportsOverview(base: base, apiKey: apiKey, scope: scope, force: force)
        if fetched.missing >= 3 {
            if let reason = fetched.error { throw reason }
            throw NSError(domain: "D2Pulse", code: 502, userInfo: [NSLocalizedDescriptionKey: "赛事数据暂时拿不到，请稍后再试"])
        }
        finish(scope: scope, onRefreshed: onMain(onRefreshed), onStatus: onStatus) { scope in
            await self.fetchEsportsOverview(base: base, apiKey: apiKey, scope: scope, force: false).value
        }
        return fetched.value
    }

    /// missing = 没拿到数据的接口个数；noMatches = 两个比赛列表都没拿到（这个赛事没有可显示的比赛）
    private func fetchLeagueDetail(base: String, apiKey: String, leagueId: String, scope: LoadScope?, force: Bool) async -> (value: LeagueDetail, missing: Int, noMatches: Bool, error: Error?) {
        async let proPart = esportsPart(base: base, apiKey: apiKey, path: "/proMatches", ttl: 300, scope: scope, force: force)
        async let historyPart = esportsPart(base: base, apiKey: apiKey, path: "/leagues/\(leagueId)/matches", ttl: 600, scope: scope, force: force)
        async let leaguesPart = esportsPart(base: base, apiKey: apiKey, path: "/leagues", ttl: 86_400, scope: scope, force: false)
        let pro = await proPart
        let history = await historyPart
        let leagues = await leaguesPart
        let proArr = pro.json as? [[String: Any]]
        let historyArr = history.json as? [[String: Any]]
        let leaguesArr = leagues.json as? [[String: Any]]
        let missing = (proArr == nil ? 1 : 0) + (historyArr == nil ? 1 : 0) + (leaguesArr == nil ? 1 : 0)
        if missing > 0 { scope?.markPartialFailure() }
        let detail = Esports.buildLeagueDetail(
            leagueId: leagueId,
            proMatches: proArr,
            history: historyArr,
            leagues: leaguesArr,
            nowSec: Int64(Date().timeIntervalSince1970)
        )
        return (value: detail, missing: missing, noMatches: proArr == nil && historyArr == nil, error: pro.error ?? history.error ?? leagues.error)
    }

    /// 一个赛事的全部系列赛：/proMatches 里属于它的对局 + /leagues/{id}/matches 的历史列表（缓存 10 分钟）。
    /// 缓存、后台刷新和失败时的处理同 loadEsportsOverview；只有两个比赛列表都没拿到时才抛错。
    func loadLeagueDetail(base: String, apiKey: String, leagueId: String, force: Bool = false, onRefreshed: ((LeagueDetail) -> Void)? = nil, onStatus: ((LoadStatus) -> Void)? = nil) async throws -> LeagueDetail {
        // 编号只来自赛事数据，这里再限定成非负整数，防止拼出意外的接口地址
        guard let id = Int(leagueId.trimmingCharacters(in: .whitespacesAndNewlines)), id >= 0 else {
            throw NSError(domain: "D2Pulse", code: 400, userInfo: [NSLocalizedDescriptionKey: "无效的赛事编号"])
        }
        let target = String(id)
        let scope = LoadScope(allowStale: onRefreshed != nil && !force)
        let fetched = await fetchLeagueDetail(base: base, apiKey: apiKey, leagueId: target, scope: scope, force: force)
        if fetched.noMatches {
            if let reason = fetched.error { throw reason }
            throw NSError(domain: "D2Pulse", code: 502, userInfo: [NSLocalizedDescriptionKey: "赛事数据暂时拿不到，请稍后再试"])
        }
        finish(scope: scope, onRefreshed: onMain(onRefreshed), onStatus: onStatus) { scope in
            await self.fetchLeagueDetail(base: base, apiKey: apiKey, leagueId: target, scope: scope, force: false).value
        }
        return fetched.value
    }

    /// 把回调包一层：统一切到主线程再调用（页面在回调里直接写 @State）
    private func onMain<T>(_ handler: ((T) -> Void)?) -> ((T) -> Void)? {
        guard let handler = handler else { return nil }
        return { value in
            Task { @MainActor in handler(value) }
        }
    }

    // MARK: - 公开接口（本地缓存 + 后台刷新）

    func loadBoundCards(base: String, apiKey: String, accounts: [BoundAccount], onRefreshed: (([BoundAccountCard]) -> Void)? = nil, onStatus: ((LoadStatus) -> Void)? = nil) async -> [BoundAccountCard] {
        let scope = LoadScope(allowStale: onRefreshed != nil)
        let result = await fetchBoundCards(base: base, apiKey: apiKey, accounts: accounts, scope: scope)
        finish(scope: scope, onRefreshed: onRefreshed, onStatus: onStatus) { scope in
            await self.fetchBoundCards(base: base, apiKey: apiKey, accounts: accounts, scope: scope)
        }
        return result
    }

    func loadRelationsEnriched(base: String, apiKey: String, items: [RelationItem], onRefreshed: (([EnrichedRelation]) -> Void)? = nil, onStatus: ((LoadStatus) -> Void)? = nil) async -> [EnrichedRelation] {
        let scope = LoadScope(allowStale: onRefreshed != nil)
        let result = await fetchRelationsEnriched(base: base, apiKey: apiKey, items: items, scope: scope)
        finish(scope: scope, onRefreshed: onRefreshed, onStatus: onStatus) { scope in
            await self.fetchRelationsEnriched(base: base, apiKey: apiKey, items: items, scope: scope)
        }
        return result
    }

    func loadPlayerOverview(base: String, apiKey: String, accountId: String, mode: GameModeFilter, primaryId: String?, onRefreshed: ((PlayerOverview) -> Void)? = nil, onStatus: ((LoadStatus) -> Void)? = nil) async throws -> PlayerOverview {
        let scope = LoadScope(allowStale: onRefreshed != nil)
        let result = try await fetchPlayerOverview(base: base, apiKey: apiKey, accountId: accountId, mode: mode, primaryId: primaryId, scope: scope)
        finish(scope: scope, onRefreshed: onRefreshed, onStatus: onStatus) { scope in
            try await self.fetchPlayerOverview(base: base, apiKey: apiKey, accountId: accountId, mode: mode, primaryId: primaryId, scope: scope)
        }
        return result
    }

    func loadRadar(base: String, apiKey: String, accountId: String, mode: GameModeFilter, range: String, onRefreshed: ((RadarData) -> Void)? = nil, onStatus: ((LoadStatus) -> Void)? = nil) async -> RadarData {
        let scope = LoadScope(allowStale: onRefreshed != nil)
        let result = await fetchRadar(base: base, apiKey: apiKey, accountId: accountId, mode: mode, range: range, scope: scope)
        finish(scope: scope, onRefreshed: onRefreshed, onStatus: onStatus) { scope in
            await self.fetchRadar(base: base, apiKey: apiKey, accountId: accountId, mode: mode, range: range, scope: scope)
        }
        return result
    }

    func loadHeroes(base: String, apiKey: String, accountId: String, mode: GameModeFilter, onRefreshed: (([HeroStatItem]) -> Void)? = nil, onStatus: ((LoadStatus) -> Void)? = nil) async throws -> [HeroStatItem] {
        let scope = LoadScope(allowStale: onRefreshed != nil)
        let result = try await fetchHeroes(base: base, apiKey: apiKey, accountId: accountId, mode: mode, scope: scope)
        finish(scope: scope, onRefreshed: onRefreshed, onStatus: onStatus) { scope in
            try await self.fetchHeroes(base: base, apiKey: apiKey, accountId: accountId, mode: mode, scope: scope)
        }
        return result
    }

    func loadPeers(base: String, apiKey: String, accountId: String, onRefreshed: (([PeerStatItem]) -> Void)? = nil, onStatus: ((LoadStatus) -> Void)? = nil) async throws -> [PeerStatItem] {
        let scope = LoadScope(allowStale: onRefreshed != nil)
        let result = try await fetchPeers(base: base, apiKey: apiKey, accountId: accountId, scope: scope)
        finish(scope: scope, onRefreshed: onRefreshed, onStatus: onStatus) { scope in
            try await self.fetchPeers(base: base, apiKey: apiKey, accountId: accountId, scope: scope)
        }
        return result
    }

    /// 对局详情。force=true（下拉刷新）时跳过本地缓存重新向 OpenDota 拉取
    func loadMatchDetail(base: String, apiKey: String, matchId: String, force: Bool = false, onRefreshed: ((MatchDetail) -> Void)? = nil, onStatus: ((LoadStatus) -> Void)? = nil) async throws -> MatchDetail {
        let scope = LoadScope(allowStale: onRefreshed != nil && !force)
        let result = try await fetchMatchDetail(base: base, apiKey: apiKey, matchId: matchId, scope: scope, force: force)
        finish(scope: scope, onRefreshed: onRefreshed, onStatus: onStatus) { scope in
            try await self.fetchMatchDetail(base: base, apiKey: apiKey, matchId: matchId, scope: scope, force: false)
        }
        return result
    }

    func loadMetaHeroes(base: String, apiKey: String, roleFilter: String, onRefreshed: (([MetaHeroItem]) -> Void)? = nil, onStatus: ((LoadStatus) -> Void)? = nil) async throws -> [MetaHeroItem] {
        let scope = LoadScope(allowStale: onRefreshed != nil)
        let result = try await fetchMetaHeroes(base: base, apiKey: apiKey, roleFilter: roleFilter, scope: scope)
        finish(scope: scope, onRefreshed: onRefreshed, onStatus: onStatus) { scope in
            try await self.fetchMetaHeroes(base: base, apiKey: apiKey, roleFilter: roleFilter, scope: scope)
        }
        return result
    }

    /// 对局列表的一页：按模式 / 英雄 / 天数筛选，offset 分页。
    /// OpenDota 不支持按开黑人数筛选，那一项由调用方在结果里过滤。
    func loadMatchList(base: String, apiKey: String, accountId: String, mode: GameModeFilter, offset: Int, limit: Int = 20, heroId: Int? = nil, days: Int? = nil, onStatus: ((LoadStatus) -> Void)? = nil) async throws -> MatchPage {
        let scope = LoadScope(allowStale: false)
        let safeLimit = min(100, max(1, limit))
        var q = modeQuery(mode)
        q["limit"] = String(safeLimit)
        q["offset"] = String(max(0, offset))
        if let heroId = heroId { q["hero_id"] = String(heroId) }
        if let days = days { q["date"] = String(days) }
        let arr = (try await fetchJSON(base: base, apiKey: apiKey, path: "/players/\(accountId)/matches", query: q, scope: scope)) as? [[String: Any]] ?? []
        let list = arr.compactMap { parseMatchSummary($0) }
        let page = MatchPage(matches: list, offset: offset, hasMore: list.count >= safeLimit)
        finish(scope: scope, onRefreshed: nil, onStatus: onStatus) { _ in page }
        return page
    }

    /// 段位 / 参考分走势（见 RankTrendBuilder）：有段位变化历史就用它，否则用最近天梯对局的平均段位估算
    func loadRankTrend(base: String, apiKey: String, accountId: String, onStatus: ((LoadStatus) -> Void)? = nil) async throws -> RankTrend {
        let scope = LoadScope(allowStale: false)
        // 段位历史一天内不会变，缓存 1 小时；大多数玩家没有历史，OpenDota 返回空数组，不算失败
        async let ratingsTask: Any? = try? fetchJSON(base: base, apiKey: apiKey, path: "/players/\(accountId)/ratings", ttl: 3600, scope: scope)
        async let matchesTask: Any? = try? fetchJSON(base: base, apiKey: apiKey, path: "/players/\(accountId)/matches", query: ["lobby_type": "7", "limit": "100"], scope: scope)
        let ratings = await ratingsTask as? [[String: Any]]
        let matches = await matchesTask as? [[String: Any]]
        // 两个都失败（没有段位历史的玩家靠对局估算，对局列表也拿不到就真的没数据可画）：把错误抛给页面
        if ratings == nil && matches == nil {
            throw NSError(domain: "D2Pulse", code: 502, userInfo: [NSLocalizedDescriptionKey: "段位走势获取失败，请稍后再试"])
        }
        let trend = RankTrendBuilder.build(ratings: ratings, matches: matches)
        finish(scope: scope, onRefreshed: nil, onStatus: onStatus) { _ in trend }
        return trend
    }

    // MARK: - 英雄资料 / 物品资料（v1.5.0）

    /// Valve 官方数据（中文技能 / 天赋 / 背景故事 / 补丁说明），自带磁盘缓存
    private let valve = ValveClient()

    /// 位置表的缓存键（内存和磁盘共用）；算好的位置表存 12 小时
    private static let positionsKey = "d2pulse://board/positions"
    private static let positionTTL: TimeInterval = 12 * 3600
    private var positionWaiters: [([Int: Int]) -> Void] = []
    private var positionJob: Task<Void, Never>? = nil

    /// OpenDota 常量（技能顺序 / 图标 / 英文兜底 / 技能编号）：内容基本不变，缓存 7 天；拿不到（离线且从未缓存过）返回 nil
    private func odConstant(_ name: String, base: String, apiKey: String) async -> Any? {
        try? await fetchJSON(base: base, apiKey: apiKey, path: "/constants/\(name)", ttl: 7 * 86_400)
    }

    /// 英雄榜：OpenDota heroStats 的分段位胜率 / 选择率 + 位置 + 分级（整理规则见 HeroLibrary.buildHeroBoard）。
    /// bracket：nil 全部 / 1~8；position：0 不限 / 1~5；sort：win | pick。
    /// 位置表第一次要 128 个请求，先返回按定位猜的一份，后台算好后通过 onPositions 通知页面重算
    func loadHeroBoard(bracket: Int?, position: Int, sort: String, base: String, apiKey: String, force: Bool = false, onPositions: (([Int: Int]) -> Void)? = nil) async throws -> HeroBoard {
        let raw = try await fetchJSON(base: base, apiKey: apiKey, path: "/heroStats", ttl: 4 * 3600, force: force)
        let rows = (raw as? [[String: Any]]) ?? []
        let positions = await positionTable(rows: rows, base: base, apiKey: apiKey, onReady: onPositions)
        // 内置表没有的英雄（新英雄）才去 Valve 的英雄列表拿中文名
        var zhNames: [Int: String] = [:]
        if rows.contains(where: { !DotaMeta.hasHero(intVal($0["id"]) ?? 0) }) {
            for h in await valveHeroList() {
                if let id = intVal(h["id"]), let name = h["name_loc"] as? String, !name.isEmpty { zhNames[id] = name }
            }
        }
        return HeroLibrary.buildHeroBoard(rows: rows, positions: positions, zhNames: zhNames, bracket: bracket, position: position, sort: sort)
    }

    /// Valve 的英雄列表（中文名），拿不到返回空数组
    private func valveHeroList() async -> [[String: Any]] {
        (try? await valve.heroListZh()) ?? []
    }

    /// 某个补丁的改动说明，拿不到返回 nil
    private func valvePatchNotes(_ version: String) async -> [String: Any]? {
        try? await valve.patchNotes(version: version)
    }

    /// 英雄资料（概况）：Valve 的中文数据 + OpenDota 常量（技能顺序 / 图标 / 英文兜底）+ heroStats（胜率）。
    /// Valve 拿不到（被墙 / 超时 / 没有缓存）不算失败：用 OpenDota 的英文拼一份。两边都没有这个英雄才抛错
    func loadHeroInfo(heroId: Int, base: String, apiKey: String, force: Bool = false) async throws -> HeroInfo {
        // async let 的初始化表达式里不写 try?（语法检查器对这个写法有已知缺口），拿不到的都返回 nil
        async let valveHero = valveHeroData(heroId, force: force)
        async let heroAbilities = odConstant("hero_abilities", base: base, apiKey: apiKey)
        async let abilities = odConstant("abilities", base: base, apiKey: apiKey)
        async let statsRows = optionalJSON(base: base, apiKey: apiKey, path: "/heroStats", ttl: 4 * 3600, force: force)
        let valveData = await valveHero
        let ha = await heroAbilities
        let ab = await abilities
        let stats = await statsRows
        var zhName: String? = nil
        if !DotaMeta.hasHero(heroId) {
            zhName = await valveHeroList().first { intVal($0["id"]) == heroId }.flatMap { $0["name_loc"] as? String }
        }
        guard let info = HeroLibrary.buildHeroInfo(heroId: heroId, valve: valveData, heroAbilities: ha, abilities: ab, statsRows: stats, zhName: zhName) else {
            throw NSError(domain: "D2Pulse", code: 502, userInfo: [NSLocalizedDescriptionKey: "暂时拿不到这个英雄的资料，请稍后再试"])
        }
        return info
    }

    /// Valve 的英雄资料，拿不到（被墙 / 超时 / 没有缓存）返回 nil
    private func valveHeroData(_ heroId: Int, force: Bool = false) async -> [String: Any]? {
        try? await valve.heroData(heroId: heroId, force: force)
    }

    /// 不抛错的取法：拿不到（离线且从未缓存过）返回 nil
    private func optionalJSON(base: String, apiKey: String, path: String, query: [String: String] = [:], ttl: TimeInterval, force: Bool = false) async -> Any? {
        try? await fetchJSON(base: base, apiKey: apiKey, path: path, query: query, ttl: ttl, force: force)
    }

    // MARK: - 每周战报 / 迷乱奇境（v1.5.1）

    /// 每周战报（整理规则见 Reports.buildWeeklyReport）：最近 500 场对局（缓存和其它对局列表接口一样，4 分钟）
    /// + 段位变化历史 /ratings（缓存 1 小时，和段位走势共用一份）。拿不到对局列表返回 nil；段位历史拿不到按空算
    func loadWeeklyReport(accountId: String, base: String, apiKey: String, force: Bool = false) async -> WeeklyReport? {
        async let matches = optionalJSON(base: base, apiKey: apiKey, path: "/players/\(accountId)/matches", query: ["limit": "500"], ttl: 240, force: force)
        async let ratings = optionalJSON(base: base, apiKey: apiKey, path: "/players/\(accountId)/ratings", ttl: 3600, force: force)
        let m = await matches
        let r = await ratings
        return Reports.buildWeeklyReport(accountId: accountId, matches: m as? [[String: Any]], ratings: r as? [[String: Any]])
    }

    /// 迷乱奇境（整理规则见 Reports.buildEventReport）：活动模式（game_mode 19）最近 100 场，缓存 4 分钟。
    /// 不带 significant=0 OpenDota 不返回活动局
    func loadEventReport(accountId: String, base: String, apiKey: String, force: Bool = false) async -> EventReport? {
        let rows = await optionalJSON(
            base: base, apiKey: apiKey, path: "/players/\(accountId)/matches",
            query: ["game_mode": String(Reports.eventMode), "limit": "100", "significant": "0"], ttl: 240, force: force
        )
        return Reports.buildEventReport(accountId: accountId, rows: rows as? [[String: Any]])
    }

    /// 克制：OpenDota matchups（advantage 高的 = 这个英雄好打的）
    func loadHeroCounters(heroId: Int, base: String, apiKey: String, force: Bool = false) async throws -> HeroCounters {
        let rows = try await fetchJSON(base: base, apiKey: apiKey, path: "/heroes/\(heroId)/matchups", ttl: 12 * 3600, force: force)
        return HeroLibrary.buildCounters(rows: rows)
    }

    /// 攻略：OpenDota 的出装统计 + 胜率随时长。任一个拿不到就按空的处理，不抛错
    func loadHeroBuilds(heroId: Int, base: String, apiKey: String) async -> HeroBuilds {
        async let popularity = optionalJSON(base: base, apiKey: apiKey, path: "/heroes/\(heroId)/itemPopularity", ttl: 86_400)
        async let durations = optionalJSON(base: base, apiKey: apiKey, path: "/heroes/\(heroId)/durations", ttl: 86_400)
        let pop = await popularity
        let dur = await durations
        return HeroLibrary.buildBuilds(popularity: pop, durations: dur)
    }

    /// 改动：最近若干个补丁里这个英雄的改动。补丁列表拿不到（离线且从未缓存过）才抛错，单个补丁说明拿不到就跳过
    func loadHeroChanges(heroId: Int, base: String, apiKey: String) async throws -> HeroChanges {
        let patches = try await valve.patchList()
        let abilityIds = ((await odConstant("ability_ids", base: base, apiKey: apiKey)) as? [String: Any]) ?? [:]
        let abilities = ((await odConstant("abilities", base: base, apiKey: apiKey)) as? [String: Any]) ?? [:]
        let valveHero = await valveHeroData(heroId)
        var out: [HeroChangePatch] = []
        // 列表旧 → 新，从最新的开始看：最多看 14 个补丁，凑够 8 个有改动的为止
        let newest = Array(patches.reversed().prefix(14))
        for p in newest {
            if out.count >= 8 { break }
            let version = (p["patch_number"] as? String) ?? ""
            guard !version.isEmpty, let notes = await valvePatchNotes(version) else { continue }
            let heroNotes = HeroLibrary.shapeHeroChanges(heroId: heroId, notes: notes, abilityIds: abilityIds, abilities: abilities, valveHero: valveHero)
            if heroNotes.isEmpty { continue }
            out.append(HeroChangePatch(version: version, date: HeroLibrary.patchDate(int64Val(p["patch_timestamp"]) ?? 0), notes: heroNotes))
        }
        return HeroChanges(patches: out)
    }

    /// 一件物品的胜率：OpenDota itemTimings 各行 games / wins 加总（只覆盖会"做出来"的装备；消耗品没有样本 → nil）。
    /// 命中缓存立即返回；真发了请求的随后等 1.2 秒再返回，列表里几十件物品一件一件来，别占满 OpenDota 每分钟 60 次的额度
    func loadItemRate(itemId: Int, base: String, apiKey: String) async -> ItemLibrary.Rate? {
        guard let info = ItemInfo.items[itemId], ItemLibrary.canHaveRate(info) else { return nil }
        if let url = try? buildUrl(base: base, apiKey: apiKey, path: "/scenarios/itemTimings", query: ["item": info.key]) {
            let key = url.absoluteString
            let now = Date()
            if let hit = cache[key], now < hit.expiresAt {
                return ItemLibrary.summarizeRate(try? JSONSerialization.jsonObject(with: hit.data))
            }
            if let hit = disk.get(key), now < hit.freshUntil {
                cache[key] = CacheEntry(data: hit.data, expiresAt: hit.freshUntil)
                return ItemLibrary.summarizeRate(try? JSONSerialization.jsonObject(with: hit.data))
            }
        }
        let rows = (try? await fetchJSON(base: base, apiKey: apiKey, path: "/scenarios/itemTimings", query: ["item": info.key], ttl: 86_400)) as? [[String: Any]]
        try? await Task.sleep(nanoseconds: 1_200_000_000)
        return ItemLibrary.summarizeRate(rows)
    }

    /// 这件物品在最近若干补丁里的改动（物品栏 / 中立物品栏）。补丁列表拿不到才抛错
    func loadItemChanges(itemId: Int, base: String, apiKey: String) async throws -> [ItemLibrary.ChangePatch] {
        let patches = try await valve.patchList()
        var out: [ItemLibrary.ChangePatch] = []
        for p in patches.reversed().prefix(12) {
            if out.count >= 6 { break }
            let version = (p["patch_number"] as? String) ?? ""
            guard !version.isEmpty, let notes = await valvePatchNotes(version) else { continue }
            let lines = ItemLibrary.shapeItemChanges(itemId: itemId, notes: notes)
            if lines.isEmpty { continue }
            out.append(ItemLibrary.ChangePatch(version: version, date: HeroLibrary.patchDate(int64Val(p["patch_timestamp"]) ?? 0), notes: lines))
        }
        return out
    }

    /// 本地（内存 / 磁盘）还没有过期的位置表
    private func storedPositions() -> [Int: Int]? {
        let now = Date()
        if let hit = cache[Self.positionsKey], now < hit.expiresAt {
            return decodePositions(hit.data)
        }
        if let hit = disk.get(Self.positionsKey), now < hit.freshUntil {
            cache[Self.positionsKey] = CacheEntry(data: hit.data, expiresAt: hit.freshUntil)
            return decodePositions(hit.data)
        }
        return nil
    }

    private func decodePositions(_ data: Data) -> [Int: Int]? {
        guard let obj = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] else { return nil }
        var map: [Int: Int] = [:]
        for (k, v) in obj {
            if let id = Int(k), let n = intVal(v) { map[id] = n }
        }
        return map
    }

    /// 位置（1 优势路 / 2 中路 / 3 劣势路 / 4 半辅助 / 5 纯辅助）：OpenDota 的 laneRoles 统计里这个英雄走得最多的那条路，
    /// 辅助英雄再按定位区分半辅助 / 纯辅助（走优势路的是纯辅助，走劣势路 / 游走的是半辅助）。
    /// 128 个英雄各要一次请求，所以先用定位猜一份（辅助 5 / 核心 1）返回，同一个后台任务里逐个算（每 1.1 秒一个），
    /// 算好的一致存 12 小时，并通过 onReady 交给页面重算（规则和服务端 heroBoard.js 的 getPositionMap 一致）
    private func positionTable(rows: [[String: Any]], base: String, apiKey: String, onReady: (([Int: Int]) -> Void)?) async -> [Int: Int] {
        if let stored = storedPositions() { return stored }
        if let onReady = onReady { positionWaiters.append(onReady) }
        var fallback: [Int: Int] = [:]
        for h in rows {
            fallback[intVal(h["id"]) ?? 0] = Self.isSupport(h) ? 5 : 1
        }
        if positionJob == nil {
            positionJob = Task {
                let map = await self.computePositions(rows: rows, base: base, apiKey: apiKey)
                self.finishPositions(map)
            }
        }
        return fallback
    }

    /// 这个英雄是不是辅助（OpenDota 的定位里有 Support、没有 Carry）
    private static func isSupport(_ h: [String: Any]) -> Bool {
        let roles = (h["roles"] as? [String]) ?? []
        return roles.contains("Support") && !roles.contains("Carry")
    }

    private func computePositions(rows: [[String: Any]], base: String, apiKey: String) async -> [Int: Int] {
        var map: [Int: Int] = [:]
        for h in rows {
            let id = intVal(h["id"]) ?? 0
            guard DotaMeta.heroKey(id) != nil else { continue }
            let raw: Any
            do {
                // 命中缓存的不用等；真发了请求的 pacedJSON 已经留了 1.1 秒
                raw = try await pacedJSON(base: base, apiKey: apiKey, path: "/scenarios/laneRoles", query: ["hero_id": String(id)], ttl: Self.positionTTL)
            } catch {
                // 被限流：等一分钟再继续
                if (error as NSError).code == 429 {
                    try? await Task.sleep(nanoseconds: 60_000_000_000)
                }
                continue
            }
            var games: [Int: Int] = [:]
            for r in (raw as? [[String: Any]]) ?? [] {
                let lane = intVal(r["lane_role"]) ?? 0
                games[lane, default: 0] += intVal(r["games"]) ?? 0
            }
            // 走得最多的那条路；场数一样时取编号小的那条（JS 的键是按编号排的，稳定排序后也是它）
            let main = games.keys.sorted().max { (games[$0] ?? 0) < (games[$1] ?? 0) } ?? 0
            if Self.isSupport(h) {
                map[id] = main == 1 ? 5 : 4
            } else {
                map[id] = main == 2 ? 2 : (main == 3 ? 3 : 1)
            }
        }
        return map
    }

    private func finishPositions(_ map: [Int: Int]) {
        positionJob = nil
        let waiters = positionWaiters
        positionWaiters.removeAll()
        // 大部分没算出来（离线、被限流）：不存，下次再算
        guard map.count > 60 else { return }
        var obj: [String: Int] = [:]
        for (id, pos) in map { obj[String(id)] = pos }
        if let data = try? JSONSerialization.data(withJSONObject: obj) {
            let ttl = Self.positionTTL
            cache[Self.positionsKey] = CacheEntry(data: data, expiresAt: Date().addingTimeInterval(ttl))
            disk.put(Self.positionsKey, data: data, freshFor: ttl)
        }
        guard !waiters.isEmpty else { return }
        Task { @MainActor in waiters.forEach { $0(map) } }
    }

    // MARK: - 内部实现

    func searchPlayers(base: String, apiKey: String, query: String) async throws -> [SearchCandidate] {
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty else { return [] }
        if let direct = DotaMeta.normalizeAccountId(q) {
            let prof = (try? await fetchJSON(base: base, apiKey: apiKey, path: "/players/\(direct)")) as? [String: Any]
            let rank = DotaMeta.decodeRankTier(intVal(prof?["rank_tier"]), leaderboardRank: intVal(prof?["leaderboard_rank"]))
            let name = ((prof?["profile"] as? [String: Any])?["personaname"] as? String) ?? "玩家 \(direct)"
            return [SearchCandidate(accountId: direct, personaName: name, rankShort: rank.rankShort, exact: true)]
        }
        let arr = (try await fetchJSON(base: base, apiKey: apiKey, path: "/search", query: ["q": q], ttl: 120)) as? [[String: Any]] ?? []
        return arr.prefix(12).compactMap { o in
            guard let id = int64Val(o["account_id"]) else { return nil }
            let name = (o["personaname"] as? String) ?? "玩家 \(id)"
            return SearchCandidate(accountId: String(id), personaName: name, rankShort: "", exact: false)
        }
    }

    private func fetchBoundCards(base: String, apiKey: String, accounts: [BoundAccount], scope: LoadScope?) async -> [BoundAccountCard] {
        var result: [BoundAccountCard] = []
        for acc in accounts {
            async let profAny = try? fetchJSON(base: base, apiKey: apiKey, path: "/players/\(acc.accountId)", scope: scope)
            // 和玩家页"天梯"页签是同一个请求（最近 20 场天梯），两处共用一份缓存，估算样本也才完全一样
            async let matchesAny = try? fetchJSON(base: base, apiKey: apiKey, path: "/players/\(acc.accountId)/matches", query: modeQuery(.ranked).merging(["limit": "20"], uniquingKeysWith: { _, b in b }), scope: scope)

            let prof = await profAny as? [String: Any]
            let matches = (await matchesAny as? [[String: Any]]) ?? []
            let profileObj = prof?["profile"] as? [String: Any]
            let rankTier = intVal(prof?["rank_tier"])
            let leaderboardRank = intVal(prof?["leaderboard_rank"])
            let rank = DotaMeta.decodeRankTier(rankTier, leaderboardRank: leaderboardRank)
            let recent10 = matches.prefix(10).compactMap { parseMatchSummary($0) }
            let recentWin = recent10.filter(\.win).count
            let recentLose = recent10.count - recentWin
            // 天梯分自动估算（见 MmrEstimator）：段位参考区间为准绳，结合最近天梯胜负（±25/场）与对局平均段位
            let mmr = MmrEstimator.estimate(rankTier: rankTier, leaderboardRank: leaderboardRank, rankedMatches: toMmrSamples(matches))

            result.append(BoundAccountCard(
                account: acc,
                personaName: (profileObj?["personaname"] as? String) ?? "玩家 \(acc.accountId)",
                rankShort: rank.rankShort,
                rankTag: rank.tag,
                displayMmr: mmr.mmr,
                weekWin: recentWin,
                weekLose: recentLose,
                recentOutcomes: recent10.map(\.win),
                avatarUrl: (profileObj?["avatarfull"] as? String) ?? "",
                recentMatches: recent10,
                rankTier: rankTier,
                leaderboardRank: leaderboardRank
            ))
        }
        return result
    }

    private func fetchRelationsEnriched(base: String, apiKey: String, items: [RelationItem], scope: LoadScope?) async -> [EnrichedRelation] {
        var out: [EnrichedRelation] = []
        for item in items {
            let prof = (try? await fetchJSON(base: base, apiKey: apiKey, path: "/players/\(item.accountId)", scope: scope)) as? [String: Any]
            let rank = DotaMeta.decodeRankTier(intVal(prof?["rank_tier"]), leaderboardRank: intVal(prof?["leaderboard_rank"]))
            let name = ((prof?["profile"] as? [String: Any])?["personaname"] as? String) ?? "玩家 \(item.accountId)"
            out.append(EnrichedRelation(item: item, personaName: name, rankShort: rank.rankShort, rankTag: rank.tag, rankTier: intVal(prof?["rank_tier"]), leaderboardRank: intVal(prof?["leaderboard_rank"])))
        }
        return out
    }

    // 账号资料：拿到 / 404（账号不存在或未收录）/ 其他错误
    private func fetchProfile(base: String, apiKey: String, accountId: String, scope: LoadScope?) async -> FetchResult<[String: Any]> {
        do {
            guard let prof = try await fetchJSON(base: base, apiKey: apiKey, path: "/players/\(accountId)", scope: scope) as? [String: Any] else {
                return .failed(NSError(domain: "D2Pulse", code: 502, userInfo: [NSLocalizedDescriptionKey: "账号资料格式错误"]))
            }
            return .ok(prof)
        } catch {
            return classify(error)
        }
    }

    // 玩家的对局列表：拿到 / 404 / 其他错误
    private func fetchMatchSummaries(base: String, apiKey: String, accountId: String, query: [String: String], scope: LoadScope?) async -> FetchResult<[[String: Any]]> {
        do {
            guard let list = try await fetchJSON(base: base, apiKey: apiKey, path: "/players/\(accountId)/matches", query: query, scope: scope) as? [[String: Any]] else {
                return .failed(NSError(domain: "D2Pulse", code: 502, userInfo: [NSLocalizedDescriptionKey: "对局列表格式错误"]))
            }
            return .ok(list)
        } catch {
            return classify(error)
        }
    }

    private func fetchPlayerOverview(base: String, apiKey: String, accountId: String, mode: GameModeFilter, primaryId: String?, scope: LoadScope?) async throws -> PlayerOverview {
        let q = modeQuery(mode)
        // 账号不存在时 OpenDota 对资料和对局列表都返回 404：当作"查不到资料"交给页面区分展示，其他错误照常抛出。
        // 对局列表拉取失败不能当成"没有对局"（页面会把它当成真相），所以不用 try? 吞掉错误
        async let profTask: FetchResult<[String: Any]> = fetchProfile(base: base, apiKey: apiKey, accountId: accountId, scope: scope)
        async let modeWlAny = try? fetchJSON(base: base, apiKey: apiKey, path: "/players/\(accountId)/wl", query: q, scope: scope)
        async let allWlAny = try? fetchJSON(base: base, apiKey: apiKey, path: "/players/\(accountId)/wl", scope: scope)
        async let matchesTask: FetchResult<[[String: Any]]> = fetchMatchSummaries(base: base, apiKey: apiKey, accountId: accountId, query: q.merging(["limit": "20"], uniquingKeysWith: { _, b in b }), scope: scope)
        // 天梯分的自动估算要用天梯对局（见 MmrEstimator）：天梯页签直接用页面的对局列表，
        // 其他模式另外取最近 20 场天梯对局（和天梯页签是同一个请求，有缓存）；失败就只按段位估算。
        // async let 只捕获不可变的值
        let rankedQuery = modeQuery(.ranked).merging(["limit": "20"], uniquingKeysWith: { _, b in b })
        let isRanked = mode == .ranked
        async let rankedAny: Any? = {
            if isRanked { return nil }
            return try? await fetchJSON(base: base, apiKey: apiKey, path: "/players/\(accountId)/matches", query: rankedQuery, scope: scope)
        }()
        async let peerAny: Any? = {
            if let pid = primaryId, !pid.isEmpty, pid != accountId {
                return try? await fetchJSON(base: base, apiKey: apiKey, path: "/players/\(pid)/wl", query: ["included_account_id": accountId], scope: scope)
            }
            return nil
        }()

        let profResult = await profTask
        let prof: [String: Any]
        switch profResult {
        case .ok(let p): prof = p
        case .notFound: prof = [:]
        case .failed(let error): throw error
        }
        let profileObj = prof["profile"] as? [String: Any]
        let rankTier = intVal(prof["rank_tier"])
        let leaderboardRank = intVal(prof["leaderboard_rank"])
        let rank = DotaMeta.decodeRankTier(rankTier, leaderboardRank: leaderboardRank)

        let mWl = await modeWlAny as? [String: Any]
        let aWl = await allWlAny as? [String: Any]
        let modeWin = intVal(mWl?["win"]) ?? 0
        let modeLose = intVal(mWl?["lose"]) ?? 0
        let modeTotal = modeWin + modeLose
        let modeWr = modeTotal > 0 ? ((Double(modeWin) * 1000.0 / Double(modeTotal)).rounded() / 10.0) : 0.0
        let allTotal = (intVal(aWl?["win"]) ?? 0) + (intVal(aWl?["lose"]) ?? 0)

        let matchesResult = await matchesTask
        let rawMatches: [[String: Any]]
        switch matchesResult {
        case .ok(let list): rawMatches = list
        case .notFound: rawMatches = []
        case .failed(let error): throw error
        }
        let matches = rawMatches.compactMap { parseMatchSummary($0) }
        let eval = DotaMeta.evaluateRecent(matches)

        // 天梯分自动估算（见 MmrEstimator）：段位参考区间为准绳，结合最近天梯胜负（±25/场）与对局平均段位
        let rankedExtra = (await rankedAny as? [[String: Any]]) ?? []
        let rankedRaw = isRanked ? rawMatches : rankedExtra
        let mmr = MmrEstimator.estimate(
            rankTier: rankTier,
            leaderboardRank: leaderboardRank,
            rankedMatches: toMmrSamples(rankedRaw)
        )

        let hasProfile = int64Val(profileObj?["account_id"]) != nil
        let isPublic = hasProfile && (allTotal > 0 || !matches.isEmpty)

        var peerWithMe: PeerWithMe? = nil
        if let pObj = await peerAny as? [String: Any] {
            let pw = intVal(pObj["win"]) ?? 0
            let pl = intVal(pObj["lose"]) ?? 0
            if pw + pl > 0 {
                peerWithMe = PeerWithMe(wins: pw, losses: pl, total: pw + pl, winRate: ((Double(pw) * 1000.0 / Double(pw + pl)).rounded() / 10.0))
            }
        }

        return PlayerOverview(
            accountId: accountId,
            isPublic: isPublic,
            hasProfile: hasProfile,
            personaName: (profileObj?["personaname"] as? String) ?? "玩家 \(accountId)",
            rankName: rank.rankName,
            rankShort: rank.rankShort,
            rankTag: rank.tag,
            // 天梯分是自动估算的（段位 + 最近天梯对局），页面上显示为 ≈ 数值
            displayMmr: mmr.mmr,
            totalMatches: modeTotal,
            wins: modeWin,
            winRate: modeWr,
            evaluation: eval,
            matches: matches,
            peerWithMe: peerWithMe,
            avatarUrl: (profileObj?["avatarfull"] as? String) ?? "",
            rankTier: rankTier,
            leaderboardRank: leaderboardRank,
            mmrRefRange: mmr.refRange,
            recentMmrDelta: mmr.recentDelta
        )
    }

    private func fetchRadar(base: String, apiKey: String, accountId: String, mode: GameModeFilter, range: String, scope: LoadScope?) async -> RadarData {
        var query = modeQuery(mode)
        if range != "all" { query["limit"] = range }
        // 并发执行的 async let 只捕获不可变的值
        let q = query
        async let totalsAny = try? fetchJSON(base: base, apiKey: apiKey, path: "/players/\(accountId)/totals", query: q, ttl: 600, scope: scope)
        async let wlAny = try? fetchJSON(base: base, apiKey: apiKey, path: "/players/\(accountId)/wl", query: q, ttl: 600, scope: scope)

        let arr = (await totalsAny as? [[String: Any]]) ?? []
        var map: [String: Double] = [:]
        for row in arr {
            guard let field = row["field"] as? String,
                  let n = doubleVal(row["n"]), n > 0,
                  let sum = doubleVal(row["sum"]) else { continue }
            map[field] = sum / n
        }
        let wl = await wlAny as? [String: Any]
        let w = intVal(wl?["win"]) ?? 0
        let l = intVal(wl?["lose"]) ?? 0
        let wr = (w + l) > 0 ? (Double(w) * 100.0 / Double(w + l)) : 50.0
        return DotaMeta.computeRadar(map, winRatePct: wr)
    }

    private func fetchHeroes(base: String, apiKey: String, accountId: String, mode: GameModeFilter, scope: LoadScope?) async throws -> [HeroStatItem] {
        let arr = (try await fetchJSON(base: base, apiKey: apiKey, path: "/players/\(accountId)/heroes", query: modeQuery(mode), ttl: 600, scope: scope)) as? [[String: Any]] ?? []
        return arr.compactMap { o -> HeroStatItem? in
            guard let hid = intVal(o["hero_id"]), let games = intVal(o["games"]), games > 0 else { return nil }
            let wins = intVal(o["win"]) ?? 0
            let meta = DotaMeta.getHero(hid)
            return HeroStatItem(heroId: hid, name: meta.name, short: meta.short, colorHex: meta.colorHex, heroIconUrl: DotaMeta.heroIconUrl(hid), games: games, wins: wins, winRate: ((Double(wins) * 1000.0 / Double(games)).rounded() / 10.0))
        }.prefix(20).map { $0 }
    }

    private func fetchPeers(base: String, apiKey: String, accountId: String, scope: LoadScope?) async throws -> [PeerStatItem] {
        let arr = (try await fetchJSON(base: base, apiKey: apiKey, path: "/players/\(accountId)/peers", ttl: 600, scope: scope)) as? [[String: Any]] ?? []
        return arr.prefix(20).compactMap { o in
            guard let id = int64Val(o["account_id"]) else { return nil }
            let g = intVal(o["with_games"]) ?? 0
            let w = intVal(o["with_win"]) ?? 0
            let wr = g > 0 ? ((Double(w) * 1000.0 / Double(g)).rounded() / 10.0) : 0.0
            let ag = intVal(o["against_games"]) ?? 0
            let aw = intVal(o["against_win"]) ?? 0
            let awr = ag > 0 ? ((Double(aw) * 1000.0 / Double(ag)).rounded() / 10.0) : 0.0
            return PeerStatItem(accountId: String(id), personaName: (o["personaname"] as? String) ?? "玩家 \(id)", withGames: g, withWins: w, winRate: wr, againstGames: ag, againstWins: aw, againstWinRate: awr, rankTier: intVal(o["rank_tier"]), leaderboardRank: intVal(o["leaderboard_rank"]))
        }
    }

    private func fetchMatchDetail(base: String, apiKey: String, matchId: String, scope: LoadScope?, force: Bool = false) async throws -> MatchDetail {
        // 对局详情和装备清单并行取；清单拿不到（离线且从未缓存过）也不影响对局展示
        async let detailAny = fetchJSON(base: base, apiKey: apiKey, path: "/matches/\(matchId)", scope: scope, force: force)
        async let catalogAny = itemCatalog(base: base, apiKey: apiKey, scope: scope)
        let o = (try await detailAny as? [String: Any]) ?? [:]
        let catalog = await catalogAny
        let players = (o["players"] as? [[String: Any]]) ?? []
        let radWin = (o["radiant_win"] as? Bool) ?? false

        struct TempP {
            let slot: Int
            let tfp: Double?
            let detail: MatchPlayerDetail
        }

        let rawList: [TempP] = players.map { p in
            let slot = intVal(p["player_slot"]) ?? 0
            let heroId = intVal(p["hero_id"]) ?? 0
            let hero = DotaMeta.getHero(heroId)
            let accId = int64Val(p["account_id"]).map(String.init)
            func itemOf(_ id: Int) -> MatchItem {
                let meta = DotaMeta.getItemMeta(id, catalog: catalog)
                return MatchItem(id: meta.id, name: meta.name, iconUrl: DotaMeta.itemIconUrl(meta.icon))
            }
            // 空格为 0；A 杖 / 魔晶不占装备格，用玩家身上的标记补上（108 = A杖，609 = 魔晶）
            var itemIds = Array(["item_0", "item_1", "item_2", "item_3", "item_4", "item_5"].compactMap { intVal(p[$0]) }.filter { $0 > 0 }.prefix(6))
            if (intVal(p["aghanims_scepter"]) ?? 0) > 0 { itemIds.append(108) }
            if (intVal(p["aghanims_shard"]) ?? 0) > 0 { itemIds.append(609) }
            let items: [MatchItem] = itemIds.map { itemOf($0) }
            // 中立物品和背包道具不占身上的 6 格
            let neutralItem: MatchItem? = (intVal(p["item_neutral"]) ?? 0) > 0 ? itemOf(intVal(p["item_neutral"])!) : nil
            let backpack: [MatchItem] = ["backpack_0", "backpack_1", "backpack_2"].compactMap { intVal(p[$0]) }.filter { $0 > 0 }.map { itemOf($0) }
            // 同英雄玩家里的数据百分位（OpenDota benchmarks，0~1 → 0~100 的整数）
            var benchmarks: [String: Int] = [:]
            if let bench = p["benchmarks"] as? [String: Any] {
                for key in ["gold_per_min", "xp_per_min", "kills_per_min", "assists_per_min", "last_hits_per_min", "hero_damage_per_min", "tower_damage"] {
                    if let pct = (bench[key] as? [String: Any]).flatMap({ doubleVal($0["pct"]) }) {
                        benchmarks[key] = min(100, max(0, Int((pct * 100.0).rounded())))
                    }
                }
            }
            // 段位是玩家"当前"的段位（OpenDota 查询时关联出来的）；party_size 是所在开黑组的人数
            let rankTier = intVal(p["rank_tier"])
            let rank = DotaMeta.decodeRankTier(rankTier, leaderboardRank: intVal(p["leaderboard_rank"]))
            let hasRank = (rankTier ?? 0) >= 10

            var dmgTaken: Int? = nil
            if let dtDict = p["damage_taken"] as? [String: Any] {
                dmgTaken = dtDict.values.reduce(0) { $0 + (intVal($1) ?? 0) }
            }
            let tfp = doubleVal(p["teamfight_participation"]).map { $0 * 100.0 }
            let nw = intVal(p["net_worth"]) ?? (intVal(p["total_gold"]) ?? 0)

            return TempP(slot: slot, tfp: tfp, detail: MatchPlayerDetail(
                accountId: accId,
                isPublic: accId != nil,
                name: (p["personaname"] as? String) ?? (accId != nil ? "玩家 \(accId!)" : "匿名玩家"),
                heroName: hero.name,
                heroShort: hero.short,
                heroColorHex: hero.colorHex,
                heroIconUrl: DotaMeta.heroIconUrl(heroId),
                level: intVal(p["level"]) ?? 1,
                kills: intVal(p["kills"]) ?? 0,
                deaths: intVal(p["deaths"]) ?? 0,
                assists: intVal(p["assists"]) ?? 0,
                gpm: intVal(p["gold_per_min"]) ?? 0,
                xpm: intVal(p["xp_per_min"]) ?? 0,
                netWorth: nw,
                lastHits: intVal(p["last_hits"]) ?? 0,
                denies: intVal(p["denies"]) ?? 0,
                heroDamage: intVal(p["hero_damage"]) ?? 0,
                damageTaken: dmgTaken,
                towerDamage: intVal(p["tower_damage"]) ?? 0,
                heroHealing: intVal(p["hero_healing"]) ?? 0,
                killParticipation: 0,
                dmgSharePct: 0,
                obsPlaced: intVal(p["obs_placed"]) ?? 0,
                senPlaced: intVal(p["sen_placed"]) ?? 0,
                badges: [],
                items: items,
                rankTier: rankTier,
                rankShort: hasRank ? rank.rankShort : "",
                estimatedMmr: hasRank ? rank.estimatedMmr : nil,
                partySize: max(1, intVal(p["party_size"]) ?? 1),
                neutralItem: neutralItem,
                backpack: backpack,
                benchmarks: benchmarks,
                heroId: heroId
            ))
        }

        let radRaw = rawList.filter { $0.slot < 128 }
        let direRaw = rawList.filter { $0.slot >= 128 }
        let radScore = intVal(o["radiant_score"]) ?? radRaw.reduce(0) { $0 + $1.detail.kills }
        let direScore = intVal(o["dire_score"]) ?? direRaw.reduce(0) { $0 + $1.detail.kills }
        let radTotalDmg = max(1, radRaw.reduce(0) { $0 + $1.detail.heroDamage })
        let direTotalDmg = max(1, direRaw.reduce(0) { $0 + $1.detail.heroDamage })

        // 新字段在两次"复制并改写"里原样带过去
        func extras(_ p: MatchPlayerDetail, badges: [String], kp: Double, share: Double) -> MatchPlayerDetail {
            MatchPlayerDetail(
                accountId: p.accountId, isPublic: p.isPublic, name: p.name,
                heroName: p.heroName, heroShort: p.heroShort, heroColorHex: p.heroColorHex, heroIconUrl: p.heroIconUrl,
                level: p.level, kills: p.kills, deaths: p.deaths, assists: p.assists,
                gpm: p.gpm, xpm: p.xpm, netWorth: p.netWorth, lastHits: p.lastHits, denies: p.denies,
                heroDamage: p.heroDamage, damageTaken: p.damageTaken, towerDamage: p.towerDamage, heroHealing: p.heroHealing,
                killParticipation: kp, dmgSharePct: share, obsPlaced: p.obsPlaced, senPlaced: p.senPlaced,
                badges: badges, items: p.items,
                rankTier: p.rankTier, rankShort: p.rankShort, estimatedMmr: p.estimatedMmr, partySize: p.partySize,
                neutralItem: p.neutralItem, backpack: p.backpack, benchmarks: p.benchmarks,
                heroId: p.heroId
            )
        }

        let enriched: [(Int, MatchPlayerDetail)] = rawList.map { tp in
            let p = tp.detail
            let tScore = max(1, tp.slot < 128 ? radScore : direScore)
            let tDmg = tp.slot < 128 ? radTotalDmg : direTotalDmg
            let kp = tp.tfp ?? min(100.0, Double(p.kills + p.assists) * 100.0 / Double(tScore))
            let share = Double(p.heroDamage) * 100.0 / Double(tDmg)
            return (tp.slot, extras(p, badges: [], kp: kp, share: share))
        }

        let maxHD = enriched.map(\.1.heroDamage).max() ?? 0
        let maxDT = enriched.compactMap(\.1.damageTaken).max() ?? 0
        let maxTD = enriched.map(\.1.towerDamage).max() ?? 0

        func score(_ p: MatchPlayerDetail) -> Double {
            let kda = Double(p.kills + p.assists) / Double(max(p.deaths, 1))
            return kda * 12.0 + Double(p.heroDamage) / 2500.0 + Double(p.towerDamage) / 1200.0 + p.killParticipation * 0.25 + Double(p.gpm) / 80.0
        }
        let mvpSlot = enriched.filter { ($0.0 < 128) == radWin }.max { score($0.1) < score($1.1) }?.0
        let soulSlot = enriched.filter { ($0.0 < 128) != radWin }.max { score($0.1) < score($1.1) }?.0

        let finalList: [(Int, MatchPlayerDetail)] = enriched.map { slot, p in
            var b: [String] = []
            if slot == mvpSlot { b.append("MVP") }
            if slot == soulSlot { b.append("魂") }
            if maxHD > 0 && p.heroDamage == maxHD { b.append("输出王") }
            if maxDT > 0 && p.damageTaken == maxDT { b.append("承伤王") }
            if maxTD > 1500 && p.towerDamage == maxTD { b.append("推塔王") }
            return (slot, extras(p, badges: Array(b.prefix(2)), kp: p.killParticipation, share: p.dmgSharePct))
        }

        let rad = finalList.filter { $0.0 < 128 }.map(\.1)
        let dire = finalList.filter { $0.0 >= 128 }.map(\.1)
        let lobby = intVal(o["lobby_type"]) ?? 0
        let gm = intVal(o["game_mode"]) ?? 0
        let mode = lobby == 7 ? "天梯匹配" : (gm == 23 ? "加速模式" : "普通对局")

        // BP：OpenDota 的 picks_bans 按顺序给出选人和禁用（team 0 = 天辉）
        let draft: [DraftEntry] = ((o["picks_bans"] as? [[String: Any]]) ?? []).enumerated().compactMap { index, e in
            guard let heroId = intVal(e["hero_id"]) else { return nil }
            let hero = DotaMeta.getHero(heroId)
            let isPick = (e["is_pick"] as? Bool) ?? ((intVal(e["is_pick"]) ?? 0) == 1)
            return DraftEntry(
                isPick: isPick,
                radiant: (intVal(e["team"]) ?? 0) == 0,
                order: intVal(e["order"]) ?? index,
                heroId: hero.id,
                heroName: hero.name,
                heroShort: hero.short,
                heroColorHex: hero.colorHex,
                heroIconUrl: DotaMeta.heroIconUrl(hero.id)
            )
        }
        .sorted { $0.order < $1.order }

        return MatchDetail(
            matchId: matchId,
            radiantWin: radWin,
            radiantScore: radScore,
            direScore: direScore,
            duration: DotaMeta.formatDuration(intVal(o["duration"]) ?? 0),
            ago: DotaMeta.formatRelativeTime(int64Val(o["start_time"]) ?? 0),
            mode: mode,
            startTime: int64Val(o["start_time"]) ?? 0,
            radiantNetWorth: rad.reduce(0) { $0 + $1.netWorth },
            direNetWorth: dire.reduce(0) { $0 + $1.netWorth },
            radiantHeroDamage: rad.reduce(0) { $0 + $1.heroDamage },
            direHeroDamage: dire.reduce(0) { $0 + $1.heroDamage },
            radiantTowerDamage: rad.reduce(0) { $0 + $1.towerDamage },
            direTowerDamage: dire.reduce(0) { $0 + $1.towerDamage },
            radiant: rad,
            dire: dire,
            draft: draft
        )
    }

    private func fetchMetaHeroes(base: String, apiKey: String, roleFilter: String, scope: LoadScope?) async throws -> [MetaHeroItem] {
        let arr = (try await fetchJSON(base: base, apiKey: apiKey, path: "/heroStats", ttl: 14400, scope: scope)) as? [[String: Any]] ?? []
        return arr.compactMap { o -> MetaHeroItem? in
            guard let id = intVal(o["id"]) else { return nil }
            let meta = DotaMeta.getHero(id, fallback: o["localized_name"] as? String)
            let roles = (o["roles"] as? [String]) ?? []
            let role = (roles.contains("Support") && !roles.contains("Carry")) ? "辅助" : "核心"
            let picks = (intVal(o["7_pick"]) ?? 0) + (intVal(o["8_pick"]) ?? 0)
            let wins = (intVal(o["7_win"]) ?? 0) + (intVal(o["8_win"]) ?? 0)
            guard picks >= 200 else { return nil }
            return MetaHeroItem(heroId: id, name: meta.name, short: meta.short, colorHex: meta.colorHex, heroIconUrl: DotaMeta.heroIconUrl(id), role: role, picks: picks, winRate: ((Double(wins) * 1000.0 / Double(picks)).rounded() / 10.0))
        }
        .filter { roleFilter == "all" || (roleFilter == "core" && $0.role == "核心") || (roleFilter == "support" && $0.role == "辅助") }
        .sorted { $0.winRate > $1.winRate }
        .prefix(30)
        .map { $0 }
    }

    /**
     * 运行时装备清单（OpenDota /constants/items）：编号 -> (名称, 图标文件)。
     * 内置装备表没有的装备（通常是新版本刚加入的）用它兜底；内容基本不变，缓存 7 天。
     */
    private func itemCatalog(base: String, apiKey: String, scope: LoadScope?) async -> [Int: (String, String)]? {
        guard let el = try? await fetchJSON(base: base, apiKey: apiKey, path: "/constants/items", ttl: 604_800, scope: scope) else { return nil }
        let list: [Any]
        if let arr = el as? [Any] {
            list = arr
        } else if let obj = el as? [String: Any] {
            list = Array(obj.values)
        } else {
            list = []
        }
        var map: [Int: (String, String)] = [:]
        for case let entry as [String: Any] in list {
            guard let id = intVal(entry["id"]) else { continue }
            let name = (entry["dname"] as? String) ?? (entry["localized_name"] as? String) ?? (entry["key"] as? String) ?? "#\(id)"
            let img = (entry["img"] as? String) ?? ""
            let icon = img.components(separatedBy: "?").first?.components(separatedBy: "/").last ?? ""
            map[id] = (name, icon)
        }
        return map
    }

    private func toMmrSamples(_ rawMatches: [[String: Any]]) -> [MmrEstimator.MatchSample] {
        rawMatches.map { o in
            let win: Bool?
            if let slot = intVal(o["player_slot"]), let radWin = o["radiant_win"] as? Bool {
                win = slot < 128 ? radWin : !radWin
            } else {
                win = nil
            }
            return MmrEstimator.MatchSample(win: win, averageRank: intVal(o["average_rank"]))
        }
    }

    private func parseMatchSummary(_ o: [String: Any]) -> MatchSummary? {
        guard let mid = int64Val(o["match_id"]) else { return nil }
        let slot = intVal(o["player_slot"]) ?? 0
        let radWin = (o["radiant_win"] as? Bool) ?? false
        let win = slot < 128 ? radWin : !radWin
        let k = intVal(o["kills"]) ?? 0
        let d = intVal(o["deaths"]) ?? 0
        let a = intVal(o["assists"]) ?? 0
        let kda = Double(k + a) / Double(max(d, 1))
        let hero = DotaMeta.getHero(intVal(o["hero_id"]) ?? 0)
        let partySize = max(1, intVal(o["party_size"]) ?? 1)
        let avgRank = DotaMeta.decodeRankTier(intVal(o["average_rank"]))
        let startTime = int64Val(o["start_time"]) ?? 0
        return MatchSummary(
            matchId: String(mid),
            win: win,
            heroId: hero.id,
            heroName: hero.name,
            heroShort: hero.short,
            heroColorHex: hero.colorHex,
            heroIconUrl: DotaMeta.heroIconUrl(hero.id),
            kills: k, deaths: d, assists: a,
            kdaText: String(format: "%.1f", kda),
            duration: DotaMeta.formatDuration(intVal(o["duration"]) ?? 0),
            ago: DotaMeta.formatRelativeTime(startTime),
            party: partySize <= 1 ? "单排" : "\(partySize)人开黑",
            avgRankShort: avgRank.rankShort == "未定级" ? "-" : avgRank.rankShort,
            mvp: win && kda >= 6.5 && (k + a) >= 16,
            startTime: startTime,
            partySize: partySize
        )
    }
}
