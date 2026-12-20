import Foundation

@MainActor
final class LocalStore: ObservableObject {
    @Published private(set) var data: LocalStoreData = LocalStoreData()
    private let fileUrl: URL

    init() {
        let dir = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        self.fileUrl = dir.appendingPathComponent("d2pulse_store.json")
        self.data = loadFromDisk()
    }

    private func loadFromDisk() -> LocalStoreData {
        guard let raw = try? Data(contentsOf: fileUrl),
              let decoded = try? JSONDecoder().decode(LocalStoreData.self, from: raw) else {
            return LocalStoreData()
        }
        return decoded
    }

    private func save() {
        if let encoded = try? JSONEncoder().encode(data) {
            try? encoded.write(to: fileUrl, options: [.atomic])
        }
    }

    func bindAccount(accountId: String, alias: String) {
        if let idx = data.boundAccounts.firstIndex(where: { $0.accountId == accountId }) {
            if !alias.isEmpty { data.boundAccounts[idx].alias = alias }
        } else {
            let label = alias.isEmpty ? (data.boundAccounts.isEmpty ? "主号" : "小号") : alias
            data.boundAccounts.append(BoundAccount(accountId: accountId, alias: label, isPrimary: data.boundAccounts.isEmpty))
        }
        save()
    }

    func setPrimary(accountId: String) {
        for i in data.boundAccounts.indices {
            data.boundAccounts[i].isPrimary = (data.boundAccounts[i].accountId == accountId)
        }
        data.boundAccounts.sort { ($0.isPrimary ? 1 : 0) > ($1.isPrimary ? 1 : 0) }
        save()
    }

    func updateManualMmr(accountId: String, mmr: Int) {
        if let idx = data.boundAccounts.firstIndex(where: { $0.accountId == accountId }) {
            data.boundAccounts[idx].manualMmr = mmr
            save()
        }
    }

    func unbindAccount(accountId: String) {
        data.boundAccounts.removeAll { $0.accountId == accountId }
        if !data.boundAccounts.isEmpty && !data.boundAccounts.contains(where: { $0.isPrimary }) {
            data.boundAccounts[0].isPrimary = true
        }
        save()
    }

    func upsertRelation(accountId: String, type: String, remark: String, tag: String = "") {
        data.relations.removeAll { $0.accountId == accountId && $0.type == type }
        data.relations.insert(RelationItem(accountId: accountId, type: type, remark: remark, tag: tag), at: 0)
        save()
    }

    func removeRelation(accountId: String, type: String) {
        data.relations.removeAll { $0.accountId == accountId && $0.type == type }
        save()
    }

    func recordHistory(accountId: String, personaName: String, rankShort: String) {
        if data.boundAccounts.contains(where: { $0.accountId == accountId }) { return }
        data.viewHistory.removeAll { $0.accountId == accountId }
        data.viewHistory.insert(
            ViewHistoryItem(accountId: accountId, personaName: personaName, rankShort: rankShort, viewedAt: Date().timeIntervalSince1970),
            at: 0
        )
        if data.viewHistory.count > 10 { data.viewHistory = Array(data.viewHistory.prefix(10)) }
        save()
    }

    func toggleDarkMode() {
        data.settings.darkMode.toggle()
        save()
    }

    func updateApiSettings(baseUrl: String, apiKey: String) {
        let trimmed = baseUrl.trimmingCharacters(in: .whitespacesAndNewlines)
        data.settings.openDotaBaseUrl = trimmed.isEmpty ? "https://api.opendota.com/api" : trimmed
        data.settings.openDotaApiKey = apiKey.trimmingCharacters(in: .whitespacesAndNewlines)
        save()
    }

    func saveSettings(_ next: AppSettings) {
        var cleaned = next
        let trimmed = cleaned.openDotaBaseUrl.trimmingCharacters(in: .whitespacesAndNewlines)
        cleaned.openDotaBaseUrl = trimmed.isEmpty ? "https://api.opendota.com/api" : trimmed
        cleaned.openDotaApiKey = cleaned.openDotaApiKey.trimmingCharacters(in: .whitespacesAndNewlines)
        data.settings = cleaned
        save()
    }

    /// 记录"刚刚为已绑定账号提交过自动刷新"，用于 10 分钟节流
    func markAutoRefreshed() {
        data.lastAutoRefreshAt = Date().timeIntervalSince1970
        save()
    }

    /// 保存 AI 分析结果；超过上限时淘汰最旧的
    func saveAiResult(key: String, text: String, model: String) {
        data.aiResults[key] = AiResultEntry(text: text, model: model, savedAt: Date().timeIntervalSince1970)
        if data.aiResults.count > LocalStore.maxAiResults {
            let oldest = data.aiResults.sorted { $0.value.savedAt < $1.value.savedAt }
            for entry in oldest.prefix(data.aiResults.count - LocalStore.maxAiResults) {
                data.aiResults.removeValue(forKey: entry.key)
            }
        }
        save()
    }

    /// 导入备份（合并，不覆盖现有数据）
    func importBackup(_ file: BackupFile) -> ImportResult {
        let (next, result) = BackupCodec.merge(data, file)
        data = next
        save()
        return result
    }

    static let maxAiResults = 50
}
