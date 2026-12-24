import SwiftUI

/*
 * v1.3 的版面组件（和网页端 / 小程序 / Android 是同一套规则）：
 * 英雄图当主角、一屏一个大数字、每行 ≥ 56pt 高、正文不小于 12pt。
 * 圆角：卡片 16 / 方格 12 / 控件 10；间距只用 4 / 8 / 12 / 16 / 20 / 24。
 */

/// 把网络图片铺满父容器（裁掉多出来的部分）
struct FillImage: View {
    let url: String
    var alignment: Alignment = .center

    var body: some View {
        GeometryReader { geo in
            if !url.isEmpty, let u = URL(string: url) {
                AsyncImage(url: u) { phase in
                    if case .success(let img) = phase {
                        img.resizable()
                            .scaledToFill()
                            .frame(width: geo.size.width, height: geo.size.height, alignment: alignment)
                            .clipped()
                    } else {
                        Color.clear
                    }
                }
            } else {
                Color.clear
            }
        }
    }
}

/// 把网络图片完整装进父容器（不裁剪）
struct FitImage: View {
    let url: String

    var body: some View {
        if !url.isEmpty, let u = URL(string: url) {
            AsyncImage(url: u) { phase in
                if case .success(let img) = phase {
                    img.resizable().scaledToFit()
                } else {
                    Color.clear
                }
            }
        } else {
            Color.clear
        }
    }
}

/// 头像：有地址就显示图片，没有或加载失败时显示名字的前两个字
struct AvatarImage: View {
    let url: String
    let name: String
    var size: CGFloat = 48
    var circle: Bool = true
    let theme: ArcoTheme

    private var initials: String {
        let s = String(name.prefix(2))
        return s.isEmpty ? "D2" : s
    }

    var body: some View {
        ZStack {
            Color(hex: 0xE2DDD6)
            Text(initials)
                .font(.system(size: min(18, max(12, size * 0.32)), weight: .bold))
                .foregroundColor(Color(hex: 0x1A1715))
                .lineLimit(1)
            if !url.isEmpty, let u = URL(string: url) {
                FillImage(url: url)
            }
        }
        .frame(width: size, height: size)
        .clipShape(RoundedRectangle(cornerRadius: circle ? size / 2 : size * 0.3))
    }
}

/// 卡片外面的一行小标题，右边可以放说明文字、一个文字链接（跳到 AppNavDest）或回调
struct SectionHeader: View {
    let title: String
    var aside: String = ""
    var actionLabel: String = ""
    var destination: AppNavDest? = nil
    var onAction: (() -> Void)? = nil
    let theme: ArcoTheme

    var body: some View {
        HStack(spacing: 8) {
            Text(title).font(.system(size: 14, weight: .bold)).foregroundColor(theme.text1)
            Spacer(minLength: 0)
            if !aside.isEmpty {
                Text(aside).font(.system(size: 12)).foregroundColor(theme.text3)
            }
            if !actionLabel.isEmpty {
                if let destination = destination {
                    NavigationLink(value: destination) {
                        actionText
                    }.buttonStyle(.plain)
                } else if let onAction = onAction {
                    Button(action: onAction) {
                        actionText
                    }.buttonStyle(.plain)
                }
            }
        }
        .padding(.horizontal, 4)
    }

    private var actionText: some View {
        Text(actionLabel)
            .font(.system(size: 12, weight: .semibold))
            .foregroundColor(theme.blue)
            .padding(.horizontal, 6)
            .frame(minHeight: 32)
    }
}

/// 近 20 场的一格：英雄图铺满正方形，赢绿框、输红框、MVP 金框
struct HeroFormTile: View {
    let m: MatchSummary
    let theme: ArcoTheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    // MVP 的呼吸光晕：一明一暗之间循环
    @State private var glow = false

    var body: some View {
        let frame = m.mvp ? theme.gold : (m.win ? theme.green : theme.red)
        ZStack {
            (m.mvp ? theme.gold.opacity(0.10) : (m.win ? theme.rowWin : theme.rowLoss))
            if !m.heroIconUrl.isEmpty {
                FillImage(url: m.heroIconUrl, alignment: .top)
            } else {
                Text(m.heroShort).font(.system(size: 12, weight: .bold)).foregroundColor(.white).lineLimit(1)
            }
        }
        .aspectRatio(1, contentMode: .fit)
        .clipShape(RoundedRectangle(cornerRadius: 10))
        // MVP：金框 + 呼吸光晕（不写字）；系统开了"减弱动态效果"时只保留金框
        .shadow(color: m.mvp ? theme.gold.opacity(glow ? 0.8 : 0.15) : Color.clear, radius: glow ? 6 : 2)
        .overlay(RoundedRectangle(cornerRadius: 10).stroke(m.mvp ? theme.gold.opacity(glow ? 1 : 0.7) : frame, lineWidth: 2))
        .onAppear {
            guard m.mvp, !reduceMotion else { return }
            withAnimation(.easeInOut(duration: 1.4).repeatForever(autoreverses: true)) { glow = true }
        }
    }
}

/// 版本胜率榜的一格：英雄图铺满正方形，名字和胜率压在下沿；前三名金框
struct HeroBoardTile: View {
    let rank: Int
    let name: String
    let rateText: String
    let up: Bool
    let role: String
    let picksText: String
    let top: Bool
    let imageUrl: String
    let short: String
    let colorHex: UInt32
    let theme: ArcoTheme

    var body: some View {
        ZStack {
            Color(hex: colorHex)
            if !imageUrl.isEmpty {
                FillImage(url: imageUrl, alignment: .top)
            } else {
                Text(short).font(.system(size: 12, weight: .bold)).foregroundColor(.white).lineLimit(1)
            }
            // 下沿压暗，白字才看得清
            LinearGradient(stops: [
                .init(color: Color.black.opacity(0), location: 0.38),
                .init(color: Color.black.opacity(0.56), location: 0.64),
                .init(color: Color.black.opacity(0.88), location: 1.0)
            ], startPoint: .top, endPoint: .bottom)
        }
        .aspectRatio(1, contentMode: .fit)
        .clipShape(RoundedRectangle(cornerRadius: 12))
        .overlay(RoundedRectangle(cornerRadius: 12).stroke(top ? theme.gold : Color.clear, lineWidth: 2))
        .overlay(alignment: .bottomLeading) {
            VStack(alignment: .leading, spacing: 2) {
                Text(name).font(.system(size: 14, weight: .bold)).foregroundColor(.white).lineLimit(1)
                HStack(alignment: .bottom, spacing: 4) {
                    Text(rateText)
                        .font(.system(size: 15, weight: .heavy))
                        .foregroundColor(up ? Color(hex: 0x6BEA96) : Color(hex: 0xFF857C))
                        .lineLimit(1)
                    Text(role)
                        .font(.system(size: 12))
                        .foregroundColor(Color.white.opacity(0.82))
                        .lineLimit(1)
                }
            }
            .padding(6)
        }
        .overlay(alignment: .topLeading) {
            Text("\(rank)")
                .font(.system(size: 12, weight: .heavy))
                .foregroundColor(top ? Color(hex: 0x1A1408) : Color.white)
                .padding(.horizontal, 6)
                .padding(.vertical, 1)
                .background(top ? theme.gold : Color.black.opacity(0.5))
                .clipShape(Capsule())
                .padding(4)
        }
        .overlay(alignment: .topTrailing) {
            if !picksText.isEmpty {
                Text(picksText)
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundColor(Color.white.opacity(0.92))
                    .lineLimit(1)
                    .padding(.horizontal, 6)
                    .padding(.vertical, 1)
                    .background(Color.black.opacity(0.5))
                    .clipShape(Capsule())
                    .padding(4)
            }
        }
    }
}

/// 右箭头
struct Chevron: View {
    let theme: ArcoTheme
    var body: some View {
        Image(systemName: "chevron.right")
            .font(.system(size: 12, weight: .semibold))
            .foregroundColor(theme.text4)
    }
}

/// 行与行之间的细线
struct RowDivider: View {
    let theme: ArcoTheme
    var body: some View {
        Rectangle().fill(theme.border).frame(height: 0.5)
    }
}

/// 设置行左边的彩色小方块图标
struct RowIcon: View {
    let icon: String
    let tone: String
    let theme: ArcoTheme

    var body: some View {
        let pair = theme.tagColors(tone)
        Image(systemName: icon)
            .font(.system(size: 14, weight: .semibold))
            .foregroundColor(pair.1)
            .frame(width: 32, height: 32)
            .background(pair.0)
            .clipShape(RoundedRectangle(cornerRadius: 8))
    }
}

/// 一行列表（设置、名单、职业选手）：左边图标，中间标题和一行说明，右边文字和箭头
struct MenuRow: View {
    let icon: String
    let tone: String
    let title: String
    var sub: String = ""
    var trailing: String = ""
    var showChevron: Bool = true
    let theme: ArcoTheme

    var body: some View {
        HStack(spacing: 10) {
            RowIcon(icon: icon, tone: tone, theme: theme)
            VStack(alignment: .leading, spacing: 1) {
                Text(title).font(.system(size: 15, weight: .semibold)).foregroundColor(theme.text1).lineLimit(1)
                if !sub.isEmpty {
                    Text(sub).font(.system(size: 12)).foregroundColor(theme.text3).lineLimit(1)
                }
            }
            Spacer(minLength: 8)
            if !trailing.isEmpty {
                Text(trailing).font(.system(size: 13)).foregroundColor(theme.text3).lineLimit(1)
            }
            if showChevron { Chevron(theme: theme) }
        }
        .frame(minHeight: 48)
    }
}

/// 空状态：一句话标题 + 一句说明
struct EmptyStateView: View {
    let title: String
    let text: String
    let theme: ArcoTheme

    var body: some View {
        VStack(spacing: 2) {
            Text(title).font(.system(size: 14, weight: .semibold)).foregroundColor(theme.text2)
            Text(text).font(.system(size: 12)).foregroundColor(theme.text3).multilineTextAlignment(.center).lineSpacing(3)
        }
        .frame(maxWidth: .infinity)
        .padding(.horizontal, 12)
        .padding(.vertical, 22)
    }
}

/// 加载中占位块
struct Skeleton: View {
    let theme: ArcoTheme
    var radius: CGFloat = 8
    var body: some View {
        RoundedRectangle(cornerRadius: radius).fill(theme.fill2)
    }
}

struct SkeletonLine: View {
    let theme: ArcoTheme
    let width: CGFloat
    var height: CGFloat = 14
    var body: some View {
        Skeleton(theme: theme, radius: height / 2).frame(width: width, height: height)
    }
}

struct SkeletonPlayerHeader: View {
    let theme: ArcoTheme
    var body: some View {
        HStack(spacing: 10) {
            Skeleton(theme: theme, radius: 12).frame(width: 40, height: 40)
            VStack(alignment: .leading, spacing: 4) {
                SkeletonLine(theme: theme, width: 120)
                SkeletonLine(theme: theme, width: 180)
            }
            Spacer(minLength: 0)
        }
    }
}

/// 一行关键数据：数值大字在上，说明在下，每格等宽
struct StatStrip: View {
    let items: [(String, String)]
    var colors: [Color] = []
    let theme: ArcoTheme

    var body: some View {
        HStack(spacing: 0) {
            ForEach(items.indices, id: \.self) { i in
                VStack(spacing: 2) {
                    Text(items[i].1)
                        .font(.system(size: 18, weight: .heavy))
                        .foregroundColor(colors.indices.contains(i) ? colors[i] : theme.text1)
                        .lineLimit(1)
                    Text(items[i].0)
                        .font(.system(size: 12))
                        .foregroundColor(theme.text3)
                        .lineLimit(1)
                }
                .frame(maxWidth: .infinity)
            }
        }
    }
}

/**
 段位徽章：Valve 的段位图（OpenDota 托管），星星条叠在徽章下沿；冠绝只有徽章。
 rankTier = 阶数（1~8）× 10 + 星数；阶数不在范围内时什么都不画。
 */
struct RankMedal: View {
    let rankTier: Int?
    let leaderboardRank: Int?
    var size: CGFloat = 56
    let theme: ArcoTheme
    private let base = "https://www.opendota.com/assets/images/dota2/rank_icons/"

    var body: some View {
        Group {
            if let rt = rankTier {
                let tier = rt / 10
                let star = rt % 10
                if tier >= 1 && tier <= 8 {
                    ZStack(alignment: .top) {
                        FitImage(url: base + "rank_icon_\(tier).png")
                            .frame(width: size, height: size * 0.8)
                            .frame(maxHeight: .infinity, alignment: .top)
                        if tier < 8 && star >= 1 {
                            FitImage(url: base + "rank_star_\(star).png")
                                .frame(width: size, height: size * 0.6)
                                .offset(y: size * 0.56)
                        }
                    }
                    .frame(width: size, height: size * 1.1)
                    .accessibilityLabel(tier == 8 && leaderboardRank != nil ? "冠绝 #\(leaderboardRank ?? 0)" : "段位徽章")
                }
            }
        }
    }
}

/// 对局列表里的连胜 / 连败标记
struct MatchStreak {
    let text: String
    let win: Bool
}

/// 当前连胜 / 连败：从最近一场往回数，连续 2 场起才算
func currentStreak(_ matches: [MatchSummary]) -> (count: Int, win: Bool)? {
    guard let first = matches.first else { return nil }
    var n = 1
    while n < matches.count && matches[n].win == first.win { n += 1 }
    return n >= 2 ? (n, first.win) : nil
}

/// 对局列表（新→旧）里的连胜 / 连败标记：一段连续同结果的最新那一场标上 "N 连胜 / N 连败"（2 场起）
func matchStreaks(_ matches: [MatchSummary]) -> [String: MatchStreak] {
    var out: [String: MatchStreak] = [:]
    var i = 0
    while i < matches.count {
        let win = matches[i].win
        var n = 1
        while i + n < matches.count && matches[i + n].win == win { n += 1 }
        if n >= 2 {
            out[matches[i].matchId] = MatchStreak(text: "\(n) \(win ? "连胜" : "连败")", win: win)
        }
        i += n
    }
    return out
}

/// 对局行：英雄图、英雄名和胜负、连胜/连败标记、时间和开黑人数，右边是 KDA
struct MatchRow: View {
    let m: MatchSummary
    let meta: String
    let theme: ArcoTheme
    var streak: MatchStreak? = nil

    var body: some View {
        HStack(spacing: 10) {
            HeroTileView(short: m.heroShort, colorHex: m.heroColorHex, iconUrl: m.heroIconUrl)
            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 6) {
                    Text(m.heroName).font(.system(size: 15, weight: .semibold)).foregroundColor(theme.text1).lineLimit(1)
                    Text(m.win ? "胜" : "负")
                        .font(.system(size: 12, weight: .bold))
                        .foregroundColor(m.win ? theme.textGreen : theme.textRed)
                    if let s = streak {
                        Text(s.text)
                            .font(.system(size: 12, weight: .bold))
                            .foregroundColor(s.win ? theme.textGreen : theme.textRed)
                            .padding(.horizontal, 5)
                            .padding(.vertical, 1)
                            .background(s.win ? theme.greenBg : theme.redBg)
                            .clipShape(RoundedRectangle(cornerRadius: 6))
                    }
                    if m.mvp {
                        Text("MVP")
                            .font(.system(size: 12, weight: .heavy))
                            .foregroundColor(Color(hex: 0x1A1408))
                            .padding(.horizontal, 5)
                            .background(theme.gold)
                            .clipShape(RoundedRectangle(cornerRadius: 6))
                    }
                }
                Text(meta).font(.system(size: 12)).foregroundColor(theme.text3).lineLimit(1)
            }
            Spacer(minLength: 6)
            VStack(alignment: .trailing, spacing: 2) {
                Text("\(m.kills) / \(m.deaths) / \(m.assists)")
                    .font(.system(size: 15, weight: .bold))
                    .foregroundColor(theme.text1)
                    .lineLimit(1)
                Text("KDA \(m.kdaText) · \(m.duration)")
                    .font(.system(size: 12))
                    .foregroundColor(theme.text3)
                    .lineLimit(1)
            }
            Chevron(theme: theme)
        }
        .padding(.horizontal, 8)
        .padding(.vertical, 6)
        .frame(minHeight: 52)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(m.win ? theme.rowWin : theme.rowLoss)
        .clipShape(RoundedRectangle(cornerRadius: 12))
    }
}

/// 同英雄对比：把 OpenDota 的百分位写成"前 x%"，进前 20% 的标金色
struct BenchSentence: View {
    let columns: [(String, Int)]
    let theme: ArcoTheme

    private var sentence: Text {
        var t = Text("和同英雄玩家相比，这一局  ")
            .font(.system(size: 12))
            .foregroundColor(theme.text3)
        for (label, top) in columns {
            t = t + Text("\(label) ")
                .font(.system(size: 12))
                .foregroundColor(theme.text2)
                + Text("前 \(top)%")
                .font(.system(size: 13, weight: .bold))
                .foregroundColor(top <= 20 ? theme.goldText : theme.text1)
                + Text("   ")
                .font(.system(size: 12))
                .foregroundColor(theme.text3)
        }
        return t
    }

    var body: some View {
        sentence
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 10)
            .padding(.vertical, 6)
            .background(theme.fill1)
            .clipShape(RoundedRectangle(cornerRadius: 10))
    }
}

/// 分段切换（主色高亮的选中项），和 Android 的 ArcoSegmented 一样
struct ArcoSegmented: View {
    let options: [(String, String)]
    let selected: String
    let theme: ArcoTheme
    let onSelect: (String) -> Void

    var body: some View {
        HStack(spacing: 3) {
            ForEach(options, id: \.0) { key, label in
                Button {
                    onSelect(key)
                } label: {
                    Text(label)
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundColor(key == selected ? theme.blue : theme.text2)
                        .lineLimit(1)
                        .minimumScaleFactor(0.8)
                        .frame(maxWidth: .infinity)
                        .frame(minHeight: 32)
                        .background(key == selected ? theme.card : Color.clear)
                        .clipShape(RoundedRectangle(cornerRadius: 8))
                }
                .buttonStyle(.plain)
            }
        }
        .padding(3)
        .background(theme.fill2)
        .clipShape(RoundedRectangle(cornerRadius: 12))
    }
}

/// 圆角胶囊筛选按钮
struct FilterChipButton: View {
    let label: String
    let active: Bool
    let theme: ArcoTheme
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(label)
                .font(.system(size: 12, weight: active ? .semibold : .regular))
                .foregroundColor(active ? theme.blue : theme.text2)
                .lineLimit(1)
                .padding(.horizontal, 10)
                .padding(.vertical, 5)
                .background(active ? theme.blueBg : theme.card)
                .clipShape(Capsule())
                .overlay(Capsule().stroke(active ? theme.blue : theme.border, lineWidth: 1))
        }
        .buttonStyle(.plain)
    }
}

/// 全部 / 胜 / 负 的小开关
struct ResultSwitch: View {
    let selected: String
    let theme: ArcoTheme
    let onSelect: (String) -> Void

    var body: some View {
        HStack(spacing: 0) {
            ForEach([("all", "全部"), ("win", "胜"), ("loss", "负")], id: \.0) { key, label in
                Button {
                    onSelect(key)
                } label: {
                    Text(label)
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundColor(key == selected ? theme.text1 : theme.text2)
                        .padding(.horizontal, 8)
                        .frame(minHeight: 28)
                        .background(key == selected ? theme.card : Color.clear)
                        .clipShape(Capsule())
                }
                .buttonStyle(.plain)
            }
        }
        .padding(2)
        .background(theme.fill2)
        .clipShape(Capsule())
    }
}

/// 快捷入口的图标 + 文字（外面包 Button 或 NavigationLink）
struct QuickActionLabel: View {
    let label: String
    let icon: String
    let tone: String
    let theme: ArcoTheme

    var body: some View {
        let pair = theme.tagColors(tone)
        VStack(spacing: 4) {
            Image(systemName: icon)
                .font(.system(size: 18, weight: .semibold))
                .foregroundColor(pair.1)
                .frame(width: 44, height: 44)
                .background(pair.0)
                .clipShape(RoundedRectangle(cornerRadius: 14))
            Text(label)
                .font(.system(size: 12, weight: .semibold))
                .foregroundColor(theme.text2)
                .lineLimit(1)
        }
        .padding(.vertical, 2)
        .frame(maxWidth: .infinity)
    }
}

/// 本周战绩卡：头像、名字和段位在第一行，胜率大字 + 胜负条，下面是最近 8 场的英雄格子
struct WeekCard: View {
    let card: BoundAccountCard
    let theme: ArcoTheme

    var body: some View {
        let total = card.weekWin + card.weekLose
        let pct = total > 0 ? card.weekWin * 100 / total : 0
        VStack(alignment: .leading, spacing: 0) {
            NavigationLink(value: AppNavDest.player(card.account.accountId)) {
                HStack(spacing: 12) {
                    AvatarImage(url: card.avatarUrl, name: card.personaName, size: 48, circle: false, theme: theme)
                    VStack(alignment: .leading, spacing: 2) {
                        HStack(spacing: 8) {
                            Text(card.personaName)
                                .font(.system(size: 16, weight: .bold))
                                .foregroundColor(theme.text1)
                                .lineLimit(1)
                            ArcoTagView(text: card.account.alias, tone: card.account.isPrimary ? "blue" : "gray", theme: theme)
                        }
                        HStack(spacing: 6) {
                            Text(card.rankShort.isEmpty ? "未定级" : card.rankShort)
                                .font(.system(size: 12, weight: .semibold))
                                .foregroundColor(theme.goldText)
                            if let mmr = card.displayMmr {
                                Text("·").font(.system(size: 12)).foregroundColor(theme.text4)
                                Text("≈\(mmr) 分").font(.system(size: 12)).foregroundColor(theme.text3)
                            }
                        }
                    }
                    Spacer(minLength: 4)
                    HStack(spacing: 0) {
                        Text("\(card.weekWin) 胜")
                            .font(.system(size: 13, weight: .bold))
                            .foregroundColor(theme.textGreen)
                        Text(" / ").font(.system(size: 13)).foregroundColor(theme.text4)
                        Text("\(card.weekLose) 负")
                            .font(.system(size: 13, weight: .bold))
                            .foregroundColor(theme.textRed)
                    }
                    .lineLimit(1)
                    Chevron(theme: theme)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            Spacer().frame(height: 10)
            HStack(alignment: .bottom, spacing: 8) {
                Text(total > 0 ? "\(pct)%" : "--")
                    .font(.system(size: 24, weight: .heavy))
                    .foregroundColor(total == 0 ? theme.text3 : (pct >= 50 ? theme.textGreen : theme.textRed))
                Text("本周胜率").font(.system(size: 12)).foregroundColor(theme.text3).padding(.bottom, 4)
                if let s = currentStreak(card.recentMatches) {
                    ArcoTagView(text: "\(s.count) \(s.win ? "连胜" : "连败")", tone: s.win ? "green" : "red", theme: theme)
                        .padding(.bottom, 2)
                }
                Spacer(minLength: 0)
            }
            Spacer().frame(height: 6)
            SplitWinBarView(win: card.weekWin, lose: card.weekLose, theme: theme)
            if !card.recentMatches.isEmpty {
                Spacer().frame(height: 10)
                LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 4), count: 10), spacing: 4) {
                    ForEach(Array(card.recentMatches.prefix(10))) { m in
                        NavigationLink(value: AppNavDest.match(m.matchId)) {
                            HeroFormTile(m: m, theme: theme)
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(theme.card)
        .clipShape(RoundedRectangle(cornerRadius: 16))
    }
}

/// 小号：一行摘要卡（完整本周战绩卡只给主号，突出主号）
struct MiniAccountCard: View {
    let card: BoundAccountCard
    let theme: ArcoTheme

    var body: some View {
        NavigationLink(value: AppNavDest.player(card.account.accountId)) {
            HStack(spacing: 10) {
                AvatarImage(url: card.avatarUrl, name: card.personaName, size: 36, circle: false, theme: theme)
                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 6) {
                        Text(card.personaName)
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundColor(theme.text1)
                            .lineLimit(1)
                        ArcoTagView(text: card.account.alias, tone: "gray", theme: theme)
                    }
                    HStack(spacing: 6) {
                        Text(card.rankShort.isEmpty ? "未定级" : card.rankShort)
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundColor(theme.goldText)
                        if let mmr = card.displayMmr {
                            Text("·").font(.system(size: 12)).foregroundColor(theme.text4)
                            Text("≈\(mmr) 分").font(.system(size: 12)).foregroundColor(theme.text3)
                        }
                    }
                }
                Spacer(minLength: 4)
                HStack(spacing: 0) {
                    Text("\(card.weekWin) 胜")
                        .font(.system(size: 13, weight: .bold))
                        .foregroundColor(theme.textGreen)
                    Text(" / ").font(.system(size: 13)).foregroundColor(theme.text4)
                    Text("\(card.weekLose) 负")
                        .font(.system(size: 13, weight: .bold))
                        .foregroundColor(theme.textRed)
                }
                .lineLimit(1)
                Chevron(theme: theme)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 10)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(theme.card)
            .clipShape(RoundedRectangle(cornerRadius: 16))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

struct WeekCardSkeleton: View {
    let theme: ArcoTheme
    var body: some View {
        ArcoCard(theme: theme, spacing: 0) {
            SkeletonPlayerHeader(theme: theme)
            Spacer().frame(height: 14)
            SkeletonLine(theme: theme, width: 96, height: 24)
            Spacer().frame(height: 10)
            Skeleton(theme: theme, radius: 999).frame(height: 8)
        }
    }
}

/// 职业选手的一排：首页 / 发现页只摆前 10 位，点「全部」进职业选手榜
struct ProStripCard: View {
    let scene: ProScene?
    let theme: ArcoTheme

    var body: some View {
        let pros: [ProPlayer] = Array((scene?.players ?? []).prefix(10))
        ArcoCard(theme: theme, spacing: 0) {
            if pros.isEmpty {
                HStack(spacing: 10) {
                    ForEach(0..<4, id: \.self) { _ in
                        VStack(spacing: 4) {
                            Skeleton(theme: theme, radius: 18).frame(width: 36, height: 36)
                            SkeletonLine(theme: theme, width: 48, height: 12)
                        }
                    }
                    Spacer(minLength: 0)
                }
            } else {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 10) {
                        ForEach(pros) { p in
                            NavigationLink(value: AppNavDest.player(p.accountId)) {
                                VStack(spacing: 4) {
                                    AvatarImage(url: p.avatarUrl, name: p.name, size: 36, circle: true, theme: theme)
                                    Text(p.name)
                                        .font(.system(size: 12, weight: .semibold))
                                        .foregroundColor(theme.text1)
                                        .lineLimit(1)
                                    Text(scene?.teamName(of: p.accountId) ?? "")
                                        .font(.system(size: 12))
                                        .foregroundColor(theme.text3)
                                        .lineLimit(1)
                                }
                                .frame(width: 56)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            }
        }
    }
}

/// 队标放在"对角一半白、一半灰"的小方块里：队标有的按白底设计、有的按深色底设计，这样两种都看得见
struct TeamLogoView: View {
    let team: ProTeam

    private var logoText: String {
        let base = team.tag.isEmpty ? team.name : team.tag
        let filtered = String(base.filter { $0.isLetter || $0.isNumber }.prefix(3)).uppercased()
        return filtered.isEmpty ? "?" : filtered
    }

    var body: some View {
        ZStack {
            LinearGradient(colors: [Color(hex: 0xFFFFFF), Color(hex: 0xC4BEB5)], startPoint: .topLeading, endPoint: .bottomTrailing)
            if !team.logoUrl.isEmpty, let u = URL(string: team.logoUrl) {
                AsyncImage(url: u) { phase in
                    if case .success(let img) = phase {
                        img.resizable().scaledToFit().padding(3)
                    } else {
                        Text(logoText).font(.system(size: 12, weight: .heavy)).foregroundColor(Color(hex: 0x1A1715)).lineLimit(1)
                    }
                }
            } else {
                Text(logoText).font(.system(size: 12, weight: .heavy)).foregroundColor(Color(hex: 0x1A1715)).lineLimit(1)
            }
        }
        .frame(width: 32, height: 32)
        .clipShape(RoundedRectangle(cornerRadius: 8))
    }
}
