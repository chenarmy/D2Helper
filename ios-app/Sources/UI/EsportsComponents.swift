import SwiftUI
import UIKit

/*
 * 赛事中心的通用块：一行对阵、系列赛卡、按钮、看直播弹窗（赛事中心页和赛事页共用）。
 */

/// 一行对阵：队名 - 大比分 - 队名（两边镜像、各占一半宽度），中间一栏只放比分；
/// 第几局 / 赛事名 / 时间这类小字（sub）放在对阵下面的单独一行，居中、单行，不挤占队名的宽度
struct EsportsVsRow: View {
    let teamA: EsportsTeam
    let teamB: EsportsTeam
    let scoreA: Int
    let scoreB: Int
    let sub: String
    let theme: ArcoTheme

    var body: some View {
        VStack(spacing: 6) {
            HStack(alignment: .center, spacing: 8) {
                teamColumn(teamA, side: "天辉", trailing: false)
                scoreColumn
                teamColumn(teamB, side: "夜魇", trailing: true)
            }
            // 对阵下面的小字：单行居中，放不下时在末尾省略
            if !sub.isEmpty {
                Text(sub)
                    .font(.system(size: 12))
                    .foregroundColor(theme.text3)
                    .lineLimit(1)
                    .truncationMode(.tail)
                    .frame(maxWidth: .infinity, alignment: .center)
            }
        }
    }

    /// 队名最多两行（左边靠左、右边靠右对齐），下面是天辉 / 夜魇；左右两列等宽
    private func teamColumn(_ team: EsportsTeam, side: String, trailing: Bool) -> some View {
        VStack(alignment: trailing ? .trailing : .leading, spacing: 0) {
            Text(team.name.isEmpty ? "待定" : team.name)
                .font(.system(size: 15, weight: .semibold))
                .foregroundColor(theme.text1)
                .lineLimit(2)
                .truncationMode(.tail)
                .multilineTextAlignment(trailing ? .trailing : .leading)
            Text(side)
                .font(.system(size: 12))
                .foregroundColor(theme.text3)
                .lineLimit(1)
        }
        .frame(maxWidth: .infinity, alignment: trailing ? .trailing : .leading)
    }

    /// 比分居中，只占比分本身的宽度（不限宽、也不让位），剩下的宽度都给两边队名；
    /// 大比分按"各自赢了几局"算，所以左边绿、右边红
    private var scoreColumn: some View {
        HStack(alignment: .firstTextBaseline, spacing: 4) {
            Text("\(scoreA)")
                .font(.system(size: 24, weight: .heavy).monospacedDigit())
                .foregroundColor(theme.textGreen)
            Text(":")
                .font(.system(size: 16))
                .foregroundColor(theme.text4)
            Text("\(scoreB)")
                .font(.system(size: 24, weight: .heavy).monospacedDigit())
                .foregroundColor(theme.textRed)
        }
        .fixedSize()
    }
}

/// 主按钮（金色底，通栏）：看直播 / 找直播
struct EsportsPrimaryButton: View {
    let label: String
    let theme: ArcoTheme
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 6) {
                Image(systemName: "dot.radiowaves.left.and.right")
                Text(label)
            }
            .font(.system(size: 15, weight: .semibold))
            .foregroundColor(theme.onAccent)
            .frame(maxWidth: .infinity)
            .frame(minHeight: 40)
            .background(theme.accentFill)
            .clipShape(RoundedRectangle(cornerRadius: 12))
        }
        .buttonStyle(.plain)
    }
}

/// 次按钮（浅灰底，通栏）：看最近的赛果 / 找这场直播；large = 和主按钮一样大（复制搜索关键词）
struct EsportsSecondaryButton: View {
    let label: String
    var large = false
    let theme: ArcoTheme
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(label)
                .font(.system(size: large ? 15 : 13, weight: .semibold))
                .foregroundColor(theme.text1)
                .frame(maxWidth: .infinity)
                .frame(minHeight: large ? 40 : 36)
                .background(theme.fill2)
                .clipShape(RoundedRectangle(cornerRadius: large ? 12 : 10))
        }
        .buttonStyle(.plain)
    }
}

/// 系列赛：一行对阵 + 大比分；点一下展开 / 收起各局，每一局可点进战报。
/// showLeagueName = false 时对阵下面的小字不带赛事名（赛事页里每个系列赛都是同一个赛事，不用重复）
struct SeriesCard: View {
    let series: Series
    /// 是否展开各局
    let expanded: Bool
    let theme: ArcoTheme
    let onToggle: () -> Void
    let onStream: () -> Void
    var showLeagueName: Bool = true

    var body: some View {
        ArcoCard(theme: theme, spacing: 8) {
            Button(action: onToggle) {
                VStack(spacing: 8) {
                    EsportsVsRow(
                        teamA: series.teamA,
                        teamB: series.teamB,
                        scoreA: series.scoreA,
                        scoreB: series.scoreB,
                        sub: subText,
                        theme: theme
                    )
                    HStack {
                        Text("\(series.games.count) 局")
                        Spacer(minLength: 8)
                        Text(expanded ? "收起" : "查看各局 · 找直播")
                    }
                    .font(.system(size: 12))
                    .foregroundColor(theme.text3)
                }
                .frame(maxWidth: .infinity)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            if expanded {
                if !series.games.isEmpty {
                    RowDivider(theme: theme)
                    VStack(spacing: 0) {
                        // 各局新 → 旧，所以第一行的局数最大
                        ForEach(Array(series.games.enumerated()), id: \.element.id) { index, game in
                            NavigationLink(value: AppNavDest.match(game.matchId)) {
                                gameRow(game, number: series.games.count - index)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
                EsportsSecondaryButton(label: "找这场直播", theme: theme, action: onStream)
            }
        }
    }

    /// 对阵下面的小字：赛事名 · BO 几 · 多久以前（系列赛最后一局的时间）；空的部分不拼进去
    private var subText: String {
        let when = DotaMeta.whenText(series.lastTime, fallback: "")
        let bestOfText = series.bestOf > 1 ? "BO\(series.bestOf)" : "单场"
        var parts = [bestOfText, when]
        if showLeagueName {
            parts.insert(series.leagueName, at: 0)
        }
        return parts.filter { !$0.isEmpty }.joined(separator: " · ")
    }

    /// 这一局的胜者（A / B = 最新一局的天辉 / 夜魇）；认不出队伍时为 nil
    private func winnerTeam(of game: SeriesGame) -> EsportsTeam? {
        switch game.winner {
        case "A": return series.teamA
        case "B": return series.teamB
        default: return nil
        }
    }

    /// 展开后的一行：第几局 · 谁赢了 · 时长和开赛时间，点进战报
    private func gameRow(_ game: SeriesGame, number: Int) -> some View {
        let when = DotaMeta.whenText(game.startTime, fallback: "")
        return HStack(spacing: 8) {
            Text("第 \(number) 局")
                .font(.system(size: 12))
                .foregroundColor(theme.text3)
            if let winner = winnerTeam(of: game) {
                Text(winner.name)
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundColor(theme.text1)
                    .lineLimit(1)
                Text("胜")
                    .font(.system(size: 12, weight: .bold))
                    .foregroundColor(theme.textGreen)
            }
            Spacer(minLength: 4)
            Text("\(Esports.fmtClock(game.duration)) · \(when)")
                .font(.system(size: 12))
                .foregroundColor(theme.text3)
                .lineLimit(1)
                .layoutPriority(1)
            Chevron(theme: theme)
        }
        .padding(.vertical, 4)
        .frame(minHeight: 44)
        .contentShape(Rectangle())
    }
}

/// 一场进行中的比赛：直播中 + 赛事名、对阵大比分、击杀 / 观看人数、双方的英雄、看直播
struct LiveGameCard: View {
    let game: LiveGame
    let theme: ArcoTheme
    let onWatch: () -> Void

    /// 第几局 = 这个系列已经打完的局数 + 1
    private var gameNo: Int { game.scoreRadiant + game.scoreDire + 1 }

    /// 第 N 局 · mm:ss · BO3
    private var clockText: String {
        var parts = ["第 \(gameNo) 局", Esports.fmtClock(game.gameClock)]
        if game.bestOf > 0 {
            parts.append("BO\(game.bestOf)")
        }
        return parts.joined(separator: " · ")
    }

    var body: some View {
        ArcoCard(theme: theme, spacing: 8) {
            // 直播中 · 赛事名 · 级别
            HStack(spacing: 8) {
                HStack(spacing: 4) {
                    Circle().fill(theme.red).frame(width: 6, height: 6)
                    Text("直播中")
                        .font(.system(size: 12, weight: .bold))
                        .foregroundColor(theme.textRed)
                }
                Text(game.leagueName.isEmpty ? "职业比赛" : game.leagueName)
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundColor(theme.text2)
                    .lineLimit(1)
                if !game.tierLabel.isEmpty {
                    ArcoTagView(text: game.tierLabel, tone: "blue", theme: theme)
                }
            }

            EsportsVsRow(
                teamA: game.teamRadiant,
                teamB: game.teamDire,
                scoreA: game.scoreRadiant,
                scoreB: game.scoreDire,
                sub: clockText,
                theme: theme
            )

            // 击杀 x · N 人观看 · 击杀 y
            HStack(spacing: 8) {
                Text("击杀 \(game.killsRadiant)")
                Spacer(minLength: 0)
                Text("\(game.spectators) 人观看")
                Spacer(minLength: 0)
                Text("击杀 \(game.killsDire)")
            }
            .font(.system(size: 12))
            .foregroundColor(theme.text3)

            // 双方的英雄：天辉靠左、夜魇靠右，中间一条细线（还没选完的英雄编号是 0，不画）
            if !game.heroes.radiant.isEmpty || !game.heroes.dire.isEmpty {
                HStack(alignment: .center, spacing: 3) {
                    heroTiles(game.heroes.radiant)
                    Rectangle().fill(theme.border).frame(height: 1)
                    heroTiles(game.heroes.dire)
                }
            }

            EsportsPrimaryButton(label: "看直播", theme: theme, action: onWatch)
        }
    }

    // 一排五个 28×16 的小英雄图（两边各五个时 375pt 宽的屏幕刚好放得下）
    @ViewBuilder
    private func heroTiles(_ ids: [Int]) -> some View {
        ForEach(Array(ids.filter { $0 > 0 }.prefix(5).enumerated()), id: \.offset) { pair in
            let hero = DotaMeta.getHero(pair.element)
            HeroTileView(
                short: hero.short,
                colorHex: hero.colorHex,
                iconUrl: DotaMeta.heroIconUrl(pair.element),
                width: 28,
                height: 16
            )
        }
    }
}

/// 看直播：列出国内外主要的直播平台，点一个跳到它的搜索结果 / Dota 2 直播分区
struct StreamPickerSheet: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    let target: StreamTarget
    let theme: ArcoTheme
    @State private var copied = false

    private let columns = Array(repeating: GridItem(.flexible(), spacing: 8), count: 2)
    private var choices: [StreamChoice] { Esports.streamChoices(keyword: target.keyword) }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 8) {
                    Text(target.title)
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundColor(theme.text1)
                    Text("跳到各平台的搜索结果或 Dota 2 直播分区，选一个在播的直播间")
                        .font(.system(size: 12))
                        .foregroundColor(theme.text3)
                        .fixedSize(horizontal: false, vertical: true)
                    LazyVGrid(columns: columns, spacing: 8) {
                        ForEach(choices) { choice in
                            Button {
                                openURL(choice.url)
                            } label: {
                                VStack(spacing: 2) {
                                    Text(choice.name)
                                        .font(.system(size: 14, weight: .bold))
                                        .foregroundColor(theme.text1)
                                    Text(choice.region)
                                        .font(.system(size: 12))
                                        .foregroundColor(theme.text3)
                                }
                                .frame(maxWidth: .infinity)
                                .frame(minHeight: 52)
                                .background(theme.card)
                                .clipShape(RoundedRectangle(cornerRadius: 10))
                                .overlay(RoundedRectangle(cornerRadius: 10).stroke(theme.border, lineWidth: 1))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.top, 4)
                    EsportsSecondaryButton(label: copied ? "已复制" : "复制搜索关键词", large: true, theme: theme) {
                        UIPasteboard.general.string = target.keyword
                        copied = true
                    }
                }
                .padding(12)
            }
            .background(theme.canvas)
            .navigationTitle("看直播")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("关闭") { dismiss() }
                }
            }
        }
    }
}
