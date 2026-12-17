import SwiftUI
import UIKit

struct PlayerView: View {
    @EnvironmentObject var store: LocalStore
    let accountId: String
    let client: OpenDotaClient
    let aiClient: AiClient

    @State private var mode: GameModeFilter = .ranked
    @State private var subTab = "matches"
    @State private var resultFilter = "all"
    @State private var radarRange = "20"

    @State private var overview: PlayerOverview? = nil
    @State private var loading = true
    @State private var errorMsg: String? = nil

    @State private var radar: RadarData? = nil
    @State private var heroes: [HeroStatItem] = []
    @State private var peers: [PeerStatItem] = []
    @State private var subLoading = false

    @State private var aiResult: String? = nil
    @State private var aiLoading = false
    @State private var aiError: String? = nil
    @State private var showAiSettings = false

    @State private var showMmrSheet = false
    @State private var relationSheetType: String? = nil
    @State private var copiedHint = false

    private var theme: ArcoTheme { ArcoTheme(dark: store.data.settings.darkMode) }
    private var aiProfile: LlmProfile { store.data.settings.currentAiProfile }
    private var boundAccount: BoundAccount? { store.data.boundAccounts.first { $0.accountId == accountId } }
    private var primaryId: String? { store.data.boundAccounts.first { $0.isPrimary }?.accountId ?? store.data.boundAccounts.first?.accountId }
    private var isFriend: Bool { store.data.relations.contains { $0.accountId == accountId && $0.type == "FRIEND" } }
    private var isFollowed: Bool { store.data.relations.contains { $0.accountId == accountId && $0.type == "FOLLOW" } }
    private var isBlocked: Bool { store.data.relations.contains { $0.accountId == accountId && $0.type == "BLACKLIST" } }

    var body: some View {
        ScrollView {
            VStack(spacing: 10) {
                if loading && overview == nil {
                    ArcoCard(theme: theme) {
                        HStack {
                            Spacer()
                            VStack(spacing: 10) {
                                ProgressView()
                                Text("正在从 OpenDota 拉取实时战绩...").font(.system(size: 12)).foregroundColor(theme.text3)
                            }.padding(.vertical, 28)
                            Spacer()
                        }
                    }
                } else if let err = errorMsg, overview == nil {
                    ArcoCard(theme: theme) {
                        Text(err).font(.system(size: 13)).foregroundColor(theme.red)
                        Button("重试") { Task { await loadOverview() } }.foregroundColor(theme.blue)
                    }
                } else if let ov = overview {
                    if !ov.isPublic {
                        privateStateCard(ov)
                    } else {
                        headerCard(ov)
                        recent20Card(ov)
                        AiAnalysisCardView(
                            title: "AI 教练综合点评",
                            buttonText: "深度分析",
                            modelBadge: aiProfile.model,
                            result: aiResult,
                            loading: aiLoading,
                            error: aiError,
                            hasApiKey: !aiProfile.apiKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
                            theme: theme,
                            onAnalyze: {
                                aiLoading = true; aiError = nil
                                Task {
                                    let s = store.data.settings
                                    let r = radar != nil ? radar : await client.loadRadar(base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey, accountId: accountId, mode: mode, range: "20")
                                    let hs = !heroes.isEmpty ? heroes : ((try? await client.loadHeroes(base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey, accountId: accountId, mode: mode)) ?? [])
                                    do {
                                        aiResult = try await aiClient.analyzePlayer(profile: aiProfile, ov: ov, modeLabel: mode.label, radar: r, heroes: hs)
                                    } catch { aiError = error.localizedDescription }
                                    aiLoading = false
                                }
                            },
                            onOpenSettings: { showAiSettings = true }
                        )
                        subTabCard(ov)
                    }
                }
            }
            .padding(12)
        }
        .background(theme.canvas)
        .navigationTitle(boundAccount != nil ? "我的档案" : (overview?.personaName ?? "玩家档案"))
        .navigationBarTitleDisplayMode(.inline)
        .task(id: "\(accountId)_\(mode.rawValue)") {
            radar = nil
            heroes = []
            await loadOverview()
            if subTab == "radar" { await loadRadar() }
            if subTab == "heroes" { await loadHeroes() }
        }
        .navigationDestination(isPresented: $showAiSettings) {
            AiSettingsView(aiClient: aiClient)
        }
        .sheet(isPresented: $showMmrSheet) {
            EditMmrSheet(initialMmr: overview?.displayMmr) { mmr in
                store.updateManualMmr(accountId: accountId, mmr: mmr)
                Task { await loadOverview() }
            }
        }
        .sheet(isPresented: Binding(get: { relationSheetType != nil }, set: { if !$0 { relationSheetType = nil } })) {
            if let t = relationSheetType {
                AddRelationSheet(type: t, initialId: accountId, initialRemark: overview?.personaName ?? "") { id, rem in
                    store.upsertRelation(accountId: id, type: t, remark: rem, tag: t == "BLACKLIST" ? "避坑" : (t == "FOLLOW" ? "关注" : "好友"))
                }
            }
        }
    }

    private func privateStateCard(_ ov: PlayerOverview) -> some View {
        ArcoCard(theme: theme) {
            HStack {
                AvatarBadgeView(text: ov.personaName, size: 44, theme: theme)
                VStack(alignment: .leading, spacing: 2) {
                    Text(ov.personaName).font(.system(size: 16, weight: .bold)).foregroundColor(theme.text1)
                    Text("ID: \(ov.accountId)").font(.system(size: 12)).foregroundColor(theme.text3)
                }
                Spacer()
                ArcoTagView(text: "未公开数据", tone: "orange", theme: theme)
            }
            Text("该玩家未在 Dota 2「设置 → 社交」中勾选「公开比赛数据」，因此无法拉取近期对局。")
                .font(.system(size: 12)).foregroundColor(theme.text2).padding(.vertical, 6)
            HStack(spacing: 8) {
                Button("↻ 尝试刷新") {
                    Task {
                        let s = store.data.settings
                        await client.refreshPlayer(base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey, accountId: accountId)
                        await loadOverview()
                    }
                }
                .frame(maxWidth: .infinity).padding(.vertical, 8)
                .background(theme.blue).foregroundColor(.white).cornerRadius(6).font(.system(size: 12, weight: .semibold))

                Button(isFriend ? "移出好友" : "加为好友") {
                    if isFriend { store.removeRelation(accountId: accountId, type: "FRIEND") }
                    else { relationSheetType = "FRIEND" }
                }
                .frame(maxWidth: .infinity).padding(.vertical, 8)
                .background(theme.fill2).foregroundColor(theme.text1).cornerRadius(6).font(.system(size: 12, weight: .medium))
            }
        }
    }

    private func headerCard(_ ov: PlayerOverview) -> some View {
        ArcoCard(theme: theme) {
            HStack {
                AvatarBadgeView(text: ov.personaName, size: 44, theme: theme)
                VStack(alignment: .leading, spacing: 3) {
                    HStack(spacing: 6) {
                        Text(ov.personaName).font(.system(size: 16, weight: .bold)).foregroundColor(theme.text1).lineLimit(1)
                        ArcoTagView(text: ov.rankShort, tone: ov.rankTag, theme: theme)
                    }
                    Button(action: {
                        UIPasteboard.general.string = ov.accountId
                        copiedHint = true
                        DispatchQueue.main.asyncAfter(deadline: .now() + 1.5) { copiedHint = false }
                    }) {
                        Text(copiedHint ? "已复制 ID: \(ov.accountId)" : "ID: \(ov.accountId) · 点击复制")
                            .font(.system(size: 11)).foregroundColor(theme.text3)
                    }
                }
                Spacer()
                if boundAccount != nil {
                    Button("↻ 刷新") {
                        Task {
                            let s = store.data.settings
                            await client.refreshPlayer(base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey, accountId: accountId)
                            await loadOverview()
                        }
                    }
                    .font(.system(size: 12, weight: .medium))
                    .padding(.horizontal, 10).padding(.vertical, 6)
                    .background(theme.fill2).foregroundColor(theme.text1).cornerRadius(6)
                } else {
                    HStack(spacing: 6) {
                        Button(isFollowed ? "已关注" : "＋关注") {
                            if isFollowed { store.removeRelation(accountId: accountId, type: "FOLLOW") }
                            else { relationSheetType = "FOLLOW" }
                        }
                        .font(.system(size: 11, weight: .medium))
                        .padding(.horizontal, 8).padding(.vertical, 6)
                        .background(isFollowed ? theme.purpleBg : theme.fill2)
                        .foregroundColor(isFollowed ? theme.purple : theme.text1)
                        .cornerRadius(6)

                        Button(isFriend ? "✓ 好友" : "＋好友") {
                            if isFriend { store.removeRelation(accountId: accountId, type: "FRIEND") }
                            else { relationSheetType = "FRIEND" }
                        }
                        .font(.system(size: 11, weight: .semibold))
                        .padding(.horizontal, 8).padding(.vertical, 6)
                        .background(isFriend ? theme.blueBg : theme.blue)
                        .foregroundColor(isFriend ? theme.blue : .white)
                        .cornerRadius(6)
                    }
                }
            }

            Picker("模式", selection: $mode) {
                ForEach(GameModeFilter.allCases) { m in
                    Text(m.label).tag(m)
                }
            }
            .pickerStyle(.segmented)

            HStack {
                kpiCell(title: boundAccount != nil ? "天梯分 ✎" : "参考分", value: ov.displayMmr.map(String.init) ?? "--", color: theme.blue)
                    .onTapGesture { if boundAccount != nil { showMmrSheet = true } }
                kpiCell(title: "场次", value: "\(ov.totalMatches)", color: theme.text1)
                kpiCell(title: "胜率", value: DotaMeta.fmtPct(ov.winRate), color: ov.winRate >= 50 ? theme.green : theme.red)
                kpiCell(title: "近20 KDA", value: ov.evaluation.kdaText, color: theme.text1)
            }
            .padding(.vertical, 10)
            .background(theme.fill1)
            .cornerRadius(8)

            if let peer = ov.peerWithMe {
                HStack {
                    Text("与我的主号同队开黑 \(peer.total) 场").font(.system(size: 12)).foregroundColor(theme.blue)
                    Spacer()
                    Text("\(peer.wins)胜 \(peer.losses)负 (\(DotaMeta.fmtPct(peer.winRate)))").font(.system(size: 12, weight: .bold)).foregroundColor(theme.blue)
                }
                .padding(.horizontal, 10).padding(.vertical, 8)
                .background(theme.blueBg).cornerRadius(6)
            }

            HStack(spacing: 8) {
                if boundAccount != nil {
                    Button("更新手动天梯分") { showMmrSheet = true }
                        .frame(maxWidth: .infinity).padding(.vertical, 7)
                        .font(.system(size: 12, weight: .medium)).foregroundColor(theme.text2)
                        .overlay(RoundedRectangle(cornerRadius: 6).stroke(theme.border, lineWidth: 1))
                } else {
                    Button(isBlocked ? "已在黑名单" : "加入黑名单") {
                        if isBlocked { store.removeRelation(accountId: accountId, type: "BLACKLIST") }
                        else { relationSheetType = "BLACKLIST" }
                    }
                    .frame(maxWidth: .infinity).padding(.vertical, 7)
                    .font(.system(size: 12, weight: .medium))
                    .foregroundColor(isBlocked ? theme.red : theme.text2)
                    .background(isBlocked ? theme.redBg : Color.clear)
                    .cornerRadius(6)
                    .overlay(RoundedRectangle(cornerRadius: 6).stroke(isBlocked ? theme.red.opacity(0.3) : theme.border, lineWidth: 1))

                    Button("绑定为我的号") {
                        store.bindAccount(accountId: accountId, alias: "我的账号")
                        Task { await loadOverview() }
                    }
                    .frame(maxWidth: .infinity).padding(.vertical, 7)
                    .font(.system(size: 12, weight: .medium)).foregroundColor(theme.text2)
                    .overlay(RoundedRectangle(cornerRadius: 6).stroke(theme.border, lineWidth: 1))
                }
            }
        }
    }

    private func recent20Card(_ ov: PlayerOverview) -> some View {
        ArcoCard(theme: theme) {
            HStack {
                Text("近 20 场走势").font(.system(size: 14, weight: .semibold)).foregroundColor(theme.text1)
                ArcoTagView(text: "\(ov.evaluation.wins)胜", tone: "green", theme: theme)
                ArcoTagView(text: "\(ov.evaluation.losses)负", tone: "red", theme: theme)
                Spacer()
                ArcoTagView(text: "评分 \(DotaMeta.fmt1(ov.evaluation.rating)) / 5", tone: "orange", theme: theme)
            }
            Text(ov.evaluation.comment).font(.system(size: 12)).foregroundColor(theme.text3)

            let cols = Array(repeating: GridItem(.flexible(), spacing: 5), count: 10)
            LazyVGrid(columns: cols, spacing: 5) {
                ForEach(ov.matches) { m in
                    NavigationLink(value: AppNavDest.match(m.matchId)) {
                        Text(m.mvp ? "★" : (m.win ? "W" : "L"))
                            .font(.system(size: 10, weight: .bold))
                            .foregroundColor(m.win ? theme.green : theme.red)
                            .frame(maxWidth: .infinity)
                            .frame(height: 24)
                            .background(m.win ? theme.greenBg : theme.redBg)
                            .cornerRadius(5)
                            .overlay(
                                RoundedRectangle(cornerRadius: 5)
                                    .stroke(m.mvp ? theme.orange : Color.clear, lineWidth: 1.5)
                            )
                    }
                }
            }
        }
    }

    private func subTabCard(_ ov: PlayerOverview) -> some View {
        ArcoCard(theme: theme) {
            Picker("分类", selection: $subTab) {
                Text("最近对局").tag("matches")
                Text("能力模型").tag("radar")
                Text("擅长英雄").tag("heroes")
                Text("开黑战友").tag("peers")
            }
            .pickerStyle(.segmented)
            .onChange(of: subTab) { next in
                if next == "radar" && radar == nil { Task { await loadRadar() } }
                if next == "heroes" && heroes.isEmpty { Task { await loadHeroes() } }
                if next == "peers" && peers.isEmpty { Task { await loadPeers() } }
            }

            if subTab == "matches" {
                HStack {
                    Text("点击对局查 10 人详情穿透看人").font(.system(size: 11)).foregroundColor(theme.text3)
                    Spacer()
                    ForEach([("all", "全部"), ("win", "胜"), ("loss", "负")], id: \.0) { k, l in
                        Button(l) { resultFilter = k }
                            .font(.system(size: 11, weight: resultFilter == k ? .bold : .regular))
                            .foregroundColor(resultFilter == k ? theme.blue : theme.text3)
                            .padding(.leading, 6)
                    }
                }
                let list = ov.matches.filter {
                    resultFilter == "all" || (resultFilter == "win" && $0.win) || (resultFilter == "loss" && !$0.win)
                }
                ForEach(list) { m in
                    NavigationLink(value: AppNavDest.match(m.matchId)) {
                        HStack(spacing: 9) {
                            RoundedRectangle(cornerRadius: 2)
                                .fill(m.win ? theme.green : theme.red)
                                .frame(width: 3, height: 32)
                            HeroTileView(short: m.heroShort, colorHex: m.heroColorHex, iconUrl: m.heroIconUrl)
                            VStack(alignment: .leading, spacing: 2) {
                                HStack(spacing: 5) {
                                    Text(m.heroName).font(.system(size: 13, weight: .semibold)).foregroundColor(theme.text1)
                                    ArcoTagView(text: m.win ? "胜" : "负", tone: m.win ? "green" : "red", theme: theme)
                                }
                                Text("\(m.ago) · \(m.party) · \(m.avgRankShort)").font(.system(size: 11)).foregroundColor(theme.text3)
                            }
                            Spacer()
                            VStack(alignment: .trailing, spacing: 2) {
                                Text("\(m.kills)/\(m.deaths)/\(m.assists)").font(.system(size: 13, weight: .bold)).foregroundColor(theme.text1)
                                Text("KDA \(m.kdaText) · \(m.duration)").font(.system(size: 11)).foregroundColor(theme.text3)
                            }
                        }
                        .padding(.vertical, 6)
                    }
                    Divider()
                }
            } else if subTab == "radar" {
                Picker("周期", selection: $radarRange) {
                    Text("近20场").tag("20")
                    Text("近100场").tag("100")
                    Text("生涯").tag("all")
                }
                .pickerStyle(.segmented)
                .onChange(of: radarRange) { _ in
                    radar = nil
                    Task { await loadRadar() }
                }
                if let rd = radar {
                    RadarChartView(radar: rd, theme: theme)
                    VStack(spacing: 6) {
                        HStack {
                            kpiCell(title: "场均GPM", value: "\(rd.metrics.avgGpm)", color: theme.orange)
                            kpiCell(title: "场均XPM", value: "\(rd.metrics.avgXpm)", color: theme.blue)
                            kpiCell(title: "场均KDA", value: DotaMeta.fmt1(rd.metrics.avgKda), color: theme.text1)
                        }
                        .padding(.vertical, 8).background(theme.fill1).cornerRadius(8)
                        HStack {
                            kpiCell(title: "场均输出", value: "\(DotaMeta.fmt1(Double(rd.metrics.avgHeroDmg) / 1000.0))k", color: theme.red)
                            kpiCell(title: "场均推塔", value: "\(DotaMeta.fmt1(Double(rd.metrics.avgTowerDmg) / 1000.0))k", color: theme.green)
                            kpiCell(title: "场均阵亡", value: DotaMeta.fmt1(rd.metrics.avgDeaths), color: theme.text2)
                        }
                        .padding(.vertical, 8).background(theme.fill1).cornerRadius(8)
                    }
                } else {
                    HStack { Spacer(); ProgressView(); Spacer() }.padding(.vertical, 28)
                }
            } else if subTab == "heroes" {
                if subLoading {
                    HStack { Spacer(); ProgressView(); Spacer() }.padding(.vertical, 24)
                } else {
                    let maxG = max(1, heroes.map(\.games).max() ?? 1)
                    ForEach(heroes) { h in
                        HStack(spacing: 10) {
                            HeroTileView(short: h.short, colorHex: h.colorHex, iconUrl: h.heroIconUrl)
                            VStack(alignment: .leading, spacing: 4) {
                                HStack {
                                    Text(h.name).font(.system(size: 13, weight: .semibold)).foregroundColor(theme.text1)
                                    Spacer()
                                    Text("\(h.wins)胜 / \(h.games)场").font(.system(size: 11)).foregroundColor(theme.text3)
                                }
                                ProgressView(value: Double(h.games), total: Double(maxG))
                                    .tint(h.winRate >= 52 ? theme.green : theme.blue)
                            }
                            Text(DotaMeta.fmtPct(h.winRate))
                                .font(.system(size: 13, weight: .bold))
                                .foregroundColor(h.winRate >= 50 ? theme.green : theme.red)
                                .frame(width: 52, alignment: .trailing)
                        }
                        .padding(.vertical, 4)
                    }
                }
            } else {
                if subLoading {
                    HStack { Spacer(); ProgressView(); Spacer() }.padding(.vertical, 24)
                } else if peers.isEmpty {
                    Text("暂无公开开黑战友记录").font(.system(size: 12)).foregroundColor(theme.text3)
                } else {
                    ForEach(peers) { pr in
                        NavigationLink(value: AppNavDest.player(pr.accountId)) {
                            HStack {
                                AvatarBadgeView(text: pr.personaName, size: 34, circle: true, theme: theme)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(pr.personaName).font(.system(size: 13, weight: .semibold)).foregroundColor(theme.text1)
                                    let ag = pr.againstGames > 0 ? " · 对手 \(pr.againstGames)局(\(DotaMeta.fmtPct(pr.againstWinRate)))" : ""
                                    Text("同队 \(pr.withGames)局 (\(DotaMeta.fmtPct(pr.winRate)))\(ag)").font(.system(size: 11)).foregroundColor(theme.text3)
                                }
                                Spacer()
                                ArcoTagView(text: DotaMeta.fmtPct(pr.winRate), tone: pr.winRate >= 50 ? "green" : "red", theme: theme)
                            }
                            .padding(.vertical, 4)
                        }
                    }
                }
            }
        }
    }

    private func kpiCell(title: String, value: String, color: Color) -> some View {
        VStack(spacing: 3) {
            Text(title).font(.system(size: 11)).foregroundColor(theme.text3)
            Text(value).font(.system(size: 15, weight: .bold)).foregroundColor(color)
        }
        .frame(maxWidth: .infinity)
    }

    private func loadOverview() async {
        // 请求令牌：模式已切换时，旧请求和后台刷新的结果不再写回
        let reqMode = mode
        loading = true
        errorMsg = nil
        let s = store.data.settings
        do {
            let ov = try await client.loadPlayerOverview(
                base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey,
                accountId: accountId, mode: mode,
                boundAccount: boundAccount, primaryId: primaryId,
                onRefreshed: { fresh in
                    Task { @MainActor in self.applyOverview(fresh, for: reqMode) }
                }
            )
            applyOverview(ov, for: reqMode)
        } catch {
            errorMsg = error.localizedDescription
        }
        loading = false
    }

    private func applyOverview(_ ov: PlayerOverview, for reqMode: GameModeFilter) {
        guard mode == reqMode else { return }
        overview = ov
        if ov.isPublic {
            store.recordHistory(accountId: accountId, personaName: ov.personaName, rankShort: ov.rankShort)
        }
    }

    private func loadRadar() async {
        // 结果只写回对应的"模式 + 范围"，快速切换时不会被旧请求覆盖
        let reqMode = mode
        let reqRange = radarRange
        subLoading = true
        let s = store.data.settings
        let data = await client.loadRadar(
            base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey,
            accountId: accountId, mode: mode, range: radarRange,
            onRefreshed: { fresh in
                Task { @MainActor in self.applyRadar(fresh, mode: reqMode, range: reqRange) }
            }
        )
        applyRadar(data, mode: reqMode, range: reqRange)
        subLoading = false
    }

    private func applyRadar(_ data: RadarData, mode reqMode: GameModeFilter, range reqRange: String) {
        guard mode == reqMode, radarRange == reqRange else { return }
        radar = data
    }

    private func loadHeroes() async {
        let reqMode = mode
        subLoading = true
        let s = store.data.settings
        let list = (try? await client.loadHeroes(
            base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey,
            accountId: accountId, mode: mode,
            onRefreshed: { fresh in
                Task { @MainActor in
                    if self.mode == reqMode { self.heroes = fresh }
                }
            }
        )) ?? []
        if mode == reqMode { heroes = list }
        subLoading = false
    }

    private func loadPeers() async {
        subLoading = true
        let s = store.data.settings
        peers = (try? await client.loadPeers(
            base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey,
            accountId: accountId,
            onRefreshed: { fresh in
                Task { @MainActor in self.peers = fresh }
            }
        )) ?? []
        subLoading = false
    }
}
