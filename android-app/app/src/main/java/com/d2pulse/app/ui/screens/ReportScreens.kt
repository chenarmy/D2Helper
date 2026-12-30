package com.d2pulse.app.ui.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.d2pulse.app.domain.DotaMeta
import com.d2pulse.app.domain.EventMatch
import com.d2pulse.app.domain.EventReport
import com.d2pulse.app.domain.Reports
import com.d2pulse.app.domain.ReportHero
import com.d2pulse.app.domain.ReportRankPoint
import com.d2pulse.app.domain.WeekSummary
import com.d2pulse.app.domain.WeeklyReport
import com.d2pulse.app.network.OpenDotaClient
import com.d2pulse.app.ui.components.ArcoCard
import com.d2pulse.app.ui.components.ArcoPullRefresh
import com.d2pulse.app.ui.components.ArcoTag
import com.d2pulse.app.ui.components.CardTitle
import com.d2pulse.app.ui.components.Chevron
import com.d2pulse.app.ui.components.DashedLine
import com.d2pulse.app.ui.components.EmptyState
import com.d2pulse.app.ui.components.FootNote
import com.d2pulse.app.ui.components.HeroTile
import com.d2pulse.app.ui.components.RankMedalRow
import com.d2pulse.app.ui.components.RateBar
import com.d2pulse.app.ui.components.SectionHeader
import com.d2pulse.app.ui.components.Skeleton
import com.d2pulse.app.ui.components.SkeletonLine
import com.d2pulse.app.ui.components.StaleBanner
import com.d2pulse.app.ui.components.rememberNoticeBoard
import com.d2pulse.app.ui.components.toNotice
import com.d2pulse.app.ui.theme.LocalArco
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * v1.5.1 每周战报 / 迷乱奇境：和 H5 的 weekly / event 页面同一套版式。
 * 数据在玩家页打开时就已经在后台取过（OpenDota 的缓存 4 分钟），这里通常是秒开。
 * 玩家页上的两张入口卡（[PlayerWeeklyCard] / [PlayerEventCard]）也在这里。
 */

/** 活动模式的几种固定颜色（深紫底 + 金色标题，浅色 / 深色主题下都一样，和网页一致） */
private val EVENT_NAME_GOLD = Color(0xFFF3C969)
private val EVENT_SUB = Color(0xFFB9A9D6)
private val EVENT_WIN = Color(0xFF7BEA8A)
private val EVENT_LOSS = Color(0xFFFF8A80)
private val EVENT_FOOT = Color(0xFFCFC3E6)
private val EVENT_BORDER = Color(0xFF3B2D55)

/** 活动卡上的通关率：底是深紫，用网页专门给它的两种颜色（≥ 50% 绿、否则红） */
private fun eventRateColor(winRate: Double): Color = if (winRate >= 50.0) EVENT_WIN else EVENT_LOSS

// ==================== 每周战报 ====================

/** 每周战报页：按月份分组的周列表，点一周展开细节（连胜 / KDA / 英雄池 / 段位 / 最长一场） */
@Composable
fun WeeklyReportScreen(accountId: String, client: OpenDotaClient, onOpenHero: (Int) -> Unit, onOpenMatch: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var report by remember(accountId) { mutableStateOf<WeeklyReport?>(null) }
    var loading by remember(accountId) { mutableStateOf(false) }
    // 没有缓存且加载失败时的错误文案；非空时显示失败态 + 重试
    var loadError by remember(accountId) { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    val notices = rememberNoticeBoard()
    // 展开的周（按周 key 记），切回来还停在展开状态
    val expanded = remember { mutableStateListOf<String>() }
    val showLoading = rememberDelayedLoading(loading && report == null)

    fun load() {
        if (loading) return
        loading = true
        loadError = null
        scope.launch {
            runCatching {
                client.loadWeeklyReport(
                    accountId,
                    onRefreshed = { fresh -> report = fresh },
                    onStatus = { s -> notices.set("weekly", s.toNotice()) }
                )
            }.onSuccess { report = it }
                .onFailure { e -> if (report == null) loadError = e.message ?: "加载失败" }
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

    LaunchedEffect(accountId) { load() }

    val r = report
    ArcoPullRefresh(refreshing = refreshing, onRefresh = ::refreshAll) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        notices.overall?.let { n -> item { StaleBanner(n, onRetry = ::refreshAll) } }

        when {
            // 有数据时继续显示，失败由提示条说明
            r == null && loadError != null -> item {
                ArcoCard {
                    ReportError(loadError.orEmpty()) { load() }
                }
            }
            r == null -> item {
                if (showLoading) ReportSkeleton()
            }
            r.weeks.isEmpty() -> item {
                ArcoCard { EmptyState(title = "最近没有对局", text = "打过天梯或匹配后再来看") }
            }
            else -> {
                item(key = "total") {
                    // 三格合计：场次 / 胜率 / 周数
                    Row(Modifier.fillMaxWidth()) {
                        ReportStatCell("${r.totalGames}", "场次", Modifier.weight(1f))
                        ReportStatCell(DotaMeta.fmtPct(r.totalWinRate), "胜率", Modifier.weight(1f), valueColor = winLossColor(r.totalWinRate, r.totalGames))
                        ReportStatCell("${r.weeks.size}", "周", Modifier.weight(1f))
                    }
                }
                // 按月份分组（周列表新 → 旧，同一月的挨在一起）
                groupByMonth(r.weeks).forEach { (month, weeks) ->
                    item(key = "month:$month") { SectionHeader(title = month, modifier = Modifier.padding(top = 4.dp)) }
                    weeks.forEach { w ->
                        item(key = "week:${w.key}") {
                            WeekCard(
                                w, open = w.key in expanded,
                                onToggle = { if (!expanded.remove(w.key)) expanded.add(w.key) },
                                onOpenHero = onOpenHero, onOpenMatch = onOpenMatch
                            )
                        }
                    }
                }
                item(key = "foot") { FootNote("${WeeklyReport.TIMEZONE}，不包含活动 / 技能征召等模式") }
            }
        }
    }
    }
}

/** 加载失败且没有缓存时的占位：一句说明 + 重试 */
@Composable
private fun ReportError(message: String, onRetry: () -> Unit) {
    EmptyState(
        title = "暂时拿不到数据", text = message,
        action = { Button(onClick = onRetry, shape = RoundedCornerShape(6.dp)) { Text("重试", fontSize = 12.sp) } }
    )
}

/** 把周列表按月份标签分组（相邻的同名月份合并；列表新 → 旧，所以 12 月的下一组是 11 月） */
private fun groupByMonth(weeks: List<WeekSummary>): List<Pair<String, List<WeekSummary>>> {
    val out = ArrayList<Pair<String, MutableList<WeekSummary>>>()
    for (w in weeks) {
        val last = out.lastOrNull()
        if (last != null && last.first == w.monthLabel) last.second.add(w) else out.add(w.monthLabel to mutableListOf(w))
    }
    return out
}

/** "7 场 · 57.1% 胜率"：数字大字、说明小字；胜率按 ≥ 50% 绿 / 否则红 */
@Composable
private fun weekNumbers(w: WeekSummary) = buildAnnotatedString {
    withStyle(SpanStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold, color = LocalArco.current.text1)) { append("${w.games}") }
    withStyle(SpanStyle(fontSize = 12.sp, color = LocalArco.current.text3)) { append(" 场 · ") }
    withStyle(SpanStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold, color = winLossColor(w.winRate, w.games))) { append(DotaMeta.fmtPct(w.winRate)) }
    withStyle(SpanStyle(fontSize = 12.sp, color = LocalArco.current.text3)) { append(" 胜率") }
}

/** 一周的一张卡：头行（范围 + 场数 / 胜率 + 箭头）+ 胜率条；展开后是细节 */
@Composable
private fun WeekCard(w: WeekSummary, open: Boolean, onToggle: () -> Unit, onOpenHero: (Int) -> Unit, onOpenMatch: (String) -> Unit) {
    val arco = LocalArco.current
    ArcoCard(modifier = Modifier.animateContentSize(), padding = 12.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable { onToggle() }
                // 点击区域比文字高一截，手指好点
                .heightIn(min = 32.dp)
                .padding(end = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(w.label, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = arco.text1, maxLines = 1)
                if (w.current) ArcoTag("本周", "blue")
            }
            Text(weekNumbers(w), maxLines = 1, modifier = Modifier.padding(horizontal = 6.dp))
            Chevron(Modifier.rotate(if (open) 90f else 0f))
        }
        Spacer(Modifier.height(8.dp))
        RateBar((w.winRate / 100.0).toFloat(), arco.blue, Modifier.fillMaxWidth(), height = 6.dp)
        if (open) {
            Spacer(Modifier.height(4.dp))
            DashedLine()
            Spacer(Modifier.height(10.dp))
            WeekDetail(w, onOpenHero, onOpenMatch)
        }
    }
}

@Composable
private fun WeekDetail(w: WeekSummary, onOpenHero: (Int) -> Unit, onOpenMatch: (String) -> Unit) {
    val arco = LocalArco.current
    Column {
        ReportStatGrid(
            listOf(
                "${w.wins}" to "胜", "${w.losses}" to "负",
                "${w.bestWinStreak}" to "最长连胜", "${w.worstLoseStreak}" to "最长连败",
                DotaMeta.fmt1(w.kda) to "KDA", Reports.fmtHours(w.durationTotal) to "总时长"
            )
        )
        Spacer(Modifier.height(10.dp))
        Text(
            "天梯 ${w.rankedGames} 场" + (if (w.turboGames > 0) " · 加速 ${w.turboGames} 场" else "") +
                " · 场均 ${DotaMeta.formatDuration(w.avgDuration)}",
            fontSize = 12.sp, color = arco.text3
        )
        SubLabel("英雄池", Modifier.padding(top = 10.dp, bottom = 4.dp))
        // 英雄池：前三个英雄，放不下自动换行（点一下进英雄资料）
        FlowRowCompat(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            w.topHeroes.forEach { h -> HeroStat(h, "${h.wins}胜${h.games - h.wins}负") { onOpenHero(h.heroId) } }
        }
        w.bestHero?.let { b ->
            Row(Modifier.padding(top = 10.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                SubLabel("最佳英雄：")
                Text(b.name, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = arco.text1)
                SubLabel("（${b.wins} 胜）")
            }
        }
        // 段位：周初 → 周末 + 变化标签
        Row(Modifier.padding(top = 10.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            SubLabel("段位：")
            RankPoint(w.rankStart)
            SubLabel(" · ")
            RankPoint(w.rankEnd)
            val delta = w.rankDelta
            if (delta != null) {
                Spacer(Modifier.width(6.dp))
                when {
                    delta == 0 -> ArcoTag("段位不变", "gray")
                    delta > 0 -> ArcoTag("段位 +$delta 星", "green")
                    else -> ArcoTag("段位 $delta 星", "red")
                }
            }
        }
        w.longestGame?.let { g ->
            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                SubLabel("最长一场：")
                Text(DotaMeta.formatDuration(g.duration), fontSize = 12.sp, color = arco.text3)
                SubLabel(" · ${g.hero.name} · ")
                Text(if (g.win) "胜" else "负", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (g.win) arco.textGreen else arco.textRed)
                Text(
                    "查看 ›", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = arco.blue,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { onOpenMatch(g.matchId) }
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                )
            }
        }
    }
}

/** FlowRow 需要 ExperimentalLayoutApi：包一层，只在用到的地方 OptIn */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowRowCompat(horizontalArrangement: Arrangement.Horizontal, verticalArrangement: Arrangement.Vertical, content: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = horizontalArrangement, verticalArrangement = verticalArrangement) { content() }
}

/** 一行说明里的灰色小字 */
@Composable
private fun SubLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, fontSize = 12.sp, color = LocalArco.current.text3, modifier = modifier)
}

/** 段位变化历史里的一个点：徽章 + 段位名；没有记录时写"无段位记录" */
@Composable
private fun RankPoint(p: ReportRankPoint?) {
    val arco = LocalArco.current
    if (p == null) SubLabel("无段位记录") else RankMedalRow(p.rankTier, null, p.rankShort, size = 18.dp, textColor = arco.text1)
}

/** 英雄池里的一个英雄：小图 + 名字 + "x胜y负"，点一下进英雄资料 */
@Composable
private fun HeroStat(h: ReportHero, note: String, onClick: () -> Unit) {
    val arco = LocalArco.current
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable { onClick() }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        HeroTile(h.short, h.colorHex, h.heroIconUrl, width = 36.dp, height = 21.dp)
        Text(h.name, fontSize = 12.sp, color = arco.text2, maxLines = 1)
        Text(note, fontSize = 12.sp, color = arco.text3, maxLines = 1)
    }
}

// ==================== 迷乱奇境 ====================

/** 迷乱奇境页：深紫横幅（场次 / 通关 / 通关率）+ 用时和连胜 + 常用英雄 + 最近比赛 */
@Composable
fun EventReportScreen(accountId: String, client: OpenDotaClient, onOpenHero: (Int) -> Unit, onOpenMatch: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var report by remember(accountId) { mutableStateOf<EventReport?>(null) }
    var loading by remember(accountId) { mutableStateOf(false) }
    var loadError by remember(accountId) { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    val notices = rememberNoticeBoard()
    val showLoading = rememberDelayedLoading(loading && report == null)

    fun load() {
        if (loading) return
        loading = true
        loadError = null
        scope.launch {
            runCatching {
                client.loadEventReport(
                    accountId,
                    onRefreshed = { fresh -> report = fresh },
                    onStatus = { s -> notices.set("event", s.toNotice()) }
                )
            }.onSuccess { report = it }
                .onFailure { e -> if (report == null) loadError = e.message ?: "加载失败" }
            loading = false
        }
    }

    fun refreshAll() {
        if (refreshing) return
        refreshing = true
        scope.launch {
            val started = System.currentTimeMillis()
            load()
            delay((800L - (System.currentTimeMillis() - started)).coerceAtLeast(0L))
            refreshing = false
        }
    }

    LaunchedEffect(accountId) { load() }

    val ev = report
    ArcoPullRefresh(refreshing = refreshing, onRefresh = ::refreshAll) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        notices.overall?.let { n -> item { StaleBanner(n, onRetry = ::refreshAll) } }

        when {
            ev == null && loadError != null -> item { ArcoCard { ReportError(loadError.orEmpty()) { load() } } }
            ev == null -> item { if (showLoading) ReportSkeleton() }
            else -> {
                item(key = "banner") {
                    EventBanner(
                        title = ev.name, subtitle = ev.nameEn,
                        cells = listOf(
                            Triple("${ev.games}", "总场次", Color.White),
                            Triple("${ev.wins}", "通关次数", Color.White),
                            Triple(DotaMeta.fmtPct(ev.winRate), "通关率", eventRateColor(ev.winRate))
                        )
                    )
                }
                if (ev.games > 0) {
                    item(key = "stats") {
                        ArcoCard {
                            ReportStatGrid(
                                listOf(
                                    DotaMeta.formatDuration(ev.avgDuration) to "场均用时",
                                    Reports.fmtHours(ev.durationTotal) to "总用时",
                                    "${ev.bestWinStreak}" to "最长连通关",
                                    "${ev.worstLoseStreak}" to "最长连败"
                                )
                            )
                        }
                    }
                    item(key = "heroes") {
                        ArcoCard {
                            CardTitle("常用英雄")
                            Spacer(Modifier.height(8.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                ev.heroes.take(6).forEach { h -> HeroRow(h, "${h.games} 场 · 通关 ${h.wins} 次") { onOpenHero(h.heroId) } }
                            }
                        }
                    }
                    item(key = "recent-head") { SectionHeader(title = "最近比赛", modifier = Modifier.padding(top = 4.dp)) }
                    ev.recent.forEach { m ->
                        item(key = "ev:${m.matchId}") { EventMatchCard(m) { onOpenMatch(m.matchId) } }
                    }
                } else {
                    item(key = "empty") {
                        ArcoCard { EmptyState(title = "还没有参加过${ev.name}", text = "活动对局解析出来后会显示在这里") }
                    }
                }
                item(key = "foot") {
                    FootNote("数据来自 OpenDota 的活动模式对局（game_mode ${Reports.EVENT_MODE}）；肉山解锁、赛后成就等进度只有完美世界电竞 App 能看到")
                }
            }
        }
    }
    }
}

/** 最近比赛的一行：英雄图 + 名字 + 日期 / 用时，右边是通关 / 失败 */
@Composable
private fun EventMatchCard(m: EventMatch, onClick: () -> Unit) {
    val arco = LocalArco.current
    ArcoCard(padding = 10.dp, modifier = Modifier.clickable { onClick() }) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            HeroTile(m.hero.short, m.hero.colorHex, m.hero.heroIconUrl, width = 44.dp, height = 26.dp)
            Column(Modifier.weight(1f)) {
                Text(m.hero.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = arco.text1, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${Reports.fmtDate(m.startTime)} · 用时 ${DotaMeta.formatDuration(m.duration)}", fontSize = 11.sp, color = arco.text3, maxLines = 1)
            }
            ArcoTag(if (m.win) "通关" else "失败", if (m.win) "green" else "red")
        }
    }
}

/** 活动页顶部横幅：深紫渐变 + 金色标题；下面三个数（总场次 / 通关次数 / 通关率） */
@Composable
private fun EventBanner(title: String, subtitle: String, cells: List<Triple<String, String, Color>>) {
    EventSurface(padding = 16.dp) {
        Text(title, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = EVENT_NAME_GOLD, letterSpacing = 3.sp)
        Text(subtitle, fontSize = 10.sp, color = EVENT_SUB, letterSpacing = 2.sp, modifier = Modifier.padding(top = 2.dp, bottom = 14.dp))
        EventGrid(cells, valueSize = 22)
    }
}

/** 活动模式的卡片底：深紫渐变 + 一圈紫边（浅色 / 深色主题都一样） */
@Composable
private fun EventSurface(padding: Dp, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF3A2450), Color(0xFF1A1426))))
            .border(1.dp, EVENT_BORDER, RoundedCornerShape(16.dp))
            .padding(padding)
    ) { content() }
}

/** 三个数一行：大字在上、说明在下 */
@Composable
private fun EventGrid(cells: List<Triple<String, String, Color>>, valueSize: Int) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        cells.forEach { (value, label, color) ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(value, fontSize = valueSize.sp, fontWeight = FontWeight.ExtraBold, color = color, maxLines = 1)
                Text(label, fontSize = 11.sp, color = EVENT_SUB, maxLines = 1)
            }
        }
    }
}

/** 常用英雄的一行：小图 + 名字 + 说明，右边是通关率 */
@Composable
private fun HeroRow(h: ReportHero, note: String, onClick: () -> Unit) {
    val arco = LocalArco.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(arco.fill1)
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        HeroTile(h.short, h.colorHex, h.heroIconUrl, width = 40.dp, height = 24.dp)
        Column(Modifier.weight(1f)) {
            Text(h.name, fontSize = 13.sp, color = arco.text1, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(note, fontSize = 11.sp, color = arco.text3)
        }
        Text(DotaMeta.fmtPct(h.winRate), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = if (h.winRate >= 50.0) arco.textGreen else arco.textRed)
    }
}

// ==================== 玩家页上的两张入口卡 ====================

/** 玩家页上的每周战报卡：最新一周的范围、场数 / 胜率、胜率条、前三个英雄，点一下进战报页（英雄那一小块直接进英雄资料） */
@Composable
internal fun PlayerWeeklyCard(report: WeeklyReport, onOpen: () -> Unit, onOpenHero: (Int) -> Unit = { onOpen() }) {
    val arco = LocalArco.current
    val w = report.weeks.firstOrNull() ?: return
    ArcoCard(modifier = Modifier.clickable { onOpen() }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("每周战报", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = arco.text1, modifier = Modifier.weight(1f))
            if (w.current) ArcoTag("本周", "blue")
            Spacer(Modifier.width(8.dp))
            Text("往期 ›", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = arco.blue)
        }
        Spacer(Modifier.height(8.dp))
        Text(w.label, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = arco.text1, maxLines = 1)
        Text(weekNumbers(w), maxLines = 1, modifier = Modifier.padding(top = 2.dp))
        Spacer(Modifier.height(8.dp))
        RateBar((w.winRate / 100.0).toFloat(), arco.blue, Modifier.fillMaxWidth(), height = 6.dp)
        Spacer(Modifier.height(8.dp))
        FlowRowCompat(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            w.topHeroes.forEach { h -> HeroStat(h, "${h.wins}胜${h.games - h.wins}负") { onOpenHero(h.heroId) } }
        }
    }
}

/** 玩家页上的迷乱奇境卡（有活动局才显示）：场次 / 通关 / 通关率 + 最长连通关、总用时 */
@Composable
internal fun PlayerEventCard(ev: EventReport, onOpen: () -> Unit) {
    EventSurface(
        padding = 12.dp,
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable { onOpen() }
    ) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(ev.name, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = EVENT_NAME_GOLD, letterSpacing = 1.sp)
            Text(ev.nameEn, fontSize = 10.sp, color = EVENT_SUB, letterSpacing = 1.sp, modifier = Modifier.padding(bottom = 2.dp))
        }
        Spacer(Modifier.height(10.dp))
        EventGrid(
            listOf(
                Triple("${ev.games}", "总场次", Color.White),
                Triple("${ev.wins}", "通关次数", Color.White),
                Triple(DotaMeta.fmtPct(ev.winRate), "通关率", eventRateColor(ev.winRate))
            ),
            valueSize = 20
        )
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("最长 ${ev.bestWinStreak} 连通关", fontSize = 12.sp, color = EVENT_FOOT)
            Text("  ·  ", fontSize = 12.sp, color = EVENT_FOOT)
            Text("用时 ${Reports.fmtHours(ev.durationTotal)}", fontSize = 12.sp, color = EVENT_FOOT)
            Spacer(Modifier.weight(1f))
            IconChevron()
        }
    }
}

/** 活动卡右下角的箭头：卡底是深紫，用活动自己的浅紫色（主题里的箭头色在深色主题下几乎看不见） */
@Composable
private fun IconChevron() {
    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = EVENT_SUB, modifier = Modifier.size(16.dp))
}

// ==================== 共用的小零件 ====================

/** 胜率 / 场次的文字色：≥ 50% 绿、否则红；一场没打是次要色 */
@Composable
internal fun winLossColor(winRate: Double, games: Int = 1): Color {
    val arco = LocalArco.current
    return when {
        games <= 0 -> arco.text3
        winRate >= 50.0 -> arco.textGreen
        else -> arco.textRed
    }
}

/** 一格里的大数字 + 说明（三格一行） */
@Composable
internal fun ReportStatCell(value: String, label: String, modifier: Modifier = Modifier, valueColor: Color? = null, valueSize: Int = 20) {
    val arco = LocalArco.current
    Column(modifier.padding(vertical = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            value, fontSize = valueSize.sp, fontWeight = FontWeight.ExtraBold, color = valueColor ?: arco.text1,
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center
        )
        Text(label, fontSize = 11.sp, color = arco.text3, maxLines = 1)
    }
}

/** 三列的数字表：胜 / 负 / 连胜…，每格大字在上、说明在下 */
@Composable
internal fun ReportStatGrid(cells: List<Pair<String, String>>) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        cells.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (value, label) -> ReportStatCell(value, label, Modifier.weight(1f), valueSize = 15) }
                // 最后一行不满三格时补空位，已有的格子仍然等宽
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun ReportSkeleton() {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ArcoCard(padding = 0.dp) { Skeleton(Modifier.fillMaxWidth().height(132.dp), radius = 16.dp) }
        ArcoCard {
            SkeletonLine(80.dp)
            Spacer(Modifier.height(12.dp))
            Skeleton(Modifier.fillMaxWidth().height(72.dp), radius = 10.dp)
        }
    }
}
