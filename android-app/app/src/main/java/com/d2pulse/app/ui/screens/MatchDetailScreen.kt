package com.d2pulse.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.d2pulse.app.domain.DotaMeta
import com.d2pulse.app.model.LocalStoreData
import com.d2pulse.app.model.MatchDetail
import com.d2pulse.app.model.MatchPlayerDetail
import com.d2pulse.app.network.AiClient
import com.d2pulse.app.network.OpenDotaClient
import com.d2pulse.app.ui.components.*
import com.d2pulse.app.ui.theme.LocalArco
import kotlinx.coroutines.launch

@Composable
fun MatchDetailScreenV2(
    matchId: String,
    localData: LocalStoreData,
    client: OpenDotaClient,
    aiClient: AiClient,
    onOpenPlayer: (String) -> Unit,
    onOpenAiSettings: () -> Unit,
    onCopyText: (String) -> Unit,
    onToast: (String) -> Unit
) {
    val arco = LocalArco.current
    val scope = rememberCoroutineScope()
    var detail by remember { mutableStateOf<MatchDetail?>(null) }
    var loading by remember { mutableStateOf(true) }
    // 本地缓存命中时加载瞬间完成，转圈延迟出现，避免一闪而过
    val showLoading = rememberDelayedLoading(loading || detail == null)
    var viewTab by remember { mutableStateOf("overview") } // overview | combat | economy
    var aiResult by remember { mutableStateOf<String?>(null) }
    var aiLoading by remember { mutableStateOf(false) }
    var aiError by remember { mutableStateOf<String?>(null) }
    val aiProfile = localData.settings.currentAiProfile()

    LaunchedEffect(matchId) {
        loading = true
        // 对局详情基本不变：本地有缓存会立即显示，onRefreshed 只在后台拿到更新的数据时回调
        runCatching {
            detail = client.loadMatchDetail(matchId, onRefreshed = { fresh -> if (fresh.matchId == matchId) detail = fresh })
        }.onFailure { onToast(it.message ?: "对局加载失败") }
        loading = false
    }

    if (loading || detail == null) {
        if (showLoading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
            }
        }
        return
    }

    val d = detail!!
    val allPlayers = d.radiant + d.dire
    val maxHeroDmg = allPlayers.maxOfOrNull { it.heroDamage }?.coerceAtLeast(1) ?: 1
    val maxDmgTaken = allPlayers.mapNotNull { it.damageTaken }.maxOrNull()?.coerceAtLeast(1) ?: 1
    val maxNetWorth = allPlayers.maxOfOrNull { it.netWorth }?.coerceAtLeast(1) ?: 1

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Scoreboard + Team Totals Comparison (MAX+ / 小黑盒 style)
        item {
            ArcoCard {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ArcoTag(d.mode, "gray")
                        ArcoTag(d.ago, "gray")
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
                            .onSuccess { aiResult = it }
                            .onFailure { aiError = it.message ?: "AI 复盘失败" }
                        aiLoading = false
                    }
                },
                onOpenSettings = onOpenAiSettings,
                onCopy = onCopyText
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
                onOpenPlayer = onOpenPlayer,
                onToast = onToast
            )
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
                        if (p.items.isNotEmpty()) {
                            Text("出装：${p.items.joinToString(" · ")}", fontSize = 11.sp, color = arco.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.height(4.dp))
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            val takenText = p.damageTaken?.let { "${DotaMeta.fmt1(it / 1000.0)}k" } ?: "--"
                            Text("输出 ${DotaMeta.fmt1(p.heroDamage / 1000.0)}k · 承伤 $takenText", fontSize = 10.sp, color = arco.text3)
                            Text("经济 ${DotaMeta.fmt1(p.netWorth / 1000.0)}k · 补刀 ${p.lastHits}/${p.denies}", fontSize = 10.sp, color = arco.text3)
                        }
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
                                "承受伤害 ${takenVal?.let { "${DotaMeta.fmt1(it / 1000.0)}k" } ?: "未解析(--)"}",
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
