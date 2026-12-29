package com.d2pulse.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.d2pulse.app.domain.DotaMeta
import com.d2pulse.app.ui.theme.LocalArco

/*
 * 英雄资料 / 物品资料页面用的小零件（v1.5.0）：和 H5 的 hero / items 页面同一套版式规则——
 * 卡片标题 + 右侧说明、胶囊筛选片、分级标、变化幅度、虚线分隔的属性表、带图标的物品胶囊。
 */

/** 胶囊筛选片（段位 / 位置）：选中时主色底 + 主色字 + 主色描边；[leading] 放在文字前面（段位页签放徽章） */
@Composable
fun ArcoChip(
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
    onClick: () -> Unit
) {
    val arco = LocalArco.current
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (active) arco.blueBg else arco.card)
            .border(1.dp, if (active) arco.blue else arco.borderStrong, RoundedCornerShape(999.dp))
            .clickable { onClick() }
            .heightIn(min = 32.dp)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        leading?.invoke()
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            color = if (active) arco.blue else arco.text2,
            maxLines = 1
        )
    }
}

/** 卡片的标题行：左边标题，右边一行说明 */
@Composable
fun CardTitle(title: String, aside: String = "", modifier: Modifier = Modifier, titleSize: TextUnit = 16.sp) {
    val arco = LocalArco.current
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = titleSize, fontWeight = FontWeight.Bold, color = arco.text1, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (aside.isNotBlank()) Text(aside, fontSize = 12.sp, color = arco.text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** 分级标：T0 橙 / T1 蓝 / T2 绿 / T3 灰；场次不足没分级时显示 "—" */
@Composable
fun TierBadge(tier: String, modifier: Modifier = Modifier) {
    val (bg, fg) = when (tier) {
        "T0" -> tagColors(LocalArco.current, "orange")
        "T1" -> tagColors(LocalArco.current, "blue")
        "T2" -> tagColors(LocalArco.current, "green")
        "T3" -> tagColors(LocalArco.current, "gray")
        else -> tagColors(LocalArco.current, "gray")
    }
    Box(
        modifier = modifier
            .width(30.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .padding(vertical = 3.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(tier.ifEmpty { "—" }, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, color = fg, maxLines = 1)
    }
}

/** 胜率 / 选择率的变化（百分点 / 百分比）：升绿降红；没有数据或正好是 0 时不显示 */
@Composable
fun TrendText(value: Double?, modifier: Modifier = Modifier) {
    if (value == null || value == 0.0) return
    val arco = LocalArco.current
    val up = value > 0
    Text(
        text = (if (up) "+" else "") + DotaMeta.fmt1(value) + "%",
        fontSize = 10.sp,
        fontWeight = FontWeight.SemiBold,
        color = if (up) arco.textGreen else arco.textRed,
        maxLines = 1,
        modifier = modifier
    )
}

/** 细横条：胜率 / 选择率 / 场次占比 */
@Composable
fun RateBar(fraction: Float, color: Color, modifier: Modifier = Modifier, height: Dp = 4.dp) {
    val arco = LocalArco.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(999.dp))
            .background(arco.fill2)
    ) {
        Box(
            Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .fillMaxHeight()
                .background(color)
        )
    }
}

/** 虚线分隔：属性表每一行下面的一条 */
@Composable
fun DashedLine(modifier: Modifier = Modifier, color: Color = LocalArco.current.borderStrong) {
    Canvas(modifier.fillMaxWidth().height(1.dp)) {
        val dash = 4.dp.toPx()
        val step = dash * 2f
        var x = 0f
        while (x < size.width) {
            val end = minOf(x + dash, size.width)
            drawLine(color, Offset(x, 0f), Offset(end, 0f), strokeWidth = 1.dp.toPx())
            x += step
        }
    }
}

/** 要点列表："• 文字"，每行一条 */
@Composable
fun BulletList(
    lines: List<String>,
    modifier: Modifier = Modifier,
    color: Color = LocalArco.current.text2,
    bulletColor: Color = LocalArco.current.text4,
    fontSize: TextUnit = 12.sp,
    lineHeight: TextUnit = 18.sp
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        lines.forEach { line ->
            Row(verticalAlignment = Alignment.Top) {
                Text("•", fontSize = fontSize, color = bulletColor, lineHeight = lineHeight)
                Spacer(Modifier.width(6.dp))
                Text(line, fontSize = fontSize, color = color, lineHeight = lineHeight)
            }
        }
    }
}

/**
 * 两列的"名称 值"表格，每格下面一条虚线（H5 的 stat-grid2 / it-vals）。
 * [rows] 按行优先填进两列；[emphasize] 为 true 时值用粗体（属性表）。
 */
@Composable
fun InfoGrid(rows: List<Pair<String, String>>, modifier: Modifier = Modifier, emphasize: Boolean = true) {
    val arco = LocalArco.current
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        rows.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pair.forEach { (label, value) ->
                    Column(Modifier.weight(1f)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(label, fontSize = 12.sp, color = arco.text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                value, fontSize = 13.sp, fontWeight = if (emphasize) FontWeight.SemiBold else FontWeight.Normal,
                                color = arco.text1, maxLines = 1, modifier = Modifier.padding(start = 6.dp)
                            )
                        }
                        Spacer(Modifier.height(3.dp))
                        DashedLine()
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** 物品胶囊：小图标 + 名称（出装 / 合成需要 / 可以合成里用），点一下打开这件物品 */
@Composable
fun ItemChip(
    name: String,
    iconUrl: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: String = ""
) {
    val arco = LocalArco.current
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(arco.fill1)
            .clickable { onClick() }
            .padding(start = 4.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        ItemIcon(iconUrl, name, width = 26.dp, height = 20.dp, radius = 4.dp)
        Text(name, fontSize = 12.sp, color = arco.text1, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (trailing.isNotBlank()) Text(trailing, fontSize = 11.sp, color = arco.text3, maxLines = 1)
    }
}

/** 物品图标：有地址就显示图片，没有或加载失败时显示名字的前两个字 */
@Composable
fun ItemIcon(iconUrl: String, name: String, width: Dp, height: Dp, radius: Dp = 6.dp, modifier: Modifier = Modifier) {
    val arco = LocalArco.current
    val tileMod = modifier
        .size(width = width, height = height)
        .clip(RoundedCornerShape(radius))
        .background(arco.fill2)
    if (iconUrl.isNotBlank()) {
        coil.compose.SubcomposeAsyncImage(
            model = iconUrl,
            contentDescription = name,
            contentScale = ContentScale.Fit,
            modifier = tileMod,
            loading = { ItemFallback(name) },
            error = { ItemFallback(name) }
        )
    } else {
        Box(tileMod, contentAlignment = Alignment.Center) { ItemFallback(name) }
    }
}

@Composable
private fun ItemFallback(name: String) {
    val arco = LocalArco.current
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(name.take(2), color = arco.text3, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Clip)
    }
}

/** 一段说明文字（脚注）：12sp、次要色 */
@Composable
fun FootNote(text: String, modifier: Modifier = Modifier) {
    Text(text, fontSize = 12.sp, color = LocalArco.current.text3, lineHeight = 17.sp, modifier = modifier.padding(horizontal = 4.dp, vertical = 4.dp))
}

/** 让图片变灰（禁用的英雄格、不可点的东西） */
fun greyed(): ColorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

/** 搜索框：卡片里一行"放大镜 + 输入框"（和首页的查询栏同款），输入即筛选，不发请求 */
@Composable
fun ArcoSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier
) {
    val arco = LocalArco.current
    ArcoCard(modifier = modifier, padding = 6.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Rounded.Search, contentDescription = null, tint = arco.text3, modifier = Modifier.size(18.dp))
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text(placeholder, fontSize = 13.sp, color = arco.text3) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Color.Transparent,
                    unfocusedBorderColor = Color.Transparent
                )
            )
            if (value.isNotEmpty()) {
                Icon(
                    Icons.Rounded.Close,
                    contentDescription = "清除",
                    tint = arco.text3,
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .clickable { onValueChange("") }
                        .padding(2.dp)
                )
            }
        }
    }
}

/** 小方块里的按键字（技能图标右下角的 Q W E R） */
@Composable
fun KeyCap(text: String, modifier: Modifier = Modifier) {
    if (text.isEmpty()) return
    Text(
        text = text,
        fontSize = 10.sp,
        fontWeight = FontWeight.Bold,
        color = Color.White,
        maxLines = 1,
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(Color.Black.copy(alpha = 0.55f))
            .padding(horizontal = 3.dp, vertical = 1.dp)
    )
}
