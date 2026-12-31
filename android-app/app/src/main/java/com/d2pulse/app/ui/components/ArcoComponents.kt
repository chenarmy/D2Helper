package com.d2pulse.app.ui.components

import android.graphics.Paint
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isFinite
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import com.d2pulse.app.model.MatchItem
import com.d2pulse.app.model.RadarData
import com.d2pulse.app.ui.theme.ArcoDark
import com.d2pulse.app.ui.theme.ArcoPalette
import com.d2pulse.app.ui.theme.LocalArco
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun ArcoCard(
    modifier: Modifier = Modifier,
    padding: Dp = 15.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    val arco = LocalArco.current
    val isDark = arco == ArcoDark
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = arco.card,
        border = BorderStroke(0.75.dp, if (isDark) Color(0x17FFE1AA) else arco.border.copy(alpha = 0.85f))
    ) {
        Column(modifier = Modifier.padding(padding), content = content)
    }
}

@Composable
fun ArcoTag(
    text: String,
    tone: String = "blue",
    modifier: Modifier = Modifier
) {
    val (bg, fg) = tagColors(LocalArco.current, tone)
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text = text, color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** 标签配色：底色淡、文字用能达到对比度的"文字色" */
fun tagColors(arco: ArcoPalette, tone: String): Pair<Color, Color> = when (tone) {
    "green" -> arco.greenBg to arco.textGreen
    "red" -> arco.redBg to arco.textRed
    "orange" -> arco.orangeBg to arco.textOrange
    "purple" -> arco.purpleBg to arco.purple
    "gray" -> arco.fill2 to arco.text2
    else -> arco.blueBg to arco.blue
}

/**
 * 分段选择（也当页签用）：每一项等分一行，文字居中、只占一行，不横向滚动。
 * 默认每项之间留 4dp、项内左右各留 4dp；[dense] 为 true 时去掉这些留白，
 * 玩家页的五个四字页签（最近对局 / 能力模型 / 擅长英雄 / 段位走势 / 开黑战友）在 360dp 宽的手机上也放得下；
 * 窄屏或系统大字体下还放不下时按比例缩小字号（最小 10sp），保证每个页签都完整露出来。
 */
@Composable
fun ArcoSegmented(
    options: List<Pair<String, String>>,
    selectedKey: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    dense: Boolean = false
) {
    val arco = LocalArco.current
    val gap = if (dense) 0.dp else 4.dp
    val innerPad = if (dense) 0.dp else 4.dp
    BoxWithConstraints(modifier.fillMaxWidth()) {
        // 每项留给文字的宽度 =（总宽 - 外框留白 8dp - 项间距）/ 项数 - 项内留白
        val count = options.size.coerceAtLeast(1)
        val textWidth = (maxWidth - 8.dp - gap * (count - 1)) / count - innerPad * 2
        val fontSize = if (dense) fittedTabFontSize(options.map { it.second }, textWidth) else 13.5.sp
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(arco.fill2)
                .border(0.5.dp, arco.border.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(gap)
        ) {
            options.forEach { (key, label) ->
                val active = key == selectedKey
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (active) arco.card else Color.Transparent)
                        .then(if (active) Modifier.border(0.75.dp, arco.gold.copy(alpha = 0.28f), RoundedCornerShape(10.dp)) else Modifier)
                        .clickable { onSelect(key) }
                        .padding(vertical = 6.dp, horizontal = innerPad),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        fontSize = fontSize,
                        fontWeight = FontWeight.SemiBold,
                        color = if (active) arco.blue else arco.text2,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * 等分页签的字号：默认 13sp。按最宽的页签名估（汉字 1 个字宽、其它字符 0.6 个字宽，系统字体放大和字距也算进去），
 * 在每项可用的宽度 [textWidth] 里放不下时每次减 0.25sp，最小 10sp。
 */
@Composable
private fun fittedTabFontSize(labels: List<String>, textWidth: Dp): TextUnit {
    // 父布局不限宽度（例如放在横向滚动里）时没法算，按默认字号
    if (!textWidth.isFinite || textWidth <= 0.dp) return 13.sp
    // 最宽的页签名有几个字宽（单位 em）、字最多的页签名有几个字（字距按字数加）
    val widestEm = labels.maxOfOrNull { label -> label.sumOf { if (it.code >= 0x2E80) 1.0 else 0.6 } }?.toFloat() ?: return 13.sp
    val charCount = labels.maxOfOrNull { it.length } ?: return 13.sp
    if (widestEm <= 0.0 || charCount <= 0) return 13.sp
    val density = LocalDensity.current
    // Material 默认样式给正文的字距（0.5sp）：每个字固定加的宽度，不随字号缩小
    val letterSpacing = LocalTextStyle.current.letterSpacing.takeIf { it.isSp } ?: 0.sp
    val spacingWidth = with(density) { letterSpacing.toDp() } * charCount
    // 留 1dp 余量：文字实测宽度有取整误差，正好一样宽时会被截出省略号
    val room = textWidth - 1.dp
    var step = 0
    while (step < 12 && with(density) { (13f - 0.25f * step).sp.toDp() } * widestEm + spacingWidth > room) step++
    return (13f - 0.25f * step).sp
}

@Composable
fun AvatarBadge(
    text: String,
    size: Dp = 38.dp,
    circle: Boolean = false,
    bg: Color? = null
) {
    val arco = LocalArco.current
    val shape = if (circle) CircleShape else RoundedCornerShape(size * 0.3f)
    Box(
        modifier = Modifier
            .size(size)
            .clip(shape)
            .background(bg ?: arco.accentFill),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text.take(2),
            color = arco.onAccent,
            fontWeight = FontWeight.Bold,
            fontSize = (size.value * 0.34f).coerceIn(12f, 20f).sp,
            maxLines = 1
        )
    }
}

/**
 * 英雄小图：没有图标地址、或图标加载失败时回退为英雄简称。
 * 默认 56 × 32dp；对局行和擅长英雄里用 48 × 28dp（[width] / [height]）。
 * [mvp] 为 true 时加 2dp 金框和呼吸光晕（和近 20 场的格子是同一套），只有 MVP 的图会起动画。
 */
@Composable
fun HeroTile(
    shortName: String,
    colorHex: Long,
    iconUrl: String = "",
    modifier: Modifier = Modifier,
    width: Dp = 56.dp,
    height: Dp = 32.dp,
    mvp: Boolean = false
) {
    val arco = LocalArco.current
    val shape = RoundedCornerShape(8.dp)
    val tileMod = modifier
        .width(width)
        .height(height)
        // MVP 的光晕画在格子外面一圈：放在 clip 的前面才不会被裁掉，也不占格子的大小
        .mvpGlow(mvp, cornerRadius = 8.dp)
        .clip(shape)
        .background(Color(colorHex))
        // MVP 金框压在图标上面
        .then(if (mvp) Modifier.border(2.dp, arco.gold, shape) else Modifier)

    if (iconUrl.isNotBlank()) {
        SubcomposeAsyncImage(
            model = iconUrl,
            contentDescription = shortName,
            contentScale = ContentScale.Crop,
            modifier = tileMod,
            loading = {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(shortName, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            },
            error = {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(shortName, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        )
    } else {
        Box(modifier = tileMod, contentAlignment = Alignment.Center) {
            Text(
                text = shortName,
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Clip
            )
        }
    }
}

/**
 * 出装：一排装备图标，依次是身上的 6 格、背包、中立物品（用一条细竖线和身上的装备隔开，不加文字和边框）。
 * 没有图标地址、或图标加载失败时，格子回退为装备名称的前两个字。
 * 点一下图标会通过 [onItemTap] 报出这件装备（浅色图标在小尺寸下不容易认出来；对局战报里用它打开物品资料）。
 */
@Composable
fun ItemBuildRow(
    items: List<MatchItem>,
    modifier: Modifier = Modifier,
    backpack: List<MatchItem> = emptyList(),
    neutral: MatchItem? = null,
    onItemTap: (MatchItem) -> Unit = {},
    iconSizeOverride: Dp? = null
) {
    val arco = LocalArco.current
    // 10 件（6 + 3 背包 + 1 中立）全有时 30dp 的格子会超出小屏宽度，格子多时整体缩小
    val iconSize = iconSizeOverride ?: if (items.size + backpack.size + (if (neutral != null) 1 else 0) > 8) 27.dp else 30.dp
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        items.forEach { ItemTile(it, iconSize, onItemTap) }
        if (backpack.isNotEmpty() || neutral != null) {
            Box(
                Modifier
                    .padding(horizontal = 2.dp)
                    .width(1.dp)
                    .height(iconSize - 6.dp)
                    .background(arco.border)
            )
            backpack.forEach { ItemTile(it, iconSize, onItemTap) }
            if (neutral != null) ItemTile(neutral, iconSize, onItemTap)
        }
    }
}

/** 一格装备：有图标就显示图标，没有或加载失败时回退为名称的前两个字 */
@Composable
private fun ItemTile(item: MatchItem, size: Dp = 30.dp, onTap: (MatchItem) -> Unit) {
    val arco = LocalArco.current
    val tileMod = Modifier
        .size(size)
        .clip(RoundedCornerShape(6.dp))
        .background(arco.fill2)
        .border(0.5.dp, arco.border.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
        .clickable { onTap(item) }
    if (item.iconUrl.isNotBlank()) {
        SubcomposeAsyncImage(
            model = item.iconUrl,
            contentDescription = item.name,
            contentScale = ContentScale.Fit,
            modifier = tileMod,
            loading = { ItemFallbackText(item.name) },
            error = { ItemFallbackText(item.name) }
        )
    } else {
        Box(tileMod, contentAlignment = Alignment.Center) { ItemFallbackText(item.name) }
    }
}

// ---- 数据图表（代替成行的文字数字） ----

/**
 * 一条数据：名称 + 数值 + 横条。横条长度是本场 10 人里最大值的占比，一眼看出谁高谁低。
 */
@Composable
fun StatBar(
    label: String,
    value: String,
    fraction: Float,
    color: Color,
    modifier: Modifier = Modifier
) {
    val arco = LocalArco.current
    // 比例限定在 3%~100%：值为 0 时也留一个小点，非有限值（不应该出现）按 0 处理
    val fill = if (fraction.isFinite()) fraction.coerceIn(0.03f, 1f) else 0.03f
    Column(modifier) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 12.sp, color = arco.text3, maxLines = 1)
            Text(
                value,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = arco.text1,
                maxLines = 1,
                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
            )
        }
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(arco.fill3)
        ) {
            Box(
                Modifier
                    .fillMaxWidth(fill)
                    .fillMaxHeight()
                    .background(color)
            )
        }
    }
}

/**
 * 同英雄对比：OpenDota 给的是百分位（这一局的每分钟数据超过了多少同英雄玩家），
 * 直接写成"前 x%"，比一根没有刻度的柱子看得懂；进前 20% 的标金色。
 * [columns] 是（名称, 前 x%）列表，例如 经济 to 28。
 */
@Composable
fun BenchSentence(columns: List<Pair<String, Int>>, modifier: Modifier = Modifier) {
    val arco = LocalArco.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(arco.fill1)
            .border(0.5.dp, arco.border.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp)
    ) {
        Text(
            lineHeight = 19.sp,
            text = buildAnnotatedString {
                withStyle(SpanStyle(color = arco.text3, fontSize = 12.sp)) { append("和同英雄玩家相比，这一局  ") }
                columns.forEach { (label, top) ->
                    withStyle(SpanStyle(color = arco.text2, fontSize = 12.sp)) { append("$label ") }
                    withStyle(
                        SpanStyle(
                            color = if (top <= 20) arco.goldText else arco.text1,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    ) { append("前 $top%") }
                    withStyle(SpanStyle(color = arco.text3, fontSize = 12.sp)) { append("   ") }
                }
            }
        )
    }
}

@Composable
private fun ItemFallbackText(name: String) {
    val arco = LocalArco.current
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = name.take(2),
            color = arco.text3,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Clip
        )
    }
}

@Composable
fun SplitWinBar(win: Int, lose: Int, modifier: Modifier = Modifier, height: Dp = 7.dp) {
    val arco = LocalArco.current
    val total = win + lose
    val winFrac = if (total > 0) (win.toFloat() / total.toFloat()).coerceIn(0.05f, 0.95f) else 0.5f
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(999.dp))
            .background(arco.fill3),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        if (total == 0) {
            Box(Modifier.fillMaxSize().background(arco.border))
        } else {
            if (win > 0) Box(Modifier.weight(winFrac).fillMaxHeight().background(arco.green))
            if (lose > 0) Box(Modifier.weight(1f - winFrac).fillMaxHeight().background(arco.red))
        }
    }
}

@Composable
fun RadarChartCanvas(
    radar: RadarData,
    modifier: Modifier = Modifier
) {
    val arco = LocalArco.current
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(216.dp)
    ) {
        val cx = size.width / 2f
        val cy = size.height / 2f + 4f
        val radius = minOf(size.width, size.height) * 0.30f

        // 4 concentric hexagons
        for (ring in 1..4) {
            val r = radius * ring / 4f
            val path = Path()
            for (i in 0 until 6) {
                val a = -PI / 2.0 + i * 2.0 * PI / 6.0
                val x = cx + (r * cos(a)).toFloat()
                val y = cy + (r * sin(a)).toFloat()
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            drawPath(path, color = arco.border, style = Stroke(width = 2f))
        }

        // Spokes
        for (i in 0 until 6) {
            val a = -PI / 2.0 + i * 2.0 * PI / 6.0
            drawLine(
                color = arco.border,
                start = Offset(cx, cy),
                end = Offset(cx + (radius * cos(a)).toFloat(), cy + (radius * sin(a)).toFloat()),
                strokeWidth = 2f
            )
        }

        // Data polygon
        val values = radar.values
        if (values.size == 6) {
            val dataPath = Path()
            values.forEachIndexed { i, v ->
                val ratio = (v / 100.0).coerceIn(0.1, 1.0)
                val a = -PI / 2.0 + i * 2.0 * PI / 6.0
                val x = cx + (radius * ratio * cos(a)).toFloat()
                val y = cy + (radius * ratio * sin(a)).toFloat()
                if (i == 0) dataPath.moveTo(x, y) else dataPath.lineTo(x, y)
            }
            dataPath.close()
            drawPath(dataPath, color = arco.blue.copy(alpha = 0.22f))
            drawPath(dataPath, color = arco.blue, style = Stroke(width = 4f))

            val labelPaint = Paint().apply {
                isAntiAlias = true
                textAlign = Paint.Align.CENTER
                textSize = 28f
                color = arco.text3.toArgb()
            }
            val valPaint = Paint().apply {
                isAntiAlias = true
                textAlign = Paint.Align.CENTER
                textSize = 30f
                isFakeBoldText = true
                color = arco.text1.toArgb()
            }

            values.forEachIndexed { i, v ->
                val ratio = (v / 100.0).coerceIn(0.1, 1.0)
                val a = -PI / 2.0 + i * 2.0 * PI / 6.0
                val px = cx + (radius * ratio * cos(a)).toFloat()
                val py = cy + (radius * ratio * sin(a)).toFloat()
                drawCircle(color = arco.blue, radius = 6f, center = Offset(px, py))

                val lx = cx + ((radius + 64f) * cos(a)).toFloat()
                val ly = cy + ((radius + 52f) * sin(a)).toFloat()
                drawContext.canvas.nativeCanvas.drawText(radar.labels.getOrElse(i) { "" }, lx, ly - 8f, labelPaint)
                drawContext.canvas.nativeCanvas.drawText(String.format(java.util.Locale.US, "%.1f", v), lx, ly + 26f, valPaint)
            }
        }
    }
}

@Composable
fun AiAnalysisCard(
    title: String,
    buttonText: String,
    modelBadge: String,
    result: String?,
    loading: Boolean,
    error: String?,
    hasApiKey: Boolean,
    onAnalyze: () -> Unit,
    onOpenSettings: () -> Unit,
    onCopy: ((String) -> Unit)? = null,
    // 已有结果时按钮上的文字（例如"重新复盘"）
    rerunLabel: String = "重新分析"
) {
    val arco = LocalArco.current
    val isDark = arco == ArcoDark
    ArcoCard(padding = 0.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(
                    Brush.linearGradient(
                        0f to arco.purple.copy(alpha = if (isDark) 0.12f else 0.08f),
                        0.38f to arco.gold.copy(alpha = if (isDark) 0.05f else 0.03f),
                        0.75f to Color.Transparent
                    )
                )
                .padding(15.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = arco.purple, modifier = Modifier.size(16.dp))
                    Text(title, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = arco.text1)
                    ArcoTag(modelBadge, if (hasApiKey) "purple" else "gray")
                }
                if (!hasApiKey) {
                    Box(Modifier.clickable { onOpenSettings() }.padding(vertical = 12.dp, horizontal = 4.dp)) {
                        Text("去开启 ›", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = arco.blue)
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (loading) arco.fill2 else arco.blueBg)
                            .then(if (!loading) Modifier.border(0.75.dp, arco.gold.copy(alpha = 0.28f), RoundedCornerShape(10.dp)) else Modifier)
                            .clickable(enabled = !loading) { onAnalyze() }
                            .padding(horizontal = 13.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = if (loading) "分析中..." else if (result != null) rerunLabel else buttonText,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (loading) arco.text3 else arco.blue
                        )
                    }
                }
            }

            if (loading) {
                Spacer(Modifier.height(10.dp))
                Text("正在调用 $modelBadge 深度分析战绩数据...", fontSize = 12.sp, color = arco.text3)
            } else if (!error.isNullOrBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(error, fontSize = 12.sp, color = arco.red)
            } else if (!result.isNullOrBlank()) {
                Spacer(Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(arco.fill1)
                        .border(0.5.dp, arco.border.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                        .padding(14.dp)
                ) {
                    MarkdownText(markdown = result, color = arco.text1, fontSize = 13.5.sp, lineHeight = 22.sp)
                }
                if (onCopy != null) {
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        Text(
                            "复制",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = arco.blue,
                            modifier = Modifier.clickable { onCopy(result) }
                        )
                    }
                }
            } else {
                Spacer(Modifier.height(6.dp))
                Text(
                    if (hasApiKey) "点右上角按钮生成" else "配置 API Key 后可用",
                    fontSize = 12.sp,
                    color = arco.text3
                )
            }
        }
    }
}
