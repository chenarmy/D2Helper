package com.d2pulse.app.ui.components

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.d2pulse.app.domain.DotaMeta
import com.d2pulse.app.model.RankTrendPoint
import com.d2pulse.app.network.LoadStatus
import com.d2pulse.app.ui.theme.LocalArco
import java.util.Calendar
import kotlin.math.ceil
import kotlin.math.floor

/** 页面正在显示的数据有多旧；failed = 刷新已经失败 */
data class StaleNotice(val ageMs: Long, val failed: Boolean)

fun LoadStatus.toNotice(): StaleNotice? = when (this) {
    // 后台刷新期间不提示（每次打开都会刷新，提示条闪来闪去很烦）
    is LoadStatus.Stale -> null
    is LoadStatus.RefreshFailed -> StaleNotice(ageMs, failed = true)
    // 数据是最新的，不需要提示
    LoadStatus.Refreshed -> null
}

/**
 * 汇总一个页面上多个加载器的新鲜程度：只在刷新失败、页面还在显示旧数据时提示。
 * 基于 Compose 的快照状态，加载器在后台线程里调用 [set] 也会触发界面更新。
 */
class NoticeBoard {
    val parts = mutableStateMapOf<String, StaleNotice?>()

    fun set(key: String, notice: StaleNotice?) {
        parts[key] = notice
    }

    fun clear() {
        parts.clear()
    }

    val overall: StaleNotice?
        get() {
            val all = parts.values.filterNotNull()
            return all.firstOrNull { it.failed } ?: all.firstOrNull()
        }
}

@Composable
fun rememberNoticeBoard(): NoticeBoard = remember { NoticeBoard() }

/** 顶部提示条：只在刷新失败、页面还在显示本地缓存时出现，带重试入口 */
@Composable
fun StaleBanner(notice: StaleNotice, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val arco = LocalArco.current
    val age = DotaMeta.cacheAgeText(notice.ageMs)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(arco.orangeBg)
            .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            // 注意用 ${}：写成 "$age的数据" 时，中文会被当成变量名的一部分
            text = "刷新失败，当前显示的是缓存（${age}）",
            fontSize = 12.sp,
            color = arco.orange,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = "重试",
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = arco.orange,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .border(1.dp, arco.orange, RoundedCornerShape(6.dp))
                .clickable { onRetry() }
                .padding(horizontal = 10.dp, vertical = 3.dp)
        )
    }
}

/** 加载失败且没有缓存可显示时的占位：错误说明 + 重试 */
@Composable
fun ErrorBox(message: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val arco = LocalArco.current
    Column(modifier = modifier.fillMaxSize().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(message, fontSize = 13.sp, color = arco.text2, textAlign = TextAlign.Center)
        Spacer(Modifier.height(12.dp))
        Button(onClick = onRetry, shape = RoundedCornerShape(6.dp)) { Text("重试", fontSize = 12.sp) }
    }
}

/** 下拉刷新容器：[refreshing] 为 true 时顶部显示转圈；用户下拉松手后触发 [onRefresh] */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArcoPullRefresh(
    refreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = onRefresh,
        modifier = modifier.fillMaxSize(),
        content = content
    )
}

/**
 * 段位 / 参考分走势折线图：纵轴是参考分（带实际天梯分的点用实际分数），横轴是时间；升绿降红。
 * 纵轴范围取整到 100 的倍数，几乎没变化时也留出可见的起伏空间。
 */
@Composable
fun RankTrendChart(points: List<RankTrendPoint>, modifier: Modifier = Modifier) {
    val arco = LocalArco.current
    Canvas(modifier = modifier.fillMaxWidth().height(200.dp)) {
        if (points.size < 2) return@Canvas
        val values = points.map { (it.mmr ?: it.estimatedMmr).toFloat() }
        var lo = values.min()
        var hi = values.max()
        if (hi - lo < 200f) {
            val mid = (hi + lo) / 2f
            lo = mid - 100f
            hi = mid + 100f
        }
        lo = floor(lo / 100f) * 100f
        hi = ceil(hi / 100f) * 100f

        val padL = 40.dp.toPx()
        val padR = 12.dp.toPx()
        val padT = 16.dp.toPx()
        val padB = 26.dp.toPx()
        val w = size.width
        val h = size.height
        fun x(i: Int): Float = padL + i * (w - padL - padR) / (points.size - 1)
        fun y(v: Float): Float = padT + (hi - v) * (h - padT - padB) / (hi - lo).coerceAtLeast(1f)

        // 横向网格线 + 纵轴刻度
        val axisPaint = Paint().apply {
            isAntiAlias = true
            textAlign = Paint.Align.RIGHT
            textSize = 26f
            color = arco.text3.toArgb()
        }
        for (step in 0..4) {
            val v = lo + (hi - lo) * step / 4f
            val yy = y(v)
            drawLine(arco.border, Offset(padL, yy), Offset(w - padR, yy), strokeWidth = 1f)
            drawContext.canvas.nativeCanvas.drawText(Math.round(v).toString(), padL - 6f, yy + 9f, axisPaint)
        }

        // 折线：逐段上色
        for (i in 1 until points.size) {
            val up = values[i] >= values[i - 1]
            drawLine(
                color = if (up) arco.green else arco.red,
                start = Offset(x(i - 1), y(values[i - 1])),
                end = Offset(x(i), y(values[i])),
                strokeWidth = 4f
            )
        }
        points.forEachIndexed { i, _ ->
            val last = i == points.lastIndex
            drawCircle(
                color = if (last) arco.blue else arco.text1,
                radius = if (last) 8f else 5f,
                center = Offset(x(i), y(values[i]))
            )
        }

        // 首尾日期与末点数值；首尾不在同一年时带上年份（跨年时只写"12/7 → 11/27"看不出时间跨度）
        fun yearOf(sec: Long): Int = Calendar.getInstance().apply { timeInMillis = sec * 1000L }.get(Calendar.YEAR)
        val crossYear = yearOf(points.first().time) != yearOf(points.last().time)
        fun dayText(sec: Long): String {
            val cal = Calendar.getInstance().apply { timeInMillis = sec * 1000L }
            val year = if (crossYear) "${cal.get(Calendar.YEAR) % 100}/" else ""
            return "$year${cal.get(Calendar.MONTH) + 1}/${cal.get(Calendar.DAY_OF_MONTH)}"
        }
        val notePaint = Paint().apply {
            isAntiAlias = true
            textSize = 26f
            color = arco.text3.toArgb()
        }
        notePaint.textAlign = Paint.Align.LEFT
        drawContext.canvas.nativeCanvas.drawText(dayText(points.first().time), padL - 30f, h - padB + 20f, notePaint)
        notePaint.textAlign = Paint.Align.RIGHT
        drawContext.canvas.nativeCanvas.drawText(dayText(points.last().time), w - padR, h - padB + 20f, notePaint)
        val lastPaint = Paint().apply {
            isAntiAlias = true
            textAlign = Paint.Align.CENTER
            textSize = 30f
            isFakeBoldText = true
            color = arco.blue.toArgb()
        }
        val lastX = x(points.lastIndex).coerceIn(padL + 30f, w - padR - 30f)
        drawContext.canvas.nativeCanvas.drawText(Math.round(values.last()).toString(), lastX, y(values.last()) - 10f, lastPaint)
    }
}

/** 英雄选择弹窗：按英雄筛选对局时用 */
@Composable
fun HeroPickerDialog(selected: Int?, onSelect: (Int?) -> Unit, onDismiss: () -> Unit) {
    val arco = LocalArco.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("按英雄筛选", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Text("只看用某个英雄打的场次", fontSize = 12.sp, color = arco.text3)
                Spacer(Modifier.height(8.dp))
                LazyVerticalGrid(
                    columns = GridCells.Fixed(5),
                    modifier = Modifier.fillMaxWidth().height(340.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item {
                        HeroPickCell(label = "全部英雄", short = "全", colorHex = 0xFF4E5969, iconUrl = "", active = selected == null) { onSelect(null) }
                    }
                    items(DotaMeta.ALL_HEROES, key = { it.id }) { h ->
                        HeroPickCell(
                            label = h.name,
                            short = h.short,
                            colorHex = h.colorHex,
                            iconUrl = DotaMeta.heroIconUrl(h.id),
                            active = selected == h.id
                        ) { onSelect(h.id) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
    )
}

@Composable
private fun HeroPickCell(
    label: String,
    short: String,
    colorHex: Long,
    iconUrl: String,
    active: Boolean,
    onClick: () -> Unit
) {
    val arco = LocalArco.current
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) arco.blueBg else arco.card)
            .border(1.dp, if (active) arco.blue else arco.border, RoundedCornerShape(8.dp))
            .clickable { onClick() }
            .padding(vertical = 6.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        HeroTile(short, colorHex, iconUrl)
        Spacer(Modifier.height(3.dp))
        Text(label, fontSize = 12.sp, color = arco.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
