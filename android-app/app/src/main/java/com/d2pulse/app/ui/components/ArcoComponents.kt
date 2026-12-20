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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import com.d2pulse.app.model.MatchItem
import com.d2pulse.app.model.RadarData
import com.d2pulse.app.ui.theme.ArcoPalette
import com.d2pulse.app.ui.theme.LocalArco
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun ArcoCard(
    modifier: Modifier = Modifier,
    padding: Dp = 14.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    val arco = LocalArco.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = arco.card,
        border = BorderStroke(1.dp, arco.border)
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
    val arco = LocalArco.current
    val (bg, fg) = tagColors(arco, tone)
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(bg)
            .padding(horizontal = 7.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text = text, color = fg, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

fun tagColors(arco: ArcoPalette, tone: String): Pair<Color, Color> = when (tone) {
    "green" -> arco.greenBg to arco.green
    "red" -> arco.redBg to arco.red
    "orange" -> arco.orangeBg to arco.orange
    "purple" -> arco.purpleBg to arco.purple
    "gray" -> arco.fill2 to arco.text2
    else -> arco.blueBg to arco.blue
}

@Composable
fun ArcoSegmented(
    options: List<Pair<String, String>>,
    selectedKey: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val arco = LocalArco.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(7.dp))
            .background(arco.fill2)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        options.forEach { (key, label) ->
            val active = key == selectedKey
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(5.dp))
                    .background(if (active) arco.card else Color.Transparent)
                    .clickable { onSelect(key) }
                    .padding(vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    fontSize = 12.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (active) arco.blue else arco.text2,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
fun AvatarBadge(
    text: String,
    size: Dp = 38.dp,
    circle: Boolean = false,
    bg: Color? = null
) {
    val arco = LocalArco.current
    val shape = if (circle) CircleShape else RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .size(size)
            .clip(shape)
            .background(bg ?: arco.blue),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text.take(2),
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            maxLines = 1
        )
    }
}

@Composable
fun HeroTile(
    shortName: String,
    colorHex: Long,
    iconUrl: String = "",
    modifier: Modifier = Modifier
) {
    val tileMod = modifier
        .width(46.dp)
        .height(28.dp)
        .clip(RoundedCornerShape(5.dp))
        .background(Color(colorHex))

    if (iconUrl.isNotBlank()) {
        SubcomposeAsyncImage(
            model = iconUrl,
            contentDescription = shortName,
            contentScale = ContentScale.Crop,
            modifier = tileMod,
            loading = {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(shortName, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            },
            error = {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(shortName, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        )
    } else {
        Box(modifier = tileMod, contentAlignment = Alignment.Center) {
            Text(
                text = shortName,
                color = Color.White,
                fontSize = 11.sp,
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
 * 点一下图标会通过 [onItemTap] 报出装备名称（浅色图标在小尺寸下不容易认出来）。
 */
@Composable
fun ItemBuildRow(
    items: List<MatchItem>,
    modifier: Modifier = Modifier,
    backpack: List<MatchItem> = emptyList(),
    neutral: MatchItem? = null,
    onItemTap: (String) -> Unit = {}
) {
    val arco = LocalArco.current
    // 10 件（6 + 3 背包 + 1 中立）全有时 30dp 的格子会超出小屏宽度，格子多时整体缩小
    val iconSize = if (items.size + backpack.size + (if (neutral != null) 1 else 0) > 8) 27.dp else 30.dp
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
private fun ItemTile(item: MatchItem, size: Dp = 30.dp, onTap: (String) -> Unit) {
    val arco = LocalArco.current
    val tileMod = Modifier
        .size(size)
        .clip(RoundedCornerShape(5.dp))
        .background(arco.fill2)
        .clickable { onTap(item.name) }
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
            Text(label, fontSize = 9.sp, color = arco.text3, maxLines = 1)
            Text(value, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = arco.text1, maxLines = 1)
        }
        Spacer(Modifier.height(3.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(arco.fill2)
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
 * 同英雄玩家里的数据百分位（0~100）：四根小柱子，高于 80 的标蓝。只画图，不写数字。
 * [columns] 是（名称, 百分位）列表。
 */
@Composable
fun PercentileChart(columns: List<Pair<String, Int>>, modifier: Modifier = Modifier) {
    val arco = LocalArco.current
    Row(modifier, verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("同英雄", fontSize = 9.sp, color = arco.text3, modifier = Modifier.align(Alignment.CenterVertically))
        columns.forEach { (label, value) ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.width(18.dp).height(24.dp)) {
                    Box(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height((24 * value.coerceIn(0, 100) / 100f).dp.coerceAtLeast(2.dp))
                            .background(if (value >= 80) arco.blue else arco.text3, RoundedCornerShape(2.dp))
                    )
                }
                Spacer(Modifier.height(2.dp))
                Text(label, fontSize = 9.sp, color = arco.text3, maxLines = 1)
            }
        }
    }
}

@Composable
private fun ItemFallbackText(name: String) {
    val arco = LocalArco.current
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = name.take(2),
            color = arco.text3,
            fontSize = 9.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Clip
        )
    }
}

@Composable
fun SplitWinBar(win: Int, lose: Int, modifier: Modifier = Modifier) {
    val arco = LocalArco.current
    val total = win + lose
    val winFrac = if (total > 0) (win.toFloat() / total.toFloat()).coerceIn(0.05f, 0.95f) else 0.5f
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(arco.fill2),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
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
            .height(236.dp)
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
    ArcoCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("✦ $title", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = arco.text1)
                ArcoTag(modelBadge, if (hasApiKey) "purple" else "gray")
            }
            if (!hasApiKey) {
                Text(
                    "去配置 Key ›",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = arco.blue,
                    modifier = Modifier.clickable { onOpenSettings() }
                )
            } else {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (loading) arco.fill2 else arco.blueBg)
                        .clickable(enabled = !loading) { onAnalyze() }
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = if (loading) "分析中..." else if (result != null) rerunLabel else buttonText,
                        fontSize = 11.sp,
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
            Spacer(Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(arco.fill1)
                    .padding(10.dp)
            ) {
                MarkdownText(markdown = result, color = arco.text1)
            }
            if (onCopy != null) {
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Text(
                        "复制",
                        fontSize = 11.sp,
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
