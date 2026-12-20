package com.d2pulse.app.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.d2pulse.app.domain.DotaMeta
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

/** 同英雄玩家里的数据百分位（OpenDota benchmarks） */
private fun benchmarkParts(bench: Map<String, Int>): List<Pair<String, Int>> {
    val labels = listOf("gold_per_min" to "GPM", "hero_damage_per_min" to "输出", "last_hits_per_min" to "补刀", "xp_per_min" to "XPM")
    return labels.mapNotNull { (key, label) -> bench[key]?.let { label to it } }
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
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
            }
        }
        return
    }

    val d = detail ?: return
    val scale = MatchScale(d.radiant + d.dire)

    ArcoPullRefresh(refreshing = refreshing, onRefresh = ::refreshAll) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        notices.overall?.let { n -> item { StaleBanner(n, onRetry = ::refreshAll) } }

        // 比分 + 双方总量对比
        item {
            ArcoCard {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ArcoTag(d.mode, "gray")
                        // "xx前"按当前时间现算，数据来自缓存时也不会显示过期的文字
                        ArcoTag(DotaMeta.whenText(d.startTime, d.ago), "gray")
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (d.radiantWin) "天辉胜利" else "夜魇胜利",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (d.radiantWin) arco.green else arco.red
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(d.radiantScore.toString(), fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = arco.green)
                        Text(d.duration, fontSize = 13.sp, color = arco.text3)
                        Text(d.direScore.toString(), fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = arco.red)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Match ID ${d.matchId}",
                        fontSize = 11.sp,
                        color = arco.text3,
                        modifier = Modifier.clickable { onCopyText(d.matchId) }
                    )

                    Spacer(Modifier.height(10.dp))
                    TeamCompareStrip("经济", d.radiantNetWorth, d.direNetWorth)
                    Spacer(Modifier.height(6.dp))
                    TeamCompareStrip("伤害", d.radiantHeroDamage, d.direHeroDamage)
                    Spacer(Modifier.height(6.dp))
                    TeamCompareStrip("推塔", d.radiantTowerDamage, d.direTowerDamage)
                }
            }
        }

        // BP 阵容：双方的选人与禁用（灰色带 ✕ 的是禁用）
        if (d.draft.isNotEmpty()) {
            item {
                ArcoCard {
                    Text("BP 阵容", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = arco.text1)
                    Spacer(Modifier.height(8.dp))
                    DraftRow("天辉", d.draft.filter { it.radiant }, if (d.radiantWin) arco.green else arco.red)
                    Spacer(Modifier.height(6.dp))
                    DraftRow("夜魇", d.draft.filter { !it.radiant }, if (d.radiantWin) arco.red else arco.green)
                }
            }
        }

        // AI 复盘
        item {
            AiAnalysisCard(
                title = "AI 复盘",
                buttonText = "复盘本局",
                modelBadge = aiProfile.model,
                result = aiResult,
                loading = aiLoading,
                error = aiError,
                hasApiKey = aiProfile.apiKey.isNotBlank(),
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

        // 数据维度切换
        item {
            ArcoCard(padding = 8.dp) {
                ArcoSegmented(
                    options = listOf("overview" to "出装", "combat" to "输出", "economy" to "经济"),
                    selectedKey = viewTab,
                    onSelect = { viewTab = it }
                )
            }
        }

        item {
            TeamDetailCardV2(
                title = "天辉方 Radiant",
                isWinner = d.radiantWin,
                isRadiant = true,
                players = d.radiant,
                viewTab = viewTab,
                scale = scale,
                localData = localData,
                primaryPeers = primaryPeers,
                onOpenPlayer = onOpenPlayer,
                onToast = onToast
            )
        }

        item {
            TeamDetailCardV2(
                title = "夜魇方 Dire",
                isWinner = !d.radiantWin,
                isRadiant = false,
                players = d.dire,
                viewTab = viewTab,
                scale = scale,
                localData = localData,
                primaryPeers = primaryPeers,
                onOpenPlayer = onOpenPlayer,
                onToast = onToast
            )
        }
    }
    }
}

@Composable
private fun TeamCompareStrip(label: String, rad: Int, dire: Int) {
    val arco = LocalArco.current
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("${DotaMeta.fmt1(rad / 1000.0)}k", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = arco.green)
            Text(label, fontSize = 10.sp, color = arco.text3)
            Text("${DotaMeta.fmt1(dire / 1000.0)}k", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = arco.red)
        }
        Spacer(Modifier.height(3.dp))
        SplitWinBar(rad, dire)
    }
}

/** BP 里一方的英雄：选人一排，禁用一排（灰色 + 红色 ✕） */
@Composable
private fun DraftRow(side: String, entries: List<DraftEntry>, color: Color) {
    if (entries.isEmpty()) return
    val arco = LocalArco.current
    val picks = entries.filter { it.isPick }
    val bans = entries.filter { !it.isPick }
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(side, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = color, modifier = Modifier.width(30.dp).padding(top = 5.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
            if (picks.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    picks.forEach { HeroTile(it.heroShort, it.heroColorHex, it.heroIconUrl) }
                }
            }
            if (bans.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    bans.forEach { entry ->
                        Box {
                            HeroTile(entry.heroShort, entry.heroColorHex, entry.heroIconUrl, Modifier.alpha(0.4f))
                            Text(
                                "✕",
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .clip(CircleShape)
                                    .background(arco.red)
                                    .padding(horizontal = 3.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 玩家名字旁的关系标记：黑名单 / 好友 / 关注，以及和我的主号同队过多少场 */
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

/** "输出"页签的数据条。OpenDota 对新对局不再提供承伤数据：没有就不显示这一项 */
@Composable
private fun combatStats(p: MatchPlayerDetail, scale: MatchScale): List<Stat> {
    val arco = LocalArco.current
    val stats = ArrayList<Stat>()
    stats.add(Stat("伤害输出", fmtK(p.heroDamage), ratio(p.heroDamage, scale.damage), arco.red))
    stats.add(Stat("推塔", fmtK(p.towerDamage), ratio(p.towerDamage, scale.tower), arco.green))
    stats.add(Stat("治疗", fmtK(p.heroHealing), ratio(p.heroHealing, scale.healing), arco.green))
    stats.add(Stat("真假眼", "${p.senPlaced}/${p.obsPlaced}", ratio(p.obsPlaced + p.senPlaced, scale.wards), arco.purple))
    p.damageTaken?.let { stats.add(Stat("承受伤害", fmtK(it), ratio(it, scale.taken), arco.orange)) }
    return stats
}

/** "经济"页签的数据条 */
@Composable
private fun economyStats(p: MatchPlayerDetail, scale: MatchScale): List<Stat> {
    val arco = LocalArco.current
    return listOf(
        Stat("经济", fmtK(p.netWorth), ratio(p.netWorth, scale.net), arco.orange),
        Stat("GPM", "${p.gpm}", ratio(p.gpm, scale.gpm), arco.orange),
        Stat("XPM", "${p.xpm}", ratio(p.xpm, scale.xpm), arco.blue),
        Stat("正反补", "${p.lastHits}/${p.denies}", ratio(p.lastHits, scale.lastHits), arco.text2)
    )
}

/** 一位玩家的头部：英雄、名字和标记、段位和关系、KDA */
@Composable
private fun PlayerHeader(p: MatchPlayerDetail, localData: LocalStoreData, primaryPeers: List<PeerStatItem>) {
    val arco = LocalArco.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            HeroTile(p.heroShort, p.heroColorHex, p.heroIconUrl)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        p.name,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (p.isPublic) arco.text1 else arco.text3,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (!p.isPublic) ArcoTag("匿名", "gray")
                    p.badges.forEach { b -> ArcoTag(b, badgeTone(b)) }
                }
                // 段位、开黑分组、与我的关系：看战报时一眼认出熟人
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (p.rankShort.isNotBlank()) ArcoTag(p.rankShort, "gray")
                    if (p.partySize > 1) ArcoTag("开黑 ${p.partySize}", "orange")
                    RelationTags(p.accountId, localData, primaryPeers)
                }
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text("${p.kills}/${p.deaths}/${p.assists}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = arco.text1)
            Text("Lv.${p.level}", fontSize = 10.sp, color = arco.text3)
        }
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
    onToast: (String) -> Unit
) {
    val arco = LocalArco.current
    ArcoCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(if (isRadiant) arco.greenBg else arco.redBg)
                .padding(horizontal = 10.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (isRadiant) arco.green else arco.red)
            Text(if (isWinner) "胜利" else "失败", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (isRadiant) arco.green else arco.red)
        }
        Spacer(Modifier.height(6.dp))
        players.forEach { p ->
            // 整块可以点：公开玩家进入主页
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        if (p.isPublic && p.accountId != null) onOpenPlayer(p.accountId)
                        else onToast("该玩家未公开比赛数据")
                    }
                    .padding(vertical = 6.dp)
            ) {
                PlayerHeader(p, localData, primaryPeers)
                Spacer(Modifier.height(6.dp))

                // 数据都用横条 / 柱状图表示，不写成行的文字
                when (viewTab) {
                    "overview" -> {
                        ItemBuildRow(items = p.items, backpack = p.backpack, neutral = p.neutralItem, onItemTap = onToast)
                        Spacer(Modifier.height(6.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatBar("输出", fmtK(p.heroDamage), ratio(p.heroDamage, scale.damage), arco.red, Modifier.weight(1f))
                            StatBar("经济", fmtK(p.netWorth), ratio(p.netWorth, scale.net), arco.orange, Modifier.weight(1f))
                            StatBar("参战", DotaMeta.fmtPct(p.killParticipation), (p.killParticipation / 100.0).toFloat(), arco.blue, Modifier.weight(1f))
                        }
                        val bench = benchmarkParts(p.benchmarks)
                        if (bench.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            PercentileChart(bench)
                        }
                    }

                    "combat" -> StatGrid(combatStats(p, scale))

                    else -> StatGrid(economyStats(p, scale))
                }
            }
            HorizontalDivider(color = arco.border, thickness = 0.5.dp)
        }
    }
}
