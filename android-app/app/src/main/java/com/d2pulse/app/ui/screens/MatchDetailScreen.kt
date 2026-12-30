package com.d2pulse.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import com.d2pulse.app.domain.DotaMeta
import com.d2pulse.app.domain.ItemInfo
import com.d2pulse.app.domain.ProSceneBuilder
import com.d2pulse.app.model.AiResultEntry
import com.d2pulse.app.model.DraftEntry
import com.d2pulse.app.model.LocalStoreData
import com.d2pulse.app.model.MatchDetail
import com.d2pulse.app.model.MatchPlayerDetail
import com.d2pulse.app.model.PeerStatItem
import com.d2pulse.app.network.AiClient
import com.d2pulse.app.network.OpenDotaClient
import com.d2pulse.app.ui.components.*
import com.d2pulse.app.ui.theme.LocalArco
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 一条数据条：名称、数值、占本场最大值的比例、颜色 */
private class Stat(val label: String, val value: String, val fraction: Float, val color: Color)

/** 横条的刻度：各项数据在本场 10 人里的最大值（最大的人横条拉满） */
private class MatchScale(players: List<MatchPlayerDetail>) {
    val damage = players.maxOfOrNull { it.heroDamage }?.coerceAtLeast(1) ?: 1
    val net = players.maxOfOrNull { it.netWorth }?.coerceAtLeast(1) ?: 1
    val tower = players.maxOfOrNull { it.towerDamage }?.coerceAtLeast(1) ?: 1
    val healing = players.maxOfOrNull { it.heroHealing }?.coerceAtLeast(1) ?: 1
    val gpm = players.maxOfOrNull { it.gpm }?.coerceAtLeast(1) ?: 1
    val xpm = players.maxOfOrNull { it.xpm }?.coerceAtLeast(1) ?: 1
    val lastHits = players.maxOfOrNull { it.lastHits }?.coerceAtLeast(1) ?: 1
    val wards = players.maxOfOrNull { it.obsPlaced + it.senPlaced }?.coerceAtLeast(1) ?: 1
    val taken = players.mapNotNull { it.damageTaken }.maxOrNull()?.coerceAtLeast(1) ?: 1
}

/** 某项数据占本场最大值的比例（0~1） */
private fun ratio(v: Int, max: Int): Float = v.coerceAtLeast(0).toFloat() / max.toFloat()

private fun fmtK(v: Int): String = "${DotaMeta.fmt1(v / 1000.0)}k"

/** 同英雄对比：OpenDota 的百分位换算成"前 x%"（见 BenchSentence） */
private fun benchmarkParts(bench: Map<String, Int>): List<Pair<String, Int>> {
    val labels = listOf("gold_per_min" to "经济", "hero_damage_per_min" to "输出", "last_hits_per_min" to "补刀", "xp_per_min" to "经验")
    return labels.mapNotNull { (key, label) -> bench[key]?.let { label to ProSceneBuilder.topPct(it) } }
}

private fun badgeTone(b: String): String = when (b) {
    "MVP" -> "orange"
    "魂" -> "purple"
    "输出王" -> "red"
    "承伤王" -> "green"
    else -> "blue"
}

@Composable
fun MatchDetailScreenV2(
    matchId: String,
    localData: LocalStoreData,
    client: OpenDotaClient,
    aiClient: AiClient,
    primaryPeers: List<PeerStatItem> = emptyList(),
    onOpenPlayer: (String) -> Unit,
    onOpenHero: (Int) -> Unit = {},
    onOpenItem: (Int) -> Unit = {},
    onOpenAiSettings: () -> Unit,
    onCopyText: (String) -> Unit,
    onToast: (String) -> Unit,
    aiRecall: (String) -> AiResultEntry? = { null },
    aiRemember: (String, String, String) -> Unit = { _, _, _ -> }
) {
    val arco = LocalArco.current
    val scope = rememberCoroutineScope()
    var detail by remember { mutableStateOf<MatchDetail?>(null) }
    var loading by remember { mutableStateOf(true) }
    // 没有缓存且加载失败时的错误文案；非空时页面显示失败态 + 重试，而不是一直转圈
    var loadError by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    // 刷新失败、页面还在显示旧数据时的提示（顶部提示条用）
    val notices = rememberNoticeBoard()
    // 本地缓存命中时加载瞬间完成，转圈延迟出现，避免一闪而过
    val showLoading = rememberDelayedLoading(loading || detail == null)
    var viewTab by remember { mutableStateOf("overview") } // overview | combat | economy

    // AI 复盘按对局保存在本机：再次打开同一场时直接显示上次的结果，想重来点"重新复盘"
    val aiKey = "match:$matchId"
    val savedAnalysis = remember(aiKey) { aiRecall(aiKey) }
    var aiResult by remember(aiKey) { mutableStateOf(savedAnalysis?.text) }
    var aiLoading by remember { mutableStateOf(false) }
    var aiError by remember { mutableStateOf<String?>(null) }
    val aiProfile = localData.settings.currentAiProfile()

    fun load(force: Boolean) {
        scope.launch {
            if (detail == null) loading = true
            loadError = null
            runCatching {
                detail = client.loadMatchDetail(
                    matchId,
                    force = force,
                    onRefreshed = { fresh -> if (fresh.matchId == matchId) detail = fresh },
                    onStatus = { s -> notices.set("match", s.toNotice()) }
                )
            }.onFailure { e ->
                // 没有可显示的数据才进入失败态；已有数据时继续显示
                if (detail == null) loadError = e.message ?: "对局加载失败" else onToast(e.message ?: "刷新失败")
            }
            loading = false
        }
    }

    // 下拉刷新 / 提示条上的重试：跳过本地缓存重新向 OpenDota 拉取
    fun refreshAll() {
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

    LaunchedEffect(matchId) { load(force = false) }

    if (detail == null) {
        val err = loadError
        if (err != null) {
            ArcoPullRefresh(refreshing = refreshing, onRefresh = ::refreshAll) {
                ErrorBox(err, onRetry = { load(force = true) })
            }
            return
        }
        if (showLoading) {
            // 加载中：先摆出比分卡和选手行的形状
            Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ArcoCard {
                    SkeletonLine(80.dp, height = 16.dp)
                    Spacer(Modifier.height(20.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        SkeletonLine(72.dp, height = 40.dp)
                        SkeletonLine(72.dp, height = 40.dp)
                    }
                    Spacer(Modifier.height(20.dp))
                    Skeleton(Modifier.fillMaxWidth().height(10.dp))
                }
                repeat(3) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Skeleton(Modifier.size(width = 56.dp, height = 32.dp), radius = 8.dp)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            SkeletonLine(110.dp)
                            Spacer(Modifier.height(6.dp))
                            SkeletonLine(190.dp)
                        }
                    }
                }
            }
        }
        return
    }

    val d = detail ?: return
    val scale = MatchScale(d.radiant + d.dire)

    ArcoPullRefresh(refreshing = refreshing, onRefresh = ::refreshAll) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        notices.overall?.let { n -> item { StaleBanner(n, onRetry = ::refreshAll) } }

        // 比分：一行五格左右镜像——队名和胜负标在外侧，两个数字各占等宽一格居中，时长在正中
        item {
            ArcoCard {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ArcoTag(d.mode, "gray")
                        // "xx前"按当前时间现算，数据来自缓存时也不会显示过期的文字
                        ArcoTag(DotaMeta.whenText(d.startTime, d.ago), "gray")
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        ScoreSide("天辉", d.radiantWin, Modifier.weight(1f), tagOnTheRight = false)
                        Text(
                            d.radiantScore.toString(),
                            fontSize = 32.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = arco.textGreen,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                            modifier = Modifier.weight(1.2f)
                        )
                        Text(
                            d.duration,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = arco.text3,
                            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(arco.fill2)
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                        Text(
                            d.direScore.toString(),
                            fontSize = 32.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = arco.textRed,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                            modifier = Modifier.weight(1.2f)
                        )
                        ScoreSide("夜魇", !d.radiantWin, Modifier.weight(1f), tagOnTheRight = true)
                    }
                    Spacer(Modifier.height(14.dp))
                    HorizontalDivider(color = arco.border)
                    Spacer(Modifier.height(10.dp))
                    TeamCompareStrip("经济", d.radiantNetWorth, d.direNetWorth)
                    Spacer(Modifier.height(8.dp))
                    TeamCompareStrip("英雄伤害", d.radiantHeroDamage, d.direHeroDamage)
                    Spacer(Modifier.height(8.dp))
                    TeamCompareStrip("建筑伤害", d.radiantTowerDamage, d.direTowerDamage)
                    Text(
                        "对局编号 ${d.matchId}",
                        fontSize = 12.sp,
                        color = arco.text3,
                        modifier = Modifier
                            .clickable { onCopyText(d.matchId) }
                            .padding(vertical = 6.dp)
                    )
                }
            }
        }

        // BP 阵容：每队 5 列，先摆选用的英雄，禁用的接在后面（变灰并划一道斜线）
        if (d.draft.isNotEmpty()) {
            item {
                ArcoCard {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                        Text("BP 阵容", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = arco.text1, modifier = Modifier.weight(1f))
                        Text("上排选用 · 下排禁用", fontSize = 12.sp, color = arco.text3)
                    }
                    Spacer(Modifier.height(10.dp))
                    DraftRow("天辉", d.draft.filter { it.radiant }, arco.textGreen)
                    Spacer(Modifier.height(8.dp))
                    DraftRow("夜魇", d.draft.filter { !it.radiant }, arco.textRed)
                }
            }
        }

        // AI 复盘：没配置密钥时不显示空卡（入口在"我的"里）
        if (aiProfile.apiKey.isNotBlank()) {
            item {
                AiAnalysisCard(
                    title = "AI 复盘",
                    buttonText = "复盘本局",
                    modelBadge = aiProfile.model,
                    result = aiResult,
                    loading = aiLoading,
                    error = aiError,
                    hasApiKey = true,
                    onAnalyze = {
                        scope.launch {
                            aiLoading = true
                            aiError = null
                            runCatching { aiClient.analyzeMatch(aiProfile, d) }
                                .onSuccess {
                                    aiResult = it
                                    aiRemember(aiKey, it, aiProfile.model)
                                }
                                .onFailure { aiError = it.message ?: "AI 复盘失败" }
                            aiLoading = false
                        }
                    },
                    onOpenSettings = onOpenAiSettings,
                    onCopy = onCopyText,
                    rerunLabel = "重新复盘"
                )
            }
        }

        // 数据维度切换
        item {
            ArcoSegmented(
                options = listOf("overview" to "出装", "combat" to "输出", "economy" to "经济"),
                selectedKey = viewTab,
                onSelect = { viewTab = it }
            )
        }

        item {
            TeamDetailCardV2(
                title = "天辉",
                isWinner = d.radiantWin,
                isRadiant = true,
                players = d.radiant,
                viewTab = viewTab,
                scale = scale,
                localData = localData,
                primaryPeers = primaryPeers,
                onOpenPlayer = onOpenPlayer,
                onOpenHero = onOpenHero,
                onOpenItem = onOpenItem,
                onToast = onToast
            )
        }

        item {
            TeamDetailCardV2(
                title = "夜魇",
                isWinner = !d.radiantWin,
                isRadiant = false,
                players = d.dire,
                viewTab = viewTab,
                scale = scale,
                localData = localData,
                primaryPeers = primaryPeers,
                onOpenPlayer = onOpenPlayer,
                onOpenHero = onOpenHero,
                onOpenItem = onOpenItem,
                onToast = onToast
            )
        }
    }
    }
}

/** 比分的一侧：队名和"胜 / 负"标。左队把标放在右边、右队放在左边，两边正好镜像 */
@Composable
private fun ScoreSide(name: String, won: Boolean, modifier: Modifier = Modifier, tagOnTheRight: Boolean) {
    val arco = LocalArco.current
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (tagOnTheRight) Arrangement.End else Arrangement.Start
    ) {
        if (!tagOnTheRight) ArcoTag(if (won) "胜" else "负", if (won) "green" else "red")
        Spacer(Modifier.width(6.dp))
        Text(name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = arco.text2)
        if (tagOnTheRight) {
            Spacer(Modifier.width(6.dp))
            ArcoTag(if (won) "胜" else "负", if (won) "green" else "red")
        }
    }
}

@Composable
private fun TeamCompareStrip(label: String, rad: Int, dire: Int) {
    val arco = LocalArco.current
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("${DotaMeta.fmt1(rad / 1000.0)}k", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = arco.textGreen)
            Text(label, fontSize = 12.sp, color = arco.text3)
            Text("${DotaMeta.fmt1(dire / 1000.0)}k", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = arco.textRed)
        }
        Spacer(Modifier.height(4.dp))
        SplitWinBar(rad, dire)
    }
}

/** BP 里一方的英雄：选用的在前、禁用的在后，每行 5 格对齐 */
@Composable
private fun DraftRow(side: String, entries: List<DraftEntry>, color: Color) {
    if (entries.isEmpty()) return
    val ordered = entries.sortedWith(compareByDescending<DraftEntry> { it.isPick }.thenBy { it.order })
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(side, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = color, modifier = Modifier.width(30.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            ordered.chunked(5).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    row.forEach { DraftTile(it, Modifier.weight(1f)) }
                    repeat(5 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** 英雄图还没加载出来或加载失败时的占位：英雄缩写 */
@Composable
private fun DraftFallback(entry: DraftEntry) {
    Text(entry.heroShort, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
}

/** BP 里的一格：16:9 的英雄图；禁用的变灰并划一道斜线 */
@Composable
private fun DraftTile(entry: DraftEntry, modifier: Modifier = Modifier) {
    val arco = LocalArco.current
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier = modifier
            .aspectRatio(16f / 9f)
            .clip(shape)
            .background(arco.fill2)
            .then(if (entry.isPick) Modifier else Modifier.border(1.dp, arco.border, shape)),
        contentAlignment = Alignment.Center
    ) {
        if (entry.heroIconUrl.isNotBlank()) {
            SubcomposeAsyncImage(
                model = entry.heroIconUrl,
                contentDescription = entry.heroName,
                contentScale = ContentScale.Crop,
                alignment = Alignment.TopCenter,
                colorFilter = if (entry.isPick) null else ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }),
                loading = { DraftFallback(entry) },
                error = { DraftFallback(entry) },
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (entry.isPick) Modifier else Modifier.alpha(0.55f))
            )
        } else {
            Text(entry.heroShort, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
        if (!entry.isPick) {
            Canvas(Modifier.fillMaxSize()) {
                drawLine(
                    color = Color.White.copy(alpha = 0.85f),
                    start = Offset(0f, 0f),
                    end = Offset(size.width, size.height),
                    strokeWidth = 2.dp.toPx()
                )
            }
        }
    }
}

/** 玩家名字旁的关系标记：避坑 / 好友 / 关注，以及和我的主号同队过多少场 */
@Composable
private fun RelationTags(accountId: String?, localData: LocalStoreData, primaryPeers: List<PeerStatItem>) {
    if (accountId == null) return
    val tags = ArrayList<Pair<String, String>>()
    if (localData.relations.any { it.accountId == accountId && it.type == "BLACKLIST" }) tags.add("避坑" to "red")
    if (localData.relations.any { it.accountId == accountId && it.type == "FRIEND" }) tags.add("好友" to "green")
    if (localData.relations.any { it.accountId == accountId && it.type == "FOLLOW" }) tags.add("关注" to "purple")
    val peer = primaryPeers.find { it.accountId == accountId }
    if (peer != null && peer.withGames > 0) tags.add("与我同队 ${peer.withGames} 场" to "blue")
    if (tags.isEmpty()) return
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        tags.forEach { (text, tone) -> ArcoTag(text, tone) }
    }
}

/** 两列的数据条 */
@Composable
private fun StatGrid(stats: List<Stat>) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        stats.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { s -> StatBar(s.label, s.value, s.fraction, s.color, Modifier.weight(1f)) }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** "输出"页签的数据条。OpenDota 对新对局不再提供承伤数据：没有就不显示这一项。颜色统一用队伍色 */
private fun combatStats(p: MatchPlayerDetail, scale: MatchScale, teamColor: Color): List<Stat> = listOfNotNull(
    Stat("英雄伤害", fmtK(p.heroDamage), ratio(p.heroDamage, scale.damage), teamColor),
    Stat("建筑伤害", fmtK(p.towerDamage), ratio(p.towerDamage, scale.tower), teamColor),
    Stat("治疗队友", fmtK(p.heroHealing), ratio(p.heroHealing, scale.healing), teamColor),
    Stat("真假眼", "${p.senPlaced} / ${p.obsPlaced}", ratio(p.obsPlaced + p.senPlaced, scale.wards), teamColor),
    p.damageTaken?.let { Stat("承受伤害", fmtK(it), ratio(it, scale.taken), teamColor) }
)

/** "经济"页签的数据条 */
private fun economyStats(p: MatchPlayerDetail, scale: MatchScale, teamColor: Color): List<Stat> = listOf(
    Stat("总经济", fmtK(p.netWorth), ratio(p.netWorth, scale.net), teamColor),
    Stat("每分钟经济", "${p.gpm}", ratio(p.gpm, scale.gpm), teamColor),
    Stat("每分钟经验", "${p.xpm}", ratio(p.xpm, scale.xpm), teamColor),
    Stat("正补 / 反补", "${p.lastHits} / ${p.denies}", ratio(p.lastHits, scale.lastHits), teamColor)
)

/** 评分的颜色：按档位（和服务端 ratingTier 的五档一致） */
@Composable
private fun ratingColor(tier: String): Color {
    val arco = LocalArco.current
    return when (tier) {
        "red" -> arco.textRed
        "orange" -> arco.textOrange
        "green" -> arco.textGreen
        "gold" -> arco.goldText
        // normal
        else -> arco.text2
    }
}

/** 点一下评分时弹出的说明 */
@Composable
private fun RatingHelpDialog(onDismiss: () -> Unit) {
    val arco = LocalArco.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("评分怎么算的", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
        text = {
            Text(
                "以同英雄玩家的数据百分位为主（经济、经验、击杀、助攻、补刀、输出、推塔），再加上 KDA 和胜负综合得出，满分 9.9。没有百分位数据的对局只看 KDA 和参战率。",
                fontSize = 13.sp,
                lineHeight = 20.sp,
                color = arco.text2
            )
        },
        confirmButton = { Button(onClick = onDismiss) { Text("知道了") } }
    )
}

/**
 * 一位玩家的头部：英雄、名字和标记、段位 / 等级 / 关系、KDA 和这一局的评分。
 * [win] 是这名玩家所在的队伍这一局是否赢了（评分里用到）。点英雄图 / 英雄名打开英雄资料（整块的其它部分进入玩家主页）。
 */
@Composable
private fun PlayerHeader(
    p: MatchPlayerDetail,
    localData: LocalStoreData,
    primaryPeers: List<PeerStatItem>,
    win: Boolean,
    onOpenHero: (Int) -> Unit
) {
    val arco = LocalArco.current
    // 这一局的评分现算，不写进 MatchPlayerDetail（它会被缓存）。刷新后同一个位置的数据可能变（例如刚结束的对局补上了百分位），
    // 所以按整份数据记，而不是只按位置记
    val rating = remember(p, win) {
        DotaMeta.ratePerformance(p.kills, p.deaths, p.assists, p.benchmarks, p.killParticipation, win)
    }
    var showRatingHelp by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.clip(RoundedCornerShape(8.dp)).clickable { onOpenHero(p.heroId) }) {
                HeroTile(p.heroShort, p.heroColorHex, p.heroIconUrl)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        p.name,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (p.isPublic) arco.text1 else arco.text3,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (!p.isPublic) ArcoTag("匿名", "gray")
                    p.badges.forEach { b -> ArcoTag(b, badgeTone(b)) }
                }
                // 英雄名、段位徽章 + 段位、等级、开黑分组、与我的关系：看战报时一眼认出熟人。
                // 这一行比原来长了：窄屏上带着开黑 / 关系标签放不下时，这段文字让位（末尾省略），标签照常显示
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.weight(1f, fill = false)
                    ) {
                        Text(
                            p.heroName,
                            fontSize = 12.sp,
                            color = arco.text3,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .clickable { onOpenHero(p.heroId) }
                                .padding(vertical = 2.dp)
                        )
                        Text("·", fontSize = 12.sp, color = arco.text4)
                        if (p.rankShort.isNotBlank()) {
                            // 小徽章（14dp）+ 段位文字；未定级（rankTier < 10）时 rankShort 为空，不画
                            RankMedalRow(p.rankTier, null, p.rankShort, size = 14.dp)
                            Text("·", fontSize = 12.sp, color = arco.text4)
                        }
                        Text("Lv.${p.level}", fontSize = 12.sp, color = arco.text3, maxLines = 1)
                    }
                    if (p.partySize > 1) ArcoTag("开黑 ${p.partySize}", "orange")
                    RelationTags(p.accountId, localData, primaryPeers)
                }
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                "${p.kills} / ${p.deaths} / ${p.assists}",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = arco.text1,
                maxLines = 1,
                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
            )
            // 这一局的评分和"评分"两个字按基线对齐。整行可点：点开是怎么算的说明，不会连带触发外层的整块（进入玩家主页）。
            // 右边还是两行（上面 KDA、下面评分）。评分和 KDA 同样字号，这一行比原来 12sp 的等级高出 3dp 左右，
            // 但仍矮于左边的名字块（两行文字加间距），头部的高度和原来一样由名字块决定
            Row(
                modifier = Modifier.clickable(onClickLabel = "评分怎么算的") { showRatingHelp = true },
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = rating?.let { DotaMeta.fmt1(it.rating) } ?: "--",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (rating != null) ratingColor(rating.tier) else arco.text4,
                    maxLines = 1,
                    modifier = Modifier.alignByBaseline()
                )
                Text(
                    text = "评分",
                    fontSize = 11.sp,
                    color = arco.text3,
                    maxLines = 1,
                    modifier = Modifier.alignByBaseline()
                )
            }
        }
    }
    if (showRatingHelp) {
        RatingHelpDialog(onDismiss = { showRatingHelp = false })
    }
}

@Composable
private fun TeamDetailCardV2(
    title: String,
    isWinner: Boolean,
    isRadiant: Boolean,
    players: List<MatchPlayerDetail>,
    viewTab: String,
    scale: MatchScale,
    localData: LocalStoreData,
    primaryPeers: List<PeerStatItem>,
    onOpenPlayer: (String) -> Unit,
    onOpenHero: (Int) -> Unit,
    onOpenItem: (Int) -> Unit,
    onToast: (String) -> Unit
) {
    val arco = LocalArco.current
    val teamColor = if (isRadiant) arco.green else arco.red
    ArcoCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(teamColor))
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = if (isRadiant) arco.textGreen else arco.textRed)
            }
            Text(if (isWinner) "胜利" else "失败", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = arco.text3)
        }
        Spacer(Modifier.height(8.dp))
        players.forEach { p ->
            // 整块可以点：公开玩家进入主页
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        if (p.isPublic && p.accountId != null) onOpenPlayer(p.accountId)
                        else onToast("该玩家未公开比赛数据")
                    }
                    .padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                PlayerHeader(p, localData, primaryPeers, win = isWinner, onOpenHero = onOpenHero)

                // 数据都用横条 / 一句话表示，不写成行的文字
                when (viewTab) {
                    "overview" -> {
                        // 点装备图标打开物品资料（内置表里没有的装备 — 通常是新版本刚加入的 — 没有资料页，提示一下）
                        ItemBuildRow(
                            items = p.items, backpack = p.backpack, neutral = p.neutralItem,
                            onItemTap = { item -> if (ItemInfo.items.containsKey(item.id)) onOpenItem(item.id) else onToast("这件物品暂时没有资料") }
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            StatBar("输出", fmtK(p.heroDamage), ratio(p.heroDamage, scale.damage), teamColor, Modifier.weight(1f))
                            StatBar("经济", fmtK(p.netWorth), ratio(p.netWorth, scale.net), teamColor, Modifier.weight(1f))
                            StatBar("参战", DotaMeta.fmtPct(p.killParticipation), (p.killParticipation / 100.0).toFloat(), teamColor, Modifier.weight(1f))
                        }
                        val bench = benchmarkParts(p.benchmarks)
                        if (bench.isNotEmpty()) {
                            BenchSentence(bench)
                        }
                    }

                    "combat" -> StatGrid(combatStats(p, scale, teamColor))

                    else -> StatGrid(economyStats(p, scale, teamColor))
                }
            }
            if (p !== players.last()) HorizontalDivider(color = arco.border, thickness = 0.5.dp)
        }
    }
}
