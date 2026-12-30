import SwiftUI

/*
 * 迷乱奇境（活动模式）战报页（v1.5.1）：深紫横幅（活动名 / THE MIDWAY OF MADNESS + 总场次 / 通关次数 / 通关率）、
 * 用时与连胜、常用英雄（点一行进英雄资料）、最近比赛（点一行进对局战报）；没有活动局时是空状态。
 * 数据：OpenDota /players/{id}/matches?game_mode=19&limit=100&significant=0（不带 significant=0 OpenDota 不返回活动局），
 * 只算活动开始时间之后的；在 OpenDotaClient.loadEventReport 里取（有磁盘缓存），整理规则见 Domain/Reports.swift。
 * 版面和文案跟网页的 renderEvent 一致。
 */
struct EventReportView: View {
    @EnvironmentObject var store: LocalStore
    let accountId: String
    let client: OpenDotaClient

    @State private var report: EventReport? = nil
    @State private var loading = true
    @State private var errorMsg: String? = nil
    // 请求令牌：切换账号 / 下拉刷新重叠时只让最新一次的结果写回
    @State private var loadToken = 0

    private var theme: ArcoTheme { ArcoTheme(dark: store.data.settings.darkMode) }

    var body: some View {
        ScrollView {
            VStack(spacing: 12) {
                if let ev = report {
                    content(ev)
                } else if loading {
                    skeleton
                } else {
                    errorCard
                }
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 12)
        }
        .background(theme.canvas)
        .navigationTitle(Reports.eventName)
        .navigationBarTitleDisplayMode(.inline)
        .refreshable { await load(force: true) }
        .task(id: accountId) { await load() }
    }

    // MARK: - 页面

    @ViewBuilder
    private func content(_ ev: EventReport) -> some View {
        if let err = errorMsg {
            // 已有数据时刷新失败不清空页面，只在顶上提示一句
            Text(err)
                .font(.system(size: 12))
                .foregroundColor(theme.textRed)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 4)
        }
        EventBannerView(report: ev)
        if ev.games > 0 {
            ArcoCard(theme: theme) {
                ReportStatGrid(items: [
                    ("场均用时", Reports.fmtClock(ev.avgDuration), nil),
                    ("总用时", Reports.fmtHours(ev.durationTotal), nil),
                    ("最长连通关", "\(ev.bestWinStreak)", theme.textGreen),
                    ("最长连败", "\(ev.worstLoseStreak)", theme.textRed)
                ], columns: 2, theme: theme)
            }
            ArcoCard(theme: theme, padding: 12, spacing: 0) {
                CardCaption(title: "常用英雄", theme: theme).padding(.bottom, 4)
                ForEach(ev.heroes) { h in
                    ReportHeroRow(
                        hero: h,
                        sub: "\(h.games) 场 · 通关 \(h.wins) 次",
                        trailing: DotaMeta.fmtPct(h.winRate),
                        tone: h.winRate >= 50 ? "green" : "red",
                        theme: theme
                    )
                    if h.id != ev.heroes.last?.id { RowDivider(theme: theme) }
                }
            }
            SectionHeader(title: "最近比赛", theme: theme)
            ForEach(ev.recent) { m in
                ReportMatchRow(match: m, theme: theme)
            }
        } else {
            ArcoCard(theme: theme) {
                EmptyStateView(title: "还没有参加过\(ev.name)", text: "活动对局解析出来后会显示在这里", theme: theme)
            }
        }
        Text("数据来自 OpenDota 的活动模式对局（game_mode \(Reports.eventMode)）；肉山解锁、赛后成就等进度只有完美世界电竞 App 能看到")
            .font(.system(size: 12))
            .foregroundColor(theme.text3)
            .lineSpacing(3)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 4)
            .padding(.top, 4)
    }

    private var errorCard: some View {
        ArcoCard(theme: theme) {
            VStack(spacing: 10) {
                Text("暂时拿不到活动数据")
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundColor(theme.text2)
                if let err = errorMsg, !err.isEmpty {
                    Text(err)
                        .font(.system(size: 12))
                        .foregroundColor(theme.text3)
                        .multilineTextAlignment(.center)
                        .lineSpacing(3)
                }
                Button("重试") { Task { await load(force: true) } }
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundColor(theme.onAccent)
                    .padding(.horizontal, 18)
                    .padding(.vertical, 8)
                    .background(theme.accentFill)
                    .cornerRadius(10)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 8)
        }
    }

    /// 加载中：先摆出横幅和统计块的形状
    private var skeleton: some View {
        VStack(spacing: 12) {
            ArcoCard(theme: theme, spacing: 10) {
                SkeletonLine(theme: theme, width: 120, height: 26)
                SkeletonLine(theme: theme, width: 160, height: 10)
                HStack(spacing: 0) {
                    ForEach(0..<3, id: \.self) { _ in
                        SkeletonLine(theme: theme, width: 56, height: 22).frame(maxWidth: .infinity)
                    }
                }
            }
            ArcoCard(theme: theme) {
                HStack(spacing: 0) {
                    ForEach(0..<4, id: \.self) { _ in
                        SkeletonLine(theme: theme, width: 56, height: 22).frame(maxWidth: .infinity)
                    }
                }
            }
            Text("正在加载活动数据…").font(.system(size: 12)).foregroundColor(theme.text3).frame(maxWidth: .infinity)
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
        let result = await client.loadEventReport(accountId: accountId, base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey, force: force)
        guard token == loadToken else { return }
        if let ev = result {
            report = ev
        } else if report == nil {
            errorMsg = "OpenDota 的活动对局列表暂时拿不到，请稍后再试"
        }
        loading = false
    }
}

/// 页面顶部的横幅：深紫底（固定配色，不跟深色模式走）、金色的活动名 + 英文名，下面是三个大数字（网页的 ev-banner）
struct EventBannerView: View {
    let report: EventReport

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(report.name)
                .font(.system(size: 26, weight: .heavy))
                .foregroundColor(EventPalette.name)
                .kerning(3)
                .lineLimit(1)
            Text(report.nameEn)
                .font(.system(size: 10))
                .foregroundColor(EventPalette.sub)
                .kerning(2)
                .padding(.top, 2)
            Spacer().frame(height: 14)
            EventNumberRow(games: report.games, wins: report.wins, winRate: report.winRate, numberSize: 22)
        }
        .padding(.horizontal, 16)
        .padding(.top, 18)
        .padding(.bottom, 14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(LinearGradient(colors: EventPalette.bannerGradient, startPoint: .topLeading, endPoint: .bottomTrailing))
        .overlay(RoundedRectangle(cornerRadius: 16).stroke(EventPalette.border, lineWidth: 1))
        .clipShape(RoundedRectangle(cornerRadius: 16))
    }
}
