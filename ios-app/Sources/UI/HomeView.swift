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

    @State private var aiResult: String? = nil
    // 当前显示的周报是不是之前保存的结果（是的话卡片上说明，并提示可以重新分析）
    @State private var aiIsSaved = false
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

    /// 回到前台后，离开不足这么久不重新校验数据
    private static let foregroundReloadGap: TimeInterval = 60
    /// 已绑定账号的自动刷新间隔：打完对局后 OpenDota 通常要收到一次刷新请求才会尽快解析
    private static let autoRefreshInterval: TimeInterval = 10 * 60

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 10) {
                    Group {
                        // 页面正在显示本地缓存（刷新中 / 刷新失败）时的提示
                        if let n = notices.overall {
                            StaleBannerView(notice: n, theme: theme, onRetry: { Task { await pullToRefresh() } })
                        }
                        // Search Card
                        HStack(spacing: 8) {
                            Image(systemName: "magnifyingglass").foregroundColor(theme.text3)
                            TextField("输入 32位ID / Steam64 / 昵称", text: $query)
                                .font(.system(size: 13))
                                .submitLabel(.search)
                                .onSubmit { runSearch() }
                            Button(searching ? "..." : "查询") { runSearch() }
                                .font(.system(size: 12, weight: .semibold))
                                .foregroundColor(.white)
                                .padding(.horizontal, 12)
                                .padding(.vertical, 6)
                                .background(theme.blue)
                                .cornerRadius(6)
                        }
                        .padding(10)
                        .background(theme.card)
                        .cornerRadius(8)
                        .overlay(RoundedRectangle(cornerRadius: 8).stroke(theme.border, lineWidth: 1))
                    }

                    // Search Results
                    if !searchResults.isEmpty {
                        ArcoCard(theme: theme) {
                            HStack {
                                Text("搜索结果").font(.system(size: 14, weight: .semibold)).foregroundColor(theme.text1)
                                Spacer()
                                Button("收起") { searchResults = [] }.font(.system(size: 12)).foregroundColor(theme.blue)
                            }
                            ForEach(searchResults) { c in
                                NavigationLink(value: AppNavDest.player(c.accountId)) {
                                    HStack {
                                        AvatarBadgeView(text: c.personaName, size: 32, circle: true, theme: theme)
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(c.personaName).font(.system(size: 13, weight: .semibold)).foregroundColor(theme.text1)
                                            Text("ID \(c.accountId)").font(.system(size: 11)).foregroundColor(theme.text3)
                                        }
                                        Spacer()
                                        ArcoTagView(text: "查看 ›", tone: "blue", theme: theme)
                                    }
                                    .padding(.vertical, 4)
                                }
                            }
                        }
                    }

                    // Multi-account Switcher Chips
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            chipBtn("全部账号 (\(store.data.boundAccounts.count))", active: activeFilter == "all") {
                                activeFilter = "all"
                            }
                            ForEach(accountCards) { card in
                                chipBtn(card.personaName, active: activeFilter == card.account.accountId) {
                                    activeFilter = card.account.accountId
                                }
                            }
                            chipBtn("＋ 绑定新号", active: false) { showBindSheet = true }
                        }
                    }

                    // Weekly Overview Card
                    weeklyOverviewCard

                    // AI Weekly Coach Card
                    let filteredForAi = activeFilter == "all" ? accountCards : accountCards.filter { $0.account.accountId == activeFilter }
                    if !filteredForAi.isEmpty {
                        AiAnalysisCardView(
                            title: "AI 本周战绩诊断",
                            buttonText: "生成周报",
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
                                        let text = try await aiClient.analyzeWeekly(profile: aiProfile, cards: filteredForAi)
                                        aiResult = text
                                        aiIsSaved = false
                                        store.saveAiResult(key: aiKey, text: text, model: aiProfile.model)
                                    } catch { aiError = error.localizedDescription }
                                    aiLoading = false
                                }
                            },
                            onOpenSettings: { showAiSettings = true },
                            savedNote: aiIsSaved ? savedAiNote(savedWeekly) : nil
                        )
                    }

                    // 2x2 Quick Tools
                    LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 8) {
                        Button(action: onSwitchToExplore) {
                            toolTile(title: "版本答案", sub: "高分局实时胜率", icon: "chart.line.uptrend.xyaxis", tone: "blue")
                        }
                        NavigationLink(value: AppNavDest.social("FRIEND")) {
                            toolTile(title: "社交中心", sub: "好友 / 关注 / 队友", icon: "person.2.fill", tone: "green")
                        }
                        NavigationLink(value: AppNavDest.blacklist) {
                            toolTile(title: "避坑黑名单", sub: "\(store.data.relations.filter { $0.type == "BLACKLIST" }.count) 条记录", icon: "shield.slash.fill", tone: "red")
                        }
                        Button(action: { showRankSheet = true }) {
                            toolTile(title: "段位分数表", sub: "先锋至冠绝", icon: "star.fill", tone: "orange")
                        }
                    }

                    // Separated Friends / Follows / Teammates Quick Card
                    ArcoCard(theme: theme) {
                        HStack {
                            Text("好友 / 关注 / 队友").font(.system(size: 14, weight: .semibold)).foregroundColor(theme.text1)
                            Spacer()
                            if socialTab == "PEERS" {
                                NavigationLink(value: AppNavDest.social("PEERS")) {
                                    Text("全部队友 ›").font(.system(size: 12)).foregroundColor(theme.blue)
                                }
                            } else {
                                Button(socialTab == "FRIEND" ? "＋ 添加好友" : "＋ 关注 ID") {
                                    addRelationType = socialTab
                                }.font(.system(size: 12)).foregroundColor(theme.blue)
                            }
                        }
                        Picker("社交分类", selection: $socialTab) {
                            Text("好友 (\(friends.count))").tag("FRIEND")
                            Text("关注 (\(follows.count))").tag("FOLLOW")
                            Text("队友 (\(peers.count))").tag("PEERS")
                        }
                        .pickerStyle(.segmented)

                        if socialTab == "FRIEND" {
                            if friends.isEmpty {
                                Text("暂未添加开黑好友，可点右上角输入 ID 或去「队友」一键添加")
                                    .font(.system(size: 12)).foregroundColor(theme.text3).padding(.vertical, 6)
                            } else {
                                ForEach(friends.prefix(5)) { fr in
                                    socialQuickRow(id: fr.item.accountId, name: fr.personaName, badge: fr.rankShort, badgeTone: fr.rankTag, sub: fr.item.remark.isEmpty ? "ID \(fr.item.accountId)" : fr.item.remark)
                                }
                            }
                        } else if socialTab == "FOLLOW" {
                            if follows.isEmpty {
                                Text("暂未关注大神或选手，进入任意玩家档案可一键关注")
                                    .font(.system(size: 12)).foregroundColor(theme.text3).padding(.vertical, 6)
                            } else {
                                ForEach(follows.prefix(5)) { fl in
                                    socialQuickRow(id: fl.item.accountId, name: fl.personaName, badge: fl.rankShort, badgeTone: fl.rankTag, sub: fl.item.remark.isEmpty ? "ID \(fl.item.accountId)" : fl.item.remark)
                                }
                            }
                        } else {
                            if peers.isEmpty {
                                Text("绑定主号后自动同步最近一起玩过的历史队友")
                                    .font(.system(size: 12)).foregroundColor(theme.text3).padding(.vertical, 6)
                            } else {
                                ForEach(peers.prefix(5)) { pr in
                                    NavigationLink(value: AppNavDest.player(pr.accountId)) {
                                        HStack {
                                            AvatarBadgeView(text: pr.personaName, size: 34, circle: true, theme: theme)
                                            VStack(alignment: .leading, spacing: 2) {
                                                Text(pr.personaName).font(.system(size: 13, weight: .semibold)).foregroundColor(theme.text1)
                                                Text("同队 \(pr.withGames)局 (\(DotaMeta.fmtPct(pr.winRate)))").font(.system(size: 11)).foregroundColor(theme.text3)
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

                    // Recent History or Pro Public IDs
                    ArcoCard(theme: theme) {
                        let hasHist = !store.data.viewHistory.isEmpty
                        HStack {
                            Text(hasHist ? "最近查看" : "公开职业选手（一键实测）")
                                .font(.system(size: 14, weight: .semibold)).foregroundColor(theme.text1)
                            Spacer()
                            Text("直连 OpenDota").font(.system(size: 11)).foregroundColor(theme.text3)
                        }
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 12) {
                                if hasHist {
                                    ForEach(store.data.viewHistory) { h in
                                        NavigationLink(value: AppNavDest.player(h.accountId)) {
                                            proBubble(name: h.personaName, sub: h.rankShort.isEmpty ? h.accountId : h.rankShort)
                                        }
                                    }
                                } else {
                                    ForEach(DotaMeta.proSamples) { p in
                                        NavigationLink(value: AppNavDest.player(p.id)) {
                                            proBubble(name: p.name, sub: p.desc)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                .padding(12)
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
                aiIsSaved = aiResult != nil
                await reloadDashboard()
            }
            .onChange(of: activeFilter) { _ in
                // 切换账号筛选后显示对应的那份保存结果
                aiResult = savedWeekly?.text
                aiIsSaved = aiResult != nil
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

    private var weeklyOverviewCard: some View {
        let filtered = activeFilter == "all" ? accountCards : accountCards.filter { $0.account.accountId == activeFilter }
        let sumW = filtered.reduce(0) { $0 + $1.weekWin }
        let sumL = filtered.reduce(0) { $0 + $1.weekLose }
        let sumT = sumW + sumL
        let sumWr = DotaMeta.calcPct(sumW, sumT)

        return ArcoCard(theme: theme) {
            HStack {
                Text("本周天梯概览").font(.system(size: 14, weight: .semibold)).foregroundColor(theme.text1)
                if sumT > 0 {
                    ArcoTagView(text: "胜率 \(DotaMeta.fmtPct(sumWr))", tone: sumWr >= 50.0 ? "green" : "red", theme: theme)
                }
                Spacer()
                Text("\(sumW)胜 \(sumL)负").font(.system(size: 12)).foregroundColor(theme.text3)
            }

            if loading && accountCards.isEmpty {
                HStack { Spacer(); ProgressView(); Spacer() }.padding(.vertical, 16)
            } else if filtered.isEmpty {
                VStack(spacing: 10) {
                    Text("暂未绑定 Dota 2 账号（支持多号本地存储）").font(.system(size: 12)).foregroundColor(theme.text3)
                    Button("＋ 立即绑定我的 ID") { showBindSheet = true }
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundColor(.white)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 8)
                        .background(theme.blue)
                        .cornerRadius(6)
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 12)
            } else {
                ForEach(filtered) { card in
                    NavigationLink(value: AppNavDest.player(card.account.accountId)) {
                        VStack(spacing: 8) {
                            HStack {
                                AvatarBadgeView(text: card.personaName, theme: theme)
                                VStack(alignment: .leading, spacing: 2) {
                                    HStack(spacing: 5) {
                                        Text(card.personaName).font(.system(size: 14, weight: .bold)).foregroundColor(theme.text1).lineLimit(1)
                                        ArcoTagView(text: card.account.alias, tone: card.account.isPrimary ? "blue" : "gray", theme: theme)
                                    }
                                    Text("\(card.rankShort) · \(card.displayMmr.map(String.init) ?? "--")分 · ID \(card.account.accountId)")
                                        .font(.system(size: 11)).foregroundColor(theme.text3)
                                }
                                Spacer()
                                VStack(alignment: .trailing, spacing: 4) {
                                    HStack(spacing: 2) {
                                        Text("\(card.weekWin)胜").foregroundColor(theme.green).fontWeight(.bold)
                                        Text("/").foregroundColor(theme.text3)
                                        Text("\(card.weekLose)负").foregroundColor(theme.red).fontWeight(.bold)
                                    }.font(.system(size: 13))
                                    HStack(spacing: 3) {
                                        ForEach(Array(card.recentOutcomes.enumerated()), id: \.offset) { _, w in
                                            RoundedRectangle(cornerRadius: 2)
                                                .fill(w ? theme.green : theme.red)
                                                .frame(width: 6, height: 6)
                                        }
                                    }
                                }
                            }
                            SplitWinBarView(win: card.weekWin, lose: card.weekLose, theme: theme)
                        }
                        .padding(11)
                        .background(theme.fill1)
                        .cornerRadius(8)
                        .overlay(RoundedRectangle(cornerRadius: 8).stroke(theme.border, lineWidth: 1))
                    }
                }
            }
        }
    }

    private func chipBtn(_ label: String, active: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(label)
                .font(.system(size: 12, weight: active ? .semibold : .regular))
                .foregroundColor(active ? theme.blue : theme.text2)
                .padding(.horizontal, 12)
                .padding(.vertical, 6)
                .background(active ? theme.blueBg : theme.card)
                .cornerRadius(999)
                .overlay(RoundedRectangle(cornerRadius: 999).stroke(active ? theme.blue : theme.border, lineWidth: 1))
        }
    }

    private func toolTile(title: String, sub: String, icon: String, tone: String) -> some View {
        let pair = theme.tagColors(tone)
        return HStack(spacing: 10) {
            Image(systemName: icon)
                .font(.system(size: 15, weight: .semibold))
                .foregroundColor(pair.1)
                .frame(width: 34, height: 34)
                .background(pair.0)
                .cornerRadius(8)
            VStack(alignment: .leading, spacing: 2) {
                Text(title).font(.system(size: 13, weight: .semibold)).foregroundColor(theme.text1)
                Text(sub).font(.system(size: 11)).foregroundColor(theme.text3)
            }
            Spacer(minLength: 0)
        }
        .padding(11)
        .background(theme.card)
        .cornerRadius(10)
        .overlay(RoundedRectangle(cornerRadius: 10).stroke(theme.border, lineWidth: 1))
    }

    private func proBubble(name: String, sub: String) -> some View {
        VStack(spacing: 4) {
            AvatarBadgeView(text: name, size: 40, circle: true, theme: theme)
            Text(name).font(.system(size: 12, weight: .medium)).foregroundColor(theme.text1).lineLimit(1)
            Text(sub).font(.system(size: 10)).foregroundColor(theme.text3).lineLimit(1)
        }
        .frame(width: 64)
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

    private func socialQuickRow(id: String, name: String, badge: String, badgeTone: String, sub: String) -> some View {
        NavigationLink(value: AppNavDest.player(id)) {
            HStack {
                AvatarBadgeView(text: name, size: 34, circle: true, theme: theme)
                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 6) {
                        Text(name).font(.system(size: 13, weight: .semibold)).foregroundColor(theme.text1)
                        ArcoTagView(text: badge, tone: badgeTone, theme: theme)
                    }
                    Text(sub).font(.system(size: 11)).foregroundColor(theme.text3)
                }
                Spacer()
                Text("查看 ›").font(.system(size: 12)).foregroundColor(theme.blue)
            }
            .padding(.vertical, 4)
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
