import SwiftUI

/// 英雄资料的"改动"页签：最近若干补丁里这个英雄的技能 / 天赋改动（中文用 Valve 的补丁说明）
struct HeroChangesTabView: View {
    let changes: HeroChanges
    let theme: ArcoTheme

    var body: some View {
        VStack(spacing: 12) {
            if changes.patches.isEmpty {
                ArcoCard(theme: theme) {
                    EmptyStateView(title: "最近几个版本没有改动", text: "只看最近 8 个有改动的补丁", theme: theme)
                }
            } else {
                ForEach(changes.patches) { p in
                    ArcoCard(theme: theme, spacing: 6) {
                        HStack(alignment: .firstTextBaseline, spacing: 8) {
                            Text(p.version).font(.system(size: 16, weight: .bold)).foregroundColor(theme.text1)
                            Spacer(minLength: 0)
                            Text(p.date).font(.system(size: 12)).foregroundColor(theme.text3)
                        }
                        ForEach(p.notes) { n in
                            VStack(alignment: .leading, spacing: 2) {
                                Text(n.name).font(.system(size: 13, weight: .semibold)).foregroundColor(theme.blue)
                                ForEach(n.lines.indices, id: \.self) { i in
                                    HStack(alignment: .top, spacing: 6) {
                                        Text("•").font(.system(size: 13)).foregroundColor(theme.text3)
                                        Text(n.lines[i])
                                            .font(.system(size: 13))
                                            .foregroundColor(theme.text2)
                                            .lineSpacing(4)
                                            .frame(maxWidth: .infinity, alignment: .leading)
                                    }
                                }
                            }
                            .padding(.top, 4)
                        }
                    }
                }
            }
        }
    }
}
