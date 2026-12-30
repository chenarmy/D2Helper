import Foundation
import SwiftUI

/// 把 AI 回复里的 Markdown 拆成带格式的块。只认聊天回复里常见的写法：
/// 标题（#）、无序 / 有序列表、分隔线；行内的加粗 / 斜体 / 代码 / 链接交给 Foundation 的 Markdown 解析器。
/// 不认识或没闭合的写法按普通文字原样保留，所以不会因为格式问题丢内容。
enum Markdown {
    struct Block {
        let text: String
        /// 是否为 Markdown 标题（# 开头）
        let heading: Bool
        /// 列表符号（"•" 或 "1."），普通段落为空
        let marker: String
        /// 块前需要空一行（原文这里是空行）
        let gap: Bool
    }

    static func parse(_ source: String) -> [Block] {
        var blocks: [Block] = []
        var gap = false
        let normalized = source.replacingOccurrences(of: "\r\n", with: "\n").replacingOccurrences(of: "\r", with: "\n")
        for raw in normalized.split(separator: "\n", omittingEmptySubsequences: false) {
            let line = raw.trimmingCharacters(in: .whitespaces)
            if line.isEmpty {
                gap = true
                continue
            }
            if isRule(line) {
                gap = true
                continue
            }
            var text = line
            var marker = ""
            var heading = false
            let hashes = line.prefix(while: { $0 == "#" }).count
            if (1...6).contains(hashes), line.count > hashes, line[line.index(line.startIndex, offsetBy: hashes)] == " " {
                text = line.dropFirst(hashes).trimmingCharacters(in: .whitespaces)
                heading = true
            } else if ["- ", "* ", "+ "].contains(where: { line.hasPrefix($0) }) {
                text = line.dropFirst(2).trimmingCharacters(in: .whitespaces)
                marker = "•"
            } else if let number = listNumber(line) {
                marker = number.marker
                text = number.text
            }
            blocks.append(Block(text: text, heading: heading, marker: marker, gap: gap && !blocks.isEmpty))
            gap = false
        }
        return blocks
    }

    /// 行内格式（加粗 / 斜体 / 代码 / 链接）用 Foundation 的 Markdown 解析器；解析失败就按纯文字
    static func inline(_ text: String) -> AttributedString {
        let options = AttributedString.MarkdownParsingOptions(interpretedSyntax: .inlineOnlyPreservingWhitespace)
        if let parsed = try? AttributedString(markdown: text, options: options) {
            return parsed
        }
        return AttributedString(text)
    }

    static func attributed(_ source: String, color: Color, markerColor: Color, fontSize: CGFloat = 13.5) -> AttributedString {
        var result = AttributedString()
        for (index, block) in parse(source).enumerated() {
            if index > 0 {
                result += AttributedString(block.gap ? "\n\n" : "\n")
            }
            if !block.marker.isEmpty {
                var mark = AttributedString(block.marker)
                mark.font = .system(size: fontSize, weight: .semibold)
                mark.foregroundColor = markerColor
                result += mark
                result += AttributedString(" ")
            }
            var content = inline(block.text)
            content.foregroundColor = color
            if block.heading {
                content.font = .system(size: fontSize * 1.15, weight: .bold)
            }
            result += content
        }
        return result
    }

    /// 分隔线：---、***、___
    private static func isRule(_ line: String) -> Bool {
        line.count >= 3 && ["-", "*", "_"].contains { symbol in line.allSatisfy { $0 == symbol } }
    }

    /// 有序列表："1. 内容" / "12) 内容" -> ("1.", "内容")
    private static func listNumber(_ line: String) -> (marker: String, text: String)? {
        let digits = line.prefix(while: { $0.isNumber })
        guard (1...3).contains(digits.count), digits.count < line.count else { return nil }
        let rest = line.dropFirst(digits.count)
        guard let first = rest.first, first == "." || first == ")" else { return nil }
        let afterMark = rest.dropFirst()
        guard afterMark.first == " " else { return nil }
        return (String(digits) + ".", afterMark.trimmingCharacters(in: .whitespaces))
    }
}

/// 显示 Markdown 格式的文本（AI 回复）
struct MarkdownTextView: View {
    let markdown: String
    let color: Color
    let markerColor: Color
    var fontSize: CGFloat = 13.5

    var body: some View {
        Text(Markdown.attributed(markdown, color: color, markerColor: markerColor, fontSize: fontSize))
            .font(.system(size: fontSize))
    }
}
