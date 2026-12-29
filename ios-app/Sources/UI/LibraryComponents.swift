import SwiftUI

/*
 * 英雄资料 / 物品资料（v1.5.0）共用的小组件：英雄榜的分级标记、变化幅度、细横条，物品图标 / 胶囊，自动换行布局。
 * 圆角 / 字号沿用 ArenaComponents 的规则：方格 12、控件 10、正文不小于 12pt。
 */

/// 英雄榜的分级标记：T0 橙 / T1 蓝 / T2 绿 / T3 灰；场次不足没分级时是灰色底的 "—"
struct TierBadgeView: View {
    let tier: String
    let theme: ArcoTheme

    private var tone: String {
        switch tier {
        case "T0": return "orange"
        case "T1": return "blue"
        case "T2": return "green"
        default: return "gray"
        }
    }

    var body: some View {
        let pair = theme.tagColors(tone)
        Text(tier.isEmpty ? "—" : tier)
            .font(.system(size: 11, weight: .heavy))
            .foregroundColor(pair.1)
            .frame(width: 30)
            .padding(.vertical, 3)
            .background(pair.0)
            .clipShape(RoundedRectangle(cornerRadius: 6))
    }
}

/// 胜率 / 选择率相对前 3 天的变化（HeroLibrary.computeTrends）：▲ 绿 / ▼ 红；没有数据（或为 0）时什么都不画
struct TrendText: View {
    let value: Double?
    let theme: ArcoTheme

    var body: some View {
        if let v = value, v != 0 {
            Text((v > 0 ? "▲ +" : "▼ ") + DotaMeta.fmt1(v) + "%")
                .font(.system(size: 10, weight: .semibold))
                .foregroundColor(v > 0 ? theme.textGreen : theme.textRed)
                .lineLimit(1)
        }
    }
}

/// 一条细横条（英雄榜的胜率 / 选择率、出装时段的样本数）：长度 = fraction × 可用宽度，最少 3pt
struct ThinBar: View {
    let fraction: CGFloat
    let color: Color
    let theme: ArcoTheme
    var height: CGFloat = 4

    var body: some View {
        GeometryReader { geo in
            ZStack(alignment: .leading) {
                Capsule().fill(theme.fill2)
                Capsule()
                    .fill(color)
                    .frame(width: max(3, geo.size.width * (fraction.isFinite ? min(1, max(0, fraction)) : 0)))
            }
        }
        .frame(height: height)
    }
}

/// 资料卡里的小标题行：左边标题，右边一句说明（只在卡片里用，不带跳转）
struct CardCaption: View {
    let title: String
    var aside: String = ""
    let theme: ArcoTheme

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 8) {
            Text(title).font(.system(size: 14, weight: .bold)).foregroundColor(theme.text1)
            Spacer(minLength: 0)
            if !aside.isEmpty {
                Text(aside).font(.system(size: 12)).foregroundColor(theme.text3).lineLimit(1)
            }
        }
    }
}

/// 虚线分隔（属性表格每一行下面）
struct DashedLine: View {
    let theme: ArcoTheme

    var body: some View {
        GeometryReader { geo in
            Path { p in
                p.move(to: CGPoint(x: 0, y: 0))
                p.addLine(to: CGPoint(x: geo.size.width, y: 0))
            }
            .stroke(theme.border, style: StrokeStyle(lineWidth: 1, dash: [3, 3]))
        }
        .frame(height: 1)
    }
}

/// "标签 + 数值"的一行（英雄 / 物品的属性表格）：左边灰色标签，右边深色数值，下面一条虚线
struct StatLineView: View {
    let label: String
    let value: String
    let theme: ArcoTheme

    var body: some View {
        VStack(spacing: 3) {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                Text(label).font(.system(size: 12)).foregroundColor(theme.text3).lineLimit(1)
                Spacer(minLength: 0)
                Text(value).font(.system(size: 13, weight: .semibold)).foregroundColor(theme.text1).lineLimit(1)
            }
            DashedLine(theme: theme)
        }
        .padding(.vertical, 3)
    }
}

/// 物品图标方块（物品库的卡片、出装里的胶囊、合成关系里都用）：没有图标或加载失败时显示名字的前两个字
struct ItemIconBox: View {
    let iconUrl: String
    let name: String
    var width: CGFloat = 44
    var height: CGFloat = 33
    var radius: CGFloat = 6
    let theme: ArcoTheme

    var body: some View {
        ZStack {
            theme.fill2
            Text(String(name.prefix(2)))
                .font(.system(size: 11, weight: .semibold))
                .foregroundColor(theme.text3)
                .lineLimit(1)
            if !iconUrl.isEmpty, let url = URL(string: iconUrl) {
                CachedAsyncImage(url: url) { phase in
                    if case .success(let img) = phase {
                        img.resizable()
                            .scaledToFill()
                            .frame(width: width, height: height)
                            .clipped()
                    }
                }
            }
        }
        .frame(width: width, height: height)
        .clipShape(RoundedRectangle(cornerRadius: radius))
    }
}

/// 出装 / 合成关系里的物品胶囊：图标 + 名字（+ 可选的小字），点了进物品资料
struct ItemChipLink: View {
    let itemId: Int
    let name: String
    let iconUrl: String
    var extra: String = ""
    let theme: ArcoTheme

    var body: some View {
        NavigationLink(value: AppNavDest.item(itemId)) {
            HStack(spacing: 6) {
                ItemIconBox(iconUrl: iconUrl, name: name, width: 26, height: 20, radius: 4, theme: theme)
                Text(name)
                    .font(.system(size: 12))
                    .foregroundColor(theme.text1)
                    .lineLimit(1)
                if !extra.isEmpty {
                    Text(extra)
                        .font(.system(size: 11))
                        .foregroundColor(theme.text3)
                        .lineLimit(1)
                }
            }
            .padding(.leading, 4)
            .padding(.trailing, 10)
            .padding(.vertical, 4)
            .background(theme.fill1)
            .clipShape(Capsule())
            .contentShape(Capsule())
        }
        .buttonStyle(.plain)
    }
}

/// 物品库卡片左上角的推荐标记：出门 / 前期 / 后期
struct ItemSuggestTag: View {
    let text: String
    let theme: ArcoTheme

    var body: some View {
        let pair = theme.tagColors("blue")
        Text(text)
            .font(.system(size: 9, weight: .bold))
            .foregroundColor(pair.1)
            .padding(.horizontal, 4)
            .padding(.vertical, 1)
            .background(pair.0)
            .clipShape(RoundedRectangle(cornerRadius: 4))
    }
}

/// 自动换行的一排（标签、物品胶囊）：一行放不下就折到下一行。iOS 16 没有现成的流式布局
struct FlowLayout: Layout {
    var spacing: CGFloat = 6
    var lineSpacing: CGFloat = 6

    /// 每个子视图的左上角；maxWidth 为 nil 表示不限宽（一行全放下）
    private func layout(_ subviews: Subviews, maxWidth: CGFloat?) -> (points: [CGPoint], size: CGSize) {
        var points: [CGPoint] = []
        var x: CGFloat = 0
        var y: CGFloat = 0
        var rowHeight: CGFloat = 0
        var width: CGFloat = 0
        for sub in subviews {
            let size = sub.sizeThatFits(.unspecified)
            if let maxWidth = maxWidth, x > 0, x + spacing + size.width > maxWidth {
                x = 0
                y += rowHeight + lineSpacing
                rowHeight = 0
            }
            if x > 0 { x += spacing }
            points.append(CGPoint(x: x, y: y))
            x += size.width
            rowHeight = max(rowHeight, size.height)
            width = max(width, x)
        }
        return (points, CGSize(width: width, height: y + rowHeight))
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        layout(subviews, maxWidth: proposal.width).size
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let placed = layout(subviews, maxWidth: bounds.width)
        for (sub, point) in zip(subviews, placed.points) {
            sub.place(at: CGPoint(x: bounds.minX + point.x, y: bounds.minY + point.y), proposal: .unspecified)
        }
    }
}
