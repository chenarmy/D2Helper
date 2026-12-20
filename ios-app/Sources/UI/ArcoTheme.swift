import SwiftUI
import UIKit

extension Color {
    init(hex: UInt32, opacity: Double = 1.0) {
        let r = Double((hex >> 16) & 0xFF) / 255.0
        let g = Double((hex >> 8) & 0xFF) / 255.0
        let b = Double(hex & 0xFF) / 255.0
        self.init(.sRGB, red: r, green: g, blue: b, opacity: opacity)
    }
}

struct ArcoTheme {
    let dark: Bool
    var blue: Color { dark ? Color(hex: 0x3C7EFF) : Color(hex: 0x165DFF) }
    var blueBg: Color { dark ? Color(hex: 0x3C7EFF, opacity: 0.18) : Color(hex: 0xE8F3FF) }
    var green: Color { dark ? Color(hex: 0x23C343) : Color(hex: 0x00B42A) }
    var greenBg: Color { dark ? Color(hex: 0x23C343, opacity: 0.18) : Color(hex: 0xE8FFEA) }
    var red: Color { dark ? Color(hex: 0xF76560) : Color(hex: 0xF53F3F) }
    var redBg: Color { dark ? Color(hex: 0xF76560, opacity: 0.18) : Color(hex: 0xFFECE8) }
    var orange: Color { dark ? Color(hex: 0xFF9A2E) : Color(hex: 0xFF7D00) }
    var orangeBg: Color { dark ? Color(hex: 0xFF9A2E, opacity: 0.18) : Color(hex: 0xFFF7E8) }
    var purple: Color { dark ? Color(hex: 0xA871E3) : Color(hex: 0x722ED1) }
    var purpleBg: Color { dark ? Color(hex: 0xA871E3, opacity: 0.18) : Color(hex: 0xF5E8FF) }

    var canvas: Color { dark ? Color(hex: 0x17171A) : Color(hex: 0xF2F3F5) }
    var card: Color { dark ? Color(hex: 0x232324) : Color(hex: 0xFFFFFF) }
    var fill1: Color { dark ? Color(hex: 0x2A2A2C) : Color(hex: 0xF7F8FA) }
    var fill2: Color { dark ? Color(hex: 0x313134) : Color(hex: 0xF2F3F5) }
    var border: Color { dark ? Color(hex: 0x333336) : Color(hex: 0xE5E6EB) }
    var text1: Color { dark ? Color.white.opacity(0.92) : Color(hex: 0x1D2129) }
    var text2: Color { dark ? Color.white.opacity(0.70) : Color(hex: 0x4E5969) }
    var text3: Color { dark ? Color.white.opacity(0.48) : Color(hex: 0x86909C) }

    func tagColors(_ tone: String) -> (Color, Color) {
        switch tone {
        case "green": return (greenBg, green)
        case "red": return (redBg, red)
        case "orange": return (orangeBg, orange)
        case "purple": return (purpleBg, purple)
        case "gray": return (fill2, text2)
        default: return (blueBg, blue)
        }
    }
}

struct ArcoCard<Content: View>: View {
    let theme: ArcoTheme
    let content: Content

    init(theme: ArcoTheme, @ViewBuilder content: () -> Content) {
        self.theme = theme
        self.content = content()
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            content
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(theme.card)
        .cornerRadius(10)
        .overlay(RoundedRectangle(cornerRadius: 10).stroke(theme.border, lineWidth: 1))
    }
}

struct ArcoTagView: View {
    let text: String
    let tone: String
    let theme: ArcoTheme

    var body: some View {
        let pair = theme.tagColors(tone)
        Text(text)
            .font(.system(size: 11, weight: .medium))
            .foregroundColor(pair.1)
            .padding(.horizontal, 7)
            .padding(.vertical, 2)
            .background(pair.0)
            .cornerRadius(4)
            .lineLimit(1)
    }
}

struct AvatarBadgeView: View {
    let text: String
    var size: CGFloat = 38
    var circle: Bool = false
    let theme: ArcoTheme

    var body: some View {
        Text(String(text.prefix(2)))
            .font(.system(size: 13, weight: .bold))
            .foregroundColor(.white)
            .frame(width: size, height: size)
            .background(theme.blue)
            .clipShape(RoundedRectangle(cornerRadius: circle ? size / 2 : 8))
    }
}

struct HeroTileView: View {
    let short: String
    let colorHex: UInt32
    var iconUrl: String = ""

    var body: some View {
        ZStack {
            Color(hex: colorHex)
            Text(short)
                .font(.system(size: 10, weight: .bold))
                .foregroundColor(.white)
            if !iconUrl.isEmpty, let url = URL(string: iconUrl) {
                AsyncImage(url: url) { phase in
                    if case .success(let img) = phase {
                        img.resizable().scaledToFill()
                    }
                }
            }
        }
        .frame(width: 46, height: 28)
        .clipped()
        .cornerRadius(5)
    }
}

/// 出装：一排装备图标，依次是身上的 6 格、背包、中立物品（用一条细竖线和身上的装备隔开，不加文字和边框）。
/// 没有图标地址、或图标加载失败时，格子回退为装备名称的前两个字。
/// 点一下图标会通过 onTap 报出装备名称（浅色图标在小尺寸下不容易认出来）。
struct ItemBuildRowView: View {
    let items: [MatchItem]
    let theme: ArcoTheme
    var backpack: [MatchItem] = []
    var neutral: MatchItem? = nil
    var onTap: ((MatchItem) -> Void)? = nil

    // 10 件（6 + 3 背包 + 1 中立）全有时 30pt 的格子会超出小屏宽度，格子多时整体缩小
    private var iconSize: CGFloat {
        (items.count + backpack.count + (neutral == nil ? 0 : 1)) > 8 ? 27 : 30
    }

    var body: some View {
        HStack(spacing: 3) {
            // 用下标而不是 id：同一件装备可能重复出现
            ForEach(items.indices, id: \.self) { index in
                ItemIconView(item: items[index], theme: theme, size: iconSize, onTap: onTap)
            }
            if !backpack.isEmpty || neutral != nil {
                Rectangle().fill(theme.border).frame(width: 1, height: iconSize - 8).padding(.horizontal, 2)
                ForEach(backpack.indices, id: \.self) { index in
                    ItemIconView(item: backpack[index], theme: theme, size: iconSize, onTap: onTap)
                }
                if let neutral = neutral {
                    ItemIconView(item: neutral, theme: theme, size: iconSize, onTap: onTap)
                }
            }
            Spacer(minLength: 0)
        }
    }
}

struct ItemIconView: View {
    let item: MatchItem
    let theme: ArcoTheme
    var size: CGFloat = 30
    var onTap: ((MatchItem) -> Void)? = nil

    var body: some View {
        ZStack {
            theme.fill2
            Text(String(item.name.prefix(2)))
                .font(.system(size: 9, weight: .semibold))
                .foregroundColor(theme.text3)
            if !item.iconUrl.isEmpty, let url = URL(string: item.iconUrl) {
                AsyncImage(url: url) { phase in
                    if case .success(let img) = phase {
                        img.resizable().scaledToFit()
                    }
                }
            }
        }
        .frame(width: size, height: size)
        .clipShape(RoundedRectangle(cornerRadius: 5))
        .contentShape(RoundedRectangle(cornerRadius: 5))
        .onTapGesture { onTap?(item) }
    }
}

// MARK: - 数据图表（代替成行的文字数字）

/// 一条数据：名称 + 数值 + 横条。横条长度是本场 10 人里最大值的占比，一眼看出谁高谁低。
struct StatBarView: View {
    let label: String
    let value: String
    let fraction: CGFloat
    let color: Color
    let theme: ArcoTheme

    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            HStack {
                Text(label).font(.system(size: 10)).foregroundColor(theme.text3)
                Spacer(minLength: 2)
                Text(value).font(.system(size: 10, weight: .semibold)).foregroundColor(theme.text1).lineLimit(1)
            }
            GeometryReader { geo in
                ZStack(alignment: .leading) {
                    Capsule().fill(theme.fill2)
                    Capsule().fill(color).frame(width: max(3, geo.size.width * min(1, max(0, fraction))))
                }
            }
            .frame(height: 4)
        }
    }
}

/// 同英雄玩家里的数据百分位（0~100）：四根小柱子，高于 80 的标蓝。只画图，不写数字。
struct PercentileChartView: View {
    let items: [(String, Int)]
    let theme: ArcoTheme

    var body: some View {
        HStack(alignment: .center, spacing: 12) {
            Text("同英雄").font(.system(size: 9)).foregroundColor(theme.text3)
            ForEach(Array(items.enumerated()), id: \.offset) { _, item in
                VStack(spacing: 2) {
                    ZStack(alignment: .bottom) {
                        RoundedRectangle(cornerRadius: 2).fill(theme.fill2).frame(width: 18, height: 24)
                        RoundedRectangle(cornerRadius: 2)
                            .fill(item.1 >= 80 ? theme.blue : theme.text3)
                            .frame(width: 18, height: max(2, 24 * CGFloat(item.1) / 100))
                    }
                    Text(item.0).font(.system(size: 9)).foregroundColor(theme.text3)
                }
            }
            Spacer(minLength: 0)
        }
    }
}

struct SplitWinBarView: View {
    let win: Int
    let lose: Int
    let theme: ArcoTheme

    var body: some View {
        GeometryReader { geo in
            let total = win + lose
            if total == 0 {
                RoundedRectangle(cornerRadius: 3).fill(theme.border)
            } else {
                let wRatio = max(0.05, min(0.95, CGFloat(win) / CGFloat(total)))
                HStack(spacing: 2) {
                    if win > 0 {
                        RoundedRectangle(cornerRadius: 3)
                            .fill(theme.green)
                            .frame(width: max(4, (geo.size.width - 2) * wRatio))
                    }
                    if lose > 0 {
                        RoundedRectangle(cornerRadius: 3)
                            .fill(theme.red)
                    }
                }
            }
        }
        .frame(height: 6)
    }
}

struct RadarChartView: View {
    let radar: RadarData
    let theme: ArcoTheme

    var body: some View {
        Canvas { ctx, size in
            let cx = size.width / 2
            let cy = size.height / 2 + 2
            let radius = min(size.width, size.height) * 0.30

            for ring in 1...4 {
                let r = radius * CGFloat(ring) / 4.0
                var path = Path()
                for i in 0..<6 {
                    let a = -Double.pi / 2 + Double(i) * 2.0 * Double.pi / 6.0
                    let pt = CGPoint(x: cx + r * CGFloat(cos(a)), y: cy + r * CGFloat(sin(a)))
                    if i == 0 { path.move(to: pt) } else { path.addLine(to: pt) }
                }
                path.closeSubpath()
                ctx.stroke(path, with: .color(theme.border), lineWidth: 1)
            }

            for i in 0..<6 {
                let a = -Double.pi / 2 + Double(i) * 2.0 * Double.pi / 6.0
                var spoke = Path()
                spoke.move(to: CGPoint(x: cx, y: cy))
                spoke.addLine(to: CGPoint(x: cx + radius * CGFloat(cos(a)), y: cy + radius * CGFloat(sin(a))))
                ctx.stroke(spoke, with: .color(theme.border), lineWidth: 1)
            }

            guard radar.values.count == 6 else { return }
            var poly = Path()
            for (i, v) in radar.values.enumerated() {
                let ratio = CGFloat(max(0.1, min(1.0, v / 100.0)))
                let a = -Double.pi / 2 + Double(i) * 2.0 * Double.pi / 6.0
                let pt = CGPoint(x: cx + radius * ratio * CGFloat(cos(a)), y: cy + radius * ratio * CGFloat(sin(a)))
                if i == 0 { poly.move(to: pt) } else { poly.addLine(to: pt) }
            }
            poly.closeSubpath()
            ctx.fill(poly, with: .color(theme.blue.opacity(0.22)))
            ctx.stroke(poly, with: .color(theme.blue), lineWidth: 2)

            for (i, v) in radar.values.enumerated() {
                let ratio = CGFloat(max(0.1, min(1.0, v / 100.0)))
                let a = -Double.pi / 2 + Double(i) * 2.0 * Double.pi / 6.0
                let px = cx + radius * ratio * CGFloat(cos(a))
                let py = cy + radius * ratio * CGFloat(sin(a))
                ctx.fill(Path(ellipseIn: CGRect(x: px - 3, y: py - 3, width: 6, height: 6)), with: .color(theme.blue))

                let lx = cx + (radius + 28) * CGFloat(cos(a))
                let ly = cy + (radius + 22) * CGFloat(sin(a))
                let lbl = Text(radar.labels[i]).font(.system(size: 11)).foregroundColor(theme.text3)
                let val = Text(String(format: "%.1f", v)).font(.system(size: 12, weight: .bold)).foregroundColor(theme.text1)
                ctx.draw(lbl, at: CGPoint(x: lx, y: ly - 7))
                ctx.draw(val, at: CGPoint(x: lx, y: ly + 8))
            }
        }
        .frame(height: 230)
    }
}

struct AiAnalysisCardView: View {
    let title: String
    let buttonText: String
    let modelBadge: String
    let result: String?
    let loading: Bool
    let error: String?
    let hasApiKey: Bool
    let theme: ArcoTheme
    let onAnalyze: () -> Void
    let onOpenSettings: () -> Void
    // 已有结果时按钮上的文字（例如"重新复盘"）
    var rerunLabel: String = "重新分析"

    @State private var copied = false

    var body: some View {
        ArcoCard(theme: theme) {
            HStack {
                HStack(spacing: 6) {
                    Text("✦ \(title)").font(.system(size: 14, weight: .semibold)).foregroundColor(theme.text1)
                    ArcoTagView(text: modelBadge, tone: hasApiKey ? "purple" : "gray", theme: theme)
                }
                Spacer()
                if !hasApiKey {
                    Button("去配置 Key ›", action: onOpenSettings)
                        .font(.system(size: 12, weight: .medium))
                        .foregroundColor(theme.blue)
                } else {
                    Button(loading ? "分析中..." : (result != nil ? rerunLabel : buttonText), action: onAnalyze)
                        .disabled(loading)
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundColor(loading ? theme.text3 : theme.blue)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 5)
                        .background(loading ? theme.fill2 : theme.blueBg)
                        .cornerRadius(6)
                }
            }

            if loading {
                HStack(spacing: 8) {
                    ProgressView().scaleEffect(0.8)
                    Text("正在调用 \(modelBadge) 深度分析战绩数据...").font(.system(size: 12)).foregroundColor(theme.text3)
                }.padding(.vertical, 4)
            } else if let err = error, !err.isEmpty {
                Text(err).font(.system(size: 12)).foregroundColor(theme.red)
            } else if let text = result, !text.isEmpty {
                MarkdownTextView(markdown: text, color: theme.text1, markerColor: theme.blue)
                    .lineSpacing(4)
                    .padding(10)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(theme.fill1)
                    .cornerRadius(8)
                HStack {
                    Spacer()
                    Button(copied ? "已复制 ✓" : "复制") {
                        UIPasteboard.general.string = text
                        copied = true
                        DispatchQueue.main.asyncAfter(deadline: .now() + 1.5) { copied = false }
                    }
                    .font(.system(size: 11))
                    .foregroundColor(theme.blue)
                }
            } else {
                Text(hasApiKey ? "点右上角按钮生成" : "配置 API Key 后可用")
                    .font(.system(size: 12))
                    .foregroundColor(theme.text3)
            }
        }
    }
}

// MARK: - 数据新鲜程度（页面正在显示本地缓存时的提示）

/// 页面正在显示的数据有多旧；failed = 刷新已经失败（否则是仍在后台刷新）
struct StaleNotice: Equatable {
    let ageMs: Double
    let failed: Bool
}

extension LoadStatus {
    /// 不需要提示的状态返回 nil。后台刷新期间不提示（每次打开都会刷新，提示条闪来闪去很烦），
    /// 只在刷新失败、页面还在显示旧数据时提示
    var notice: StaleNotice? {
        switch self {
        case .stale: return nil
        case .refreshFailed(let ageMs): return StaleNotice(ageMs: ageMs, failed: true)
        case .refreshed: return nil
        }
    }
}

/// 汇总一个页面上多个加载器的新鲜程度：刷新失败且页面还在显示旧数据时才提示。
/// 网络层的回调来自后台线程，这里统一切回主线程再写入。
@MainActor
final class NoticeBoard: ObservableObject {
    @Published private(set) var parts: [String: StaleNotice] = [:]

    func set(_ key: String, _ notice: StaleNotice?) {
        if let notice = notice {
            parts[key] = notice
        } else {
            parts.removeValue(forKey: key)
        }
    }

    func clear() {
        parts.removeAll()
    }

    var overall: StaleNotice? {
        let all = Array(parts.values)
        return all.first(where: { $0.failed }) ?? all.first
    }
}

/// 顶部提示条：只在刷新失败、页面还在显示本地缓存时出现，带重试入口
struct StaleBannerView: View {
    let notice: StaleNotice
    let theme: ArcoTheme
    let onRetry: () -> Void

    var body: some View {
        HStack(spacing: 10) {
            Text("刷新失败，当前显示的是缓存（\(DotaMeta.cacheAgeText(notice.ageMs))）")
                .font(.system(size: 12))
                .foregroundColor(theme.orange)
                .frame(maxWidth: .infinity, alignment: .leading)
            if notice.failed {
                Button("重试", action: onRetry)
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundColor(theme.orange)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 3)
                    .overlay(RoundedRectangle(cornerRadius: 6).stroke(theme.orange, lineWidth: 1))
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .background(theme.orangeBg)
        .cornerRadius(8)
    }
}

/// 加载失败且没有缓存可显示时的占位：错误说明 + 重试
struct ErrorStateView: View {
    let message: String
    let theme: ArcoTheme
    let onRetry: () -> Void

    var body: some View {
        VStack(spacing: 12) {
            Text(message)
                .font(.system(size: 13))
                .foregroundColor(theme.text2)
                .multilineTextAlignment(.center)
            Button("重试", action: onRetry)
                .font(.system(size: 12, weight: .semibold))
                .foregroundColor(.white)
                .padding(.horizontal, 18)
                .padding(.vertical, 7)
                .background(theme.blue)
                .cornerRadius(6)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 48)
        .padding(.horizontal, 24)
    }
}

// MARK: - 段位 / 参考分走势

/// 段位 / 参考分走势折线图：纵轴是参考分（带实际天梯分的点用实际分数），横轴是时间；升绿降红。
/// 纵轴范围取整到 100 的倍数，几乎没变化时也留出可见的起伏空间。
struct RankTrendChartView: View {
    let points: [RankTrendPoint]
    let theme: ArcoTheme

    var body: some View {
        Canvas { ctx, size in
            guard points.count >= 2 else { return }
            let values = points.map { CGFloat($0.mmr ?? $0.estimatedMmr) }
            guard var lo = values.min(), var hi = values.max() else { return }
            if hi - lo < 200 {
                let mid = (hi + lo) / 2
                lo = mid - 100
                hi = mid + 100
            }
            lo = (lo / 100).rounded(.down) * 100
            hi = (hi / 100).rounded(.up) * 100

            let padL: CGFloat = 40
            let padR: CGFloat = 12
            let padT: CGFloat = 16
            let padB: CGFloat = 26
            let w = size.width
            let h = size.height
            func x(_ i: Int) -> CGFloat { padL + CGFloat(i) * (w - padL - padR) / CGFloat(points.count - 1) }
            func y(_ v: CGFloat) -> CGFloat { padT + (hi - v) * (h - padT - padB) / max(hi - lo, 1) }

            // 横向网格线 + 纵轴刻度
            for step in 0...4 {
                let v = lo + (hi - lo) * CGFloat(step) / 4
                let yy = y(v)
                var line = Path()
                line.move(to: CGPoint(x: padL, y: yy))
                line.addLine(to: CGPoint(x: w - padR, y: yy))
                ctx.stroke(line, with: .color(theme.border), lineWidth: 1)
                let label = Text(String(Int(v.rounded()))).font(.system(size: 10)).foregroundColor(theme.text3)
                // draw(_:in:) 没有对齐参数；用 draw(_:at:anchor:) 让刻度右对齐到坐标轴
                ctx.draw(label, at: CGPoint(x: padL - 6, y: yy), anchor: .trailing)
            }

            // 折线：逐段上色
            for i in 1..<points.count {
                var seg = Path()
                seg.move(to: CGPoint(x: x(i - 1), y: y(values[i - 1])))
                seg.addLine(to: CGPoint(x: x(i), y: y(values[i])))
                ctx.stroke(seg, with: .color(values[i] >= values[i - 1] ? theme.green : theme.red), lineWidth: 2)
            }

            // 数据点：末点突出
            let last = values.count - 1
            for (i, v) in values.enumerated() {
                let r: CGFloat = i == last ? 4 : 2.5
                let px = x(i)
                let py = y(v)
                ctx.fill(Path(ellipseIn: CGRect(x: px - r, y: py - r, width: r * 2, height: r * 2)), with: .color(i == last ? theme.blue : theme.text1))
            }

            // 首尾日期与末点数值；首尾不在同一年时带上年份（跨年时只写"12/7 → 11/27"看不出时间跨度）
            let crossYear: Bool = {
                guard let firstDate = points.first.map({ Date(timeIntervalSince1970: TimeInterval($0.time)) }),
                      let lastDate = points.last.map({ Date(timeIntervalSince1970: TimeInterval($0.time)) }) else { return false }
                return Calendar.current.component(.year, from: firstDate) != Calendar.current.component(.year, from: lastDate)
            }()
            func dayText(_ sec: Int64) -> String {
                let date = Date(timeIntervalSince1970: TimeInterval(sec))
                let comps = Calendar.current.dateComponents([.month, .day], from: date)
                let year = crossYear ? String(Calendar.current.component(.year, from: date) % 100) + "/" : ""
                return "\(year)\(comps.month ?? 0)/\(comps.day ?? 0)"
            }
            let firstLabel = Text(dayText(points[0].time)).font(.system(size: 10)).foregroundColor(theme.text3)
            ctx.draw(firstLabel, at: CGPoint(x: padL - 30, y: h - padB + 10), anchor: .leading)
            let lastLabel = Text(dayText(points[last].time)).font(.system(size: 10)).foregroundColor(theme.text3)
            ctx.draw(lastLabel, at: CGPoint(x: w - padR, y: h - padB + 10), anchor: .trailing)
            let lastValue = Text(String(Int(values[last].rounded()))).font(.system(size: 11, weight: .bold)).foregroundColor(theme.blue)
            let lastX = min(max(x(last), padL + 30), w - padR - 30)
            ctx.draw(lastValue, at: CGPoint(x: lastX, y: y(values[last]) - 10))
        }
        .frame(height: 200)
    }
}

// MARK: - 英雄选择（对局列表按英雄筛选）

struct HeroPickerSheet: View {
    let heroes: [HeroMeta]
    let selected: Int?
    let theme: ArcoTheme
    let onSelect: (Int?) -> Void
    let onClose: () -> Void

    private let columns = Array(repeating: GridItem(.flexible(), spacing: 8), count: 5)

    var body: some View {
        NavigationStack {
            ScrollView {
                LazyVGrid(columns: columns, spacing: 8) {
                    cell(id: nil, name: "全部英雄", short: "全", colorHex: 0x4E5969, iconUrl: "")
                    ForEach(heroes, id: \.id) { h in
                        cell(id: h.id, name: h.name, short: h.short, colorHex: h.colorHex, iconUrl: DotaMeta.heroIconUrl(h.id))
                    }
                }
                .padding(12)
            }
            .background(theme.canvas)
            .navigationTitle("按英雄筛选")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("关闭", action: onClose)
                }
            }
        }
    }

    private func cell(id: Int?, name: String, short: String, colorHex: UInt32, iconUrl: String) -> some View {
        let active = selected == id
        return Button {
            onSelect(id)
        } label: {
            VStack(spacing: 3) {
                HeroTileView(short: short, colorHex: colorHex, iconUrl: iconUrl)
                Text(name).font(.system(size: 10)).foregroundColor(theme.text2).lineLimit(1)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 6)
            .background(active ? theme.blueBg : theme.card)
            .cornerRadius(8)
            .overlay(RoundedRectangle(cornerRadius: 8).stroke(active ? theme.blue : theme.border, lineWidth: 1))
        }
        .buttonStyle(.plain)
    }
}
