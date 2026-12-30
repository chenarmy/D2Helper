import SwiftUI

/// 英雄资料的"攻略"页签：常见出装（出门 / 前期 / 中期 / 后期，各取最常见的 8 件）+ 胜率随时长
struct HeroBuildsTabView: View {
    let builds: HeroBuilds
    let theme: ArcoTheme

    var body: some View {
        VStack(spacing: 12) {
            ArcoCard(theme: theme, spacing: 8) {
                CardCaption(title: "常见出装", aside: "按对局时段统计", theme: theme)
                ForEach(builds.stages, id: \.key) { stage in
                    VStack(alignment: .leading, spacing: 6) {
                        HStack(alignment: .firstTextBaseline, spacing: 6) {
                            Text(stage.label).font(.system(size: 13, weight: .semibold)).foregroundColor(theme.text2)
                            Text("\(stage.items.count) 件").font(.system(size: 12)).foregroundColor(theme.text3)
                        }
                        if stage.items.isEmpty {
                            Text("暂无数据").font(.system(size: 12)).foregroundColor(theme.text3)
                        } else {
                            FlowLayout(spacing: 6, lineSpacing: 6) {
                                ForEach(stage.items) { item in
                                    ItemChipLink(
                                        itemId: item.itemId,
                                        name: item.name,
                                        iconUrl: item.iconUrl,
                                        // 最常见的那件写"最常见"，其余写相对它的百分比
                                        extra: item.share >= 100 ? "最常见" : "\(item.share)%",
                                        theme: theme
                                    )
                                }
                            }
                        }
                    }
                    .padding(.top, 4)
                }
            }

            ArcoCard(theme: theme, spacing: 8) {
                CardCaption(title: "胜率随时长", aside: "什么时候最强势", theme: theme)
                if builds.durations.isEmpty {
                    Text("暂无数据").font(.system(size: 12)).foregroundColor(theme.text3).padding(.vertical, 8)
                } else {
                    let maxGames = max(1, builds.durations.map(\.games).max() ?? 1)
                    ForEach(builds.durations) { d in
                        HStack(spacing: 8) {
                            Text("\(d.from / 60) 分钟")
                                .font(.system(size: 12))
                                .foregroundColor(theme.text3)
                                .frame(width: 56, alignment: .leading)
                            ThinBar(fraction: CGFloat(d.games) / CGFloat(maxGames), color: theme.blue, theme: theme, height: 6)
                            Text(DotaMeta.fmtPct(d.winRate))
                                .font(.system(size: 12, weight: .bold))
                                .foregroundColor(d.winRate >= 50 ? theme.textGreen : theme.textRed)
                                .frame(width: 46, alignment: .trailing)
                        }
                    }
                }
            }

            Text("数据来自 OpenDota 的出装统计（itemPopularity / durations）")
                .font(.system(size: 12))
                .foregroundColor(theme.text3)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 4)
        }
    }
}
