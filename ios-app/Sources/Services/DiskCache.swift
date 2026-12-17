import CryptoKit
import Foundation

/// OpenDota 接口响应的磁盘缓存（应用 Caches 目录）。
///
/// - 进程被杀后再次打开页面可以直接读缓存，不必重新等网络。
/// - 每条记录带"新鲜截止时间"；过期后仍可读取，用于"先显示旧数据、后台刷新"以及断网兜底。
/// - 超过容量上限时按修改时间淘汰最旧的文件。
///
/// 文件格式：首行是元信息 JSON（key / 写入时间 / 新鲜截止时间），换行之后是接口返回的原文。
struct DiskCache {
    struct Entry {
        let data: Data
        let savedAt: Date
        let freshUntil: Date
    }

    struct Record {
        let key: String
        let savedAt: Date
        let freshUntil: Date
        let body: Data
    }

    let directory: URL
    let maxBytes: Int

    init(directory: URL, maxBytes: Int) {
        self.directory = directory
        self.maxBytes = maxBytes
    }

    func get(_ key: String) -> Entry? {
        guard let record = read(fileURL(for: key)), record.key == key else { return nil }
        return Entry(data: record.body, savedAt: record.savedAt, freshUntil: record.freshUntil)
    }

    func put(_ key: String, data: Data, freshFor: TimeInterval) {
        let now = Date()
        write(fileURL(for: key), key: key, savedAt: now, freshUntil: now.addingTimeInterval(freshFor), body: data)
        trim()
    }

    /// 把 key 以 prefix 开头的记录标记为过期（文件保留，网络失败时仍可兜底）
    func markStale(prefix: String) {
        for file in cacheFiles() {
            guard let record = read(file), record.key.hasPrefix(prefix) else { continue }
            write(file, key: record.key, savedAt: record.savedAt, freshUntil: Date().addingTimeInterval(-1), body: record.body)
        }
    }

    private func fileURL(for key: String) -> URL {
        let digest = SHA256.hash(data: Data(key.utf8))
        let name = digest.map { String(format: "%02x", $0) }.joined()
        return directory.appendingPathComponent(name + ".json")
    }

    private func cacheFiles() -> [URL] {
        let urls = (try? FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)) ?? []
        return urls.filter { $0.pathExtension == "json" }
    }

    /// 读取一条记录；文件损坏时删除并返回 nil
    private func read(_ file: URL) -> Record? {
        guard let raw = try? Data(contentsOf: file),
              let newline = raw.firstIndex(of: 0x0A) else { return nil }
        let headerData = raw.subdata(in: raw.startIndex..<newline)
        let body = raw.subdata(in: raw.index(after: newline)..<raw.endIndex)
        guard let header = (try? JSONSerialization.jsonObject(with: headerData)) as? [String: Any],
              let key = header["k"] as? String,
              let savedAt = (header["s"] as? NSNumber)?.doubleValue,
              let freshUntil = (header["f"] as? NSNumber)?.doubleValue else {
            try? FileManager.default.removeItem(at: file)
            return nil
        }
        return Record(
            key: key,
            savedAt: Date(timeIntervalSince1970: savedAt),
            freshUntil: Date(timeIntervalSince1970: freshUntil),
            body: body
        )
    }

    private func write(_ file: URL, key: String, savedAt: Date, freshUntil: Date, body: Data) {
        let header: [String: Any] = [
            "k": key,
            "s": savedAt.timeIntervalSince1970,
            "f": freshUntil.timeIntervalSince1970
        ]
        guard let headerData = try? JSONSerialization.data(withJSONObject: header) else { return }
        var content = headerData
        content.append(0x0A)
        content.append(body)
        do {
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
            // 原子写入：不会因为写到一半被杀进程而留下残缺文件
            try content.write(to: file, options: .atomic)
        } catch {
            // 磁盘写入失败不影响本次请求的返回
        }
    }

    private func trim() {
        let keys: Set<URLResourceKey> = [.fileSizeKey, .contentModificationDateKey]
        guard let files = try? FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: Array(keys)) else { return }
        var entries: [(url: URL, size: Int, modified: Date)] = []
        var total = 0
        for file in files where file.pathExtension == "json" {
            let values = try? file.resourceValues(forKeys: keys)
            let size = values?.fileSize ?? 0
            total += size
            entries.append((file, size, values?.contentModificationDate ?? .distantPast))
        }
        guard total > maxBytes else { return }
        let target = maxBytes * 4 / 5
        for entry in entries.sorted(by: { $0.modified < $1.modified }) {
            guard total > target else { break }
            if (try? FileManager.default.removeItem(at: entry.url)) != nil {
                total -= entry.size
            }
        }
    }
}
