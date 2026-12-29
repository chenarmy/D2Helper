import SwiftUI

/*
 * 每周战报 / 迷乱奇境（v1.5.1）共用的小组件，以及玩家页上的两张入口卡。
 * 版面和文案跟网页的 weeklyCardHtml / eventCardHtml / renderWeekly 对齐：卡片 16 圆角、行高 ≥ 44pt、正文不小于 12pt，
 * 胜 / 负一律用 theme.textGreen / theme.textRed（对比度够的"文字色"），"本周"标签用主色。
 * 数据结构见 Domain/Reports.swift（WeekSummary / EventReport / ReportHero）。
 */

/// 胜率的颜色：≥ 50% 绿，否则红（网页的 t-win / t-loss）
func reportWinColor(_ rate: Double, _ theme: ArcoTheme) -> Color {
    rate >= 50 ? theme.textGreen : theme.textRed
}

/// "数值 + 说明"的格子（战报的统计块）：每行 columns 个、等宽，数值 15pt 粗体、说明 11pt。
/// 数值放不下（"18 小时 17 分"）时先缩到 85% 再省略，说明只有一行
struct ReportStatGrid: View {
    let items: [(label: String, value: String, color: Color?)]
    var columns: Int = 3
    let theme: ArcoTheme

    private var rows: Int { (items.count + columns - 1) / columns }

    var body: some View {
        VStack(spacing: 10) {
            ForEach(0..<rows, id: \.self) { r in
                HStack(spacing: 8) {
                    ForEach(0..<columns, id: \.self) { c in
                        let idx = r * columns + c
                        if idx < items.count {
                            cell(items[idx])
                        } else {
                            // 最后一行不满时补空位，这一行的格子才和上一行一样宽
                            Color.clear.frame(maxWidth: .infinity)
                        }
                    }
                }
            }
        }
    }

    private func cell(_ item: (label: String, value: String, color: Color?)) -> some View {
        VStack(spacing: 2) {
            Text(item.value)
                .font(.system(size: 15, weight: .bold))
                .foregroundColor(item.color ?? theme.text1)
                .lineLimit(1)
                .minimumScaleFactor(0.85)
            Text(item.label)
                .font(.system(size: 11))
                .foregroundColor(theme.text3)
                .lineLimit(1)
        }
        .frame(maxWidth: .infinity)
    }
}

/// 一周的英雄池：英雄图 36×21 + 战绩。入口卡里只写"3胜2负"；战报页里带英雄名，点一个进英雄资料
/// （入口卡整张卡是一个链接，里面不能再套链接）
struct ReportHeroPool: View {
    let heroes: [ReportHero]
    var link: Bool = false
    let theme: ArcoTheme

    var body: some View {
        if !heroes.isEmpty {
            FlowLayout(spacing: 10, lineSpacing: 4) {
                ForEach(heroes) { h in
                    if link {
                        NavigationLink(value: AppNavDest.hero(h.heroId)) {
                            chip(h, withName: true).contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                    } else {
                        chip(h, withName: false)
                    }
                }
            }
        }
    }

    private func chip(_ h: ReportHero, withName: Bool) -> some View {
        HStack(spacing: 6) {
            HeroTileView(short: h.short, colorHex: h.colorHex, iconUrl: h.heroIconUrl, width: 36, height: 21)
            Text((withName ? "\(h.name) " : "") + "\(h.wins)胜\(h.games - h.wins)负")
                .font(.system(size: 12))
                .foregroundColor(theme.text2)
                .lineLimit(1)
        }
        .padding(.vertical, 4)
    }
}

/// 英雄行（迷乱奇境的"常用英雄"）：英雄图 48×28、名字 + 一行小字，右边一个带颜色的数字；点了进英雄资料
struct ReportHeroRow: View {
    let hero: ReportHero
    let sub: String
    let trailing: String
    let tone: String
    let theme: ArcoTheme

    var body: some View {
        NavigationLink(value: AppNavDest.hero(hero.heroId)) {
            HStack(spacing: 8) {
                HeroTileView(short: hero.short, colorHex: hero.colorHex, iconUrl: hero.heroIconUrl, width: 48, height: 28, cornerRadius: 8)
                VStack(alignment: .leading, spacing: 2) {
                    Text(hero.name).font(.system(size: 13, weight: .semibold)).foregroundColor(theme.text1).lineLimit(1)
                    Text(sub).font(.system(size: 12)).foregroundColor(theme.text3).lineLimit(1)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                // 右边按内容宽度放、不压缩：中间一列吃掉剩下的宽度
                Text(trailing)
                    .font(.system(size: 13, weight: .bold))
                    .foregroundColor(theme.tagColors(tone).1)
                    .lineLimit(1)
                    .fixedSize()
            }
            .padding(.vertical, 6)
            .frame(minHeight: 44)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

/// 比赛行（迷乱奇境的"最近比赛"）：英雄图 44×26、英雄名、日期 · 用时，右边"通关 / 失败"标签；点了进对局战报
struct ReportMatchRow: View {
    let match: EventMatch
    let theme: ArcoTheme

    var body: some View {
        NavigationLink(value: AppNavDest.match(match.matchId)) {
            HStack(spacing: 10) {
                HeroTileView(short: match.hero.short, colorHex: match.hero.colorHex, iconUrl: match.hero.heroIconUrl, width: 44, height: 26)
                VStack(alignment: .leading, spacing: 2) {
                    Text(match.hero.name).font(.system(size: 14, weight: .semibold)).foregroundColor(theme.text1).lineLimit(1)
                    Text("\(Reports.fmtDate(match.startTime)) · 用时 \(Reports.fmtClock(match.duration))")
                        .font(.system(size: 12))
                        .foregroundColor(theme.text3)
                        .lineLimit(1)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                ArcoTagView(text: match.win ? "通关" : "失败", tone: match.win ? "green" : "red", theme: theme)
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 8)
            .frame(minHeight: 52)
            .background(theme.card)
            .clipShape(RoundedRectangle(cornerRadius: 12))
            .contentShape(RoundedRectangle(cornerRadius: 12))
        }
        .buttonStyle(.plain)
    }
}

// MARK: - 玩家页的入口卡

/// 每周战报的入口卡（最近一周）：标题行（本周 / 往期 ›）、周区间 + 场次 · 胜率、横条、英雄池；点整张卡进战报页
struct WeeklyCardView: View {
    let report: WeeklyReport
    let theme: ArcoTheme

    var body: some View {
        if let w = report.weeks.first {
            NavigationLink(value: AppNavDest.weekly(report.accountId)) {
                VStack(alignment: .leading, spacing: 8) {
                    HStack(alignment: .firstTextBaseline, spacing: 8) {
                        Text("每周战报").font(.system(size: 16, weight: .bold)).foregroundColor(theme.text1)
                        Spacer(minLength: 8)
                        if w.current {
                            ArcoTagView(text: "本周", tone: "blue", theme: theme)
                        }
                        Text("往期 ›").font(.system(size: 12, weight: .semibold)).foregroundColor(theme.blue)
                    }
                    WeekHeadLine(week: w, theme: theme)
                    ThinBar(fraction: CGFloat(w.winRate / 100), color: theme.blue, theme: theme, height: 6)
                    ReportHeroPool(heroes: w.topHeroes, link: false, theme: theme)
                }
                .padding(12)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(theme.card)
                .clipShape(RoundedRectangle(cornerRadius: 16))
                .contentShape(RoundedRectangle(cornerRadius: 16))
            }
            .buttonStyle(.plain)
        }
    }
}

/// 一周的标题数字行：左边周区间（12.28 – 1.3），右边"N 场 · xx.x% 胜率"（不换行；放不下时周区间先省略）
struct WeekHeadLine: View {
    let week: WeekSummary
    let theme: ArcoTheme

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 8) {
            Text(week.label)
                .font(.system(size: 14, weight: .bold))
                .foregroundColor(theme.text1)
                .lineLimit(1)
            Spacer(minLength: 8)
            HStack(alignment: .firstTextBaseline, spacing: 2) {
                Text("\(week.games)").font(.system(size: 15, weight: .bold)).foregroundColor(theme.text1)
                Text("场").font(.system(size: 12)).foregroundColor(theme.text3)
                Text(" · ").font(.system(size: 12)).foregroundColor(theme.text4)
                Text(DotaMeta.fmtPct(week.winRate)).font(.system(size: 15, weight: .bold)).foregroundColor(reportWinColor(week.winRate, theme))
                Text("胜率").font(.system(size: 12)).foregroundColor(theme.text3)
            }
            .lineLimit(1)
            .fixedSize()
        }
    }
}

/// 迷乱奇境的入口卡（有活动局才显示）：深紫底 + 金色标题，总场次 / 通关次数 / 通关率，底下"最长 N 连通关 · 用时"
struct EventCardView: View {
    let report: EventReport
    let theme: ArcoTheme

    var body: some View {
        NavigationLink(value: AppNavDest.event(report.accountId)) {
            VStack(alignment: .leading, spacing: 0) {
                HStack(alignment: .firstTextBaseline, spacing: 8) {
                    Text(report.name).font(.system(size: 18, weight: .bold)).foregroundColor(EventPalette.name)
                    Text(report.nameEn).font(.system(size: 10)).foregroundColor(EventPalette.sub).kerning(1)
                    Spacer(minLength: 0)
                }
                Spacer().frame(height: 10)
                EventNumberRow(games: report.games, wins: report.wins, winRate: report.winRate, numberSize: 20)
                Spacer().frame(height: 10)
                HStack(spacing: 6) {
                    Text("最长 \(report.bestWinStreak) 连通关").font(.system(size: 12)).foregroundColor(EventPalette.foot)
                    Text("·").font(.system(size: 12)).foregroundColor(EventPalette.foot)
                    Text("用时 \(Reports.fmtHours(report.durationTotal))").font(.system(size: 12)).foregroundColor(EventPalette.foot)
                    Spacer(minLength: 0)
                    Image(systemName: "chevron.right")
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundColor(EventPalette.foot)
                }
            }
            .padding(12)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(LinearGradient(colors: EventPalette.cardGradient, startPoint: .topLeading, endPoint: .bottomTrailing))
            .overlay(RoundedRectangle(cornerRadius: 16).stroke(EventPalette.border, lineWidth: 1))
            .clipShape(RoundedRectangle(cornerRadius: 16))
            .contentShape(RoundedRectangle(cornerRadius: 16))
        }
        .buttonStyle(.plain)
    }
}

/// 迷乱奇境的三个大数字：总场次 / 通关次数 / 通关率（网页的 ev-grid）
struct EventNumberRow: View {
    let games: Int
    let wins: Int
    let winRate: Double
    var numberSize: CGFloat = 22

    var body: some View {
        HStack(spacing: 0) {
            cell("\(games)", "总场次", EventPalette.number)
            cell("\(wins)", "通关次数", EventPalette.number)
            cell(DotaMeta.fmtPct(winRate), "通关率", winRate >= 50 ? EventPalette.win : EventPalette.loss)
        }
    }

    private func cell(_ value: String, _ label: String, _ color: Color) -> some View {
        VStack(spacing: 2) {
            Text(value)
                .font(.system(size: numberSize, weight: .heavy))
                .foregroundColor(color)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
            Text(label).font(.system(size: 11)).foregroundColor(EventPalette.sub).lineLimit(1)
        }
        .frame(maxWidth: .infinity)
    }
}

/// 迷乱奇境的固定配色（网页的 ev-card / ev-banner）：深紫底 + 金色标题，不跟深色模式走——横幅本来就是深色的
enum EventPalette {
    static let name = Color(hex: 0xF3C969)
    static let sub = Color(hex: 0xB9A9D6)
    static let number = Color(hex: 0xFFFFFF)
    static let win = Color(hex: 0x7BEA8A)
    static let loss = Color(hex: 0xFF8A80)
    static let foot = Color(hex: 0xCFC3E6)
    static let border = Color(hex: 0x3B2D55)
    /// 入口卡（135°）和页面横幅（160°）的底色
    static let cardGradient: [Color] = [Color(hex: 0x2A1F3D), Color(hex: 0x1A1426)]
    static let bannerGradient: [Color] = [Color(hex: 0x3A2450), Color(hex: 0x1A1426)]
}
