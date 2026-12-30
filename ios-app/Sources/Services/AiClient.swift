import Foundation

actor AiClient {
    private let session: URLSession

    init() {
        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 30
        cfg.timeoutIntervalForResource = 60
        self.session = URLSession(configuration: cfg)
    }

    static func chatCompletionsUrl(_ baseUrl: String) -> String {
        let clean = baseUrl.trimmingCharacters(in: .whitespacesAndNewlines).trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        if clean.hasSuffix("/chat/completions") { return clean }
        if clean.hasSuffix("/v4") || clean.hasSuffix("/v1") { return "\(clean)/chat/completions" }
        return "\(clean)/v1/chat/completions"
    }

    func testConnection(profile: LlmProfile) async throws -> Int {
        guard !profile.apiKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            throw NSError(domain: "D2PulseAI", code: 400, userInfo: [NSLocalizedDescriptionKey: "请先填写 \(profile.name) API Key"])
        }
        let start = Date()
        _ = try await chat(profile: profile, systemPrompt: "你是一个连通性测试助手。", userPrompt: "请仅回复 OK", maxTokens: 16)
        return Int(Date().timeIntervalSince(start) * 1000.0)
    }

    func analyzeWeekly(profile: LlmProfile, cards: [BoundAccountCard]) async throws -> String {
        let summary = cards.map { c -> String in
            let recent10 = Array(c.recentMatches.prefix(10))
            let w = recent10.isEmpty ? c.weekWin : recent10.filter(\.win).count
            let l = recent10.isEmpty ? c.weekLose : (recent10.count - w)
            let t = w + l
            let wr = DotaMeta.fmtPct(DotaMeta.calcPct(w, t))
            let seq = (recent10.isEmpty ? c.recentOutcomes : recent10.map(\.win)).map { $0 ? "胜" : "负" }.joined()
            return "- \(c.personaName)(\(c.account.alias), \(c.rankShort), 估算天梯分约 \(c.displayMmr.map(String.init) ?? "--")): 最近 10 场 \(w)胜\(l)负 (胜率 \(wr)), 近期: \(seq)"
        }.joined(separator: "\n")

        return try await chat(
            profile: profile,
            systemPrompt: "你是资深 Dota 2 冠绝教练与数据分析师，语言精炼直接、有洞察力，用中文输出，不超过 220 字。",
            userPrompt: "以下是玩家已绑定账号的最近 10 场天梯战绩汇总：\n\(summary)\n\n请给出：1）近期状态一句话定性；2）账号分工/连胜连败心态建议；3）下阶段上分行动建议（2条）。"
        )
    }

    func analyzePlayer(profile: LlmProfile, ov: PlayerOverview, modeLabel: String, radar: RadarData?, heroes: [HeroStatItem]) async throws -> String {
        let recentStr = ov.matches.prefix(10).map { m in
            "\(m.heroName)(\(m.win ? "胜" : "负") \(m.kills)/\(m.deaths)/\(m.assists), \(m.party), \(m.duration))"
        }.joined(separator: "；")
        let radarStr: String = {
            guard let r = radar else { return "暂未加载" }
            return zip(r.labels, r.values).map { "\($0.0) \(DotaMeta.fmt1($0.1))" }.joined(separator: "，")
        }()
        let heroStr = heroes.isEmpty ? "暂未加载" : heroes.prefix(6).map { "\($0.name)(\($0.games)场 \(DotaMeta.fmtPct($0.winRate)))" }.joined(separator: "，")
        let peerStr = ov.peerWithMe.map { "与我主号同队开黑 \($0.total)场 \($0.wins)胜\($0.losses)负 (\(DotaMeta.fmtPct($0.winRate)))" } ?? "无"

        let prompt = """
        玩家：\(ov.personaName)（ID \(ov.accountId)）
        段位：\(ov.rankName)，估算天梯分约：\(ov.displayMmr.map(String.init) ?? "未知")
        当前筛选模式：\(modeLabel)，总场次 \(ov.totalMatches)，总胜率 \(DotaMeta.fmtPct(ov.winRate))
        近20场：\(ov.evaluation.wins)胜 \(ov.evaluation.losses)负，均KDA \(ov.evaluation.kdaText)，系统评分 \(DotaMeta.fmt1(ov.evaluation.rating))/5.0
        六维能力：\(radarStr)
        常用英雄：\(heroStr)
        开黑关系：\(peerStr)
        最近10局：\(recentStr)

        请从冠绝教练视角输出精炼分析（不超过 280 字）：
        1. 近期打法画像与核心亮点
        2. 最需要改进的 1~2 个短板（结合阵亡/KDA/英雄池）
        3. 针对性上分建议与推荐练习英雄
        """

        return try await chat(
            profile: profile,
            systemPrompt: "你是资深 Dota 2 冠绝教练，擅长通过战绩、KDA、六维雷达与英雄池给出客观犀利且可落地的复盘建议。用清晰分点中文输出，不要使用复杂 Markdown 表格。",
            userPrompt: prompt
        )
    }

    func analyzeMatch(profile: LlmProfile, detail d: MatchDetail) async throws -> String {
        func fmtTeam(_ list: [MatchPlayerDetail]) -> String {
            list.map { p in
                let dt = p.damageTaken.map { "\(DotaMeta.fmt1(Double($0) / 1000.0))k" } ?? "--"
                return "- \(p.heroName)(\(p.name)): \(p.kills)/\(p.deaths)/\(p.assists), 经济 \(DotaMeta.fmt1(Double(p.netWorth) / 1000.0))k, GPM \(p.gpm), 补刀 \(p.lastHits)/\(p.denies), 输出 \(DotaMeta.fmt1(Double(p.heroDamage) / 1000.0))k(\(DotaMeta.fmtPct(p.dmgSharePct))), 承伤 \(dt), 推塔 \(DotaMeta.fmt1(Double(p.towerDamage) / 1000.0))k, 参战 \(DotaMeta.fmtPct(p.killParticipation)), 出装: \(p.items.map(\.name).joined(separator: "/"))"
            }.joined(separator: "\n")
        }
        let prompt = """
        对局 ID：\(d.matchId) | 模式：\(d.mode) | 时长：\(d.duration)
        赛果：\(d.radiantWin ? "天辉胜利" : "夜魇胜利")（人头比 \(d.radiantScore) : \(d.direScore)）
        【天辉方】
        \(fmtTeam(d.radiant))
        【夜魇方】
        \(fmtTeam(d.dire))

        请复盘本局比赛（不超过 280 字）：
        1. 胜负核心转折点与双方阵容/节奏对比
        2. 本场 MVP 与发挥欠佳位置点评
        3. 败方最值得调整的出装或打法建议
        """

        return try await chat(
            profile: profile,
            systemPrompt: "你是专业 Dota 2 赛事解说与复盘教练，语言犀利客观、切中要害，用分点中文输出。",
            userPrompt: prompt
        )
    }

    func analyzeMeta(profile: LlmProfile, roleLabel: String, list: [MetaHeroItem]) async throws -> String {
        let topStr = list.prefix(12).map { h in
            "- \(h.name)(\(h.role)): 胜率 \(DotaMeta.fmtPct(h.winRate)), 高分局样本 \(h.picks)场"
        }.joined(separator: "\n")

        return try await chat(
            profile: profile,
            systemPrompt: "你是 Dota 2 版本研究分析师，用简洁分点中文给出实战上分指南，不超过 240 字。",
            userPrompt: "当前超凡/冠绝分段「\(roleLabel)」胜率榜前 12 名如下：\n\(topStr)\n\n请总结：1）当前版本核心节奏特点；2）最推荐练的 3 个上分英雄及理由；3）Ban/Pick 克制思路。"
        )
    }

    func chat(profile: LlmProfile, systemPrompt: String, userPrompt: String, maxTokens: Int = 700) async throws -> String {
        let key = profile.apiKey.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !key.isEmpty else {
            throw NSError(domain: "D2PulseAI", code: 400, userInfo: [NSLocalizedDescriptionKey: "请先在「我的 → AI 教练模型设置」中填写 \(profile.name) API Key"])
        }
        let urlStr = Self.chatCompletionsUrl(profile.baseUrl)
        guard let url = URL(string: urlStr) else {
            throw NSError(domain: "D2PulseAI", code: 400, userInfo: [NSLocalizedDescriptionKey: "无效的 AI Base URL"])
        }
        let modelName = profile.model.trimmingCharacters(in: .whitespacesAndNewlines)
        let payload: [String: Any] = [
            "model": modelName.isEmpty ? "deepseek-chat" : modelName,
            "temperature": 0.6,
            "max_tokens": maxTokens,
            "messages": [
                ["role": "system", "content": systemPrompt],
                ["role": "user", "content": userPrompt]
            ]
        ]
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization")
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = try JSONSerialization.data(withJSONObject: payload)

        let (data, resp) = try await session.data(for: req)
        let root = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
        if let http = resp as? HTTPURLResponse, !(200...299).contains(http.statusCode) {
            let errMsg = ((root?["error"] as? [String: Any])?["message"] as? String) ?? "AI 请求失败 (\(http.statusCode))"
            throw NSError(domain: "D2PulseAI", code: http.statusCode, userInfo: [NSLocalizedDescriptionKey: errMsg])
        }
        let choices = root?["choices"] as? [[String: Any]]
        let content = ((choices?.first?["message"] as? [String: Any])?["content"] as? String)?
            .trimmingCharacters(in: .whitespacesAndNewlines)
        guard let text = content, !text.isEmpty else {
            throw NSError(domain: "D2PulseAI", code: 500, userInfo: [NSLocalizedDescriptionKey: "AI 返回内容为空"])
        }
        return text
    }
}
