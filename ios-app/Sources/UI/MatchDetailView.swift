import SwiftUI
import UIKit

struct MatchDetailView: View {
    @EnvironmentObject var store: LocalStore
    let matchId: String
    let client: OpenDotaClient
    let aiClient: AiClient

    @State private var detail: MatchDetail? = nil
    @State private var loading = true
    // 没有缓存且加载失败时的错误文案；非空时页面显示失败态 + 重试，而不是一直转圈
    @State private var errorMsg: String? = nil
    @State private var refreshing = false
    // 这份数据的新鲜程度：是否正在显示缓存、刷新是否失败（顶部提示条用）
    @StateObject private var notices = NoticeBoard()
    @State private var viewTab = "overview" // overview | combat | economy
    @State private var copied = false

    // AI 复盘按对局保存在本机：再次打开同一场时直接显示上次的结果
    @State private var aiResult: String? = nil
    @State private var aiIsSaved = false
    @State private var aiLoading = false
    @State private var aiError: String? = nil
    @State private var showAiSettings = false

    private var theme: ArcoTheme { ArcoTheme(dark: store.data.settings.darkMode) }
    private var aiProfile: LlmProfile { store.data.settings.currentAiProfile }
    private var aiKey: String { "match:\(matchId)" }
    private var savedAnalysis: AiResultEntry? { store.data.aiResults[aiKey] }
    // 我的主号的历史队友：战报里用来标出"与我同队 N 场"。接口结果客户端有缓存，通常不会再发请求
    @State private var primaryPeers: [PeerStatItem] = []

    var body: some View {
        ScrollView {
            VStack(spacing: 10) {
                // 页面正在显示本地缓存（刷新中 / 刷新失败）时的提示
                if let n = notices.overall {
                    StaleBannerView(notice: n, theme: theme, onRetry: { Task { await refreshAll() } })
                }

                if loading || detail == nil {
                    if let err = errorMsg {
                        ArcoCard(theme: theme) {
                            ErrorStateView(message: err, theme: theme) { Task { await load(force: true) } }
                        }
                    } else {
                        ArcoCard(theme: theme) {
                            HStack { Spacer(); ProgressView().padding(.vertical, 32); Spacer() }
                        }
                    }
                } else if let d = detail {
                    let all = d.radiant + d.dire
                    let maxHeroDmg = max(1, all.map(\.heroDamage).max() ?? 1)
                    let maxDmgTaken = max(1, all.compactMap(\.damageTaken).max() ?? 1)
                    let maxNetWorth = max(1, all.map(\.netWorth).max() ?? 1)

                    ArcoCard(theme: theme) {
                        VStack(spacing: 6) {
                            HStack(spacing: 6) {
                                ArcoTagView(text: d.mode, tone: "gray", theme: theme)
                                // "xx前"按当前时间现算，数据来自缓存时也不会显示过期的文字
                                ArcoTagView(text: DotaMeta.whenText(d.startTime, fallback: d.ago), tone: "gray", theme: theme)
                            }
                            Text(d.radiantWin ? "天辉胜利" : "夜魇胜利")
                                .font(.system(size: 18, weight: .bold))
                                .foregroundColor(d.radiantWin ? theme.green : theme.red)
                            HStack(spacing: 16) {
                                Text("\(d.radiantScore)").font(.system(size: 26, weight: .heavy)).foregroundColor(theme.green)
                                Text(d.duration).font(.system(size: 13)).foregroundColor(theme.text3)
                                Text("\(d.direScore)").font(.system(size: 26, weight: .heavy)).foregroundColor(theme.red)
                            }
                            Button(action: {
                                UIPasteboard.general.string = d.matchId
                                copied = true
                            }) {
                                Text(copied ? "已复制 Match ID: \(d.matchId)" : "Match ID: \(d.matchId)（点击复制）· 点击公开玩家查档案")
                                    .font(.system(size: 11)).foregroundColor(theme.text3)
                            }

                            VStack(spacing: 6) {
                                teamCompareRow("总经济", d.radiantNetWorth, d.direNetWorth)
                                teamCompareRow("总伤害", d.radiantHeroDamage, d.direHeroDamage)
                                teamCompareRow("总推塔", d.radiantTowerDamage, d.direTowerDamage)
                            }
                            .padding(.top, 6)
                        }
                        .frame(maxWidth: .infinity)
                    }

                    // BP 阵容：双方的选人与禁用
                    if !d.draft.isEmpty {
                        ArcoCard(theme: theme) {
                            HStack {
                                Text("BP 阵容").font(.system(size: 14, weight: .semibold)).foregroundColor(theme.text1)
                                Spacer()
                                Text("选人在前 · 灰色为禁用").font(.system(size: 11)).foregroundColor(theme.text3)
                            }
                            draftRow(side: "天辉", entries: d.draft.filter { $0.radiant }, color: d.radiantWin ? theme.green : theme.red)
                            draftRow(side: "夜魇", entries: d.draft.filter { !$0.radiant }, color: d.radiantWin ? theme.red : theme.green)
                        }
                    }

                    AiAnalysisCardView(
                        title: "AI 复盘本局战报",
                        buttonText: "复盘本局",
                        modelBadge: aiProfile.model,
                        result: aiResult,
                        loading: aiLoading,
                        error: aiError,
                        hasApiKey: !aiProfile.apiKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
                        theme: theme,
                        onAnalyze: {
                            aiLoading = true; aiError = nil
                            Task {
                                do {
                                    let text = try await aiClient.analyzeMatch(profile: aiProfile, detail: d)
                                    aiResult = text
                                    aiIsSaved = false
                                    store.saveAiResult(key: aiKey, text: text, model: aiProfile.model)
                                } catch { aiError = error.localizedDescription }
                                aiLoading = false
                            }
                        },
                        onOpenSettings: { showAiSettings = true },
                        savedNote: aiIsSaved ? savedAiNote(savedAnalysis) : nil
                    )

                    ArcoCard(theme: theme) {
                        Picker("数据维度", selection: $viewTab) {
                            Text("综合与出装").tag("overview")
                            Text("输出与承伤").tag("combat")
                            Text("经济与补刀").tag("economy")
                        }
                        .pickerStyle(.segmented)
                    }

                    teamCard(title: "天辉方 Radiant", winner: d.radiantWin, isRad: true, players: d.radiant, maxHD: maxHeroDmg, maxDT: maxDmgTaken, maxNW: maxNetWorth)
                    teamCard(title: "夜魇方 Dire", winner: !d.radiantWin, isRad: false, players: d.dire, maxHD: maxHeroDmg, maxDT: maxDmgTaken, maxNW: maxNetWorth)
                }
            }
            .padding(12)
        }
        .background(theme.canvas)
        .navigationTitle("对局战报")
        .navigationBarTitleDisplayMode(.inline)
        .refreshable { await refreshAll() }
        .navigationDestination(isPresented: $showAiSettings) {
            AiSettingsView(aiClient: aiClient)
        }
        .task {
            aiResult = savedAnalysis?.text
            aiIsSaved = aiResult != nil
            await loadPeers()
            await load(force: false)
        }
    }

    private func loadPeers() async {
        guard let pid = store.data.boundAccounts.first(where: { $0.isPrimary })?.accountId ?? store.data.boundAccounts.first?.accountId else {
            primaryPeers = []
            return
        }
        let s = store.data.settings
        primaryPeers = (try? await client.loadPeers(
            base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey,
            accountId: pid,
            onRefreshed: { fresh in
                Task { @MainActor in self.primaryPeers = fresh }
            }
        )) ?? []
    }

    /// BP 里一方的英雄：选人一排，禁用一排（灰色 + 红色 ✕）
    private func draftRow(side: String, entries: [DraftEntry], color: Color) -> some View {
        let picks = entries.filter { $0.isPick }
        let bans = entries.filter { !$0.isPick }
        return HStack(alignment: .top, spacing: 8) {
            Text(side)
                .font(.system(size: 12, weight: .semibold))
                .foregroundColor(color)
                .frame(width: 30, alignment: .leading)
                .padding(.top, 5)
            VStack(alignment: .leading, spacing: 6) {
                if !picks.isEmpty {
                    HStack(spacing: 4) {
                        ForEach(picks) { e in
                            HeroTileView(short: e.heroShort, colorHex: e.heroColorHex, iconUrl: e.heroIconUrl)
                        }
                    }
                }
                if !bans.isEmpty {
                    HStack(spacing: 4) {
                        Text("禁用").font(.system(size: 10)).foregroundColor(theme.text3)
                        ForEach(bans) { e in
                            ZStack(alignment: .topTrailing) {
                                HeroTileView(short: e.heroShort, colorHex: e.heroColorHex, iconUrl: e.heroIconUrl)
                                    .opacity(0.4)
                                Text("✕")
                                    .font(.system(size: 8, weight: .bold))
                                    .foregroundColor(.white)
                                    .padding(3)
                                    .background(theme.red)
                                    .clipShape(Circle())
                            }
                        }
                    }
                }
            }
            Spacer(minLength: 0)
        }
    }

    private func teamCompareRow(_ label: String, _ rad: Int, _ dire: Int) -> some View {
        VStack(spacing: 3) {
            HStack {
                Text("\(DotaMeta.fmt1(Double(rad) / 1000.0))k").font(.system(size: 11, weight: .semibold)).foregroundColor(theme.green)
                Spacer()
                Text(label).font(.system(size: 10)).foregroundColor(theme.text3)
                Spacer()
                Text("\(DotaMeta.fmt1(Double(dire) / 1000.0))k").font(.system(size: 11, weight: .semibold)).foregroundColor(theme.red)
            }
            SplitWinBarView(win: rad, lose: dire, theme: theme)
        }
    }

    private func teamCard(title: String, winner: Bool, isRad: Bool, players: [MatchPlayerDetail], maxHD: Int, maxDT: Int, maxNW: Int) -> some View {
        ArcoCard(theme: theme) {
            HStack {
                Text(title)
                Spacer()
                Text(winner ? "胜利" : "失败")
            }
            .font(.system(size: 12, weight: .semibold))
            .foregroundColor(isRad ? theme.green : theme.red)
            .padding(.horizontal, 10).padding(.vertical, 7)
            .background(isRad ? theme.greenBg : theme.redBg)
            .cornerRadius(6)

            ForEach(players) { p in
                if p.isPublic, let accId = p.accountId {
                    NavigationLink(value: AppNavDest.player(accId)) {
                        playerRow(p, maxHD: maxHD, maxDT: maxDT, maxNW: maxNW)
                    }
                } else {
                    playerRow(p, maxHD: maxHD, maxDT: maxDT, maxNW: maxNW)
                }
                Divider()
            }
        }
    }

    private func badgeTone(_ b: String) -> String {
        switch b {
        case "MVP": return "orange"
        case "魂": return "purple"
        case "输出王": return "red"
        case "承伤王": return "green"
        default: return "blue"
        }
    }

    /// 玩家名字旁的关系标记：黑名单 / 好友 / 关注
    private func relationTags(_ p: MatchPlayerDetail) -> [ (String, String) ] {
        guard let accId = p.accountId else { return [] }
        var tags: [ (String, String) ] = []
        if store.data.relations.contains(where: { $0.accountId == accId && $0.type == "BLACKLIST" }) { tags.append(("避坑", "red")) }
        if store.data.relations.contains(where: { $0.accountId == accId && $0.type == "FRIEND" }) { tags.append(("好友", "green")) }
        if store.data.relations.contains(where: { $0.accountId == accId && $0.type == "FOLLOW" }) { tags.append(("关注", "purple")) }
        if let peer = primaryPeers.first(where: { $0.accountId == accId }), peer.withGames > 0 {
            tags.append(("与我同队 \(peer.withGames) 场", "blue"))
        }
        return tags
    }

    /// 同英雄玩家里的数据百分位（OpenDota benchmarks）：高于 80% 的标蓝
    private func benchmarkLabels(_ bench: [String: Int]) -> [ (String, Int) ] {
        let labels = [("gold_per_min", "GPM"), ("hero_damage_per_min", "输出"), ("last_hits_per_min", "补刀"), ("xp_per_min", "XPM")]
        return labels.compactMap { key, label in bench[key].map { (label, $0) } }
    }

    private func playerRow(_ p: MatchPlayerDetail, maxHD: Int, maxDT: Int, maxNW: Int) -> some View {
        let tags = relationTags(p)
        let bench = benchmarkLabels(p.benchmarks)
        return VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 9) {
                HeroTileView(short: p.heroShort, colorHex: p.heroColorHex, iconUrl: p.heroIconUrl)
                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 4) {
                        Text(p.name)
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundColor(p.isPublic ? theme.text1 : theme.text3)
                            .lineLimit(1)
                        ForEach(p.badges, id: \.self) { b in
                            ArcoTagView(text: b, tone: badgeTone(b), theme: theme)
                        }
                    }
                    // 段位、开黑分组、与我的关系：看战报时一眼认出熟人
                    HStack(spacing: 4) {
                        if !p.rankShort.isEmpty { ArcoTagView(text: p.rankShort, tone: "gray", theme: theme) }
                        if p.partySize > 1 { ArcoTagView(text: "开黑 \(p.partySize)", tone: "orange", theme: theme) }
                        ForEach(Array(tags.enumerated()), id: \.offset) { _, tag in
                            ArcoTagView(text: tag.0, tone: tag.1, theme: theme)
                        }
                    }
                    Text("Lv.\(p.level) · 参战 \(DotaMeta.fmtPct(p.killParticipation)) · 伤占 \(DotaMeta.fmtPct(p.dmgSharePct))")
                        .font(.system(size: 10)).foregroundColor(theme.text3)
                }
                Spacer()
                VStack(alignment: .trailing, spacing: 2) {
                    Text("\(p.kills)/\(p.deaths)/\(p.assists)").font(.system(size: 13, weight: .bold)).foregroundColor(theme.text1)
                    Text(p.isPublic ? "查档案 ›" : "匿名")
                        .font(.system(size: 10)).foregroundColor(p.isPublic ? theme.blue : theme.text3)
                }
            }

            if viewTab == "overview" {
                // 身上的装备 + 背包 / 中立物品（另起一行）
                if !p.items.isEmpty || !p.backpack.isEmpty || p.neutralItem != nil {
                    ItemBuildRowView(items: p.items, theme: theme, backpack: p.backpack, neutral: p.neutralItem)
                }
                HStack {
                    // OpenDota 对新对局已经不提供承伤数据：如实说明，而不是显示"未解析"
                    let dt = p.damageTaken.map { "\(DotaMeta.fmt1(Double($0) / 1000.0))k" } ?? "暂无"
                    Text("输出 \(DotaMeta.fmt1(Double(p.heroDamage) / 1000.0))k · 承伤 \(dt)")
                        .font(.system(size: 10)).foregroundColor(theme.text3)
                    Spacer()
                    Text("经济 \(DotaMeta.fmt1(Double(p.netWorth) / 1000.0))k · 补刀 \(p.lastHits)/\(p.denies)")
                        .font(.system(size: 10)).foregroundColor(theme.text3)
                }
                if !bench.isEmpty {
                    HStack(spacing: 6) {
                        Text("同英雄百分位").font(.system(size: 10)).foregroundColor(theme.text3)
                        ForEach(Array(bench.enumerated()), id: \.offset) { _, item in
                            Text("\(item.0) \(item.1)%")
                                .font(.system(size: 10, weight: item.1 >= 80 ? .semibold : .regular))
                                .foregroundColor(item.1 >= 80 ? theme.blue : theme.text3)
                        }
                    }
                }
            } else if viewTab == "combat" {
                VStack(spacing: 4) {
                    HStack {
                        Text("伤害输出 \(DotaMeta.fmt1(Double(p.heroDamage) / 1000.0))k (\(DotaMeta.fmtPct(p.dmgSharePct)))")
                            .font(.system(size: 11)).foregroundColor(theme.text2)
                        Spacer()
                        Text("推塔 \(DotaMeta.fmt1(Double(p.towerDamage) / 1000.0))k · 治疗 \(DotaMeta.fmt1(Double(p.heroHealing) / 1000.0))k")
                            .font(.system(size: 10)).foregroundColor(theme.text3)
                    }
                    ProgressView(value: Double(p.heroDamage), total: Double(maxHD)).tint(theme.red)

                    HStack {
                        Text(p.damageTaken.map { "承受伤害 \(DotaMeta.fmt1(Double($0) / 1000.0))k" } ?? "承受伤害 暂无（OpenDota 未提供）")
                            .font(.system(size: 11)).foregroundColor(theme.text2)
                        Spacer()
                        Text("真/假眼 \(p.senPlaced)/\(p.obsPlaced)").font(.system(size: 10)).foregroundColor(theme.text3)
                    }
                    if let dt = p.damageTaken {
                        ProgressView(value: Double(dt), total: Double(maxDT)).tint(theme.green)
                    }
                }
            } else {
                VStack(spacing: 4) {
                    HStack {
                        Text("总经济 \(DotaMeta.fmt1(Double(p.netWorth) / 1000.0))k · GPM \(p.gpm) · XPM \(p.xpm)")
                            .font(.system(size: 11)).foregroundColor(theme.text2)
                        Spacer()
                        Text("正/反补 \(p.lastHits)/\(p.denies)").font(.system(size: 11, weight: .semibold)).foregroundColor(theme.text1)
                    }
                    ProgressView(value: Double(p.netWorth), total: Double(maxNW)).tint(theme.orange)
                }
            }
        }
        .padding(.vertical, 5)
    }

    // MARK: - 数据加载

    private func load(force: Bool) async {
        if detail == nil { loading = true }
        errorMsg = nil
        let s = store.data.settings
        do {
            detail = try await client.loadMatchDetail(
                base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey, matchId: matchId, force: force,
                onRefreshed: { fresh in
                    Task { @MainActor in self.detail = fresh }
                },
                onStatus: { status in
                    Task { @MainActor in self.notices.set("match", status.notice) }
                }
            )
        } catch {
            // 没有可显示的数据才进入失败态；已有数据时继续显示
            if detail == nil { errorMsg = error.localizedDescription }
        }
        loading = false
    }

    /// 下拉刷新 / 提示条上的重试：跳过本地缓存重新向 OpenDota 拉取
    private func refreshAll() async {
        if refreshing { return }
        refreshing = true
        let started = Date()
        await load(force: true)
        // 转圈至少停留 800ms，避免一闪而过
        let elapsed = Date().timeIntervalSince(started)
        if elapsed < 0.8 {
            try? await Task.sleep(nanoseconds: UInt64((0.8 - elapsed) * 1_000_000_000))
        }
        refreshing = false
    }
}
