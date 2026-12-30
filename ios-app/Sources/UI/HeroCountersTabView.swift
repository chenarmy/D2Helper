import SwiftUI

/// 英雄资料的"克制"页签：面对谁胜率最高 / 最低（OpenDota matchups），点一行进那个英雄的资料
struct HeroCountersTabView: View {
    let counters: HeroCounters
    let theme: ArcoTheme

    var body: some View {
        VStack(spacing: 12) {
            listCard(title: "克制", aside: "面对这些英雄时胜率最高", rows: counters.good, good: true)
            listCard(title: "被克制", aside: "面对这些英雄时胜率最低", rows: counters.bad, good: false)
            Text("数据来自 OpenDota 近期的对局统计（matchups）")
                .font(.system(size: 12))
                .foregroundColor(theme.text3)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 4)
        }
    }

    private func listCard(title: String, aside: String, rows: [HeroCounter], good: Bool) -> some View {
        ArcoCard(theme: theme, spacing: 6) {
            CardCaption(title: title, aside: aside, theme: theme)
            if rows.isEmpty {
                Text("暂无数据").font(.system(size: 12)).foregroundColor(theme.text3).padding(.vertical, 8)
            } else {
                VStack(spacing: 12) {
                    ForEach(rows) { c in
                        NavigationLink(value: AppNavDest.hero(c.heroId)) {
                            HStack(spacing: 10) {
                                HeroTileView(short: c.short, colorHex: c.colorHex, iconUrl: c.heroIconUrl, width: 40, height: 24, cornerRadius: 6)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(c.name).font(.system(size: 13)).foregroundColor(theme.text1).lineLimit(1)
                                    Text("\(c.games) 场样本").font(.system(size: 11)).foregroundColor(theme.text3).lineLimit(1)
                                }
                                Spacer(minLength: 4)
                                Text(DotaMeta.fmtPct(c.winRate))
                                    .font(.system(size: 14, weight: .bold))
                                    .foregroundColor(good ? theme.textGreen : theme.textRed)
                            }
                            .padding(.horizontal, 10)
                            .padding(.vertical, 8)
                            .background(theme.fill1)
                            .clipShape(RoundedRectangle(cornerRadius: 10))
                            .contentShape(RoundedRectangle(cornerRadius: 10))
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        }
    }
}
