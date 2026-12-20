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
    // 这份数据的新鲜程度：是否正在显示缓存、刷新是否失败（顶部提示条用）
    val notices = rememberNoticeBoard()
    // 本地缓存命中时加载瞬间完成，转圈延迟出现，避免一闪而过
    val showLoading = rememberDelayedLoading(loading || detail == null)
    var viewTab by remember { mutableStateOf("overview") } // overview | combat | economy

    // AI 复盘按对局保存在本机：再次打开同一场时直接显示上次的结果
    val aiKey = "match:$matchId"
    val savedAnalysis = remember(aiKey) { aiRecall(aiKey) }
    var aiResult by remember(aiKey) { mutableStateOf(savedAnalysis?.text) }
    var aiIsSaved by remember(aiKey) { mutableStateOf(savedAnalysis != null) }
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
    val allPlayers = d.radiant + d.dire
    val maxHeroDmg = allPlayers.maxOfOrNull { it.heroDamage }?.coerceAtLeast(1) ?: 1
    val maxDmgTaken = allPlayers.mapNotNull { it.damageTaken }.maxOrNull()?.coerceAtLeast(1) ?: 1
    val maxNetWorth = allPlayers.maxOfOrNull { it.netWorth }?.coerceAtLeast(1) ?: 1

    ArcoPullRefresh(refreshing = refreshing, onRefresh = ::refreshAll) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        notices.overall?.let { n -> item { StaleBanner(n, onRetry = ::refreshAll) } }

        // Scoreboard + Team Totals Comparison (MAX+ / 小黑盒 style)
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
                        "Match ID: ${d.matchId}（点击复制）· 点击公开玩家查档案",
                        fontSize = 11.sp,
                        color = arco.text3,
                        modifier = Modifier.clickable { onCopyText(d.matchId) }
                    )

                    Spacer(Modifier.height(10.dp))
                    TeamCompareStrip("总经济", d.radiantNetWorth, d.direNetWorth)
                    Spacer(Modifier.height(6.dp))
                    TeamCompareStrip("总伤害", d.radiantHeroDamage, d.direHeroDamage)
                    Spacer(Modifier.height(6.dp))
                    TeamCompareStrip("总推塔", d.radiantTowerDamage, d.direTowerDamage)
                }
            }
        }

        // BP 阵容：双方的选人与禁用
        if (d.draft.isNotEmpty()) {
            item {
                ArcoCard {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("BP 阵容", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = arco.text1)
                        Text("选人在前 · 灰色为禁用", fontSize = 11.sp, color = arco.text3)
                    }
                    Spacer(Modifier.height(8.dp))
                    DraftRow("天辉", d.draft.filter { it.radiant }, if (d.radiantWin) arco.green else arco.red)
                    Spacer(Modifier.height(6.dp))
                    DraftRow("夜魇", d.draft.filter { !it.radiant }, if (d.radiantWin) arco.red else arco.green)
                }
            }
        }

        // AI Match Review Card
        item {
            AiAnalysisCard(
                title = "AI 复盘本局战报",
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
                                aiIsSaved = false
                                aiRemember(aiKey, it, aiProfile.model)
                            }
                            .onFailure { aiError = it.message ?: "AI 复盘失败" }
                        aiLoading = false
                    }
                },
                onOpenSettings = onOpenAiSettings,
                onCopy = onCopyText,
                savedNote = if (aiIsSaved) savedAiNote(savedAnalysis) else null
            )
        }

        // Data Dimension Switcher (MAX+ / 小黑盒 style)
        item {
            ArcoCard(padding = 8.dp) {
                ArcoSegmented(
                    options = listOf(
                        "overview" to "综合与出装",
                        "combat" to "输出与承伤",
                        "economy" to "经济与补刀"
                    ),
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
                maxHeroDmg = maxHeroDmg,
                maxDmgTaken = maxDmgTaken,
                maxNetWorth = maxNetWorth,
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
                maxHeroDmg = maxHeroDmg,
                maxDmgTaken = maxDmgTaken,
                maxNetWorth = maxNetWorth,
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
    val arco = LocalArco.current
    if (entries.isEmpty()) return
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
                    Text("禁用", fontSize = 10.sp, color = arco.text3)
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

/** 同英雄玩家里的数据百分位（OpenDota benchmarks）：高于 80% 的标蓝 */
@Composable
private fun BenchmarkLine(bench: Map<String, Int>) {
    val arco = LocalArco.current
    val labels = listOf("gold_per_min" to "GPM", "hero_damage_per_min" to "输出", "last_hits_per_min" to "补刀", "xp_per_min" to "XPM")
    val parts = labels.mapNotNull { (key, label) -> bench[key]?.let { label to it } }
    if (parts.isEmpty()) return
    Row(Modifier.fillMaxWidth().padding(top = 3.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("同英雄百分位", fontSize = 10.sp, color = arco.text3)
        parts.forEach { (label, value) ->
            Text(
                "$label $value%",
                fontSize = 10.sp,
                fontWeight = if (value >= 80) FontWeight.SemiBold else FontWeight.Normal,
                color = if (value >= 80) arco.blue else arco.text3
            )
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
    maxHeroDmg: Int,
    maxDmgTaken: Int,
    maxNetWorth: Int,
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
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        if (p.isPublic && p.accountId != null) onOpenPlayer(p.accountId)
                        else onToast("该玩家未公开比赛数据")
                    }
                    .padding(vertical = 8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp), modifier = Modifier.weight(1f)) {
                        HeroTile(p.heroShort, p.heroColorHex, p.heroIconUrl)
                        Column(Modifier.weight(1f)) {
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
                                p.badges.forEach { b ->
                                    val tone = when (b) {
                                        "MVP" -> "orange"
                                        "魂" -> "purple"
                                        "输出王" -> "red"
                                        "承伤王" -> "green"
                                        else -> "blue"
                                    }
                                    ArcoTag(b, tone)
                                }
                            }
                            // 段位、开黑分组、与我的关系：看战报时一眼认出熟人
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (p.rankShort.isNotBlank()) ArcoTag(p.rankShort, "gray")
                                if (p.partySize > 1) ArcoTag("开黑 ${p.partySize}", "orange")
                                RelationTags(p.accountId, localData, primaryPeers)
                            }
                            Text(
                                "Lv.${p.level} · 参战 ${DotaMeta.fmtPct(p.killParticipation)} · 伤占 ${DotaMeta.fmtPct(p.dmgSharePct)}",
                                fontSize = 10.sp,
                                color = arco.text3
                            )
                        }
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("${p.kills}/${p.deaths}/${p.assists}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = arco.text1)
                        Text(
                            if (p.isPublic) "查档案 ›" else "匿名",
                            fontSize = 10.sp,
                            color = if (p.isPublic) arco.blue else arco.text3
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))

                when (viewTab) {
                    "overview" -> {
                        // 身上的装备 + 背包 / 中立物品（另起一行）
                        ItemBuildRow(items = p.items, backpack = p.backpack, neutral = p.neutralItem)
                        Spacer(Modifier.height(4.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            // OpenDota 对新对局已经不提供承伤数据：如实说明，而不是显示"未解析"
                            val takenText = p.damageTaken?.let { "${DotaMeta.fmt1(it / 1000.0)}k" } ?: "暂无"
                            Text("输出 ${DotaMeta.fmt1(p.heroDamage / 1000.0)}k · 承伤 $takenText", fontSize = 10.sp, color = arco.text3)
                            Text("经济 ${DotaMeta.fmt1(p.netWorth / 1000.0)}k · 补刀 ${p.lastHits}/${p.denies}", fontSize = 10.sp, color = arco.text3)
                        }
                        BenchmarkLine(p.benchmarks)
                    }

                    "combat" -> {
                        // Hero Damage bar
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("伤害输出 ${DotaMeta.fmt1(p.heroDamage / 1000.0)}k (${DotaMeta.fmtPct(p.dmgSharePct)})", fontSize = 11.sp, color = arco.text2)
                            Text("推塔 ${DotaMeta.fmt1(p.towerDamage / 1000.0)}k · 治疗 ${DotaMeta.fmt1(p.heroHealing / 1000.0)}k", fontSize = 10.sp, color = arco.text3)
                        }
                        Spacer(Modifier.height(3.dp))
                        LinearProgressIndicator(
                            progress = { p.heroDamage.toFloat() / maxHeroDmg.toFloat() },
                            modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(999.dp)),
                            color = arco.red,
                            trackColor = arco.fill2
                        )
                        Spacer(Modifier.height(5.dp))
                        // Damage Taken bar
                        val takenVal = p.damageTaken
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                takenVal?.let { "承受伤害 ${DotaMeta.fmt1(it / 1000.0)}k" } ?: "承受伤害 暂无（OpenDota 未提供）",
                                fontSize = 11.sp,
                                color = arco.text2
                            )
                            Text("真/假眼 ${p.senPlaced}/${p.obsPlaced}", fontSize = 10.sp, color = arco.text3)
                        }
                        if (takenVal != null) {
                            Spacer(Modifier.height(3.dp))
                            LinearProgressIndicator(
                                progress = { takenVal.toFloat() / maxDmgTaken.toFloat() },
                                modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(999.dp)),
                                color = arco.green,
                                trackColor = arco.fill2
                            )
                        }
                    }

                    else -> {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("总经济 ${DotaMeta.fmt1(p.netWorth / 1000.0)}k · GPM ${p.gpm} · XPM ${p.xpm}", fontSize = 11.sp, color = arco.text2)
                            Text("正/反补 ${p.lastHits}/${p.denies}", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = arco.text1)
                        }
                        Spacer(Modifier.height(4.dp))
                        LinearProgressIndicator(
                            progress = { p.netWorth.toFloat() / maxNetWorth.toFloat() },
                            modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(999.dp)),
                            color = arco.orange,
                            trackColor = arco.fill2
                        )
                    }
                }
            }
            HorizontalDivider(color = arco.border, thickness = 0.5.dp)
        }
    }
}
