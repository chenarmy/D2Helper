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

/// 出装：一排装备图标，下面一行名称。没有图标地址、或图标加载失败时，格子回退为装备名称的前两个字
struct ItemBuildRowView: View {
    let items: [MatchItem]
    let theme: ArcoTheme

    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            HStack(spacing: 4) {
                // 用下标而不是 id：同一件装备可能重复出现
                ForEach(items.indices, id: \.self) { index in
                    ItemIconView(item: items[index], theme: theme)
                }
            }
            Text(items.map(\.name).joined(separator: " · "))
                .font(.system(size: 10))
                .foregroundColor(theme.text3)
                .lineLimit(1)
        }
    }
}

struct ItemIconView: View {
    let item: MatchItem
    let theme: ArcoTheme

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
        .frame(width: 30, height: 30)
        .clipShape(RoundedRectangle(cornerRadius: 5))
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
                    Button(loading ? "分析中..." : (result != nil ? "重新分析" : buttonText), action: onAnalyze)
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
                    Button(copied ? "已复制 ✓" : "复制分析结果") {
                        UIPasteboard.general.string = text
                        copied = true
                        DispatchQueue.main.asyncAfter(deadline: .now() + 1.5) { copied = false }
                    }
                    .font(.system(size: 11))
                    .foregroundColor(theme.blue)
                }
            } else {
                Text(hasApiKey
                     ? "点击右上角按钮，由 AI 教练基于当前真实战绩生成复盘建议"
                     : "参考 ReadCraft 支持 DeepSeek / 智谱 GLM Coding Plan，配置后即可一键 AI 复盘")
                    .font(.system(size: 12))
                    .foregroundColor(theme.text3)
            }
        }
    }
}
