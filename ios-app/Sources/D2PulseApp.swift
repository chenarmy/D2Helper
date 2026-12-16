import SwiftUI

enum AppNavDest: Hashable {
    case player(String)
    case match(String)
    case friends
    case blacklist
    case aiSettings
}

@main
struct D2PulseApp: App {
    @StateObject private var store = LocalStore()
    @State private var selectedTab = 0
    private let client = OpenDotaClient()
    private let aiClient = AiClient()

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

                MineView(client: client, aiClient: aiClient)
                    .tabItem {
                        Label("我的", systemImage: "person.fill")
                    }
                    .tag(2)
            }
            .tint(store.data.settings.darkMode ? Color(hex: 0x3C7EFF) : Color(hex: 0x165DFF))
            .preferredColorScheme(store.data.settings.darkMode ? .dark : .light)
            .environmentObject(store)
        }
    }
}
