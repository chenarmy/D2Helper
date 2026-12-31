package com.d2pulse.app.ui.components

import androidx.compose.foundation.Image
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
import androidx.compose.material3.LocalTextStyle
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
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import com.d2pulse.app.R
import com.d2pulse.app.domain.DotaMeta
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
            .padding(top = 4.dp, start = 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .width(3.dp)
                .height(14.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(arco.accentFill)
        )
        Spacer(Modifier.width(7.dp))
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = arco.text1, modifier = Modifier.weight(1f))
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

/** 光晕离格子的距离、光晕描边的宽度 */
private val MVP_GLOW_GAP = 3.dp
private val MVP_GLOW_WIDTH = 3.dp

/**
 * MVP 的呼吸光晕：在内容外面 3dp 处画一圈 3dp 宽的金色描边，透明度在一明一暗之间循环（1400ms 一个来回）。
 * 只画、不占地方：光晕要画在裁剪范围的外面，所以放在链上 clip / background 的前面（父布局不裁剪，格子的大小不变）。
 * [mvp] 为 false 时什么都不画、也不起动画——只有 MVP 的格子才会跑动画。
 * [cornerRadius] 是格子自己的圆角（光晕的圆角 = 它 + 光晕到格子的距离）。
 * 近 20 场的格子（[HeroFormTile]）和对局行里的英雄图共用。
 */
@Composable
fun Modifier.mvpGlow(mvp: Boolean, cornerRadius: Dp): Modifier {
    if (!mvp) return this
    val arco = LocalArco.current
    val glowAlpha = rememberInfiniteTransition(label = "mvpGlow").animateFloat(
        initialValue = 0.15f,
        targetValue = 0.7f,
        animationSpec = infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "mvpGlowAlpha"
    )
    // 透明度在绘制阶段读取：每帧只重画，不重组
    return this.drawWithContent {
        drawContent()
        val pad = MVP_GLOW_GAP.toPx()
        drawRoundRect(
            color = arco.gold.copy(alpha = glowAlpha.value),
            topLeft = Offset(-pad, -pad),
            size = Size(size.width + pad * 2, size.height + pad * 2),
            cornerRadius = CornerRadius((cornerRadius + MVP_GLOW_GAP).toPx()),
            style = Stroke(width = MVP_GLOW_WIDTH.toPx())
        )
    }
}

/** 近 20 场的一格：英雄图铺满正方形，赢绿框、输红框、MVP 金框带呼吸光晕（不写字） */
@Composable
fun HeroFormTile(m: MatchSummary, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val arco = LocalArco.current
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .mvpGlow(m.mvp, cornerRadius = 10.dp)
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

/// 版本胜率榜的一格：英雄图铺满正方形，名字和胜率压在下沿；前三名金框。点一下打开这个英雄的资料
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
    modifier: Modifier = Modifier,
    onClick: () -> Unit = {}
) {
    val arco = LocalArco.current
    val shape = RoundedCornerShape(11.dp)
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(shape)
            .background(Color(colorHex))
            .then(if (top) Modifier.border(1.5.dp, arco.gold, shape) else Modifier.border(0.75.dp, Color.White.copy(alpha = 0.12f), shape))
            .clickable { onClick() }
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
            fontSize = 10.sp,
            fontWeight = FontWeight.ExtraBold,
            color = if (top) Color(0xFF1A1408) else Color.White,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(4.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(if (top) arco.gold else Color.Black.copy(alpha = 0.5f))
                .padding(horizontal = 5.dp, vertical = 1.dp)
        )
        if (picksText.isNotBlank()) {
            Text(
                picksText,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White.copy(alpha = 0.92f),
                maxLines = 1,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.Black.copy(alpha = 0.5f))
                    .padding(horizontal = 4.dp, vertical = 1.dp)
            )
        }
        Column(modifier = Modifier.align(Alignment.BottomStart).padding(5.dp)) {
            Text(
                name,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    rateText,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = if (up) Color(0xFF6BEA96) else Color(0xFFFF857C),
                    maxLines = 1,
                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                )
                Spacer(Modifier.width(3.dp))
                Text(role, fontSize = 10.sp, color = Color.White.copy(alpha = 0.82f), maxLines = 1, modifier = Modifier.padding(bottom = 1.dp))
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
            .heightIn(min = 54.dp)
            .clickable { onClick() }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(12.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = arco.text1, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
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
            .size(36.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(bg),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(19.dp))
    }
}

/** 右箭头：默认 16dp，对局行里用小一号的 14dp（[size]） */
@Composable
fun Chevron(modifier: Modifier = Modifier, size: Dp = 16.dp) {
    val arco = LocalArco.current
    Icon(
        Icons.AutoMirrored.Rounded.KeyboardArrowRight,
        contentDescription = null,
        tint = arco.text4,
        modifier = modifier.size(size)
    )
}

/**
 * 去掉箭头图标左右各 [bleed] 的布局宽度：箭头图标四周本来就是一圈透明留白，看得见的箭头只占中间一小条。
 * 图标照常画、只是向两侧各溢出 [bleed]（父布局不裁剪），两侧的间距不用再为透明留白买单。
 */
private fun Modifier.chevronBleed(bleed: Dp): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val shift = bleed.roundToPx()
    layout((placeable.width - shift * 2).coerceAtLeast(0), placeable.height) {
        placeable.placeRelative(-shift, 0)
    }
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
            .padding(horizontal = 16.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = arco.text2)
        Spacer(Modifier.height(6.dp))
        Text(text, fontSize = 13.sp, color = arco.text3, lineHeight = 20.sp, textAlign = TextAlign.Center)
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
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(arco.fill1)
            .border(0.5.dp, arco.border.copy(alpha = 0.65f), RoundedCornerShape(12.dp))
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        values.forEachIndexed { i, (label, value) ->
            if (i > 0) Box(Modifier.width(0.5.dp).height(26.dp).background(arco.border))
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    value,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = colors.getOrNull(i) ?: arco.text1,
                    maxLines = 1,
                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                )
                Spacer(Modifier.height(4.dp))
                Text(label, fontSize = 12.sp, color = arco.text3, maxLines = 1)
            }
        }
    }
}

/** 段位徽章用的内置图片：drawable-nodpi/rank_1..8.png + 冠绝百名 / 十名以内的 rank_8b / rank_8c.png，不依赖网络 */
private fun rankMedalDrawable(tier: Int, variant: String): Int = when (tier) {
    1 -> R.drawable.rank_1
    2 -> R.drawable.rank_2
    3 -> R.drawable.rank_3
    4 -> R.drawable.rank_4
    5 -> R.drawable.rank_5
    6 -> R.drawable.rank_6
    7 -> R.drawable.rank_7
    // OpenDota 的冠绝徽章：名次 1~10 用 8c，11~100 用 8b，其余 / 没有名次用 8
    else -> when (variant) {
        "c" -> R.drawable.rank_8c
        "b" -> R.drawable.rank_8b
        else -> R.drawable.rank_8
    }
}

/** 星图（drawable-nodpi/rank_star_1..5.png）：每张是一整幅 256 画布、顶部弧形排着 N 颗星的图，和徽章同尺寸叠放 */
private fun rankStarDrawable(stars: Int): Int = when (stars) {
    1 -> R.drawable.rank_star_1
    2 -> R.drawable.rank_star_2
    3 -> R.drawable.rank_star_3
    4 -> R.drawable.rank_star_4
    else -> R.drawable.rank_star_5
}

/**
 * 段位徽章：内置的段位图（rank_1..8，冠绝百名 / 十名以内用 rank_8b / rank_8c）+ 叠在上面的星图。
 * 星图 rank_star_1..5 是 OpenDota 的整图（256 画布、顶部弧形排着 N 颗星），要和徽章同尺寸、左上角对齐叠放
 * （和 OpenDota 的摆法一致，星星弧在徽章上沿），不能当成"一颗星"重复 N 次；冠绝没有星，有名次时在下面显示 #名次。
 * [rankTier] = 阶数（1~8）× 10 + 星数；未定级（< 10 或没有）时什么都不画。
 * 资料卡用 56dp，列表 / 对局行里用 14~22dp（见 [RankMedalRow]）。
 */
@Composable
fun RankMedal(rankTier: Int?, leaderboardRank: Int?, size: Dp = 56.dp, modifier: Modifier = Modifier) {
    val arco = LocalArco.current
    val tier = DotaMeta.rankMedalTier(rankTier) ?: return
    val stars = DotaMeta.rankMedalStars(rankTier)
    val variant = DotaMeta.rankMedalVariant(rankTier, leaderboardRank)
    val rank = leaderboardRank?.takeIf { it > 0 }
    Column(modifier.width(size), horizontalAlignment = Alignment.CenterHorizontally) {
        // 徽章和星图同尺寸、左上角对齐叠放（星图的 256 画布顶部弧形排着星，和 OpenDota 的摆法一致）
        Box(Modifier.size(size)) {
            Image(
                painter = painterResource(rankMedalDrawable(tier, variant)),
                contentDescription = DotaMeta.rankMedalLabel(rankTier, leaderboardRank),
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit
            )
            if (stars > 0) {
                Image(
                    painter = painterResource(rankStarDrawable(stars)),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit
                )
            }
        }
        if (tier == 8 && rank != null) {
            Text(
                text = "#$rank",
                fontSize = (size.value * 0.2f).coerceIn(9f, 11f).sp,
                fontWeight = FontWeight.Bold,
                color = arco.textRed,
                lineHeight = 11.sp,
                maxLines = 1
            )
        }
    }
}

/** 徽章 + 段位文字（资料卡、对局行、好友列表里用）：未定级时只画文字 */
@Composable
fun RankMedalRow(rankTier: Int?, leaderboardRank: Int?, text: String, size: Dp = 22.dp, modifier: Modifier = Modifier, textColor: Color? = null) {
    val arco = LocalArco.current
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (DotaMeta.rankMedalTier(rankTier) != null) RankMedal(rankTier, leaderboardRank, size)
        Text(text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = textColor ?: arco.goldText, maxLines = 1)
    }
}

/**
 * 对局行：英雄图（MVP 是金框带呼吸光晕）、英雄名和胜负、连胜标记，第二行是时间和开黑人数，右边是 KDA。
 * 行内左右留白 8dp；英雄图 / 中间 / KDA / 箭头之间各隔 8dp，箭头图标 14dp。
 * 四个字的英雄名 + 连胜标记在 360dp 宽的手机上也放得下，真放不下时只省略英雄名和第二行（连胜标记、KDA 不会被挤）。
 * 这一行里的文字不带字距（见 [rowTextStyle]），和网页端一样。
 */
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
    val rowText = rowTextStyle()
    val kdaText = rowText.copy(fontFeatureSettings = "tnum")
    val accentColor = if (m.win) arco.green else arco.red
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (m.win) arco.rowWin else arco.rowLoss)
            .border(0.75.dp, accentColor.copy(alpha = 0.22f), RoundedCornerShape(14.dp))
            .drawWithContent {
                drawContent()
                drawRect(
                    color = accentColor,
                    topLeft = Offset.Zero,
                    size = Size(3.dp.toPx(), size.height)
                )
            }
            .clickable { onClick() }
            .heightIn(min = 58.dp)
            .padding(start = 11.dp, end = 8.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 英雄图 48 × 28dp。MVP 不再在标题行里写文字标记：由图上的金框 + 光晕表示，省下的宽度留给英雄名
        HeroTile(m.heroShort, m.heroColorHex, m.heroIconUrl, width = 48.dp, height = 28.dp, mvp = m.mvp)
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    m.heroName,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = arco.text1,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = rowText,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Text(
                    if (m.win) "胜" else "负",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (m.win) arco.textGreen else arco.textRed,
                    style = rowText
                )
                if (streakText.isNotBlank()) {
                    Text(
                        streakText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (streakWin) arco.textGreen else arco.textRed,
                        maxLines = 1,
                        style = rowText,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (streakWin) arco.greenBg else arco.redBg)
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                }
            }
            Spacer(Modifier.height(3.dp))
            Text(whenText, fontSize = 12.sp, color = arco.text3, maxLines = 1, overflow = TextOverflow.Ellipsis, style = rowText)
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text("${m.kills} / ${m.deaths} / ${m.assists}", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = arco.text1, maxLines = 1, style = kdaText)
            Spacer(Modifier.height(3.dp))
            Text("KDA ${m.kdaText} · ${m.duration}", fontSize = 12.sp, color = arco.text3, maxLines = 1, style = kdaText)
        }
        Spacer(Modifier.width(8.dp))
        Chevron(Modifier.chevronBleed(4.dp), size = 14.dp)
    }
}

/**
 * 对局行里文字用的样式：其它都沿用页面上的默认样式，只把字距设为 0。
 * Material 的默认样式会给正文加 0.5sp 字距，它是每个字都加的固定宽度，一行十几个字就多出七八 dp；
 * 网页端这些文字没有字距。去掉它，四个字的英雄名 + 连胜标记、"10小时前 · 单排 · 超凡IV" 这一长串
 * 在 360dp 宽的手机上才放得下。
 */
@Composable
private fun rowTextStyle(): TextStyle = LocalTextStyle.current.copy(letterSpacing = 0.sp)
