package com.d2pulse.app.data

import android.content.Context
import com.d2pulse.app.domain.BackupCodec
import com.d2pulse.app.domain.BackupFile
import com.d2pulse.app.domain.ImportResult
import com.d2pulse.app.domain.SteamItems
import com.d2pulse.app.model.AiResultEntry
import com.d2pulse.app.model.AppSettings
import com.d2pulse.app.model.BoundAccount
import com.d2pulse.app.model.LocalStoreData
import com.d2pulse.app.model.RelationItem
import com.d2pulse.app.model.ViewHistoryItem
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

class LocalStore(context: Context) {
    private val file = File(context.filesDir, "d2pulse_store.json")
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    @Volatile
    private var cache: LocalStoreData = loadFromDisk()

    private fun loadFromDisk(): LocalStoreData {
        if (!file.exists()) return LocalStoreData()
        return try {
            json.decodeFromString<LocalStoreData>(file.readText())
        } catch (_: Exception) {
            LocalStoreData()
        }
    }

    @Synchronized
    private fun save(next: LocalStoreData): LocalStoreData {
        cache = next
        try {
            file.writeText(json.encodeToString(next))
        } catch (_: Exception) {
        }
        return next
    }

    fun read(): LocalStoreData = cache

    fun bindAccount(accountId: String, alias: String): LocalStoreData {
        val cur = cache.boundAccounts.toMutableList()
        val idx = cur.indexOfFirst { it.accountId == accountId }
        if (idx >= 0) {
            cur[idx] = cur[idx].copy(alias = alias.ifBlank { cur[idx].alias })
        } else {
            cur.add(
                BoundAccount(
                    accountId = accountId,
                    alias = alias.ifBlank { if (cur.isEmpty()) "主号" else "小号" },
                    isPrimary = cur.isEmpty()
                )
            )
        }
        return save(cache.copy(boundAccounts = cur))
    }

    fun setPrimary(accountId: String): LocalStoreData {
        val updated = cache.boundAccounts
            .map { it.copy(isPrimary = it.accountId == accountId) }
            .sortedByDescending { it.isPrimary }
        return save(cache.copy(boundAccounts = updated))
    }

    fun unbindAccount(accountId: String): LocalStoreData {
        val remaining = cache.boundAccounts.filterNot { it.accountId == accountId }.toMutableList()
        if (remaining.isNotEmpty() && remaining.none { it.isPrimary }) {
            remaining[0] = remaining[0].copy(isPrimary = true)
        }
        return save(cache.copy(boundAccounts = remaining))
    }

    fun upsertRelation(accountId: String, type: String, remark: String, tag: String = ""): LocalStoreData {
        val filtered = cache.relations.filterNot { it.accountId == accountId && it.type == type }
        val next = listOf(RelationItem(accountId, type, remark, tag)) + filtered
        return save(cache.copy(relations = next))
    }

    fun removeRelation(accountId: String, type: String): LocalStoreData {
        val next = cache.relations.filterNot { it.accountId == accountId && it.type == type }
        return save(cache.copy(relations = next))
    }

    fun recordHistory(accountId: String, personaName: String, rankShort: String): LocalStoreData {
        if (cache.boundAccounts.any { it.accountId == accountId }) return cache
        val filtered = cache.viewHistory.filterNot { it.accountId == accountId }
        val next = (listOf(ViewHistoryItem(accountId, personaName, rankShort)) + filtered).take(10)
        return save(cache.copy(viewHistory = next))
    }

    fun updateSettings(patch: (AppSettings) -> AppSettings): LocalStoreData {
        return save(cache.copy(settings = patch(cache.settings)))
    }

    /**
     * 保存 Steam Web API Key（只存本机）。空串 = 清除；不是 32 位十六进制的不保存、返回 null（页面据此提示）。
     * 要改它只能走这里（要校验格式）；别处的 updateSettings 不会碰它。
     */
    fun setSteamApiKey(raw: String): LocalStoreData? {
        val trimmed = raw.trim()
        if (trimmed.isNotEmpty() && !SteamItems.looksLikeSteamKey(trimmed)) return null
        return save(cache.copy(settings = cache.settings.copy(steamApiKey = trimmed)))
    }

    /** 记录"刚刚为已绑定账号提交过自动刷新"，用于 10 分钟节流 */
    fun markAutoRefreshed(at: Long = System.currentTimeMillis()): LocalStoreData =
        save(cache.copy(lastAutoRefreshAt = at))

    /** 保存 AI 分析结果；超过上限时淘汰最旧的 */
    fun saveAiResult(key: String, text: String, model: String): LocalStoreData {
        // LinkedHashMap 保持插入顺序，最旧的排在最前
        val next = LinkedHashMap(cache.aiResults)
        next.remove(key)
        next[key] = AiResultEntry(text, model)
        while (next.size > MAX_AI_RESULTS) next.remove(next.keys.first())
        return save(cache.copy(aiResults = next))
    }

    /** 导入备份（合并，不覆盖现有数据）。返回导入结果用于提示 */
    fun importBackup(file: BackupFile): Pair<LocalStoreData, ImportResult> {
        val (next, result) = BackupCodec.merge(cache, file)
        return save(next) to result
    }

    companion object {
        const val MAX_AI_RESULTS = 50
    }
}
