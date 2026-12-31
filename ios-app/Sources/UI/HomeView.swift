import SwiftUI

struct HomeView: View {
    @EnvironmentObject var store: LocalStore
    @Environment(\.scenePhase) private var scenePhase
    let client: OpenDotaClient
    let aiClient: AiClient
    let onSwitchToExplore: () -> Void

    @State private var query = ""
    @State private var searchResults: [SearchCandidate] = []
    @State private var searching = false
    @State private var activeFilter = "all"
    @State private var socialTab = "FRIEND"
    @State private var accountCards: [BoundAccountCard] = []
    @State private var friends: [EnrichedRelation] = []
    @State private var follows: [EnrichedRelation] = []
    @State private var peers: [PeerStatItem] = []
    @State private var loading = false
    // 首页加载的批次号：只让最新一次 reload 的结果（含后台刷新）写回，避免旧的刷新结果覆盖新数据
    @State private var reloadToken = 0
    // 首页各加载器的数据新鲜程度（是否正在显示缓存、刷新是否失败）
    @StateObject private var notices = NoticeBoard()
    // 上次重新加载的时间：回到前台时离开超过一分钟才重新校验
    @State private var lastReloadAt = Date.distantPast
    // 职业选手榜：先用内置快照 / 本地缓存画出来，向 OpenDota 同步完成后再更新一次
    @State private var proScene: ProScene? = nil

    @State private var aiResult: String? = nil
    @State private var aiLoading = false
    @State private var aiError: String? = nil
    @State private var showAiSettings = false

    @State private var showBindSheet = false
    @State private var addRelationType: String? = nil
    @State private var showRankSheet = false
    @State private var directPlayerId: String? = nil

    private var theme: ArcoTheme { ArcoTheme(dark: store.data.settings.darkMode) }
    private var aiProfile: LlmProfile { store.data.settings.currentAiProfile }
    // AI 周报按"账号筛选"保存：切换筛选后各自显示上次的结果
    private var aiKey: String { "weekly:\(activeFilter)" }
    private var savedWeekly: AiResultEntry? { store.data.aiResults[aiKey] }
    private var hasAiKey: Bool { !aiProfile.apiKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }

    /// 回到前台后，离开不足这么久不重新校验数据
    private static let foregroundReloadGap: TimeInterval = 60
    /// 已绑定账号的自动刷新间隔：打完对局后 OpenDota 通常要收到一次刷新请求才会尽快解析
    private static let autoRefreshInterval: TimeInterval = 10 * 60

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 12) {
                    // 页面正在显示本地缓存（刷新中 / 刷新失败）时的提示
                    if let n = notices.overall {
                        StaleBannerView(notice: n, theme: theme, onRetry: { Task { await pullToRefresh() } })
                    }

                    // 搜索框
                    ArcoCard(theme: theme, padding: 7, spacing: 0) {
                        HStack(spacing: 8) {
                            Image(systemName: "magnifyingglass").foregroundColor(theme.text3)
                                .padding(.leading, 5)
                            TextField("输入 32位ID / Steam64 / 昵称", text: $query)
                                .font(.system(size: 14))
                                .submitLabel(.search)
                                .onSubmit { runSearch() }
                            Button(searching ? "..." : "查询") { runSearch() }
                                .font(.system(size: 14, weight: .semibold))
                                .foregroundColor(theme.onAccent)
                                .padding(.horizontal, 14)
                                .padding(.vertical, 7)
                                .background(theme.accentFill)
                                .clipShape(RoundedRectangle(cornerRadius: 10))
                                .buttonStyle(.plain)
                        }
                    }

                    // 搜索结果
                    if !searchResults.isEmpty {
                        ArcoCard(theme: theme, spacing: 8) {
                            HStack {
                                Text("搜索结果").font(.system(size: 14, weight: .semibold)).foregroundColor(theme.text1)
                                Spacer()
                                Button("收起") { searchResults = [] }
                                    .font(.system(size: 12))
                                    .foregroundColor(theme.blue)
                                    .buttonStyle(.plain)
                            }
                            ForEach(searchResults) { c in
                                NavigationLink(value: AppNavDest.player(c.accountId)) {
                                    HStack(spacing: 10) {
                                        AvatarBadgeView(text: c.personaName, size: 32, circle: true, theme: theme)
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(c.personaName).font(.system(size: 13, weight: .semibold)).foregroundColor(theme.text1)
                                            Text("ID \(c.accountId)").font(.system(size: 12)).foregroundColor(theme.text3)
                                        }
                                        Spacer()
                                        ArcoTagView(text: "查看 ›", tone: "blue", theme: theme)
                                    }
                                    .frame(minHeight: 36)
                                    .contentShape(Rectangle())
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }

                    // 只有两个以上账号才需要切换；绑定更多账号的入口在"我的"里
                    if accountCards.count > 1 {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 6) {
                                FilterChipButton(label: "全部账号 (\(accountCards.count))", active: activeFilter == "all", theme: theme) {
                                    activeFilter = "all"
                                }
                                ForEach(accountCards) { card in
                                    FilterChipButton(label: card.personaName, active: activeFilter == card.account.accountId, theme: theme) {
                                        activeFilter = card.account.accountId
                                    }
                                }
                            }
                        }
                    }

                    // 本周战绩：胜率大字 + 最近 10 场的英雄格子；新用户只给一张引导卡
                    let filtered = activeFilter == "all" ? accountCards : accountCards.filter { $0.account.accountId == activeFilter }
                    if loading && accountCards.isEmpty {
                        WeekCardSkeleton(theme: theme)
                    } else if accountCards.isEmpty {
                        ArcoCard(theme: theme, spacing: 0) {
                            Text("绑定你的 Dota 2 ID").font(.system(size: 20, weight: .heavy)).foregroundColor(theme.text1)
                            Spacer().frame(height: 6)
                            Text("本周战绩、每一局的战报、AI 复盘，打开就能看。没有广告，数据只存在你自己的设备上。")
                                .font(.system(size: 14))
                                .foregroundColor(theme.text2)
                                .lineSpacing(4)
                                .fixedSize(horizontal: false, vertical: true)
                            Spacer().frame(height: 16)
                            Button {
                                showBindSheet = true
                            } label: {
                                Text("绑定并查看")
                                    .font(.system(size: 15, weight: .semibold))
                                    .foregroundColor(theme.onAccent)
                                    .frame(maxWidth: .infinity)
                                    .frame(minHeight: 48)
                                    .background(theme.accentFill)
                                    .clipShape(RoundedRectangle(cornerRadius: 12))
                            }
                            .buttonStyle(.plain)
                        }
                    } else {
                        // 主号是完整的本周战绩卡；小号只留一行摘要，突出主号
                        let primary = filtered.first(where: { $0.account.isPrimary }) ?? (activeFilter == "all" ? filtered.first : nil)
                        if let primary = primary {
                            WeekCard(card: primary, theme: theme)
                        }
                        ForEach(filtered.filter { $0.id != primary?.id }) { card in
                            MiniAccountCard(card: card, theme: theme)
                        }
                    }

                    // AI 周报：没配置密钥时不显示空卡（入口在"我的"里）
                    if !filtered.isEmpty && hasAiKey {
                        AiAnalysisCardView(
                            title: "AI 本周战绩诊断",
                            buttonText: "生成周报",
                            modelBadge: aiProfile.model,
                            result: aiResult,
                            loading: aiLoading,
                            error: aiError,
                            hasApiKey: hasAiKey,
                            theme: theme,
                            onAnalyze: {
                                aiLoading = true; aiError = nil
                                Task {
                                    do {
                                        let text = try await aiClient.analyzeWeekly(profile: aiProfile, cards: filtered)
                                        aiResult = text
                                        store.saveAiResult(key: aiKey, text: text, model: aiProfile.model)
                                    } catch { aiError = error.localizedDescription }
                                    aiLoading = false
                                }
                            },
                            onOpenSettings: { showAiSettings = true }
                        )
                    }

                    // 快捷入口：收在一张统一卡片里，视觉更紧凑
                    ArcoCard(theme: theme, padding: 10, spacing: 0) {
                        HStack(spacing: 0) {
                            Button(action: onSwitchToExplore) {
                                QuickActionLabel(label: "版本答案", icon: "chart.line.uptrend.xyaxis", tone: "blue", theme: theme)
                            }
                            .buttonStyle(.plain)
                            .frame(maxWidth: .infinity)
                            NavigationLink(value: AppNavDest.social("FRIEND")) {
                                QuickActionLabel(label: "开黑好友", icon: "person.2.fill", tone: "green", theme: theme)
                            }
                            .buttonStyle(.plain)
                            .frame(maxWidth: .infinity)
                            NavigationLink(value: AppNavDest.blacklist) {
                                QuickActionLabel(label: "避坑名单", icon: "shield.slash.fill", tone: "red", theme: theme)
                            }
                            .buttonStyle(.plain)
                            .frame(maxWidth: .infinity)
                            Button {
                                showRankSheet = true
                            } label: {
                                QuickActionLabel(label: "段位分数", icon: "chart.bar.fill", tone: "orange", theme: theme)
                            }
                            .buttonStyle(.plain)
                            .frame(maxWidth: .infinity)
                            NavigationLink(value: AppNavDest.esports) {
                                QuickActionLabel(label: "赛事直播", icon: "dot.radiowaves.left.and.right", tone: "red", theme: theme)
                            }
                            .buttonStyle(.plain)
                            .frame(maxWidth: .infinity)
                        }
                    }

                    // 好友 / 关注 / 队友
                    ArcoCard(theme: theme, spacing: 10) {
                        HStack {
                            Text("好友 / 关注 / 队友").font(.system(size: 16, weight: .bold)).foregroundColor(theme.text1)
                            Spacer()
                            if socialTab == "PEERS" {
                                NavigationLink(value: AppNavDest.social("PEERS")) {
                                    Text("全部队友 ›").font(.system(size: 12)).foregroundColor(theme.blue)
                                }
                                .buttonStyle(.plain)
                            } else {
                                Button("添加") { addRelationType = socialTab }
                                    .font(.system(size: 12))
                                    .foregroundColor(theme.blue)
                                    .buttonStyle(.plain)
                            }
                        }
                        ArcoSegmented(
                            options: [("FRIEND", "好友 (\(friends.count))"), ("FOLLOW", "关注 (\(follows.count))"), ("PEERS", "队友 (\(peers.count))")],
                            selected: socialTab,
                            theme: theme
                        ) { socialTab = $0 }

                        if socialTab == "FRIEND" {
                            if friends.isEmpty {
                                Text("暂未添加开黑好友，可点右上角输入 ID 或去「队友」一键添加")
                                    .font(.system(size: 12)).foregroundColor(theme.text3).padding(.vertical, 8)
                            } else {
                                ForEach(friends.prefix(5)) { fr in
                                    socialQuickRow(id: fr.item.accountId, name: fr.personaName, rankTier: fr.rankTier, leaderboardRank: fr.leaderboardRank, rankText: fr.rankShort, sub: fr.item.remark.isEmpty ? "ID \(fr.item.accountId)" : fr.item.remark)
                                }
                            }
                        } else if socialTab == "FOLLOW" {
                            if follows.isEmpty {
                                Text("暂未关注大神或选手，进入任意玩家档案可一键关注")
                                    .font(.system(size: 12)).foregroundColor(theme.text3).padding(.vertical, 8)
                            } else {
                                ForEach(follows.prefix(5)) { fl in
                                    socialQuickRow(id: fl.item.accountId, name: fl.personaName, rankTier: fl.rankTier, leaderboardRank: fl.leaderboardRank, rankText: fl.rankShort, sub: fl.item.remark.isEmpty ? "ID \(fl.item.accountId)" : fl.item.remark)
                                }
                            }
                        } else {
                            if peers.isEmpty {
                                Text("绑定主号后自动同步最近一起玩过的历史队友")
                                    .font(.system(size: 12)).foregroundColor(theme.text3).padding(.vertical, 8)
                            } else {
                                ForEach(peers.prefix(5)) { pr in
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
                                                Text("同队 \(pr.withGames)局 (\(DotaMeta.fmtPct(pr.winRate)))").font(.system(size: 12)).foregroundColor(theme.text3)
                                            }
                                            Spacer()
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

                    // 职业选手：名单每天从 OpenDota 同步，首页只摆前一排
                    SectionHeader(
                        title: accountCards.isEmpty ? "先看看职业选手" : "职业选手",
                        actionLabel: (proScene?.total ?? 0) > 0 ? "全部 \(proScene?.total ?? 0) 人 ›" : "全部 ›",
                        destination: .pros,
                        theme: theme
                    )
                    ProStripCard(scene: proScene, theme: theme)

                    // 最近查看（看过别人之后再出现）
                    if !store.data.viewHistory.isEmpty {
                        SectionHeader(title: "最近查看", theme: theme)
                        ArcoCard(theme: theme, spacing: 0) {
                            ScrollView(.horizontal, showsIndicators: false) {
                                HStack(spacing: 10) {
                                    ForEach(store.data.viewHistory.prefix(10)) { h in
                                        NavigationLink(value: AppNavDest.player(h.accountId)) {
                                            // 宽度跟着内容走（56~96）：短名字不再被截断，长名字到 96 封顶省略
                                            AvatarStripChip(
                                                avatarUrl: "",
                                                name: h.personaName,
                                                sub: h.rankShort.isEmpty ? h.accountId : h.rankShort,
                                                theme: theme
                                            )
                                        }
                                        .buttonStyle(.plain)
                                    }
                                }
                            }
                        }
                    }
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 12)
            }
            .background(theme.canvas)
            .navigationTitle("D2Pulse · 战绩")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button(action: { store.toggleDarkMode() }) {
                        Image(systemName: store.data.settings.darkMode ? "sun.max.fill" : "moon.fill")
                            .foregroundColor(theme.text1)
                    }
                }
            }
            .navigationDestination(for: AppNavDest.self) { dest in
                switch dest {
                case .player(let id): PlayerView(accountId: id, client: client, aiClient: aiClient)
                case .match(let mid): MatchDetailView(matchId: mid, client: client, aiClient: aiClient)
                case .social(let tab): SocialCenterView(initialTab: tab, client: client)
                case .blacklist: RelationListView(type: "BLACKLIST", client: client)
                case .aiSettings: AiSettingsView(aiClient: aiClient)
                case .pros: ProsView(client: client)
                case .esports: EsportsView(client: client)
                case .league(let id): LeagueView(client: client, leagueId: id)
                case .heroBoard: HeroBoardView(client: client)
                case .hero(let id): HeroDetailView(heroId: id, client: client)
                case .items: ItemsView(client: client)
                case .item(let id): ItemDetailView(itemId: id, client: client)
                case .weekly(let id): WeeklyReportView(accountId: id, client: client)
                case .event(let id): EventReportView(accountId: id, client: client)
                case .steam: SteamInventoryView(client: client)
                }
            }
            .navigationDestination(isPresented: $showAiSettings) {
                AiSettingsView(aiClient: aiClient)
            }
            .navigationDestination(isPresented: Binding(
                get: { directPlayerId != nil },
                set: { if !$0 { directPlayerId = nil } }
            )) {
                if let pid = directPlayerId {
                    PlayerView(accountId: pid, client: client, aiClient: aiClient)
                }
            }
            .refreshable { await pullToRefresh() }
            .task(id: store.data.boundAccounts.count + store.data.relations.count) {
                aiResult = savedWeekly?.text
                await reloadDashboard()
            }
            .onChange(of: activeFilter) { _ in
                // 切换账号筛选后显示对应的那份保存结果
                aiResult = savedWeekly?.text
            }
            // 回到前台：离开超过一分钟就重新校验数据，并顺带触发绑定账号的自动刷新（10 分钟节流）
            .onChange(of: scenePhase) { phase in
                guard phase == .active else { return }
                let gap = Date().timeIntervalSince(lastReloadAt)
                guard gap >= HomeView.foregroundReloadGap else { return }
                Task {
                    let refreshed = await autoRefreshBoundAccounts()
                    await reloadDashboard()
                    if refreshed {
                        try? await Task.sleep(nanoseconds: 4_000_000_000)
                        await reloadDashboard()
                    }
                }
            }
            .sheet(isPresented: $showBindSheet) {
                BindAccountSheet(defaultAlias: store.data.boundAccounts.isEmpty ? "主号" : "小号") { id, alias in
                    store.bindAccount(accountId: id, alias: alias)
                    Task { await reloadDashboard() }
                }
            }
            .sheet(isPresented: Binding(get: { addRelationType != nil }, set: { if !$0 { addRelationType = nil } })) {
                if let t = addRelationType {
                    AddRelationSheet(type: t, initialId: "", initialRemark: "") { id, rem in
                        store.upsertRelation(accountId: id, type: t, remark: rem, tag: t == "FOLLOW" ? "关注" : "好友")
                        Task { await reloadDashboard() }
                    }
                }
            }
            .sheet(isPresented: $showRankSheet) { RankTableSheet(theme: theme) }
        }
    }

    /// 好友 / 关注的一行：名字后面是段位徽章 + 段位名（未定级只有文字），再下面是备注或 ID
    private func socialQuickRow(id: String, name: String, rankTier: Int?, leaderboardRank: Int?, rankText: String, sub: String) -> some View {
        NavigationLink(value: AppNavDest.player(id)) {
            HStack(spacing: 10) {
                AvatarBadgeView(text: name, size: 34, circle: true, theme: theme)
                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 6) {
                        Text(name).font(.system(size: 13, weight: .semibold)).foregroundColor(theme.text1)
                        RankMedalRow(rankTier: rankTier, leaderboardRank: leaderboardRank, text: rankText, size: 16, theme: theme)
                    }
                    Text(sub).font(.system(size: 12)).foregroundColor(theme.text3)
                }
                Spacer()
                Text("查看 ›").font(.system(size: 12)).foregroundColor(theme.blue)
            }
            .padding(.vertical, 4)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private func runSearch() {
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty else { return }
        if let direct = DotaMeta.normalizeAccountId(q) {
            query = ""
            searchResults = []
            directPlayerId = direct
            return
        }
        searching = true
        Task {
            let s = store.data.settings
            if let list = try? await client.searchPlayers(base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey, query: q) {
                searchResults = list
            }
            searching = false
        }
    }

    /// 为已绑定的账号向 OpenDota 提交刷新（标记本地缓存过期，页面先显示旧数据再后台更新）。
    /// 每 10 分钟最多一次；返回这次是否真的提交了。
    private func autoRefreshBoundAccounts() async -> Bool {
        let accounts = store.data.boundAccounts
        let now = Date().timeIntervalSince1970
        if accounts.isEmpty || now - store.data.lastAutoRefreshAt < HomeView.autoRefreshInterval { return false }
        store.markAutoRefreshed()
        let s = store.data.settings
        for acc in accounts {
            await client.refreshPlayer(base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey, accountId: acc.accountId)
        }
        return true
    }

    /// 下拉刷新 / 提示条上的重试：向 OpenDota 提交刷新 → 重新加载；稍后再拉一次让刚打完的对局显示出来
    private func pullToRefresh() async {
        let started = Date()
        let s = store.data.settings
        for acc in store.data.boundAccounts {
            await client.refreshPlayer(base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey, accountId: acc.accountId)
        }
        store.markAutoRefreshed()
        await reloadDashboard()
        // 转圈至少停留 800ms，避免一闪而过
        let elapsed = Date().timeIntervalSince(started)
        if elapsed < 0.8 {
            try? await Task.sleep(nanoseconds: UInt64((0.8 - elapsed) * 1_000_000_000))
        }
        Task {
            try? await Task.sleep(nanoseconds: 3_200_000_000)
            await reloadDashboard()
        }
    }

    private func reloadDashboard() async {
        // 请求令牌：多次触发时只让最新一次的结果（含后台刷新）写回，避免旧数据覆盖新数据
        reloadToken += 1
        let token = reloadToken
        lastReloadAt = Date()
        loading = true
        let s = store.data.settings
        let friendItems = store.data.relations.filter { $0.type == "FRIEND" }
        let followItems = store.data.relations.filter { $0.type == "FOLLOW" }
        let primaryId = store.data.boundAccounts.first(where: { $0.isPrimary })?.accountId ?? store.data.boundAccounts.first?.accountId
        func status(_ key: String) -> ((LoadStatus) -> Void) {
            return { st in
                Task { @MainActor in
                    if self.reloadToken == token { self.notices.set(key, st.notice) }
                }
            }
        }

        // 职业选手榜：先用快照 / 本地缓存摆出来，后台同步完成后由 onSynced 更新
        proScene = await client.loadProScene(
            base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey,
            onSynced: { fresh in
                self.proScene = fresh
            }
        )

        // 本地有缓存时各部分会先秒开，后台刷新的结果通过 onRefreshed 回调写回
        accountCards = await client.loadBoundCards(
            base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey, accounts: store.data.boundAccounts,
            onRefreshed: { fresh in
                Task { @MainActor in if self.reloadToken == token { self.accountCards = fresh } }
            },
            onStatus: status("accounts")
        )
        friends = await client.loadRelationsEnriched(
            base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey, items: friendItems,
            onRefreshed: { fresh in
                Task { @MainActor in if self.reloadToken == token { self.friends = fresh } }
            },
            onStatus: status("friends")
        )
        follows = await client.loadRelationsEnriched(
            base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey, items: followItems,
            onRefreshed: { fresh in
                Task { @MainActor in if self.reloadToken == token { self.follows = fresh } }
            },
            onStatus: status("follows")
        )
        if let pid = primaryId {
            peers = (try? await client.loadPeers(
                base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey, accountId: pid,
                onRefreshed: { fresh in
                    Task { @MainActor in if self.reloadToken == token { self.peers = fresh } }
                },
                onStatus: status("peers")
            )) ?? []
        } else {
            peers = []
        }
        loading = false
    }
}
