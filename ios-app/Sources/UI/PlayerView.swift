import SwiftUI
import UIKit

/// 对局列表的筛选条件（OpenDota 不支持按开黑人数查询，那一项在本地过滤）
private struct MatchFilters: Equatable {
    var hero: Int? = nil
    var days: Int? = nil
    var party: Int = 0
    var active: Bool { hero != nil || days != nil || party > 0 }
}

struct PlayerView: View {
    @EnvironmentObject var store: LocalStore
    @Environment(\.dismiss) private var dismiss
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
    @State private var refreshing = false
    // 这个页面上各块数据的新鲜程度：是否正在显示缓存、刷新是否失败（顶部提示条用）
    @StateObject private var notices = NoticeBoard()

    @State private var radar: RadarData? = nil
    @State private var heroes: [HeroStatItem] = []
    @State private var peers: [PeerStatItem] = []
    @State private var subLoading = false

    // 对局列表的筛选与分页：不筛选时前 20 场来自概览，"加载更多"从第 21 场开始；有筛选时全部来自对局列表接口
    @State private var filters = MatchFilters()
    @State private var extraMatches: [MatchSummary] = []
    @State private var listOffset = 20
    @State private var hasMore = true
    @State private var listLoading = false
    @State private var listReq = 0
    @State private var listError: String? = nil
    @State private var showHeroPicker = false
    @State private var showDaysDialog = false
    @State private var showPartyDialog = false

    // 段位 / 参考分走势
    @State private var trend: RankTrend? = nil
    @State private var trendLoading = false

    // AI 分析结果按"玩家 + 模式"保存在本机：再次打开时直接显示上次的结果
    @State private var aiResult: String? = nil
    @State private var aiIsSaved = false
    @State private var aiLoading = false
    @State private var aiError: String? = nil
    @State private var showAiSettings = false

    @State private var showMmrSheet = false
    @State private var relationSheetType: String? = nil
    @State private var copiedHint = false

    private var theme: ArcoTheme { ArcoTheme(dark: store.data.settings.darkMode) }
    private var aiProfile: LlmProfile { store.data.settings.currentAiProfile }
    private var aiKey: String { "player:\(accountId):\(mode.rawValue)" }
    private var savedAnalysis: AiResultEntry? { store.data.aiResults[aiKey] }
    private var boundAccount: BoundAccount? { store.data.boundAccounts.first { $0.accountId == accountId } }
    private var primaryId: String? { store.data.boundAccounts.first { $0.isPrimary }?.accountId ?? store.data.boundAccounts.first?.accountId }
    private var isFriend: Bool { store.data.relations.contains { $0.accountId == accountId && $0.type == "FRIEND" } }
    private var isFollowed: Bool { store.data.relations.contains { $0.accountId == accountId && $0.type == "FOLLOW" } }
    private var isBlocked: Bool { store.data.relations.contains { $0.accountId == accountId && $0.type == "BLACKLIST" } }

    var body: some View {
        ScrollView {
            VStack(spacing: 10) {
                // 页面正在显示本地缓存（刷新中 / 刷新失败）时的提示
                if let n = notices.overall {
                    StaleBannerView(notice: n, theme: theme, onRetry: { Task { await refreshAll() } })
                }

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
                        ErrorStateView(message: err, theme: theme) { Task { await loadOverview() } }
                    }
                } else if let ov = overview {
                    if !ov.hasProfile {
                        // OpenDota 查不到这个账号：和"没开公开比赛数据"是两回事，提示要区分开
                        notFoundCard(ov)
                    } else if !ov.isPublic {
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
                                        let text = try await aiClient.analyzePlayer(profile: aiProfile, ov: ov, modeLabel: mode.label, radar: r, heroes: hs)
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
                        subTabCard(ov)
                    }
                }
            }
            .padding(12)
        }
        .background(theme.canvas)
        .navigationTitle(boundAccount != nil ? "我的档案" : (overview?.personaName ?? "玩家档案"))
        .navigationBarTitleDisplayMode(.inline)
        .refreshable { await refreshAll() }
        .task(id: "\(accountId)_\(mode.rawValue)") {
            radar = nil
            heroes = []
            trend = nil
            resetMatchList()
            aiResult = savedAnalysis?.text
            aiIsSaved = aiResult != nil
            await loadOverview()
            if subTab == "radar" { await loadRadar() }
            if subTab == "heroes" { await loadHeroes() }
            if subTab == "trend" { await loadTrend() }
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
        .sheet(isPresented: $showHeroPicker) {
            HeroPickerSheet(
                heroes: DotaMeta.allHeroes,
                selected: filters.hero,
                theme: theme,
                onSelect: { id in
                    showHeroPicker = false
                    var next = filters
                    next.hero = id
                    applyFilters(next)
                },
                onClose: { showHeroPicker = false }
            )
        }
        .confirmationDialog("时间范围", isPresented: $showDaysDialog, titleVisibility: .visible) {
            Button("全部时间") { var f = filters; f.days = nil; applyFilters(f) }
            Button("近 7 天") { var f = filters; f.days = 7; applyFilters(f) }
            Button("近 30 天") { var f = filters; f.days = 30; applyFilters(f) }
            Button("近 90 天") { var f = filters; f.days = 90; applyFilters(f) }
            Button("近一年") { var f = filters; f.days = 365; applyFilters(f) }
            Button("取消", role: .cancel) {}
        }
        .confirmationDialog("开黑人数", isPresented: $showPartyDialog, titleVisibility: .visible) {
            Button("不限") { var f = filters; f.party = 0; applyFilters(f) }
            Button("单排") { var f = filters; f.party = 1; applyFilters(f) }
            Button("2 人开黑") { var f = filters; f.party = 2; applyFilters(f) }
            Button("3 人开黑") { var f = filters; f.party = 3; applyFilters(f) }
            Button("4 人开黑") { var f = filters; f.party = 4; applyFilters(f) }
            Button("5 人开黑") { var f = filters; f.party = 5; applyFilters(f) }
            Button("取消", role: .cancel) {}
        } message: {
            Text("OpenDota 不支持按开黑人数查询，这一项会在已加载的对局里过滤。")
        }
    }

    private func notFoundCard(_ ov: PlayerOverview) -> some View {
        ArcoCard(theme: theme) {
            HStack {
                AvatarBadgeView(text: "未找到", size: 44, theme: theme)
                VStack(alignment: .leading, spacing: 2) {
                    Text("未找到该账号").font(.system(size: 16, weight: .bold)).foregroundColor(theme.text1)
                    Text("ID: \(ov.accountId)").font(.system(size: 12)).foregroundColor(theme.text3)
                }
                Spacer()
            }
            Text("OpenDota 没有这个账号的资料。可能是 ID 不对（支持 32 位游戏 ID，如 898754153；或 17 位 Steam64 ID），也可能是 OpenDota 还没收录——点「尝试刷新」让它去 Steam 查一次，稍后再看。")
                .font(.system(size: 12)).foregroundColor(theme.text2).padding(.vertical, 6)
            HStack(spacing: 8) {
                Button(refreshing ? "刷新中..." : "↻ 尝试刷新") { Task { await refreshAll() } }
                    .frame(maxWidth: .infinity).padding(.vertical, 8)
                    .background(theme.blue).foregroundColor(.white).cornerRadius(6).font(.system(size: 12, weight: .semibold))
                Button("返回") { dismiss() }
                    .frame(maxWidth: .infinity).padding(.vertical, 8)
                    .background(theme.fill2).foregroundColor(theme.text1).cornerRadius(6).font(.system(size: 12, weight: .medium))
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
                ArcoTagView(text: "暂无对局数据", tone: "orange", theme: theme)
            }
            Text("OpenDota 还没有这个玩家的对局记录。两种可能：对方没有在 Dota 2「设置 → 社交」里开启「公开比赛数据」；或者 OpenDota 还没去 Steam 同步过这个账号。点下方刷新会让 OpenDota 立即同步一次，通常几十秒后就有数据。")
                .font(.system(size: 12)).foregroundColor(theme.text2).padding(.vertical, 6)
            HStack(spacing: 8) {
                Button(refreshing ? "刷新中..." : "↻ 尝试刷新") { Task { await refreshAll() } }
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
                    Button(refreshing ? "刷新中..." : "↻ 刷新") { Task { await refreshAll() } }
                        .font(.system(size: 12, weight: .medium))
                        .padding(.horizontal, 10).padding(.vertical, 6)
                        .background(theme.fill2).foregroundColor(theme.text1).cornerRadius(6)
                } else {
                    HStack(spacing: 6) {
                        Button("↻") { Task { await refreshAll() } }
                            .font(.system(size: 12, weight: .semibold))
                            .padding(.horizontal, 9).padding(.vertical, 6)
                            .overlay(RoundedRectangle(cornerRadius: 6).stroke(theme.border, lineWidth: 1))
                            .foregroundColor(theme.text2)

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

    // MARK: - 子页签

    private func subTabCard(_ ov: PlayerOverview) -> some View {
        ArcoCard(theme: theme) {
            Picker("分类", selection: $subTab) {
                Text("对局").tag("matches")
                Text("能力").tag("radar")
                Text("英雄").tag("heroes")
                Text("走势").tag("trend")
                Text("战友").tag("peers")
            }
            .pickerStyle(.segmented)
            .onChange(of: subTab) { next in
                if next == "radar" && radar == nil { Task { await loadRadar() } }
                if next == "heroes" && heroes.isEmpty { Task { await loadHeroes() } }
                if next == "trend" && trend == nil { Task { await loadTrend() } }
                if next == "peers" && peers.isEmpty { Task { await loadPeers() } }
            }

            if subTab == "matches" {
                matchesSection(ov)
            } else if subTab == "trend" {
                trendSection
            } else if subTab == "radar" {
                radarSection
            } else if subTab == "heroes" {
                heroesSection
            } else {
                peersSection
            }
        }
    }

    private var baseMatches: [MatchSummary] { filters.active ? [] : (overview?.matches ?? []) }

    private var visibleMatches: [MatchSummary] {
        (baseMatches + extraMatches)
            .filter { filters.party == 0 || $0.partySize == filters.party }
            .filter { resultFilter == "all" || (resultFilter == "win" && $0.win) || (resultFilter == "loss" && !$0.win) }
    }

    private var canLoadMore: Bool { hasMore && (filters.active || baseMatches.count >= 20) }

    private func filterChip(_ label: String, active: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(label)
                .font(.system(size: 12, weight: active ? .semibold : .regular))
                .foregroundColor(active ? theme.blue : theme.text2)
                .padding(.horizontal, 12)
                .padding(.vertical, 6)
                .background(active ? theme.blueBg : theme.fill2)
                .cornerRadius(999)
                .overlay(RoundedRectangle(cornerRadius: 999).stroke(active ? theme.blue : theme.border, lineWidth: 1))
        }
        .buttonStyle(.plain)
    }

    private func matchesSection(_ ov: PlayerOverview) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            // 筛选条：英雄 / 时间范围 / 开黑人数
            HStack(spacing: 6) {
                filterChip(
                    filters.hero.map { "英雄：\(DotaMeta.getHero($0).name)" } ?? "按英雄筛选",
                    active: filters.hero != nil
                ) { showHeroPicker = true }
                filterChip(filters.days.map { "近 \($0) 天" } ?? "时间范围", active: filters.days != nil) { showDaysDialog = true }
                filterChip(filters.party > 0 ? "\(filters.party) 人开黑" : "开黑人数", active: filters.party > 0) { showPartyDialog = true }
            }

            HStack {
                Text("点击对局查看 10 人详情").font(.system(size: 11)).foregroundColor(theme.text3)
                Spacer()
                ForEach([("all", "全部"), ("win", "胜场"), ("loss", "败场")], id: \.0) { k, l in
                    Button(l) { resultFilter = k }
                        .font(.system(size: 11, weight: resultFilter == k ? .bold : .regular))
                        .foregroundColor(resultFilter == k ? theme.blue : theme.text3)
                        .padding(.leading, 6)
                }
            }
            if filters.active {
                Button("清除筛选") {
                    applyFilters(MatchFilters())
                }
                .font(.system(size: 11)).foregroundColor(theme.blue)
            }

            let list = visibleMatches
            if let err = listError {
                Text(err).font(.system(size: 12)).foregroundColor(theme.red)
            }
            if list.isEmpty && !listLoading {
                Text(filters.active ? "该筛选条件下没有对局" : "该模式下暂无公开对局")
                    .font(.system(size: 12)).foregroundColor(theme.text3).padding(.vertical, 14)
            } else {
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
                                // "xx前"按当前时间现算，数据来自缓存时也不会显示过期的文字
                                Text("\(DotaMeta.whenText(m.startTime, fallback: m.ago)) · \(m.party) · \(m.avgRankShort)")
                                    .font(.system(size: 11)).foregroundColor(theme.text3)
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
            }

            if listLoading {
                HStack { Spacer(); ProgressView().scaleEffect(0.8); Spacer() }.padding(.vertical, 10)
            } else if canLoadMore && !list.isEmpty {
                Button("加载更多对局") { Task { await loadMatchList(reset: false) } }
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundColor(theme.blue)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 10)
            } else if !hasMore && baseMatches.count + extraMatches.count > 20 {
                Text("已经到底了").font(.system(size: 11)).foregroundColor(theme.text3)
                    .frame(maxWidth: .infinity).padding(.vertical, 8)
            }
        }
    }

    private var trendSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            if let t = trend, t.hasData {
                let pts = t.points
                let last = pts[pts.count - 1]
                let best = pts.max { ($0.mmr ?? $0.estimatedMmr) < ($1.mmr ?? $1.estimatedMmr) } ?? last
                HStack {
                    Text(t.source == RankTrend.sourceHistory ? "段位变化历史" : "按对局平均段位估算")
                        .font(.system(size: 12)).foregroundColor(theme.text2)
                    Spacer()
                    ArcoTagView(text: "\(pts.count) 个记录点", tone: "gray", theme: theme)
                }
                RankTrendChartView(points: pts, theme: theme)
                HStack {
                    kpiCell(title: "当前段位", value: last.rankShort, color: theme.blue)
                    kpiCell(title: "参考分", value: String(last.mmr ?? last.estimatedMmr), color: theme.text1)
                    kpiCell(title: "期间最高", value: best.rankShort, color: theme.green)
                }
                .padding(.vertical, 10)
                .background(theme.fill1)
                .cornerRadius(8)
                Text("参考分按段位估算，不是天梯分数。" + (t.source == RankTrend.sourceMatches ? "每个点是当天天梯对局的平均段位（匹配按分数排队，平均段位接近当时的段位）。" : ""))
                    .font(.system(size: 11)).foregroundColor(theme.text3)
            } else if trendLoading {
                HStack { Spacer(); ProgressView(); Spacer() }.padding(.vertical, 28)
            } else {
                Text("暂无可用的段位走势数据。OpenDota 只为部分玩家保留段位历史，近期也没有足够的天梯对局用来估算。")
                    .font(.system(size: 12)).foregroundColor(theme.text3).padding(.vertical, 14)
            }
        }
    }

    private var radarSection: some View {
        VStack(alignment: .leading, spacing: 8) {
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
        }
    }

    private var heroesSection: some View {
        VStack(alignment: .leading, spacing: 8) {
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
        }
    }

    private var peersSection: some View {
        VStack(alignment: .leading, spacing: 8) {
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

    private func kpiCell(title: String, value: String, color: Color) -> some View {
        VStack(spacing: 3) {
            Text(title).font(.system(size: 11)).foregroundColor(theme.text3)
            Text(value).font(.system(size: 15, weight: .bold)).foregroundColor(color)
        }
        .frame(maxWidth: .infinity)
    }

    // MARK: - 数据加载

    private func statusHandler(_ key: String, valid: @escaping () -> Bool) -> ((LoadStatus) -> Void) {
        { status in
            Task { @MainActor in
                if valid() { self.notices.set(key, status.notice) }
            }
        }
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
                },
                onStatus: statusHandler("overview") { self.mode == reqMode }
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

    private func resetMatchList() {
        // 作正在进行中的加载
        listReq += 1
        extraMatches = []
        listOffset = filters.active ? 0 : 20
        hasMore = true
        listLoading = false
        listError = nil
    }

    private func applyFilters(_ next: MatchFilters) {
        filters = next
        resetMatchList()
        if next.active { Task { await loadMatchList(reset: true) } }
    }

    /// 对局列表的一页。开黑人数 OpenDota 不支持筛选：某一页被过滤空了就继续取下一页（最多 5 页）
    private func loadMatchList(reset: Bool) async {
        if listLoading { return }
        if !reset && !hasMore { return }
        listReq += 1
        let req = listReq
        let reqMode = mode
        let reqFilters = filters
        let s = store.data.settings
        listLoading = true
        listError = nil
        var offset = reset ? (reqFilters.active ? 0 : 20) : listOffset
        var collected: [MatchSummary] = []
        var more = false
        do {
            for _ in 0..<5 {
                let page = try await client.loadMatchList(
                    base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey,
                    accountId: accountId, mode: reqMode, offset: offset,
                    heroId: reqFilters.hero, days: reqFilters.days,
                    onStatus: { status in
                        Task { @MainActor in
                            if req == self.listReq { self.notices.set("list", status.notice) }
                        }
                    }
                )
                if req != listReq { return }
                offset += page.matches.count
                more = page.hasMore
                collected += page.matches.filter { reqFilters.party == 0 || $0.partySize == reqFilters.party }
                if !collected.isEmpty || !more { break }
            }
            extraMatches = reset ? collected : extraMatches + collected
            listOffset = offset
            hasMore = more
        } catch {
            if req == listReq { listError = error.localizedDescription }
        }
        if req == listReq { listLoading = false }
    }

    private func loadTrend() async {
        trendLoading = true
        let s = store.data.settings
        do {
            trend = try await client.loadRankTrend(base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey, accountId: accountId, onStatus: statusHandler("trend") { true })
        } catch {
            trend = nil
        }
        trendLoading = false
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
            },
            onStatus: statusHandler("radar") { self.mode == reqMode && self.radarRange == reqRange }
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
            },
            onStatus: statusHandler("heroes") { self.mode == reqMode }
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
            },
            onStatus: statusHandler("peers") { true }
        )) ?? []
        subLoading = false
    }

    /// 下拉刷新 / 提示条上的重试：向 OpenDota 提交刷新，然后把当前页面的数据全部重新拉一遍
    private func refreshAll() async {
        if refreshing { return }
        refreshing = true
        let started = Date()
        let s = store.data.settings
        await client.refreshPlayer(base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey, accountId: accountId)
        await loadOverview()
        resetMatchList()
        if filters.active { await loadMatchList(reset: true) }
        if subTab == "trend" { await loadTrend() }
        if subTab == "radar" { await loadRadar() }
        if subTab == "heroes" { await loadHeroes() }
        if subTab == "peers" { await loadPeers() }
        // 转圈至少停留 800ms，避免一闪而过
        let elapsed = Date().timeIntervalSince(started)
        if elapsed < 0.8 {
            try? await Task.sleep(nanoseconds: UInt64((0.8 - elapsed) * 1_000_000_000))
        }
        refreshing = false
    }
}

/// AI 卡片上的说明：当前显示的是上次保存的分析结果
func savedAiNote(_ entry: AiResultEntry?) -> String? {
    guard let entry = entry else { return nil }
    let when = DotaMeta.formatRelativeTime(Int64(entry.savedAt))
    return "这是上次保存的分析结果（\(when)）"
}
