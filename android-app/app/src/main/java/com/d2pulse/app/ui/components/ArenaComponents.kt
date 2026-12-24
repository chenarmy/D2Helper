package com.d2pulse.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import com.d2pulse.app.model.MatchSummary
import com.d2pulse.app.ui.theme.LocalArco

/**
 * 只需要"加载完就显示"的网络图片。Coil 的 SubcomposeAsyncImage 有两个重载（占位是 Painter 或 插槽），
 * 不带插槽的调用会在两者之间产生歧义，所以统一从这里走，顺手给两个空插槽。
 */
@Composable
fun PlainImage(
    model: Any?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.Center,
    contentScale: ContentScale = ContentScale.Fit,
    colorFilter: ColorFilter? = null
) {
    SubcomposeAsyncImage(
        model = model,
        contentDescription = contentDescription,
        modifier = modifier,
        loading = {},
        error = {},
        alignment = alignment,
        contentScale = contentScale,
        colorFilter = colorFilter
    )
}

/*
 * v1.3 的版面组件（和网页端是同一套规则）：英雄图当主角、一屏一个大数字、每行 ≥ 56dp 高、正文不小于 12sp。
 */

/** 头像：有地址就显示图片，没有或加载失败时显示名字的前两个字 */
@Composable
fun AvatarImage(
    url: String,
    name: String,
    size: Dp = 48.dp,
    circle: Boolean = true,
    modifier: Modifier = Modifier
) {
    val shape = if (circle) CircleShape else RoundedCornerShape(size * 0.3f)
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(Color(0xFFE2DDD6)),
        contentAlignment = Alignment.Center
    ) {
        if (url.isNotBlank()) {
            SubcomposeAsyncImage(
                model = url,
                contentDescription = name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                loading = {},
                error = { Initials(name, Color(0xFF1A1715), size) }
            )
        } else {
            Initials(name, Color(0xFF1A1715), size)
        }
    }
}

@Composable
private fun Initials(name: String, color: Color, size: Dp) {
    Text(
        text = name.take(2).ifBlank { "D2" },
        color = color,
        fontWeight = FontWeight.Bold,
        fontSize = (size.value * 0.32f).coerceIn(12f, 18f).sp,
        maxLines = 1
    )
}

/** 卡片外面的一行小标题，右边可以放说明文字或一个文字链接 */
@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    aside: String = "",
    actionLabel: String = "",
    onAction: (() -> Unit)? = null
) {
    val arco = LocalArco.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = arco.text1, modifier = Modifier.weight(1f))
        if (aside.isNotBlank()) Text(aside, fontSize = 12.sp, color = arco.text3)
        if (actionLabel.isNotBlank() && onAction != null) {
            Text(
                actionLabel,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = arco.blue,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onAction() }
                    .padding(horizontal = 8.dp, vertical = 8.dp)
            )
        }
    }
}

/** 近 20 场的一格：英雄图铺满正方形，赢绿框、输红框、MVP 金框带呼吸光晕（不写字） */
@Composable
fun HeroFormTile(m: MatchSummary, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val arco = LocalArco.current
    val shape = RoundedCornerShape(10.dp)
    // MVP 的金框做呼吸：光晕在一明一暗之间循环；只有 MVP 的格子才起动画
    val glowAlpha = if (m.mvp) {
        val transition = rememberInfiniteTransition(label = "mvpGlow")
        transition.animateFloat(
            initialValue = 0.15f,
            targetValue = 0.7f,
            animationSpec = infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "mvpGlowAlpha"
        ).value
    } else 0f
    Box(
        modifier = modifier
            .aspectRatio(1f)
            // 光晕画在格子外面一圈（父布局不裁剪，也不占格子的大小），所以放在 clip 的外面
            .drawWithContent {
                drawContent()
                if (m.mvp) {
                    val pad = 3.dp.toPx()
                    drawRoundRect(
                        color = arco.gold.copy(alpha = glowAlpha),
                        topLeft = Offset(-pad, -pad),
                        size = Size(size.width + pad * 2, size.height + pad * 2),
                        cornerRadius = CornerRadius(13.dp.toPx()),
                        style = Stroke(width = 3.dp.toPx())
                    )
                }
            }
            .clip(shape)
            .background(if (m.mvp) arco.gold.copy(alpha = 0.10f) else if (m.win) arco.rowWin else arco.rowLoss)
            .border(2.dp, if (m.mvp) arco.gold else if (m.win) arco.green else arco.red, shape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        if (m.heroIconUrl.isNotBlank()) {
            PlainImage(m.heroIconUrl, m.heroName, Modifier.fillMaxSize(), alignment = Alignment.TopCenter, contentScale = ContentScale.Crop)
        } else {
            Text(m.heroShort, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

/// 版本胜率榜的一格：英雄图铺满正方形，名字和胜率压在下沿；前三名金框
@Composable
fun HeroBoardTile(
    rank: Int,
    name: String,
    rateText: String,
    up: Boolean,
    role: String,
    picksText: String,
    top: Boolean,
    imageUrl: String,
    short: String,
    colorHex: Long,
    modifier: Modifier = Modifier
) {
    val arco = LocalArco.current
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(shape)
            .background(Color(colorHex))
            .then(if (top) Modifier.border(2.dp, arco.gold, shape) else Modifier)
    ) {
        if (imageUrl.isNotBlank()) {
            PlainImage(imageUrl, name, Modifier.fillMaxSize(), alignment = Alignment.TopCenter, contentScale = ContentScale.Crop)
        }
        // 下沿压暗，白字才看得清
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.62f)
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0f),
                        0.42f to Color.Black.copy(alpha = 0.56f),
                        1f to Color.Black.copy(alpha = 0.88f)
                    )
                )
        )
        Text(
            "$rank",
            fontSize = 12.sp,
            fontWeight = FontWeight.ExtraBold,
            color = if (top) Color(0xFF1A1408) else Color.White,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(4.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(if (top) arco.gold else Color.Black.copy(alpha = 0.5f))
                .padding(horizontal = 6.dp, vertical = 1.dp)
        )
        if (picksText.isNotBlank()) {
            Text(
                picksText,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White.copy(alpha = 0.92f),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.Black.copy(alpha = 0.5f))
                    .padding(horizontal = 6.dp, vertical = 1.dp)
            )
        }
        Column(modifier = Modifier.align(Alignment.BottomStart).padding(6.dp)) {
            Text(
                name,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    rateText,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = if (up) Color(0xFF6BEA96) else Color(0xFFFF857C)
                )
                Spacer(Modifier.width(4.dp))
                Text(role, fontSize = 12.sp, color = Color.White.copy(alpha = 0.82f), modifier = Modifier.padding(bottom = 1.dp))
            }
        }
    }
}

/** 一行列表（设置页、名单、职业选手）：左边图标或头像，中间标题和一行说明，右边放箭头或按钮 */
@Composable
fun ListRow(
    title: String,
    sub: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    showChevron: Boolean = true
) {
    val arco = LocalArco.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable { onClick() }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(10.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = arco.text1, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(sub, fontSize = 12.sp, color = arco.text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
        if (showChevron) {
            Spacer(Modifier.width(4.dp))
            Chevron()
        }
    }
}

/** 设置行左边的彩色小方块图标 */
@Composable
fun RowIcon(icon: ImageVector, tone: String, modifier: Modifier = Modifier) {
    val (bg, fg) = tagColors(LocalArco.current, tone)
    Box(
        modifier = modifier
            .size(32.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(bg),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(18.dp))
    }
}

/** 右箭头 */
@Composable
fun Chevron(modifier: Modifier = Modifier) {
    val arco = LocalArco.current
    Icon(
        Icons.AutoMirrored.Rounded.KeyboardArrowRight,
        contentDescription = null,
        tint = arco.text4,
        modifier = modifier.size(16.dp)
    )
}

/** 行与行之间的细线 */
@Composable
fun RowDivider() {
    val arco = LocalArco.current
    androidx.compose.material3.HorizontalDivider(color = arco.border, thickness = 0.5.dp)
}

/** 空状态：一句话标题 + 一句说明，下面可以放一个按钮 */
@Composable
fun EmptyState(title: String, text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    val arco = LocalArco.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = arco.text2)
        Spacer(Modifier.height(4.dp))
        Text(text, fontSize = 12.sp, color = arco.text3, lineHeight = 18.sp, textAlign = TextAlign.Center)
        if (action != null) {
            Spacer(Modifier.height(12.dp))
            action()
        }
    }
}

/** 加载中占位块 */
@Composable
fun Skeleton(modifier: Modifier = Modifier, radius: Dp = 8.dp) {
    val arco = LocalArco.current
    Box(modifier.clip(RoundedCornerShape(radius)).background(arco.fill2))
}

@Composable
fun SkeletonLine(width: Dp, height: Dp = 14.dp, modifier: Modifier = Modifier) {
    Skeleton(
        modifier
            .width(width)
            .height(height)
    )
}

@Composable
fun SkeletonPlayerHeader(modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Skeleton(Modifier.size(40.dp), radius = 12.dp)
        Spacer(Modifier.width(12.dp))
        Column {
            SkeletonLine(120.dp)
            Spacer(Modifier.height(6.dp))
            SkeletonLine(180.dp)
        }
    }
}

/** 一行关键数据：数值大字在上，说明在下，每格等宽 */
@Composable
fun StatStrip(values: List<Pair<String, String>>, modifier: Modifier = Modifier, colors: List<Color> = emptyList()) {
    val arco = LocalArco.current
    Row(modifier.fillMaxWidth()) {
        values.forEachIndexed { i, (label, value) ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(value, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, color = colors.getOrNull(i) ?: arco.text1, maxLines = 1)
                Spacer(Modifier.height(2.dp))
                Text(label, fontSize = 12.sp, color = arco.text3, maxLines = 1)
            }
        }
    }
}

/**
 * 段位徽章：Valve 的段位图（OpenDota 托管），星星条叠在徽章下沿；冠绝只有徽章。
 * [rankTier] = 阶数（1~8）× 10 + 星数；阶数不在范围内时什么都不画。
 */
@Composable
fun RankMedal(rankTier: Int?, leaderboardRank: Int?, size: Dp = 56.dp, modifier: Modifier = Modifier) {
    if (rankTier == null) return
    val tier = rankTier / 10
    val star = rankTier % 10
    if (tier !in 1..8) return
    val base = "https://www.opendota.com/assets/images/dota2/rank_icons/"
    val label = if (tier == 8 && leaderboardRank != null) "冠绝 #$leaderboardRank" else "段位徽章"
    Box(modifier.size(width = size, height = size * 1.1f)) {
        PlainImage(
            base + "rank_icon_$tier.png",
            label,
            Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .fillMaxHeight(0.8f)
        )
        if (tier < 8 && star >= 1) {
            PlainImage(
                base + "rank_star_$star.png",
                null,
                Modifier
                    .align(Alignment.TopStart)
                    .offset(y = size * 0.56f)
                    .fillMaxWidth()
                    .fillMaxHeight(0.6f)
            )
        }
    }
}

/** 对局行：英雄图、英雄名和胜负、时间和开黑人数，右边是 KDA */
@Composable
fun MatchRow(
    m: MatchSummary,
    whenText: String,
    modifier: Modifier = Modifier,
    streakText: String = "",
    streakWin: Boolean = true,
    onClick: () -> Unit
) {
    val arco = LocalArco.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (m.win) arco.rowWin else arco.rowLoss)
            .clickable { onClick() }
            .heightIn(min = 52.dp)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        HeroTile(m.heroShort, m.heroColorHex, m.heroIconUrl)
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(m.heroName, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = arco.text1, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (m.win) "胜" else "负",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (m.win) arco.textGreen else arco.textRed
                )
                if (streakText.isNotBlank()) {
                    Text(
                        streakText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (streakWin) arco.textGreen else arco.textRed,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (streakWin) arco.greenBg else arco.redBg)
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                }
                if (m.mvp) {
                    Text(
                        "MVP",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color(0xFF1A1408),
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(arco.gold)
                            .padding(horizontal = 5.dp)
                    )
                }
            }
            Spacer(Modifier.height(3.dp))
            Text(whenText, fontSize = 12.sp, color = arco.text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text("${m.kills} / ${m.deaths} / ${m.assists}", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = arco.text1, maxLines = 1)
            Spacer(Modifier.height(2.dp))
            Text("KDA ${m.kdaText} · ${m.duration}", fontSize = 12.sp, color = arco.text3, maxLines = 1)
        }
        Chevron(Modifier.padding(start = 2.dp))
    }
}
