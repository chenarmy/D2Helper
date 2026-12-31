import SwiftUI

/// 英雄榜：按段位 / 位置看全部英雄的胜率、选择率（按胜率分级 T0~T3），点一行进英雄资料。
/// 数据来自 OpenDota heroStats（客户端缓存 4 小时）；筛选、排序、搜索都在本地做，切换时不用等网络
struct HeroBoardView: View {
    @EnvironmentObject var store: LocalStore
    let client: OpenDotaClient

    // nil = 全部段位（1~8 加总）
    @State private var bracket: Int? = nil
    // 0 = 全部位置
    @State private var position = 0
    // win | pick
    @State private var sort = "win"
    @State private var query = ""
    @State private var board: HeroBoard? = nil
    @State private var loading = true
    @State private var errorMsg: String? = nil
    // 请求令牌：多次触发（切换筛选、下拉刷新）时只让最新一次的结果写回
    @State private var loadToken = 0
    // 已经在等后台算位置表：算好之前不再重复登记，免得算好后重算好几次
    @State private var awaitingPositions = false

    private var theme: ArcoTheme { ArcoTheme(dark: store.data.settings.darkMode) }

    /// 搜索只按中英文名过滤当前这一页，不发请求
    private var rows: [HeroBoardRow] {
        let list = board?.list ?? []
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !q.isEmpty else { return list }
        return list.filter { $0.name.lowercased().contains(q) || $0.nameEn.lowercased().contains(q) }
    }

    var body: some View {
        ScrollView {
            VStack(spacing: 12) {
                searchCard

                // 段位：全部 + 先锋 … 冠绝（带段位徽章图）
                chipRow {
                    bracketChip(nil, label: "全部", medal: nil)
                    ForEach(1...8, id: \.self) { n in
                        bracketChip(n, label: HeroLibrary.bracketLabels[n] ?? "", medal: n)
                    }
                }

                // 位置
                chipRow {
                    ForEach([0, 1, 2, 3, 4, 5], id: \.self) { n in
                        FilterChipButton(
                            label: n == 0 ? "全部位置" : (HeroLibrary.positionLabels[n] ?? ""),
                            active: position == n,
                            theme: theme
                        ) {
                            guard position != n else { return }
                            position = n
                            Task { await load() }
                        }
                    }
                }

                ArcoSegmented(options: [("win", "按胜率"), ("pick", "按选择率")], selected: sort, theme: theme) { next in
                    guard next != sort else { return }
                    sort = next
                    Task { await load() }
                }

                if loading && board == nil {
                    skeleton
                } else if let err = errorMsg, board == nil {
                    ArcoCard(theme: theme) {
                        ErrorStateView(message: err, theme: theme) { Task { await load() } }
                    }
                } else if board != nil {
                    if rows.isEmpty {
                        ArcoCard(theme: theme) {
                            EmptyStateView(title: query.isEmpty ? "暂时没有英雄数据" : "没有匹配的英雄", text: query.isEmpty ? "稍后再试" : "换个名字试试", theme: theme)
                        }
                    } else {
                        ArcoCard(theme: theme, padding: 0, spacing: 0) {
                            VStack(spacing: 0) {
                                ForEach(Array(rows.enumerated()), id: \.element.id) { idx, h in
                                    row(h)
                                    if idx < rows.count - 1 { RowDivider(theme: theme) }
                                }
                            }
                        }
                    }
                    if let b = board?.bracket, b != "all" {
                        Text("\(board?.bracketLabel ?? "")段位的样本；胜率变化只在“全部段位”提供")
                            .font(.system(size: 12))
                            .foregroundColor(theme.text3)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(.horizontal, 4)
                            .padding(.top, 4)
                    }
                }
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 12)
        }
        .background(theme.canvas)
        .navigationTitle("英雄榜")
        .navigationBarTitleDisplayMode(.inline)
        .refreshable { await load(force: true) }
        .task { await load() }
    }

    // MARK: - 组件

    private var searchCard: some View {
        ArcoCard(theme: theme, padding: 6, spacing: 0) {
            HStack(spacing: 8) {
                Image(systemName: "magnifyingglass").font(.system(size: 14)).foregroundColor(theme.text3)
                TextField("搜索英雄名字", text: $query)
                    .font(.system(size: 14))
                    .autocapitalization(.none)
                    .disableAutocorrection(true)
            }
            .padding(.horizontal, 6)
        }
    }

    /// 横向滚动的一排筛选胶囊
    private func chipRow<Content: View>(@ViewBuilder content: () -> Content) -> some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 6) {
                content()
            }
            .padding(.vertical, 2)
        }
    }

    /// 段位胶囊：1~8 段位带一枚没有星的徽章图（和网页一致）
    private func bracketChip(_ n: Int?, label: String, medal: Int?) -> some View {
        let active = bracket == n
        return Button {
            guard bracket != n else { return }
            bracket = n
            Task { await load() }
        } label: {
            HStack(spacing: 4) {
                if let medal = medal {
                    RankMedal(rankTier: medal * 10, leaderboardRank: nil, size: 16, theme: theme)
                }
                Text(label)
                    .font(.system(size: 12, weight: active ? .semibold : .regular))
                    .foregroundColor(active ? theme.blue : theme.text2)
                    .lineLimit(1)
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 5)
            .background(active ? theme.blueBg : theme.card)
            .clipShape(Capsule())
            .overlay(Capsule().stroke(active ? theme.blue : theme.border, lineWidth: 1))
            .contentShape(Capsule())
        }
        .buttonStyle(.plain)
    }

    /// 一行：分级、英雄图、名字 + 位置 · 定位、右边的胜率 / 选择率
    private func row(_ h: HeroBoardRow) -> some View {
        NavigationLink(value: AppNavDest.hero(h.heroId)) {
            HStack(spacing: 10) {
                TierBadgeView(tier: h.tier, theme: theme)
                HeroTileView(short: h.short, colorHex: h.colorHex, iconUrl: h.heroIconUrl, width: 44, height: 25, cornerRadius: 6)
                VStack(alignment: .leading, spacing: 2) {
                    Text(h.name).font(.system(size: 14, weight: .bold)).foregroundColor(theme.text1).lineLimit(1)
                    Text("\(h.positionLabel) · \(Array(h.roles.prefix(3)).joined(separator: " · "))")
                        .font(.system(size: 11))
                        .foregroundColor(theme.text3)
                        .lineLimit(1)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                rateColumn(h)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 9)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    /// 右边一列：胜率 + 变化、横条（40% 以下最短、50% 以上三分之一处）；选择率 + 变化、横条（相对本页最高的）
    private func rateColumn(_ h: HeroBoardRow) -> some View {
        let maxPick = (board?.list ?? []).map(\.pickRate).max() ?? 1
        let winColor: Color = h.winRate >= 50 ? theme.green : (h.winRate < 48 ? theme.red : theme.blue)
        let winFraction = CGFloat(max(4, min(100, (h.winRate - 40) * 6))) / 100
        return VStack(alignment: .leading, spacing: 4) {
            HStack(alignment: .firstTextBaseline, spacing: 2) {
                Text(DotaMeta.fmtPct(h.winRate))
                    .font(.system(size: 14, weight: .bold))
                    .foregroundColor(h.winRate >= 50 ? theme.textGreen : theme.textRed)
                    .lineLimit(1)
                Spacer(minLength: 0)
                TrendText(value: h.winTrend, theme: theme)
            }
            ThinBar(fraction: winFraction, color: winColor, theme: theme)
            HStack(alignment: .firstTextBaseline, spacing: 2) {
                Text("选择 \(DotaMeta.fmtPct(h.pickRate))")
                    .font(.system(size: 11))
                    .foregroundColor(theme.text3)
                    .lineLimit(1)
                Spacer(minLength: 0)
                TrendText(value: h.pickTrend, theme: theme)
            }
            ThinBar(fraction: CGFloat(h.pickRate / max(maxPick, 0.1)), color: theme.blue, theme: theme)
        }
        .frame(width: 92)
    }

    private var skeleton: some View {
        ArcoCard(theme: theme, padding: 0, spacing: 0) {
            VStack(spacing: 0) {
                ForEach(0..<8, id: \.self) { _ in
                    HStack(spacing: 10) {
                        Skeleton(theme: theme, radius: 6).frame(width: 30, height: 22)
                        Skeleton(theme: theme, radius: 6).frame(width: 40, height: 24)
                        VStack(alignment: .leading, spacing: 4) {
                            SkeletonLine(theme: theme, width: 72)
                            SkeletonLine(theme: theme, width: 120, height: 10)
                        }
                        Spacer()
                        Skeleton(theme: theme, radius: 2).frame(width: 92, height: 44)
                    }
                    .padding(12)
                    RowDivider(theme: theme)
                }
            }
        }
    }

    // MARK: - 数据

    /// force=true（下拉刷新）时跳过本地缓存重新向 OpenDota 拉取
    private func load(force: Bool = false) async {
        loadToken += 1
        let token = loadToken
        let reqBracket = bracket
        let reqPosition = position
        let reqSort = sort
        loading = true
        errorMsg = nil
        let s = store.data.settings
        // 位置表第一次要逐个英雄算（约两分钟）：只在第一次登记回调，算好后重算一遍
        var onPositions: (([Int: Int]) -> Void)? = nil
        if !awaitingPositions {
            awaitingPositions = true
            onPositions = { _ in
                Task { @MainActor in
                    self.awaitingPositions = false
                    await self.load()
                }
            }
        }
        do {
            let result = try await client.loadHeroBoard(
                bracket: reqBracket, position: reqPosition, sort: reqSort,
                base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey, force: force, onPositions: onPositions
            )
            guard token == loadToken else { return }
            board = result
        } catch {
            guard token == loadToken else { return }
            errorMsg = error.localizedDescription
        }
        if token == loadToken { loading = false }
    }
}
