import SwiftUI

/// 英雄资料：头部（模糊的英雄原图、名字、属性 / 定位 / 难度、胜率 / 选择率 / 场次）+ 四个页签（概况 / 克制 / 攻略 / 改动）。
/// 概况跟着页面一起取；克制 / 攻略 / 改动切到时才取（改动要下十几个补丁说明，不能跟着一起下）
struct HeroDetailView: View {
    @EnvironmentObject var store: LocalStore
    let heroId: Int
    let client: OpenDotaClient

    private enum Tab: String {
        case overview, counters, builds, changes
    }

    @State private var tab: Tab = .overview
    @State private var info: HeroInfo? = nil
    @State private var loading = true
    @State private var errorMsg: String? = nil
    // 克制 / 攻略 / 改动：切到时才取
    @State private var counters: HeroCounters? = nil
    @State private var builds: HeroBuilds? = nil
    @State private var changes: HeroChanges? = nil
    @State private var tabLoading = false
    @State private var tabError: String? = nil
    // 请求令牌：快速切换页签时只让最新一次的结果决定"加载中 / 失败"状态
    @State private var tabToken = 0
    // 概况里选中的等级和技能
    @State private var level = 1
    @State private var abilityIndex = 0

    private var theme: ArcoTheme { ArcoTheme(dark: store.data.settings.darkMode) }

    /// 当前页签的数据已经有了
    private var loaded: Bool {
        switch tab {
        case .overview: return info != nil
        case .counters: return counters != nil
        case .builds: return builds != nil
        case .changes: return changes != nil
        }
    }

    var body: some View {
        ScrollView {
            VStack(spacing: 12) {
                if loading && info == nil {
                    skeleton
                } else if let err = errorMsg, info == nil {
                    ArcoCard(theme: theme) {
                        ErrorStateView(message: err, theme: theme) { Task { await loadInfo() } }
                    }
                } else if let info = info {
                    headerCard(info)
                    ArcoSegmented(
                        options: [("overview", "概况"), ("counters", "克制"), ("builds", "攻略"), ("changes", "改动")],
                        selected: tab.rawValue,
                        theme: theme
                    ) { next in
                        guard let nextTab = Tab(rawValue: next), nextTab != tab else { return }
                        tab = nextTab
                        if !loaded { Task { await loadTab() } }
                    }
                    if tab != .overview && tabLoading && !loaded {
                        ArcoCard(theme: theme) {
                            ProgressView().frame(maxWidth: .infinity).padding(.vertical, 24)
                        }
                    } else if let err = tabError, !loaded {
                        ArcoCard(theme: theme) {
                            ErrorStateView(message: err, theme: theme) { Task { await loadTab() } }
                        }
                    } else {
                        switch tab {
                        case .overview:
                            HeroOverviewTabView(info: info, level: $level, abilityIndex: $abilityIndex, theme: theme)
                        case .counters:
                            if let c = counters { HeroCountersTabView(counters: c, theme: theme) }
                        case .builds:
                            if let b = builds { HeroBuildsTabView(builds: b, theme: theme) }
                        case .changes:
                            if let ch = changes { HeroChangesTabView(changes: ch, theme: theme) }
                        }
                    }
                }
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 12)
        }
        .background(theme.canvas)
        .navigationTitle(info?.name ?? DotaMeta.getHero(heroId).name)
        .navigationBarTitleDisplayMode(.inline)
        .refreshable { await refresh() }
        .task(id: heroId) {
            level = 1
            abilityIndex = 0
            await loadInfo()
            if tab != .overview && !loaded { await loadTab() }
        }
    }

    // MARK: - 头部

    /// 英雄原图放大、模糊后铺满当背景，再从透明渐变到卡片色，上面压深色字也看得清
    private func headerCard(_ info: HeroInfo) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            ZStack(alignment: .bottom) {
                theme.fill2
                FillImage(url: info.heroIconUrl, alignment: .top)
                    .blur(radius: 18)
                    .scaleEffect(1.3)
                    .opacity(0.55)
                LinearGradient(stops: [
                    .init(color: theme.card.opacity(0), location: 0.0),
                    .init(color: theme.card.opacity(0.75), location: 0.55),
                    .init(color: theme.card, location: 1.0)
                ], startPoint: .top, endPoint: .bottom)
                VStack(alignment: .leading, spacing: 0) {
                    HStack(alignment: .top, spacing: 12) {
                        HeroTileView(short: info.short, colorHex: info.colorHex, iconUrl: info.heroIconUrl, width: 92, height: 52, cornerRadius: 8)
                            .overlay(RoundedRectangle(cornerRadius: 8).stroke(theme.card.opacity(0.8), lineWidth: 2))
                        VStack(alignment: .leading, spacing: 6) {
                            Text(info.name)
                                .font(.system(size: 22, weight: .heavy))
                                .foregroundColor(theme.text1)
                                .lineLimit(1)
                            FlowLayout(spacing: 4, lineSpacing: 4) {
                                ArcoTagView(text: "\(info.primaryAttrLabel) · \(info.attackType)", tone: "blue", theme: theme)
                                ForEach(info.roles, id: \.key) { r in
                                    // 定位等级 3 级的标橙并加 ★
                                    ArcoTagView(text: r.level >= 3 ? "\(r.label) ★" : r.label, tone: r.level >= 3 ? "orange" : "gray", theme: theme)
                                }
                                ArcoTagView(
                                    text: "难度 \(String(repeating: "●", count: info.complexity))\(String(repeating: "○", count: max(0, 3 - info.complexity)))",
                                    tone: "gray",
                                    theme: theme
                                )
                            }
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                    }
                    Spacer().frame(height: 10)
                    statsRow(info)
                }
                .padding(.horizontal, 14)
                .padding(.top, 16)
                .padding(.bottom, 12)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(theme.card)
        .clipShape(RoundedRectangle(cornerRadius: 16))
    }

    /// 胜率（≥ 50% 绿）/ 选择率 / 场次（一万以上写成 x.x万），带变化幅度
    private func statsRow(_ info: HeroInfo) -> some View {
        let st = info.stats
        let picksText = st.picks >= 10000 ? String(format: "%.1f万", Double(st.picks) / 10000.0) : "\(st.picks)"
        return HStack(spacing: 18) {
            HStack(alignment: .firstTextBaseline, spacing: 4) {
                Text(DotaMeta.fmtPct(st.winRate))
                    .font(.system(size: 15, weight: .bold))
                    .foregroundColor(st.winRate >= 50 ? theme.textGreen : theme.textRed)
                TrendText(value: st.winTrend, theme: theme)
                Text("胜率").font(.system(size: 12)).foregroundColor(theme.text3)
            }
            HStack(alignment: .firstTextBaseline, spacing: 4) {
                Text(DotaMeta.fmtPct(st.pickRate)).font(.system(size: 15, weight: .bold)).foregroundColor(theme.text1)
                TrendText(value: st.pickTrend, theme: theme)
                Text("选择率").font(.system(size: 12)).foregroundColor(theme.text3)
            }
            HStack(alignment: .firstTextBaseline, spacing: 4) {
                Text(picksText).font(.system(size: 15, weight: .bold)).foregroundColor(theme.text1)
                Text("场次").font(.system(size: 12)).foregroundColor(theme.text3)
            }
            Spacer(minLength: 0)
        }
    }

    private var skeleton: some View {
        VStack(spacing: 12) {
            ArcoCard(theme: theme, padding: 0, spacing: 0) {
                theme.fill2.frame(height: 150)
                VStack(alignment: .leading, spacing: 8) {
                    SkeletonLine(theme: theme, width: 96, height: 22)
                    Skeleton(theme: theme, radius: 7).frame(height: 14)
                    HStack(spacing: 12) {
                        SkeletonLine(theme: theme, width: 64, height: 18)
                        SkeletonLine(theme: theme, width: 64, height: 18)
                        SkeletonLine(theme: theme, width: 64, height: 18)
                    }
                }
                .padding(12)
            }
            ArcoCard(theme: theme, spacing: 8) {
                SkeletonLine(theme: theme, width: 96)
                Skeleton(theme: theme, radius: 10).frame(height: 160)
            }
        }
    }

    // MARK: - 数据

    private func loadInfo(force: Bool = false) async {
        loading = true
        errorMsg = nil
        let s = store.data.settings
        do {
            info = try await client.loadHeroInfo(heroId: heroId, base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey, force: force)
        } catch {
            // 没有可显示的数据才进入失败态
            if info == nil { errorMsg = error.localizedDescription }
        }
        loading = false
    }

    /// 克制 / 攻略 / 改动三个页签的数据。force=true（下拉刷新）时跳过本地缓存
    private func loadTab(force: Bool = false) async {
        tabToken += 1
        let token = tabToken
        let reqTab = tab
        tabLoading = true
        tabError = nil
        let s = store.data.settings
        do {
            switch reqTab {
            case .counters:
                counters = try await client.loadHeroCounters(heroId: heroId, base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey, force: force)
            case .builds:
                builds = await client.loadHeroBuilds(heroId: heroId, base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey)
            case .changes:
                changes = try await client.loadHeroChanges(heroId: heroId, base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey)
            case .overview:
                break
            }
        } catch {
            if token == tabToken { tabError = error.localizedDescription }
        }
        if token == tabToken { tabLoading = false }
    }

    private func refresh() async {
        if tab == .overview {
            await loadInfo(force: true)
        } else {
            await loadTab(force: true)
        }
    }
}
