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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.d2pulse.app.domain.DotaMeta
import com.d2pulse.app.domain.HeroBoard
import com.d2pulse.app.domain.HeroBoardRow
import com.d2pulse.app.domain.TextUtil
import com.d2pulse.app.network.HeroInfoClient
import com.d2pulse.app.ui.components.ArcoCard
import com.d2pulse.app.ui.components.ArcoChip
import com.d2pulse.app.ui.components.ArcoPullRefresh
import com.d2pulse.app.ui.components.ArcoSearchField
import com.d2pulse.app.ui.components.ArcoSegmented
import com.d2pulse.app.ui.components.EmptyState
import com.d2pulse.app.ui.components.ErrorBox
import com.d2pulse.app.ui.components.FootNote
import com.d2pulse.app.ui.components.HeroTile
import com.d2pulse.app.ui.components.RankMedal
import com.d2pulse.app.ui.components.RateBar
import com.d2pulse.app.ui.components.Skeleton
import com.d2pulse.app.ui.components.StaleBanner
import com.d2pulse.app.ui.components.TierBadge
import com.d2pulse.app.ui.components.TrendText
import com.d2pulse.app.ui.components.rememberNoticeBoard
import com.d2pulse.app.ui.components.toNotice
import com.d2pulse.app.ui.theme.LocalArco
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 版本英雄榜：按段位 / 位置看每个英雄的胜率、选择率，点一行进英雄资料 */
@Composable
fun HeroBoardScreen(client: HeroInfoClient, onOpenHero: (Int) -> Unit) {
    val scope = rememberCoroutineScope()
    var bracket by remember { mutableStateOf("all") }
    var position by remember { mutableIntStateOf(0) }
    var sort by remember { mutableStateOf("win") }
    var query by remember { mutableStateOf("") }
    var board by remember { mutableStateOf<HeroBoard?>(null) }
    // 当前列表对应的筛选条件：换了条件后旧列表不再显示（骨架屏顶上），位置统计的更新不算换条件
    var boardKey by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    // 没有缓存且加载失败时的错误文案；非空时显示失败态 + 重试
    var loadError by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    val showLoading = rememberDelayedLoading(loading && board == null)
    val notices = rememberNoticeBoard()
    // 位置（1~5）在后台逐个英雄统计，算好一批版本号加一：这里重新加载一次，列表里的位置就从"猜的"换成"统计的"
    val positionVersion by client.positionVersion.collectAsState()

    fun load() {
        val reqBracket = bracket
        val reqPosition = position
        val reqSort = sort
        val key = "$reqBracket|$reqPosition|$reqSort"
        loading = true
        loadError = null
        scope.launch {
            runCatching {
                client.loadHeroBoard(
                    bracket, position, sort,
                    onRefreshed = { fresh ->
                        if (boardKey == key) {
                            board = fresh
                        }
                    },
                    onStatus = { s -> notices.set("board", s.toNotice()) }
                )
            }.onSuccess {
                board = it
                boardKey = key
            }.onFailure { e ->
                if (boardKey != key) loadError = e.message ?: "加载失败"
            }
            loading = false
        }
    }

    fun refreshAll() {
        if (refreshing) return
        refreshing = true
        scope.launch {
            val started = System.currentTimeMillis()
            load()
            // 转圈至少停留 800ms，避免一闪而过
            delay((800L - (System.currentTimeMillis() - started)).coerceAtLeast(0L))
            refreshing = false
        }
    }

    LaunchedEffect(bracket, position, sort, positionVersion) { load() }

    val key = "$bracket|$position|$sort"
    val b = board?.takeIf { boardKey == key }
    val q = query.trim().lowercase()
    val rows = b?.list?.filter { q.isEmpty() || it.name.lowercase().contains(q) || it.nameEn.lowercase().contains(q) }.orEmpty()
    val maxPick = rows.maxOfOrNull { it.pickRate } ?: 0.0

    ArcoPullRefresh(refreshing = refreshing, onRefresh = ::refreshAll) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        notices.overall?.let { n -> item { StaleBanner(n, onRetry = ::refreshAll) } }

        item { ArcoSearchField(query, { query = it }, "搜索英雄名字") }

        // 段位：全部 + 1~8（带段位徽章）
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ArcoChip("全部", bracket == "all") { bracket = "all" }
                (1..8).forEach { k ->
                    ArcoChip(
                        label = DotaMeta.BRACKET_NAMES[k - 1],
                        active = bracket == k.toString(),
                        onClick = { bracket = k.toString() },
                        leading = { RankMedal(k * 10, null, size = 16.dp) }
                    )
                }
            }
        }

        // 位置：0 不限 / 1 优势路 … 5 纯辅助
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ArcoChip("全部位置", position == 0) { position = 0 }
                TextUtil.POSITION_LABELS.forEach { (k, label) ->
                    ArcoChip(label, position == k) { position = k }
                }
            }
        }

        item {
            ArcoSegmented(
                options = listOf("win" to "按胜率", "pick" to "按选择率"),
                selectedKey = sort,
                onSelect = { sort = it }
            )
        }

        when {
            b == null && loadError != null -> item {
                ArcoCard { EmptyState(title = "暂时拿不到英雄数据", text = loadError.orEmpty(), action = { Button(onClick = { load() }, shape = RoundedCornerShape(6.dp)) { Text("重试", fontSize = 12.sp) } }) }
            }
            b == null -> item {
                if (showLoading) BoardSkeleton() else if (!loading) ErrorBox("加载失败", onRetry = { load() })
            }
            rows.isEmpty() -> item {
                ArcoCard { EmptyState(title = "没有匹配的英雄", text = "换个名字试试") }
            }
            else -> {
                item {
                    ArcoCard(padding = 0.dp) {
                        Column {
                            rows.forEach { h -> BoardRow(h, maxPick) { onOpenHero(h.heroId) } }
                        }
                    }
                }
                if (b.bracket != "all") item { FootNote("${b.bracketLabel}段位的样本；胜率变化只在\"全部段位\"提供") }
                if (!b.positionsReady) item { FootNote("位置还在后台统计，先按英雄定位显示；稍后再打开会更准") }
            }
        }
    }
    }
}

/** 英雄榜的一行：分级标、英雄图、名字 + 位置 / 定位、右侧胜率条和选择率条 */
@Composable
private fun BoardRow(h: HeroBoardRow, maxPick: Double, onClick: () -> Unit) {
    val arco = LocalArco.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .heightIn(min = 56.dp)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        TierBadge(h.tier)
        HeroTile(DotaMeta.getHero(h.heroId).short, h.colorHex, h.heroIconUrl, width = 44.dp, height = 25.dp)
        Column(Modifier.weight(1f)) {
            Text(h.name, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = arco.text1, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            val sub = listOf(h.positionLabel, h.roleLabel).filter { it.isNotBlank() } + h.roles.take(3)
            Text(sub.joinToString(" · "), fontSize = 11.sp, color = arco.text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(Modifier.width(92.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    DotaMeta.fmtPct(h.winRate),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (h.winRate >= 50.0) arco.textGreen else arco.textRed,
                    maxLines = 1
                )
                TrendText(h.winTrend)
            }
            Spacer(Modifier.height(4.dp))
            // 胜率条：40% 以下最短、56.7% 以上拉满，一眼看出谁高谁低
            val winFraction = (((h.winRate - 40.0) * 6.0).coerceIn(4.0, 100.0) / 100.0).toFloat()
            RateBar(winFraction, if (h.winRate >= 50.0) arco.green else if (h.winRate < 48.0) arco.red else arco.blue)
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("选择 ${DotaMeta.fmtPct(h.pickRate)}", fontSize = 11.sp, color = arco.text3, maxLines = 1)
                TrendText(h.pickTrend)
            }
            Spacer(Modifier.height(4.dp))
            RateBar(if (maxPick > 0.0) (h.pickRate / maxPick).toFloat() else 0f, arco.blue)
        }
    }
}

@Composable
private fun BoardSkeleton() {
    ArcoCard(padding = 0.dp) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            repeat(7) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Skeleton(Modifier.width(30.dp).height(20.dp), radius = 6.dp)
                    Skeleton(Modifier.width(40.dp).height(24.dp), radius = 8.dp)
                    Column(Modifier.weight(1f)) {
                        Skeleton(Modifier.width(96.dp).height(14.dp))
                        Spacer(Modifier.height(6.dp))
                        Skeleton(Modifier.width(140.dp).height(10.dp))
                    }
                    Column(Modifier.width(92.dp)) {
                        Skeleton(Modifier.width(52.dp).height(14.dp))
                        Spacer(Modifier.height(6.dp))
                        Skeleton(Modifier.fillMaxWidth().height(4.dp), radius = 2.dp)
                    }
                }
            }
        }
    }
}
