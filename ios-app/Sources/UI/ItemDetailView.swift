import SwiftUI

/// 物品资料：图标 / 价格 / 胜率，描述、属性、冷却 / 魔耗 / 施法方式、背景，合成需要 / 可以合成，改动。
/// 资料来自内置的物品表（打开就有）；胜率（itemTimings）和改动（Valve 补丁说明）随后取
struct ItemDetailView: View {
    @EnvironmentObject var store: LocalStore
    let itemId: Int
    let client: OpenDotaClient

    @State private var rate: ItemLibrary.Rate? = nil
    @State private var changes: [ItemLibrary.ChangePatch] = []
    // "" 没在取 | loading | failed（离线且从未缓存过）
    @State private var changesState = ""

    private var theme: ArcoTheme { ArcoTheme(dark: store.data.settings.darkMode) }
    private var item: ItemInfo.Info? { ItemInfo.items[itemId] }

    var body: some View {
        ScrollView {
            VStack(spacing: 12) {
                if let it = item {
                    headerCard(it)
                    detailCard(it)
                    let components = it.components.compactMap { ItemInfo.items[$0] }
                    if !components.isEmpty {
                        let hasCost = components.contains { $0.cost > 0 }
                        let aside = hasCost ? "配件合计 \(components.reduce(0) { $0 + $1.cost }) 金币" : ""
                        relateCard(title: "合成需要", aside: aside, items: components)
                    }
                    let builds = it.builds.compactMap { ItemInfo.items[$0] }
                    if !builds.isEmpty {
                        relateCard(title: "可以合成", aside: "", items: builds)
                    }
                    changesCard
                } else {
                    ArcoCard(theme: theme) {
                        EmptyStateView(title: "没有这件物品", text: "内置的物品表里没有它，可能是新版本刚加入的", theme: theme)
                    }
                }
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 12)
        }
        .background(theme.canvas)
        .navigationTitle(item?.name ?? "物品资料")
        .navigationBarTitleDisplayMode(.inline)
        .refreshable { await load(force: true) }
        .task(id: itemId) { await load(force: false) }
    }

    // MARK: - 组件

    private func headerCard(_ it: ItemInfo.Info) -> some View {
        ArcoCard(theme: theme, padding: 0, spacing: 0) {
            HStack(alignment: .center, spacing: 14) {
                ItemIconBox(iconUrl: ItemLibrary.iconUrl(it), name: it.name, width: 76, height: 58, radius: 10, theme: theme)
                VStack(alignment: .leading, spacing: 4) {
                    Text(it.name).font(.system(size: 20, weight: .heavy)).foregroundColor(theme.text1).lineLimit(1)
                    FlowLayout(spacing: 6, lineSpacing: 4) {
                        ArcoTagView(text: ItemLibrary.categoryLabel(it), tone: "blue", theme: theme)
                        if it.tier > 0 { ArcoTagView(text: "\(it.tier) 级中立", tone: "gray", theme: theme) }
                        Text(it.cost > 0 ? "\(it.cost) 金币" : "不可购买")
                            .font(.system(size: 12, weight: .bold))
                            .foregroundColor(it.cost > 0 ? theme.textOrange : theme.text3)
                        if let rate = rate {
                            HStack(spacing: 2) {
                                Text("胜率").font(.system(size: 12)).foregroundColor(theme.text3)
                                Text(DotaMeta.fmtPct(rate.winRate))
                                    .font(.system(size: 12, weight: .bold))
                                    .foregroundColor(rate.winRate >= 50 ? theme.textGreen : theme.textRed)
                            }
                        }
                    }
                    if !it.nameEn.isEmpty {
                        Text(it.nameEn).font(.system(size: 11)).foregroundColor(theme.text3).lineLimit(1)
                    }
                }
            }
            .padding(15)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(
                LinearGradient(
                    colors: [theme.gold.opacity(theme.dark ? 0.10 : 0.07), Color.clear],
                    startPoint: .topLeading,
                    endPoint: .bottomTrailing
                )
            )
            .clipShape(RoundedRectangle(cornerRadius: 18))
        }
    }

    /// 描述、属性、冷却 / 魔耗 / 施法方式、背景
    private func detailCard(_ it: ItemInfo.Info) -> some View {
        ArcoCard(theme: theme, spacing: 8) {
            if !it.desc.isEmpty {
                Text(it.desc)
                    .font(.system(size: 13))
                    .foregroundColor(theme.text2)
                    .lineSpacing(5)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            if !it.values.isEmpty {
                LazyVGrid(columns: [GridItem(.flexible(), spacing: 12), GridItem(.flexible(), spacing: 12)], alignment: .leading, spacing: 2) {
                    ForEach(Array(it.values.enumerated()), id: \.offset) { _, v in
                        StatLineView(label: v.header, value: v.values.joined(separator: " / "), theme: theme)
                    }
                }
            }
            let extras = [
                (it.cooldown.isEmpty || it.cooldown == "0") ? "" : "冷却 \(it.cooldown) 秒",
                (it.mana.isEmpty || it.mana == "0") ? "" : "魔法消耗 \(it.mana)",
                it.behavior
            ].filter { !$0.isEmpty }
            if !extras.isEmpty {
                Text(extras.joined(separator: " · ")).font(.system(size: 12)).foregroundColor(theme.text3)
            }
            if !it.lore.isEmpty {
                Text(it.lore)
                    .font(.system(size: 12))
                    .italic()
                    .foregroundColor(theme.text3)
                    .lineSpacing(4)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.top, 2)
            }
        }
    }

    /// 合成关系：一排物品胶囊，点了进那件物品的资料
    private func relateCard(title: String, aside: String, items: [ItemInfo.Info]) -> some View {
        ArcoCard(theme: theme, spacing: 8) {
            CardCaption(title: title, aside: aside, theme: theme)
            FlowLayout(spacing: 6, lineSpacing: 6) {
                ForEach(items, id: \.id) { x in
                    ItemChipLink(itemId: x.id, name: x.name, iconUrl: ItemLibrary.iconUrl(x), extra: x.cost > 0 ? "\(x.cost)" : "", theme: theme)
                }
            }
        }
    }

    @ViewBuilder
    private var changesCard: some View {
        if changesState == "failed" && changes.isEmpty {
            ArcoCard(theme: theme) {
                ErrorStateView(message: "暂时拿不到改动说明", theme: theme) { Task { await load(force: true) } }
            }
        } else if !changes.isEmpty {
            ArcoCard(theme: theme, spacing: 8) {
                CardCaption(title: "改动", theme: theme)
                ForEach(changes) { c in
                    VStack(alignment: .leading, spacing: 2) {
                        Text("\(c.version) · \(c.date)").font(.system(size: 13, weight: .bold)).foregroundColor(theme.blue)
                        ForEach(c.notes.indices, id: \.self) { i in
                            HStack(alignment: .top, spacing: 6) {
                                Text("•").font(.system(size: 12)).foregroundColor(theme.text3)
                                Text(c.notes[i])
                                    .font(.system(size: 12))
                                    .foregroundColor(theme.text2)
                                    .lineSpacing(3)
                                    .frame(maxWidth: .infinity, alignment: .leading)
                            }
                        }
                    }
                }
            }
        }
    }

    // MARK: - 数据

    /// 胜率和改动同时取：胜率一件一次请求；改动要翻最近 12 个补丁的说明（Valve，缓存 1 天，所有物品共用）
    private func load(force: Bool) async {
        guard item != nil else { return }
        let s = store.data.settings
        changesState = "loading"
        async let rateTask = client.loadItemRate(itemId: itemId, base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey)
        do {
            changes = try await client.loadItemChanges(itemId: itemId, base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey)
            changesState = ""
        } catch {
            changesState = "failed"
        }
        rate = await rateTask
    }
}
