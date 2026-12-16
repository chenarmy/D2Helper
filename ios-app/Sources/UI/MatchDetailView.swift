import SwiftUI
import UIKit

struct MatchDetailView: View {
    @EnvironmentObject var store: LocalStore
    let matchId: String
    let client: OpenDotaClient
    let aiClient: AiClient

    @State private var detail: MatchDetail? = nil
    @State private var loading = true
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
                    let maxDmg = max(1, (d.radiant + d.dire).map(\.heroDamage).max() ?? 1)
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

                    teamCard(title: "天辉方 Radiant", winner: d.radiantWin, isRad: true, players: d.radiant, maxDmg: maxDmg)
                    teamCard(title: "夜魇方 Dire", winner: !d.radiantWin, isRad: false, players: d.dire, maxDmg: maxDmg)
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
            detail = try? await client.loadMatchDetail(base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey, matchId: matchId)
            loading = false
        }
    }

    private func teamCard(title: String, winner: Bool, isRad: Bool, players: [MatchPlayerDetail], maxDmg: Int) -> some View {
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
                        playerRow(p, maxDmg: maxDmg)
                    }
                } else {
                    playerRow(p, maxDmg: maxDmg)
                }
                Divider()
            }
        }
    }

    private func playerRow(_ p: MatchPlayerDetail, maxDmg: Int) -> some View {
        HStack(spacing: 9) {
            HeroTileView(short: p.heroShort, colorHex: p.heroColorHex)
            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 5) {
                    Text(p.name)
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundColor(p.isPublic ? theme.text1 : theme.text3)
                        .lineLimit(1)
                    if p.isPublic {
                        ArcoTagView(text: "查档案 ›", tone: "blue", theme: theme)
                    }
                }
                if !p.items.isEmpty {
                    Text(p.items.joined(separator: " · "))
                        .font(.system(size: 10)).foregroundColor(theme.text3).lineLimit(1)
                }
            }
            Spacer()
            VStack(alignment: .trailing, spacing: 3) {
                Text("\(p.kills)/\(p.deaths)/\(p.assists)").font(.system(size: 13, weight: .bold)).foregroundColor(theme.text1)
                Text(String(format: "GPM %d · %.1fk", p.gpm, Double(p.heroDamage) / 1000.0))
                    .font(.system(size: 10)).foregroundColor(theme.text3)
                ProgressView(value: Double(p.heroDamage), total: Double(maxDmg))
                    .tint(theme.blue)
                    .frame(width: 78)
            }
        }
        .padding(.vertical, 4)
    }
}
