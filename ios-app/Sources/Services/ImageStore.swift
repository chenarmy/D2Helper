import CryptoKit
import Foundation
import UIKit

/// 磁盘缓存索引与首选镜像主机（线程安全，供视图层同步查询，避免每次冷启动都闪一下空白或走异步 actor 调度）
private final class ImageDiskIndex: @unchecked Sendable {
    private let lock = NSLock()
    private var fileNames: Set<String>
    private var preferredHost: String?

    init(directory: URL) {
        let urls = (try? FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)) ?? []
        var names: Set<String> = []
        for url in urls where url.pathExtension == "img" {
            names.insert(url.lastPathComponent)
        }
        self.fileNames = names
    }

    func contains(_ name: String) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        return fileNames.contains(name)
    }

    func insert(_ name: String) {
        lock.lock()
        fileNames.insert(name)
        lock.unlock()
    }

    func remove(_ name: String) {
        lock.lock()
        fileNames.remove(name)
        lock.unlock()
    }

    func removeAll() {
        lock.lock()
        fileNames.removeAll()
        lock.unlock()
    }

    func getPreferredHost() -> String? {
        lock.lock()
        defer { lock.unlock() }
        return preferredHost
    }

    func setPreferredHost(_ host: String) {
        lock.lock()
        preferredHost = host
        lock.unlock()
    }
}

/// 图片的持久化磁盘缓存（Application Support/d2pulse-images，关闭 iCloud 备份）+ 内存缓存。
///
/// 为什么自己管：
/// 1. 图床（Steam CDN）响应里没有 Cache-Control，系统 URLCache 每次冷启动都要先联网校验（304）。
/// 2. 以前放在 Caches 目录，系统存储紧张时会清掉；现在放到 Application Support 并标记 isExcludedFromBackup。
/// 3. 对局详情页同时有近百张图，不限制并发容易被 CDN 限流超时；这里限制同时下载数为 6，
///    并在多个 Steam CDN 镜像（Cloudflare / Akamai / Fastly / steamstatic）及国服 dota2.com.cn 兜底间自动切换。
/// 4. 维护线程安全的磁盘文件名索引，视图渲染时可同步读内存或磁盘，做到零闪烁秒开。
actor ImageStore {
    static let shared = ImageStore()

    struct CacheStats: Sendable {
        let count: Int
        let bytes: Int
    }

    /// 磁盘上限
    static let maxBytes = 128 * 1024 * 1024
    /// 单张图的上限：头像 / 图标都不到 300KB，超过说明不是图片
    private static let maxFileBytes = 4 * 1024 * 1024
    /// 同时下载上限，避免战报页一次发近百个请求被 CDN 限流
    private static let maxConcurrentDownloads = 6
    /// Steam 静态资源官方镜像列表
    static let steamMirrors = [
        "cdn.cloudflare.steamstatic.com",
        "cdn.akamai.steamstatic.com",
        "cdn.fastly.steamstatic.com",
        "cdn.steamstatic.com"
    ]

    private let directory: URL
    private let session: URLSession
    private let diskIndex: ImageDiskIndex
    private var inFlight: [URL: Task<UIImage?, Never>] = [:]
    private var activeDownloads = 0
    private var waitQueue: [CheckedContinuation<Void, Never>] = []
    private var prefetchTask: Task<Void, Never>? = nil
    private var trimmed = false

    init(directory: URL? = nil) {
        let fm = FileManager.default
        let legacyDir = fm.urls(for: .cachesDirectory, in: .userDomainMask).first?
            .appendingPathComponent("d2pulse-images", isDirectory: true)
        let targetDir: URL
        if let directory = directory {
            targetDir = directory
        } else if let appSupport = fm.urls(for: .applicationSupportDirectory, in: .userDomainMask).first {
            targetDir = appSupport.appendingPathComponent("d2pulse-images", isDirectory: true)
        } else if let legacyDir = legacyDir {
            targetDir = legacyDir
        } else {
            targetDir = fm.temporaryDirectory.appendingPathComponent("d2pulse-images", isDirectory: true)
        }
        self.directory = targetDir
        try? fm.createDirectory(at: targetDir, withIntermediateDirectories: true)

        // 不参与 iCloud 备份，避免占用云空间；本地仍不会被系统当作临时缓存随意清除
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        var mutableDir = targetDir
        try? mutableDir.setResourceValues(values)

        // 从旧版 Caches/d2pulse-images 迁移已下载图片
        if directory == nil, let legacyDir = legacyDir, legacyDir.standardizedFileURL != targetDir.standardizedFileURL,
           fm.fileExists(atPath: legacyDir.path) {
            if let oldFiles = try? fm.contentsOfDirectory(at: legacyDir, includingPropertiesForKeys: nil) {
                for file in oldFiles where file.pathExtension == "img" {
                    let dest = targetDir.appendingPathComponent(file.lastPathComponent)
                    if !fm.fileExists(atPath: dest.path) {
                        try? fm.moveItem(at: file, to: dest)
                    } else {
                        try? fm.removeItem(at: file)
                    }
                }
            }
        }

        self.diskIndex = ImageDiskIndex(directory: targetDir)

        let cfg = URLSessionConfiguration.default
        // 缓存由这里统一管理，不走系统 URLCache
        cfg.urlCache = nil
        cfg.requestCachePolicy = .reloadIgnoringLocalCacheData
        cfg.timeoutIntervalForRequest = 6
        cfg.timeoutIntervalForResource = 18
        cfg.httpMaximumConnectionsPerHost = Self.maxConcurrentDownloads
        cfg.waitsForConnectivity = false
        session = URLSession(configuration: cfg)
    }

    /// 内存 → 磁盘同步取图（不经过 actor 排队，也不触发网络）。
    /// 磁盘命中时顺手写入内存缓存，冷启动或滑动列表时直接秒出，不闪空白。
    nonisolated func cached(_ url: URL) -> UIImage? {
        let key = url.absoluteString as NSString
        if let hit = ImageStore.memory.object(forKey: key) { return hit }
        let name = fileName(for: url)
        guard diskIndex.contains(name) else { return nil }
        let file = directory.appendingPathComponent(name)
        if let img = UIImage(contentsOfFile: file.path) {
            Self.storeInMemory(img, key: key)
            return img
        }
        // 文件损坏或被意外删除：清理索引与坏文件
        diskIndex.remove(name)
        try? FileManager.default.removeItem(at: file)
        return nil
    }

    /// 判断磁盘上是否已有该地址的缓存
    nonisolated func hasDiskCache(_ url: URL) -> Bool {
        diskIndex.contains(fileName(for: url))
    }

    /// 取图：内存 → 磁盘 → 网络（独立任务下载，切换页面不会中断落盘）
    func image(for url: URL) async -> UIImage? {
        if let hit = cached(url) { return hit }
        if let running = inFlight[url] { return await running.value }
        // Detached：即使 SwiftUI 视图因为切 tab / 滚动被取消，仍把已开始的下载完成并落盘
        let task = Task.detached(priority: .utility) { [weak self] () -> UIImage? in
            guard let self = self else { return nil }
            return await self.downloadAndSave(url)
        }
        inFlight[url] = task
        let image = await task.value
        inFlight[url] = nil
        if let image = image {
            Self.storeInMemory(image, key: url.absoluteString as NSString)
            trimOnce()
        }
        return image
    }

    /// 后台低并发预缓存全部内置英雄和物品图标（已缓存的跳过，不走网络）
    func prefetchStaticAssets(onProgress: (@Sendable (Int, Int) -> Void)? = nil) async {
        if let existing = prefetchTask {
            await existing.value
            return
        }
        let missing = DotaMeta.allStaticIconUrls.filter { !diskIndex.contains(fileName(for: $0)) }
        guard !missing.isEmpty else {
            onProgress?(0, 0)
            return
        }
        let total = missing.count
        onProgress?(0, total)
        let task = Task { [weak self] in
            guard let self = self else { return }
            var nextIdx = 0
            var done = 0
            await withTaskGroup(of: Void.self) { group in
                let workerLimit = min(2, total)
                while nextIdx < workerLimit {
                    let url = missing[nextIdx]
                    nextIdx += 1
                    group.addTask {
                        _ = await self.prefetchOne(url)
                    }
                }
                while await group.next() != nil {
                    done += 1
                    onProgress?(done, total)
                    if nextIdx < total {
                        let url = missing[nextIdx]
                        nextIdx += 1
                        group.addTask {
                            _ = await self.prefetchOne(url)
                        }
                    }
                }
            }
        }
        prefetchTask = task
        await task.value
        prefetchTask = nil
    }

    /// 清空图片缓存，返回清掉的字节数
    func clearAll() -> Int {
        var bytes = 0
        for file in files() {
            bytes += (try? file.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0
            try? FileManager.default.removeItem(at: file)
        }
        diskIndex.removeAll()
        ImageStore.memory.removeAllObjects()
        return bytes
    }

    /// 当前缓存数量和占用字节数
    func stats() -> CacheStats {
        let all = files()
        let bytes = all.reduce(0) { $0 + ((try? $1.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0) }
        return CacheStats(count: all.count, bytes: bytes)
    }

    /// 当前占用字节数
    func diskBytes() -> Int {
        stats().bytes
    }

    /// 生成候选下载 URL：首选镜像 → 其余 Steam 官方镜像 → 国服 dota2.com.cn 兜底
    nonisolated static func candidateURLs(for url: URL, preferredHost: String? = nil) -> [URL] {
        guard let host = url.host?.lowercased(), steamMirrors.contains(host) else {
            return [url]
        }
        var hosts: [String] = []
        if let pref = preferredHost?.lowercased(), steamMirrors.contains(pref) {
            hosts.append(pref)
        }
        if !hosts.contains(host) {
            hosts.append(host)
        }
        for mirror in steamMirrors where !hosts.contains(mirror) {
            hosts.append(mirror)
        }
        var results: [URL] = []
        for h in hosts {
            if var comps = URLComponents(url: url, resolvingAgainstBaseURL: false) {
                comps.host = h
                if let candidate = comps.url {
                    results.append(candidate)
                }
            }
        }
        let path = url.path
        var cnFallback: URL? = nil
        if path.hasPrefix("/apps/dota2/images/dota_react/heroes/"), path.hasSuffix(".png") {
            let name = String(url.lastPathComponent.dropLast(4))
            cnFallback = URL(string: "https://www.dota2.com.cn/images/heroes/\(name)_hphover.png")
        } else if path.hasPrefix("/apps/dota2/images/dota_react/items/"), path.hasSuffix(".png") {
            let name = String(url.lastPathComponent.dropLast(4))
            cnFallback = URL(string: "https://www.dota2.com.cn/images/items/\(name)_lg.png")
        }
        // 国内环境将国服镜像排在前两个 Steam 镜像之后，更快完成容灾切换，同时保留其余 Steam 镜像兜底
        if let cn = cnFallback {
            results.insert(cn, at: min(2, results.count))
        }
        return results.isEmpty ? [url] : results
    }

    static func formatBytes(_ bytes: Int) -> String {
        if bytes <= 0 { return "0 KB" }
        if bytes < 1024 * 1024 {
            return "\(max(1, bytes / 1024)) KB"
        }
        return String(format: "%.1f MB", Double(bytes) / (1024.0 * 1024.0))
    }

    // MARK: - 内部

    /// 预缓存单张图：只落磁盘，不挤占内存缓存
    private func prefetchOne(_ url: URL) async -> Bool {
        if diskIndex.contains(fileName(for: url)) { return true }
        let img = await downloadAndSave(url)
        return img != nil
    }

    private func downloadAndSave(_ url: URL) async -> UIImage? {
        if let hit = cached(url) { return hit }
        await acquireSlot()
        let result = await fetchWithMirrors(originalUrl: url)
        releaseSlot()
        return result
    }

    private func acquireSlot() async {
        if activeDownloads < Self.maxConcurrentDownloads {
            activeDownloads += 1
            return
        }
        await withCheckedContinuation { continuation in
            waitQueue.append(continuation)
        }
    }

    private func releaseSlot() {
        if !waitQueue.isEmpty {
            let next = waitQueue.removeFirst()
            next.resume()
        } else {
            activeDownloads = max(0, activeDownloads - 1)
        }
    }

    private nonisolated func fetchWithMirrors(originalUrl: URL) async -> UIImage? {
        let name = fileName(for: originalUrl)
        let file = directory.appendingPathComponent(name)
        if diskIndex.contains(name), let img = UIImage(contentsOfFile: file.path) {
            return img
        }
        let candidates = Self.candidateURLs(for: originalUrl, preferredHost: diskIndex.getPreferredHost())
        let isSingle = candidates.count == 1
        let maxAttempts = isSingle ? 2 : candidates.count
        for attempt in 0..<maxAttempts {
            let targetUrl = candidates[isSingle ? 0 : attempt]
            do {
                let (data, response) = try await session.data(from: targetUrl)
                guard let http = response as? HTTPURLResponse, http.statusCode == 200,
                      !data.isEmpty, data.count <= Self.maxFileBytes,
                      let img = UIImage(data: data) else { continue }
                try? data.write(to: file, options: .atomic)
                diskIndex.insert(name)
                if let host = targetUrl.host?.lowercased(), Self.steamMirrors.contains(host) {
                    diskIndex.setPreferredHost(host)
                }
                return img
            } catch {
                continue
            }
        }
        return nil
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
            if (try? FileManager.default.removeItem(at: file)) != nil {
                diskIndex.remove(file.lastPathComponent)
                total -= size
            }
        }
    }

    private func files() -> [URL] {
        ((try? FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: [.fileSizeKey, .contentModificationDateKey])) ?? [])
            .filter { $0.pathExtension == "img" }
    }

    private nonisolated func fileName(for url: URL) -> String {
        let digest = SHA256.hash(data: Data(url.absoluteString.utf8))
        return digest.map { String(format: "%02x", $0) }.joined() + ".img"
    }

    private nonisolated static func storeInMemory(_ image: UIImage, key: NSString) {
        let scale = image.scale
        let cost = Int(image.size.width * image.size.height * scale * scale * 4)
        memory.setObject(image, forKey: key, cost: cost)
    }

    /// 解码后的图片（NSCache 线程安全，可以脱离 actor 读写）
    private static let memory: NSCache<NSString, UIImage> = {
        let cache = NSCache<NSString, UIImage>()
        cache.totalCostLimit = 64 * 1024 * 1024
        return cache
    }()
}

struct ImageLoadError: Error {}
