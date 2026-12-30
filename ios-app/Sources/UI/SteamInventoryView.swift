import SwiftUI

/*
 * Steam 物品库存（v1.5.2）：Steam 不允许匿名读库存，只能用用户自己的 Steam Web API Key（而且只能看 Key 所属账号的库存）。
 * Key 只存在本机（LocalStore 的设置里；备份文件不带它），请求直接发往 Steam，不经过我们的服务器。
 * - 没有 Key：说明 + 三步 + 输入框 + 保存；
 * - 有 Key：账号胶囊（默认主号）→ 搜索 + 分类胶囊（带数量）→ 按分类分段的 3 列格子（图标、品质色条、名字、英雄 / 类型、数量）
 *   → 刷新；最下面是"更换或清除 Key"。
 * 网络和缓存在 Services/SteamClient.swift（库存 10 分钟、class 信息 7 天），整理规则在 Domain/SteamItems.swift；
 * 版面和文案跟网页的 renderSteam 一致。
 */
struct SteamInventoryView: View {
    @EnvironmentObject var store: LocalStore
    /// 只用来取已绑定账号的昵称（账号胶囊上的名字）；库存的请求走 SteamClient
    let client: OpenDotaClient

    @State private var cards: [BoundAccountCard] = []
    // 选中的账号；nil = 默认主号（没有主号取第一个）
    @State private var selectedAccount: String? = nil
    // all / hero / courier / ward / other
    @State private var category = "all"
    @State private var query = ""
    @State private var inventory: SteamInventory? = nil
    @State private var loading = false
    @State private var loadError: String? = nil
    // 请求令牌：切换账号 / 刷新重叠时只让最新一次的结果写回
    @State private var loadToken = 0
    // Key 输入框：没 Key 时的"保存 Key"和有 Key 时的"更换或清除"共用
    @State private var keyInput = ""
    @State private var keyStatus: String? = nil
    @State private var keyStatusIsError = false

    /// 账号胶囊
    private struct Account: Identifiable {
        let id: String
        let name: String
        let isPrimary: Bool
    }

    /// 格子按分类分的一段
    private struct ItemSection: Identifiable {
        var id: String { key }
        let key: String
        let label: String
        let items: [SteamItem]
    }

    private var theme: ArcoTheme { ArcoTheme(dark: store.data.settings.darkMode) }
    private var hasKey: Bool { !store.data.settings.steamApiKey.isEmpty }
    private var columns: [GridItem] { Array(repeating: GridItem(.flexible(), spacing: 8), count: 3) }

    /// 绑定的账号：有昵称用昵称，没有用备注名（主号 / 小号）
    private var accounts: [Account] {
        store.data.boundAccounts.map { acc in
            let persona = cards.first { $0.account.accountId == acc.accountId }?.personaName ?? ""
            let name = persona.trimmingCharacters(in: .whitespacesAndNewlines)
            return Account(id: acc.accountId, name: name.isEmpty ? acc.alias : name, isPrimary: acc.isPrimary)
        }
    }

    /// 默认看主号的库存（没有主号就看第一个）
    private var defaultAccountId: String? {
        store.data.boundAccounts.first { $0.isPrimary }?.accountId ?? store.data.boundAccounts.first?.accountId
    }

    private var currentAccountId: String? { selectedAccount ?? defaultAccountId }

    /// 搜索 + 分类过滤后的物品（本地过滤，不发请求）：名字或英雄名包含关键词，再按分类
    private var filtered: [SteamItem] {
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return (inventory?.items ?? []).filter { it in
            if category != "all" && it.category != category { return false }
            if q.isEmpty { return true }
            return it.name.lowercased().contains(q) || it.heroName.lowercased().contains(q)
        }
    }

    /// 按分类分段（英雄饰品 → 信使 → 守卫 → 其它），空的不列
    private var sections: [ItemSection] {
        let list = filtered
        return SteamItems.categoryOrder.compactMap { key in
            let items = list.filter { $0.category == key }
            return items.isEmpty ? nil : ItemSection(key: key, label: SteamItems.categoryLabels[key] ?? key, items: items)
        }
    }

    var body: some View {
        ScrollView {
            VStack(spacing: 12) {
                if hasKey {
                    inventoryContent
                } else {
                    noKeyCard
                }
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 12)
        }
        .background(theme.canvas)
        .navigationTitle("Steam 物品库存")
        .navigationBarTitleDisplayMode(.inline)
        .scrollDismissesKeyboard(.immediately)
        .task(id: currentAccountId ?? "") {
            // 昵称只是胶囊上的字，不耽误库存：另起一个任务去取
            Task { await loadCards() }
            inventory = nil
            loadError = nil
            await load()
        }
    }

    // MARK: - 有 Key

    private var inventoryContent: some View {
        VStack(spacing: 12) {
            headerCard
            if let inv = inventory {
                toolbar
                if sections.isEmpty {
                    ArcoCard(theme: theme) {
                        EmptyStateView(
                            title: query.isEmpty ? "这个分类下没有物品" : "没有匹配的物品",
                            text: query.isEmpty ? "换一个分类看看" : "换个名字或英雄试试",
                            theme: theme
                        )
                    }
                } else {
                    ForEach(sections) { section in
                        sectionHeader(section)
                        LazyVGrid(columns: columns, spacing: 8) {
                            ForEach(section.items) { item in
                                itemCard(item)
                            }
                        }
                    }
                }
                footnote(inv)
            } else if loading {
                gridSkeleton
            } else if let err = loadError {
                ArcoCard(theme: theme) {
                    VStack(spacing: 10) {
                        Text("库存拿不到").font(.system(size: 14, weight: .semibold)).foregroundColor(theme.text2)
                        Text(err)
                            .font(.system(size: 12))
                            .foregroundColor(theme.text3)
                            .multilineTextAlignment(.center)
                            .lineSpacing(3)
                        Button("重试") { Task { await load() } }
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundColor(theme.onAccent)
                            .padding(.horizontal, 18)
                            .padding(.vertical, 8)
                            .background(theme.accentFill)
                            .cornerRadius(10)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 8)
                }
            }
            if let err = loadError, inventory != nil {
                // 已有库存时刷新失败不清空页面，只在上面提示一句
                Text(err)
                    .font(.system(size: 12))
                    .foregroundColor(theme.textRed)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 4)
            }
            keyEditorCard
        }
    }

    /// 标题 + Key 标记 + 账号胶囊（没有绑定账号时提示先去绑定）
    private var headerCard: some View {
        ArcoCard(theme: theme, spacing: 8) {
            HStack(spacing: 8) {
                Text("Steam 物品库存").font(.system(size: 16, weight: .bold)).foregroundColor(theme.text1)
                Spacer(minLength: 8)
                ArcoTagView(text: "Key \(store.steamKeyMasked)", tone: "green", theme: theme)
            }
            let list = accounts
            if list.isEmpty {
                Text("先在「战绩」页绑定账号，才能看它的库存")
                    .font(.system(size: 12))
                    .foregroundColor(theme.text3)
                    .frame(maxWidth: .infinity, alignment: .leading)
            } else {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 6) {
                        ForEach(list) { acc in
                            FilterChipButton(label: acc.name, active: acc.id == currentAccountId, theme: theme) {
                                switchAccount(acc.id)
                            }
                        }
                    }
                    .padding(.vertical, 2)
                }
            }
        }
    }

    /// 搜索框 + 分类胶囊（全部 / 英雄饰品 / 信使 / 守卫 / 其它，后面带数量）
    private var toolbar: some View {
        ArcoCard(theme: theme, padding: 6, spacing: 8) {
            searchField(placeholder: "搜索物品 / 英雄", text: $query, icon: true)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    ForEach(SteamInventoryView.categories, id: \.0) { key, label in
                        FilterChipButton(label: categoryLabel(key, label), active: category == key, theme: theme) {
                            category = key
                        }
                    }
                }
                .padding(.vertical, 2)
            }
        }
    }

    private static let categories: [(String, String)] = [
        ("all", "全部"), ("hero", "英雄饰品"), ("courier", "信使"), ("ward", "守卫"), ("other", "其它")
    ]

    /// 分类胶囊的文字："信使 12"（"全部"不带数量，和网页一致）
    private func categoryLabel(_ key: String, _ label: String) -> String {
        if key == "all" { return label }
        let n = inventory?.byCategory[key] ?? 0
        return n > 0 ? "\(label) \(n)" : label
    }

    private func sectionHeader(_ section: ItemSection) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: 4) {
            Text(section.label).font(.system(size: 13, weight: .bold)).foregroundColor(theme.text2)
            Text("· \(section.items.count) 件").font(.system(size: 12)).foregroundColor(theme.text3)
        }
        .padding(.top, 4)
    }

    /// 一件物品：正方形图标（径向渐变底）、品质色条、两行名字、英雄名 / 类型 + 数量
    private func itemCard(_ it: SteamItem) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            ZStack {
                GeometryReader { geo in
                    RadialGradient(
                        colors: [theme.fill2, theme.fill2.opacity(0)],
                        center: UnitPoint(x: 0.5, y: 0.4),
                        startRadius: 0,
                        endRadius: geo.size.width * 0.7
                    )
                }
                iconView(it)
            }
            .aspectRatio(1, contentMode: .fit)
            .clipShape(RoundedRectangle(cornerRadius: 8))

            Capsule()
                .fill(Color(hex: UInt32(SteamItems.displayColor(it.rarityColor), radix: 16) ?? 0x86909C))
                .frame(height: 3)
                .padding(.top, 6)
                .padding(.horizontal, 2)

            Text(it.name)
                .font(.system(size: 11))
                .foregroundColor(theme.text1)
                .lineLimit(2)
                // 固定两行的高度：名字长短不一时，下面的英雄名 / 数量才对得齐
                .frame(height: 29, alignment: .topLeading)
                .padding(.top, 4)
            Text(subText(it))
                .font(.system(size: 10))
                .foregroundColor(theme.text3)
                .lineLimit(1)
                .padding(.top, 2)
        }
        .padding(8)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(theme.card)
        .clipShape(RoundedRectangle(cornerRadius: 12))
    }

    /// 图标：Steam 的经济图床（见 SteamItems.iconBase）；没有地址或加载失败时写"无图标"
    @ViewBuilder
    private func iconView(_ it: SteamItem) -> some View {
        if !it.iconUrl.isEmpty, let url = URL(string: it.iconUrl) {
            CachedAsyncImage(url: url) { phase in
                if case .success(let img) = phase {
                    img.resizable()
                        .scaledToFit()
                        .padding(2)
                } else if case .failure = phase {
                    noIconText
                }
            }
        } else {
            noIconText
        }
    }

    private var noIconText: some View {
        Text("无图标")
            .font(.system(size: 11))
            .foregroundColor(theme.text3)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(theme.fill2)
    }

    /// 英雄名（没有就写类型）+ "×数量"（只有数量大于 1 时）
    private func subText(_ it: SteamItem) -> String {
        let base = it.heroName.isEmpty ? it.type : it.heroName
        return it.count > 1 ? "\(base) ×\(it.count)" : base
    }

    /// "共 N 件（背包 M 格）· Key 只能查看它自己所属账号的库存" + 刷新
    private func footnote(_ inv: SteamInventory) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: 8) {
            Text("共 \(inv.total) 件（背包 \(inv.slots) 格）· Key 只能查看它自己所属账号的库存")
                .font(.system(size: 12))
                .foregroundColor(theme.text3)
                .frame(maxWidth: .infinity, alignment: .leading)
            Button {
                Task { await load(force: true) }
            } label: {
                Text(loading ? "刷新中…" : "刷新")
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundColor(theme.blue)
                    .frame(minHeight: 32)
            }
            .buttonStyle(.plain)
            .disabled(loading)
        }
        .padding(.horizontal, 4)
        .padding(.top, 4)
    }

    private var gridSkeleton: some View {
        LazyVGrid(columns: columns, spacing: 8) {
            ForEach(0..<6, id: \.self) { _ in
                VStack(spacing: 12) {
                    Skeleton(theme: theme, radius: 8).aspectRatio(1, contentMode: .fit)
                    SkeletonLine(theme: theme, width: 64, height: 12)
                    SkeletonLine(theme: theme, width: 40, height: 10)
                }
                .padding(8)
                .frame(maxWidth: .infinity)
                .background(theme.card)
                .clipShape(RoundedRectangle(cornerRadius: 12))
            }
        }
    }

    // MARK: - Key

    /// 没有 Key：说明 + 三步 + 输入框 + 保存
    private var noKeyCard: some View {
        ArcoCard(theme: theme, spacing: 10) {
            Text("Steam 物品库存").font(.system(size: 16, weight: .bold)).foregroundColor(theme.text1)
            Text("Steam 已经不允许匿名读取库存，需要用你自己的 Steam Web API Key（只能看 Key 所属账号的库存）。")
                .font(.system(size: 13))
                .foregroundColor(theme.text2)
                .lineSpacing(4)
            VStack(alignment: .leading, spacing: 6) {
                (Text("1. 登录 Steam 后打开 ") + Text("steamcommunity.com/dev/apikey").fontWeight(.semibold))
                Text("2. 域名随便填一个（例如 localhost），拿到 32 位的 Key")
                Text("3. 把 Key 填在下面保存")
            }
            .font(.system(size: 13))
            .foregroundColor(theme.text2)
            .frame(maxWidth: .infinity, alignment: .leading)
            searchField(placeholder: "32 位的 Steam Web API Key", text: $keyInput, icon: false)
            primaryButton("保存 Key") { Task { await saveKey() } }
            keyStatusView
            Text("Key 只保存在本机，请求直接发往 Steam，不会经过我们的服务器")
                .font(.system(size: 12))
                .foregroundColor(theme.text3)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 4)
        }
    }

    /// 有 Key 时的"更换或清除 Key"：留空保存 = 清除
    private var keyEditorCard: some View {
        ArcoCard(theme: theme, spacing: 10) {
            Text("更换或清除 Key").font(.system(size: 14, weight: .semibold)).foregroundColor(theme.text1)
            searchField(placeholder: "新的 32 位 Key（留空 = 清除）", text: $keyInput, icon: false)
            Button {
                Task { await saveKey() }
            } label: {
                Text("保存")
                    .font(.system(size: 14, weight: .medium))
                    .foregroundColor(theme.text1)
                    .frame(maxWidth: .infinity)
                    .frame(minHeight: 42)
                    .background(theme.fill2)
                    .clipShape(RoundedRectangle(cornerRadius: 10))
            }
            .buttonStyle(.plain)
            keyStatusView
        }
    }

    @ViewBuilder
    private var keyStatusView: some View {
        if let status = keyStatus {
            Text(status)
                .font(.system(size: 12))
                .foregroundColor(keyStatusIsError ? theme.textRed : theme.textGreen)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 4)
        }
    }

    /// 金底的主按钮（和玩家页的"尝试刷新"一样）
    private func primaryButton(_ title: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.system(size: 14, weight: .semibold))
                .foregroundColor(theme.onAccent)
                .frame(maxWidth: .infinity)
                .frame(minHeight: 42)
                .background(theme.accentFill)
                .clipShape(RoundedRectangle(cornerRadius: 10))
        }
        .buttonStyle(.plain)
    }

    /// 搜索框样式的输入框（网页的 hb-search）：左边一个放大镜（icon=false 时留空，像填 Key 这种不是搜索）
    private func searchField(placeholder: String, text: Binding<String>, icon: Bool) -> some View {
        HStack(spacing: 8) {
            if icon {
                Image(systemName: "magnifyingglass").font(.system(size: 14)).foregroundColor(theme.text3)
            }
            TextField(placeholder, text: text)
                .font(.system(size: 14))
                .foregroundColor(theme.text1)
                .autocapitalization(.none)
                .disableAutocorrection(true)
                .keyboardType(icon ? .default : .asciiCapable)
                .submitLabel(.done)
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 8)
        .frame(minHeight: 40)
        .background(theme.fill2)
        .clipShape(RoundedRectangle(cornerRadius: 10))
    }

    // MARK: - 动作 / 数据

    /// 换账号：分类和搜索回到初始状态，页面按新的账号重新取（task 的 id 变了会重新执行）
    private func switchAccount(_ id: String) {
        guard id != currentAccountId else { return }
        selectedAccount = id
        category = "all"
        query = ""
    }

    /// 保存 / 更换 / 清除 Key。格式不对（不是 32 位十六进制）时 LocalStore 不保存，这里提示；
    /// 保存成功后清掉旧库存重新取——换了 Key 就是另一个 Steam 账号的库存
    private func saveKey() async {
        let trimmed = keyInput.trimmingCharacters(in: .whitespacesAndNewlines)
        guard store.setSteamApiKey(trimmed) else {
            keyStatus = "Steam Web API Key 是 32 位字母数字的组合"
            keyStatusIsError = true
            return
        }
        keyInput = ""
        keyStatus = trimmed.isEmpty ? "Steam Key 已清除" : "Steam Key 已保存"
        keyStatusIsError = false
        inventory = nil
        loadError = nil
        await load()
    }

    /// 整个库存（SteamClient 里按 Key + 账号缓存 10 分钟）。force=true（刷新）时跳过缓存重新向 Steam 拿
    private func load(force: Bool = false) async {
        let key = store.data.settings.steamApiKey
        guard SteamItems.looksLikeSteamKey(key), let acc = currentAccountId, !acc.isEmpty else { return }
        loadToken += 1
        let token = loadToken
        loading = true
        loadError = nil
        do {
            let inv = try await SteamClient.shared.inventory(apiKey: key, accountId: acc, force: force)
            guard token == loadToken else { return }
            inventory = inv
        } catch {
            guard token == loadToken, !Self.isCancellation(error) else { return }
            // 没有旧数据 → 失败态；有旧数据 → 保留页面，只在上面提示
            loadError = (inventory == nil ? "" : "刷新失败：") + error.localizedDescription
        }
        if token == loadToken { loading = false }
    }

    /// 页面被切走时请求会被取消（URLError.cancelled / CancellationError），这不算失败
    private static func isCancellation(_ error: Error) -> Bool {
        if error is CancellationError { return true }
        return (error as? URLError)?.code == .cancelled
    }

    /// 账号昵称（和"我的"页的账号列表共用一份缓存）
    private func loadCards() async {
        guard !store.data.boundAccounts.isEmpty else {
            cards = []
            return
        }
        let s = store.data.settings
        cards = await client.loadBoundCards(base: s.openDotaBaseUrl, apiKey: s.openDotaApiKey, accounts: store.data.boundAccounts)
    }
}
