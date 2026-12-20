import Foundation

/// 导入结果，用于提示
struct ImportResult {
    var importedAccounts: Int
    var importedRelations: Int
    var skipped: Int
}

struct BackupAccount: Codable, Equatable {
    var accountId: String
    var alias: String = ""
    var isPrimary: Bool = false
    var manualMmr: Int?

    init(accountId: String, alias: String = "", isPrimary: Bool = false, manualMmr: Int? = nil) {
        self.accountId = accountId
        self.alias = alias
        self.isPrimary = isPrimary
        self.manualMmr = manualMmr
    }

    // 其它端导出的文件可能缺字段：缺的按默认值处理
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        accountId = (try? c.decode(String.self, forKey: .accountId)) ?? ""
        alias = (try? c.decode(String.self, forKey: .alias)) ?? ""
        isPrimary = (try? c.decode(Bool.self, forKey: .isPrimary)) ?? false
        manualMmr = try? c.decodeIfPresent(Int.self, forKey: .manualMmr)
    }
}

struct BackupRelation: Codable, Equatable {
    var accountId: String
    var type: String
    var remark: String = ""
    var tag: String = ""

    init(accountId: String, type: String, remark: String = "", tag: String = "") {
        self.accountId = accountId
        self.type = type
        self.remark = remark
        self.tag = tag
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        accountId = (try? c.decode(String.self, forKey: .accountId)) ?? ""
        type = (try? c.decode(String.self, forKey: .type)) ?? ""
        remark = (try? c.decode(String.self, forKey: .remark)) ?? ""
        tag = (try? c.decode(String.self, forKey: .tag)) ?? ""
    }
}

/**
 * 备份文件。四端（iOS / Android / 网页 / 小程序）共用同一个格式，可以互相导入：
 * `{ app, schema, exportedAt, accounts, relations }`。
 * 只包含账号绑定和好友 / 关注 / 黑名单；API Key 等设置不导出。
 */
struct BackupFile: Codable, Equatable {
    var app: String
    var schema: Int
    var exportedAt: String
    var accounts: [BackupAccount]
    var relations: [BackupRelation]
}

// 读入时字段全部可空，才能区分"没有这个字段"和"字段的值是默认值"
private struct RawBackup: Decodable {
    var app: String?
    var schema: Int?
    var accounts: [BackupAccount]?
    var relations: [BackupRelation]?
}

enum BackupCodec {
    static let app = "D2Pulse"
    static let schema = 1
    private static let relationTypes: Set<String> = ["FRIEND", "FOLLOW", "BLACKLIST"]

    private static func failure(_ message: String) -> NSError {
        NSError(domain: "D2PulseBackup", code: 1, userInfo: [NSLocalizedDescriptionKey: message])
    }

    private static var encoder: JSONEncoder {
        let e = JSONEncoder()
        e.outputFormatting = [.prettyPrinted, .sortedKeys]
        e.dateEncodingStrategy = .iso8601
        return e
    }

    private static var decoder: JSONDecoder {
        let d = JSONDecoder()
        d.dateDecodingStrategy = .iso8601
        return d
    }

    static func encode(_ data: LocalStoreData) -> String {
        let file = BackupFile(
            app: app,
            schema: schema,
            exportedAt: ISO8601DateFormatter().string(from: Date()),
            accounts: data.boundAccounts.map {
                BackupAccount(accountId: $0.accountId, alias: $0.alias, isPrimary: $0.isPrimary, manualMmr: $0.manualMmr)
            },
            relations: data.relations.map {
                BackupRelation(accountId: $0.accountId, type: $0.type, remark: $0.remark, tag: $0.tag)
            }
        )
        guard let raw = try? encoder.encode(file), let text = String(data: raw, encoding: .utf8) else { return "" }
        return text
    }

    /// 解析并校验备份内容。不是 D2Pulse 的备份时抛出错误，localizedDescription 可以直接展示给用户。
    static func decode(_ text: String) throws -> BackupFile {
        guard let raw = text.data(using: .utf8) else { throw failure("备份内容无法解析，请确认是 D2Pulse 导出的 JSON 文件") }
        let parsed: RawBackup
        do {
            parsed = try decoder.decode(RawBackup.self, from: raw)
        } catch {
            throw failure("备份内容无法解析，请确认是 D2Pulse 导出的 JSON 文件")
        }
        guard parsed.app == app else { throw failure("这不是 D2Pulse 的备份文件") }
        guard let accounts = parsed.accounts else { throw failure("这不是 D2Pulse 的备份文件（缺少账号列表）") }
        guard let relations = parsed.relations else { throw failure("这不是 D2Pulse 的备份文件（缺少好友 / 关注 / 黑名单列表）") }
        if accounts.isEmpty && relations.isEmpty { throw failure("备份里没有可导入的数据") }
        return BackupFile(app: app, schema: parsed.schema ?? schema, exportedAt: "", accounts: accounts, relations: relations)
    }

    /// 写到临时文件，用于系统分享面板 / 隔空投送
    static func writeTemporaryFile(_ data: LocalStoreData) -> URL? {
        let text = encode(data)
        guard !text.isEmpty else { return nil }
        let stamp = Int(Date().timeIntervalSince1970)
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("d2pulse-backup-\(stamp).json")
        do {
            try text.write(to: url, atomically: true, encoding: .utf8)
            return url
        } catch {
            return nil
        }
    }

    /**
     * 导入是"合并"而不是覆盖：已有的条目更新备注等字段，没有的加进来。
     * ID 不合法的条目、类型不认识的关系会被跳过并计入 skipped。
     */
    static func merge(_ cur: LocalStoreData, _ file: BackupFile) -> (LocalStoreData, ImportResult) {
        var next = cur
        var importedAccounts = 0
        var importedRelations = 0
        var skipped = 0
        let now = Date().timeIntervalSince1970

        for a in file.accounts {
            guard let id = DotaMeta.normalizeAccountId(a.accountId) else {
                skipped += 1
                continue
            }
            let alias = a.alias.trimmingCharacters(in: .whitespacesAndNewlines)
            let mmr = a.manualMmr.flatMap { $0 > 0 ? $0 : nil }
            if let idx = next.boundAccounts.firstIndex(where: { $0.accountId == id }) {
                // 备份里标了主号就升为主号，但不会因为备份里没标而把现有的主号降级
                next.boundAccounts[idx].alias = alias.isEmpty ? next.boundAccounts[idx].alias : String(alias.prefix(20))
                next.boundAccounts[idx].manualMmr = mmr ?? next.boundAccounts[idx].manualMmr
                next.boundAccounts[idx].isPrimary = next.boundAccounts[idx].isPrimary || a.isPrimary
            } else {
                next.boundAccounts.append(BoundAccount(
                    accountId: id,
                    alias: alias.isEmpty ? "小号" : String(alias.prefix(20)),
                    isPrimary: a.isPrimary,
                    manualMmr: mmr,
                    createdAt: now
                ))
            }
            importedAccounts += 1
        }
        // 主号最多一个：多个时保留最靠前的
        var seenPrimary = false
        for i in next.boundAccounts.indices {
            let keep = next.boundAccounts[i].isPrimary && !seenPrimary
            if keep { seenPrimary = true }
            next.boundAccounts[i].isPrimary = keep
        }
        if !next.boundAccounts.isEmpty && !next.boundAccounts.contains(where: { $0.isPrimary }) {
            next.boundAccounts[0].isPrimary = true
        }

        for r in file.relations {
            guard let id = DotaMeta.normalizeAccountId(r.accountId), relationTypes.contains(r.type) else {
                skipped += 1
                continue
            }
            let remark = String(r.remark.trimmingCharacters(in: .whitespacesAndNewlines).prefix(60))
            let tag = String(r.tag.trimmingCharacters(in: .whitespacesAndNewlines).prefix(16))
            if let idx = next.relations.firstIndex(where: { $0.accountId == id && $0.type == r.type }) {
                if !remark.isEmpty { next.relations[idx].remark = remark }
                if !tag.isEmpty { next.relations[idx].tag = tag }
            } else {
                next.relations.append(RelationItem(accountId: id, type: r.type, remark: remark, tag: tag, createdAt: now))
            }
            importedRelations += 1
        }

        return (next, ImportResult(importedAccounts: importedAccounts, importedRelations: importedRelations, skipped: skipped))
    }
}
