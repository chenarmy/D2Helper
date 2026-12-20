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
    // 刷新失败、页面还在显示旧数据时的提示（顶部提示条用）
    @StateObject private var notices = NoticeBoard()
    @State private var viewTab = "overview" // overview | combat | economy
    @State private var copied = false

    // AI 复盘按对局保存在本机：再次打开同一场时直接显示上次的结果，想重来点"重新复盘"
    @State private var aiResult: String? = nil
    @State private var aiLoading = false
    @State private var aiError: String? = nil
    @State private var showAiSettings = false

    private var theme: ArcoTheme { ArcoTheme(dark: store.data.settings.darkMode) }
    private var aiProfile: LlmProfile { store.data.settings.currentAiProfile }
    private var aiKey: String { "match:\(matchId)" }
    private var savedAnalysis: AiResultEntry? { store.data.aiResults[aiKey] }
    // 我的主号的历史队友：战报里用来标出"与我同队 N 场"。接口结果客户端有缓存，通常不会再发请求
    @State private var primaryPeers: [PeerStatItem] = []
    // 点了一下装备图标：在页面底部短暂显示装备名称（图标上不写文字，想知道是什么点一下即可）
    @State private var itemHint: String? = nil

    /// 横条的刻度：各项数据在本场 10 人里的最大值（最大的人横条拉满）
    private struct Scale {
        let damage: Int
        let net: Int
        let tower: Int
        let healing: Int
        let gpm: Int
        let xpm: Int
        let lastHits: Int
        let wards: Int
        let taken: Int
    }

    var body: some View {
        ScrollView {
            VStack(spacing: 10) {
                // 只在刷新失败、页面还在显示旧数据时提示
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
                    let scale = Scale(
                        damage: max(1, all.map(\.heroDamage).max() ?? 1),
                        net: max(1, all.map(\.netWorth).max() ?? 1),
                        tower: max(1, all.map(\.towerDamage).max() ?? 1),
                        healing: max(1, all.map(\.heroHealing).max() ?? 1),
                        gpm: max(1, all.map(\.gpm).max() ?? 1),
                        xpm: max(1, all.map(\.xpm).max() ?? 1),
                        lastHits: max(1, all.map(\.lastHits).max() ?? 1),
                        wards: max(1, all.map({ $0.obsPlaced + $0.senPlaced }).max() ?? 1),
                        taken: max(1, all.compactMap(\.damageTaken).max() ?? 1)
                    )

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
                                Text(copied ? "已复制" : "Match ID \(d.matchId)")
                                    .font(.system(size: 11)).foregroundColor(theme.text3)
                            }

                            VStack(spacing: 6) {
                                teamCompareRow("经济", d.radiantNetWorth, d.direNetWorth)
                                teamCompareRow("伤害", d.radiantHeroDamage, d.direHeroDamage)
                                teamCompareRow("推塔", d.radiantTowerDamage, d.direTowerDamage)
                            }
                            .padding(.top, 6)
                        }
                        .frame(maxWidth: .infinity)
                    }

                    // BP 阵容：双方的选人与禁用（灰色带 ✕ 的是禁用）
                    if !d.draft.isEmpty {
                        ArcoCard(theme: theme) {
                            Text("BP 阵容").font(.system(size: 14, weight: .semibold)).foregroundColor(theme.text1)
                            draftRow(side: "天辉", entries: d.draft.filter { $0.radiant }, color: d.radiantWin ? theme.green : theme.red)
                            draftRow(side: "夜魇", entries: d.draft.filter { !$0.radiant }, color: d.radiantWin ? theme.red : theme.green)
                        }
                    }

                    AiAnalysisCardView(
                        title: "AI 复盘",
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
                                    store.saveAiResult(key: aiKey, text: text, model: aiProfile.model)
                                } catch { aiError = error.localizedDescription }
                                aiLoading = false
                            }
                        },
                        onOpenSettings: { showAiSettings = true },
                        rerunLabel: "重新复盘"
                    )

                    ArcoCard(theme: theme) {
                        Picker("数据", selection: $viewTab) {
                            Text("出装").tag("overview")
                            Text("输出").tag("combat")
                            Text("经济").tag("economy")
                        }
                        .pickerStyle(.segmented)
                    }

                    teamCard(title: "天辉方 Radiant", winner: d.radiantWin, isRad: true, players: d.radiant, scale: scale)
                    teamCard(title: "夜魇方 Dire", winner: !d.radiantWin, isRad: false, players: d.dire, scale: scale)
                }
            }
            .padding(12)
        }
        .background(theme.canvas)
        .overlay(alignment: .bottom) {
            if let hint = itemHint {
                Text(hint)
                    .font(.system(size: 12, weight: .medium))
                    .foregroundColor(.white)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 7)
                    .background(Color.black.opacity(0.78))
                    .clipShape(Capsule())
                    .padding(.bottom, 24)
                    .allowsHitTesting(false)
            }
        }
        .navigationTitle("对局战报")
        .navigationBarTitleDisplayMode(.inline)
        .refreshable { await refreshAll() }
        .navigationDestination(isPresented: $showAiSettings) {
            AiSettingsView(aiClient: aiClient)
        }
        .task {
            aiResult = savedAnalysis?.text
            await loadPeers()
            await load(force: false)
        }
    }

    private func fmtK(_ v: Int) -> String {
        "\(DotaMeta.fmt1(Double(v) / 1000.0))k"
    }

    /// 点了一下装备图标：显示名称 1.5 秒
    private func showItemHint(_ name: String) {
        itemHint = name
        DispatchQueue.main.asyncAfter(deadline: .now() + 1.5) { if itemHint == name { itemHint = nil } }
    }

    /// 某项数据占本场最大值的比例（0~1）
    private func ratio(_ v: Int, _ maxV: Int) -> CGFloat {
        CGFloat(max(0, v)) / CGFloat(maxV)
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

    private func teamCard(title: String, winner: Bool, isRad: Bool, players: [MatchPlayerDetail], scale: Scale) -> some View {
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
                playerBlock(p, scale: scale)
                Divider()
            }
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

    /// 同英雄玩家里的数据百分位（OpenDota benchmarks）
    private func benchmarkLabels(_ bench: [String: Int]) -> [ (String, Int) ] {
        let labels = [("gold_per_min", "GPM"), ("hero_damage_per_min", "输出"), ("last_hits_per_min", "补刀"), ("xp_per_min", "XPM")]
        return labels.compactMap { key, label in bench[key].map { (label, $0) } }
    }

    /// 两列的数据条
    private func statGrid(_ stats: [(String, String, CGFloat, Color)]) -> some View {
        LazyVGrid(columns: [GridItem(.flexible(), spacing: 8), GridItem(.flexible(), spacing: 8)], spacing: 8) {
            ForEach(Array(stats.enumerated()), id: \.offset) { _, s in
                StatBarView(label: s.0, value: s.1, fraction: s.2, color: s.3, theme: theme)
            }
        }
    }

    /// "输出"页签的数据条。OpenDota 对新对局不再提供承伤数据：没有就不显示这一项
    private func combatStats(_ p: MatchPlayerDetail, scale: Scale) -> [(String, String, CGFloat, Color)] {
        var stats: [(String, String, CGFloat, Color)] = [
            ("伤害输出", fmtK(p.heroDamage), ratio(p.heroDamage, scale.damage), theme.red),
            ("推塔", fmtK(p.towerDamage), ratio(p.towerDamage, scale.tower), theme.green),
            ("治疗", fmtK(p.heroHealing), ratio(p.heroHealing, scale.healing), theme.green),
            ("真假眼", "\(p.senPlaced)/\(p.obsPlaced)", ratio(p.obsPlaced + p.senPlaced, scale.wards), theme.purple)
        ]
        if let taken = p.damageTaken {
            stats.append(("承受伤害", fmtK(taken), ratio(taken, scale.taken), theme.orange))
        }
        return stats
    }

    /// 一位玩家：名字和 KDA、出装，其余数据都用横条 / 柱状图表示，不写成行的文字
    private func playerBlock(_ p: MatchPlayerDetail, scale: Scale) -> some View {
        let tags = relationTags(p)
        let bench = benchmarkLabels(p.benchmarks)
        return VStack(alignment: .leading, spacing: 6) {
            // 点名字那一行进入玩家主页
            if p.isPublic, let accId = p.accountId {
                NavigationLink(value: AppNavDest.player(accId)) {
                    playerHeader(p, tags: tags)
                }
                .buttonStyle(.plain)
            } else {
                playerHeader(p, tags: tags)
            }

            if viewTab == "overview" {
                ItemBuildRowView(
                    items: p.items, theme: theme, backpack: p.backpack, neutral: p.neutralItem,
                    onTap: { showItemHint($0.name) }
                )
                HStack(spacing: 8) {
                    StatBarView(label: "输出", value: fmtK(p.heroDamage), fraction: ratio(p.heroDamage, scale.damage), color: theme.red, theme: theme)
                    StatBarView(label: "经济", value: fmtK(p.netWorth), fraction: ratio(p.netWorth, scale.net), color: theme.orange, theme: theme)
                    StatBarView(label: "参战", value: DotaMeta.fmtPct(p.killParticipation), fraction: CGFloat(p.killParticipation) / 100, color: theme.blue, theme: theme)
                }
                if !bench.isEmpty {
                    PercentileChartView(items: bench, theme: theme)
                }
            } else if viewTab == "combat" {
                statGrid(combatStats(p, scale: scale))
            } else {
                statGrid([
                    ("经济", fmtK(p.netWorth), ratio(p.netWorth, scale.net), theme.orange),
                    ("GPM", "\(p.gpm)", ratio(p.gpm, scale.gpm), theme.orange),
                    ("XPM", "\(p.xpm)", ratio(p.xpm, scale.xpm), theme.blue),
                    ("正反补", "\(p.lastHits)/\(p.denies)", ratio(p.lastHits, scale.lastHits), theme.text2)
                ])
            }
        }
        .padding(.vertical, 5)
    }

    private func playerHeader(_ p: MatchPlayerDetail, tags: [ (String, String) ]) -> some View {
        HStack(spacing: 9) {
            HeroTileView(short: p.heroShort, colorHex: p.heroColorHex, iconUrl: p.heroIconUrl)
            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 4) {
                    Text(p.name)
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundColor(p.isPublic ? theme.text1 : theme.text3)
                        .lineLimit(1)
                    if !p.isPublic { ArcoTagView(text: "匿名", tone: "gray", theme: theme) }
                    ForEach(p.badges, id: \.self) { b in
                        ArcoTagView(text: b, tone: badgeTone(b), theme: theme)
                    }
                }
                // 段位、开黑分组、与我的关系
                HStack(spacing: 4) {
                    if !p.rankShort.isEmpty { ArcoTagView(text: p.rankShort, tone: "gray", theme: theme) }
                    if p.partySize > 1 { ArcoTagView(text: "开黑 \(p.partySize)", tone: "orange", theme: theme) }
                    ForEach(Array(tags.enumerated()), id: \.offset) { _, tag in
                        ArcoTagView(text: tag.0, tone: tag.1, theme: theme)
                    }
                }
            }
            Spacer()
            VStack(alignment: .trailing, spacing: 2) {
                Text("\(p.kills)/\(p.deaths)/\(p.assists)").font(.system(size: 13, weight: .bold)).foregroundColor(theme.text1)
                Text("Lv.\(p.level)").font(.system(size: 10)).foregroundColor(theme.text3)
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
