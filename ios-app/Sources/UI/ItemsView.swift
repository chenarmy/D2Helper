import SwiftUI

/// 物品资料库：基础 / 升级 / 中立三个页签，按分区摆卡片（图标、名字、价格、胜率、出门 / 前期 / 后期），点卡片进物品资料。
/// 物品表是内置的（ItemInfo），打开就有；胜率按列表里出现的物品一件一件从 OpenDota 取（见 ItemRateLoader），没取到前显示 --
struct ItemsView: View {
    @EnvironmentObject var store: LocalStore
    let client: OpenDotaClient

    // basic / upgrade / neutral
    @State private var tab = "basic"
    @State private var query = ""
    @StateObject private var rateLoader = ItemRateLoader()

    private var theme: ArcoTheme { ArcoTheme(dark: store.data.settings.darkMode) }
    /// 当前页签下、按搜索词过滤后的分区（本地过滤，不发请求）
    private var sections: [ItemLibrary.Section] { ItemLibrary.sections(groupKey: tab, query: query) }
    private let columns = Array(repeating: GridItem(.flexible(), spacing: 8), count: 4)

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 8) {
                searchCard
                ArcoSegmented(options: [("basic", "基础物品"), ("upgrade", "升级物品"), ("neutral", "中立物品")], selected: tab, theme: theme) { next in
                    if next != tab { tab = next }
                }
                if sections.isEmpty {
                    ArcoCard(theme: theme) {
                        EmptyStateView(title: query.isEmpty ? "没有物品" : "没有匹配的物品", text: query.isEmpty ? "稍后再试" : "换个名字试试", theme: theme)
                    }
                } else {
                    ForEach(sections) { section in
                        sectionHeader(section)
                        LazyVGrid(columns: columns, spacing: 8) {
                            ForEach(section.items, id: \.id) { item in
                                itemCard(item)
                            }
                        }
                    }
                    Text("胜率来自近期对局里做出这件装备的样本；显示 -- 的是还在统计，或没有样本（消耗品、不会做出来的物品）")
                        .font(.system(size: 12))
                        .foregroundColor(theme.text3)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.horizontal, 4)
                        .padding(.top, 4)
                }
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 12)
        }
        .background(theme.canvas)
        .navigationTitle("物品资料库")
        .navigationBarTitleDisplayMode(.inline)
        .task {
            // 取胜率的方法在页面上接上（设置和客户端在主线程读好再交给加载器）
            let s = store.data.settings
            rateLoader.fetch = { id in
                await client.loadItemRate(itemId: id, base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey)
            }
        }
    }

    private var searchCard: some View {
        ArcoCard(theme: theme, padding: 6, spacing: 0) {
            HStack(spacing: 8) {
                Image(systemName: "magnifyingglass").font(.system(size: 14)).foregroundColor(theme.text3)
                TextField("请输入物品名字", text: $query)
                    .font(.system(size: 14))
                    .autocapitalization(.none)
                    .disableAutocorrection(true)
            }
            .padding(.horizontal, 6)
        }
    }

    private func sectionHeader(_ section: ItemLibrary.Section) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: 4) {
            Text(section.label).font(.system(size: 13, weight: .bold)).foregroundColor(theme.text2)
            Text("· \(section.items.count) 件").font(.system(size: 12)).foregroundColor(theme.text3)
        }
        .padding(.top, 4)
    }

    /// 一张卡片：图标、名字、价格、胜率；左上角是推荐标记。卡片出现时登记一下胜率
    private func itemCard(_ item: ItemInfo.Info) -> some View {
        NavigationLink(value: AppNavDest.item(item.id)) {
            VStack(spacing: 3) {
                ItemIconBox(iconUrl: ItemLibrary.iconUrl(item), name: item.name, width: 44, height: 33, theme: theme)
                Text(item.name).font(.system(size: 11)).foregroundColor(theme.text1).lineLimit(1)
                HStack(spacing: 3) {
                    Circle().fill(theme.orange).frame(width: 5, height: 5)
                    Text(item.cost > 0 ? "\(item.cost)" : "不可购买")
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundColor(item.cost > 0 ? theme.textOrange : theme.text3)
                        .lineLimit(1)
                }
                rateText(item)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 8)
            .padding(.horizontal, 4)
            .background(theme.card)
            .clipShape(RoundedRectangle(cornerRadius: 12))
            .overlay(
                RoundedRectangle(cornerRadius: 12)
                    .stroke(theme.dark ? Color(hex: 0xFFE1AA, opacity: 0.08) : theme.border.opacity(0.85), lineWidth: 0.75)
            )
            .shadow(color: theme.dark ? .clear : Color(hex: 0x1A1715, opacity: 0.035), radius: 6, x: 0, y: 2)
            .overlay(alignment: .topLeading) {
                let sug = ItemLibrary.suggestLabel(item)
                if !sug.isEmpty {
                    ItemSuggestTag(text: sug, theme: theme).padding(5)
                }
            }
            .contentShape(RoundedRectangle(cornerRadius: 12))
        }
        .buttonStyle(.plain)
        .onAppear { rateLoader.request(item) }
    }

    @ViewBuilder
    private func rateText(_ item: ItemInfo.Info) -> some View {
        if let rate = rateLoader.rates[item.id] {
            HStack(spacing: 2) {
                Text("胜率").font(.system(size: 10)).foregroundColor(theme.text3)
                Text(DotaMeta.fmtPct(rate.winRate))
                    .font(.system(size: 10, weight: .semibold))
                    .foregroundColor(rate.winRate >= 50 ? theme.textGreen : theme.textRed)
            }
        } else {
            Text("胜率 --").font(.system(size: 10)).foregroundColor(theme.text3)
        }
    }
}
