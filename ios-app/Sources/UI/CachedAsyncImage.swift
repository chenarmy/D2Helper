import SwiftUI

/// 用法和 SwiftUI 的 AsyncImage 完全一样（phase: .empty / .success(UIImage) / .failure），但图片来自 ImageStore：
/// 下载过一次就一直用本地文件，不再每次冷启动都联网校验。图床的图片响应没有 Cache-Control，系统自带的缓存做不到这点。
struct CachedAsyncImage<Content: View>: View {
    private let url: URL?
    private let content: (AsyncImagePhase) -> Content
    @State private var loaded: Loaded?

    private struct Loaded {
        let url: URL
        let phase: AsyncImagePhase
    }

    init(url: URL?, scale: CGFloat = 1, transaction: Transaction = Transaction(),
         @ViewBuilder content: @escaping (AsyncImagePhase) -> Content) {
        self.url = url
        self.content = content
    }

    var body: some View {
        content(phase)
            .task(id: url) { await load() }
    }

    /// 列表里的格子被复用给另一个地址时，不把上一张图错当成这一张：地址对不上的按"还没加载"处理
    private var phase: AsyncImagePhase {
        guard let url = url else { return .empty }
        if let loaded = loaded, loaded.url == url { return loaded.phase }
        if let hit = ImageStore.shared.cached(url) { return .success(Image(uiImage: hit)) }
        return .empty
    }

    private func load() async {
        guard let url = url else {
            loaded = nil
            return
        }
        if ImageStore.shared.cached(url) != nil { return }
        loaded = nil
        let image = await ImageStore.shared.image(for: url)
        guard !Task.isCancelled, self.url == url else { return }
        // AsyncImagePhase 和 SwiftUI 的 AsyncImage 一样给的是 SwiftUI.Image
        let phase: AsyncImagePhase
        if let image = image { phase = .success(Image(uiImage: image)) } else { phase = .failure(ImageLoadError()) }
        loaded = Loaded(url: url, phase: phase)
    }
}
