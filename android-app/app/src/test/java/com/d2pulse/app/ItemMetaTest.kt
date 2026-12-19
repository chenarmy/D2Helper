package com.d2pulse.app

import com.d2pulse.app.domain.DotaMeta
import com.d2pulse.app.domain.ItemTable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 装备表：每个装备编号都有中文名和图标；表里没有的装备用运行时清单兜底 */
class ItemMetaTest {
    private val cdn = "https://cdn.cloudflare.steamstatic.com/apps/dota2/images/dota_react/items/"

    @Test
    fun builtInTable_coversTheWholeItemCatalog() {
        assertTrue("内置装备表应有 500 项以上，实际 ${ItemTable.items.size}", ItemTable.items.size >= 500)
        val broken = ItemTable.items.values.filter { it.name.isBlank() || it.name.startsWith("#") || it.name.contains('|') }
        assertTrue("有名称异常的条目: $broken", broken.isEmpty())
        val noIcon = ItemTable.items.values.filter { it.icon.isBlank() }
        // 图标文件在 CDN 上确实不存在的少数中立物品允许为空（界面回退为文字）
        assertTrue("缺少图标文件的条目过多: ${noIcon.map { it.name }}", noIcon.size <= 10)
    }

    @Test
    fun itemsThatUsedToShowAsNumbers_resolveToNamesAndIcons() {
        // 这些是 1.2.1 及更早版本里显示成 "#编号" 的装备
        val expected = mapOf(
            8 to "秘银锤", 11 to "补刀斧", 21 to "食人魔斧", 26 to "吸血面具", 37 to "绿杖", 43 to "真眼",
            73 to "护腕", 174 to "散失", 215 to "影之灵龛", 569 to "腐蚀之球", 1122 to "华冕", 1848 to "披肩"
        )
        for ((id, name) in expected) {
            val meta = DotaMeta.getItemMeta(id)
            assertEquals("装备 $id 的名称", name, meta.name)
            assertTrue("装备 $id 应有图标", meta.icon.isNotBlank())
        }
        assertEquals(cdn + "mithril_hammer.png", DotaMeta.getItemMeta(8).let { DotaMeta.itemIconUrl(it.icon) })
        assertEquals(cdn + "shadow_amulet.png", DotaMeta.itemIconUrl(DotaMeta.getItemMeta(215).icon))
    }

    @Test
    fun commonItems_keepTheirUsualNicknames() {
        val names = listOf(1, 29, 36, 48, 50, 63, 65, 79, 90, 96, 108, 114, 116, 160, 609).map { DotaMeta.getItemMeta(it).name }
        assertEquals(listOf("跳刀", "草鞋", "魔棒", "飞鞋", "相位", "假腿", "点金", "梅肯", "笛子", "羊刀", "A杖", "龙心", "BKB", "冰眼", "魔晶"), names)
        // A 杖 / 魔晶的图标也能取到
        assertTrue(DotaMeta.getItemMeta(108).icon.isNotBlank())
        assertTrue(DotaMeta.getItemMeta(609).icon.isNotBlank())
    }

    @Test
    fun unknownItem_fallsBackToTheRuntimeCatalog() {
        val unknown = DotaMeta.getItemMeta(99999)
        assertEquals("#99999", unknown.name)
        assertEquals("", unknown.icon)

        val catalog = mapOf(99999 to ("Brand New Item" to "brand_new.png"))
        val future = DotaMeta.getItemMeta(99999, catalog)
        assertEquals("Brand New Item", future.name)
        assertEquals(cdn + "brand_new.png", DotaMeta.itemIconUrl(future.icon))

        // 内置表优先于运行时清单
        assertEquals("秘银锤", DotaMeta.getItemMeta(8, mapOf(8 to ("Mithril Hammer" to "other.png"))).name)
    }

    @Test
    fun iconUrl_isEmptyForMissingIcons() {
        assertEquals("", DotaMeta.itemIconUrl(""))
    }
}
