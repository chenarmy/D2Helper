import SwiftUI
import UIKit

struct MatchDetailView: View {
    @EnvironmentObject var store: LocalStore
    let matchId: String
    let client: OpenDotaClient
    let aiClient: AiClient

    @State private var detail: MatchDetail? = nil
    @State private var loading = true
    @State private var viewTab = "overview" // overview | combat | economy
    @State private var copied = false
    @State private var aiResult: String? = nil
    @State private var aiLoading = false
    @State private var aiError: String? = nil
    @State private var showAiSettings = false

    private var theme: ArcoTheme { ArcoTheme(dark: store.data.settings.darkMode) }
    private var aiProfile: LlmProfile { store.data.settings.currentAiProfile }

    var body: some View {
        ScrollView {
            VStack(spacing: 10) {
                if loading || detail == nil {
                    ArcoCard(theme: theme) {
                        HStack { Spacer(); ProgressView().padding(.vertical, 32); Spacer() }
                    }
                } else if let d = detail {
                    let all = d.radiant + d.dire
                    let maxHeroDmg = max(1, all.map(\.heroDamage).max() ?? 1)
                    let maxDmgTaken = max(1, all.compactMap(\.damageTaken).max() ?? 1)
                    let maxNetWorth = max(1, all.map(\.netWorth).max() ?? 1)

                    ArcoCard(theme: theme) {
                        VStack(spacing: 6) {
                            HStack(spacing: 6) {
                                ArcoTagView(text: d.mode, tone: "gray", theme: theme)
                                ArcoTagView(text: d.ago, tone: "gray", theme: theme)
                            }
                            Text(d.radiantWin ? "天辉胜利" : "夜魇胜利")
                                .font(.system(size: 18, weight: .bold))
                                .foregroundColor(d.radiantWin ? theme.green : theme.red)
                            HStack(spacing: 16) {
                                Text("\(d.radiantScore)").font(.system(size: 26, weight: .heavy)).foregroundColor(theme.green)
                                Text(d.duration).font(.system(size: 13)).foregroundColor(theme.text3)
                                Text("\(d.direScore)").font(.system(size: 26, weight: .heavy)).foregroundColor(theme.red)
                            }
                            Button(action: {
                                UIPasteboard.general.string = d.matchId
                                copied = true
                            }) {
                                Text(copied ? "已复制 Match ID: \(d.matchId)" : "Match ID: \(d.matchId)（点击复制）· 点击公开玩家查档案")
                                    .font(.system(size: 11)).foregroundColor(theme.text3)
                            }

                            VStack(spacing: 6) {
                                teamCompareRow("总经济", d.radiantNetWorth, d.direNetWorth)
                                teamCompareRow("总伤害", d.radiantHeroDamage, d.direHeroDamage)
                                teamCompareRow("总推塔", d.radiantTowerDamage, d.direTowerDamage)
                            }
                            .padding(.top, 6)
                        }
                        .frame(maxWidth: .infinity)
                    }

                    AiAnalysisCardView(
                        title: "AI 复盘本局战报",
                        buttonText: "复盘本局",
                        modelBadge: aiProfile.model,
                        result: aiResult,
                        loading: aiLoading,
                        error: aiError,
                        hasApiKey: !aiProfile.apiKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
                        theme: theme,
                        onAnalyze: {
                            aiLoading = true; aiError = nil
                            Task {
                                do {
                                    aiResult = try await aiClient.analyzeMatch(profile: aiProfile, detail: d)
                                } catch { aiError = error.localizedDescription }
                                aiLoading = false
                            }
                        },
                        onOpenSettings: { showAiSettings = true }
                    )

                    ArcoCard(theme: theme) {
                        Picker("数据维度", selection: $viewTab) {
                            Text("综合与出装").tag("overview")
                            Text("输出与承伤").tag("combat")
                            Text("经济与补刀").tag("economy")
                        }
                        .pickerStyle(.segmented)
                    }

                    teamCard(title: "天辉方 Radiant", winner: d.radiantWin, isRad: true, players: d.radiant, maxHD: maxHeroDmg, maxDT: maxDmgTaken, maxNW: maxNetWorth)
                    teamCard(title: "夜魇方 Dire", winner: !d.radiantWin, isRad: false, players: d.dire, maxHD: maxHeroDmg, maxDT: maxDmgTaken, maxNW: maxNetWorth)
                }
            }
            .padding(12)
        }
        .background(theme.canvas)
        .navigationTitle("对局战报")
        .navigationBarTitleDisplayMode(.inline)
        .navigationDestination(isPresented: $showAiSettings) {
            AiSettingsView(aiClient: aiClient)
        }
        .task {
            loading = true
            let s = store.data.settings
            // 对局详情基本不变：本地有缓存会立即显示，onRefreshed 只在后台拿到不同的数据时回调
            detail = try? await client.loadMatchDetail(
                base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey, matchId: matchId,
                onRefreshed: { fresh in
                    Task { @MainActor in self.detail = fresh }
                }
            )
            loading = false
        }
    }

    private func teamCompareRow(_ label: String, _ rad: Int, _ dire: Int) -> some View {
        VStack(spacing: 3) {
            HStack {
                Text("\(DotaMeta.fmt1(Double(rad) / 1000.0))k").font(.system(size: 11, weight: .semibold)).foregroundColor(theme.green)
                Spacer()
                Text(label).font(.system(size: 10)).foregroundColor(theme.text3)
                Spacer()
                Text("\(DotaMeta.fmt1(Double(dire) / 1000.0))k").font(.system(size: 11, weight: .semibold)).foregroundColor(theme.red)
            }
            SplitWinBarView(win: rad, lose: dire, theme: theme)
        }
    }

    private func teamCard(title: String, winner: Bool, isRad: Bool, players: [MatchPlayerDetail], maxHD: Int, maxDT: Int, maxNW: Int) -> some View {
        ArcoCard(theme: theme) {
            HStack {
                Text(title)
                Spacer()
                Text(winner ? "胜利" : "失败")
            }
            .font(.system(size: 12, weight: .semibold))
            .foregroundColor(isRad ? theme.green : theme.red)
            .padding(.horizontal, 10).padding(.vertical, 7)
            .background(isRad ? theme.greenBg : theme.redBg)
            .cornerRadius(6)

            ForEach(players) { p in
                if p.isPublic, let accId = p.accountId {
                    NavigationLink(value: AppNavDest.player(accId)) {
                        playerRow(p, maxHD: maxHD, maxDT: maxDT, maxNW: maxNW)
                    }
                } else {
                    playerRow(p, maxHD: maxHD, maxDT: maxDT, maxNW: maxNW)
                }
                Divider()
            }
        }
    }

    private func badgeTone(_ b: String) -> String {
        switch b {
        case "MVP": return "orange"
        case "魂": return "purple"
        case "输出王": return "red"
        case "承伤王": return "green"
        default: return "blue"
        }
    }

    private func playerRow(_ p: MatchPlayerDetail, maxHD: Int, maxDT: Int, maxNW: Int) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 9) {
                HeroTileView(short: p.heroShort, colorHex: p.heroColorHex, iconUrl: p.heroIconUrl)
                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 4) {
                        Text(p.name)
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundColor(p.isPublic ? theme.text1 : theme.text3)
                            .lineLimit(1)
                        ForEach(p.badges, id: \.self) { b in
                            ArcoTagView(text: b, tone: badgeTone(b), theme: theme)
                        }
                    }
                    Text("Lv.\(p.level) · 参战 \(DotaMeta.fmtPct(p.killParticipation)) · 伤占 \(DotaMeta.fmtPct(p.dmgSharePct))")
                        .font(.system(size: 10)).foregroundColor(theme.text3)
                }
                Spacer()
                VStack(alignment: .trailing, spacing: 2) {
                    Text("\(p.kills)/\(p.deaths)/\(p.assists)").font(.system(size: 13, weight: .bold)).foregroundColor(theme.text1)
                    Text(p.isPublic ? "查档案 ›" : "匿名")
                        .font(.system(size: 10)).foregroundColor(p.isPublic ? theme.blue : theme.text3)
                }
            }

            if viewTab == "overview" {
                if !p.items.isEmpty {
                    Text("出装：\(p.items.joined(separator: " · "))")
                        .font(.system(size: 11)).foregroundColor(theme.text2).lineLimit(1)
                }
                HStack {
                    let dt = p.damageTaken.map { "\(DotaMeta.fmt1(Double($0) / 1000.0))k" } ?? "--"
                    Text("输出 \(DotaMeta.fmt1(Double(p.heroDamage) / 1000.0))k · 承伤 \(dt)")
                        .font(.system(size: 10)).foregroundColor(theme.text3)
                    Spacer()
                    Text("经济 \(DotaMeta.fmt1(Double(p.netWorth) / 1000.0))k · 补刀 \(p.lastHits)/\(p.denies)")
                        .font(.system(size: 10)).foregroundColor(theme.text3)
                }
            } else if viewTab == "combat" {
                VStack(spacing: 4) {
                    HStack {
                        Text("伤害输出 \(DotaMeta.fmt1(Double(p.heroDamage) / 1000.0))k (\(DotaMeta.fmtPct(p.dmgSharePct)))")
                            .font(.system(size: 11)).foregroundColor(theme.text2)
                        Spacer()
                        Text("推塔 \(DotaMeta.fmt1(Double(p.towerDamage) / 1000.0))k · 治疗 \(DotaMeta.fmt1(Double(p.heroHealing) / 1000.0))k")
                            .font(.system(size: 10)).foregroundColor(theme.text3)
                    }
                    ProgressView(value: Double(p.heroDamage), total: Double(maxHD)).tint(theme.red)

                    HStack {
                        Text("承受伤害 \(p.damageTaken.map { "\(DotaMeta.fmt1(Double($0) / 1000.0))k" } ?? "未解析(--)")")
                            .font(.system(size: 11)).foregroundColor(theme.text2)
                        Spacer()
                        Text("真/假眼 \(p.senPlaced)/\(p.obsPlaced)").font(.system(size: 10)).foregroundColor(theme.text3)
                    }
                    if let dt = p.damageTaken {
                        ProgressView(value: Double(dt), total: Double(maxDT)).tint(theme.green)
                    }
                }
            } else {
                VStack(spacing: 4) {
                    HStack {
                        Text("总经济 \(DotaMeta.fmt1(Double(p.netWorth) / 1000.0))k · GPM \(p.gpm) · XPM \(p.xpm)")
                            .font(.system(size: 11)).foregroundColor(theme.text2)
                        Spacer()
                        Text("正/反补 \(p.lastHits)/\(p.denies)").font(.system(size: 11, weight: .semibold)).foregroundColor(theme.text1)
                    }
                    ProgressView(value: Double(p.netWorth), total: Double(maxNW)).tint(theme.orange)
                }
            }
        }
        .padding(.vertical, 5)
    }
}
