import SwiftUI

enum AppNavDest: Hashable {
    case player(String)
    case match(String)
    case social(String) // "FRIEND" | "FOLLOW" | "PEERS"
    case blacklist
    case aiSettings
    case pros
    case esports // 赛事中心
    case league(String) // 一个赛事（参数 = OpenDota 的 leagueid）
    case heroBoard // 英雄榜（v1.5.0）
    case hero(Int) // 英雄资料（参数 = 英雄编号）
    case items // 物品资料库
    case item(Int) // 物品资料（参数 = 物品编号）
    case weekly(String) // 每周战报（参数 = 账号 ID）
    case event(String) // 迷乱奇境活动统计（参数 = 账号 ID）
    case steam // Steam 物品库存
}

@main
struct D2PulseApp: App {
    @StateObject private var store = LocalStore()
    @State private var selectedTab = 0
    @State private var pendingRelease: AppReleaseInfo? = nil
    private let client = OpenDotaClient()
    private let aiClient = AiClient()
    private let updater = UpdateChecker()

    var body: some Scene {
        WindowGroup {
            TabView(selection: $selectedTab) {
                HomeView(client: client, aiClient: aiClient, onSwitchToExplore: { selectedTab = 1 })
                    .tabItem {
                        Label("战绩", systemImage: "square.grid.2x2.fill")
                    }
                    .tag(0)

                ExploreView(client: client, aiClient: aiClient)
                    .tabItem {
                        Label("发现", systemImage: "safari.fill")
                    }
                    .tag(1)

                MineView(client: client, aiClient: aiClient, updater: updater)
                    .tabItem {
                        Label("我的", systemImage: "person.fill")
                    }
                    .tag(2)
            }
            .tint(ArcoTheme(dark: store.data.settings.darkMode).blue)
            .preferredColorScheme(store.data.settings.darkMode ? .dark : .light)
            .environmentObject(store)
            .task {
                if let info = await updater.checkLatest(), info.hasUpdate {
                    pendingRelease = info
                }
                // 延迟 1.5s 再静默预缓存全部英雄与物品图标，不抢占首屏接口带宽
                try? await Task.sleep(nanoseconds: 1_500_000_000)
                Task.detached(priority: .background) {
                    await ImageStore.shared.prefetchStaticAssets()
                }
            }
            .sheet(item: $pendingRelease) { rel in
                UpdateReleaseSheet(release: rel, theme: ArcoTheme(dark: store.data.settings.darkMode))
            }
        }
    }
}
