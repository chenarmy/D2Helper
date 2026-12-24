import Foundation

actor UpdateChecker {
    static let versionJsonUrl = "https://github.com/chenarmy/D2Helper/releases/latest/download/version.json"
    static let altStoreSourceUrl = "https://github.com/chenarmy/D2Helper/releases/latest/download/altstore-source.json"
    static let githubApiUrl = "https://api.github.com/repos/chenarmy/D2Helper/releases/latest"
    static let releasesPageUrl = "https://github.com/chenarmy/D2Helper/releases"

    private let session: URLSession

    init() {
        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 12
        self.session = URLSession(configuration: cfg)
    }

    static var currentAppVersion: String {
        (Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String) ?? "1.4.1"
    }

    func checkLatest() async -> AppReleaseInfo? {
        let cur = Self.currentAppVersion
        if let info = try? await fetchVersionJson(current: cur) { return info }
        return try? await fetchGitHubApi(current: cur)
    }

    private func fetchVersionJson(current: String) async throws -> AppReleaseInfo? {
        guard let url = URL(string: Self.versionJsonUrl) else { return nil }
        var req = URLRequest(url: url)
        req.setValue("D2Pulse-iOS", forHTTPHeaderField: "User-Agent")
        let (data, resp) = try await session.data(for: req)
        guard let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode),
              let o = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any],
              let rawVer = o["version"] as? String else { return nil }
        let ver = rawVer.replacingOccurrences(of: "v", with: "")
        return AppReleaseInfo(
            version: ver,
            tag: (o["tag"] as? String) ?? "v\(ver)",
            releaseNotes: (o["releaseNotes"] as? String) ?? "优化功能与稳定性",
            apkUrl: (o["apkUrl"] as? String) ?? "",
            ipaUrl: (o["ipaUrl"] as? String) ?? "",
            releaseUrl: (o["releaseUrl"] as? String) ?? Self.releasesPageUrl,
            altStoreSourceUrl: Self.altStoreSourceUrl,
            hasUpdate: DotaMeta.compareSemVer(ver, current) > 0
        )
    }

    private func fetchGitHubApi(current: String) async throws -> AppReleaseInfo? {
        guard let url = URL(string: Self.githubApiUrl) else { return nil }
        var req = URLRequest(url: url)
        req.setValue("D2Pulse-iOS", forHTTPHeaderField: "User-Agent")
        let (data, resp) = try await session.data(for: req)
        guard let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode),
              let o = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any],
              let tag = o["tag_name"] as? String else { return nil }
        let ver = tag.replacingOccurrences(of: "v", with: "")
        var apk = "", ipa = ""
        if let assets = o["assets"] as? [[String: Any]] {
            for a in assets {
                let name = (a["name"] as? String) ?? ""
                let dl = (a["browser_download_url"] as? String) ?? ""
                if name.hasSuffix(".apk") { apk = dl }
                if name.hasSuffix(".ipa") { ipa = dl }
            }
        }
        return AppReleaseInfo(
            version: ver,
            tag: tag,
            releaseNotes: (o["body"] as? String) ?? "新版本已发布",
            apkUrl: apk,
            ipaUrl: ipa,
            releaseUrl: (o["html_url"] as? String) ?? Self.releasesPageUrl,
            altStoreSourceUrl: Self.altStoreSourceUrl,
            hasUpdate: DotaMeta.compareSemVer(ver, current) > 0
        )
    }
}
