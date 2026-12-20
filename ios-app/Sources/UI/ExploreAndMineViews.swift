import SwiftUI
import UIKit
import UniformTypeIdentifiers

struct ExploreView: View {
    @EnvironmentObject var store: LocalStore
    let client: OpenDotaClient
    let aiClient: AiClient

    @State private var role = "all"
    @State private var heroes: [MetaHeroItem] = []
    @State private var loading = true
    @State private var showRank = false
    // 版本分析的 AI 结果按定位保存：再次打开时直接显示上次的结果
    @State private var aiResult: String? = nil
    @State private var aiIsSaved = false
    @State private var aiLoading = false
    @State private var aiError: String? = nil
    @State private var showAiSettings = false
    // 这份数据的新鲜程度：是否正在显示缓存、刷新是否失败（顶部提示条用）
    @StateObject private var notices = NoticeBoard()

    private var theme: ArcoTheme { ArcoTheme(dark: store.data.settings.darkMode) }
    private var aiProfile: LlmProfile { store.data.settings.currentAiProfile }
    private var aiKey: String { "meta:\(role)" }
    private var savedAnalysis: AiResultEntry? { store.data.aiResults[aiKey] }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 10) {
                    if let n = notices.overall {
                        StaleBannerView(notice: n, theme: theme, onRetry: { Task { await loadMeta() } })
                    }

                    ArcoCard(theme: theme) {
                        HStack {
                            Text("公开职业选手体验").font(.system(size: 14, weight: .semibold)).foregroundColor(theme.text1)
                            Spacer()
                            Button("段位对照 ›") { showRank = true }.font(.system(size: 12)).foregroundColor(theme.blue)
                        }
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 12) {
                                ForEach(DotaMeta.proSamples) { p in
                                    NavigationLink(value: AppNavDest.player(p.id)) {
                                        VStack(spacing: 4) {
                                            AvatarBadgeView(text: p.name, size: 42, circle: true, theme: theme)
                                            Text(p.name).font(.system(size: 12, weight: .semibold)).foregroundColor(theme.text1)
                                            ArcoTagView(text: p.desc, tone: "blue", theme: theme)
                                        }.frame(width: 66)
                                    }
                                }
                            }
                        }
                    }

                    if !heroes.isEmpty {
                        let roleLabel = role == "core" ? "核心" : (role == "support" ? "辅助" : "全位置")
                        AiAnalysisCardView(
                            title: "AI 版本上分指南",
                            buttonText: "分析版本",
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
                                        let text = try await aiClient.analyzeMeta(profile: aiProfile, roleLabel: roleLabel, list: heroes)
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
                    }

                    ArcoCard(theme: theme) {
                        HStack {
                            Text("版本英雄胜率榜").font(.system(size: 14, weight: .semibold)).foregroundColor(theme.text1)
                            ArcoTagView(text: "超凡/冠绝", tone: "blue", theme: theme)
                            Spacer()
                        }
                        Picker("位置", selection: $role) {
                            Text("全部").tag("all")
                            Text("核心").tag("core")
                            Text("辅助").tag("support")
                        }
                        .pickerStyle(.segmented)
                        .onChange(of: role) { _ in
                            // 切换定位后显示对应的那份保存结果
                            aiResult = savedAnalysis?.text
                            aiIsSaved = aiResult != nil
                            Task { await loadMeta() }
                        }

                        if loading {
                            HStack { Spacer(); ProgressView().padding(.vertical, 24); Spacer() }
                        } else {
                            ForEach(Array(heroes.enumerated()), id: \.element.id) { idx, h in
                                HStack(spacing: 10) {
                                    Text("\(idx + 1)")
                                        .font(.system(size: 12, weight: .bold))
                                        .foregroundColor(idx < 3 ? theme.blue : theme.text3)
                                        .frame(width: 22, alignment: .leading)
                                    HeroTileView(short: h.short, colorHex: h.colorHex, iconUrl: h.heroIconUrl)
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(h.name).font(.system(size: 13, weight: .semibold)).foregroundColor(theme.text1)
                                        Text("\(h.role) · 样本 \(h.picks)").font(.system(size: 11)).foregroundColor(theme.text3)
                                    }
                                    Spacer()
                                    Text(DotaMeta.fmtPct(h.winRate))
                                        .font(.system(size: 14, weight: .bold))
                                        .foregroundColor(h.winRate >= 50 ? theme.green : theme.red)
                                }
                                .padding(.vertical, 5)
                                Divider()
                            }
                        }
                    }
                }
                .padding(12)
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
                }
            }
            .navigationDestination(isPresented: $showAiSettings) {
                AiSettingsView(aiClient: aiClient)
            }
            .refreshable { await loadMeta() }
            .task {
                aiResult = savedAnalysis?.text
                aiIsSaved = aiResult != nil
                await loadMeta()
            }
            .sheet(isPresented: $showRank) { RankTableSheet(theme: theme) }
        }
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

    private var theme: ArcoTheme { ArcoTheme(dark: store.data.settings.darkMode) }
    private var aiProfile: LlmProfile { store.data.settings.currentAiProfile }
    private var friendsCount: Int { store.data.relations.filter { $0.type == "FRIEND" }.count }
    private var followsCount: Int { store.data.relations.filter { $0.type == "FOLLOW" }.count }
    private var blackCount: Int { store.data.relations.filter { $0.type == "BLACKLIST" }.count }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 10) {
                    ArcoCard(theme: theme) {
                        HStack {
                            AvatarBadgeView(text: "我", size: 44, circle: true, theme: theme)
                            VStack(alignment: .leading, spacing: 2) {
                                Text("D2Pulse 纯净版 v\(UpdateChecker.currentAppVersion)").font(.system(size: 15, weight: .bold)).foregroundColor(theme.text1)
                                Text("100% 本地存储 · 零广告 · 直连 OpenDota").font(.system(size: 11)).foregroundColor(theme.text3)
                            }
                            Spacer()
                            Button(store.data.settings.darkMode ? "☀ 浅色" : "☾ 暗黑") {
                                store.toggleDarkMode()
                            }
                            .font(.system(size: 12, weight: .medium))
                            .padding(.horizontal, 10).padding(.vertical, 6)
                            .background(theme.fill2).foregroundColor(theme.text1).cornerRadius(6)
                        }

                        HStack {
                            statBox("已绑账号", "\(store.data.boundAccounts.count)", theme.text1)
                            NavigationLink(value: AppNavDest.social("FRIEND")) { statBox("好友", "\(friendsCount)", theme.green) }
                            NavigationLink(value: AppNavDest.social("FOLLOW")) { statBox("关注", "\(followsCount)", theme.blue) }
                            NavigationLink(value: AppNavDest.blacklist) { statBox("黑名单", "\(blackCount)", theme.red) }
                        }
                        .padding(.vertical, 10)
                        .background(theme.fill1)
                        .cornerRadius(8)
                    }

                    ArcoCard(theme: theme) {
                        HStack {
                            Text("已绑定 Dota 2 账号").font(.system(size: 14, weight: .semibold)).foregroundColor(theme.text1)
                            Spacer()
                            Button("＋ 绑定新号") { showBind = true }.font(.system(size: 12)).foregroundColor(theme.blue)
                        }
                        if store.data.boundAccounts.isEmpty {
                            Text("暂未绑定账号").font(.system(size: 12)).foregroundColor(theme.text3).padding(.vertical, 8)
                        } else {
                            ForEach(store.data.boundAccounts) { acc in
                                HStack {
                                    NavigationLink(value: AppNavDest.player(acc.accountId)) {
                                        HStack(spacing: 10) {
                                            AvatarBadgeView(text: acc.alias, size: 36, theme: theme)
                                            VStack(alignment: .leading, spacing: 2) {
                                                HStack(spacing: 6) {
                                                    Text("ID \(acc.accountId)").font(.system(size: 13, weight: .semibold)).foregroundColor(theme.text1)
                                                    ArcoTagView(text: acc.alias, tone: acc.isPrimary ? "blue" : "gray", theme: theme)
                                                }
                                                Text(acc.manualMmr.map { "手动天梯分 \($0)" } ?? "点击查看详情").font(.system(size: 11)).foregroundColor(theme.text3)
                                            }
                                        }
                                    }
                                    Spacer()
                                    if !acc.isPrimary {
                                        Button("设主号") { store.setPrimary(accountId: acc.accountId) }
                                            .font(.system(size: 11)).foregroundColor(theme.blue)
                                    }
                                    Button("解绑") { store.unbindAccount(accountId: acc.accountId) }
                                        .font(.system(size: 11)).foregroundColor(theme.red).padding(.leading, 6)
                                }
                                .padding(.vertical, 6)
                                Divider()
                            }
                        }
                    }

                    ArcoCard(theme: theme) {
                        NavigationLink(value: AppNavDest.aiSettings) {
                            menuRow("✦ AI 教练模型设置（DeepSeek / 智谱）", aiProfile.apiKey.isEmpty ? "未配置 Key ›" : "\(aiProfile.model) · 已配置 ›")
                        }
                        Divider()
                        NavigationLink(value: AppNavDest.social("FRIEND")) { menuRow("好友 / 关注 / 历史队友", "好友\(friendsCount) · 关注\(followsCount) ›") }
                        Divider()
                        NavigationLink(value: AppNavDest.blacklist) { menuRow("避坑黑名单管理", "\(blackCount) 人 ›") }
                        Divider()
                        Button(action: { showRank = true }) { menuRow("天梯段位分数对照表", "查看 ›") }
                        Divider()
                        Button(action: {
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
                        }) {
                            menuRow("检查应用更新", checkingUpdate ? "检查中..." : (updateStatus.isEmpty ? "当前 v\(UpdateChecker.currentAppVersion) ›" : updateStatus))
                        }
                    }

                    // 数据备份与恢复：四端共用的 JSON 格式，可以和 Android / 网页 / 小程序互相导入
                    ArcoCard(theme: theme) {
                        HStack {
                            Text("数据备份与恢复").font(.system(size: 14, weight: .semibold)).foregroundColor(theme.text1)
                            Spacer()
                            Text("\(store.data.boundAccounts.count) 个账号 · \(store.data.relations.count) 条关系")
                                .font(.system(size: 11)).foregroundColor(theme.text3)
                        }
                        Text("把已绑定账号、好友 / 关注 / 黑名单导出成一个 JSON 文件，换设备后导入即可恢复（与现有数据合并，不会覆盖）。备份不含 AI 的 API Key，iOS / Android / 网页 / 小程序之间可以互相导入。")
                            .font(.system(size: 12)).foregroundColor(theme.text3)
                        HStack(spacing: 8) {
                            if let url = backupUrl {
                                ShareLink(item: url) {
                                    Text("导出备份")
                                        .font(.system(size: 12, weight: .semibold))
                                        .foregroundColor(theme.blue)
                                        .frame(maxWidth: .infinity)
                                        .padding(.vertical, 7)
                                        .overlay(RoundedRectangle(cornerRadius: 6).stroke(theme.blue, lineWidth: 1))
                                }
                            }
                            Button("导入备份") { showImporter = true }
                                .font(.system(size: 12, weight: .medium))
                                .foregroundColor(.white)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 7)
                                .background(theme.blue)
                                .cornerRadius(6)
                        }
                        if !importStatus.isEmpty {
                            Text(importStatus).font(.system(size: 12)).foregroundColor(theme.text2)
                        }
                    }
                }
                .padding(12)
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
                }
            }
            .sheet(isPresented: $showBind) {
                BindAccountSheet(defaultAlias: store.data.boundAccounts.isEmpty ? "主号" : "小号") { id, alias in
                    store.bindAccount(accountId: id, alias: alias)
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
            .task { prepareBackup() }
            .onChange(of: store.data) { _ in prepareBackup() }
        }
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

    private func statBox(_ lbl: String, _ val: String, _ color: Color) -> some View {
        VStack(spacing: 3) {
            Text(lbl).font(.system(size: 11)).foregroundColor(theme.text3)
            Text(val).font(.system(size: 15, weight: .bold)).foregroundColor(color)
        }.frame(maxWidth: .infinity)
    }

    private func menuRow(_ title: String, _ trail: String) -> some View {
        HStack {
            Text(title).font(.system(size: 13)).foregroundColor(theme.text1)
            Spacer()
            Text(trail).font(.system(size: 12)).foregroundColor(theme.text3)
        }.padding(.vertical, 6)
    }
}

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
            VStack(spacing: 10) {
                ArcoCard(theme: theme) {
                    HStack {
                        Text("\(type == "FRIEND" ? "好友列表" : "避坑黑名单") (\(list.count))")
                            .font(.system(size: 14, weight: .semibold)).foregroundColor(theme.text1)
                        Spacer()
                        Button(type == "FRIEND" ? "＋ 添加好友 ID" : "＋ 记一笔") { showAdd = true }
                            .font(.system(size: 12, weight: .semibold)).foregroundColor(theme.blue)
                    }
                    if list.isEmpty {
                        Text("暂无记录，所有数据均保存在本机").font(.system(size: 12)).foregroundColor(theme.text3).padding(.vertical, 16)
                    } else {
                        ForEach(list) { r in
                            HStack {
                                NavigationLink(value: AppNavDest.player(r.item.accountId)) {
                                    HStack(spacing: 10) {
                                        AvatarBadgeView(text: r.personaName, size: 36, circle: true, theme: theme)
                                        VStack(alignment: .leading, spacing: 2) {
                                            HStack(spacing: 6) {
                                                Text(r.personaName).font(.system(size: 13, weight: .semibold)).foregroundColor(theme.text1)
                                                ArcoTagView(text: type == "BLACKLIST" ? "避坑" : r.rankShort, tone: type == "BLACKLIST" ? "red" : r.rankTag, theme: theme)
                                            }
                                            Text(r.item.remark.isEmpty ? "ID \(r.item.accountId)" : r.item.remark)
                                                .font(.system(size: 11)).foregroundColor(theme.text3)
                                        }
                                    }
                                }
                                Spacer()
                                Button("移除") {
                                    store.removeRelation(accountId: r.item.accountId, type: type)
                                    Task { await reload() }
                                }
                                .font(.system(size: 12)).foregroundColor(theme.red)
                            }
                            .padding(.vertical, 6)
                            Divider()
                        }
                    }
                }
            }
            .padding(12)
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

struct EditMmrSheet: View {
    @Environment(\.dismiss) var dismiss
    let initialMmr: Int?
    let onSave: (Int) -> Void

    @State private var text = ""

    var body: some View {
        NavigationStack {
            Form {
                TextField("输入当前天梯分（如 5325）", text: $text)
                    .keyboardType(.numberPad)
            }
            .navigationTitle("手动记录天梯分")
            .navigationBarTitleDisplayMode(.inline)
            .onAppear { text = initialMmr.map(String.init) ?? "" }
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") {
                        if let val = Int(text.trimmingCharacters(in: .whitespaces)) {
                            onSave(val)
                            dismiss()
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
            VStack(spacing: 10) {
                if !statusMsg.isEmpty {
                    Text(statusMsg)
                        .font(.system(size: 12, weight: .medium))
                        .foregroundColor(statusIsErr ? theme.red : theme.green)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(10)
                        .background(statusIsErr ? theme.redBg : theme.greenBg)
                        .cornerRadius(8)
                }

                ArcoCard(theme: theme) {
                    Text("当前默认 AI 教练引擎").font(.system(size: 14, weight: .semibold)).foregroundColor(theme.text1)
                    Text("参考 ReadCraft 双模型配置，所有 API Key 仅保存在本机").font(.system(size: 11)).foregroundColor(theme.text3)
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
                            Text("默认 deepseek-chat，可改填 deepseek-reasoner").font(.system(size: 11)).foregroundColor(theme.text3)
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
                            Text("默认 Coding Plan 通道，可一键切换标准端点").font(.system(size: 11)).foregroundColor(theme.text3)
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
                    statusMsg = "全部 AI 模型与数据源配置已保存到本机 ✓"
                }) {
                    Text("保存全部配置")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundColor(.white)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 11)
                        .background(theme.blue)
                        .cornerRadius(8)
                }
            }
            .padding(12)
        }
        .background(theme.canvas)
        .navigationTitle("AI 模型与数据源设置")
        .navigationBarTitleDisplayMode(.inline)
        .onAppear { draft = store.data.settings }
    }

    private func testBtn(_ provider: String) -> some View {
        Button(testingProvider == provider ? "测速中..." : "⚡ 测速") {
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
        .font(.system(size: 11, weight: .semibold))
        .foregroundColor(theme.blue)
        .padding(.horizontal, 10).padding(.vertical, 5)
        .background(theme.blueBg).cornerRadius(6)
    }

    private func endpointBtn(_ label: String, action: @escaping () -> Void) -> some View {
        Button(label, action: action)
            .font(.system(size: 11))
            .foregroundColor(theme.text2)
            .padding(.horizontal, 8).padding(.vertical, 4)
            .background(theme.fill2).cornerRadius(5)
    }

    private func labeledField(_ label: String, text: Binding<String>) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(label).font(.system(size: 11)).foregroundColor(theme.text3)
            TextField(label, text: text)
                .autocapitalization(.none)
                .disableAutocorrection(true)
                .font(.system(size: 13))
                .padding(8)
                .background(theme.fill1)
                .cornerRadius(6)
                .overlay(RoundedRectangle(cornerRadius: 6).stroke(theme.border, lineWidth: 1))
        }
    }

    private func labeledSecure(_ label: String, text: Binding<String>) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(label).font(.system(size: 11)).foregroundColor(theme.text3)
            SecureField(label, text: text)
                .autocapitalization(.none)
                .disableAutocorrection(true)
                .font(.system(size: 13))
                .padding(8)
                .background(theme.fill1)
                .cornerRadius(6)
                .overlay(RoundedRectangle(cornerRadius: 6).stroke(theme.border, lineWidth: 1))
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
            VStack(spacing: 10) {
                ArcoCard(theme: theme) {
                    Picker("社交关系", selection: $tab) {
                        Text("好友 (\(friends.count))").tag("FRIEND")
                        Text("关注 (\(follows.count))").tag("FOLLOW")
                        Text("队友 (\(peers.count))").tag("PEERS")
                    }
                    .pickerStyle(.segmented)
                }

                ArcoCard(theme: theme) {
                    if tab == "FRIEND" {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text("亲友 / 固定开黑好友").font(.system(size: 14, weight: .semibold)).foregroundColor(theme.text1)
                                Text("查看档案时自动统计与主号的同队开黑胜率").font(.system(size: 11)).foregroundColor(theme.text3)
                            }
                            Spacer()
                            Button("＋ 添加") { addType = "FRIEND" }.font(.system(size: 12, weight: .semibold)).foregroundColor(theme.blue)
                        }
                        if friends.isEmpty {
                            Text("暂未添加好友，可点右上角输入 ID 或从「队友」一键添加").font(.system(size: 12)).foregroundColor(theme.text3).padding(.vertical, 12)
                        } else {
                            ForEach(friends) { r in relationRow(r, type: "FRIEND") }
                        }
                    } else if tab == "FOLLOW" {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text("关注的选手 / 主播 / 高手").font(.system(size: 14, weight: .semibold)).foregroundColor(theme.text1)
                                Text("区分于好友，专门追踪大神与职业选手动态").font(.system(size: 11)).foregroundColor(theme.text3)
                            }
                            Spacer()
                            Button("＋ 关注") { addType = "FOLLOW" }.font(.system(size: 12, weight: .semibold)).foregroundColor(theme.blue)
                        }
                        if follows.isEmpty {
                            Text("暂无关注对象，进入任意玩家主页可一键关注").font(.system(size: 12)).foregroundColor(theme.text3).padding(.vertical, 12)
                        } else {
                            ForEach(follows) { r in relationRow(r, type: "FOLLOW") }
                        }
                    } else {
                        Text("历史同场队友（自动同步主号 OpenDota 记录）").font(.system(size: 14, weight: .semibold)).foregroundColor(theme.text1)
                        if store.data.boundAccounts.isEmpty {
                            Text("请先绑定主号 Dota 2 ID 即可自动分析历史队友").font(.system(size: 12)).foregroundColor(theme.text3).padding(.vertical, 12)
                        } else if loadingPeers {
                            HStack { Spacer(); ProgressView().padding(.vertical, 16); Spacer() }
                        } else if peers.isEmpty {
                            Text("暂无公开同场队友记录").font(.system(size: 12)).foregroundColor(theme.text3).padding(.vertical, 12)
                        } else {
                            let fIds = Set(friends.map(\.item.accountId))
                            let flIds = Set(follows.map(\.item.accountId))
                            ForEach(peers) { pr in
                                HStack {
                                    NavigationLink(value: AppNavDest.player(pr.accountId)) {
                                        HStack(spacing: 10) {
                                            AvatarBadgeView(text: pr.personaName, size: 36, circle: true, theme: theme)
                                            VStack(alignment: .leading, spacing: 2) {
                                                Text(pr.personaName).font(.system(size: 13, weight: .semibold)).foregroundColor(theme.text1)
                                                let ag = pr.againstGames > 0 ? " · 对手 \(pr.againstGames)局(\(DotaMeta.fmtPct(pr.againstWinRate)))" : ""
                                                Text("同队 \(pr.withGames)局 (\(DotaMeta.fmtPct(pr.winRate)))\(ag)").font(.system(size: 11)).foregroundColor(theme.text3)
                                            }
                                        }
                                    }
                                    Spacer()
                                    if !fIds.contains(pr.accountId) {
                                        Button("＋好友") {
                                            store.upsertRelation(accountId: pr.accountId, type: "FRIEND", remark: pr.personaName, tag: "好友")
                                            Task { await reload() }
                                        }.font(.system(size: 11, weight: .semibold)).foregroundColor(theme.green)
                                    } else {
                                        ArcoTagView(text: "好友", tone: "green", theme: theme)
                                    }
                                    if !flIds.contains(pr.accountId) {
                                        Button("＋关注") {
                                            store.upsertRelation(accountId: pr.accountId, type: "FOLLOW", remark: pr.personaName, tag: "关注")
                                            Task { await reload() }
                                        }.font(.system(size: 11)).foregroundColor(theme.blue).padding(.leading, 4)
                                    }
                                }
                                .padding(.vertical, 6)
                                Divider()
                            }
                        }
                    }
                }
            }
            .padding(12)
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
            HStack {
                NavigationLink(value: AppNavDest.player(r.item.accountId)) {
                    HStack(spacing: 10) {
                        AvatarBadgeView(text: r.personaName, size: 36, circle: true, theme: theme)
                        VStack(alignment: .leading, spacing: 2) {
                            HStack(spacing: 6) {
                                Text(r.personaName).font(.system(size: 13, weight: .semibold)).foregroundColor(theme.text1)
                                ArcoTagView(text: r.rankShort, tone: r.rankTag, theme: theme)
                                if type == "FOLLOW" { ArcoTagView(text: "关注", tone: "purple", theme: theme) }
                            }
                            Text(r.item.remark.isEmpty ? "ID \(r.item.accountId)" : r.item.remark).font(.system(size: 11)).foregroundColor(theme.text3)
                        }
                    }
                }
                Spacer()
                Button("移除") {
                    store.removeRelation(accountId: r.item.accountId, type: type)
                    Task { await reload() }
                }.font(.system(size: 12)).foregroundColor(theme.red)
            }
            .padding(.vertical, 6)
            Divider()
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
                        .cornerRadius(8)

                    if !release.ipaUrl.isEmpty,
                       let enc = release.ipaUrl.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed),
                       let trollUrl = URL(string: "apple-magnifier://install?url=\(enc)") {
                        Button(action: { openURL(trollUrl) }) {
                            Text("TrollStore 一键安装")
                                .font(.system(size: 14, weight: .semibold))
                                .foregroundColor(.white)
                                .frame(maxWidth: .infinity).padding(.vertical, 11)
                                .background(theme.blue).cornerRadius(8)
                        }
                    }

                    Button(action: {
                        if let u = URL(string: release.ipaUrl.isEmpty ? release.releaseUrl : release.ipaUrl) {
                            openURL(u)
                        }
                    }) {
                        Text("浏览器下载新版 IPA（自签覆盖保留数据）")
                            .font(.system(size: 13, weight: .medium))
                            .foregroundColor(theme.text1)
                            .frame(maxWidth: .infinity).padding(.vertical, 10)
                            .background(theme.fill2).cornerRadius(8)
                    }

                    Button(action: {
                        UIPasteboard.general.string = release.altStoreSourceUrl
                        copiedAltStore = true
                    }) {
                        Text(copiedAltStore ? "已复制 AltStore / SideStore 软件源链接 ✓" : "复制 AltStore / SideStore 订阅源链接")
                            .font(.system(size: 12))
                            .foregroundColor(theme.blue)
                            .frame(maxWidth: .infinity).padding(.vertical, 8)
                    }
                }
                .padding(16)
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
