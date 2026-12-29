package com.d2pulse.app.domain

/** 物品资料库的一个区块（例如"消耗品"、"3 级"） */
data class ItemSection(val key: String, val label: String, val items: List<ItemInfo.Info>)

/** 物品资料库的一个页签（基础物品 / 升级物品 / 中立物品） */
data class ItemGroup(val key: String, val label: String, val sections: List<ItemSection>)

/**
 * 物品资料库的分组：内置的物品资料表（[ItemInfo]，tools/item-info/generate.mjs 生成）按页签 / 区块摆好。
 * 和服务端 listItems / H5 的物品页一致：区块内按价格排序（价格相同的按编号）。
 */
object ItemCatalog {
    /** 全部物品（内置表的顺序） */
    val all: List<ItemInfo.Info> by lazy { ItemInfo.items.values.toList() }

    /** basic（消耗品 / 基础配件 / 神秘商店）、upgrade（升级物品）、neutral（中立物品按等级）；空区块不列 */
    val groups: List<ItemGroup> by lazy {
        val items = all
        fun by(category: String) = items.filter { it.category == category }.sortedWith(compareBy<ItemInfo.Info> { it.cost }.thenBy { it.id })
        val neutral = by("neutral")
        listOf(
            ItemGroup(
                "basic", "基础物品", listOf(
                    ItemSection("consumable", "消耗品", by("consumable")),
                    ItemSection("component", "基础配件", by("component")),
                    ItemSection("secret", "神秘商店", by("secret"))
                ).filter { it.items.isNotEmpty() }
            ),
            ItemGroup("upgrade", "升级物品", listOf(ItemSection("upgrade", "升级物品", by("upgrade")))),
            ItemGroup(
                "neutral", "中立物品",
                (1..5).map { t -> ItemSection("tier$t", "$t 级", neutral.filter { it.tier == t }) }.filter { it.items.isNotEmpty() }
            )
        )
    }

    /** 某个页签里的全部物品（按显示顺序）：物品资料库按这个顺序逐件取胜率 */
    fun itemsOfGroup(key: String): List<ItemInfo.Info> =
        groups.firstOrNull { it.key == key }?.sections?.flatMap { it.items } ?: emptyList()

    /** 推荐时段标签（只标一个）：前期优先，其次后期，再次出门 */
    fun suggestLabel(info: ItemInfo.Info): String = when {
        info.early -> "前期"
        info.late -> "后期"
        info.pregame -> "出门"
        else -> ""
    }

    fun categoryLabel(info: ItemInfo.Info): String = ItemInfo.CATEGORY_LABELS[info.category] ?: info.category

    /** 按中文名 / 英文名搜索（不区分大小写）；关键字为空时返回全部 */
    fun search(items: List<ItemInfo.Info>, query: String): List<ItemInfo.Info> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return items
        return items.filter { it.name.lowercase().contains(q) || it.nameEn.lowercase().contains(q) }
    }

    /** 合成需要里配件的合计价格（卷轴等免费件不算） */
    fun componentTotal(info: ItemInfo.Info): Int = info.components.sumOf { ItemInfo.items[it]?.cost ?: 0 }
}
