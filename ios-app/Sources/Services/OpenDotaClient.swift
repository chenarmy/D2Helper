import Foundation

actor OpenDotaClient {
    private struct CacheEntry {
        let data: Data
        let expiresAt: Date
    }

    private var cache: [String: CacheEntry] = [:]
    private let session: URLSession

    init() {
        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 15
        cfg.timeoutIntervalForResource = 20
        self.session = URLSession(configuration: cfg)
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

    private func fetchJSON(base: String, apiKey: String, path: String, query: [String: String] = [:], ttl: TimeInterval = 240) async throws -> Any {
        let url = try buildUrl(base: base, apiKey: apiKey, path: path, query: query)
        let key = url.absoluteString
        let now = Date()
        if let hit = cache[key], now < hit.expiresAt {
            return try JSONSerialization.jsonObject(with: hit.data)
        }
        var req = URLRequest(url: url)
        req.httpMethod = "GET"
        req.setValue("application/json", forHTTPHeaderField: "Accept")
        req.setValue("D2Pulse-iOS/1.0", forHTTPHeaderField: "User-Agent")

        let (data, resp) = try await session.data(for: req)
        if let http = resp as? HTTPURLResponse {
            if http.statusCode == 429 {
                throw NSError(domain: "D2Pulse", code: 429, userInfo: [NSLocalizedDescriptionKey: "OpenDota 请求频率受限，请稍后再试"])
            }
            if !(200...299).contains(http.statusCode) {
                throw NSError(domain: "D2Pulse", code: http.statusCode, userInfo: [NSLocalizedDescriptionKey: "接口错误 (\(http.statusCode))"])
            }
        }
        if ttl > 0 {
            cache[key] = CacheEntry(data: data, expiresAt: now.addingTimeInterval(ttl))
        }
        return try JSONSerialization.jsonObject(with: data)
    }

    func refreshPlayer(base: String, apiKey: String, accountId: String) async {
        if let url = try? buildUrl(base: base, apiKey: apiKey, path: "/players/\(accountId)/refresh") {
            var req = URLRequest(url: url)
            req.httpMethod = "POST"
            _ = try? await session.data(for: req)
        }
        cache = cache.filter { !$0.key.contains("/players/\(accountId)") }
    }

    private func modeQuery(_ mode: GameModeFilter) -> [String: String] {
        switch mode {
        case .ranked: return ["lobby_type": "7"]
        case .normal: return ["lobby_type": "0"]
        case .turbo:  return ["game_mode": "23", "significant": "0"]
        case .league: return ["lobby_type": "1"]
        }
    }

    func loadBoundCards(base: String, apiKey: String, accounts: [BoundAccount]) async -> [BoundAccountCard] {
        var result: [BoundAccountCard] = []
        for acc in accounts {
            async let profAny = try? fetchJSON(base: base, apiKey: apiKey, path: "/players/\(acc.accountId)")
            async let wlAny = try? fetchJSON(base: base, apiKey: apiKey, path: "/players/\(acc.accountId)/wl", query: ["date": "7", "lobby_type": "7"])
            async let matchesAny = try? fetchJSON(base: base, apiKey: apiKey, path: "/players/\(acc.accountId)/matches", query: ["limit": "8", "lobby_type": "7"])

            let prof = await profAny as? [String: Any]
            let wl = await wlAny as? [String: Any]
            let matches = (await matchesAny as? [[String: Any]]) ?? []
            let profileObj = prof?["profile"] as? [String: Any]
            let rank = DotaMeta.decodeRankTier(intVal(prof?["rank_tier"]), leaderboardRank: intVal(prof?["leaderboard_rank"]))
            let outcomes = matches.prefix(8).map { m -> Bool in
                let slot = intVal(m["player_slot"]) ?? 0
                let radWin = (m["radiant_win"] as? Bool) ?? false
                return slot < 128 ? radWin : !radWin
            }

            result.append(BoundAccountCard(
                account: acc,
                personaName: (profileObj?["personaname"] as? String) ?? "玩家 \(acc.accountId)",
                rankShort: rank.rankShort,
                rankTag: rank.tag,
                displayMmr: acc.manualMmr ?? rank.estimatedMmr,
                weekWin: intVal(wl?["win"]) ?? 0,
                weekLose: intVal(wl?["lose"]) ?? 0,
                recentOutcomes: outcomes
            ))
        }
        return result
    }

    func loadRelationsEnriched(base: String, apiKey: String, items: [RelationItem]) async -> [EnrichedRelation] {
        var out: [EnrichedRelation] = []
        for item in items {
            let prof = (try? await fetchJSON(base: base, apiKey: apiKey, path: "/players/\(item.accountId)")) as? [String: Any]
            let rank = DotaMeta.decodeRankTier(intVal(prof?["rank_tier"]), leaderboardRank: intVal(prof?["leaderboard_rank"]))
            let name = ((prof?["profile"] as? [String: Any])?["personaname"] as? String) ?? "玩家 \(item.accountId)"
            out.append(EnrichedRelation(item: item, personaName: name, rankShort: rank.rankShort, rankTag: rank.tag))
        }
        return out
    }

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

    func loadPlayerOverview(base: String, apiKey: String, accountId: String, mode: GameModeFilter, boundAccount: BoundAccount?, primaryId: String?) async throws -> PlayerOverview {
        let q = modeQuery(mode)
        async let profAny = fetchJSON(base: base, apiKey: apiKey, path: "/players/\(accountId)")
        async let modeWlAny = try? fetchJSON(base: base, apiKey: apiKey, path: "/players/\(accountId)/wl", query: q)
        async let allWlAny = try? fetchJSON(base: base, apiKey: apiKey, path: "/players/\(accountId)/wl")
        async let matchesAny = try? fetchJSON(base: base, apiKey: apiKey, path: "/players/\(accountId)/matches", query: q.merging(["limit": "20"]) { _, b in b })
        async let peerAny: Any? = {
            if let pid = primaryId, !pid.isEmpty, pid != accountId {
                return try? await fetchJSON(base: base, apiKey: apiKey, path: "/players/\(pid)/wl", query: ["included_account_id": accountId])
            }
            return nil
        }()

        let prof = (try await profAny as? [String: Any]) ?? [:]
        let profileObj = prof["profile"] as? [String: Any]
        let rank = DotaMeta.decodeRankTier(intVal(prof["rank_tier"]), leaderboardRank: intVal(prof["leaderboard_rank"]))

        let mWl = await modeWlAny as? [String: Any]
        let aWl = await allWlAny as? [String: Any]
        let modeWin = intVal(mWl?["win"]) ?? 0
        let modeLose = intVal(mWl?["lose"]) ?? 0
        let modeTotal = modeWin + modeLose
        let modeWr = modeTotal > 0 ? ((Double(modeWin) * 1000.0 / Double(modeTotal)).rounded() / 10.0) : 0.0
        let allTotal = (intVal(aWl?["win"]) ?? 0) + (intVal(aWl?["lose"]) ?? 0)

        let rawMatches = (await matchesAny as? [[String: Any]]) ?? []
        let matches = rawMatches.compactMap { parseMatchSummary($0) }
        let eval = DotaMeta.evaluateRecent(matches)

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
            personaName: (profileObj?["personaname"] as? String) ?? "玩家 \(accountId)",
            rankName: rank.rankName,
            rankShort: rank.rankShort,
            rankTag: rank.tag,
            displayMmr: boundAccount?.manualMmr ?? rank.estimatedMmr,
            manualMmr: boundAccount?.manualMmr,
            totalMatches: modeTotal,
            wins: modeWin,
            winRate: modeWr,
            evaluation: eval,
            matches: matches,
            peerWithMe: peerWithMe
        )
    }

    func loadRadar(base: String, apiKey: String, accountId: String, mode: GameModeFilter, range: String) async -> RadarData {
        var q = modeQuery(mode)
        if range != "all" { q["limit"] = range }
        async let totalsAny = try? fetchJSON(base: base, apiKey: apiKey, path: "/players/\(accountId)/totals", query: q, ttl: 600)
        async let wlAny = try? fetchJSON(base: base, apiKey: apiKey, path: "/players/\(accountId)/wl", query: q, ttl: 600)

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

    func loadHeroes(base: String, apiKey: String, accountId: String, mode: GameModeFilter) async throws -> [HeroStatItem] {
        let arr = (try await fetchJSON(base: base, apiKey: apiKey, path: "/players/\(accountId)/heroes", query: modeQuery(mode), ttl: 600)) as? [[String: Any]] ?? []
        return arr.compactMap { o -> HeroStatItem? in
            guard let hid = intVal(o["hero_id"]), let games = intVal(o["games"]), games > 0 else { return nil }
            let wins = intVal(o["win"]) ?? 0
            let meta = DotaMeta.getHero(hid)
            return HeroStatItem(heroId: hid, name: meta.name, short: meta.short, colorHex: meta.colorHex, games: games, wins: wins, winRate: ((Double(wins) * 1000.0 / Double(games)).rounded() / 10.0))
        }.prefix(20).map { $0 }
    }

    func loadPeers(base: String, apiKey: String, accountId: String) async throws -> [PeerStatItem] {
        let arr = (try await fetchJSON(base: base, apiKey: apiKey, path: "/players/\(accountId)/peers", ttl: 600)) as? [[String: Any]] ?? []
        return arr.prefix(15).compactMap { o in
            guard let id = int64Val(o["account_id"]) else { return nil }
            let g = intVal(o["with_games"]) ?? 0
            let w = intVal(o["with_win"]) ?? 0
            let wr = g > 0 ? ((Double(w) * 1000.0 / Double(g)).rounded() / 10.0) : 0.0
            return PeerStatItem(accountId: String(id), personaName: (o["personaname"] as? String) ?? "玩家 \(id)", withGames: g, withWins: w, winRate: wr)
        }
    }

    func loadMatchDetail(base: String, apiKey: String, matchId: String) async throws -> MatchDetail {
        let o = (try await fetchJSON(base: base, apiKey: apiKey, path: "/matches/\(matchId)", ttl: 86400)) as? [String: Any] ?? [:]
        let players = (o["players"] as? [[String: Any]]) ?? []
        let mapped: [(Int, MatchPlayerDetail)] = players.map { p in
            let slot = intVal(p["player_slot"]) ?? 0
            let hero = DotaMeta.getHero(intVal(p["hero_id"]) ?? 0)
            let accId = int64Val(p["account_id"]).map(String.init)
            var items = ["item_0", "item_1", "item_2", "item_3", "item_4", "item_5"].compactMap { DotaMeta.getItemShort(intVal(p[$0]) ?? 0) }
            if (intVal(p["aghanims_scepter"]) ?? 0) > 0 { items.append("A杖") }
            if (intVal(p["aghanims_shard"]) ?? 0) > 0 { items.append("魔晶") }
            return (slot, MatchPlayerDetail(
                accountId: accId,
                isPublic: accId != nil,
                name: (p["personaname"] as? String) ?? (accId != nil ? "玩家 \(accId!)" : "匿名玩家"),
                heroName: hero.name,
                heroShort: hero.short,
                heroColorHex: hero.colorHex,
                kills: intVal(p["kills"]) ?? 0,
                deaths: intVal(p["deaths"]) ?? 0,
                assists: intVal(p["assists"]) ?? 0,
                gpm: intVal(p["gold_per_min"]) ?? 0,
                heroDamage: intVal(p["hero_damage"]) ?? 0,
                items: Array(items.prefix(6))
            ))
        }
        let rad = mapped.filter { $0.0 < 128 }.map(\.1)
        let dire = mapped.filter { $0.0 >= 128 }.map(\.1)
        let lobby = intVal(o["lobby_type"]) ?? 0
        let gm = intVal(o["game_mode"]) ?? 0
        let mode = lobby == 7 ? "天梯匹配" : (gm == 23 ? "加速模式" : "普通对局")

        return MatchDetail(
            matchId: matchId,
            radiantWin: (o["radiant_win"] as? Bool) ?? false,
            radiantScore: intVal(o["radiant_score"]) ?? rad.reduce(0) { $0 + $1.kills },
            direScore: intVal(o["dire_score"]) ?? dire.reduce(0) { $0 + $1.kills },
            duration: DotaMeta.formatDuration(intVal(o["duration"]) ?? 0),
            ago: DotaMeta.formatRelativeTime(int64Val(o["start_time"]) ?? 0),
            mode: mode,
            radiant: rad,
            dire: dire
        )
    }

    func loadMetaHeroes(base: String, apiKey: String, roleFilter: String) async throws -> [MetaHeroItem] {
        let arr = (try await fetchJSON(base: base, apiKey: apiKey, path: "/heroStats", ttl: 14400)) as? [[String: Any]] ?? []
        return arr.compactMap { o -> MetaHeroItem? in
            guard let id = intVal(o["id"]) else { return nil }
            let meta = DotaMeta.getHero(id, fallback: o["localized_name"] as? String)
            let roles = (o["roles"] as? [String]) ?? []
            let role = (roles.contains("Support") && !roles.contains("Carry")) ? "辅助" : "核心"
            let picks = (intVal(o["7_pick"]) ?? 0) + (intVal(o["8_pick"]) ?? 0)
            let wins = (intVal(o["7_win"]) ?? 0) + (intVal(o["8_win"]) ?? 0)
            guard picks >= 200 else { return nil }
            return MetaHeroItem(heroId: id, name: meta.name, short: meta.short, colorHex: meta.colorHex, role: role, picks: picks, winRate: ((Double(wins) * 1000.0 / Double(picks)).rounded() / 10.0))
        }
        .filter { roleFilter == "all" || (roleFilter == "core" && $0.role == "核心") || (roleFilter == "support" && $0.role == "辅助") }
        .sorted { $0.winRate > $1.winRate }
        .prefix(30)
        .map { $0 }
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
        let partySize = intVal(o["party_size"]) ?? 1
        let avgRank = DotaMeta.decodeRankTier(intVal(o["average_rank"]))
        return MatchSummary(
            matchId: String(mid),
            win: win,
            heroId: hero.id,
            heroName: hero.name,
            heroShort: hero.short,
            heroColorHex: hero.colorHex,
            kills: k, deaths: d, assists: a,
            kdaText: String(format: "%.1f", kda),
            duration: DotaMeta.formatDuration(intVal(o["duration"]) ?? 0),
            ago: DotaMeta.formatRelativeTime(int64Val(o["start_time"]) ?? 0),
            party: partySize <= 1 ? "单排" : "\(partySize)人开黑",
            avgRankShort: avgRank.rankShort == "未定级" ? "-" : avgRank.rankShort,
            mvp: win && kda >= 6.5 && (k + a) >= 16
        )
    }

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
}
