import CryptoKit
import Foundation
import UIKit

/// 图片的磁盘缓存（应用 Caches 目录）+ 内存缓存。
///
/// 图床（Steam CDN）的图片响应里没有 Cache-Control：系统默认的 URLCache 每次冷启动都要先联网问一遍"有没有变"
/// （304），所以每次打开 App 图标都要重新走一遍网络。这里把图片自己落到磁盘：下载过一次就直接读本地文件，
/// 不再联网（小程序端 / Android 端也是这么做的）。图标地址是固定的，内容随游戏版本更新，所以不做过期校验。
///
/// - 内存：NSCache，同一次会话里重复出现的图标（对局列表里同一个英雄）不用再解码。
/// - 磁盘：Caches/d2pulse-images/<地址的 SHA256>.img；超过 maxBytes 时按修改时间删最旧的，删到一半为止。
/// - 同一个地址同时只下载一次（列表里同一个英雄图出现多次只发一个请求）。
actor ImageStore {
    static let shared = ImageStore()

    /// 磁盘上限
    static let maxBytes = 128 * 1024 * 1024
    /// 单张图的上限：头像 / 图标都不到 300KB，超过说明不是图片
    private static let maxFileBytes = 4 * 1024 * 1024

    private let directory: URL
    private let session: URLSession
    private var inFlight: [URL: Task<UIImage?, Never>] = [:]
    private var trimmed = false

    init(directory: URL? = nil) {
        let dir = directory ?? FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("d2pulse-images", isDirectory: true)
        self.directory = dir
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let cfg = URLSessionConfiguration.ephemeral
        // 缓存由这里管，不再走系统的 URLCache（否则没有 Cache-Control 的图每次都要联网校验）
        cfg.urlCache = nil
        cfg.requestCachePolicy = .reloadIgnoringLocalCacheData
        cfg.timeoutIntervalForRequest = 20
        session = URLSession(configuration: cfg)
    }

    /// 内存里已经有（同一次会话里出现过）就同步返回，否则 nil。给视图在开异步任务之前先问一句，避免闪一下空白
    nonisolated func cached(_ url: URL) -> UIImage? {
        ImageStore.memory.object(forKey: url.absoluteString as NSString)
    }

    /// 取图：内存 → 磁盘 → 网络（下载成功后写进磁盘）
    func image(for url: URL) async -> UIImage? {
        if let hit = ImageStore.memory.object(forKey: url.absoluteString as NSString) { return hit }
        if let running = inFlight[url] { return await running.value }
        let task = Task<UIImage?, Never> { await load(url) }
        inFlight[url] = task
        let image = await task.value
        inFlight[url] = nil
        if let image {
            let scale = image.scale
            let cost = Int(image.size.width * image.size.height * scale * scale * 4)
            ImageStore.memory.setObject(image, forKey: url.absoluteString as NSString, cost: cost)
            trimOnce()
        }
        return image
    }

    /// 清空图片缓存。返回清掉的字节数
    func clearAll() -> Int {
        var bytes = 0
        for file in files() {
            bytes += (try? file.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0
            try? FileManager.default.removeItem(at: file)
        }
        ImageStore.memory.removeAllObjects()
        return bytes
    }

    /// 当前占用
    func diskBytes() -> Int {
        files().reduce(0) { $0 + ((try? $1.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0) }
    }

    // MARK: - 内部

    /// 不在 actor 上执行：磁盘读取 / 网络下载 / 解码都在后台并发跑，多张图互不等待
    private nonisolated func load(_ url: URL) async -> UIImage? {
        let file = fileURL(for: url)
        if let img = UIImage(contentsOfFile: file.path) { return img }
        do {
            let (data, response) = try await session.data(from: url)
            guard let http = response as? HTTPURLResponse, http.statusCode == 200,
                  !data.isEmpty, data.count <= Self.maxFileBytes,
                  let img = UIImage(data: data) else { return nil }
            try? data.write(to: file, options: .atomic)
            return img
        } catch {
            return nil
        }
    }

    /// 每次启动最多整理一次：超过上限就按修改时间从旧到新删，删到上限的一半
    private func trimOnce() {
        guard !trimmed else { return }
        trimmed = true
        let all = files().map { file -> (URL, Int, Date) in
            let values = try? file.resourceValues(forKeys: [.fileSizeKey, .contentModificationDateKey])
            return (file, values?.fileSize ?? 0, values?.contentModificationDate ?? .distantPast)
        }
        var total = all.reduce(0) { $0 + $1.1 }
        guard total > Self.maxBytes else { return }
        for (file, size, _) in all.sorted(by: { $0.2 < $1.2 }) {
            guard total > Self.maxBytes / 2 else { break }
            if (try? FileManager.default.removeItem(at: file)) != nil { total -= size }
        }
    }

    private func files() -> [URL] {
        ((try? FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: [.fileSizeKey, .contentModificationDateKey])) ?? [])
            .filter { $0.pathExtension == "img" }
    }

    private nonisolated func fileURL(for url: URL) -> URL {
        let digest = SHA256.hash(data: Data(url.absoluteString.utf8))
        return directory.appendingPathComponent(digest.map { String(format: "%02x", $0) }.joined() + ".img")
    }

    /// 解码后的图片（NSCache 线程安全，可以脱离 actor 读写）
    private static let memory: NSCache<NSString, UIImage> = {
        let cache = NSCache<NSString, UIImage>()
        cache.totalCostLimit = 48 * 1024 * 1024
        return cache
    }()
}

struct ImageLoadError: Error {}
