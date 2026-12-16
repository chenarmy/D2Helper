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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .width(42.dp)
            .height(28.dp)
            .clip(RoundedCornerShape(5.dp))
            .background(Color(colorHex)),
        contentAlignment = Alignment.Center
    ) {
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
                drawContext.canvas.nativeCanvas.drawText(String.format("%.1f", v), lx, ly + 26f, valPaint)
            }
        }
    }
}
