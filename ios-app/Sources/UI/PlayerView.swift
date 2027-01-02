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

    // 每周战报 / 迷乱奇境（v1.5.1）：概览出来之后在后台取，有数据才显示卡片；取不到（nil）不显示，不影响页面其它部分
    @State private var weekly: WeeklyReport? = nil
    @State private var eventReport: EventReport? = nil

    // AI 分析结果按"玩家 + 模式"保存在本机：再次打开时直接显示上次的结果，想重来点"重新分析"
    @State private var aiResult: String? = nil
    @State private var aiLoading = false
    @State private var aiError: String? = nil
    @State private var showAiSettings = false

    @State private var relationSheetType: String? = nil
    @State private var copiedHint = false
    // 点英雄榜里的英雄后滚到页签卡片（每次点都 +1 触发一次滚动）
    @State private var tabsScrollToken = 0

    private var theme: ArcoTheme { ArcoTheme(dark: store.data.settings.darkMode) }
    private var aiProfile: LlmProfile { store.data.settings.currentAiProfile }
    private var aiKey: String { "player:\(accountId):\(mode.rawValue)" }
    private var savedAnalysis: AiResultEntry? { store.data.aiResults[aiKey] }
    private var hasAiKey: Bool { !aiProfile.apiKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
    private var boundAccount: BoundAccount? { store.data.boundAccounts.first { $0.accountId == accountId } }
    private var primaryId: String? { store.data.boundAccounts.first { $0.isPrimary }?.accountId ?? store.data.boundAccounts.first?.accountId }
    private var isFriend: Bool { store.data.relations.contains { $0.accountId == accountId && $0.type == "FRIEND" } }
    private var isFollowed: Bool { store.data.relations.contains { $0.accountId == accountId && $0.type == "FOLLOW" } }
    private var isBlocked: Bool { store.data.relations.contains { $0.accountId == accountId && $0.type == "BLACKLIST" } }

    var body: some View {
        ScrollViewReader { proxy in
        ScrollView {
            VStack(spacing: 12) {
                // 页面正在显示本地缓存（刷新中 / 刷新失败）时的提示
                if let n = notices.overall {
                    StaleBannerView(notice: n, theme: theme, onRetry: { Task { await refreshAll() } })
                }

                if loading && overview == nil {
                    loadingSkeleton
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
                        // 每周战报（最近一周）+ 迷乱奇境（有活动局才显示）：和网页一样放在近 20 场下面、AI 教练上面
                        if let w = weekly, !w.weeks.isEmpty {
                            WeeklyCardView(report: w, theme: theme)
                        }
                        if let ev = eventReport, ev.games > 0 {
                            EventCardView(report: ev, theme: theme)
                        }
                        // AI 教练：没配置密钥时不显示空卡（入口在"我的"里）
                        if hasAiKey {
                            AiAnalysisCardView(
                                title: "AI 教练综合点评",
                                buttonText: "深度分析",
                                modelBadge: aiProfile.model,
                                result: aiResult,
                                loading: aiLoading,
                                error: aiError,
                                hasApiKey: true,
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
                                            store.saveAiResult(key: aiKey, text: text, model: aiProfile.model)
                                        } catch { aiError = error.localizedDescription }
                                        aiLoading = false
                                    }
                                },
                                onOpenSettings: { showAiSettings = true }
                            )
                        }
                        subTabCard(ov)
                    }
                }
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 12)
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
            await loadOverview()
            if subTab == "radar" { await loadRadar() }
            if subTab == "heroes" { await loadHeroes() }
            if subTab == "trend" { await loadTrend() }
            // 战报不随模式变（看的是全部模式）：第一次打开、或上次没拿到才取
            if overview?.isPublic == true && weekly == nil && eventReport == nil { await loadReports() }
        }
        .navigationDestination(isPresented: $showAiSettings) {
            AiSettingsView(aiClient: aiClient)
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
        .onChange(of: tabsScrollToken) { _ in
            withAnimation(.easeOut(duration: 0.2)) {
                proxy.scrollTo("playerTabs", anchor: .top)
            }
        }
        }
    }

    // MARK: - 加载中 / 异常状态

    private var loadingSkeleton: some View {
        VStack(spacing: 12) {
            ArcoCard(theme: theme, padding: 0, spacing: 0) {
                theme.fill2.frame(height: 72)
                VStack(alignment: .leading, spacing: 0) {
                    SkeletonPlayerHeader(theme: theme)
                    Spacer().frame(height: 14)
                    HStack(spacing: 12) {
                        Skeleton(theme: theme, radius: 28).frame(width: 56, height: 56)
                        SkeletonLine(theme: theme, width: 120, height: 24)
                    }
                    Spacer().frame(height: 14)
                    Skeleton(theme: theme, radius: 7).frame(height: 14)
                }
                .padding(12)
            }
            ArcoCard(theme: theme, spacing: 8) {
                SkeletonLine(theme: theme, width: 96)
                Skeleton(theme: theme, radius: 10).frame(height: 100)
            }
        }
    }

    private func notFoundCard(_ ov: PlayerOverview) -> some View {
        ArcoCard(theme: theme, spacing: 14) {
            HStack(spacing: 10) {
                AvatarBadgeView(text: "未找到", size: 44, theme: theme)
                VStack(alignment: .leading, spacing: 2) {
                    Text("未找到该账号").font(.system(size: 16, weight: .bold)).foregroundColor(theme.text1)
                    Text("ID: \(ov.accountId)").font(.system(size: 12)).foregroundColor(theme.text3)
                }
                Spacer()
            }
            Text("OpenDota 没有这个账号的资料。可能是 ID 不对（支持 32 位游戏 ID，如 898754153；或 17 位 Steam64 ID），也可能是 OpenDota 还没收录——点「尝试刷新」让它去 Steam 查一次，稍后再看。")
                .font(.system(size: 13)).foregroundColor(theme.text2).lineSpacing(3)
            HStack(spacing: 8) {
                Button(refreshing ? "刷新中..." : "尝试刷新") { Task { await refreshAll() } }
                    .frame(maxWidth: .infinity).frame(minHeight: 42)
                    .background(theme.accentFill).foregroundColor(theme.onAccent).clipShape(RoundedRectangle(cornerRadius: 10)).font(.system(size: 13, weight: .semibold))
                Button("返回") { dismiss() }
                    .frame(maxWidth: .infinity).frame(minHeight: 42)
                    .background(theme.fill2).foregroundColor(theme.text1).clipShape(RoundedRectangle(cornerRadius: 10)).font(.system(size: 13, weight: .medium))
            }
            .buttonStyle(.plain)
        }
    }

    private func privateStateCard(_ ov: PlayerOverview) -> some View {
        ArcoCard(theme: theme, spacing: 14) {
            HStack(spacing: 10) {
                AvatarBadgeView(text: ov.personaName, size: 44, theme: theme)
                VStack(alignment: .leading, spacing: 2) {
                    Text(ov.personaName).font(.system(size: 16, weight: .bold)).foregroundColor(theme.text1)
                    Text("ID: \(ov.accountId)").font(.system(size: 12)).foregroundColor(theme.text3)
                }
                Spacer()
                ArcoTagView(text: "暂无对局数据", tone: "orange", theme: theme)
            }
            Text("OpenDota 还没有这个玩家的对局记录。两种可能：对方没有在 Dota 2「设置 → 社交」里开启「公开比赛数据」；或者 OpenDota 还没去 Steam 同步过这个账号。点下方刷新会让 OpenDota 立即同步一次，通常几十秒后就有数据。")
                .font(.system(size: 13)).foregroundColor(theme.text2).lineSpacing(3)
            HStack(spacing: 8) {
                Button(refreshing ? "刷新中..." : "尝试刷新") { Task { await refreshAll() } }
                    .frame(maxWidth: .infinity).frame(minHeight: 42)
                    .background(theme.accentFill).foregroundColor(theme.onAccent).clipShape(RoundedRectangle(cornerRadius: 10)).font(.system(size: 13, weight: .semibold))
                Button(isFriend ? "移出好友" : "加为好友") {
                    if isFriend { store.removeRelation(accountId: accountId, type: "FRIEND") }
                    else { relationSheetType = "FRIEND" }
                }
                .frame(maxWidth: .infinity).frame(minHeight: 42)
                .background(theme.fill2).foregroundColor(theme.text1).clipShape(RoundedRectangle(cornerRadius: 10)).font(.system(size: 13, weight: .medium))
            }
            .buttonStyle(.plain)
        }
    }

    // MARK: - 资料卡

    private func headerCard(_ ov: PlayerOverview) -> some View {
        let cover = ov.matches.first?.heroIconUrl ?? ""
        return VStack(alignment: .leading, spacing: 0) {
            // 最近一场的英雄原图当封面
            ZStack {
                theme.fill2
                if !cover.isEmpty {
                    FillImage(url: cover, alignment: .top)
                }
                LinearGradient(stops: [
                    .init(color: theme.card.opacity(0), location: 0.0),
                    .init(color: theme.card.opacity(0), location: 0.55),
                    .init(color: theme.card, location: 1.0)
                ], startPoint: .top, endPoint: .bottom)
            }
            .frame(height: 86)
            .clipped()

            VStack(alignment: .leading, spacing: 0) {
                HStack(spacing: 10) {
                    AvatarImage(url: ov.avatarUrl, name: ov.personaName, size: 48, circle: false, theme: theme)
                        .overlay(RoundedRectangle(cornerRadius: 14).stroke(theme.card, lineWidth: 3))
                    VStack(alignment: .leading, spacing: 2) {
                        Text(ov.personaName).font(.system(size: 18, weight: .heavy)).foregroundColor(theme.text1).lineLimit(1)
                        HStack(spacing: 6) {
                            // 段位徽章 + 段位名（未定级只有文字）
                            RankMedalRow(rankTier: ov.rankTier, leaderboardRank: ov.leaderboardRank, text: ov.rankName.isEmpty ? ov.rankShort : ov.rankName, size: 20, theme: theme)
                            Button(action: {
                                UIPasteboard.general.string = ov.accountId
                                copiedHint = true
                                DispatchQueue.main.asyncAfter(deadline: .now() + 1.5) { copiedHint = false }
                            }) {
                                Text(copiedHint ? "已复制 ID: \(ov.accountId)" : "· ID \(ov.accountId)")
                                    .font(.system(size: 12))
                                    .foregroundColor(theme.text3)
                                    .lineLimit(1)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    Spacer(minLength: 4)
                    // 已绑定的账号只有一个刷新按钮；别人的档案可以关注 / 加好友
                    if boundAccount != nil {
                        Button {
                            Task { await refreshAll() }
                        } label: {
                            Image(systemName: "arrow.clockwise")
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundColor(theme.blue)
                                .frame(width: 40, height: 40)
                                .background(theme.blueBg)
                                .clipShape(RoundedRectangle(cornerRadius: 12))
                        }
                        .buttonStyle(.plain)
                        .disabled(refreshing)
                    }
                }
                if boundAccount == nil {
                    Spacer().frame(height: 8)
                    HStack(spacing: 8) {
                        Button {
                            Task { await refreshAll() }
                        } label: {
                            HStack(spacing: 4) {
                                Image(systemName: "arrow.clockwise").font(.system(size: 12, weight: .semibold))
                                Text(refreshing ? "刷新中..." : "刷新").font(.system(size: 13))
                            }
                            .foregroundColor(theme.text1)
                            .padding(.horizontal, 12).padding(.vertical, 8)
                            .overlay(RoundedRectangle(cornerRadius: 10).stroke(theme.border, lineWidth: 1))
                        }
                        .buttonStyle(.plain)
                        Button(isFollowed ? "已关注" : "关注") {
                            if isFollowed { store.removeRelation(accountId: accountId, type: "FOLLOW") }
                            else { relationSheetType = "FOLLOW" }
                        }
                        .font(.system(size: 13))
                        .foregroundColor(isFollowed ? theme.purple : theme.text1)
                        .padding(.horizontal, 14).padding(.vertical, 8)
                        .background(isFollowed ? theme.purpleBg : Color.clear)
                        .clipShape(RoundedRectangle(cornerRadius: 10))
                        .overlay(RoundedRectangle(cornerRadius: 10).stroke(theme.border, lineWidth: 1))
                        .buttonStyle(.plain)
                        Button(isFriend ? "好友" : "加好友") {
                            if isFriend { store.removeRelation(accountId: accountId, type: "FRIEND") }
                            else { relationSheetType = "FRIEND" }
                        }
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundColor(isFriend ? theme.blue : theme.onAccent)
                        .padding(.horizontal, 14).padding(.vertical, 8)
                        .background(isFriend ? theme.blueBg : theme.accentFill)
                        .clipShape(RoundedRectangle(cornerRadius: 10))
                        .buttonStyle(.plain)
                    }
                }

                Spacer().frame(height: 10)
                let refRange = ov.mmrRefRange.isEmpty ? DotaMeta.rankRangeText(ov.rankTier) : ov.mmrRefRange
                HStack(spacing: 12) {
                    RankMedal(rankTier: ov.rankTier, leaderboardRank: ov.leaderboardRank, size: 54, theme: theme)
                    VStack(alignment: .leading, spacing: 2) {
                        // 天梯分是自动估算的（段位区间 + 近期天梯胜负 ±25/场），显示为 ≈ 数值
                        Text(ov.displayMmr.map { "≈\($0)" } ?? "--")
                            .font(.system(size: 26, weight: .heavy))
                            .monospacedDigit()
                            .foregroundColor(theme.goldText)
                        Text(refRange.isEmpty ? "天梯分 · 估算" : "估算 · 参考 \(refRange)")
                            .font(.system(size: 12))
                            .monospacedDigit()
                            .foregroundColor(theme.text3)
                            .lineLimit(1)
                    }
                    Spacer(minLength: 4)
                    if let delta = ov.recentMmrDelta {
                        let sign = delta > 0 ? "+\(delta)" : (delta < 0 ? "\(delta)" : "±0")
                        let fg = delta > 0 ? theme.textGreen : (delta < 0 ? theme.textRed : theme.text3)
                        let bg = delta > 0 ? theme.greenBg : (delta < 0 ? theme.redBg : theme.fill2)
                        Text("近10场 \(sign)")
                            .font(.system(size: 11.5, weight: .semibold))
                            .monospacedDigit()
                            .foregroundColor(fg)
                            .padding(.horizontal, 9)
                            .padding(.vertical, 5)
                            .background(bg)
                            .clipShape(Capsule())
                    }
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 10)
                .background(
                    LinearGradient(
                        colors: [theme.gold.opacity(theme.dark ? 0.12 : 0.09), theme.fill1],
                        startPoint: .leading,
                        endPoint: .trailing
                    )
                )
                .clipShape(RoundedRectangle(cornerRadius: 14))
                .overlay(RoundedRectangle(cornerRadius: 14).stroke(theme.gold.opacity(0.24), lineWidth: 0.75))

                Spacer().frame(height: 10)
                StatStrip(
                    items: [("场次", "\(ov.totalMatches)"), ("胜率", DotaMeta.fmtPct(ov.winRate)), ("近 20 场 KDA", ov.evaluation.kdaText)],
                    colors: [theme.text1, ov.winRate >= 50 ? theme.textGreen : theme.textRed, theme.text1],
                    theme: theme
                )

                Spacer().frame(height: 10)
                ArcoSegmented(
                    options: GameModeFilter.allCases.map { ($0.rawValue, $0.label) },
                    selected: mode.rawValue,
                    theme: theme
                ) { next in
                    if let m = GameModeFilter(rawValue: next) { mode = m }
                }

                if let peer = ov.peerWithMe {
                    Spacer().frame(height: 8)
                    HStack(spacing: 6) {
                        Text("与我的主号同队开黑 \(peer.total) 场").font(.system(size: 12)).foregroundColor(theme.blue)
                        Spacer(minLength: 4)
                        // 胜 / 负一律写成"x 胜 / y 负"
                        Text("\(peer.wins) 胜 / \(peer.losses) 负（\(DotaMeta.fmtPct(peer.winRate))）")
                            .font(.system(size: 12, weight: .bold)).foregroundColor(theme.blue).lineLimit(1)
                    }
                    .padding(.horizontal, 12).padding(.vertical, 10)
                    .frame(maxWidth: .infinity)
                    .background(theme.blueBg)
                    .clipShape(RoundedRectangle(cornerRadius: 12))
                }

                // 已绑定的账号没有额外操作（天梯分是自动估算的，不再手动记录）
                if boundAccount == nil {
                    Spacer().frame(height: 8)
                    HStack(spacing: 8) {
                        Button(isBlocked ? "已在避坑名单" : "加入避坑名单") {
                            if isBlocked { store.removeRelation(accountId: accountId, type: "BLACKLIST") }
                            else { relationSheetType = "BLACKLIST" }
                        }
                        .frame(maxWidth: .infinity).frame(minHeight: 40)
                        .font(.system(size: 13, weight: .medium))
                        .foregroundColor(isBlocked ? theme.textRed : theme.text1)
                        .background(isBlocked ? theme.redBg : Color.clear)
                        .clipShape(RoundedRectangle(cornerRadius: 10))
                        .overlay(RoundedRectangle(cornerRadius: 10).stroke(isBlocked ? theme.red.opacity(0.3) : theme.border, lineWidth: 1))

                        Button("绑定为我的号") {
                            store.bindAccount(accountId: accountId, alias: "我的账号")
                            Task { await loadOverview() }
                        }
                        .frame(maxWidth: .infinity).frame(minHeight: 40)
                        .font(.system(size: 13, weight: .medium)).foregroundColor(theme.text1)
                        .overlay(RoundedRectangle(cornerRadius: 10).stroke(theme.border, lineWidth: 1))
                    }
                    .buttonStyle(.plain)
                }
                Spacer().frame(height: 10)
            }
            .padding(.horizontal, 12)
            .offset(y: -18)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(theme.card)
        .clipShape(RoundedRectangle(cornerRadius: 18))
        .overlay(
            RoundedRectangle(cornerRadius: 18)
                .stroke(theme.dark ? Color(hex: 0xFFE1AA, opacity: 0.09) : theme.border.opacity(0.85), lineWidth: 0.75)
        )
        .shadow(color: theme.dark ? .clear : Color(hex: 0x1A1715, opacity: 0.045), radius: 10, x: 0, y: 3)
    }

    // MARK: - 近 20 场

    private func recent20Card(_ ov: PlayerOverview) -> some View {
        let streak = currentStreak(ov.matches)
        return ArcoCard(theme: theme, spacing: 0) {
            HStack(alignment: .firstTextBaseline, spacing: 4) {
                Text("近 20 场").font(.system(size: 16, weight: .bold)).foregroundColor(theme.text1)
                if let s = streak {
                    ArcoTagView(text: "\(s.count) \(s.win ? "连胜" : "连败")", tone: s.win ? "green" : "red", theme: theme)
                }
                Spacer(minLength: 8)
                // 胜 / 负一律写成"x 胜 / y 负"（和首页的本周战绩卡一致）
                Text("\(ov.evaluation.wins) 胜").font(.system(size: 13, weight: .bold)).foregroundColor(theme.textGreen)
                Text(" / ").font(.system(size: 13)).foregroundColor(theme.text4)
                Text("\(ov.evaluation.losses) 负").font(.system(size: 13, weight: .bold)).foregroundColor(theme.textRed)
                Text(" · ").font(.system(size: 13)).foregroundColor(theme.text4)
                Text("KDA \(ov.evaluation.kdaText)").font(.system(size: 13)).foregroundColor(theme.text2).lineLimit(1)
            }
            if !ov.matches.isEmpty {
                Spacer().frame(height: 8)
                LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 4), count: 10), spacing: 4) {
                    ForEach(ov.matches) { m in
                        NavigationLink(value: AppNavDest.match(m.matchId)) {
                            HeroFormTile(m: m, theme: theme)
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            Spacer().frame(height: 8)
            Text("评分 \(DotaMeta.fmt1(ov.evaluation.rating)) / 5 · \(ov.evaluation.comment)")
                .font(.system(size: 12)).foregroundColor(theme.text3)
        }
    }

    // MARK: - 子页签

    private func subTabCard(_ ov: PlayerOverview) -> some View {
        ArcoCard(theme: theme, spacing: 8) {
            // 5 个子页签平分一行、不横向滚动：和网页 / 小程序 / Android 用同一组页签名，窄屏上也全部露出来
            UnderlineTabBar(
                tabs: [("matches", "最近对局"), ("radar", "能力模型"), ("heroes", "擅长英雄"), ("trend", "段位走势"), ("peers", "开黑战友")],
                selected: subTab,
                theme: theme
            ) { next in
                guard next != subTab else { return }
                subTab = next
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
        .id("playerTabs")
    }

    private var baseMatches: [MatchSummary] { filters.active ? [] : (overview?.matches ?? []) }

    private var visibleMatches: [MatchSummary] {
        (baseMatches + extraMatches)
            .filter { filters.party == 0 || $0.partySize == filters.party }
            .filter { resultFilter == "all" || (resultFilter == "win" && $0.win) || (resultFilter == "loss" && !$0.win) }
    }

    private var canLoadMore: Bool { hasMore && (filters.active || baseMatches.count >= 20) }

    private func matchMetaText(_ m: MatchSummary) -> String {
        // "xx前"按当前时间现算，数据来自缓存时也不会显示过期的文字
        let rankPart = (m.avgRankShort.isEmpty || m.avgRankShort == "-") ? "" : " · \(m.avgRankShort)"
        return "\(DotaMeta.whenText(m.startTime, fallback: m.ago)) · \(m.party)\(rankPart)"
    }

    private func matchesSection(_ ov: PlayerOverview) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            // 筛选：英雄 / 时间 / 开黑人数；右边是 全部 / 胜 / 负
            HStack(spacing: 6) {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 6) {
                        FilterChipButton(
                            label: filters.hero.map { "英雄：\(DotaMeta.getHero($0).name)" } ?? "英雄",
                            active: filters.hero != nil,
                            theme: theme
                        ) { showHeroPicker = true }
                        FilterChipButton(label: filters.days.map { "近 \($0) 天" } ?? "时间", active: filters.days != nil, theme: theme) {
                            showDaysDialog = true
                        }
                        FilterChipButton(label: filters.party > 0 ? "\(filters.party) 人开黑" : "开黑", active: filters.party > 0, theme: theme) {
                            showPartyDialog = true
                        }
                    }
                }
                ResultSwitch(selected: resultFilter, theme: theme) { resultFilter = $0 }
            }
            if filters.active {
                Button("清除筛选") {
                    applyFilters(MatchFilters())
                }
                .font(.system(size: 13, weight: .semibold))
                .foregroundColor(theme.blue)
                .buttonStyle(.plain)
            }

            // 连胜 / 连败标记按完整来源序列算（筛选前的顺序），再按对局编号取，免得筛掉几场后把两段拼在一起
            let streaks = matchStreaks(baseMatches + extraMatches)
            let list = visibleMatches
            if let err = listError {
                Text(err).font(.system(size: 12)).foregroundColor(theme.textRed)
            }
            if list.isEmpty && !listLoading {
                EmptyStateView(
                    title: filters.active ? "该筛选条件下没有对局" : "该模式下暂无公开对局",
                    text: filters.active ? "换一个筛选条件，或者清除筛选" : "这个模式下最近没有公开的对局",
                    theme: theme
                )
            } else {
                VStack(spacing: 4) {
                    ForEach(list) { m in
                        NavigationLink(value: AppNavDest.match(m.matchId)) {
                            MatchRow(m: m, meta: matchMetaText(m), theme: theme, streak: streaks[m.matchId])
                        }
                        .buttonStyle(.plain)
                    }
                }
            }

            if listLoading {
                ProgressView().frame(maxWidth: .infinity).padding(.vertical, 12)
            } else if canLoadMore && !list.isEmpty {
                Button {
                    Task { await loadMatchList(reset: false) }
                } label: {
                    Text("加载更多对局")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundColor(theme.blue)
                        .frame(maxWidth: .infinity)
                        .frame(minHeight: 40)
                        .overlay(RoundedRectangle(cornerRadius: 12).stroke(theme.border, lineWidth: 1))
                }
                .buttonStyle(.plain)
            } else if !hasMore && baseMatches.count + extraMatches.count > 20 {
                Text("已经到底了").font(.system(size: 12)).foregroundColor(theme.text3)
                    .frame(maxWidth: .infinity).padding(.vertical, 10)
            }
        }
    }

    private var trendSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            if let t = trend, t.hasData {
                let pts = t.points
                let last = pts[pts.count - 1]
                let best = pts.max { ($0.mmr ?? $0.estimatedMmr) < ($1.mmr ?? $1.estimatedMmr) } ?? last
                // 当前段位和天梯分以资料为准（和页面顶部一致），走势的最后一个点只是当天的估算
                let currentRank: String = {
                    if let r = overview?.rankShort, !r.isEmpty { return r }
                    return last.rankShort
                }()
                let currentMmr = overview?.displayMmr.map { "≈\($0)" } ?? "--"
                HStack {
                    Text(t.source == RankTrend.sourceHistory ? "段位升降记录" : "按对局平均段位估算")
                        .font(.system(size: 12)).foregroundColor(theme.text2)
                    Spacer()
                    ArcoTagView(text: t.source == RankTrend.sourceHistory ? "\(t.changes) 次变化" : "\(pts.count) 个记录点", tone: "gray", theme: theme)
                }
                RankTrendChartView(points: pts, theme: theme)
                HStack(spacing: 0) {
                    kpiCell(title: "当前段位", value: currentRank, color: theme.blue)
                    kpiCell(title: "天梯分", value: currentMmr, color: theme.text1)
                    kpiCell(title: "期间最高", value: best.rankShort, color: theme.green)
                }
                .padding(.vertical, 10)
                .background(theme.fill1)
                .clipShape(RoundedRectangle(cornerRadius: 8))
                Text("走势按段位估算，不是天梯分数。" + (t.source == RankTrend.sourceMatches
                    ? "每个点是当天天梯对局的平均段位（匹配按分数排队，平均段位接近当时的段位）。"
                    : (pts.count > t.changes ? "每次升星 / 掉星记一个点；之后段位没变，所以是平线。" : "每次升星 / 掉星记一个点。")))
                    .font(.system(size: 12)).foregroundColor(theme.text3).lineSpacing(2)
            } else if trendLoading {
                ProgressView().frame(maxWidth: .infinity).padding(.vertical, 28)
            } else {
                Text("暂无可用的段位走势数据。OpenDota 只为部分玩家保留段位历史，近期也没有足够的天梯对局用来估算。")
                    .font(.system(size: 12)).foregroundColor(theme.text3).padding(.vertical, 14).lineSpacing(3)
            }
        }
    }

    private var radarSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            ArcoSegmented(
                options: [("20", "近20场"), ("100", "近100场"), ("all", "生涯")],
                selected: radarRange,
                theme: theme
            ) { next in
                guard next != radarRange else { return }
                radarRange = next
                radar = nil
                Task { await loadRadar() }
            }
            if let rd = radar {
                RadarChartView(radar: rd, theme: theme)
                VStack(spacing: 6) {
                    HStack(spacing: 0) {
                        kpiCell(title: "场均GPM", value: "\(rd.metrics.avgGpm)", color: theme.orange)
                        kpiCell(title: "场均XPM", value: "\(rd.metrics.avgXpm)", color: theme.blue)
                        kpiCell(title: "场均KDA", value: DotaMeta.fmt1(rd.metrics.avgKda), color: theme.text1)
                    }
                    .padding(.vertical, 8).background(theme.fill1).clipShape(RoundedRectangle(cornerRadius: 8))
                    HStack(spacing: 0) {
                        kpiCell(title: "场均输出", value: "\(DotaMeta.fmt1(Double(rd.metrics.avgHeroDmg) / 1000.0))k", color: theme.red)
                        kpiCell(title: "场均推塔", value: "\(DotaMeta.fmt1(Double(rd.metrics.avgTowerDmg) / 1000.0))k", color: theme.green)
                        kpiCell(title: "场均阵亡", value: DotaMeta.fmt1(rd.metrics.avgDeaths), color: theme.text2)
                    }
                    .padding(.vertical, 8).background(theme.fill1).clipShape(RoundedRectangle(cornerRadius: 8))
                }
            } else {
                ProgressView().frame(maxWidth: .infinity).padding(.vertical, 28)
            }
        }
    }

    private var heroesSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            if subLoading {
                ProgressView().frame(maxWidth: .infinity).padding(.vertical, 24)
            } else if heroes.isEmpty {
                Text("暂无英雄统计").font(.system(size: 12)).foregroundColor(theme.text3)
            } else {
                let maxG = max(1, heroes.map(\.games).max() ?? 1)
                ForEach(heroes) { h in
                    // 英雄图 48×28、间距 8、胜率一栏 46：四个字的英雄名配三位数的场次，360pt 宽也放得下
                    HStack(spacing: 8) {
                        // 点英雄图 / 名字进英雄资料（技能 / 天赋 / 出装）
                        NavigationLink(value: AppNavDest.hero(h.heroId)) {
                            HStack(spacing: 8) {
                                HeroTileView(short: h.short, colorHex: h.colorHex, iconUrl: h.heroIconUrl, width: 48, height: 28, cornerRadius: 8)
                                VStack(alignment: .leading, spacing: 4) {
                                    HStack {
                                        Text(h.name).font(.system(size: 13, weight: .semibold)).foregroundColor(theme.text1).lineLimit(1)
                                        Spacer(minLength: 4)
                                        // 场次靠中间一栏的右边对齐，数字等宽；真放不下时先省略英雄名，数字不动
                                        Text("\(h.wins) 胜 / \(h.games) 场")
                                            .font(.system(size: 12).monospacedDigit())
                                            .foregroundColor(theme.text3)
                                            .lineLimit(1)
                                            .layoutPriority(1)
                                    }
                                    GeometryReader { geo in
                                        ZStack(alignment: .leading) {
                                            Capsule().fill(theme.fill2)
                                            Capsule()
                                                .fill(h.winRate >= 52 ? theme.green : theme.blue)
                                                .frame(width: max(4, geo.size.width * CGFloat(h.games) / CGFloat(maxG)))
                                        }
                                    }
                                    .frame(height: 5)
                                }
                                Text(DotaMeta.fmtPct(h.winRate))
                                    .font(.system(size: 13, weight: .bold))
                                    .foregroundColor(h.winRate >= 50 ? theme.textGreen : theme.textRed)
                                    .frame(width: 46, alignment: .trailing)
                            }
                            .padding(.vertical, 6)
                            // 英雄图缩小后行高仍是 44，点按区域不跟着缩水
                            .frame(minHeight: 44)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        // 想看用这个英雄打的对局：切到"最近对局"并按该英雄筛选，滚到页签位置
                        Button {
                            resultFilter = "all"
                            subTab = "matches"
                            applyFilters(MatchFilters(hero: h.heroId))
                            tabsScrollToken += 1
                        } label: {
                            Text("看对局")
                                .font(.system(size: 12, weight: .semibold))
                                .foregroundColor(theme.blue)
                                .padding(.horizontal, 8)
                                .frame(minHeight: 28)
                                .background(theme.blueBg)
                                .clipShape(Capsule())
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        }
    }

    private var peersSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            if subLoading {
                ProgressView().frame(maxWidth: .infinity).padding(.vertical, 24)
            } else if peers.isEmpty {
                Text("暂无公开开黑战友记录").font(.system(size: 12)).foregroundColor(theme.text3)
            } else {
                ForEach(peers) { pr in
                    NavigationLink(value: AppNavDest.player(pr.accountId)) {
                        HStack(spacing: 10) {
                            AvatarBadgeView(text: pr.personaName, size: 34, circle: true, theme: theme)
                            VStack(alignment: .leading, spacing: 2) {
                                HStack(spacing: 6) {
                                    Text(pr.personaName).font(.system(size: 13, weight: .semibold)).foregroundColor(theme.text1).lineLimit(1)
                                    // 段位徽章（OpenDota peers 自带段位；未定级不显示）
                                    if (pr.rankTier ?? 0) >= 10 {
                                        RankMedalRow(rankTier: pr.rankTier, leaderboardRank: pr.leaderboardRank, text: DotaMeta.decodeRankTier(pr.rankTier, leaderboardRank: pr.leaderboardRank).rankShort, size: 14, theme: theme)
                                    }
                                }
                                let ag = pr.againstGames > 0 ? " · 对手 \(pr.againstGames)局(\(DotaMeta.fmtPct(pr.againstWinRate)))" : ""
                                Text("同队 \(pr.withGames)局 (\(DotaMeta.fmtPct(pr.winRate)))\(ag)").font(.system(size: 12)).foregroundColor(theme.text3).lineLimit(1)
                            }
                            Spacer(minLength: 4)
                            ArcoTagView(text: DotaMeta.fmtPct(pr.winRate), tone: pr.winRate >= 50 ? "green" : "red", theme: theme)
                        }
                        .padding(.vertical, 4)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }
            }
        }
    }

    private func kpiCell(title: String, value: String, color: Color) -> some View {
        VStack(spacing: 2) {
            Text(title).font(.system(size: 12)).foregroundColor(theme.text3).lineLimit(1)
            Text(value).font(.system(size: 15, weight: .bold)).foregroundColor(color).lineLimit(1)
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
                primaryId: primaryId,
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

    /// 每周战报 + 迷乱奇境两份数据一起取（各自独立，一份拿不到不影响另一份；拿不到的那张卡不显示）。
    /// 两个接口都有磁盘缓存，重复调用不重复请求
    private func loadReports(force: Bool = false) async {
        let s = store.data.settings
        async let weeklyTask = client.loadWeeklyReport(accountId: accountId, base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey, force: force)
        async let eventTask = client.loadEventReport(accountId: accountId, base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey, force: force)
        let w = await weeklyTask
        let e = await eventTask
        // 只覆盖拿到了的那份：另一份失败时保留上次的结果（卡片不闪没）
        if let report = w { weekly = report }
        if let report = e { eventReport = report }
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
        if overview?.isPublic == true { await loadReports(force: true) }
        // 转圈至少停留 800ms，避免一闪而过
        let elapsed = Date().timeIntervalSince(started)
        if elapsed < 0.8 {
            try? await Task.sleep(nanoseconds: UInt64((0.8 - elapsed) * 1_000_000_000))
        }
        refreshing = false
    }
}
