import SwiftUI

/*
 * 每周战报页（v1.5.1）：总计（场次 / 胜率 / 周数）+ 按月份分组的周列表（新 → 旧），点一周展开细节。
 * 数据：OpenDota /players/{id}/matches?limit=500 + /players/{id}/ratings（段位变化历史），
 * 在 OpenDotaClient.loadWeeklyReport 里取（有磁盘缓存），整理规则见 Domain/Reports.swift；版面和网页的 renderWeekly 一致。
 */
struct WeeklyReportView: View {
    @EnvironmentObject var store: LocalStore
    let accountId: String
    let client: OpenDotaClient

    @State private var report: WeeklyReport? = nil
    @State private var loading = true
    @State private var errorMsg: String? = nil
    // 展开的周（周 key）
    @State private var expanded: Set<String> = []
    // 请求令牌：切换账号 / 下拉刷新重叠时只让最新一次的结果写回
    @State private var loadToken = 0

    private var theme: ArcoTheme { ArcoTheme(dark: store.data.settings.darkMode) }

    var body: some View {
        ScrollView {
            VStack(spacing: 12) {
                if let r = report {
                    content(r)
                } else if loading {
                    skeleton
                } else {
                    ArcoCard(theme: theme) {
                        VStack(spacing: 10) {
                            Text("暂时拿不到战报")
                                .font(.system(size: 14, weight: .semibold))
                                .foregroundColor(theme.text2)
                            if let err = errorMsg, !err.isEmpty {
                                Text(err)
                                    .font(.system(size: 12))
                                    .foregroundColor(theme.text3)
                                    .multilineTextAlignment(.center)
                                    .lineSpacing(3)
                            }
                            retryButton { Task { await load(force: true) } }
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 8)
                    }
                }
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 12)
        }
        .background(theme.canvas)
        .navigationTitle("每周战报")
        .navigationBarTitleDisplayMode(.inline)
        .refreshable { await load(force: true) }
        .task(id: accountId) { await load() }
    }

    // MARK: - 页面

    @ViewBuilder
    private func content(_ r: WeeklyReport) -> some View {
        if let err = errorMsg {
            // 已有战报时刷新失败不清空页面，只在顶上提示一句
            Text(err)
                .font(.system(size: 12))
                .foregroundColor(theme.textRed)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 4)
        }
        if r.weeks.isEmpty {
            ArcoCard(theme: theme) {
                EmptyStateView(title: "最近没有对局", text: "打过天梯或匹配后再来看", theme: theme)
            }
        } else {
            ArcoCard(theme: theme) {
                StatStrip(
                    items: [("场次", "\(r.totalGames)"), ("胜率", DotaMeta.fmtPct(r.totalWinRate)), ("周", "\(r.weeks.count)")],
                    colors: [theme.text1, reportWinColor(r.totalWinRate, theme), theme.text1],
                    theme: theme
                )
            }
            ForEach(Reports.months(r.weeks)) { month in
                SectionHeader(title: month.label, theme: theme)
                ForEach(month.weeks) { w in
                    weekCard(w)
                }
            }
            Text("\(WeeklyReport.timezone)，不包含活动 / 技能征召等模式")
                .font(.system(size: 12))
                .foregroundColor(theme.text3)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 4)
                .padding(.top, 4)
        }
    }

    /// 一周：标题行（周区间 + 本周标记、场次 · 胜率、箭头）、横条；展开后是细节
    private func weekCard(_ w: WeekSummary) -> some View {
        let open = expanded.contains(w.key)
        return ArcoCard(theme: theme, spacing: 8) {
            Button {
                withAnimation(.easeOut(duration: 0.15)) {
                    if open {
                        expanded.remove(w.key)
                    } else {
                        expanded.insert(w.key)
                    }
                }
            } label: {
                HStack(spacing: 8) {
                    HStack(spacing: 6) {
                        Text(w.label)
                            .font(.system(size: 14, weight: .bold))
                            .foregroundColor(theme.text1)
                            .lineLimit(1)
                        if w.current {
                            ArcoTagView(text: "本周", tone: "blue", theme: theme)
                        }
                    }
                    Spacer(minLength: 8)
                    HStack(alignment: .firstTextBaseline, spacing: 2) {
                        Text("\(w.games)").font(.system(size: 15, weight: .bold)).foregroundColor(theme.text1)
                        Text("场").font(.system(size: 12)).foregroundColor(theme.text3)
                        Text(" · ").font(.system(size: 12)).foregroundColor(theme.text4)
                        Text(DotaMeta.fmtPct(w.winRate)).font(.system(size: 15, weight: .bold)).foregroundColor(reportWinColor(w.winRate, theme))
                        Text("胜率").font(.system(size: 12)).foregroundColor(theme.text3)
                    }
                    .lineLimit(1)
                    .fixedSize()
                    Chevron(theme: theme)
                        .rotationEffect(.degrees(open ? 90 : 0))
                }
                .frame(minHeight: 44)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            ThinBar(fraction: CGFloat(w.winRate / 100), color: theme.blue, theme: theme, height: 6)

            if open {
                weekDetail(w)
                    .padding(.top, 6)
                    .overlay(alignment: .top) { DashedLine(theme: theme) }
            }
        }
    }

    /// 展开的细节：胜 / 负 / 连胜 / 连败 / KDA / 总时长、模式说明、英雄池、最佳英雄、段位起止、最长一场
    private func weekDetail(_ w: WeekSummary) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            ReportStatGrid(items: [
                ("胜", "\(w.wins)", theme.textGreen),
                ("负", "\(w.losses)", theme.textRed),
                ("最长连胜", "\(w.bestWinStreak)", nil),
                ("最长连败", "\(w.worstLoseStreak)", nil),
                ("KDA", DotaMeta.fmt1(w.kda), nil),
                ("总时长", Reports.fmtHours(w.durationTotal), nil)
            ], theme: theme)

            Text(modeText(w)).font(.system(size: 12)).foregroundColor(theme.text3)

            Text("英雄池").font(.system(size: 12)).foregroundColor(theme.text3)
            ReportHeroPool(heroes: w.topHeroes, link: true, theme: theme)

            if let best = w.bestHero {
                FlowLayout(spacing: 4, lineSpacing: 4) {
                    Text("最佳英雄：").font(.system(size: 12)).foregroundColor(theme.text3)
                    Text(best.name).font(.system(size: 12, weight: .bold)).foregroundColor(theme.text1)
                    Text("（\(best.wins) 胜）").font(.system(size: 12)).foregroundColor(theme.text3)
                }
                .padding(.horizontal, 4)
            }

            rankLine(w)

            if let g = w.longestGame {
                FlowLayout(spacing: 4, lineSpacing: 4) {
                    Text("最长一场：\(Reports.fmtClock(g.duration)) · \(g.hero.name) · ").font(.system(size: 12)).foregroundColor(theme.text3)
                    Text(g.win ? "胜" : "负").font(.system(size: 12, weight: .bold)).foregroundColor(g.win ? theme.textGreen : theme.textRed)
                    NavigationLink(value: AppNavDest.match(g.matchId)) {
                        Text("查看 ›")
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundColor(theme.blue)
                            .frame(minHeight: 32)
                    }
                    .buttonStyle(.plain)
                }
                .padding(.horizontal, 4)
            }
        }
    }

    /// 天梯 N 场（有加速局时带上）· 场均 x:xx
    private func modeText(_ w: WeekSummary) -> String {
        var text = "天梯 \(w.rankedGames) 场"
        if w.turboGames > 0 { text += " · 加速 \(w.turboGames) 场" }
        return text + " · 场均 \(Reports.fmtClock(w.avgDuration))"
    }

    /// 段位：这一周开始 → 结束（徽章 + 段位名），后面是变化标记；没有段位记录时写"无段位记录"。
    /// 用 FlowLayout：放不下时整体折到下一行，不会把徽章挤成两行
    private func rankLine(_ w: WeekSummary) -> some View {
        FlowLayout(spacing: 4, lineSpacing: 4) {
            Text("段位：").font(.system(size: 12)).foregroundColor(theme.text3)
            rankPoint(w.rankStart)
            Text("·").font(.system(size: 12)).foregroundColor(theme.text4)
            rankPoint(w.rankEnd)
            if let tag = Reports.rankDeltaTag(w.rankDelta) {
                ArcoTagView(text: tag.text, tone: tag.tone, theme: theme)
            }
        }
        .padding(.horizontal, 4)
    }

    @ViewBuilder
    private func rankPoint(_ p: ReportRankPoint?) -> some View {
        if let p = p {
            RankMedalRow(rankTier: p.rankTier, leaderboardRank: nil, text: p.rankShort, size: 18, color: theme.text1, theme: theme)
        } else {
            Text("无段位记录").font(.system(size: 12)).foregroundColor(theme.text3)
        }
    }

    /// 失败态里的"重试"按钮（和 ErrorStateView 的一样：金底深字）
    private func retryButton(_ action: @escaping () -> Void) -> some View {
        Button("重试", action: action)
            .font(.system(size: 13, weight: .semibold))
            .foregroundColor(theme.onAccent)
            .padding(.horizontal, 18)
            .padding(.vertical, 8)
            .background(theme.accentFill)
            .cornerRadius(10)
    }

    private var skeleton: some View {
        VStack(spacing: 12) {
            ArcoCard(theme: theme) {
                HStack(spacing: 0) {
                    ForEach(0..<3, id: \.self) { _ in
                        SkeletonLine(theme: theme, width: 56, height: 22).frame(maxWidth: .infinity)
                    }
                }
            }
            ForEach(0..<3, id: \.self) { _ in
                ArcoCard(theme: theme, spacing: 8) {
                    SkeletonLine(theme: theme, width: 120)
                    Skeleton(theme: theme, radius: 999).frame(height: 6)
                }
            }
            Text("正在加载每周战报…").font(.system(size: 12)).foregroundColor(theme.text3).frame(maxWidth: .infinity)
        }
    }

    // MARK: - 数据

    /// force=true（下拉刷新）时跳过本地缓存重新向 OpenDota 拉取；拿不到对局列表返回 nil → 失败态
    private func load(force: Bool = false) async {
        loadToken += 1
        let token = loadToken
        loading = true
        errorMsg = nil
        let s = store.data.settings
        let result = await client.loadWeeklyReport(accountId: accountId, base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey, force: force)
        guard token == loadToken else { return }
        if let r = result {
            report = r
        } else if report == nil {
            // 对局列表拿不到（离线且没有缓存）；段位历史拿不到不影响，按空算
            errorMsg = "OpenDota 的对局列表暂时拿不到，请稍后再试"
        }
        loading = false
    }
}
