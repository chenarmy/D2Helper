package com.d2pulse.app

import com.d2pulse.app.domain.BackupAccount
import com.d2pulse.app.domain.BackupCodec
import com.d2pulse.app.domain.BackupFile
import com.d2pulse.app.domain.BackupRelation
import com.d2pulse.app.model.BoundAccount
import com.d2pulse.app.model.LocalStoreData
import com.d2pulse.app.model.RelationItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** 备份文件（四端共用格式）的导出、校验与合并导入 */
class BackupCodecTest {
    private val data = LocalStoreData(
        boundAccounts = listOf(
            BoundAccount("162160167", "主号", isPrimary = true, manualMmr = 4200, createdAt = 1L),
            BoundAccount("111664589", "小号", isPrimary = false, createdAt = 2L)
        ),
        relations = listOf(
            RelationItem("194884930", "BLACKLIST", "挂机", "避坑", 3L),
            RelationItem("1664670545", "FRIEND", "队友", "好友", 4L)
        )
    )

    @Test
    fun encode_producesTheSharedFormat_withoutSettingsOrKeys() {
        val text = BackupCodec.encode(data)
        val root = Json.parseToJsonElement(text).jsonObject
        assertEquals("D2Pulse", root["app"]!!.jsonPrimitive.content)
        assertEquals(1, root["schema"]!!.jsonPrimitive.content.toInt())
        assertTrue(root["exportedAt"]!!.jsonPrimitive.content.endsWith("Z"))
        val decoded = BackupCodec.decode(text)
        assertEquals(listOf("162160167", "111664589"), decoded.accounts.map { it.accountId })
        assertEquals("主号", decoded.accounts[0].alias)
        assertTrue(decoded.accounts[0].isPrimary)
        assertEquals(4200, decoded.accounts[0].manualMmr)
        assertEquals(2, decoded.relations.size)
        assertEquals("BLACKLIST", decoded.relations[0].type)
        // API Key、数据源等设置不进备份
        assertFalse(text.contains("apiKey"))
        assertFalse(text.contains("baseUrl"))
    }

    @Test
    fun decode_rejectsForeignOrBrokenFiles_withReadableMessages() {
        val cases = listOf(
            "not json" to "无法解析",
            "{\"app\":\"Other\",\"accounts\":[],\"relations\":[]}" to "不是 D2Pulse",
            "{}" to "不是 D2Pulse",
            "{\"app\":\"D2Pulse\",\"accounts\":[]}" to "缺少",
            "{\"app\":\"D2Pulse\",\"accounts\":\"x\",\"relations\":[]}" to "无法解析",
            "{\"app\":\"D2Pulse\",\"accounts\":[],\"relations\":[]}" to "没有可导入的数据"
        )
        for ((text, expected) in cases) {
            try {
                BackupCodec.decode(text)
                fail("should have rejected: $text")
            } catch (e: IllegalArgumentException) {
                assertTrue("'$text' -> '${e.message}'", e.message!!.contains(expected))
            }
        }
    }

    @Test
    fun merge_updatesExistingEntries_andAddsNewOnes_withoutDuplicates() {
        val steam64 = java.math.BigInteger("76561197960265728").add(java.math.BigInteger("201445762")).toString()
        val file = BackupFile(
            app = "D2Pulse", schema = 1, exportedAt = "",
            accounts = listOf(
                // 已有的账号：改备注；不会因为备份没标主号而降级
                BackupAccount("162160167", "新名字", isPrimary = false, manualMmr = null),
                // 17 位 Steam64 会被归一成 32 位 ID
                BackupAccount(steam64, "", isPrimary = false),
                // 无效 ID 被跳过
                BackupAccount("abc", "坏数据"),
                BackupAccount("", "空")
            ),
            relations = listOf(
                BackupRelation("194884930", "BLACKLIST", "新的避坑理由"),
                BackupRelation("123456789", "FOLLOW", "关注备注"),
                BackupRelation("999", "UNKNOWN_TYPE", "x")
            )
        )
        val (merged, result) = BackupCodec.merge(data, file)
        assertEquals(2, result.importedAccounts)
        assertEquals(2, result.importedRelations)
        assertEquals(3, result.skipped)
        // 账号：原有两个 + 一个新的，没有重复
        assertEquals(3, merged.boundAccounts.size)
        val primary = merged.boundAccounts.first { it.accountId == "162160167" }
        assertEquals("新名字", primary.alias)
        assertTrue("备份里没标主号，但原来就是主号", primary.isPrimary)
        assertEquals("原来的天梯分保留", 4200, primary.manualMmr)
        assertEquals(1L, primary.createdAt)
        assertTrue(merged.boundAccounts.any { it.accountId == "201445762" && it.alias == "小号" })
        assertEquals("只有一个主号", 1, merged.boundAccounts.count { it.isPrimary })
        // 关系：已有条目更新备注，没有的新增
        assertEquals(3, merged.relations.size)
        assertEquals("新的避坑理由", merged.relations.first { it.accountId == "194884930" && it.type == "BLACKLIST" }.remark)
        assertEquals("避坑", merged.relations.first { it.accountId == "194884930" && it.type == "BLACKLIST" }.tag)
        assertTrue(merged.relations.any { it.accountId == "123456789" && it.type == "FOLLOW" && it.remark == "关注备注" })
        // 其它数据原样保留
        assertEquals(data.settings, merged.settings)
    }

    @Test
    fun merge_KeepsASinglePrimary_andPicksOneWhenThereIsNone() {
        val empty = LocalStoreData()
        val file = BackupFile(
            "D2Pulse", 1, "",
            accounts = listOf(BackupAccount("1", "A", isPrimary = true), BackupAccount("2", "B", isPrimary = true), BackupAccount("3", "C")),
            relations = emptyList()
        )
        val (merged, result) = BackupCodec.merge(empty, file)
        assertEquals(3, merged.boundAccounts.size)
        assertEquals(listOf("1"), merged.boundAccounts.filter { it.isPrimary }.map { it.accountId })
        assertEquals(3, result.importedAccounts)

        val (noPrimary, _) = BackupCodec.merge(empty, file.copy(accounts = listOf(BackupAccount("7", "G"), BackupAccount("8", "H"))))
        assertEquals("一个主号都没有时把第一个设为主号", "7", noPrimary.boundAccounts.first { it.isPrimary }.accountId)
    }

    @Test
    fun roundTrip_throughAnotherInstall_restoresTheSameData() {
        val text = BackupCodec.encode(data)
        val (restored, result) = BackupCodec.merge(LocalStoreData(), BackupCodec.decode(text))
        assertEquals(2, result.importedAccounts)
        assertEquals(2, result.importedRelations)
        // createdAt 是各设备自己的记录时间，不参与比较
        assertEquals(data.boundAccounts.map { it.copy(createdAt = 0L) }, restored.boundAccounts.map { it.copy(createdAt = 0L) })
        assertEquals(data.relations.map { it.copy(createdAt = 0L) }, restored.relations.map { it.copy(createdAt = 0L) })
    }
}
