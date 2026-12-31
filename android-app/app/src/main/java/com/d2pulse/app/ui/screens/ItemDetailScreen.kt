package com.d2pulse.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.d2pulse.app.domain.DotaMeta
import com.d2pulse.app.domain.ItemCatalog
import com.d2pulse.app.domain.ItemInfo
import com.d2pulse.app.domain.ItemRate
import com.d2pulse.app.domain.PatchChanges
import com.d2pulse.app.network.HeroInfoClient
import com.d2pulse.app.ui.components.ArcoCard
import com.d2pulse.app.ui.components.ArcoTag
import com.d2pulse.app.ui.components.BulletList
import com.d2pulse.app.ui.components.CardTitle
import com.d2pulse.app.ui.components.ErrorBox
import com.d2pulse.app.ui.components.FootNote
import com.d2pulse.app.ui.components.InfoGrid
import com.d2pulse.app.ui.components.ItemChip
import com.d2pulse.app.ui.components.ItemIcon
import com.d2pulse.app.ui.theme.LocalArco

/**
 * 物品资料：头部（图标、名字、类别、价格、胜率）+ 描述 / 属性 / 冷却 / 背景 + 合成需要 + 可以合成 + 改动。
 * 资料来自内置表；胜率（一次请求）和改动（补丁说明）进页面时才取。
 */
@Composable
fun ItemDetailScreen(itemId: Int, client: HeroInfoClient, onOpenItem: (Int) -> Unit) {
    val info = ItemInfo.items[itemId]
    if (info == null) {
        ErrorBox("没有这件物品的资料", onRetry = {})
        return
    }
    var rate by remember(itemId) { mutableStateOf(client.itemRates.value[itemId]) }
    var changes by remember(itemId) { mutableStateOf<List<PatchChanges>?>(null) }
    var changesError by remember(itemId) { mutableStateOf(false) }

    LaunchedEffect(itemId) {
        rate = client.itemRate(itemId)
        runCatching { client.loadItemChanges(itemId) }
            .onSuccess { changes = it }
            .onFailure { changesError = true }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { ItemHeader(info, rate) }

        item {
            val arco = LocalArco.current
            ArcoCard {
                if (info.desc.isNotBlank()) Text(info.desc, fontSize = 13.sp, lineHeight = 22.sp, color = arco.text2)
                if (info.values.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    InfoGrid(info.values.map { it.header to it.values.joinToString(" / ") }, emphasize = false)
                }
                val extras = listOfNotNull(
                    if (info.cooldown.isNotBlank() && info.cooldown != "0") "冷却 ${info.cooldown} 秒" else null,
                    if (info.mana.isNotBlank() && info.mana != "0") "魔法消耗 ${info.mana}" else null,
                    info.behavior.takeIf { it.isNotBlank() }
                )
                if (extras.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(extras.joinToString(" · "), fontSize = 12.sp, color = arco.text3)
                }
                if (info.lore.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text(info.lore, fontSize = 12.sp, fontStyle = FontStyle.Italic, color = arco.text3, lineHeight = 18.sp)
                }
            }
        }

        if (info.components.isNotEmpty()) {
            item {
                val total = ItemCatalog.componentTotal(info)
                RelCard("合成需要", aside = if (total > 0) "配件合计 $total 金币" else "") {
                    info.components.mapNotNull { ItemInfo.items[it] }.forEach { c ->
                        ItemChip(c.name, ItemInfo.iconUrl(c.icon), onClick = { onOpenItem(c.id) }, trailing = if (c.cost > 0) "${c.cost}" else "免费")
                    }
                }
            }
        }

        if (info.builds.isNotEmpty()) {
            item {
                RelCard("可以合成") {
                    info.builds.mapNotNull { ItemInfo.items[it] }.forEach { c ->
                        ItemChip(c.name, ItemInfo.iconUrl(c.icon), onClick = { onOpenItem(c.id) }, trailing = "${c.cost}")
                    }
                }
            }
        }

        item {
            val arco = LocalArco.current
            val list = changes
            when {
                list == null && changesError -> ArcoCard { FootNote("改动说明暂时拿不到，请检查网络后再试") }
                list == null -> ArcoCard {
                    Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("正在取改动说明…", fontSize = 12.sp, color = arco.text3)
                    }
                }
                // 最近几个版本没改过的物品不摆一张空卡
                list.isEmpty() -> {}
                else -> ArcoCard {
                    CardTitle("改动")
                    list.forEach { c ->
                        Spacer(Modifier.height(8.dp))
                        Text("${c.version} · ${c.date}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = arco.blue)
                        BulletList(c.notes.flatMap { it.lines }, Modifier.padding(top = 2.dp), color = arco.text2, fontSize = 13.sp, lineHeight = 20.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun ItemHeader(info: ItemInfo.Info, rate: ItemRate?) {
    val arco = LocalArco.current
    ArcoCard(padding = 0.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(
                    Brush.linearGradient(
                        listOf(arco.gold.copy(alpha = 0.10f), Color.Transparent)
                    )
                )
                .padding(15.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            ItemIcon(ItemInfo.iconUrl(info.icon), info.name, width = 76.dp, height = 58.dp, radius = 10.dp)
            Column(Modifier.weight(1f)) {
                Text(info.name, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = arco.text1, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ArcoTag(ItemCatalog.categoryLabel(info), "blue")
                    if (info.tier > 0) ArcoTag("${info.tier} 级中立", "gray")
                    Text(
                        if (info.cost > 0) "${info.cost} 金币" else "不可购买",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (info.cost > 0) arco.textOrange else arco.text3
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("胜率", fontSize = 12.sp, color = arco.text3)
                    Text(
                        rate?.let { DotaMeta.fmtPct(it.winRate) } ?: "--",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = rate?.let { if (it.winRate >= 50.0) arco.textGreen else arco.textRed } ?: arco.text3
                    )
                    rate?.let { Text("· ${it.games} 场样本", fontSize = 12.sp, color = arco.text3, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
                if (info.nameEn.isNotBlank()) Text(info.nameEn, fontSize = 11.sp, color = arco.text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** 合成关系卡：标题 + 右侧说明 + 一串物品胶囊（放不下自动换行） */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RelCard(title: String, aside: String = "", content: @Composable () -> Unit) {
    ArcoCard {
        CardTitle(title, aside)
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
    }
}
