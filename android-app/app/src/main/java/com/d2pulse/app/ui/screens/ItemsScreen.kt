package com.d2pulse.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.d2pulse.app.domain.ItemCatalog
import com.d2pulse.app.domain.ItemInfo
import com.d2pulse.app.domain.ItemRate
import com.d2pulse.app.domain.DotaMeta
import com.d2pulse.app.network.HeroInfoClient
import com.d2pulse.app.ui.components.ArcoCard
import com.d2pulse.app.ui.components.ArcoSearchField
import com.d2pulse.app.ui.components.ArcoSegmented
import com.d2pulse.app.ui.components.EmptyState
import com.d2pulse.app.ui.components.FootNote
import com.d2pulse.app.ui.components.ItemIcon
import com.d2pulse.app.ui.theme.LocalArco

private val ITEM_TABS = listOf("basic" to "基础物品", "upgrade" to "升级物品", "neutral" to "中立物品")

/**
 * 物品资料库：三个页签（基础物品 / 升级物品 / 中立物品），每个页签按区块（消耗品 / 基础配件 / 神秘商店；升级物品；1~5 级）四列摆卡片。
 * 物品资料是内置表，打开即有；胜率另算：只给当前页签看得见的前几十件逐个去 OpenDota 取（每 1.2 秒一件），没取到的显示 --。
 */
@Composable
fun ItemsScreen(client: HeroInfoClient, onOpenItem: (Int) -> Unit) {
    val arco = LocalArco.current
    var tab by remember { mutableStateOf("basic") }
    var query by remember { mutableStateOf("") }
    val rates by client.itemRates.collectAsState()
    val rateDone by client.itemRateDone.collectAsState()

    // 后台逐件取当前页签的胜率；切页签 / 离开页面时取消，再回来接着取（已经查过的不再请求）
    LaunchedEffect(tab) { client.warmItemRates(ItemCatalog.itemsOfGroup(tab).map { it.id }) }

    val sections = remember(tab, query) {
        ItemCatalog.groups.firstOrNull { it.key == tab }?.sections.orEmpty()
            .map { it.copy(items = ItemCatalog.search(it.items, query)) }
            .filter { it.items.isNotEmpty() }
    }
    // 当前页签里还有没查过胜率的装备时，底部提示一句"后台正在统计"（查过但没有样本的显示 --，不算在等）
    val waiting = sections.any { s -> s.items.any { !isConsumable(it) && rates[it.id] == null && it.id !in rateDone } }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 12.dp)) {
            ArcoSearchField(query, { query = it }, "请输入物品名字")
            Spacer(Modifier.height(8.dp))
            ArcoSegmented(options = ITEM_TABS, selectedKey = tab, onSelect = { tab = it })
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(4),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (sections.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) { ArcoCard { EmptyState(title = "没有匹配的物品", text = "换个名字试试") } }
            }
            sections.forEach { s ->
                item(key = "sec:${s.key}", span = { GridItemSpan(maxLineSpan) }) {
                    Row(Modifier.padding(top = 4.dp, bottom = 0.dp), verticalAlignment = Alignment.Bottom) {
                        Text(s.label, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = arco.text2)
                        Spacer(Modifier.width(6.dp))
                        Text("${s.items.size} 件", fontSize = 12.sp, color = arco.text3)
                    }
                }
                items(s.items, key = { "it:${it.id}" }) { info ->
                    ItemCard(info, rates[info.id]) { onOpenItem(info.id) }
                }
            }
            if (waiting) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    FootNote("胜率来自近期天梯对局里做出这件装备的样本，后台正在统计，稍后再打开就有")
                }
            }
        }
    }
}

private fun isConsumable(info: ItemInfo.Info): Boolean = info.category == "consumable"

/** 一格物品：推荐时段标、图标、名字、价格、胜率（或 --） */
@Composable
private fun ItemCard(info: ItemInfo.Info, rate: ItemRate?, onClick: () -> Unit) {
    val arco = LocalArco.current
    Box(
        modifier = Modifier
            .heightIn(min = 92.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(arco.card)
            .border(0.75.dp, arco.border.copy(alpha = 0.75f), RoundedCornerShape(12.dp))
            .clickable { onClick() }
            .padding(horizontal = 4.dp, vertical = 8.dp)
    ) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            // 顶上留一行放推荐时段标（出门 / 前期 / 后期）：每格的图标位置都对齐，不会压到图标
            Box(Modifier.height(14.dp), contentAlignment = Alignment.TopStart) {
                ItemCatalog.suggestLabel(info).takeIf { it.isNotBlank() }?.let { tag ->
                    Text(
                        tag,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = arco.blue,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(arco.blueBg)
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
            }
            ItemIcon(ItemInfo.iconUrl(info.icon), info.name, width = 44.dp, height = 33.dp, radius = 6.dp)
            Spacer(Modifier.height(4.dp))
            Text(info.name, fontSize = 11.sp, color = arco.text1, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (info.cost > 0) "● ${info.cost}" else "—",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (info.cost > 0) arco.textOrange else arco.text3,
                maxLines = 1
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("胜率", fontSize = 10.sp, color = arco.text3, maxLines = 1)
                Text(
                    rate?.let { DotaMeta.fmtPct(it.winRate) } ?: "--",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = rate?.let { if (it.winRate >= 50.0) arco.textGreen else arco.textRed } ?: arco.text3,
                    maxLines = 1
                )
            }
        }
    }
}
