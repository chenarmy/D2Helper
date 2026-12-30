package com.d2pulse.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.d2pulse.app.domain.CounterRow
import com.d2pulse.app.domain.DotaMeta
import com.d2pulse.app.domain.HeroAbility
import com.d2pulse.app.domain.HeroBuilds
import com.d2pulse.app.domain.HeroCounters
import com.d2pulse.app.domain.HeroInfo
import com.d2pulse.app.domain.HeroInfoBuilder
import com.d2pulse.app.domain.HeroTalent
import com.d2pulse.app.domain.LevelStats
import com.d2pulse.app.domain.PatchChanges
import com.d2pulse.app.domain.SpecialValue
import com.d2pulse.app.domain.TextUtil
import com.d2pulse.app.network.HeroInfoClient
import com.d2pulse.app.ui.components.ArcoCard
import com.d2pulse.app.ui.components.ArcoPullRefresh
import com.d2pulse.app.ui.components.ArcoSegmented
import com.d2pulse.app.ui.components.ArcoTag
import com.d2pulse.app.ui.components.BulletList
import com.d2pulse.app.ui.components.CardTitle
import com.d2pulse.app.ui.components.DashedLine
import com.d2pulse.app.ui.components.EmptyState
import com.d2pulse.app.ui.components.ErrorBox
import com.d2pulse.app.ui.components.FootNote
import com.d2pulse.app.ui.components.HeroTile
import com.d2pulse.app.ui.components.InfoGrid
import com.d2pulse.app.ui.components.ItemChip
import com.d2pulse.app.ui.components.KeyCap
import com.d2pulse.app.ui.components.PlainImage
import com.d2pulse.app.ui.components.RateBar
import com.d2pulse.app.ui.components.Skeleton
import com.d2pulse.app.ui.components.SkeletonLine
import com.d2pulse.app.ui.components.StaleBanner
import com.d2pulse.app.ui.components.TrendText
import com.d2pulse.app.ui.components.rememberNoticeBoard
import com.d2pulse.app.ui.components.toNotice
import com.d2pulse.app.ui.theme.LocalArco
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val HERO_TABS = listOf("overview" to "概况", "counters" to "克制", "builds" to "攻略", "changes" to "改动")

/**
 * 英雄资料：头部（名字、定位、胜率 / 选择率 / 场次）+ 四个页签（概况 / 克制 / 攻略 / 改动）。
 * 概况随页面一起加载；后三个页签切到时才取，取过一次就一直留着。
 */
@Composable
fun HeroDetailScreen(heroId: Int, client: HeroInfoClient, onOpenHero: (Int) -> Unit, onOpenItem: (Int) -> Unit) {
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf<HeroInfo?>(null) }
    var loading by remember { mutableStateOf(true) }
    // 没有缓存且加载失败时的错误文案；非空时显示失败态 + 重试
    var loadError by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    val notices = rememberNoticeBoard()
    // 本地缓存命中时加载瞬间完成，转圈延迟出现，避免一闪而过
    val showLoading = rememberDelayedLoading(loading && info == null)

    var tab by remember { mutableStateOf("overview") }
    var counters by remember { mutableStateOf<HeroCounters?>(null) }
    var builds by remember { mutableStateOf<HeroBuilds?>(null) }
    var changes by remember { mutableStateOf<List<PatchChanges>?>(null) }
    var tabLoading by remember { mutableStateOf(false) }
    var tabError by remember { mutableStateOf<String?>(null) }
    // 页签加载的批次号：切页签 / 重试后，旧请求不再改写"加载中"和错误状态
    var tabReq by remember { mutableIntStateOf(0) }

    fun loadInfo() {
        scope.launch {
            loading = true
            loadError = null
            runCatching {
                client.loadHeroInfo(
                    heroId,
                    onRefreshed = { fresh -> info = fresh },
                    onStatus = { s -> notices.set("info", s.toNotice()) }
                )
            }.onSuccess {
                info = it
            }.onFailure { e ->
                // 没有可显示的数据才进入失败态；已有数据时继续显示
                if (info == null) loadError = e.message ?: "英雄资料加载失败"
            }
            loading = false
        }
    }

    fun loadTab(t: String) {
        val req = ++tabReq
        tabLoading = true
        tabError = null
        scope.launch {
            runCatching {
                when (t) {
                    "counters" -> counters = client.loadHeroCounters(heroId) { s -> notices.set("counters", s.toNotice()) }
                    "builds" -> builds = client.loadHeroBuilds(heroId) { s -> notices.set("builds", s.toNotice()) }
                    else -> changes = client.loadHeroChanges(heroId)
                }
            }.onFailure { e -> if (req == tabReq) tabError = e.message ?: "加载失败" }
            if (req == tabReq) tabLoading = false
        }
    }

    // 懒加载：切到某个页签、它还没有数据时才取（失败后不自动重试，由页签里的"重试"按钮触发）
    LaunchedEffect(tab) {
        val missing = when (tab) {
            "counters" -> counters == null
            "builds" -> builds == null
            "changes" -> changes == null
            else -> false
        }
        if (missing && tabError == null) loadTab(tab)
    }

    // 下拉刷新 / 提示条上的重试：概况重新拉一遍，当前页签的数据丢掉重取
    fun refreshAll() {
        if (refreshing) return
        refreshing = true
        scope.launch {
            val started = System.currentTimeMillis()
            counters = null
            builds = null
            changes = null
            loadInfo()
            if (tab != "overview") loadTab(tab)
            // 转圈至少停留 800ms，避免一闪而过
            delay((800L - (System.currentTimeMillis() - started)).coerceAtLeast(0L))
            refreshing = false
        }
    }

    LaunchedEffect(heroId) { loadInfo() }

    if (info == null) {
        val err = loadError
        if (err != null) {
            ArcoPullRefresh(refreshing = refreshing, onRefresh = ::refreshAll) { ErrorBox(err, onRetry = { loadInfo() }) }
            return
        }
        if (showLoading) {
            // 加载中：先摆出头部卡和两块内容的形状
            ArcoPullRefresh(refreshing = refreshing, onRefresh = ::refreshAll) {
                Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ArcoCard(padding = 0.dp) { Skeleton(Modifier.fillMaxWidth().height(132.dp), radius = 0.dp) }
                    ArcoCard { SkeletonLine(80.dp); Spacer(Modifier.height(12.dp)); Skeleton(Modifier.fillMaxWidth().height(120.dp), radius = 10.dp) }
                    ArcoCard { SkeletonLine(64.dp); Spacer(Modifier.height(12.dp)); Skeleton(Modifier.fillMaxWidth().height(180.dp), radius = 10.dp) }
                }
            }
        }
        return
    }

    val i = info ?: return
    // 等级 1~30：属性随等级现算。放在 derivedStateOf 里，拖滑块时只有读它的那几块重画
    var level by remember(i.heroId) { mutableIntStateOf(1) }
    var abilityIndex by remember(i.heroId) { mutableIntStateOf(0) }
    val stats by remember(i.base) { derivedStateOf { HeroInfoBuilder.statsAtLevel(i.base, level) } }
    val selIndex = abilityIndex.coerceIn(0, (i.abilities.size - 1).coerceAtLeast(0))

    ArcoPullRefresh(refreshing = refreshing, onRefresh = ::refreshAll) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        notices.overall?.let { n -> item { StaleBanner(n, onRetry = ::refreshAll) } }

        item { HeroHeader(i) }
        if (!i.fromValve) item { FootNote("Valve 的中文资料暂时拿不到，技能 / 天赋显示为英文；稍后再打开会自动更新") }

        item {
            ArcoCard {
                ArcoSegmented(options = HERO_TABS, selectedKey = tab, onSelect = { tab = it })
            }
        }

        when (tab) {
            "overview" -> {
                item { HeroStatsCard(i, stats, level, onLevel = { level = it.coerceIn(1, 30) }) }
                if (i.abilities.isNotEmpty()) item { AbilitiesCard(i.abilities, selIndex, level, onSelect = { abilityIndex = it }) }
                if (i.talents.isNotEmpty()) item { TalentsCard(i.talents) }
                if (i.bio.isNotBlank()) item {
                    ArcoCard {
                        CardTitle("背景故事")
                        Spacer(Modifier.height(8.dp))
                        Text(i.bio, fontSize = 13.sp, lineHeight = 22.sp, color = LocalArco.current.text2)
                    }
                }
            }

            "counters" -> item {
                val c = counters
                when {
                    c != null -> CountersTab(c, onOpenHero)
                    tabLoading -> TabLoading()
                    else -> TabError(tabError ?: "暂时拿不到克制数据") { loadTab("counters") }
                }
            }

            "builds" -> item {
                val b = builds
                when {
                    b != null -> BuildsTab(b, onOpenItem)
                    tabLoading -> TabLoading()
                    else -> TabError(tabError ?: "暂时拿不到出装数据") { loadTab("builds") }
                }
            }

            else -> item {
                val c = changes
                when {
                    c != null -> ChangesTab(c)
                    tabLoading -> TabLoading()
                    else -> TabError(tabError ?: "暂时拿不到改动说明") { loadTab("changes") }
                }
            }
        }
    }
    }
}

/** 场次：一万以上写成 x.x万（不带 .0） */
private fun picksText(picks: Int): String =
    if (picks >= 10_000) DotaMeta.fmt1(picks / 10000.0).removeSuffix(".0") + "万" else "$picks"

// ==================== 头部 ====================

/**
 * 头部：英雄原图放大模糊当背景（压一层渐变到卡片色），上面是名字、属性 / 攻击类型 / 定位 / 难度，
 * 下面一行是胜率（带变化）、选择率（带变化）、场次。
 */
@Composable
private fun HeroHeader(info: HeroInfo) {
    val arco = LocalArco.current
    ArcoCard(padding = 0.dp) {
        Box {
            if (info.heroIconUrl.isNotBlank()) {
                // Android 12 以下系统不支持模糊：这时只剩放大 + 半透明 + 渐变，文字仍然看得清
                PlainImage(
                    info.heroIconUrl, null,
                    Modifier
                        .matchParentSize()
                        .scale(1.3f)
                        .blur(20.dp)
                        .alpha(0.55f),
                    contentScale = ContentScale.Crop
                )
            }
            Box(
                Modifier
                    .matchParentSize()
                    .background(
                        // 上沿压重一点：名字和标签底下不管是深色还是浅色的英雄图都看得清；下沿融进卡片色
                        Brush.verticalGradient(
                            0f to arco.card.copy(alpha = 0.7f),
                            0.5f to arco.card.copy(alpha = 0.15f),
                            1f to arco.card
                        )
                    )
            )
            Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 16.dp, bottom = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(
                        Modifier
                            .size(width = 92.dp, height = 52.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(arco.fill2)
                    ) {
                        if (info.heroIconUrl.isNotBlank()) {
                            PlainImage(info.heroIconUrl, info.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        } else {
                            Text(info.short, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.Center))
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(info.name, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = arco.text1, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(6.dp))
                        RoleTags(info)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    HeaderStat(
                        value = DotaMeta.fmtPct(info.stats.winRate),
                        label = "胜率",
                        trend = info.stats.winTrend,
                        valueColor = if (info.stats.winRate >= 50.0) arco.textGreen else arco.textRed
                    )
                    HeaderStat(DotaMeta.fmtPct(info.stats.pickRate), "选择率", info.stats.pickTrend, arco.text1)
                    HeaderStat(picksText(info.stats.picks), "场次", null, arco.text1)
                }
            }
        }
    }
}

/** 定位标签：定位等级 3 的加 ★；难度用 ● ○ 画三个点 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RoleTags(info: HeroInfo) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ArcoTag("${info.primaryAttrLabel} · ${info.attackType}", "blue")
        info.roles.forEach { r ->
            ArcoTag(r.label + if (r.level >= 3) " ★" else "", if (r.level >= 3) "orange" else "gray")
        }
        val c = info.complexity.coerceIn(1, 3)
        ArcoTag("难度 " + "●".repeat(c) + "○".repeat(3 - c), "gray")
    }
}

@Composable
private fun HeaderStat(value: String, label: String, trend: Double?, valueColor: Color) {
    val arco = LocalArco.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(value, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = valueColor, maxLines = 1)
        Text(label, fontSize = 12.sp, color = arco.text3, maxLines = 1)
        TrendText(trend)
    }
}

// ==================== 概况：基本属性 ====================

@Composable
private fun HeroStatsCard(info: HeroInfo, stats: LevelStats, level: Int, onLevel: (Int) -> Unit) {
    val arco = LocalArco.current
    val b = info.base
    ArcoCard {
        CardTitle("基本属性", "${info.primaryAttrLabel}英雄 · 成长按等级计算")
        Spacer(Modifier.height(10.dp))
        LevelControl(level, onLevel)
        Spacer(Modifier.height(8.dp))
        AttrBar("血量", stats.health.toFloat(), 4200f, "${stats.health}")
        Spacer(Modifier.height(6.dp))
        AttrBar("魔法", stats.mana.toFloat(), 2400f, "${stats.mana}")
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AttrCard("力量", stats.str, b.strGain, info.primaryAttr == "str", Modifier.weight(1f))
            AttrCard("敏捷", stats.agi, b.agiGain, info.primaryAttr == "agi", Modifier.weight(1f))
            AttrCard("智力", stats.int, b.intGain, info.primaryAttr == "int", Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        InfoGrid(
            listOf(
                "攻击力" to "${stats.damageMin}-${stats.damageMax}",
                "护甲" to TextUtil.fmtNum(stats.armor),
                "魔法抗性" to "${TextUtil.fmtNum(stats.magicResist)}%",
                "攻击速度" to "${TextUtil.fmtNum(stats.attackPerSec)}/秒",
                "攻击距离" to "${b.attackRange}",
                "弹道速度" to (if (b.projectileSpeed > 0) "${b.projectileSpeed}" else "—"),
                "移动速度" to "${stats.moveSpeed}",
                "转身速率" to TextUtil.fmtNum(b.turnRate),
                "生命恢复" to "${TextUtil.fmtNum(stats.healthRegen)}/秒",
                "魔法恢复" to "${TextUtil.fmtNum(stats.manaRegen)}/秒",
                "视野（昼 / 夜）" to "${b.dayVision} / ${b.nightVision}",
                "攻击类型" to info.attackType
            )
        )
    }
}

/** 等级：数字 + −/+ 按钮 + 滑块（1~30）。滑块按整数步进，拖动时只重画属性 */
@Composable
private fun LevelControl(level: Int, onLevel: (Int) -> Unit) {
    val arco = LocalArco.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("等级", fontSize = 12.sp, color = arco.text3)
        Text("$level", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = arco.text1, textAlign = TextAlign.Center, modifier = Modifier.width(26.dp))
        StepButton("−") { onLevel((level - 1).coerceIn(1, 30)) }
        Slider(
            value = level.toFloat(),
            onValueChange = { onLevel(it.toInt().coerceIn(1, 30)) },
            modifier = Modifier.weight(1f),
            valueRange = 1f..30f,
            steps = 28
        )
        StepButton("+") { onLevel((level + 1).coerceIn(1, 30)) }
    }
}

@Composable
private fun StepButton(label: String, onClick: () -> Unit) {
    val arco = LocalArco.current
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(arco.fill1)
            .border(1.dp, arco.borderStrong, RoundedCornerShape(8.dp))
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontSize = 16.sp, color = arco.text2, lineHeight = 16.sp)
    }
}

/** 一条属性：名称 + 横条（按上限的比例）+ 数值 */
@Composable
private fun AttrBar(label: String, value: Float, max: Float, text: String) {
    val arco = LocalArco.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, fontSize = 12.sp, color = arco.text3, modifier = Modifier.width(52.dp))
        RateBar(if (max > 0f) value / max else 0f, arco.blue, Modifier.weight(1f), height = 8.dp)
        Text(text, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = arco.text1, textAlign = TextAlign.End, modifier = Modifier.width(44.dp))
    }
}

/** 三维卡片：数值 + 每级成长；主属性用主色底并标"主" */
@Composable
private fun AttrCard(label: String, value: Double, gain: Double, main: Boolean, modifier: Modifier = Modifier) {
    val arco = LocalArco.current
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (main) arco.blueBg else arco.fill1)
            .padding(horizontal = 8.dp, vertical = 10.dp)
    ) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(TextUtil.fmtNum(value), fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = arco.text1, maxLines = 1)
                Text("+${TextUtil.fmtNum(gain)}", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = arco.textGreen, modifier = Modifier.padding(bottom = 3.dp))
            }
            Text(label, fontSize = 12.sp, color = arco.text3)
        }
        if (main) {
            Text("主", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = arco.blue, modifier = Modifier.align(Alignment.TopEnd))
        }
    }
}

// ==================== 概况：技能 ====================

@Composable
private fun AbilitiesCard(abilities: List<HeroAbility>, selIndex: Int, level: Int, onSelect: (Int) -> Unit) {
    ArcoCard {
        CardTitle("技能", "先天 / 次级技能在后面")
        Spacer(Modifier.height(8.dp))
        // 技能多的英雄（6~7 个）一行放不下时自动换行
        FlowRowCompat(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            abilities.forEachIndexed { index, a ->
                AbilityIcon(a, HeroInfoBuilder.abilityKeyLabel(abilities, index), selected = index == selIndex) { onSelect(index) }
            }
        }
        Spacer(Modifier.height(12.dp))
        abilities.getOrNull(selIndex)?.let { AbilityDetail(it, level) }
    }
}

/** FlowRow 需要 ExperimentalLayoutApi：包一层，只在用到的地方 OptIn */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowRowCompat(horizontalArrangement: Arrangement.Horizontal, verticalArrangement: Arrangement.Vertical, content: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = horizontalArrangement, verticalArrangement = verticalArrangement) { content() }
}

/** 技能图标：选中时主色描边；右下角是按键（Q W E R / 先天）；先天 / 次级技能小一号 */
@Composable
private fun AbilityIcon(a: HeroAbility, keyLabel: String, selected: Boolean, onClick: () -> Unit) {
    val arco = LocalArco.current
    val size = if (a.type == "sub" || a.innate) 38.dp else 46.dp
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(10.dp))
            .background(arco.fill2)
            .border(2.dp, if (selected) arco.blue else Color.Transparent, RoundedCornerShape(10.dp))
            .clickable { onClick() }
    ) {
        PlainImage(a.img, a.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        KeyCap(keyLabel, Modifier.align(Alignment.BottomEnd).padding(end = 2.dp, bottom = 1.dp))
    }
}

/** 选中的技能：名字、类型、施法方式等、按等级替换数值的描述、各级数值表、冷却 / 魔耗、备注、神杖 / 魔晶、背景 */
@Composable
private fun AbilityDetail(a: HeroAbility, level: Int) {
    val arco = LocalArco.current
    val lv = level.coerceIn(1, a.maxLevel.coerceAtLeast(1))
    val levels = a.maxLevel.coerceAtLeast(1)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(arco.fill1)
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(a.name, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = arco.text1)
            when {
                a.type == "ultimate" -> ArcoTag("终极技能", "orange")
                a.innate -> ArcoTag("先天技能", "green")
                a.type == "sub" -> ArcoTag("次级技能", "gray")
            }
        }
        val props = listOf(a.behavior, if (a.damageType.isNotBlank()) "${a.damageType}伤害" else "", if (a.bkbPierce) "无视技能免疫" else "",
            when (a.dispel) { "yes" -> "可驱散"; "no" -> "不可驱散"; "strong" -> "仅强驱散"; else -> "" }).filter { it.isNotBlank() }
        if (props.isNotEmpty()) Text(props.joinToString(" · "), fontSize = 12.sp, color = arco.text3, modifier = Modifier.padding(top = 2.dp))
        Spacer(Modifier.height(6.dp))
        Text(TextUtil.resolveDescLevel(a.descTemplate, a.special, lv), fontSize = 13.sp, lineHeight = 21.sp, color = arco.text2)
        if (a.values.isNotEmpty() && levels > 1) {
            Spacer(Modifier.height(8.dp))
            ValuesTable(a.values, levels, lv)
        }
        if (a.cooldowns.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            KeyLine("冷却时间：", a.cooldowns.joinToString(" / "), " 秒")
        }
        if (a.mana.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            KeyLine("魔法消耗：", a.mana.joinToString(" / "), "")
        }
        if (a.notes.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            BulletList(a.notes)
        }
        if (a.scepter.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            KeyLine("神杖升级：", a.scepter, "")
        }
        if (a.shard.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            KeyLine("魔晶升级：", a.shard, "")
        }
        if (a.lore.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(a.lore, fontSize = 12.sp, fontStyle = FontStyle.Italic, color = arco.text3)
        }
    }
}

/** "标签：值" 一行（冷却 / 魔耗 / 神杖升级…），标签用段位色 */
@Composable
private fun KeyLine(label: String, value: String, suffix: String) {
    val arco = LocalArco.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = arco.goldText)
        Text(value + suffix, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = arco.text1, lineHeight = 18.sp)
    }
}

/** 各级数值表：表头是等级，当前等级的那一列高亮；每行下面一条虚线 */
@Composable
private fun ValuesTable(values: List<SpecialValue>, levels: Int, lv: Int) {
    val arco = LocalArco.current
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth()) {
            Spacer(Modifier.weight(1.3f))
            repeat(levels) { l ->
                Text(
                    "${l + 1}", fontSize = 12.sp, fontWeight = if (l == lv - 1) FontWeight.Bold else FontWeight.Normal,
                    color = if (l == lv - 1) arco.blue else arco.text3, textAlign = TextAlign.Center, maxLines = 1, modifier = Modifier.weight(1f)
                )
            }
        }
        values.forEach { v ->
            DashedLine(Modifier.padding(top = 4.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(v.header, fontSize = 12.sp, color = arco.text1, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1.3f))
                repeat(levels) { l ->
                    val text = v.values.getOrNull(l) ?: ""
                    Text(
                        text, fontSize = 12.sp, fontWeight = if (l == lv - 1) FontWeight.Bold else FontWeight.Normal,
                        color = if (l == lv - 1) arco.blue else arco.text2, textAlign = TextAlign.Center, maxLines = 1, modifier = Modifier.weight(1f)
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

// ==================== 概况：天赋 ====================

/** 天赋：左右两列，中间是等级（10 / 15 / 20 / 25） */
@Composable
private fun TalentsCard(talents: List<HeroTalent>) {
    val arco = LocalArco.current
    ArcoCard {
        CardTitle("天赋")
        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            talents.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TalentCell(pair.getOrNull(0)?.name.orEmpty(), Modifier.weight(1f))
                    Text("${pair.getOrNull(0)?.level ?: pair.getOrNull(1)?.level ?: ""}", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = arco.blue, textAlign = TextAlign.Center, modifier = Modifier.width(44.dp))
                    TalentCell(pair.getOrNull(1)?.name.orEmpty(), Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun TalentCell(text: String, modifier: Modifier = Modifier) {
    val arco = LocalArco.current
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(arco.fill1)
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Text(text, fontSize = 12.sp, color = arco.text1, lineHeight = 17.sp)
    }
}

// ==================== 克制 ====================

@Composable
private fun CountersTab(c: HeroCounters, onOpenHero: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        CounterCard("克制", "面对这些英雄时胜率最高", c.good, good = true, onOpenHero)
        CounterCard("被克制", "面对这些英雄时胜率最低", c.bad, good = false, onOpenHero)
        FootNote("数据来自 OpenDota 近期的对局统计（matchups）")
    }
}

@Composable
private fun CounterCard(title: String, aside: String, rows: List<CounterRow>, good: Boolean, onOpenHero: (Int) -> Unit) {
    val arco = LocalArco.current
    ArcoCard {
        CardTitle(title, aside)
        Spacer(Modifier.height(8.dp))
        if (rows.isEmpty()) {
            Text("暂无数据", fontSize = 12.sp, color = arco.text3)
            return@ArcoCard
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            rows.forEach { x ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(arco.fill1)
                        .clickable { onOpenHero(x.heroId) }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    HeroTile(x.short, x.colorHex, x.heroIconUrl, width = 40.dp, height = 24.dp)
                    Column(Modifier.weight(1f)) {
                        Text(x.name, fontSize = 13.sp, color = arco.text1, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${x.games} 场样本", fontSize = 11.sp, color = arco.text3)
                    }
                    Text(DotaMeta.fmtPct(x.winRate), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = if (good) arco.textGreen else arco.textRed)
                }
            }
        }
    }
}

// ==================== 攻略 ====================

@Composable
private fun BuildsTab(b: HeroBuilds, onOpenItem: (Int) -> Unit) {
    val arco = LocalArco.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ArcoCard {
            CardTitle("常见出装", "按对局时段统计")
            b.stages.forEach { s ->
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(s.label, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = arco.text2, modifier = Modifier.weight(1f))
                    Text("${s.items.size} 件", fontSize = 12.sp, color = arco.text3)
                }
                Spacer(Modifier.height(6.dp))
                if (s.items.isEmpty()) {
                    Text("暂无数据", fontSize = 12.sp, color = arco.text3)
                } else {
                    FlowRowCompat(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        s.items.forEach { it ->
                            ItemChip(it.name, it.iconUrl, onClick = { onOpenItem(it.id) }, trailing = if (it.share >= 100) "最常见" else "${it.share}%")
                        }
                    }
                }
            }
        }
        ArcoCard {
            CardTitle("胜率随时长", "什么时候最强势")
            Spacer(Modifier.height(8.dp))
            if (b.durations.isEmpty()) {
                Text("暂无数据", fontSize = 12.sp, color = arco.text3)
            } else {
                val maxGame = b.durations.maxOf { it.games }.coerceAtLeast(1)
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    b.durations.forEach { d ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("${d.from / 60} 分钟", fontSize = 12.sp, color = arco.text3, modifier = Modifier.width(56.dp))
                            RateBar(d.games.toFloat() / maxGame.toFloat(), arco.blue, Modifier.weight(1f), height = 6.dp)
                            Text(
                                DotaMeta.fmtPct(d.winRate), fontSize = 13.sp, fontWeight = FontWeight.Bold,
                                color = if (d.winRate >= 50.0) arco.textGreen else arco.textRed, textAlign = TextAlign.End, modifier = Modifier.width(46.dp)
                            )
                        }
                    }
                }
            }
        }
        FootNote("数据来自 OpenDota 的出装统计（itemPopularity / durations）")
    }
}

// ==================== 改动 ====================

@Composable
private fun ChangesTab(patches: List<PatchChanges>) {
    val arco = LocalArco.current
    if (patches.isEmpty()) {
        ArcoCard { EmptyState(title = "最近几个版本没有改动", text = "") }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        patches.forEach { p ->
            ArcoCard {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                    Text(p.version, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = arco.text1, modifier = Modifier.weight(1f))
                    Text(p.date, fontSize = 12.sp, color = arco.text3)
                }
                p.notes.forEach { n ->
                    Spacer(Modifier.height(6.dp))
                    Text(n.name, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = arco.blue)
                    BulletList(n.lines, Modifier.padding(top = 2.dp), color = arco.text2, fontSize = 13.sp, lineHeight = 20.sp)
                }
            }
        }
    }
}

// ==================== 页签的加载 / 失败态 ====================

@Composable
private fun TabLoading() {
    val arco = LocalArco.current
    ArcoCard {
        Row(Modifier.fillMaxWidth().padding(vertical = 20.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(10.dp))
            Text("正在加载…", fontSize = 13.sp, color = arco.text3)
        }
    }
}

@Composable
private fun TabError(message: String, onRetry: () -> Unit) {
    ArcoCard {
        EmptyState(
            title = message,
            text = "",
            action = { Button(onClick = onRetry, shape = RoundedCornerShape(6.dp)) { Text("重试", fontSize = 12.sp) } }
        )
    }
}
