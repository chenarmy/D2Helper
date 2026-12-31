import SwiftUI

/// 职业选手榜：最近还在打职业比赛的强队及其现役阵容（约 100 人，每天同步）。按队伍分组，可以按选手或队伍搜索。
struct ProsView: View {
    @EnvironmentObject var store: LocalStore
    let client: OpenDotaClient

    @State private var scene: ProScene? = nil
    @State private var query = ""

    private var theme: ArcoTheme { ArcoTheme(dark: store.data.settings.darkMode) }

    private var cards: [ProTeam] {
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let all = scene?.teams ?? []
        if q.isEmpty { return all }
        return all.filter { t in
            t.name.lowercased().contains(q) || t.players.contains { $0.name.lowercased().contains(q) }
        }
    }

    private var metaText: String? {
        guard let sc = scene, !sc.teams.isEmpty else { return nil }
        let base = "共 \(sc.total) 人 · \(sc.teams.count) 支队"
        if sc.generatedAt > 0 {
            return "\(base) · 按队伍评分排序 · \(DotaMeta.whenText(sc.generatedAt, fallback: ""))更新"
        }
        return "\(base) · 内置名单"
    }

    var body: some View {
        ScrollView {
            VStack(spacing: 12) {
                // 搜索框
                HStack(spacing: 8) {
                    Image(systemName: "magnifyingglass").foregroundColor(theme.text3)
                    TextField("搜索选手或队伍", text: $query)
                        .font(.system(size: 14))
                        .autocapitalization(.none)
                        .disableAutocorrection(true)
                    if !query.isEmpty {
                        Button {
                            query = ""
                        } label: {
                            Image(systemName: "xmark.circle.fill").foregroundColor(theme.text3)
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .background(theme.card)
                .clipShape(RoundedRectangle(cornerRadius: 14))
                .overlay(
                    RoundedRectangle(cornerRadius: 14)
                        .stroke(theme.dark ? Color(hex: 0xFFE1AA, opacity: 0.09) : theme.border.opacity(0.85), lineWidth: 0.75)
                )
                .shadow(color: theme.dark ? .clear : Color(hex: 0x1A1715, opacity: 0.035), radius: 6, x: 0, y: 2)

                if let meta = metaText {
                    Text(meta)
                        .font(.system(size: 12))
                        .foregroundColor(theme.text3)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.horizontal, 4)
                }

                if scene == nil || (scene?.teams.isEmpty ?? true) {
                    VStack(spacing: 12) {
                        ForEach(0..<3, id: \.self) { _ in
                            ArcoCard(theme: theme, spacing: 8) {
                                HStack(spacing: 10) {
                                    Skeleton(theme: theme, radius: 8).frame(width: 32, height: 32)
                                    VStack(alignment: .leading, spacing: 6) {
                                        SkeletonLine(theme: theme, width: 140)
                                        SkeletonLine(theme: theme, width: 220)
                                    }
                                    Spacer(minLength: 0)
                                }
                                HStack(spacing: 12) {
                                    Skeleton(theme: theme, radius: 20).frame(width: 40, height: 40)
                                    SkeletonLine(theme: theme, width: 110)
                                    Spacer(minLength: 0)
                                }
                            }
                        }
                        Text("正在加载职业选手…")
                            .font(.system(size: 12))
                            .foregroundColor(theme.text3)
                            .frame(maxWidth: .infinity)
                    }
                } else if cards.isEmpty {
                    ArcoCard(theme: theme) {
                        EmptyStateView(title: "没有匹配的选手或队伍", text: "换个名字或队伍试试", theme: theme)
                    }
                } else {
                    VStack(spacing: 12) {
                        ForEach(cards) { team in
                            teamCard(team)
                        }
                    }
                }
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 12)
        }
        .background(theme.canvas)
        .navigationTitle("职业选手")
        .navigationBarTitleDisplayMode(.inline)
        .task {
            let s = store.data.settings
            let loaded = await client.loadProScene(base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey, onSynced: { fresh in
                scene = fresh
            })
            if scene == nil { scene = loaded }
        }
    }

    private func teamCard(_ team: ProTeam) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: 10) {
                TeamLogoView(team: team)
                VStack(alignment: .leading, spacing: 3) {
                    HStack(spacing: 8) {
                        if team.rank > 0 {
                            Text("\(team.rank)")
                                .font(.system(size: 12, weight: .heavy))
                                .foregroundColor(team.rank <= 3 ? Color(hex: 0x1A1408) : theme.text2)
                                .padding(.horizontal, 6)
                                .padding(.vertical, 1)
                                .background(team.rank <= 3 ? theme.gold : theme.fill2)
                                .clipShape(Capsule())
                        }
                        Text(team.name).font(.system(size: 16, weight: .bold)).foregroundColor(theme.text1).lineLimit(1)
                    }
                    Text(teamSub(team)).font(.system(size: 12)).foregroundColor(theme.text3).lineLimit(1)
                }
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 12)
            .padding(.top, 10)
            .padding(.bottom, 8)
            .background(
                LinearGradient(
                    colors: [team.rank > 0 && team.rank <= 3 ? theme.gold.opacity(theme.dark ? 0.14 : 0.10) : Color.clear, Color.clear],
                    startPoint: .topLeading,
                    endPoint: .bottomTrailing
                )
            )
            RowDivider(theme: theme)
            VStack(spacing: 0) {
                ForEach(team.players) { p in
                    NavigationLink(value: AppNavDest.player(p.accountId)) {
                        HStack(spacing: 12) {
                            AvatarImage(url: p.avatarUrl, name: p.name, size: 36, circle: true, theme: theme)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(p.name).font(.system(size: 15, weight: .semibold)).foregroundColor(theme.text1).lineLimit(1)
                                if p.games > 0 {
                                    Text("同队 \(p.games) 场 · 胜率 \(DotaMeta.fmtPct(p.winRate))")
                                        .font(.system(size: 12))
                                        .foregroundColor(theme.text3)
                                        .lineLimit(1)
                                }
                            }
                            Spacer(minLength: 8)
                            Chevron(theme: theme)
                        }
                        .frame(minHeight: 48)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 12)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(theme.card)
        .clipShape(RoundedRectangle(cornerRadius: 18))
        .overlay(
            RoundedRectangle(cornerRadius: 18)
                .stroke(theme.dark ? Color(hex: 0xFFE1AA, opacity: 0.09) : theme.border.opacity(0.85), lineWidth: 0.75)
        )
        .shadow(color: theme.dark ? .clear : Color(hex: 0x1A1715, opacity: 0.045), radius: 10, x: 0, y: 3)
    }

    private func teamSub(_ team: ProTeam) -> String {
        let last = team.lastMatchTime > 0 ? " · 最近一场 \(DotaMeta.whenText(team.lastMatchTime, fallback: ""))" : ""
        // 胜 / 负一律写成"x 胜 / y 负"
        return "评分 \(team.rating) · \(team.wins) 胜 / \(team.losses) 负\(last)"
    }
}
