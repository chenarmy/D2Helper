package com.d2pulse.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.d2pulse.app.data.LocalStore
import com.d2pulse.app.domain.SteamInventory
import com.d2pulse.app.domain.SteamItem
import com.d2pulse.app.domain.SteamItems
import com.d2pulse.app.model.LocalStoreData
import com.d2pulse.app.network.HttpException
import com.d2pulse.app.network.SteamClient
import com.d2pulse.app.ui.components.ArcoCard
import com.d2pulse.app.ui.components.ArcoChip
import com.d2pulse.app.ui.components.ArcoPullRefresh
import com.d2pulse.app.ui.components.ArcoSearchField
import com.d2pulse.app.ui.components.ArcoTag
import com.d2pulse.app.ui.components.CardTitle
import com.d2pulse.app.ui.components.EmptyState
import com.d2pulse.app.ui.components.FootNote
import com.d2pulse.app.ui.components.Skeleton
import com.d2pulse.app.ui.theme.LocalArco
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * v1.5.2 Steam 物品库存：和 H5 的 steam 页面同一套版式。
 * Steam 只允许用自己的 Steam Web API Key 读库存；Key 存在本机（LocalStore 的设置里），只发给 Steam。
 * 没有 Key 时解释原因 + 三个步骤 + 输入框；有 Key 后是账号 → 分类 → 搜索 → 三列物品格，底部可以更换 / 清除 Key。
 */

/** 分类筛选片：全部 / 英雄饰品 / 信使 / 守卫 / 其它 */
private val STEAM_CATS = listOf("all" to "全部") + SteamItems.CATEGORY_ORDER.map { it to SteamItems.CATEGORY_LABELS[it].orEmpty() }

/** Steam 那边的错误照原文显示（都是中文说明）；网络不通的异常只有英文技术信息，换成一句人话 */
private fun steamErrorText(e: Throwable?): String =
    if (e is HttpException) e.message ?: "Steam 库存暂时拿不到" else "Steam 库存暂时拿不到，请检查网络后再试"

/**
 * [apiKey] 当前保存的 Steam Web API Key（空 = 还没填）；[accounts] 已绑定的账号（编号 → 显示名，主号在前）。
 * 保存 / 清除 Key 走 [LocalStore.setSteamApiKey]，结果通过 [onLocalDataChanged] 交回给外层。
 */
@Composable
fun SteamInventoryScreen(
    apiKey: String,
    accounts: List<Pair<String, String>>,
    store: LocalStore,
    steam: SteamClient,
    onLocalDataChanged: (LocalStoreData) -> Unit,
    onToast: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val hasKey = apiKey.isNotBlank()
    // 选中的账号：默认主号（列表第一个）
    var selected by remember { mutableStateOf<String?>(null) }
    val acc = selected?.takeIf { id -> accounts.any { it.first == id } } ?: accounts.firstOrNull()?.first
    var cat by remember { mutableStateOf("all") }
    var query by remember { mutableStateOf("") }
    // Key 输入框：上面那张卡（还没填时）和底部的"更换或清除"共用
    var keyInput by remember { mutableStateOf("") }

    // 库存状态按"账号 + Key"记：换账号 / 换 Key 后重新开始
    var inv by remember(acc, apiKey) { mutableStateOf<SteamInventory?>(null) }
    var loading by remember(acc, apiKey) { mutableStateOf(false) }
    var loadError by remember(acc, apiKey) { mutableStateOf<String?>(null) }
    var reloadKey by remember(acc, apiKey) { mutableIntStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }
    val showLoading = rememberDelayedLoading(loading && inv == null)

    LaunchedEffect(acc, apiKey, reloadKey) {
        if (acc == null || !hasKey) return@LaunchedEffect
        loading = true
        loadError = null
        runCatching { steam.getInventory(apiKey, acc) }
            .onSuccess { inv = it }
            .onFailure { loadError = steamErrorText(it) }
        loading = false
    }

    fun refresh() {
        if (refreshing || acc == null) return
        refreshing = true
        scope.launch {
            val started = System.currentTimeMillis()
            loadError = null
            // 跳过 10 分钟的缓存重新向 Steam 要
            runCatching { steam.getInventory(apiKey, acc, force = true) }
                .onSuccess { inv = it }
                .onFailure { loadError = steamErrorText(it) }
            delay((800L - (System.currentTimeMillis() - started)).coerceAtLeast(0L))
            refreshing = false
        }
    }

    /** 保存 / 清除 Key：空串 = 清除；不是 32 位十六进制时不保存（LocalStore 返回 null），提示一句 */
    fun saveKey() {
        val clearing = keyInput.isBlank()
        val next = store.setSteamApiKey(keyInput)
        if (next == null) {
            onToast("Steam Web API Key 是 32 位字母数字的组合")
            return
        }
        onLocalDataChanged(next)
        keyInput = ""
        onToast(if (clearing) "Steam Key 已清除" else "Steam Key 已保存")
    }

    val arco = LocalArco.current

    if (!hasKey) {
        // 还没有 Key：一张说明卡（原因 + 三个步骤 + 输入框）
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(12.dp)
        ) {
            ArcoCard {
                CardTitle("Steam 物品库存")
                Spacer(Modifier.height(8.dp))
                Text(
                    "Steam 已经不允许匿名读取库存，需要用你自己的 Steam Web API Key（只能看 Key 所属账号的库存）。",
                    fontSize = 13.sp, lineHeight = 22.sp, color = arco.text2
                )
                Spacer(Modifier.height(6.dp))
                listOf(
                    "登录 Steam 后打开 steamcommunity.com/dev/apikey",
                    "域名随便填一个（例如 localhost），拿到 32 位的 Key",
                    "把 Key 填在下面保存"
                ).forEachIndexed { i, step ->
                    Row(Modifier.padding(vertical = 2.dp), verticalAlignment = Alignment.Top) {
                        Text("${i + 1}.", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = arco.text2)
                        Spacer(Modifier.width(6.dp))
                        Text(step, fontSize = 13.sp, lineHeight = 22.sp, color = arco.text2)
                    }
                }
                Spacer(Modifier.height(10.dp))
                KeyInputField(keyInput, { keyInput = it }, "32 位的 Steam Web API Key")
                Spacer(Modifier.height(8.dp))
                Button(onClick = ::saveKey, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp)) {
                    Text("保存 Key", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
                FootNote("Key 只保存在这台手机上，只发给 Steam 查询库存，不会发给我们或别的用户")
            }
        }
        return
    }

    val data = inv
    val q = query.trim().lowercase()
    val shown = data?.items.orEmpty()
        .filter { (cat == "all" || it.category == cat) && (q.isEmpty() || it.name.lowercase().contains(q) || it.heroName.contains(query.trim())) }
    val groups = SteamItems.CATEGORY_ORDER.map { c -> c to shown.filter { it.category == c } }.filter { it.second.isNotEmpty() }

    Column(Modifier.fillMaxSize()) {
        // 顶部固定区：标题卡（账号）+ 搜索 + 分类
        Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp)) {
            ArcoCard {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Steam 物品库存", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = arco.text1, maxLines = 1, modifier = Modifier.weight(1f))
                    ArcoTag("Key ${SteamItems.keyMask(apiKey)}", "green")
                }
                if (accounts.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        accounts.forEach { (id, name) ->
                            ArcoChip(name, active = id == acc) {
                                selected = id
                                cat = "all"
                                query = ""
                            }
                        }
                    }
                } else {
                    FootNote("先在「我的」页绑定账号，才能看它的库存")
                }
            }
            if (acc != null) {
                Spacer(Modifier.height(8.dp))
                ArcoSearchField(query, { query = it }, "搜索物品 / 英雄")
                Spacer(Modifier.height(8.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val counts = data?.byCategory.orEmpty()
                    STEAM_CATS.forEach { (k, label) ->
                        // "全部"不带数；其余带这个分类的件数（还没加载出来时不带）
                        val n = counts[k]
                        ArcoChip(if (k != "all" && n != null) "$label $n" else label, active = cat == k) { cat = k }
                    }
                }
            }
        }

        ArcoPullRefresh(refreshing = refreshing, onRefresh = ::refresh) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            when {
                // 还没有可显示的库存，且加载失败：失败态 + 重试（有旧数据时继续显示，刷新失败由底部提示说明）
                data == null && loadError != null -> item(span = { GridItemSpan(maxLineSpan) }) {
                    ArcoCard { EmptyState(title = "库存拿不到", text = loadError.orEmpty(), action = { Button(onClick = { reloadKey++ }, shape = RoundedCornerShape(6.dp)) { Text("重试", fontSize = 12.sp) } }) }
                }
                // 有旧数据但这次刷新失败：顶上一条提示，物品照常显示
                data != null && loadError != null -> item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(loadError.orEmpty() + "（当前显示的是缓存）", fontSize = 12.sp, color = arco.orange, modifier = Modifier.padding(horizontal = 4.dp))
                }
                data == null -> {
                    if (showLoading || loading) {
                        items((0 until 6).toList(), key = { "sk$it" }) { SteamItemSkeleton() }
                    }
                }
                acc == null -> {}
                shown.isEmpty() -> item(span = { GridItemSpan(maxLineSpan) }) {
                    ArcoCard { EmptyState(title = if (q.isEmpty()) "这个分类下没有物品" else "没有匹配的物品", text = "") }
                }
                else -> {
                    groups.forEach { (c, list) ->
                        item(key = "sec:$c", span = { GridItemSpan(maxLineSpan) }) {
                            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.Bottom) {
                                Text(SteamItems.CATEGORY_LABELS[c] ?: c, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = arco.text2)
                                Text(" · ${list.size} 件", fontSize = 12.sp, color = arco.text3)
                            }
                        }
                        items(list, key = { "${it.id}:${it.classId}:${it.name}" }) { SteamItemCard(it) }
                    }
                }
            }
            item(key = "change", span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    data?.let {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "共 ${it.total} 件（背包 ${it.slots} 格）· Key 只能查看它自己所属账号的库存",
                                fontSize = 12.sp, color = arco.text3, lineHeight = 17.sp, modifier = Modifier.weight(1f)
                            )
                            Text(
                                "刷新", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = arco.blue,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { refresh() }
                                    .padding(horizontal = 8.dp, vertical = 6.dp)
                            )
                        }
                    }
                    // 更换或清除 Key
                    ArcoCard {
                        Text("更换或清除 Key", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = arco.text1)
                        Spacer(Modifier.height(8.dp))
                        KeyInputField(keyInput, { keyInput = it }, "新的 32 位 Key（留空 = 清除）")
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = ::saveKey, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp)) {
                            Text("保存", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
        }
    }
}

/** Key 的输入框：一行、ASCII 键盘（Key 只有字母数字），默认样式 */
@Composable
private fun KeyInputField(value: String, onValueChange: (String) -> Unit, placeholder: String) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        placeholder = { Text(placeholder, fontSize = 13.sp) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii)
    )
}

/** 一格物品：方形图标、品质色条、两行名字、英雄名 / 类型 ×数量 */
@Composable
private fun SteamItemCard(it: SteamItem) {
    val arco = LocalArco.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(arco.card)
            .padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 9.dp)
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(8.dp))
                .background(arco.fill2),
            contentAlignment = Alignment.Center
        ) {
            if (it.iconUrl.isNotBlank()) {
                coil.compose.SubcomposeAsyncImage(
                    model = it.iconUrl,
                    contentDescription = it.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                    loading = {},
                    error = { NoImage() }
                )
            } else {
                NoImage()
            }
        }
        Spacer(Modifier.height(6.dp))
        // 品质色条：颜色来自 Steam 的品质信息，不是 6 位十六进制时用默认灰
        Box(
            Modifier
                .fillMaxWidth()
                .height(3.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Color(SteamItems.displayColorArgb(it.rarityColor)))
        )
        Spacer(Modifier.height(4.dp))
        Text(
            it.name, fontSize = 11.sp, lineHeight = 15.sp, color = arco.text1,
            minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis
        )
        val sub = (if (it.heroName.isNotBlank()) it.heroName else it.type) + if (it.count > 1) " ×${it.count}" else ""
        Text(sub, fontSize = 10.sp, color = arco.text3, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.heightIn(min = 14.dp))
    }
}

@Composable
private fun NoImage() {
    Text("无图标", fontSize = 11.sp, color = LocalArco.current.text3)
}

/** 加载中的格子：和物品格一样高矮的一块 */
@Composable
private fun SteamItemSkeleton() {
    Column(Modifier.fillMaxWidth()) {
        Skeleton(Modifier.fillMaxWidth().aspectRatio(1f), radius = 12.dp)
        Spacer(Modifier.height(6.dp))
        Skeleton(Modifier.fillMaxWidth().height(3.dp), radius = 2.dp)
        Spacer(Modifier.height(6.dp))
        Skeleton(Modifier.fillMaxWidth().height(30.dp), radius = 4.dp)
    }
}
