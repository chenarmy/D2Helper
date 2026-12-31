import SwiftUI
import UIKit
import UniformTypeIdentifiers

// ==================== 发现 ====================

struct ExploreView: View {
    @EnvironmentObject var store: LocalStore
    let client: OpenDotaClient
    let aiClient: AiClient

    @State private var role = "all"
    @State private var heroes: [MetaHeroItem] = []
    @State private var loading = true
    @State private var expanded = false
    // 版本分析的 AI 结果按定位保存：再次打开时直接显示上次的结果
    @State private var aiResult: String? = nil
    @State private var aiLoading = false
    @State private var aiError: String? = nil
    @State private var showAiSettings = false
    // 这份数据的新鲜程度：是否正在显示缓存、刷新是否失败（顶部提示条用）
    @StateObject private var notices = NoticeBoard()
    // 职业选手榜：先用内置快照 / 本地缓存画出来，向 OpenDota 同步完成后再更新一次
    @State private var proScene: ProScene? = nil
    // 赛事中心入口上的"N 场职业比赛进行中"：nil = 还没取到
    @State private var esportsLiveCount: Int? = nil

    private var theme: ArcoTheme { ArcoTheme(dark: store.data.settings.darkMode) }
    private var aiProfile: LlmProfile { store.data.settings.currentAiProfile }
    private var aiKey: String { "meta:\(role)" }
    private var savedAnalysis: AiResultEntry? { store.data.aiResults[aiKey] }
    private var hasAiKey: Bool { !aiProfile.apiKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
    private var esportsSub: String {
        if let n = esportsLiveCount, n > 0 {
            return "\(n) 场进行中"
        }
        return "赛果 · 赛事"
    }

    /// 胜率榜默认只摆前 16 个（4 行 × 4 列），其余的按一下再展开
    private static let metaDefaultShown = 16

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 12) {
                    // 3 列 Bento 快捷入口：英雄资料库 / 物品资料库 / 赛事中心
                    HStack(spacing: 8) {
                        NavigationLink(value: AppNavDest.heroBoard) {
                            bentoEntryCard(icon: "chart.bar.fill", tone: "blue", title: "英雄资料库", sub: "胜率·技能·改动")
                        }
                        .buttonStyle(.plain)
                        .frame(maxWidth: .infinity)
                        NavigationLink(value: AppNavDest.items) {
                            bentoEntryCard(icon: "plus.circle.fill", tone: "orange", title: "物品资料库", sub: "属性·合成·中立")
                        }
                        .buttonStyle(.plain)
                        .frame(maxWidth: .infinity)
                        NavigationLink(value: AppNavDest.esports) {
                            bentoEntryCard(icon: "dot.radiowaves.left.and.right", tone: "red", title: "赛事中心", sub: esportsSub)
                        }
                        .buttonStyle(.plain)
                        .frame(maxWidth: .infinity)
                    }

                    if let n = notices.overall {
                        StaleBannerView(notice: n, theme: theme, onRetry: { Task { await loadMeta() } })
                    }

                    // 职业选手：名单每天从 OpenDota 同步，这里只摆前一排
                    SectionHeader(
                        title: "职业选手",
                        actionLabel: (proScene?.total ?? 0) > 0 ? "全部 \(proScene?.total ?? 0) 人 ›" : "全部 ›",
                        destination: .pros,
                        theme: theme
                    )
                    ProStripCard(scene: proScene, theme: theme)

                    // 版本英雄胜率榜：一格一个英雄（头像铺满，名字和胜率压在下沿，前三金框）；「全部英雄」进英雄榜
                    HStack(spacing: 7) {
                        Capsule()
                            .fill(theme.accentFill)
                            .frame(width: 3, height: 14)
                        Text("版本英雄胜率榜").font(.system(size: 15, weight: .bold)).foregroundColor(theme.text1)
                        Spacer(minLength: 0)
                        ArcoTagView(text: "超凡段位", tone: "blue", theme: theme)
                        NavigationLink(value: AppNavDest.heroBoard) {
                            Text("全部英雄 ›")
                                .font(.system(size: 12, weight: .semibold))
                                .foregroundColor(theme.blue)
                                .frame(minHeight: 32)
                        }
                        .buttonStyle(.plain)
                    }
                    .padding(.horizontal, 4)

                    ArcoSegmented(
                        options: [("all", "全部"), ("core", "核心"), ("support", "辅助")],
                        selected: role,
                        theme: theme
                    ) { next in
                        guard next != role else { return }
                        // 切换定位后显示对应的那份保存结果
                        role = next
                        expanded = false
                        aiResult = store.data.aiResults["meta:\(next)"]?.text
                        Task { await loadMeta() }
                    }

                    if heroes.isEmpty {
                        if loading {
                            VStack(spacing: 6) {
                                ForEach(0..<3, id: \.self) { _ in
                                    HStack(spacing: 6) {
                                        ForEach(0..<4, id: \.self) { _ in
                                            Skeleton(theme: theme, radius: 11)
                                                .aspectRatio(1, contentMode: .fit)
                                                .frame(maxWidth: .infinity)
                                        }
                                    }
                                }
                            }
                        } else {
                            ArcoCard(theme: theme) {
                                EmptyStateView(title: "暂时拿不到版本数据", text: "稍后再试", theme: theme)
                            }
                        }
                    } else {
                        let shown = expanded ? heroes : Array(heroes.prefix(ExploreView.metaDefaultShown))
                        VStack(spacing: 12) {
                            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 6), count: 4), spacing: 6) {
                                ForEach(Array(shown.enumerated()), id: \.element.id) { idx, h in
                                    // 点一格进这个英雄的资料
                                    NavigationLink(value: AppNavDest.hero(h.heroId)) {
                                        HeroBoardTile(
                                            rank: idx + 1,
                                            name: h.name,
                                            rateText: DotaMeta.fmtPct(h.winRate),
                                            up: h.winRate >= 50,
                                            role: h.role,
                                            picksText: picksText(h.picks),
                                            top: idx < 3,
                                            imageUrl: h.heroIconUrl,
                                            short: h.short,
                                            colorHex: h.colorHex,
                                            theme: theme
                                        )
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                            if heroes.count > ExploreView.metaDefaultShown {
                                Button {
                                    expanded.toggle()
                                } label: {
                                    Text(expanded ? "只看前 16 名" : "展开全部 \(heroes.count) 个英雄")
                                        .font(.system(size: 14, weight: .semibold))
                                        .foregroundColor(theme.blue)
                                        .frame(maxWidth: .infinity)
                                        .frame(minHeight: 40)
                                        .overlay(RoundedRectangle(cornerRadius: 12).stroke(theme.border, lineWidth: 1))
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }

                    // AI 版本指南：没配置密钥时不显示（入口在"我的"里）
                    if !heroes.isEmpty && hasAiKey {
                        let roleLabel = role == "core" ? "核心" : (role == "support" ? "辅助" : "全位置")
                        AiAnalysisCardView(
                            title: "AI 版本上分指南",
                            buttonText: "分析版本",
                            modelBadge: aiProfile.model,
                            result: aiResult,
                            loading: aiLoading,
                            error: aiError,
                            hasApiKey: true,
                            theme: theme,
                            onAnalyze: {
                                aiLoading = true; aiError = nil
                                Task {
                                    do {
                                        let text = try await aiClient.analyzeMeta(profile: aiProfile, roleLabel: roleLabel, list: heroes)
                                        aiResult = text
                                        store.saveAiResult(key: aiKey, text: text, model: aiProfile.model)
                                    } catch { aiError = error.localizedDescription }
                                    aiLoading = false
                                }
                            },
                            onOpenSettings: { showAiSettings = true }
                        )
                    }
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 12)
            }
            .background(theme.canvas)
            .navigationTitle("版本与发现")
            .navigationBarTitleDisplayMode(.inline)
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
            .refreshable {
                await loadMeta()
                await loadEsportsBadge()
            }
            .task {
                aiResult = savedAnalysis?.text
                let s = store.data.settings
                proScene = await client.loadProScene(
                    base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey,
                    onSynced: { fresh in
                        self.proScene = fresh
                    }
                )
                await loadMeta()
                await loadEsportsBadge()
            }
        }
    }

    /// 发现页顶部 3 列 Bento 入口卡片：浅色渐变背景、图标、标题、单行说明
    private func bentoEntryCard(icon: String, tone: String, title: String, sub: String) -> some View {
        let pair = theme.tagColors(tone)
        return VStack(alignment: .leading, spacing: 6) {
            Image(systemName: icon)
                .font(.system(size: 15, weight: .semibold))
                .foregroundColor(pair.1)
                .frame(width: 32, height: 32)
                .background(pair.0)
                .clipShape(RoundedRectangle(cornerRadius: 10))
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.system(size: 13.5, weight: .bold))
                    .foregroundColor(theme.text1)
                    .lineLimit(1)
                Text(sub)
                    .font(.system(size: 11))
                    .foregroundColor(tone == "red" && (esportsLiveCount ?? 0) > 0 ? theme.textRed : theme.text3)
                    .lineLimit(1)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(11)
        .background(
            ZStack(alignment: .top) {
                theme.card
                LinearGradient(
                    colors: [pair.0.opacity(theme.dark ? 0.55 : 0.65), Color.clear],
                    startPoint: .top,
                    endPoint: .bottom
                )
                .frame(height: 52)
            }
        )
        .clipShape(RoundedRectangle(cornerRadius: 16))
        .overlay(
            RoundedRectangle(cornerRadius: 16)
                .stroke(theme.dark ? Color(hex: 0xFFE1AA, opacity: 0.09) : theme.border.opacity(0.85), lineWidth: 0.75)
        )
        .shadow(color: theme.dark ? .clear : Color(hex: 0x1A1715, opacity: 0.04), radius: 8, x: 0, y: 2)
        .contentShape(Rectangle())
    }

    /// 赛事中心入口上的进行中场次：只是个角标，取不到就保持原样，不打扰这一页
    private func loadEsportsBadge() async {
        let s = store.data.settings
        do {
            let data = try await client.loadEsportsOverview(base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey)
            esportsLiveCount = data.live.count
        } catch {}
    }

    /// 样本场次：超过一万写成"x.x万场"
    private func picksText(_ picks: Int) -> String {
        if picks >= 10000 {
            let s = String(format: "%.1f", Double(picks) / 10000.0)
            return (s.hasSuffix(".0") ? String(s.dropLast(2)) : s) + "万场"
        }
        return "\(picks)场"
    }

    private func loadMeta() async {
        // 请求令牌：切到其它定位后，旧定位的后台刷新结果不再写回
        let reqRole = role
        loading = true
        let s = store.data.settings
        heroes = (try? await client.loadMetaHeroes(
            base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey, roleFilter: role,
            onRefreshed: { fresh in
                Task { @MainActor in if self.role == reqRole { self.heroes = fresh } }
            },
            onStatus: { status in
                Task { @MainActor in if self.role == reqRole { self.notices.set("meta", status.notice) } }
            }
        )) ?? []
        loading = false
    }
}

// ==================== 我的 ====================

struct MineView: View {
    @EnvironmentObject var store: LocalStore
    let client: OpenDotaClient
    let aiClient: AiClient
    let updater: UpdateChecker

    @State private var showBind = false
    @State private var showRank = false
    @State private var checkingUpdate = false
    @State private var updateStatus = ""
    @State private var foundRelease: AppReleaseInfo? = nil
    // 数据备份与恢复
    @State private var backupUrl: URL? = nil
    @State private var showImporter = false
    @State private var pendingImport: BackupFile? = nil
    @State private var importStatus = ""
    // 图片缓存状态与管理
    @State private var imgStats = ImageStore.CacheStats(count: 0, bytes: 0)
    @State private var prefetchingImages = false
    @State private var prefetchProgress: (Int, Int)? = nil
    @State private var showImgCacheDialog = false
    // 账号列表的"管理"状态：显示设主号 / 解绑按钮
    @State private var manage = false
    // 账号卡（头像、昵称、段位）：本地有缓存先显示，后台再刷新
    @State private var cards: [BoundAccountCard] = []

    private var theme: ArcoTheme { ArcoTheme(dark: store.data.settings.darkMode) }
    private var aiProfile: LlmProfile { store.data.settings.currentAiProfile }
    private var aiOn: Bool { !aiProfile.apiKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
    private var friendsCount: Int { store.data.relations.filter { $0.type == "FRIEND" }.count }
    private var followsCount: Int { store.data.relations.filter { $0.type == "FOLLOW" }.count }
    private var blackCount: Int { store.data.relations.filter { $0.type == "BLACKLIST" }.count }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 12) {
                    // 数据概览
                    ArcoCard(theme: theme, padding: 12, spacing: 0) {
                        HStack(spacing: 0) {
                            OverviewCell(value: "\(store.data.boundAccounts.count)", label: "账号", theme: theme, action: nil)
                            Rectangle().fill(theme.border).frame(width: 0.5, height: 24)
                            NavigationLink(value: AppNavDest.social("FRIEND")) {
                                OverviewCell(value: "\(friendsCount)", label: "好友", theme: theme, action: nil)
                            }.buttonStyle(.plain)
                            Rectangle().fill(theme.border).frame(width: 0.5, height: 24)
                            NavigationLink(value: AppNavDest.social("FOLLOW")) {
                                OverviewCell(value: "\(followsCount)", label: "关注", theme: theme, action: nil)
                            }.buttonStyle(.plain)
                            Rectangle().fill(theme.border).frame(width: 0.5, height: 24)
                            NavigationLink(value: AppNavDest.blacklist) {
                                OverviewCell(value: "\(blackCount)", label: "避坑名单", theme: theme, action: nil)
                            }.buttonStyle(.plain)
                        }
                    }

                    // 账号：点一下进档案；"管理"里设主号、解绑
                    SectionHeader(
                        title: "账号",
                        actionLabel: store.data.boundAccounts.isEmpty ? "" : (manage ? "完成" : "管理"),
                        onAction: { manage.toggle() },
                        theme: theme
                    )
                    ArcoCard(theme: theme, padding: 0, spacing: 0) {
                        VStack(spacing: 0) {
                            ForEach(store.data.boundAccounts) { acc in
                                accountRow(acc)
                                RowDivider(theme: theme)
                            }
                            Button {
                                showBind = true
                            } label: {
                                MenuRow(icon: "person.badge.plus", tone: "blue", title: "绑定新账号", sub: "Dota 2 数字 ID 或 Steam64 ID", theme: theme)
                                    .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                        }
                        .padding(.horizontal, 16)
                    }

                    // 好友与名单
                    SectionHeader(title: "好友与名单", theme: theme)
                    ArcoCard(theme: theme, padding: 0, spacing: 0) {
                        VStack(spacing: 0) {
                            NavigationLink(value: AppNavDest.social("FRIEND")) {
                                MenuRow(icon: "person.2.fill", tone: "green", title: "好友", sub: "\(friendsCount) 人", theme: theme)
                                    .contentShape(Rectangle())
                            }.buttonStyle(.plain)
                            RowDivider(theme: theme)
                            NavigationLink(value: AppNavDest.social("FOLLOW")) {
                                MenuRow(icon: "star.fill", tone: "orange", title: "关注", sub: "\(followsCount) 人", theme: theme)
                                    .contentShape(Rectangle())
                            }.buttonStyle(.plain)
                            RowDivider(theme: theme)
                            NavigationLink(value: AppNavDest.blacklist) {
                                MenuRow(icon: "shield.slash.fill", tone: "red", title: "避坑名单", sub: "\(blackCount) 条记录", theme: theme)
                                    .contentShape(Rectangle())
                            }.buttonStyle(.plain)
                        }
                        .padding(.horizontal, 16)
                    }

                    // 通用
                    SectionHeader(title: "通用", theme: theme)
                    ArcoCard(theme: theme, padding: 0, spacing: 0) {
                        VStack(spacing: 0) {
                            HStack(spacing: 12) {
                                RowIcon(icon: store.data.settings.darkMode ? "sun.max.fill" : "moon.fill", tone: "orange", theme: theme)
                                Text("深色模式").font(.system(size: 15, weight: .semibold)).foregroundColor(theme.text1)
                                Spacer()
                                Toggle("", isOn: Binding(
                                    get: { store.data.settings.darkMode },
                                    set: { _ in store.toggleDarkMode() }
                                ))
                                .labelsHidden()
                                .tint(theme.accentFill)
                            }
                            .frame(minHeight: 48)
                            RowDivider(theme: theme)
                            Button {
                                showRank = true
                            } label: {
                                MenuRow(icon: "chart.bar.fill", tone: "blue", title: "天梯段位分数对照表", sub: "先锋到冠绝各段位对应的分数", theme: theme)
                                    .contentShape(Rectangle())
                            }.buttonStyle(.plain)
                            RowDivider(theme: theme)
                            Button {
                                showImgCacheDialog = true
                            } label: {
                                MenuRow(
                                    icon: "photo.fill",
                                    tone: "blue",
                                    title: "图片缓存",
                                    sub: imageCacheSubtitle,
                                    theme: theme
                                )
                                .contentShape(Rectangle())
                            }.buttonStyle(.plain)
                            RowDivider(theme: theme)
                            Button {
                                checkingUpdate = true
                                updateStatus = ""
                                Task {
                                    if let info = await updater.checkLatest() {
                                        if info.hasUpdate {
                                            foundRelease = info
                                        } else {
                                            updateStatus = "已是最新版本 v\(UpdateChecker.currentAppVersion)"
                                        }
                                    } else {
                                        updateStatus = "检查失败，请稍后重试"
                                    }
                                    checkingUpdate = false
                                }
                            } label: {
                                MenuRow(
                                    icon: "arrow.triangle.2.circlepath",
                                    tone: "green",
                                    title: "检查应用更新",
                                    sub: checkingUpdate ? "检查中..." : (updateStatus.isEmpty ? "当前 v\(UpdateChecker.currentAppVersion)" : updateStatus),
                                    showChevron: false,
                                    theme: theme
                                )
                                .contentShape(Rectangle())
                            }.buttonStyle(.plain)
                        }
                        .padding(.horizontal, 16)
                    }

                    // Steam 物品库存（v1.5.2）：用玩家自己的 Steam Web API Key 读库存；副标题是 Key 的状态
                    SectionHeader(title: "Steam", theme: theme)
                    ArcoCard(theme: theme, padding: 0, spacing: 0) {
                        NavigationLink(value: AppNavDest.steam) {
                            MenuRow(
                                icon: "bag.fill",
                                tone: "green",
                                title: "Steam 物品库存",
                                sub: store.data.settings.steamApiKey.isEmpty ? "还没有填写 Steam Web API Key" : "已配置 Key \(store.steamKeyMasked)",
                                theme: theme
                            )
                            .padding(.horizontal, 16)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                    }

                    // AI 教练
                    SectionHeader(title: "AI 教练", theme: theme)
                    ArcoCard(theme: theme, padding: 0, spacing: 0) {
                        NavigationLink(value: AppNavDest.aiSettings) {
                            MenuRow(
                                icon: "sparkles",
                                tone: "purple",
                                title: "AI 复盘与点评",
                                sub: aiOn ? "正在使用 \(aiProfile.name) · \(aiProfile.model)" : "填一次密钥即可开启，只存本机",
                                trailing: aiOn ? "设置" : "去开启",
                                theme: theme
                            )
                            .padding(.horizontal, 16)
                            .contentShape(Rectangle())
                        }.buttonStyle(.plain)
                    }

                    // 数据备份与恢复：四端共用的 JSON 格式，可以和网页 / 小程序 / Android 互相导入
                    SectionHeader(title: "数据备份与恢复", aside: "各端通用", theme: theme)
                    ArcoCard(theme: theme, padding: 0, spacing: 0) {
                        VStack(spacing: 0) {
                            if let url = backupUrl {
                                ShareLink(item: url) {
                                    MenuRow(icon: "square.and.arrow.up", tone: "green", title: "导出备份", sub: "账号、好友、关注、避坑名单存成一个文件", theme: theme)
                                        .contentShape(Rectangle())
                                }.buttonStyle(.plain)
                            }
                            RowDivider(theme: theme)
                            Button {
                                showImporter = true
                            } label: {
                                MenuRow(icon: "square.and.arrow.down", tone: "green", title: "导入备份", sub: "与现有数据合并，不会覆盖", theme: theme)
                                    .contentShape(Rectangle())
                            }.buttonStyle(.plain)
                            if !importStatus.isEmpty {
                                Text(importStatus)
                                    .font(.system(size: 12))
                                    .foregroundColor(theme.text2)
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                    .padding(.vertical, 10)
                            }
                        }
                        .padding(.horizontal, 16)
                    }

                    Text("D2Pulse v\(UpdateChecker.currentAppVersion) · 无广告 · 数据只保存在本机")
                        .font(.system(size: 12))
                        .foregroundColor(theme.text3)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 2)
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 12)
            }
            .background(theme.canvas)
            .navigationTitle("账号与设置")
            .navigationBarTitleDisplayMode(.inline)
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
            .sheet(isPresented: $showBind) {
                BindAccountSheet(defaultAlias: store.data.boundAccounts.isEmpty ? "主号" : "小号") { id, alias in
                    store.bindAccount(accountId: id, alias: alias)
                    Task { await loadCards() }
                }
            }
            .sheet(isPresented: $showRank) { RankTableSheet(theme: theme) }
            .sheet(item: $foundRelease) { rel in UpdateReleaseSheet(release: rel, theme: theme) }
            .fileImporter(isPresented: $showImporter, allowedContentTypes: [.json, .plainText, .data]) { result in
                switch result {
                case .success(let url): importBackup(from: url)
                case .failure(let error): importStatus = "备份文件读取失败：\(error.localizedDescription)"
                }
            }
            .confirmationDialog(
                "导入备份",
                isPresented: Binding(get: { pendingImport != nil }, set: { if !$0 { pendingImport = nil } }),
                titleVisibility: .visible
            ) {
                Button("导入") {
                    if let file = pendingImport {
                        let r = store.importBackup(file)
                        importStatus = "导入完成：账号 \(r.importedAccounts) 个，好友 / 关注 / 黑名单 \(r.importedRelations) 条" + (r.skipped > 0 ? "，跳过无效条目 \(r.skipped) 条" : "")
                        pendingImport = nil
                    }
                }
                Button("取消", role: .cancel) {}
            } message: {
                Text("将导入 \(pendingImport?.accounts.count ?? 0) 个账号、\(pendingImport?.relations.count ?? 0) 条好友 / 关注 / 黑名单，与现有数据合并（不会覆盖）。继续？")
            }
            .confirmationDialog("图片缓存", isPresented: $showImgCacheDialog, titleVisibility: .visible) {
                Button(prefetchingImages ? "正在预缓存..." : "预缓存全部英雄与物品图标") {
                    guard !prefetchingImages else { return }
                    startImagePrefetch()
                }
                .disabled(prefetchingImages)
                Button("清空图片缓存", role: .destructive) {
                    Task {
                        _ = await ImageStore.shared.clearAll()
                        imgStats = await ImageStore.shared.stats()
                    }
                }
                Button("取消", role: .cancel) {}
            } message: {
                Text("已缓存 \(imgStats.count) 张（\(ImageStore.formatBytes(imgStats.bytes))）。头像、英雄与物品图标会持久保存在本机，打开页面无需重复联网加载。")
            }
            .task {
                imgStats = await ImageStore.shared.stats()
            }
            .task(id: store.data.boundAccounts.count) {
                prepareBackup()
                await loadCards()
            }
            .onChange(of: store.data) { _ in prepareBackup() }
        }
    }

    private var imageCacheSubtitle: String {
        if prefetchingImages, let p = prefetchProgress, p.1 > 0 {
            return "正在预缓存图标 \(p.0)/\(p.1)..."
        }
        if prefetchingImages {
            return "正在检查缺失图标..."
        }
        return "已缓存 \(imgStats.count) 张 · \(ImageStore.formatBytes(imgStats.bytes))（自动持久保存）"
    }

    private func startImagePrefetch() {
        prefetchingImages = true
        prefetchProgress = nil
        Task {
            await ImageStore.shared.prefetchStaticAssets { done, total in
                Task { @MainActor in
                    prefetchProgress = (done, total)
                }
            }
            imgStats = await ImageStore.shared.stats()
            prefetchingImages = false
            prefetchProgress = nil
        }
    }

    @ViewBuilder
    private func accountRow(_ acc: BoundAccount) -> some View {
        let card = cards.first { $0.account.accountId == acc.accountId }
        let name = card?.personaName ?? "玩家 \(acc.accountId)"
        let content = HStack(spacing: 10) {
            AvatarImage(url: card?.avatarUrl ?? "", name: name, size: 36, circle: false, theme: theme)
            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 6) {
                    Text(name).font(.system(size: 15, weight: .semibold)).foregroundColor(theme.text1).lineLimit(1)
                    ArcoTagView(text: acc.alias, tone: acc.isPrimary ? "blue" : "gray", theme: theme)
                }
                // 段位徽章 + 名字（未定级只有文字）
                RankMedalRow(
                    rankTier: card?.rankTier,
                    leaderboardRank: card?.leaderboardRank,
                    text: card == nil ? "ID \(acc.accountId)" : "ID \(acc.accountId) · \(card?.rankShort ?? "")",
                    size: 16,
                    color: theme.text3,
                    theme: theme
                )
            }
            Spacer(minLength: 8)
            if manage {
                if !acc.isPrimary {
                    Button("设为主号") { store.setPrimary(accountId: acc.accountId) }
                        .font(.system(size: 13))
                        .foregroundColor(theme.text1)
                        .padding(.horizontal, 10).padding(.vertical, 4)
                        .overlay(RoundedRectangle(cornerRadius: 8).stroke(theme.border, lineWidth: 1))
                        .buttonStyle(.plain)
                }
                Button("解绑") {
                    store.unbindAccount(accountId: acc.accountId)
                    Task { await loadCards() }
                }
                .font(.system(size: 13))
                .foregroundColor(theme.textRed)
                .padding(.horizontal, 10).padding(.vertical, 4)
                .background(theme.redBg)
                .clipShape(RoundedRectangle(cornerRadius: 8))
                .buttonStyle(.plain)
            } else {
                Chevron(theme: theme)
            }
        }
        .frame(minHeight: 52)
        .contentShape(Rectangle())
        if manage {
            content
        } else {
            NavigationLink(value: AppNavDest.player(acc.accountId)) {
                content
            }
            .buttonStyle(.plain)
        }
    }

    private func loadCards() async {
        guard !store.data.boundAccounts.isEmpty else {
            cards = []
            return
        }
        let s = store.data.settings
        cards = await client.loadBoundCards(base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey, accounts: store.data.boundAccounts)
    }

    /// 把当前数据写成临时文件，供系统分享面板 / 隔空投送导出
    private func prepareBackup() {
        backupUrl = BackupCodec.writeTemporaryFile(store.data)
    }

    private func importBackup(from url: URL) {
        // 用户从"文件"里选的文件需要先申请访问权限
        let accessed = url.startAccessingSecurityScopedResource()
        defer { if accessed { url.stopAccessingSecurityScopedResource() } }
        do {
            let text = try String(contentsOf: url, encoding: .utf8)
            pendingImport = try BackupCodec.decode(text)
        } catch {
            importStatus = error.localizedDescription
        }
    }
}

/// "我的"页顶部的一个数字：数值大字在上，说明在下
struct OverviewCell: View {
    let value: String
    let label: String
    let theme: ArcoTheme
    var action: (() -> Void)? = nil

    var body: some View {
        VStack(spacing: 3) {
            Text(value).font(.system(size: 20, weight: .heavy)).monospacedDigit().foregroundColor(theme.text1).lineLimit(1)
            Text(label).font(.system(size: 12)).foregroundColor(theme.text3).lineLimit(1)
        }
        .padding(.vertical, 6)
        .frame(maxWidth: .infinity)
        .contentShape(Rectangle())
    }
}

// ==================== 名单 ====================

struct RelationListView: View {
    @EnvironmentObject var store: LocalStore
    let type: String
    let client: OpenDotaClient

    @State private var list: [EnrichedRelation] = []
    @State private var showAdd = false
    // 加载批次号：只让最新一次 reload 的结果（含后台刷新）写回，避免旧的刷新结果覆盖新数据
    @State private var reloadToken = 0

    private var theme: ArcoTheme { ArcoTheme(dark: store.data.settings.darkMode) }

    var body: some View {
        ScrollView {
            VStack(spacing: 12) {
                ArcoCard(theme: theme, spacing: 6) {
                    HStack {
                        Text("\(type == "FRIEND" ? "好友列表" : "避坑黑名单") (\(list.count))")
                            .font(.system(size: 14, weight: .semibold)).foregroundColor(theme.text1)
                        Spacer()
                        Button(type == "FRIEND" ? "添加好友 ID" : "记一笔") { showAdd = true }
                            .font(.system(size: 13, weight: .semibold)).foregroundColor(theme.blue).buttonStyle(.plain)
                    }
                    if list.isEmpty {
                        EmptyStateView(title: "暂无记录", text: "所有数据均保存在本机", theme: theme)
                    } else {
                        ForEach(list) { r in
                            NavigationLink(value: AppNavDest.player(r.item.accountId)) {
                                HStack(spacing: 10) {
                                    AvatarBadgeView(text: r.personaName, size: 36, circle: true, theme: theme)
                                    VStack(alignment: .leading, spacing: 2) {
                                        HStack(spacing: 6) {
                                            Text(r.personaName).font(.system(size: 15, weight: .semibold)).foregroundColor(theme.text1)
                                            if type == "BLACKLIST" {
                                                ArcoTagView(text: "避坑", tone: "red", theme: theme)
                                            } else {
                                                // 段位徽章 + 段位名
                                                RankMedalRow(rankTier: r.rankTier, leaderboardRank: r.leaderboardRank, text: r.rankShort, size: 16, theme: theme)
                                            }
                                        }
                                        Text(r.item.remark.isEmpty ? "ID \(r.item.accountId)" : r.item.remark)
                                            .font(.system(size: 12)).foregroundColor(theme.text3)
                                    }
                                    Spacer(minLength: 4)
                                }
                                .frame(minHeight: 48)
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                            Button("移除") {
                                store.removeRelation(accountId: r.item.accountId, type: type)
                                Task { await reload() }
                            }
                            .font(.system(size: 13)).foregroundColor(theme.textRed)
                            RowDivider(theme: theme)
                        }
                    }
                }
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 12)
        }
        .background(theme.canvas)
        .navigationTitle(type == "FRIEND" ? "好友通讯录" : "避坑黑名单")
        .navigationBarTitleDisplayMode(.inline)
        .task { await reload() }
        .sheet(isPresented: $showAdd) {
            AddRelationSheet(type: type, initialId: "", initialRemark: "") { id, rem in
                store.upsertRelation(accountId: id, type: type, remark: rem, tag: type == "BLACKLIST" ? "避坑" : "好友")
                Task { await reload() }
            }
        }
    }

    private func reload() async {
        reloadToken += 1
        let token = reloadToken
        let items = store.data.relations.filter { $0.type == type }
        let s = store.data.settings
        // 本地有缓存会先秒开，后台刷新的结果通过 onRefreshed 回调写回
        list = await client.loadRelationsEnriched(
            base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey, items: items,
            onRefreshed: { fresh in
                Task { @MainActor in if self.reloadToken == token { self.list = fresh } }
            }
        )
    }
}

// ==================== SHEETS ====================
struct BindAccountSheet: View {
    @Environment(\.dismiss) var dismiss
    let defaultAlias: String
    let onSave: (String, String) -> Void

    @State private var rawId = ""
    @State private var alias = ""
    @State private var err = ""

    var body: some View {
        NavigationStack {
            Form {
                Section(footer: Text("所有绑定信息均保存在本机，支持 32位游戏 ID 或 17位 Steam64ID")) {
                    TextField("Dota 2 数字 ID（如 898754153）", text: $rawId)
                        .keyboardType(.numberPad)
                    TextField("账号标签（如 主号 / 小号）", text: $alias)
                }
                if !err.isEmpty {
                    Text(err).foregroundColor(.red).font(.caption)
                }
            }
            .navigationTitle("绑定 Dota 2 账号")
            .navigationBarTitleDisplayMode(.inline)
            .onAppear { alias = defaultAlias }
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("绑定") {
                        if let norm = DotaMeta.normalizeAccountId(rawId) {
                            onSave(norm, alias)
                            dismiss()
                        } else {
                            err = "请输入有效的数字 ID"
                        }
                    }
                }
            }
        }
    }
}

struct AddRelationSheet: View {
    @Environment(\.dismiss) var dismiss
    let type: String
    let initialId: String
    let initialRemark: String
    let onSave: (String, String) -> Void

    @State private var rawId = ""
    @State private var remark = ""
    @State private var err = ""

    var body: some View {
        NavigationStack {
            Form {
                TextField("对方 Dota 2 数字 ID", text: $rawId)
                    .keyboardType(.numberPad)
                    .disabled(!initialId.isEmpty)
                TextField(type == "FRIEND" ? "好友备注" : (type == "FOLLOW" ? "关注备注（如：主播/大神）" : "避坑理由"), text: $remark)
                if !err.isEmpty {
                    Text(err).foregroundColor(.red).font(.caption)
                }
            }
            .navigationTitle(type == "FRIEND" ? "添加好友" : (type == "FOLLOW" ? "关注玩家" : "加入黑名单"))
            .navigationBarTitleDisplayMode(.inline)
            .onAppear { rawId = initialId; remark = initialRemark }
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") {
                        if let norm = DotaMeta.normalizeAccountId(rawId) {
                            onSave(norm, remark)
                            dismiss()
                        } else {
                            err = "请输入有效的数字 ID"
                        }
                    }
                }
            }
        }
    }
}

struct RankTableSheet: View {
    @Environment(\.dismiss) var dismiss
    let theme: ArcoTheme

    var body: some View {
        NavigationStack {
            List(DotaMeta.rankTable) { r in
                HStack {
                    ArcoTagView(text: r.name, tone: r.tag, theme: theme)
                    Spacer()
                    Text(r.mmr).font(.system(size: 13, weight: .semibold))
                }
            }
            .navigationTitle("Dota 2 段位分数对照")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) { Button("完成") { dismiss() } }
            }
        }
    }
}

struct AiSettingsView: View {
    @EnvironmentObject var store: LocalStore
    let aiClient: AiClient

    @State private var draft = AppSettings()
    @State private var testingProvider = ""
    @State private var statusMsg = ""
    @State private var statusIsErr = false

    private var theme: ArcoTheme { ArcoTheme(dark: store.data.settings.darkMode) }

    var body: some View {
        ScrollView {
            VStack(spacing: 12) {
                if !statusMsg.isEmpty {
                    Text(statusMsg)
                        .font(.system(size: 12, weight: .medium))
                        .foregroundColor(statusIsErr ? theme.textRed : theme.textGreen)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(10)
                        .background(statusIsErr ? theme.redBg : theme.greenBg)
                        .cornerRadius(10)
                }

                ArcoCard(theme: theme) {
                    Text("当前默认 AI 教练引擎").font(.system(size: 14, weight: .semibold)).foregroundColor(theme.text1)
                    Text("参考 ReadCraft 双模型配置，所有 API Key 仅保存在本机").font(.system(size: 12)).foregroundColor(theme.text3)
                    Picker("默认引擎", selection: $draft.activeAiProvider) {
                        Text("DeepSeek (\(draft.deepseek.model))").tag("deepseek")
                        Text("智谱 (\(draft.zhipu.model))").tag("zhipu")
                    }
                    .pickerStyle(.segmented)
                }

                ArcoCard(theme: theme) {
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("DeepSeek（主力配置）").font(.system(size: 14, weight: .bold)).foregroundColor(theme.blue)
                            Text("默认 deepseek-chat，可改填 deepseek-reasoner").font(.system(size: 12)).foregroundColor(theme.text3)
                        }
                        Spacer()
                        testBtn("deepseek")
                    }
                    labeledField("Base URL", text: $draft.deepseek.baseUrl)
                    labeledSecure("DeepSeek API Key（仅存本机）", text: $draft.deepseek.apiKey)
                    labeledField("分析模型名称", text: $draft.deepseek.model)
                }

                ArcoCard(theme: theme) {
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("智谱 GLM Coding Plan").font(.system(size: 14, weight: .bold)).foregroundColor(theme.text1)
                            Text("默认 Coding Plan 通道，可一键切换标准端点").font(.system(size: 12)).foregroundColor(theme.text3)
                        }
                        Spacer()
                        testBtn("zhipu")
                    }
                    labeledField("Base URL", text: $draft.zhipu.baseUrl)
                    HStack(spacing: 8) {
                        endpointBtn("Coding Plan 端点") {
                            draft.zhipu.baseUrl = "https://open.bigmodel.cn/api/coding/paas/v4"
                        }
                        endpointBtn("标准开放平台端点") {
                            draft.zhipu.baseUrl = "https://open.bigmodel.cn/api/paas/v4"
                        }
                    }
                    labeledSecure("智谱 Coding Plan API Key", text: $draft.zhipu.apiKey)
                    labeledField("分析模型名称", text: $draft.zhipu.model)
                }

                ArcoCard(theme: theme) {
                    Text("OpenDota 战绩数据源").font(.system(size: 14, weight: .semibold)).foregroundColor(theme.text1)
                    labeledField("OpenDota Base URL", text: $draft.openDotaBaseUrl)
                    labeledField("OpenDota API Key（可选）", text: $draft.openDotaApiKey)
                }

                Button(action: {
                    store.saveSettings(draft)
                    statusIsErr = false
                    statusMsg = "全部 AI 模型与数据源配置已保存到本机"
                }) {
                    Text("保存全部配置")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundColor(theme.onAccent)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 12)
                        .background(theme.accentFill)
                        .clipShape(RoundedRectangle(cornerRadius: 12))
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 12)
        }
        .background(theme.canvas)
        .navigationTitle("AI 模型与数据源设置")
        .navigationBarTitleDisplayMode(.inline)
        .onAppear { draft = store.data.settings }
    }

    private func testBtn(_ provider: String) -> some View {
        Button(testingProvider == provider ? "测速中..." : "测速") {
            store.saveSettings(draft)
            let p = provider == "zhipu" ? draft.zhipu : draft.deepseek
            testingProvider = provider
            statusMsg = ""
            Task {
                do {
                    let ms = try await aiClient.testConnection(profile: p)
                    statusIsErr = false
                    statusMsg = "\(p.name) 连接成功 (\(ms)ms)"
                } catch {
                    statusIsErr = true
                    statusMsg = "连接失败：\(error.localizedDescription)"
                }
                testingProvider = ""
            }
        }
        .disabled(!testingProvider.isEmpty)
        .font(.system(size: 12, weight: .semibold))
        .foregroundColor(theme.blue)
        .padding(.horizontal, 10).padding(.vertical, 6)
        .background(theme.blueBg).clipShape(RoundedRectangle(cornerRadius: 8))
        .buttonStyle(.plain)
    }

    private func endpointBtn(_ label: String, action: @escaping () -> Void) -> some View {
        Button(label, action: action)
            .font(.system(size: 12))
            .foregroundColor(theme.text2)
            .padding(.horizontal, 8).padding(.vertical, 5)
            .background(theme.fill2).clipShape(RoundedRectangle(cornerRadius: 6))
            .buttonStyle(.plain)
    }

    private func labeledField(_ label: String, text: Binding<String>) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(label).font(.system(size: 12)).foregroundColor(theme.text3)
            TextField(label, text: text)
                .autocapitalization(.none)
                .disableAutocorrection(true)
                .font(.system(size: 13))
                .padding(8)
                .background(theme.fill1)
                .cornerRadius(8)
                .overlay(RoundedRectangle(cornerRadius: 8).stroke(theme.border, lineWidth: 1))
        }
    }

    private func labeledSecure(_ label: String, text: Binding<String>) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(label).font(.system(size: 12)).foregroundColor(theme.text3)
            SecureField(label, text: text)
                .autocapitalization(.none)
                .disableAutocorrection(true)
                .font(.system(size: 13))
                .padding(8)
                .background(theme.fill1)
                .cornerRadius(8)
                .overlay(RoundedRectangle(cornerRadius: 8).stroke(theme.border, lineWidth: 1))
        }
    }
}

struct SocialCenterView: View {
    @EnvironmentObject var store: LocalStore
    let initialTab: String
    let client: OpenDotaClient

    @State private var tab = "FRIEND"
    @State private var friends: [EnrichedRelation] = []
    @State private var follows: [EnrichedRelation] = []
    @State private var peers: [PeerStatItem] = []
    @State private var loadingPeers = false
    @State private var addType: String? = nil
    // 加载批次号：只让最新一次 reload 的结果（含后台刷新）写回，避免旧的刷新结果覆盖新数据
    @State private var reloadToken = 0

    private var theme: ArcoTheme { ArcoTheme(dark: store.data.settings.darkMode) }

    var body: some View {
        ScrollView {
            VStack(spacing: 12) {
                ArcoSegmented(
                    options: [("FRIEND", "好友 (\(friends.count))"), ("FOLLOW", "关注 (\(follows.count))"), ("PEERS", "队友 (\(peers.count))")],
                    selected: tab,
                    theme: theme
                ) { tab = $0 }

                ArcoCard(theme: theme, spacing: 8) {
                    if tab == "FRIEND" {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text("亲友 / 固定开黑好友").font(.system(size: 14, weight: .semibold)).foregroundColor(theme.text1)
                                Text("查看档案时自动统计与主号的同队开黑胜率").font(.system(size: 12)).foregroundColor(theme.text3)
                            }
                            Spacer()
                            Button("添加") { addType = "FRIEND" }.font(.system(size: 13, weight: .semibold)).foregroundColor(theme.blue).buttonStyle(.plain)
                        }
                        if friends.isEmpty {
                            EmptyStateView(title: "暂未添加好友", text: "可点右上角输入 ID 或从「队友」一键添加", theme: theme)
                        } else {
                            ForEach(friends) { r in relationRow(r, type: "FRIEND") }
                        }
                    } else if tab == "FOLLOW" {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text("关注的选手 / 主播 / 高手").font(.system(size: 14, weight: .semibold)).foregroundColor(theme.text1)
                                Text("区分于好友，专门追踪大神与职业选手动态").font(.system(size: 12)).foregroundColor(theme.text3)
                            }
                            Spacer()
                            Button("关注") { addType = "FOLLOW" }.font(.system(size: 13, weight: .semibold)).foregroundColor(theme.blue).buttonStyle(.plain)
                        }
                        if follows.isEmpty {
                            EmptyStateView(title: "暂无关注对象", text: "进入任意玩家主页可一键关注", theme: theme)
                        } else {
                            ForEach(follows) { r in relationRow(r, type: "FOLLOW") }
                        }
                    } else {
                        Text("历史同场队友（自动同步主号 OpenDota 记录）").font(.system(size: 14, weight: .semibold)).foregroundColor(theme.text1)
                        if store.data.boundAccounts.isEmpty {
                            EmptyStateView(title: "请先绑定主号", text: "绑定 Dota 2 ID 后自动分析历史队友", theme: theme)
                        } else if loadingPeers {
                            ProgressView().frame(maxWidth: .infinity).padding(.vertical, 16)
                        } else if peers.isEmpty {
                            EmptyStateView(title: "暂无公开同场队友记录", text: "打几场公开比赛后再来看看", theme: theme)
                        } else {
                            let fIds = Set(friends.map(\.item.accountId))
                            let flIds = Set(follows.map(\.item.accountId))
                            ForEach(peers) { pr in
                                HStack(spacing: 8) {
                                    NavigationLink(value: AppNavDest.player(pr.accountId)) {
                                        HStack(spacing: 10) {
                                            AvatarBadgeView(text: pr.personaName, size: 36, circle: true, theme: theme)
                                            VStack(alignment: .leading, spacing: 2) {
                                                HStack(spacing: 6) {
                                                    Text(pr.personaName).font(.system(size: 15, weight: .semibold)).foregroundColor(theme.text1).lineLimit(1)
                                                    peerMedal(pr)
                                                }
                                                let ag = pr.againstGames > 0 ? " · 对手 \(pr.againstGames)局(\(DotaMeta.fmtPct(pr.againstWinRate)))" : ""
                                                Text("同队 \(pr.withGames)局 (\(DotaMeta.fmtPct(pr.winRate)))\(ag)").font(.system(size: 12)).foregroundColor(theme.text3).lineLimit(1)
                                            }
                                            Spacer(minLength: 4)
                                        }
                                        .contentShape(Rectangle())
                                    }
                                    .buttonStyle(.plain)
                                    if !fIds.contains(pr.accountId) {
                                        Button("加好友") {
                                            store.upsertRelation(accountId: pr.accountId, type: "FRIEND", remark: pr.personaName, tag: "好友")
                                            Task { await reload() }
                                        }.font(.system(size: 12, weight: .semibold)).foregroundColor(theme.textGreen).buttonStyle(.plain)
                                    } else {
                                        ArcoTagView(text: "好友", tone: "green", theme: theme)
                                    }
                                    if !flIds.contains(pr.accountId) {
                                        Button("关注") {
                                            store.upsertRelation(accountId: pr.accountId, type: "FOLLOW", remark: pr.personaName, tag: "关注")
                                            Task { await reload() }
                                        }.font(.system(size: 12)).foregroundColor(theme.blue).buttonStyle(.plain)
                                    }
                                }
                                .padding(.vertical, 8)
                                RowDivider(theme: theme)
                            }
                        }
                    }
                }
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 12)
        }
        .background(theme.canvas)
        .navigationTitle("社交关系")
        .navigationBarTitleDisplayMode(.inline)
        .onAppear { tab = initialTab }
        .task { await reload() }
        .sheet(isPresented: Binding(get: { addType != nil }, set: { if !$0 { addType = nil } })) {
            if let t = addType {
                AddRelationSheet(type: t, initialId: "", initialRemark: "") { id, rem in
                    store.upsertRelation(accountId: id, type: t, remark: rem, tag: t == "FOLLOW" ? "关注" : "好友")
                    Task { await reload() }
                }
            }
        }
    }

    private func relationRow(_ r: EnrichedRelation, type: String) -> some View {
        VStack(spacing: 0) {
            HStack(spacing: 8) {
                NavigationLink(value: AppNavDest.player(r.item.accountId)) {
                    HStack(spacing: 10) {
                        AvatarBadgeView(text: r.personaName, size: 36, circle: true, theme: theme)
                        VStack(alignment: .leading, spacing: 2) {
                            HStack(spacing: 6) {
                                Text(r.personaName).font(.system(size: 15, weight: .semibold)).foregroundColor(theme.text1).lineLimit(1)
                                RankMedalRow(rankTier: r.rankTier, leaderboardRank: r.leaderboardRank, text: r.rankShort, size: 16, theme: theme)
                                if type == "FOLLOW" { ArcoTagView(text: "关注", tone: "purple", theme: theme) }
                            }
                            Text(r.item.remark.isEmpty ? "ID \(r.item.accountId)" : r.item.remark).font(.system(size: 12)).foregroundColor(theme.text3).lineLimit(1)
                        }
                        Spacer(minLength: 4)
                    }
                    .frame(minHeight: 48)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                Button("移除") {
                    store.removeRelation(accountId: r.item.accountId, type: type)
                    Task { await reload() }
                }.font(.system(size: 13)).foregroundColor(theme.textRed).buttonStyle(.plain)
            }
            RowDivider(theme: theme)
        }
    }

    /// 队友的段位徽章（OpenDota peers 自带段位；未定级不显示）
    @ViewBuilder
    private func peerMedal(_ pr: PeerStatItem) -> some View {
        if (pr.rankTier ?? 0) >= 10 {
            RankMedalRow(rankTier: pr.rankTier, leaderboardRank: pr.leaderboardRank, text: DotaMeta.decodeRankTier(pr.rankTier, leaderboardRank: pr.leaderboardRank).rankShort, size: 16, theme: theme)
        }
    }

    private func reload() async {
        reloadToken += 1
        let token = reloadToken
        let s = store.data.settings
        // 本地有缓存会先秒开，后台刷新的结果通过 onRefreshed 回调写回
        friends = await client.loadRelationsEnriched(
            base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey,
            items: store.data.relations.filter { $0.type == "FRIEND" },
            onRefreshed: { fresh in
                Task { @MainActor in if self.reloadToken == token { self.friends = fresh } }
            }
        )
        follows = await client.loadRelationsEnriched(
            base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey,
            items: store.data.relations.filter { $0.type == "FOLLOW" },
            onRefreshed: { fresh in
                Task { @MainActor in if self.reloadToken == token { self.follows = fresh } }
            }
        )
        if let pid = store.data.boundAccounts.first(where: { $0.isPrimary })?.accountId ?? store.data.boundAccounts.first?.accountId {
            loadingPeers = true
            peers = (try? await client.loadPeers(
                base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey, accountId: pid,
                onRefreshed: { fresh in
                    Task { @MainActor in if self.reloadToken == token { self.peers = fresh } }
                }
            )) ?? []
            loadingPeers = false
        }
    }
}

struct UpdateReleaseSheet: View {
    @Environment(\.dismiss) var dismiss
    @Environment(\.openURL) var openURL
    let release: AppReleaseInfo
    let theme: ArcoTheme
    @State private var copiedAltStore = false

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    HStack {
                        Text("发现新版本 \(release.tag)").font(.system(size: 18, weight: .bold)).foregroundColor(theme.text1)
                        Spacer()
                        ArcoTagView(text: "v\(UpdateChecker.currentAppVersion) → \(release.tag)", tone: "blue", theme: theme)
                    }
                    Text(release.releaseNotes)
                        .font(.system(size: 13))
                        .foregroundColor(theme.text2)
                        .padding(12)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(theme.fill1)
                        .clipShape(RoundedRectangle(cornerRadius: 8))

                    if !release.ipaUrl.isEmpty,
                       let enc = release.ipaUrl.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed),
                       let trollUrl = URL(string: "apple-magnifier://install?url=\(enc)") {
                        Button(action: { openURL(trollUrl) }) {
                            Text("TrollStore 一键安装")
                                .font(.system(size: 14, weight: .semibold))
                                .foregroundColor(theme.onAccent)
                                .frame(maxWidth: .infinity).padding(.vertical, 12)
                                .background(theme.accentFill).clipShape(RoundedRectangle(cornerRadius: 12))
                        }
                        .buttonStyle(.plain)
                    }

                    Button(action: {
                        if let u = URL(string: release.ipaUrl.isEmpty ? release.releaseUrl : release.ipaUrl) {
                            openURL(u)
                        }
                    }) {
                        Text("浏览器下载新版 IPA（自签覆盖保留数据）")
                            .font(.system(size: 13, weight: .medium))
                            .foregroundColor(theme.text1)
                            .frame(maxWidth: .infinity).padding(.vertical, 11)
                            .background(theme.fill2).clipShape(RoundedRectangle(cornerRadius: 12))
                    }
                    .buttonStyle(.plain)

                    Button(action: {
                        UIPasteboard.general.string = release.altStoreSourceUrl
                        copiedAltStore = true
                    }) {
                        Text(copiedAltStore ? "已复制 AltStore / SideStore 软件源链接" : "复制 AltStore / SideStore 订阅源链接")
                            .font(.system(size: 12))
                            .foregroundColor(theme.blue)
                            .frame(maxWidth: .infinity).padding(.vertical, 8)
                    }
                    .buttonStyle(.plain)
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 12)
            }
            .background(theme.canvas)
            .navigationTitle("应用更新")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("稍后") { dismiss() } }
            }
        }
    }
}

struct ApiSettingsSheet: View {
    @Environment(\.dismiss) var dismiss
    let settings: AppSettings
    let onSave: (String, String) -> Void

    @State private var baseUrl = ""
    @State private var apiKey = ""

    var body: some View {
        NavigationStack {
            Form {
                Section(footer: Text("默认手机直连 OpenDota 官方接口，无需自建服务器；如需加速可改为自有反代或填入 API Key")) {
                    TextField("OpenDota Base URL", text: $baseUrl)
                        .autocapitalization(.none)
                    TextField("OpenDota API Key（可选）", text: $apiKey)
                        .autocapitalization(.none)
                }
            }
            .navigationTitle("数据源设置")
            .navigationBarTitleDisplayMode(.inline)
            .onAppear { baseUrl = settings.openDotaBaseUrl; apiKey = settings.openDotaApiKey }
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") { onSave(baseUrl, apiKey); dismiss() }
                }
            }
        }
    }
}
