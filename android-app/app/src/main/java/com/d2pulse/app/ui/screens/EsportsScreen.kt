package com.d2pulse.app.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.d2pulse.app.domain.DotaMeta
import com.d2pulse.app.domain.Esports
import com.d2pulse.app.model.EsportsHeroes
import com.d2pulse.app.model.EsportsOverview
import com.d2pulse.app.model.EsportsTeam
import com.d2pulse.app.model.LeagueCard
import com.d2pulse.app.model.LeagueDetail
import com.d2pulse.app.model.LiveGame
import com.d2pulse.app.model.Series
import com.d2pulse.app.model.SeriesGame
import com.d2pulse.app.model.StreamChoice
import com.d2pulse.app.network.HttpException
import com.d2pulse.app.network.OpenDotaClient
import com.d2pulse.app.ui.components.ArcoCard
import com.d2pulse.app.ui.components.ArcoPullRefresh
import com.d2pulse.app.ui.components.ArcoSegmented
import com.d2pulse.app.ui.components.ArcoTag
import com.d2pulse.app.ui.components.Chevron
import com.d2pulse.app.ui.components.EmptyState
import com.d2pulse.app.ui.components.ErrorBox
import com.d2pulse.app.ui.components.ListRow
import com.d2pulse.app.ui.components.PlainImage
import com.d2pulse.app.ui.components.RowDivider
import com.d2pulse.app.ui.components.Skeleton
import com.d2pulse.app.ui.components.SkeletonLine
import com.d2pulse.app.ui.components.StaleBanner
import com.d2pulse.app.ui.components.StaleNotice
import com.d2pulse.app.ui.components.rememberNoticeBoard
import com.d2pulse.app.ui.components.toNotice
import com.d2pulse.app.ui.theme.LocalArco
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val TAB_LIVE = "live"
private const val TAB_RESULTS = "results"
private const val TAB_LEAGUES = "leagues"
private val TAB_KEYS = setOf(TAB_LIVE, TAB_RESULTS, TAB_LEAGUES)

/** 赛事数据加载失败时给用户看的说明：接口返回的错误本来就是中文说明；断网、超时这些统一用 [networkText] */
internal fun esportsFailText(e: Throwable, networkText: String): String =
    if (e is HttpException) e.message ?: networkText else networkText

/** 要找直播的一场对阵或一个赛事：标题和搜索关键词都由队名 / 赛事名得出 */
private data class StreamTarget(val leagueName: String, val teamA: String?, val teamB: String?) {
    /** 对阵，没有队名时用赛事名 */
    val title: String
        get() = if (!teamA.isNullOrEmpty() && !teamB.isNullOrEmpty()) "$teamA vs $teamB" else leagueName.ifBlank { "Dota 2" }

    val keyword: String
        get() = Esports.streamKeyword(leagueName, teamA, teamB)
}

/**
 * 赛事中心：进行中的职业比赛 / 近期赛果 / 近期赛事（参考 MAX+ 的赛事页）。
 * 数据直接来自 OpenDota（/live、/proMatches、/leagues），整理规则和服务端一致（见 Esports）。
 * OpenDota 没有预告赛程，所以只有这三个页签，不编造还没打的赛程。
 * 数据由 D2PulseRoot 加载（发现页的入口也要用），这里只负责显示。
 */
@Composable
fun EsportsScreen(
    overview: EsportsOverview?,
    /** 还没有任何数据可显示时的错误文案；非空时显示失败态 + 重试 */
    loadError: String?,
    notice: StaleNotice?,
    /**
     * 选中的页签（live / results / leagues），由 D2PulseRoot 记着：从赛事详情 / 战报返回后还停在原来的页签。
     * null = 用户还没选过，跟着数据走：有进行中的比赛先看"进行中"，否则看"赛果"。
     */
    pickedTab: String?,
    onTabSelect: (String) -> Unit,
    /**
     * 页面每次出现时调用（从赛事详情 / 战报返回也算）；停在"进行中"页签时每分钟调用一次。
     * 进行中的对局只缓存 60 秒，所以每次最多重新请求这一个接口。
     */
    onReload: () -> Unit,
    /** 下拉刷新 / 提示条上的重试 */
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onOpenLeague: (String) -> Unit,
    onOpenMatch: (String) -> Unit,
    onCopyText: (String) -> Unit,
    onToast: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    // 用户还没点过页签（null）时跟着数据走：有进行中的比赛先看"进行中"，否则看"赛果"
    val tab = pickedTab?.takeIf { it in TAB_KEYS } ?: if (overview == null || overview.live.isNotEmpty()) TAB_LIVE else TAB_RESULTS
    // 展开了各局的系列赛（按 seriesKey 记，同一时间只展开一个）
    var expandedKey by remember { mutableStateOf<String?>(null) }
    var streamTarget by remember { mutableStateOf<StreamTarget?>(null) }
    val listState = rememberLazyListState()

    LaunchedEffect(Unit) { onReload() }

    fun refresh() {
        if (refreshing) return
        refreshing = true
        scope.launch {
            val started = System.currentTimeMillis()
            onRefresh()
            // 转圈至少停留 800ms，避免一闪而过
            delay((800L - (System.currentTimeMillis() - started)).coerceAtLeast(0L))
            refreshing = false
        }
    }

    // 切换页签后回到顶部
    LaunchedEffect(tab) { listState.scrollToItem(0) }

    // 停在"进行中"页签时每分钟更新一次：/live 的缓存刚好 1 分钟，所以每次只会重新请求这一个接口
    val liveCount = overview?.live?.size ?: 0
    LaunchedEffect(tab, liveCount) {
        if (tab != TAB_LIVE || liveCount == 0) return@LaunchedEffect
        while (true) {
            delay(60_000L)
            onReload()
        }
    }

    streamTarget?.let { target ->
        StreamPickerSheet(target, onDismiss = { streamTarget = null }, onCopyText = onCopyText, onToast = onToast)
    }

    ArcoPullRefresh(refreshing = refreshing, onRefresh = ::refresh) {
        val data = overview
        if (data == null) {
            if (loadError != null) ErrorBox(loadError, onRetry = onRetry) else EsportsSkeleton()
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 页面正在显示本地缓存、且刷新失败时的提示
                notice?.let { n -> item { StaleBanner(n, onRetry = ::refresh) } }

                item {
                    ArcoSegmented(
                        options = listOf(
                            TAB_LIVE to if (data.live.isEmpty()) "进行中" else "进行中 ${data.live.size}",
                            TAB_RESULTS to "赛果",
                            TAB_LEAGUES to "赛事"
                        ),
                        selectedKey = tab,
                        onSelect = onTabSelect
                    )
                }

                when (tab) {
                    TAB_LIVE -> if (data.live.isEmpty()) {
                        item {
                            ArcoCard {
                                EmptyState(title = "现在没有进行中的职业比赛", text = "比赛开始后会自动出现在这里") {
                                    OutlinedButton(
                                        onClick = { onTabSelect(TAB_RESULTS) },
                                        shape = RoundedCornerShape(12.dp),
                                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)
                                    ) { Text("看最近的赛果", fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
                                }
                            }
                        }
                    } else {
                        items(data.live, key = { it.matchId }) { game ->
                            LiveCard(game, onWatch = {
                                streamTarget = StreamTarget(game.leagueName, game.teamRadiant.name, game.teamDire.name)
                            })
                        }
                    }

                    TAB_RESULTS -> if (data.series.isEmpty()) {
                        item { ArcoCard { EmptyState(title = "最近没有打完的职业比赛", text = "稍后再来看看") } }
                    } else {
                        items(data.series, key = { it.seriesKey }) { series ->
                            SeriesCard(
                                series = series,
                                expanded = expandedKey == series.seriesKey,
                                onToggle = { expandedKey = if (expandedKey == series.seriesKey) null else series.seriesKey },
                                onOpenMatch = onOpenMatch,
                                onFindStream = { streamTarget = StreamTarget(series.leagueName, series.teamA.name, series.teamB.name) }
                            )
                        }
                    }

                    else -> if (data.leagues.isEmpty()) {
                        item { ArcoCard { EmptyState(title = "最近没有进行中的赛事", text = "有比赛打完后会出现在这里") } }
                    } else {
                        item { LeaguesCard(data.leagues, onOpenLeague) }
                    }
                }
            }
        }
    }
}

/** 加载中：先摆出页签和两张卡的形状 */
@Composable
private fun EsportsSkeleton() {
    val arco = LocalArco.current
    // 本地有缓存时加载瞬间完成，转圈延迟出现，避免一闪而过
    if (!rememberDelayedLoading(loading = true)) return
    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ArcoCard { Skeleton(Modifier.fillMaxWidth().height(36.dp), radius = 12.dp) }
        repeat(2) {
            ArcoCard {
                SkeletonLine(96.dp)
                Spacer(Modifier.height(12.dp))
                Skeleton(Modifier.fillMaxWidth().height(64.dp), radius = 10.dp)
            }
        }
        Text(
            "正在加载赛事…",
            fontSize = 12.sp,
            color = arco.text3,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
        )
    }
}

/** 近期赛事：一张卡里一行一个赛事，点进去看详情 */
@Composable
private fun LeaguesCard(cards: List<LeagueCard>, onOpenLeague: (String) -> Unit) {
    ArcoCard(padding = 0.dp) {
        Column(Modifier.padding(horizontal = 12.dp)) {
            cards.forEachIndexed { index, card ->
                val last = if (card.lastTime > 0L) " · 最近 ${DotaMeta.whenText(card.lastTime, "")}" else ""
                // 只有顶级 / 职业赛事带级别标签
                val tierTag: (@Composable () -> Unit)? = if (card.tierLabel.isBlank()) null else ({ ArcoTag(card.tierLabel, "blue") })
                ListRow(
                    title = card.name,
                    sub = "${card.seriesCount} 个系列赛 · ${card.matchCount} 场$last",
                    onClick = { onOpenLeague(card.leagueId) },
                    trailing = tierTag
                )
                if (index < cards.lastIndex) RowDivider()
            }
        }
    }
}

// ==================== 进行中的比赛 ====================

/** "● 直播中"：红点 + 红字 */
@Composable
private fun LiveBadge() {
    val arco = LocalArco.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(arco.red))
        Text("直播中", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = arco.textRed)
    }
}

/** 一场进行中的职业比赛：赛事、对阵和大比分、这一局的击杀和阵容，底下一个"看直播" */
@Composable
private fun LiveCard(game: LiveGame, onWatch: () -> Unit) {
    val arco = LocalArco.current
    // 大比分是已经打完的局数，当前是第几局
    val gameNo = game.scoreRadiant + game.scoreDire + 1
    ArcoCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LiveBadge()
            Text(
                game.leagueName.ifBlank { "职业比赛" },
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = arco.text2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            if (game.tierLabel.isNotBlank()) ArcoTag(game.tierLabel, "blue")
        }
        Spacer(Modifier.height(10.dp))
        // 对阵下面的小字：第几局 · 游戏内时间 · 赛制
        VsRow(
            left = game.teamRadiant,
            right = game.teamDire,
            scoreLeft = game.scoreRadiant,
            scoreRight = game.scoreDire,
            sub = Esports.liveNote(gameNo, Esports.clockText(game.gameClock), game.bestOf)
        )
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("击杀 ${game.killsRadiant}", fontSize = 12.sp, color = arco.text3)
            Text("${game.spectators} 人观看", fontSize = 12.sp, color = arco.text3)
            Text("击杀 ${game.killsDire}", fontSize = 12.sp, color = arco.text3)
        }
        if (game.heroes.radiant.isNotEmpty() || game.heroes.dire.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            HeroLine(game.heroes)
        }
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = onWatch,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            shape = RoundedCornerShape(12.dp)
        ) {
            Icon(Icons.Rounded.Sensors, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("看直播", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

/**
 * 一行对阵：队名 - 大比分 - 队名（左右镜像），对阵下面单独一行居中的小字 [sub]（第几局 / 赛事和时间）。
 * 中间一栏只放比分、宽度就是比分本身的宽度，剩下的宽度两队各分一半；
 * 队名最多两行，左边靠左、右边靠右；小字只占一行，放不下时结尾省略。
 * 绿 = 天辉（左）、红 = 夜魇（右），和对局战报一致。
 */
@Composable
private fun VsRow(left: EsportsTeam, right: EsportsTeam, scoreLeft: Int, scoreRight: Int, sub: String) {
    val arco = LocalArco.current
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    left.name.ifBlank { "待定" },
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = arco.text1,
                    // 队名比小字重要：放不下就折成两行，不截断
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text("天辉", fontSize = 12.sp, color = arco.text3)
            }
            // 中间只放比分，宽度随内容：不限制最大宽度，多出来的宽度都给两边的队名
            Row(Modifier.padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("$scoreLeft", fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = arco.textGreen)
                Text(":", fontSize = 16.sp, color = arco.text4, modifier = Modifier.padding(horizontal = 4.dp))
                Text("$scoreRight", fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = arco.textRed)
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                Text(
                    right.name.ifBlank { "待定" },
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = arco.text1,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End
                )
                Text("夜魇", fontSize = 12.sp, color = arco.text3)
            }
        }
        if (sub.isNotBlank()) {
            // 第几局 / 赛事 / 时间：整行宽，居中，只占一行
            Text(
                sub,
                fontSize = 12.sp,
                color = arco.text3,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp)
            )
        }
    }
}

/** 进行中比赛的阵容：左边最多 5 格天辉（靠左排），右边最多 5 格夜魇（靠右排），中间隔开 */
@Composable
private fun HeroLine(heroes: EsportsHeroes) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        repeat(5) { i ->
            Box(Modifier.weight(1f)) { heroes.radiant.getOrNull(i)?.let { HeroChip(it) } }
        }
        Spacer(Modifier.width(4.dp))
        val dire = heroes.dire
        repeat(5) { i ->
            Box(Modifier.weight(1f)) { dire.getOrNull(dire.size - 5 + i)?.let { HeroChip(it) } }
        }
    }
}

/** 一格英雄小图（铺满格子）；内置表里没有的英雄（图标地址为空）只显示底色 */
@Composable
private fun HeroChip(heroId: Int) {
    val hero = DotaMeta.getHero(heroId)
    val iconUrl = DotaMeta.heroIconUrl(hero.id)
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(5f / 3f)
            .clip(RoundedCornerShape(4.dp))
            .background(Color(hero.colorHex))
    ) {
        if (iconUrl.isNotBlank()) {
            PlainImage(
                iconUrl,
                hero.name,
                Modifier.fillMaxSize(),
                alignment = Alignment.TopCenter,
                contentScale = ContentScale.Crop
            )
        }
    }
}

// ==================== 系列赛 ====================

/**
 * 一个系列赛：一行对阵 + 大比分，对阵下面一行小字（赛事 · 赛制 · 时间），点一下展开 / 收起各局；
 * 展开后每一局可以点进战报，底下有"找这场直播"。赛事中心和赛事详情页共用。
 */
@Composable
private fun SeriesCard(
    series: Series,
    expanded: Boolean,
    onToggle: () -> Unit,
    onOpenMatch: (String) -> Unit,
    onFindStream: () -> Unit,
    // 赛事详情页里每个系列赛都是同一个赛事：小字里不再重复赛事名
    withLeague: Boolean = true
) {
    val arco = LocalArco.current
    ArcoCard {
        Column(Modifier.fillMaxWidth().clickable(onClick = onToggle)) {
            VsRow(
                left = series.teamA,
                right = series.teamB,
                scoreLeft = series.scoreA,
                scoreRight = series.scoreB,
                sub = Esports.seriesNote(series.leagueName, series.bestOf, DotaMeta.whenText(series.lastTime, ""), withLeague)
            )
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("${series.games.size} 局", fontSize = 12.sp, color = arco.text3)
                Text(
                    if (expanded) "收起" else "查看各局 · 找直播",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (expanded) arco.text3 else arco.blue
                )
            }
        }
        if (expanded) {
            Spacer(Modifier.height(8.dp))
            RowDivider()
            series.games.forEachIndexed { index, game -> GameRow(series, index, game, onOpenMatch) }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = onFindStream,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) { Text("找这场直播", fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
        }
    }
}

/** 系列赛里的一局：第几局、谁赢了、用时和多久以前；点进去看战报 */
@Composable
private fun GameRow(series: Series, index: Int, game: SeriesGame, onOpenMatch: (String) -> Unit) {
    val arco = LocalArco.current
    // winner 是 A / B 时才知道是哪支队赢了（胜者没有队名时为空）
    val winner = when (game.winner) { "A" -> series.teamA; "B" -> series.teamB; else -> null }
    val whenText = listOf(Esports.clockText(game.duration), DotaMeta.whenText(game.startTime, ""))
        .filter { it.isNotBlank() }
        .joinToString(" · ")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { onOpenMatch(game.matchId) }
            .heightIn(min = 48.dp)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // 各局新 → 旧，局号倒着数
        Text("第 ${series.games.size - index} 局", fontSize = 12.sp, color = arco.text3)
        Text(
            winner?.name?.ifBlank { "待定" } ?: "—",
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = arco.text1,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Text(if (winner != null) "胜" else "", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = arco.textGreen)
        Text(whenText, fontSize = 12.sp, color = arco.text3)
        Chevron()
    }
}

// ==================== 赛事详情 ====================

/**
 * 赛事详情：一个赛事的近期系列赛（/proMatches 里的最近几场 + 赛事自己的历史列表），
 * 每个系列赛可以展开看各局、找直播。
 */
@Composable
fun LeagueScreen(
    leagueId: String,
    client: OpenDotaClient,
    onOpenMatch: (String) -> Unit,
    onCopyText: (String) -> Unit,
    onToast: (String) -> Unit
) {
    val arco = LocalArco.current
    val scope = rememberCoroutineScope()
    var detail by remember(leagueId) { mutableStateOf<LeagueDetail?>(null) }
    var loading by remember(leagueId) { mutableStateOf(true) }
    // 没有缓存且加载失败时的错误文案；非空时显示失败态 + 重试
    var loadError by remember(leagueId) { mutableStateOf<String?>(null) }
    // 本地缓存命中时加载瞬间完成，转圈延迟出现，避免一闪而过
    val showLoading = rememberDelayedLoading(loading && detail == null)
    // 这份数据有多新鲜：是否正在显示缓存、刷新是否失败（顶部提示条用）
    val notices = rememberNoticeBoard()
    var refreshing by remember { mutableStateOf(false) }
    var expandedKey by remember { mutableStateOf<String?>(null) }
    var showStream by remember { mutableStateOf(false) }

    fun load(force: Boolean = false) {
        scope.launch {
            loading = true
            loadError = null
            runCatching {
                client.loadLeagueDetail(
                    leagueId,
                    force = force,
                    onRefreshed = { fresh -> detail = fresh },
                    onStatus = { s -> notices.set("league", s.toNotice()) }
                )
            }.onSuccess { detail = it }
                .onFailure { e ->
                    // 页面已经关掉（协程被取消）：什么都不用做
                    if (e is CancellationException) throw e
                    // 没有可显示的数据才进入失败态；已有数据时继续显示（下拉刷新跳过了缓存，失败要让用户知道）
                    if (detail == null) loadError = esportsFailText(e, "赛事数据加载失败，请检查网络")
                    else if (force) onToast(esportsFailText(e, "刷新失败，请检查网络"))
                }
            loading = false
        }
    }

    fun refresh() {
        if (refreshing) return
        refreshing = true
        scope.launch {
            val started = System.currentTimeMillis()
            load(force = true)
            // 转圈至少停留 800ms，避免一闪而过
            delay((800L - (System.currentTimeMillis() - started)).coerceAtLeast(0L))
            refreshing = false
        }
    }

    LaunchedEffect(leagueId) { load() }

    if (showStream) {
        StreamPickerSheet(
            StreamTarget(detail?.league?.name.orEmpty(), null, null),
            onDismiss = { showStream = false },
            onCopyText = onCopyText,
            onToast = onToast
        )
    }

    ArcoPullRefresh(refreshing = refreshing, onRefresh = ::refresh) {
        val data = detail
        if (data == null) {
            loadError?.let { ErrorBox(it, onRetry = { load() }) }
            if (loadError == null && showLoading) LeagueSkeleton()
        } else {
            val lg = data.league
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                notices.overall?.let { n -> item { StaleBanner(n, onRetry = ::refresh) } }

                item {
                    ArcoCard {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                lg.name.ifBlank { "赛事" },
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = arco.text1,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (lg.tierLabel.isNotBlank()) ArcoTag(lg.tierLabel, "blue")
                        }
                        Spacer(Modifier.height(4.dp))
                        val last = if (lg.lastTime > 0L) " · 最近一场 ${DotaMeta.whenText(lg.lastTime, "")}" else ""
                        Text("${lg.seriesCount} 个系列赛 · ${lg.matchCount} 场$last", fontSize = 12.sp, color = arco.text3)
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = { showStream = true },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Rounded.Sensors, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("找直播", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                if (data.series.isEmpty()) {
                    item { ArcoCard { EmptyState(title = "这个赛事还没有打完的比赛", text = "稍后再来看看") } }
                } else {
                    items(data.series, key = { it.seriesKey }) { series ->
                        SeriesCard(
                            series = series,
                            expanded = expandedKey == series.seriesKey,
                            onToggle = { expandedKey = if (expandedKey == series.seriesKey) null else series.seriesKey },
                            onOpenMatch = onOpenMatch,
                            onFindStream = { showStream = true },
                            // 这一页的系列赛都属于页头上的这个赛事，对阵下面不再重复赛事名
                            withLeague = false
                        )
                    }
                }
            }
        }
    }
}

/** 加载中：先摆出头部卡和两个系列赛的形状 */
@Composable
private fun LeagueSkeleton() {
    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ArcoCard {
            SkeletonLine(160.dp, height = 18.dp)
            Spacer(Modifier.height(10.dp))
            SkeletonLine(200.dp)
            Spacer(Modifier.height(14.dp))
            Skeleton(Modifier.fillMaxWidth().height(48.dp), radius = 12.dp)
        }
        repeat(2) {
            ArcoCard {
                SkeletonLine(96.dp)
                Spacer(Modifier.height(10.dp))
                Skeleton(Modifier.fillMaxWidth().height(56.dp), radius = 10.dp)
            }
        }
        Text(
            "正在加载赛事…",
            fontSize = 12.sp,
            color = LocalArco.current.text3,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
        )
    }
}

// ==================== 看直播 ====================

/**
 * 看直播：列出国内外主要的直播平台，点一个跳到它的搜索结果 / Dota 2 直播分区；
 * 关键词也可以复制下来自己去别的 App 搜。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StreamPickerSheet(
    target: StreamTarget,
    onDismiss: () -> Unit,
    onCopyText: (String) -> Unit,
    onToast: (String) -> Unit
) {
    val arco = LocalArco.current
    val context = LocalContext.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = arco.card,
        contentColor = arco.text1,
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 24.dp)) {
            Text("看直播", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = arco.text1)
            Spacer(Modifier.height(4.dp))
            Text(
                target.title,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = arco.text2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                "跳到各平台的搜索结果或 Dota 2 直播分区，选一个在播的直播间",
                fontSize = 12.sp,
                color = arco.text3,
                lineHeight = 18.sp
            )
            Spacer(Modifier.height(12.dp))
            // 两列平台按钮
            Esports.streamChoices(target.leagueName, target.teamA, target.teamB).chunked(2).forEach { rowChoices ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    rowChoices.forEach { choice ->
                        Box(Modifier.weight(1f)) { PlatformButton(choice) { openStream(context, choice.url, onToast) } }
                    }
                    if (rowChoices.size < 2) Spacer(Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
            }
            Spacer(Modifier.height(4.dp))
            OutlinedButton(
                onClick = { onCopyText(target.keyword) },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) { Text("复制搜索关键词", fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
        }
    }
}

/** 一个直播平台：名称 + 国内 / 国外 */
@Composable
private fun PlatformButton(choice: StreamChoice, onClick: () -> Unit) {
    val arco = LocalArco.current
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(1.dp, arco.borderStrong, shape)
            .heightIn(min = 52.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(choice.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = arco.text1, maxLines = 1)
        Text(choice.region, fontSize = 12.sp, color = arco.text3)
    }
}

/** 用浏览器（或已装的 App）打开直播平台；一个能打开链接的应用都没有时提示一下 */
private fun openStream(context: Context, url: String, onToast: (String) -> Unit) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        .onFailure { onToast("没有可以打开链接的应用") }
}
