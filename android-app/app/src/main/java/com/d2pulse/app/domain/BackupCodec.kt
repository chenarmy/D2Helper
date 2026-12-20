package com.d2pulse.app.domain

import com.d2pulse.app.model.BoundAccount
import com.d2pulse.app.model.LocalStoreData
import com.d2pulse.app.model.RelationItem
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Instant

/**
 * 备份文件。四端（Android / iOS / 网页 / 小程序）共用同一个格式，可以互相导入：
 * `{ app, schema, exportedAt, accounts, relations }`。
 * 只包含账号绑定和好友 / 关注 / 黑名单；API Key 等设置不导出。
 */
@Serializable
data class BackupFile(
    val app: String,
    val schema: Int,
    val exportedAt: String,
    val accounts: List<BackupAccount>,
    val relations: List<BackupRelation>
)

@Serializable
data class BackupAccount(
    val accountId: String,
    val alias: String = "",
    val isPrimary: Boolean = false,
    val manualMmr: Int? = null
)

@Serializable
data class BackupRelation(
    val accountId: String,
    val type: String,
    val remark: String = "",
    val tag: String = ""
)

/** 导入结果，用于提示 */
data class ImportResult(val importedAccounts: Int, val importedRelations: Int, val skipped: Int)

object BackupCodec {
    const val APP = "D2Pulse"
    const val SCHEMA = 1

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = false }

    private val RELATION_TYPES = setOf("FRIEND", "FOLLOW", "BLACKLIST")

    // 读入时字段全部可空，才能区分"没有这个字段"和"字段的值是默认值"
    @Serializable
    private data class RawBackup(
        val app: String? = null,
        val schema: Int? = null,
        val accounts: List<BackupAccount>? = null,
        val relations: List<BackupRelation>? = null
    )

    fun encode(data: LocalStoreData): String {
        val file = BackupFile(
            app = APP,
            schema = SCHEMA,
            exportedAt = Instant.now().toString(),
            accounts = data.boundAccounts.map {
                BackupAccount(it.accountId, it.alias, it.isPrimary, it.manualMmr)
            },
            relations = data.relations.map {
                BackupRelation(it.accountId, it.type, it.remark, it.tag)
            }
        )
        return json.encodeToString(file)
    }

    /**
     * 解析并校验备份内容。不是 D2Pulse 的备份时抛出 [IllegalArgumentException]，文案可以直接展示给用户。
     */
    fun decode(text: String): BackupFile {
        val raw = try {
            json.decodeFromString<RawBackup>(text)
        } catch (e: SerializationException) {
            throw IllegalArgumentException("备份内容无法解析，请确认是 D2Pulse 导出的 JSON 文件", e)
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("备份内容无法解析，请确认是 D2Pulse 导出的 JSON 文件", e)
        }
        if (raw.app != APP) throw IllegalArgumentException("这不是 D2Pulse 的备份文件")
        val accounts = raw.accounts ?: throw IllegalArgumentException("这不是 D2Pulse 的备份文件（缺少账号列表）")
        val relations = raw.relations ?: throw IllegalArgumentException("这不是 D2Pulse 的备份文件（缺少好友 / 关注 / 黑名单列表）")
        if (accounts.isEmpty() && relations.isEmpty()) throw IllegalArgumentException("备份里没有可导入的数据")
        return BackupFile(APP, raw.schema ?: SCHEMA, "", accounts, relations)
    }

    /**
     * 导入是"合并"而不是覆盖：已有的条目更新备注等字段，没有的加进来。
     * ID 不合法的条目、类型不认识的关系会被跳过并计入 skipped。
     */
    fun merge(cur: LocalStoreData, file: BackupFile): Pair<LocalStoreData, ImportResult> {
        var importedAccounts = 0
        var importedRelations = 0
        var skipped = 0

        val accounts = cur.boundAccounts.toMutableList()
        for (a in file.accounts) {
            val id = DotaMeta.normalizeAccountId(a.accountId)
            if (id == null) {
                skipped++
                continue
            }
            val alias = a.alias.trim().take(20)
            val mmr = a.manualMmr?.takeIf { it > 0 }
            val idx = accounts.indexOfFirst { it.accountId == id }
            if (idx >= 0) {
                val old = accounts[idx]
                accounts[idx] = old.copy(
                    alias = alias.ifBlank { old.alias },
                    manualMmr = mmr ?: old.manualMmr,
                    // 备份里标了主号就升为主号，但不会因为备份里没标而把现有的主号降级
                    isPrimary = old.isPrimary || a.isPrimary
                )
            } else {
                accounts.add(BoundAccount(accountId = id, alias = alias.ifBlank { "小号" }, isPrimary = a.isPrimary, manualMmr = mmr))
            }
            importedAccounts++
        }
        // 主号最多一个：多个时保留最靠前的
        var seenPrimary = false
        val normalizedAccounts = accounts.map { acc ->
            val primary = acc.isPrimary && !seenPrimary
            if (primary) seenPrimary = true
            acc.copy(isPrimary = primary)
        }.toMutableList()
        if (normalizedAccounts.isNotEmpty() && normalizedAccounts.none { it.isPrimary }) {
            normalizedAccounts[0] = normalizedAccounts[0].copy(isPrimary = true)
        }

        val relations = cur.relations.toMutableList()
        for (r in file.relations) {
            val id = DotaMeta.normalizeAccountId(r.accountId)
            if (id == null || r.type !in RELATION_TYPES) {
                skipped++
                continue
            }
            val remark = r.remark.trim().take(60)
            val tag = r.tag.trim().take(16)
            val idx = relations.indexOfFirst { it.accountId == id && it.type == r.type }
            if (idx >= 0) relations[idx] = relations[idx].copy(remark = remark.ifBlank { relations[idx].remark }, tag = tag.ifBlank { relations[idx].tag })
            else relations.add(RelationItem(id, r.type, remark, tag))
            importedRelations++
        }

        return cur.copy(boundAccounts = normalizedAccounts, relations = relations) to ImportResult(importedAccounts, importedRelations, skipped)
    }
}
