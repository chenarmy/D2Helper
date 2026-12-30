import SwiftUI

/// 赛事中心：进行中的职业比赛 / 近期赛果 / 近期赛事（OpenDota 的 /live、/proMatches、/leagues）。
/// OpenDota 没有预告赛程，所以只有"进行中"和"已结束"，不编造还没打的赛程。
struct EsportsView: View {
    @EnvironmentObject var store: LocalStore
    let client: OpenDotaClient

    @State private var overview: EsportsOverview? = nil
    @State private var tab = "live"
    /// 用户自己切过页签后，数据刷新时不再替他改页签
    @State private var tabTouched = false
    @State private var errorText: String? = nil
    /// 展开中的系列赛（点一下展开各局，再点收起）
    @State private var expandedKey: String? = nil
    @State private var streamTarget: StreamTarget? = nil
    // 这份数据的新鲜程度：是否正在显示缓存、刷新是否失败（顶部提示条用）
    @StateObject private var notices = NoticeBoard()
    // 加载批次号：只让最新一次 reload 的结果（含后台刷新）写回
    @State private var reloadToken = 0

    private var theme: ArcoTheme { ArcoTheme(dark: store.data.settings.darkMode) }
    private var liveCount: Int { overview?.live.count ?? 0 }
    /// 有进行中的比赛时页签上带个数
    private var liveTabLabel: String { liveCount > 0 ? "进行中 \(liveCount)" : "进行中" }

    var body: some View {
        ScrollView {
            VStack(spacing: 12) {
                if let n = notices.overall {
                    StaleBannerView(notice: n, theme: theme, onRetry: { Task { await reload(force: true) } })
                }

                ArcoSegmented(
                    options: [("live", liveTabLabel), ("results", "赛果"), ("leagues", "赛事")],
                    selected: tab,
                    theme: theme
                ) { next in
                    tabTouched = true
                    tab = next
                }

                if let data = overview {
                    content(data)
                } else if let err = errorText {
                    ArcoCard(theme: theme) {
                        ErrorStateView(message: err, theme: theme, onRetry: { Task { await reload(force: false) } })
                    }
                } else {
                    loadingCards
                }
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 12)
        }
        .background(theme.canvas)
        .navigationTitle("赛事中心")
        .navigationBarTitleDisplayMode(.inline)
        .refreshable { await reload(force: true) }
        .task { await reload(force: false) }
        .sheet(item: $streamTarget) { target in
            StreamPickerSheet(target: target, theme: theme)
        }
    }

    @ViewBuilder
    private func content(_ data: EsportsOverview) -> some View {
        if tab == "live" {
            if data.live.isEmpty {
                ArcoCard(theme: theme, spacing: 8) {
                    EmptyStateView(title: "现在没有进行中的职业比赛", text: "比赛开始后会自动出现在这里", theme: theme)
                    EsportsSecondaryButton(label: "看最近的赛果", theme: theme) {
                        self.tabTouched = true
                        self.tab = "results"
                    }
                }
            } else {
                ForEach(data.live) { game in
                    LiveGameCard(game: game, theme: self.theme) {
                        self.streamTarget = self.liveTarget(game)
                    }
                }
            }
        } else if tab == "results" {
            if data.series.isEmpty {
                ArcoCard(theme: theme) {
                    EmptyStateView(title: "最近没有打完的职业比赛", text: "稍后再来看看", theme: theme)
                }
            } else {
                ForEach(data.series) { series in
                    seriesCard(series)
                }
            }
        } else {
            if data.leagues.isEmpty {
                ArcoCard(theme: theme) {
                    EmptyStateView(title: "最近没有进行中的赛事", text: "稍后再来看看", theme: theme)
                }
            } else {
                ArcoCard(theme: theme, padding: 0, spacing: 0) {
                    VStack(spacing: 0) {
                        ForEach(Array(data.leagues.enumerated()), id: \.element.id) { index, card in
                            NavigationLink(value: AppNavDest.league(card.leagueId)) {
                                leagueRow(card)
                            }
                            .buttonStyle(.plain)
                            if index < data.leagues.count - 1 {
                                RowDivider(theme: theme)
                            }
                        }
                    }
                    .padding(.horizontal, 16)
                }
            }
        }
    }

    /// 首次拿到数据前的占位
    private var loadingCards: some View {
        VStack(spacing: 12) {
            ForEach(0..<2, id: \.self) { _ in
                ArcoCard(theme: theme, spacing: 8) {
                    SkeletonLine(theme: theme, width: 120, height: 12)
                    HStack(spacing: 12) {
                        SkeletonLine(theme: theme, width: 72)
                        Skeleton(theme: theme, radius: 8).frame(width: 72, height: 40)
                        SkeletonLine(theme: theme, width: 72)
                    }
                    .frame(maxWidth: .infinity)
                    Skeleton(theme: theme, radius: 12).frame(height: 40)
                }
            }
            Text("正在加载赛事…")
                .font(.system(size: 12))
                .foregroundColor(theme.text3)
                .frame(maxWidth: .infinity)
        }
    }

    private func seriesCard(_ series: Series) -> some View {
        SeriesCard(
            series: series,
            expanded: expandedKey == series.seriesKey,
            theme: theme,
            onToggle: {
                self.expandedKey = self.expandedKey == series.seriesKey ? nil : series.seriesKey
            },
            onStream: {
                self.streamTarget = self.seriesTarget(series)
            }
        )
    }

    /// "赛事"页签的一行：赛事名、级别、系列赛 / 场次和最近一场的时间
    private func leagueRow(_ card: LeagueCard) -> some View {
        HStack(spacing: 10) {
            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 6) {
                    Text(card.name)
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundColor(theme.text1)
                        .lineLimit(1)
                    if !card.tierLabel.isEmpty {
                        ArcoTagView(text: card.tierLabel, tone: "blue", theme: theme)
                    }
                }
                Text("\(card.seriesCount) 个系列赛 · \(card.matchCount) 场\(recentText(card.lastTime))")
                    .font(.system(size: 12))
                    .foregroundColor(theme.text3)
                    .lineLimit(1)
            }
            Spacer(minLength: 8)
            Chevron(theme: theme)
        }
        .padding(.vertical, 4)
        .frame(minHeight: 48)
        .contentShape(Rectangle())
    }

    /// " · 最近 x前"；没有时间就返回空串
    private func recentText(_ time: Int64) -> String {
        guard time > 0 else { return "" }
        let when = DotaMeta.whenText(time, fallback: "")
        return " · 最近 \(when)"
    }

    private func liveTarget(_ game: LiveGame) -> StreamTarget {
        StreamTarget(title: "\(game.teamRadiant.name) vs \(game.teamDire.name)", keyword: game.streamKeyword)
    }

    private func seriesTarget(_ series: Series) -> StreamTarget {
        StreamTarget(
            title: "\(series.teamA.name) vs \(series.teamB.name)",
            keyword: Esports.streamKeyword(leagueName: series.leagueName, teamA: series.teamA.name, teamB: series.teamB.name)
        )
    }

    private func show(_ data: EsportsOverview, settleTab: Bool) {
        overview = data
        errorText = nil
        // 默认页签：有进行中的比赛看"进行中"，否则看"赛果"
        if settleTab && !tabTouched {
            tab = data.live.isEmpty ? "results" : "live"
        }
    }

    /// force=true 是下拉刷新 / 提示条上的重试：/live、/proMatches 跳过缓存重新拉取。
    /// 本地有缓存会先显示，后台刷新的结果通过 onRefreshed 写回；刷新失败时继续显示旧数据并由提示条说明。
    private func reload(force: Bool) async {
        reloadToken += 1
        let token = reloadToken
        // 第一次显示数据时才挑默认页签
        let firstLoad = overview == nil
        errorText = nil
        let s = store.data.settings
        do {
            let loaded = try await client.loadEsportsOverview(
                base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey, force: force,
                onRefreshed: { fresh in
                    if self.reloadToken == token { self.show(fresh, settleTab: false) }
                },
                onStatus: { status in
                    Task { @MainActor in
                        if self.reloadToken == token { self.notices.set("esports", status.notice) }
                    }
                }
            )
            if reloadToken == token {
                show(loaded, settleTab: firstLoad)
            }
        } catch {
            // 只有三个接口都没拿到（离线，而且从没缓存过）才会走到这里；有旧数据时继续显示旧数据
            if reloadToken == token && overview == nil {
                errorText = error.localizedDescription
            }
        }
    }
}

/// 一个赛事的页面：赛事名和级别、它的系列赛（和赛事中心同一套卡片）、找直播
struct LeagueView: View {
    @EnvironmentObject var store: LocalStore
    let client: OpenDotaClient
    let leagueId: String

    @State private var detail: LeagueDetail? = nil
    @State private var errorText: String? = nil
    // 展开中的系列赛（点一下展开各局，再点收起）
    @State private var expandedKey: String? = nil
    @State private var streamTarget: StreamTarget? = nil
    // 这份数据的新鲜程度：是否正在显示缓存、刷新是否失败（顶部提示条用）
    @StateObject private var notices = NoticeBoard()
    // 加载批次号：只让最新一次 reload 的结果（含后台刷新）写回
    @State private var reloadToken = 0

    private var theme: ArcoTheme { ArcoTheme(dark: store.data.settings.darkMode) }
    private var leagueName: String {
        if let name = detail?.league.name, !name.isEmpty {
            return name
        }
        return "赛事"
    }

    var body: some View {
        ScrollView {
            VStack(spacing: 12) {
                if let n = notices.overall {
                    StaleBannerView(notice: n, theme: theme, onRetry: { Task { await reload(force: true) } })
                }

                if let d = detail {
                    header(d.league)
                    if d.series.isEmpty {
                        ArcoCard(theme: theme) {
                            EmptyStateView(title: "这个赛事还没有打完的比赛", text: "稍后再来看看", theme: theme)
                        }
                    } else {
                        ForEach(d.series) { series in
                            seriesCard(series)
                        }
                    }
                } else if let err = errorText {
                    ArcoCard(theme: theme) {
                        ErrorStateView(message: err, theme: theme, onRetry: { Task { await reload(force: false) } })
                    }
                } else {
                    loadingCards
                }
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 12)
        }
        .background(theme.canvas)
        .navigationTitle(leagueName)
        .navigationBarTitleDisplayMode(.inline)
        .refreshable { await reload(force: true) }
        .task { await reload(force: false) }
        .sheet(item: $streamTarget) { target in
            StreamPickerSheet(target: target, theme: theme)
        }
    }

    /// 头部：赛事名 + 级别、系列赛 / 场次 / 最近一场、找直播
    private func header(_ league: LeagueSummary) -> some View {
        let when = recentText(league.lastTime)
        let name = league.name.isEmpty ? "赛事" : league.name
        return ArcoCard(theme: theme, spacing: 8) {
            HStack(spacing: 8) {
                Text(name)
                    .font(.system(size: 16, weight: .bold))
                    .foregroundColor(theme.text1)
                Spacer(minLength: 0)
                if !league.tierLabel.isEmpty {
                    ArcoTagView(text: league.tierLabel, tone: "blue", theme: theme)
                }
            }
            Text("\(league.seriesCount) 个系列赛 · \(league.matchCount) 场\(when)")
                .font(.system(size: 12))
                .foregroundColor(theme.text3)
                .fixedSize(horizontal: false, vertical: true)
            EsportsPrimaryButton(label: "找直播", theme: theme) {
                // 没有对阵，各平台按赛事名搜
                self.streamTarget = StreamTarget(
                    title: name,
                    keyword: Esports.streamKeyword(leagueName: league.name, teamA: "", teamB: "")
                )
            }
        }
    }

    private func seriesCard(_ series: Series) -> some View {
        // 赛事页里的系列赛都属于同一个赛事：小字里不再重复赛事名
        SeriesCard(
            series: series,
            expanded: expandedKey == series.seriesKey,
            theme: theme,
            onToggle: {
                self.expandedKey = self.expandedKey == series.seriesKey ? nil : series.seriesKey
            },
            onStream: {
                self.streamTarget = self.seriesTarget(series)
            },
            showLeagueName: false
        )
    }

    private func seriesTarget(_ series: Series) -> StreamTarget {
        StreamTarget(
            title: "\(series.teamA.name) vs \(series.teamB.name)",
            keyword: Esports.streamKeyword(leagueName: series.leagueName, teamA: series.teamA.name, teamB: series.teamB.name)
        )
    }

    /// " · 最近一场 x前"；没有时间就返回空串
    private func recentText(_ time: Int64) -> String {
        guard time > 0 else { return "" }
        let when = DotaMeta.whenText(time, fallback: "")
        return " · 最近一场 \(when)"
    }

    /// 首次拿到数据前的占位
    private var loadingCards: some View {
        VStack(spacing: 12) {
            ArcoCard(theme: theme, spacing: 8) {
                SkeletonLine(theme: theme, width: 160, height: 20)
                SkeletonLine(theme: theme, width: 220)
                Skeleton(theme: theme, radius: 12).frame(height: 40)
            }
            ForEach(0..<2, id: \.self) { _ in
                ArcoCard(theme: theme, spacing: 8) {
                    HStack(spacing: 12) {
                        SkeletonLine(theme: theme, width: 72)
                        Skeleton(theme: theme, radius: 8).frame(width: 72, height: 40)
                        SkeletonLine(theme: theme, width: 72)
                    }
                    .frame(maxWidth: .infinity)
                }
            }
            Text("正在加载赛事…")
                .font(.system(size: 12))
                .foregroundColor(theme.text3)
                .frame(maxWidth: .infinity)
        }
    }

    /// force=true 是下拉刷新 / 提示条上的重试：两个比赛列表跳过缓存重新拉取
    private func reload(force: Bool) async {
        reloadToken += 1
        let token = reloadToken
        errorText = nil
        let s = store.data.settings
        do {
            let loaded = try await client.loadLeagueDetail(
                base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey, leagueId: leagueId, force: force,
                onRefreshed: { fresh in
                    if self.reloadToken == token { self.detail = fresh }
                },
                onStatus: { status in
                    Task { @MainActor in
                        if self.reloadToken == token { self.notices.set("league", status.notice) }
                    }
                }
            )
            if reloadToken == token {
                detail = loaded
            }
        } catch {
            // 只有两个比赛列表都没拿到才会走到这里；有旧数据时继续显示旧数据
            if reloadToken == token && detail == nil {
                errorText = error.localizedDescription
            }
        }
    }
}
