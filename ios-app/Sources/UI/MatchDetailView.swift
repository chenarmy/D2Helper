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
    private var hasAiKey: Bool { !aiProfile.apiKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
    // 我的主号的历史队友：战报里用来标出"与我同队 N 场"。接口结果客户端有缓存，通常不会再发请求
    @State private var primaryPeers: [PeerStatItem] = []
    // 点了一下评分：弹出"评分怎么算的"的说明（这一下不进入玩家主页）
    @State private var showRatingHelp = false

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
            VStack(spacing: 12) {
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
                        loadingSkeleton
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

                    scoreCard(d)

                    // BP 阵容：每队 5 列，先摆选用的英雄，禁用的接在后面（变灰并划一道斜线）
                    if !d.draft.isEmpty {
                        bpCard(d)
                    }

                    // AI 复盘：没配置密钥时不显示空卡（入口在"我的"里）
                    if hasAiKey {
                        AiAnalysisCardView(
                            title: "AI 复盘",
                            buttonText: "复盘本局",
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
                    }

                    // 数据维度切换
                    ArcoSegmented(
                        options: [("overview", "出装"), ("combat", "输出"), ("economy", "经济")],
                        selected: viewTab,
                        theme: theme
                    ) { viewTab = $0 }

                    teamCard(title: "天辉", winner: d.radiantWin, isRad: true, players: d.radiant, scale: scale)
                    teamCard(title: "夜魇", winner: !d.radiantWin, isRad: false, players: d.dire, scale: scale)
                }
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 12)
        }
        .background(theme.canvas)
        .navigationTitle("对局战报")
        .navigationBarTitleDisplayMode(.inline)
        .refreshable { await refreshAll() }
        .navigationDestination(isPresented: $showAiSettings) {
            AiSettingsView(aiClient: aiClient)
        }
        // 点了某一行的评分：说明怎么算的（整页的评分共用这一个弹窗）
        .alert("评分怎么算的", isPresented: $showRatingHelp) {
            Button("知道了", role: .cancel) {}
        } message: {
            Text("以同英雄玩家的数据百分位为主（经济、经验、击杀、助攻、补刀、输出、推塔），再加上 KDA 和胜负综合得出，满分 9.9。没有百分位数据的对局只看 KDA 和参战率。")
        }
        .task {
            aiResult = savedAnalysis?.text
            await loadPeers()
            await load(force: false)
        }
    }

    private var loadingSkeleton: some View {
        VStack(spacing: 12) {
            ArcoCard(theme: theme, spacing: 8) {
                SkeletonLine(theme: theme, width: 96)
                Spacer().frame(height: 4)
                HStack {
                    SkeletonLine(theme: theme, width: 72, height: 30)
                    Spacer()
                    SkeletonLine(theme: theme, width: 72, height: 30)
                }
                Skeleton(theme: theme, radius: 5).frame(height: 10)
                Skeleton(theme: theme, radius: 5).frame(height: 10)
            }
            ForEach(0..<3, id: \.self) { _ in
                ArcoCard(theme: theme, spacing: 0) {
                    HStack(spacing: 12) {
                        Skeleton(theme: theme, radius: 8).frame(width: 64, height: 36)
                        VStack(alignment: .leading, spacing: 6) {
                            SkeletonLine(theme: theme, width: 110)
                            SkeletonLine(theme: theme, width: 190)
                        }
                        Spacer(minLength: 0)
                    }
                }
            }
        }
    }

    // MARK: - 比分卡

    /// 比分：一行五格左右镜像——队名和胜负标在外侧，两个数字各占等宽一格居中，时长在正中
    private func scoreCard(_ d: MatchDetail) -> some View {
        ArcoCard(theme: theme, spacing: 0) {
            VStack(spacing: 0) {
                HStack(spacing: 6) {
                    ArcoTagView(text: d.mode, tone: "gray", theme: theme)
                    // "xx前"按当前时间现算，数据来自缓存时也不会显示过期的文字
                    ArcoTagView(text: DotaMeta.whenText(d.startTime, fallback: d.ago), tone: "gray", theme: theme)
                }
                .frame(maxWidth: .infinity)

                Spacer().frame(height: 12)
                HStack(spacing: 4) {
                    scoreSide(name: "天辉", won: d.radiantWin, tagOnRight: false)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    Text("\(d.radiantScore)")
                        .font(.system(size: 32, weight: .heavy))
                        .monospacedDigit()
                        .foregroundColor(theme.textGreen)
                        .lineLimit(1)
                        .minimumScaleFactor(0.6)
                        .frame(maxWidth: .infinity)
                    Text(d.duration)
                        .font(.system(size: 12, weight: .semibold))
                        .monospacedDigit()
                        .foregroundColor(theme.text3)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 4)
                        .background(theme.fill2)
                        .clipShape(Capsule())
                        .lineLimit(1)
                    Text("\(d.direScore)")
                        .font(.system(size: 32, weight: .heavy))
                        .monospacedDigit()
                        .foregroundColor(theme.textRed)
                        .lineLimit(1)
                        .minimumScaleFactor(0.6)
                        .frame(maxWidth: .infinity)
                    scoreSide(name: "夜魇", won: !d.radiantWin, tagOnRight: true)
                        .frame(maxWidth: .infinity, alignment: .trailing)
                }

                Spacer().frame(height: 14)
                RowDivider(theme: theme)
                Spacer().frame(height: 10)
                teamCompareStrip("经济", d.radiantNetWorth, d.direNetWorth)
                Spacer().frame(height: 8)
                teamCompareStrip("英雄伤害", d.radiantHeroDamage, d.direHeroDamage)
                Spacer().frame(height: 8)
                teamCompareStrip("建筑伤害", d.radiantTowerDamage, d.direTowerDamage)

                Button(action: {
                    UIPasteboard.general.string = d.matchId
                    copied = true
                }) {
                    Text(copied ? "已复制对局编号" : "对局编号 \(d.matchId)")
                        .font(.system(size: 12))
                        .foregroundColor(theme.text3)
                        .padding(.vertical, 6)
                }
                .buttonStyle(.plain)
            }
        }
    }

    private func scoreSide(name: String, won: Bool, tagOnRight: Bool) -> some View {
        let tag = ArcoTagView(text: won ? "胜" : "负", tone: won ? "green" : "red", theme: theme)
        return HStack(spacing: 6) {
            if !tagOnRight { tag }
            Text(name).font(.system(size: 13, weight: .semibold)).foregroundColor(theme.text2).lineLimit(1)
            if tagOnRight { tag }
        }
    }

    private func teamCompareStrip(_ label: String, _ rad: Int, _ dire: Int) -> some View {
        VStack(spacing: 4) {
            HStack {
                Text(fmtK(rad)).font(.system(size: 13, weight: .bold)).foregroundColor(theme.textGreen)
                Spacer()
                Text(label).font(.system(size: 12)).foregroundColor(theme.text3)
                Spacer()
                Text(fmtK(dire)).font(.system(size: 13, weight: .bold)).foregroundColor(theme.textRed)
            }
            SplitWinBarView(win: rad, lose: dire, theme: theme)
        }
    }

    // MARK: - BP 阵容

    private func bpCard(_ d: MatchDetail) -> some View {
        ArcoCard(theme: theme, spacing: 0) {
            HStack(alignment: .firstTextBaseline) {
                Text("BP 阵容").font(.system(size: 16, weight: .bold)).foregroundColor(theme.text1)
                Spacer()
                Text("上排选用 · 下排禁用").font(.system(size: 12)).foregroundColor(theme.text3)
            }
            Spacer().frame(height: 10)
            draftRow(side: "天辉", entries: d.draft.filter { $0.radiant }, color: theme.textGreen)
            Spacer().frame(height: 8)
            draftRow(side: "夜魇", entries: d.draft.filter { !$0.radiant }, color: theme.textRed)
        }
    }

    /// BP 里一方的英雄：选用的在前、禁用的在后，每行 5 格对齐
    private func draftRow(side: String, entries: [DraftEntry], color: Color) -> some View {
        if entries.isEmpty { return AnyView(EmptyView()) }
        let ordered = entries.sorted { a, b in
            if a.isPick != b.isPick { return a.isPick }
            return a.order < b.order
        }
        let rows: [[DraftEntry]] = stride(from: 0, to: ordered.count, by: 5).map { start in
            Array(ordered[start..<min(start + 5, ordered.count)])
        }
        return AnyView(HStack(alignment: .top, spacing: 8) {
            Text(side)
                .font(.system(size: 12, weight: .semibold))
                .foregroundColor(color)
                .frame(width: 30, alignment: .leading)
                .padding(.top, 6)
            VStack(spacing: 5) {
                ForEach(rows.indices, id: \.self) { r in
                    HStack(spacing: 5) {
                        ForEach(rows[r]) { e in
                            draftTile(e).frame(maxWidth: .infinity)
                        }
                        if rows[r].count < 5 {
                            ForEach(0..<(5 - rows[r].count), id: \.self) { _ in
                                Color.clear
                                    .aspectRatio(16.0 / 9.0, contentMode: .fit)
                                    .frame(maxWidth: .infinity)
                            }
                        }
                    }
                }
            }
        })
    }

    /// BP 里的一格：16:9 的英雄图；禁用的变灰并划一道斜线
    private func draftTile(_ e: DraftEntry) -> some View {
        ZStack {
            theme.fill2
            if !e.heroIconUrl.isEmpty {
                GeometryReader { geo in
                    CachedAsyncImage(url: URL(string: e.heroIconUrl)) { phase in
                        if case .success(let img) = phase {
                            img.resizable()
                                .scaledToFill()
                                .frame(width: geo.size.width, height: geo.size.height, alignment: .top)
                                .clipped()
                        }
                    }
                }
                .saturation(e.isPick ? 1 : 0)
                .opacity(e.isPick ? 1 : 0.55)
            } else {
                Text(e.heroShort).font(.system(size: 12, weight: .bold)).foregroundColor(.white).lineLimit(1)
            }
            if !e.isPick {
                GeometryReader { geo in
                    Path { p in
                        p.move(to: CGPoint(x: 0, y: 0))
                        p.addLine(to: CGPoint(x: geo.size.width, y: geo.size.height))
                    }
                    .stroke(Color.white.opacity(0.85), lineWidth: 2)
                }
            }
        }
        .aspectRatio(16.0 / 9.0, contentMode: .fit)
        .clipShape(RoundedRectangle(cornerRadius: 7))
        .overlay(RoundedRectangle(cornerRadius: 7).stroke(e.isPick ? Color.clear : theme.border, lineWidth: 1))
    }

    // MARK: - 数据

    private func fmtK(_ v: Int) -> String {
        "\(DotaMeta.fmt1(Double(v) / 1000.0))k"
    }

    /// 某项数据占本场最大值的比例（0~1）
    private func ratio(_ v: Int, _ maxV: Int) -> CGFloat {
        CGFloat(max(0, v)) / CGFloat(maxV)
    }

    private func teamCard(title: String, winner: Bool, isRad: Bool, players: [MatchPlayerDetail], scale: Scale) -> some View {
        ArcoCard(theme: theme, spacing: 0) {
            HStack(spacing: 8) {
                Circle().fill(isRad ? theme.green : theme.red).frame(width: 8, height: 8)
                Text(title).font(.system(size: 15, weight: .bold)).foregroundColor(isRad ? theme.textGreen : theme.textRed)
                Spacer()
                Text(winner ? "胜利" : "失败").font(.system(size: 12, weight: .semibold)).foregroundColor(theme.text3)
            }
            Spacer().frame(height: 8)
            ForEach(Array(players.enumerated()), id: \.element.id) { idx, p in
                // 这一名所在的队伍赢了还是输了：评分要用到胜负
                playerBlock(p, isRad: isRad, win: winner, scale: scale)
                if idx < players.count - 1 {
                    RowDivider(theme: theme)
                }
            }
        }
    }

    /// 玩家名字旁的关系标记：避坑 / 好友 / 关注，以及和我的主号同队过多少场
    private func relationTags(_ p: MatchPlayerDetail) -> [(String, String)] {
        guard let accId = p.accountId else { return [] }
        var tags: [(String, String)] = []
        if store.data.relations.contains(where: { $0.accountId == accId && $0.type == "BLACKLIST" }) { tags.append(("避坑", "red")) }
        if store.data.relations.contains(where: { $0.accountId == accId && $0.type == "FRIEND" }) { tags.append(("好友", "green")) }
        if store.data.relations.contains(where: { $0.accountId == accId && $0.type == "FOLLOW" }) { tags.append(("关注", "purple")) }
        if let peer = primaryPeers.first(where: { $0.accountId == accId }), peer.withGames > 0 {
            tags.append(("与我同队 \(peer.withGames) 场", "blue"))
        }
        return tags
    }

    /// 同英雄对比：OpenDota 的百分位换算成"前 x%"（见 BenchSentence）
    private func benchmarkParts(_ bench: [String: Int]) -> [(String, Int)] {
        let labels = [("gold_per_min", "经济"), ("hero_damage_per_min", "输出"), ("last_hits_per_min", "补刀"), ("xp_per_min", "经验")]
        return labels.compactMap { key, label in
            bench[key].map { (label, ProSceneBuilder.topPct($0)) }
        }
    }

    /// 两列的数据条
    private func statGrid(_ stats: [(String, String, CGFloat, Color)]) -> some View {
        LazyVGrid(columns: [GridItem(.flexible(), spacing: 8), GridItem(.flexible(), spacing: 8)], spacing: 8) {
            ForEach(Array(stats.enumerated()), id: \.offset) { _, s in
                StatBarView(label: s.0, value: s.1, fraction: s.2, color: s.3, theme: theme)
            }
        }
    }

    /// "输出"页签的数据条。OpenDota 对新对局不再提供承伤数据：没有就不显示这一项。颜色统一用队伍色
    private func combatStats(_ p: MatchPlayerDetail, scale: Scale, teamColor: Color) -> [(String, String, CGFloat, Color)] {
        var stats: [(String, String, CGFloat, Color)] = [
            ("英雄伤害", fmtK(p.heroDamage), ratio(p.heroDamage, scale.damage), teamColor),
            ("建筑伤害", fmtK(p.towerDamage), ratio(p.towerDamage, scale.tower), teamColor),
            ("治疗队友", fmtK(p.heroHealing), ratio(p.heroHealing, scale.healing), teamColor),
            ("真假眼", "\(p.senPlaced) / \(p.obsPlaced)", ratio(p.obsPlaced + p.senPlaced, scale.wards), teamColor)
        ]
        if let taken = p.damageTaken {
            stats.append(("承受伤害", fmtK(taken), ratio(taken, scale.taken), teamColor))
        }
        return stats
    }

    /// "经济"页签的数据条
    private func economyStats(_ p: MatchPlayerDetail, scale: Scale, teamColor: Color) -> [(String, String, CGFloat, Color)] {
        [
            ("总经济", fmtK(p.netWorth), ratio(p.netWorth, scale.net), teamColor),
            ("每分钟经济", "\(p.gpm)", ratio(p.gpm, scale.gpm), teamColor),
            ("每分钟经验", "\(p.xpm)", ratio(p.xpm, scale.xpm), teamColor),
            ("正补 / 反补", "\(p.lastHits) / \(p.denies)", ratio(p.lastHits, scale.lastHits), teamColor)
        ]
    }

    /// 一位玩家：名字、评分和 KDA、出装，其余数据都用横条 / 一句话表示，不写成行的文字。
    /// win：这名玩家所在的队伍是否赢了（评分要用到胜负）
    private func playerBlock(_ p: MatchPlayerDetail, isRad: Bool, win: Bool, scale: Scale) -> some View {
        let teamColor = isRad ? theme.green : theme.red
        let tags = relationTags(p)
        let bench = benchmarkParts(p.benchmarks)
        return VStack(alignment: .leading, spacing: 10) {
            // 名字 → 玩家主页；英雄图 / 英雄名 → 英雄资料；评分那一行只弹评分说明（playerHeader 里各自是一个跳转）
            playerHeader(p, tags: tags, win: win)

            if viewTab == "overview" {
                // 点装备图标打开物品资料（图标上不写文字，想知道是什么点一下即可）
                ItemBuildRowView(
                    items: p.items, theme: theme, backpack: p.backpack, neutral: p.neutralItem,
                    link: { AppNavDest.item($0.id) }
                )
                HStack(spacing: 10) {
                    StatBarView(label: "输出", value: fmtK(p.heroDamage), fraction: ratio(p.heroDamage, scale.damage), color: teamColor, theme: theme)
                        .frame(maxWidth: .infinity)
                    StatBarView(label: "经济", value: fmtK(p.netWorth), fraction: ratio(p.netWorth, scale.net), color: teamColor, theme: theme)
                        .frame(maxWidth: .infinity)
                    StatBarView(label: "参战", value: DotaMeta.fmtPct(p.killParticipation), fraction: CGFloat(p.killParticipation) / 100, color: teamColor, theme: theme)
                        .frame(maxWidth: .infinity)
                }
                if !bench.isEmpty {
                    BenchSentence(columns: bench, theme: theme)
                }
            } else if viewTab == "combat" {
                statGrid(combatStats(p, scale: scale, teamColor: teamColor))
            } else {
                statGrid(economyStats(p, scale: scale, teamColor: teamColor))
            }
        }
        .padding(.vertical, 12)
    }

    /// 玩家一行：英雄图（进英雄资料）、名字（进玩家主页）和标记；第二行是英雄名（进英雄资料）· 段位徽章 · 等级 · 开黑 / 关系标签，
    /// 放不下时折到下一行；右边是 KDA 与这一局的评分
    private func playerHeader(_ p: MatchPlayerDetail, tags: [(String, String)], win: Bool) -> some View {
        // 这一局的评分（满分 9.9）：在界面里现算，不存进数据模型
        let rated = DotaMeta.ratePerformance(
            kills: p.kills, deaths: p.deaths, assists: p.assists,
            benchmarks: p.benchmarks, killParticipation: p.killParticipation, win: win
        )
        var scoreText = "--"
        var scoreColor = theme.text4
        if let r = rated {
            scoreText = DotaMeta.fmt1(r.rating)
            scoreColor = ratingColor(r.tier)
        }
        let hasRank = !p.rankShort.isEmpty
        return HStack(spacing: 8) {
            // 英雄图 → 英雄资料
            NavigationLink(value: AppNavDest.hero(p.heroId)) {
                HeroTileView(short: p.heroShort, colorHex: p.heroColorHex, iconUrl: p.heroIconUrl)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 6) {
                    // 玩家名 → 玩家主页（匿名玩家没有主页）
                    if p.isPublic, let accId = p.accountId {
                        NavigationLink(value: AppNavDest.player(accId)) {
                            Text(p.name)
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundColor(theme.text1)
                                .lineLimit(1)
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                    } else {
                        Text(p.name)
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundColor(theme.text3)
                            .lineLimit(1)
                    }
                    if !p.isPublic { ArcoTagView(text: "匿名", tone: "gray", theme: theme) }
                    ForEach(p.badges, id: \.self) { b in
                        ArcoTagView(text: b, tone: badgeTone(b), theme: theme)
                    }
                }
                // 英雄、段位、等级、开黑分组、与我的关系：看战报时一眼认出熟人。
                // 自动换行：窄屏上带着开黑 / 关系标签放不下时折到第二行，不截成"L…"
                FlowLayout(spacing: 4, lineSpacing: 3) {
                    // 英雄名 → 英雄资料（点状下划线标出可点）
                    NavigationLink(value: AppNavDest.hero(p.heroId)) {
                        Text(p.heroName)
                            .font(.system(size: 12))
                            .foregroundColor(theme.text3)
                            .underline(true, color: theme.text4)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    if hasRank {
                        Text("·").font(.system(size: 12)).foregroundColor(theme.text3)
                        // 小徽章 + 段位名
                        RankMedalRow(rankTier: p.rankTier, leaderboardRank: nil, text: p.rankShort, size: 14, color: theme.text3, theme: theme)
                    }
                    Text("· Lv.\(p.level)")
                        .font(.system(size: 12))
                        .foregroundColor(theme.text3)
                    if p.partySize > 1 { ArcoTagView(text: "开黑 \(p.partySize)", tone: "orange", theme: theme) }
                    ForEach(Array(tags.enumerated()), id: \.offset) { _, tag in
                        ArcoTagView(text: tag.0, tone: tag.1, theme: theme)
                    }
                }
            }
            Spacer(minLength: 4)
            VStack(alignment: .trailing, spacing: 2) {
                Text("\(p.kills) / \(p.deaths) / \(p.assists)").font(.system(size: 15, weight: .bold)).monospacedDigit().foregroundColor(theme.text1).lineLimit(1)
                // 第二行：这一局的评分 + "评分"两个字，首行基线对齐。15pt 的文字本身有 18pt 高，
                // 压到 14pt（和原来 "Lv.x" 那一行差不多高），这一列不会变高
                HStack(alignment: .firstTextBaseline, spacing: 4) {
                    Text(scoreText).font(.system(size: 15, weight: .bold)).monospacedDigit().foregroundColor(scoreColor).lineLimit(1)
                    Text("评分").font(.system(size: 11)).foregroundColor(theme.text3).lineLimit(1)
                }
                .frame(height: 14)
                .contentShape(Rectangle())
                // 评分这一行只有 14pt 高：点按区域向下延伸 8pt（落在这一位的下边距里，不遮别的可点内容）
                .overlay(alignment: .top) {
                    Color.clear.contentShape(Rectangle()).frame(height: 22)
                }
                // 这一块的点击优先于外层的 NavigationLink：只弹评分说明，不进入玩家主页
                .highPriorityGesture(TapGesture().onEnded { showRatingHelp = true })
            }
        }
    }

    /// 评分的颜色按档位：gold 金、green 绿、normal 常规灰、orange 橙、red 红
    private func ratingColor(_ tier: String) -> Color {
        switch tier {
        case "gold": return theme.goldText
        case "green": return theme.textGreen
        case "orange": return theme.textOrange
        case "red": return theme.textRed
        default: return theme.text2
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
