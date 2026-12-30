import SwiftUI

/// 用法和 SwiftUI 的 AsyncImage 完全一样（phase: .empty / .success(Image) / .failure），但图片来自 ImageStore：
/// 内存或磁盘已有时同步秒出（零闪烁）；下载失败后下次重新进入视图时自动重试（带冷却防止死循环）。
struct CachedAsyncImage<Content: View>: View {
    private let url: URL?
    private let content: (AsyncImagePhase) -> Content
    @State private var loaded: Loaded?
    @State private var retryToken = 0

    private struct Loaded {
        let url: URL
        let phase: AsyncImagePhase
        let at: Date
    }

    private struct TaskKey: Equatable {
        let url: URL?
        let retry: Int
    }

    init(url: URL?, scale: CGFloat = 1, transaction: Transaction = Transaction(),
         @ViewBuilder content: @escaping (AsyncImagePhase) -> Content) {
        self.url = url
        self.content = content
    }

    var body: some View {
        // 用非空 ZStack 包裹，确保调用方省略 else 分支返回 EmptyView 时 .task / .onAppear 仍一定会触发
        ZStack {
            Color.clear.frame(width: 1, height: 1)
            content(phase)
        }
        .task(id: TaskKey(url: url, retry: retryToken)) { await load() }
        .onAppear {
            if let url = url, let loaded = loaded, loaded.url == url,
               case .failure = loaded.phase,
               Date().timeIntervalSince(loaded.at) > 3.0 {
                retryToken += 1
            }
        }
    }

    /// 内存或磁盘已有缓存时直接返回 .success，避免冷启动 / 滚动时闪空白；地址复用时按 .empty 处理
    private var phase: AsyncImagePhase {
        guard let url = url else { return .empty }
        if let hit = ImageStore.shared.cached(url) { return .success(Image(uiImage: hit)) }
        if let loaded = loaded, loaded.url == url { return loaded.phase }
        return .empty
    }

    private func load() async {
        guard let url = url else {
            loaded = nil
            return
        }
        if let hit = ImageStore.shared.cached(url) {
            loaded = Loaded(url: url, phase: .success(Image(uiImage: hit)), at: Date())
            return
        }
        loaded = nil
        let image = await ImageStore.shared.image(for: url)
        guard !Task.isCancelled, self.url == url else { return }
        // AsyncImagePhase 和 SwiftUI 的 AsyncImage 一样给的是 SwiftUI.Image
        let phase: AsyncImagePhase
        if let image = image { phase = .success(Image(uiImage: image)) } else { phase = .failure(ImageLoadError()) }
        loaded = Loaded(url: url, phase: phase, at: Date())
    }
}
