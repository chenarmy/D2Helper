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
                CachedAsyncImage(url: u) { phase in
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
            CachedAsyncImage(url: u) { phase in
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
        HStack(spacing: 7) {
            Capsule()
                .fill(theme.accentFill)
                .frame(width: 3, height: 14)
            Text(title).font(.system(size: 15, weight: .bold)).foregroundColor(theme.text1)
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
        .padding(.top, 4)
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

/// MVP 的金框 + 呼吸光晕（近 20 场的格子、对局行里的英雄图共用）：光晕一明一暗之间循环。
/// 只在内容外面画阴影和描边，不占布局尺寸，所以不会把格子 / 英雄图撑大；
/// 系统开了"减弱动态效果"时不起动画，只留一条静态的金框。
struct MvpGlowModifier: ViewModifier {
    /// 是否 MVP：只有 MVP 才有金框和动画
    let active: Bool
    /// 和被包住的那一块的圆角一致，描边才贴着边
    let cornerRadius: CGFloat
    let theme: ArcoTheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    // 呼吸光晕的相位：一明一暗之间循环
    @State private var glow = false

    func body(content: Content) -> some View {
        content
            .shadow(
                color: active && !reduceMotion ? theme.gold.opacity(glow ? 0.8 : 0.15) : Color.clear,
                radius: glow ? 6 : 2
            )
            // 描边：动画时在 0.7 ↔ 1 之间呼吸；减弱动态效果时固定成一条完整的金框
            .overlay(
                RoundedRectangle(cornerRadius: cornerRadius)
                    .stroke(active ? theme.gold.opacity((glow || reduceMotion) ? 1 : 0.7) : Color.clear, lineWidth: 2)
            )
            .onAppear {
                guard active, !reduceMotion else { return }
                withAnimation(.easeInOut(duration: 1.4).repeatForever(autoreverses: true)) { glow = true }
            }
    }
}

extension View {
    /// MVP 的金框 + 呼吸光晕，见 MvpGlowModifier
    func mvpGlow(active: Bool, cornerRadius: CGFloat, theme: ArcoTheme) -> some View {
        modifier(MvpGlowModifier(active: active, cornerRadius: cornerRadius, theme: theme))
    }
}

/// 近 20 场的一格：英雄图铺满正方形，赢绿框、输红框、MVP 金框（带呼吸光晕，见 mvpGlow）
struct HeroFormTile: View {
    let m: MatchSummary
    let theme: ArcoTheme

    var body: some View {
        let frame = m.win ? theme.green : theme.red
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
        // MVP：金框 + 呼吸光晕（不写字），由 mvpGlow 画；系统开了"减弱动态效果"时只保留金框
        .overlay(RoundedRectangle(cornerRadius: 10).stroke(m.mvp ? Color.clear : frame, lineWidth: 2))
        .mvpGlow(active: m.mvp, cornerRadius: 10, theme: theme)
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
        .clipShape(RoundedRectangle(cornerRadius: 11))
        .overlay(RoundedRectangle(cornerRadius: 11).stroke(top ? theme.gold : Color.white.opacity(0.10), lineWidth: top ? 1.5 : 0.75))
        .overlay(alignment: .bottomLeading) {
            VStack(alignment: .leading, spacing: 1) {
                Text(name).font(.system(size: 12, weight: .bold)).foregroundColor(.white).lineLimit(1)
                HStack(alignment: .bottom, spacing: 3) {
                    Text(rateText)
                        .font(.system(size: 12.5, weight: .heavy))
                        .monospacedDigit()
                        .foregroundColor(up ? Color(hex: 0x6BEA96) : Color(hex: 0xFF857C))
                        .lineLimit(1)
                    Text(role)
                        .font(.system(size: 10))
                        .foregroundColor(Color.white.opacity(0.82))
                        .lineLimit(1)
                }
            }
            .padding(5)
        }
        .overlay(alignment: .topLeading) {
            Text("\(rank)")
                .font(.system(size: 10, weight: .heavy))
                .foregroundColor(top ? Color(hex: 0x1A1408) : Color.white)
                .padding(.horizontal, 5)
                .padding(.vertical, 1)
                .background(top ? theme.gold : Color.black.opacity(0.5))
                .clipShape(Capsule())
                .padding(4)
        }
        .overlay(alignment: .topTrailing) {
            if !picksText.isEmpty {
                Text(picksText)
                    .font(.system(size: 9.5, weight: .semibold))
                    .foregroundColor(Color.white.opacity(0.92))
                    .lineLimit(1)
                    .padding(.horizontal, 4)
                    .padding(.vertical, 1)
                    .background(Color.black.opacity(0.5))
                    .clipShape(Capsule())
                    .padding(4)
            }
        }
    }
}

/// 右箭头；对局列表 / 擅长英雄那种紧凑的行传 14
struct Chevron: View {
    let theme: ArcoTheme
    var size: CGFloat = 12
    var body: some View {
        Image(systemName: "chevron.right")
            .font(.system(size: size, weight: .semibold))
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
            .font(.system(size: 15, weight: .semibold))
            .foregroundColor(pair.1)
            .frame(width: 36, height: 36)
            .background(pair.0)
            .clipShape(RoundedRectangle(cornerRadius: 10))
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
        HStack(spacing: 12) {
            RowIcon(icon: icon, tone: tone, theme: theme)
            VStack(alignment: .leading, spacing: 3) {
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
        .padding(.vertical, 4)
        .frame(minHeight: 54)
    }
}

/// 空状态：一句话标题 + 一句说明
struct EmptyStateView: View {
    let title: String
    let text: String
    let theme: ArcoTheme

    var body: some View {
        VStack(spacing: 6) {
            Text(title).font(.system(size: 15, weight: .semibold)).foregroundColor(theme.text2)
            Text(text).font(.system(size: 13)).foregroundColor(theme.text3).multilineTextAlignment(.center).lineSpacing(4)
        }
        .frame(maxWidth: .infinity)
        .padding(.horizontal, 16)
        .padding(.vertical, 28)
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
                if i > 0 {
                    Rectangle().fill(theme.border).frame(width: 0.5, height: 26)
                }
                VStack(spacing: 4) {
                    Text(items[i].1)
                        .font(.system(size: 20, weight: .heavy))
                        .monospacedDigit()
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
        .padding(.vertical, 10)
        .background(theme.fill1)
        .clipShape(RoundedRectangle(cornerRadius: 12))
        .overlay(RoundedRectangle(cornerRadius: 12).stroke(theme.border.opacity(0.65), lineWidth: 0.5))
    }
}

/**
 * 段位徽章（v1.5.0）：内置的段位图 RankMedal1…8（先锋 … 冠绝，OpenDota 的段位图标缩小后随 App 打包；冠绝百名 /
 * 十名以内用 RankMedal8b / RankMedal8c）+ 同尺寸叠在上面的星图 RankStar1…5（每张是一整幅画布、顶部弧形排着 N 颗星，
 * 和 OpenDota 的摆法一致：左上角对齐叠放，星星弧在徽章上沿）；冠绝没有星，有名次时在下面写 "#名次"。
 * rankTier = 阶数（1~8）× 10 + 星数（见 DotaMeta.rankMedal）；未定级（< 10）时什么都不画。
 */
struct RankMedal: View {
    let rankTier: Int?
    let leaderboardRank: Int?
    /// 徽章边长（星图和徽章同边长）
    var size: CGFloat = 56
    let theme: ArcoTheme

    var body: some View {
        if let medal = DotaMeta.rankMedal(rankTier: rankTier, leaderboardRank: leaderboardRank) {
            VStack(spacing: 0) {
                // 徽章和星图同尺寸、左上角对齐叠放（星图的 256 画布顶部弧形排着星，和 OpenDota 的摆法一致）
                ZStack(alignment: .topLeading) {
                    Image("RankMedal\(medal.tier)\(medal.variant)")
                        .resizable()
                        .scaledToFit()
                        .frame(width: size, height: size)
                        .accessibilityLabel(DotaMeta.decodeRankTier(rankTier, leaderboardRank: leaderboardRank).rankName)
                    if medal.star > 0 {
                        Image("RankStar\(medal.star)")
                            .resizable()
                            .scaledToFit()
                            .frame(width: size, height: size)
                    }
                }
                if medal.tier == 8, let rank = leaderboardRank, rank > 0 {
                    Text("#\(rank)")
                        .font(.system(size: max(9, size * 0.18), weight: .bold))
                        .foregroundColor(theme.textRed)
                        .lineLimit(1)
                        .minimumScaleFactor(0.7)
                        .padding(.top, 1)
                }
            }
        }
    }
}

/// 徽章 + 文字（首页账号卡、玩家资料卡、对局行、好友列表里用）；未定级时只有文字
struct RankMedalRow: View {
    let rankTier: Int?
    let leaderboardRank: Int?
    let text: String
    var size: CGFloat = 22
    /// 文字颜色，默认是段位的金色
    var color: Color? = nil
    let theme: ArcoTheme

    var body: some View {
        HStack(spacing: 4) {
            RankMedal(rankTier: rankTier, leaderboardRank: leaderboardRank, size: size, theme: theme)
            Text(text)
                .font(.system(size: 12, weight: .semibold))
                .foregroundColor(color ?? theme.goldText)
                .lineLimit(1)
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

/// 对局行：英雄图、英雄名和胜负、连胜/连败标记、时间和开黑人数，右边是 KDA。
/// 英雄图 48×28，横向内边距和各项之间的间距都是 8pt，把宽度留给英雄名。
/// MVP 不再在标题行里写字，由英雄图自己表示：金框 + 呼吸光晕（和近 20 场的格子一样，见 mvpGlow）。
struct MatchRow: View {
    let m: MatchSummary
    let meta: String
    let theme: ArcoTheme
    var streak: MatchStreak? = nil

    var body: some View {
        HStack(spacing: 8) {
            HeroTileView(
                short: m.heroShort,
                colorHex: m.heroColorHex,
                iconUrl: m.heroIconUrl,
                width: 48,
                height: 28,
                cornerRadius: 8
            )
            .mvpGlow(active: m.mvp, cornerRadius: 8, theme: theme)
            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 6) {
                    // 只有英雄名可以让位（放不下时末尾省略）；胜负和连胜标记保持完整，不被挤成"6…"
                    Text(m.heroName).font(.system(size: 15, weight: .semibold)).foregroundColor(theme.text1).lineLimit(1)
                    Text(m.win ? "胜" : "负")
                        .font(.system(size: 12, weight: .bold))
                        .foregroundColor(m.win ? theme.textGreen : theme.textRed)
                        .fixedSize()
                    if let s = streak {
                        Text(s.text)
                            .font(.system(size: 12, weight: .bold))
                            .foregroundColor(s.win ? theme.textGreen : theme.textRed)
                            .padding(.horizontal, 5)
                            .padding(.vertical, 1)
                            .background(s.win ? theme.greenBg : theme.redBg)
                            .clipShape(RoundedRectangle(cornerRadius: 6))
                            .fixedSize()
                    }
                }
                Text(meta).font(.system(size: 12)).foregroundColor(theme.text3).lineLimit(1)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            // 右边一列按内容宽度放、不压缩（和网页 / Android 一致）：中间一列吃掉剩下的宽度
            VStack(alignment: .trailing, spacing: 3) {
                Text("\(m.kills) / \(m.deaths) / \(m.assists)")
                    .font(.system(size: 15, weight: .bold))
                    .monospacedDigit()
                    .foregroundColor(theme.text1)
                    .lineLimit(1)
                Text("KDA \(m.kdaText) · \(m.duration)")
                    .font(.system(size: 12))
                    .monospacedDigit()
                    .foregroundColor(theme.text3)
                    .lineLimit(1)
            }
            .fixedSize()
            Chevron(theme: theme, size: 14)
        }
        .padding(.leading, 11)
        .padding(.trailing, 8)
        .padding(.vertical, 9)
        .frame(minHeight: 58)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(m.win ? theme.rowWin : theme.rowLoss)
        .overlay(alignment: .leading) {
            Rectangle()
                .fill(m.win ? theme.green : theme.red)
                .frame(width: 3)
        }
        .clipShape(RoundedRectangle(cornerRadius: 14))
        .overlay(
            RoundedRectangle(cornerRadius: 14)
                .stroke((m.win ? theme.green : theme.red).opacity(0.22), lineWidth: 0.75)
        )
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
            .lineSpacing(3)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 12)
            .padding(.vertical, 9)
            .background(theme.fill1)
            .clipShape(RoundedRectangle(cornerRadius: 12))
            .overlay(RoundedRectangle(cornerRadius: 12).stroke(theme.border.opacity(0.5), lineWidth: 0.5))
    }
}

/// 分段切换（主色高亮的选中项），和 Android 的 ArcoSegmented 一样
struct ArcoSegmented: View {
    let options: [(String, String)]
    let selected: String
    let theme: ArcoTheme
    let onSelect: (String) -> Void

    var body: some View {
        HStack(spacing: 4) {
            ForEach(options, id: \.0) { key, label in
                Button {
                    onSelect(key)
                } label: {
                    Text(label)
                        .font(.system(size: 13.5, weight: .semibold))
                        .foregroundColor(key == selected ? theme.blue : theme.text2)
                        .lineLimit(1)
                        .minimumScaleFactor(0.8)
                        .frame(maxWidth: .infinity)
                        .frame(minHeight: 36)
                        .background(key == selected ? theme.card : Color.clear)
                        .clipShape(RoundedRectangle(cornerRadius: 10))
                        .overlay(
                            RoundedRectangle(cornerRadius: 10)
                                .stroke(key == selected ? theme.gold.opacity(0.28) : Color.clear, lineWidth: 0.75)
                        )
                        .shadow(color: key == selected && !theme.dark ? Color(hex: 0x1A1715, opacity: 0.06) : .clear, radius: 3, x: 0, y: 1)
                }
                .buttonStyle(.plain)
            }
        }
        .padding(4)
        .background(theme.fill2)
        .clipShape(RoundedRectangle(cornerRadius: 14))
        .overlay(RoundedRectangle(cornerRadius: 14).stroke(theme.border.opacity(0.6), lineWidth: 0.5))
    }
}

/// 下划线页签（玩家页的 5 个子页签用）：各项平分一行、不横向滚动，窄屏上最后一项也不会被截掉。
/// 选中项的文字用 text1，下面一条铺满该项宽度的金色下划线；整条下面有一条细线
struct UnderlineTabBar: View {
    let tabs: [(String, String)]
    let selected: String
    let theme: ArcoTheme
    let onSelect: (String) -> Void

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 0) {
                ForEach(tabs, id: \.0) { key, label in
                    tabButton(key: key, label: label)
                }
            }
            RowDivider(theme: theme)
        }
    }

    private func tabButton(key: String, label: String) -> some View {
        let active = key == selected
        return Button {
            onSelect(key)
        } label: {
            VStack(spacing: 0) {
                Text(label)
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundColor(active ? theme.text1 : theme.text3)
                    .lineLimit(1)
                    // 375pt 宽的屏幕上每项有 65pt，四个字 56pt 放得下；更窄时才缩到 13pt，再窄才省略
                    .minimumScaleFactor(13.0 / 14.0)
                    .frame(maxWidth: .infinity)
                    .padding(.top, 11)
                    .padding(.bottom, 9)
                // 选中项的下划线：铺满这一项的宽度；没选中时留同样高度的空位，各项高度才一致
                Capsule()
                    .fill(active ? theme.accentFill : Color.clear)
                    .frame(height: 2.5)
            }
            .frame(maxWidth: .infinity)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .frame(maxWidth: .infinity)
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
                .font(.system(size: 13, weight: active ? .semibold : .regular))
                .foregroundColor(active ? theme.blue : theme.text2)
                .lineLimit(1)
                .padding(.horizontal, 12)
                .padding(.vertical, 7)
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
        VStack(spacing: 6) {
            Image(systemName: icon)
                .font(.system(size: 20, weight: .semibold))
                .foregroundColor(pair.1)
                .frame(width: 48, height: 48)
                .background(pair.0)
                .clipShape(RoundedRectangle(cornerRadius: 15))
            Text(label)
                .font(.system(size: 12, weight: .semibold))
                .foregroundColor(theme.text2)
                .lineLimit(1)
        }
        .padding(.vertical, 4)
        .frame(maxWidth: .infinity)
    }
}

/// 最近 10 场战绩卡：头像、名字和段位在第一行，最近 10 场胜率大字 + 胜负条，下面是最近 10 场的英雄格子
struct WeekCard: View {
    let card: BoundAccountCard
    let theme: ArcoTheme

    var body: some View {
        let recent10 = Array(card.recentMatches.prefix(10))
        let win = recent10.filter(\.win).count
        let lose = recent10.count - win
        let total = win + lose
        let pct = total > 0 ? Int((Double(win) * 100.0 / Double(total)).rounded()) : 0
        VStack(alignment: .leading, spacing: 0) {
            NavigationLink(value: AppNavDest.player(card.account.accountId)) {
                HStack(spacing: 12) {
                    AvatarImage(url: card.avatarUrl, name: card.personaName, size: 48, circle: false, theme: theme)
                        .overlay(RoundedRectangle(cornerRadius: 14.4).stroke(theme.gold.opacity(0.55), lineWidth: 1.5))
                    VStack(alignment: .leading, spacing: 2) {
                        HStack(spacing: 8) {
                            Text(card.personaName)
                                .font(.system(size: 16, weight: .bold))
                                .foregroundColor(theme.text1)
                                .lineLimit(1)
                            ArcoTagView(text: card.account.alias, tone: card.account.isPrimary ? "blue" : "gray", theme: theme)
                        }
                        HStack(spacing: 6) {
                            RankMedalRow(rankTier: card.rankTier, leaderboardRank: card.leaderboardRank, text: card.rankShort.isEmpty ? "未定级" : card.rankShort, size: 22, theme: theme)
                            if let mmr = card.displayMmr {
                                Text("·").font(.system(size: 12)).foregroundColor(theme.text4)
                                Text("≈\(mmr) 分").font(.system(size: 12)).foregroundColor(theme.text3)
                            }
                        }
                    }
                    Spacer(minLength: 4)
                    HStack(spacing: 0) {
                        Text("\(win) 胜")
                            .font(.system(size: 13, weight: .bold))
                            .monospacedDigit()
                            .foregroundColor(theme.textGreen)
                        Text(" / ").font(.system(size: 13)).foregroundColor(theme.text4)
                        Text("\(lose) 负")
                            .font(.system(size: 13, weight: .bold))
                            .monospacedDigit()
                            .foregroundColor(theme.textRed)
                    }
                    .lineLimit(1)
                    Chevron(theme: theme)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            Spacer().frame(height: 14)
            HStack(alignment: .bottom, spacing: 8) {
                Text(total > 0 ? "\(pct)%" : "--")
                    .font(.system(size: 30, weight: .heavy))
                    .monospacedDigit()
                    .foregroundColor(total == 0 ? theme.text3 : (pct >= 50 ? theme.textGreen : theme.textRed))
                Text("最近 10 场").font(.system(size: 12)).foregroundColor(theme.text3).padding(.bottom, 6)
                if let s = currentStreak(recent10) {
                    ArcoTagView(text: "\(s.count) \(s.win ? "连胜" : "连败")", tone: s.win ? "green" : "red", theme: theme)
                        .padding(.bottom, 4)
                }
                Spacer(minLength: 0)
            }
            Spacer().frame(height: 8)
            SplitWinBarView(win: win, lose: lose, theme: theme)
            if !recent10.isEmpty {
                Spacer().frame(height: 12)
                LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 5), count: 10), spacing: 5) {
                    ForEach(recent10) { m in
                        NavigationLink(value: AppNavDest.match(m.matchId)) {
                            HeroFormTile(m: m, theme: theme)
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        }
        .padding(16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            ZStack(alignment: .top) {
                theme.card
                LinearGradient(
                    colors: [theme.gold.opacity(theme.dark ? 0.12 : 0.08), Color.clear],
                    startPoint: .top,
                    endPoint: .bottom
                )
                .frame(height: 76)
            }
        )
        .clipShape(RoundedRectangle(cornerRadius: 18))
        .overlay(
            RoundedRectangle(cornerRadius: 18)
                .stroke(theme.dark ? Color(hex: 0xFFE1AA, opacity: 0.09) : theme.border.opacity(0.85), lineWidth: 0.75)
        )
        .shadow(color: theme.dark ? .clear : Color(hex: 0x1A1715, opacity: 0.045), radius: 10, x: 0, y: 3)
    }
}

/// 小号：一行摘要卡（完整战绩卡只给主号，突出主号）
struct MiniAccountCard: View {
    let card: BoundAccountCard
    let theme: ArcoTheme

    var body: some View {
        let recent10 = Array(card.recentMatches.prefix(10))
        let win = recent10.filter(\.win).count
        let lose = recent10.count - win
        NavigationLink(value: AppNavDest.player(card.account.accountId)) {
            HStack(spacing: 12) {
                AvatarImage(url: card.avatarUrl, name: card.personaName, size: 40, circle: false, theme: theme)
                VStack(alignment: .leading, spacing: 3) {
                    HStack(spacing: 6) {
                        Text(card.personaName)
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundColor(theme.text1)
                            .lineLimit(1)
                        ArcoTagView(text: card.account.alias, tone: "gray", theme: theme)
                    }
                    HStack(spacing: 6) {
                        RankMedalRow(rankTier: card.rankTier, leaderboardRank: card.leaderboardRank, text: card.rankShort.isEmpty ? "未定级" : card.rankShort, size: 22, theme: theme)
                        if let mmr = card.displayMmr {
                            Text("·").font(.system(size: 12)).foregroundColor(theme.text4)
                            Text("≈\(mmr) 分").font(.system(size: 12)).foregroundColor(theme.text3)
                        }
                    }
                }
                Spacer(minLength: 4)
                HStack(spacing: 0) {
                    Text("\(win) 胜")
                        .font(.system(size: 13, weight: .bold))
                        .monospacedDigit()
                        .foregroundColor(theme.textGreen)
                    Text(" / ").font(.system(size: 13)).foregroundColor(theme.text4)
                    Text("\(lose) 负")
                        .font(.system(size: 13, weight: .bold))
                        .monospacedDigit()
                        .foregroundColor(theme.textRed)
                }
                .lineLimit(1)
                Chevron(theme: theme)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 13)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(theme.card)
            .clipShape(RoundedRectangle(cornerRadius: 18))
            .overlay(
                RoundedRectangle(cornerRadius: 18)
                    .stroke(theme.dark ? Color(hex: 0xFFE1AA, opacity: 0.07) : theme.border.opacity(0.85), lineWidth: 0.75)
            )
            .shadow(color: theme.dark ? .clear : Color(hex: 0x1A1715, opacity: 0.04), radius: 10, x: 0, y: 3)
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

/// 把一个视图的宽度限制在 minWidth...maxWidth 之间，同时让里面的文字照常截断：
/// 先问它想要多宽，超过上限就按上限再问一次。横向滚动里系统不给宽度，
/// 直接用 frame(maxWidth:) 时文字不会截断，只会溢出盖到旁边一格
private struct WidthCappedLayout: Layout {
    let minWidth: CGFloat
    let maxWidth: CGFloat

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = fittedWidth(subviews)
        guard let subview = subviews.first else { return CGSize(width: width, height: 0) }
        let height = subview.sizeThatFits(ProposedViewSize(width: width, height: proposal.height)).height
        return CGSize(width: width, height: height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        guard let subview = subviews.first else { return }
        let width = fittedWidth(subviews)
        subview.place(
            at: CGPoint(x: bounds.midX - width / 2, y: bounds.minY),
            anchor: .topLeading,
            proposal: ProposedViewSize(width: width, height: bounds.height)
        )
    }

    /// 这一块的宽度：内容想要的宽度，夹在 minWidth 和 maxWidth 之间
    private func fittedWidth(_ subviews: Subviews) -> CGFloat {
        let wanted = subviews.first?.sizeThatFits(.unspecified).width ?? 0
        return min(max(wanted, minWidth), maxWidth)
    }
}

/// 一排头像里的一格（首页"最近查看"、首页 / 发现页的"职业选手"共用）：36pt 的圆头像、名字、一行小字，都居中。
/// 宽度跟着内容走：最窄 56、最宽 96——短名字（Team Yandex）不再被截断，长名字到 96 封顶、末尾省略
struct AvatarStripChip: View {
    let avatarUrl: String
    let name: String
    let sub: String
    let theme: ArcoTheme

    var body: some View {
        WidthCappedLayout(minWidth: 56, maxWidth: 96) {
            VStack(spacing: 4) {
                AvatarImage(url: avatarUrl, name: name, size: 36, circle: true, theme: theme)
                Text(name)
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundColor(theme.text1)
                    .lineLimit(1)
                    .truncationMode(.tail)
                Text(sub)
                    .font(.system(size: 12))
                    .foregroundColor(theme.text3)
                    .lineLimit(1)
                    .truncationMode(.tail)
            }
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
                                AvatarStripChip(
                                    avatarUrl: p.avatarUrl,
                                    name: p.name,
                                    sub: scene?.teamName(of: p.accountId) ?? "",
                                    theme: theme
                                )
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
                CachedAsyncImage(url: u) { phase in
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
