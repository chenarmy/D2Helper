package com.d2pulse.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * 配色规则和网页 / 小程序一致：颜色只表达含义——金色 = 段位与天梯分（也是可点的主色），
 * 绿 / 红 = 胜 / 负（天辉 / 夜魇），紫 = AI 与特殊标记，其余都是暖灰。
 * [blue] / [blueBg] 是历史上沿用的字段名，现在存的是主色（金色）。
 */
@Immutable
data class ArcoPalette(
    val blue: Color,
    val blueBg: Color,
    val green: Color,
    val greenBg: Color,
    val red: Color,
    val redBg: Color,
    val orange: Color,
    val orangeBg: Color,
    val purple: Color,
    val purpleBg: Color,
    val canvas: Color,
    val card: Color,
    val fill1: Color,
    val fill2: Color,
    val fill3: Color,
    val border: Color,
    val borderStrong: Color,
    val text1: Color,
    val text2: Color,
    val text3: Color,
    val text4: Color,
    // 金色底（按钮、选中项）和它上面的深色字
    val accentFill: Color,
    val onAccent: Color,
    // 文字用的胜 / 负 / 段位色（对比度 ≥ 4.5:1）
    val textGreen: Color,
    val textRed: Color,
    val textOrange: Color,
    val goldText: Color,
    val gold: Color,
    // 对局行的胜负底色
    val rowWin: Color,
    val rowLoss: Color
)

val ArcoLight = ArcoPalette(
    blue = Color(0xFFA87F1F),
    blueBg = Color(0x38D9B65A),
    green = Color(0xFF2E9E4F),
    greenBg = Color(0xFFE6F4E9),
    red = Color(0xFFD4453A),
    redBg = Color(0xFFFBE9E7),
    orange = Color(0xFFC9780A),
    orangeBg = Color(0xFFFBEFD9),
    purple = Color(0xFF7A4DD6),
    purpleBg = Color(0xFFF1EBFC),
    canvas = Color(0xFFF6F4F1),
    card = Color(0xFFFFFFFF),
    fill1 = Color(0xFFF6F4F1),
    fill2 = Color(0xFFEFECE7),
    fill3 = Color(0xFFE2DDD6),
    border = Color(0xFFE9E5DF),
    borderStrong = Color(0xFFD3CDC4),
    text1 = Color(0xFF1A1715),
    text2 = Color(0xFF57504A),
    text3 = Color(0xFF8A8178),
    text4 = Color(0xFFCFC8BF),
    accentFill = Color(0xFFD9B65A),
    onAccent = Color(0xFF1C1508),
    textGreen = Color(0xFF1F7A3C),
    textRed = Color(0xFFB23328),
    textOrange = Color(0xFF95570A),
    goldText = Color(0xFF8A6A16),
    gold = Color(0xFFD9B65A),
    rowWin = Color(0x1A2E9E4F),
    rowLoss = Color(0x17D4453A)
)

val ArcoDark = ArcoPalette(
    blue = Color(0xFFE3B85C),
    blueBg = Color(0x29E3B85C),
    green = Color(0xFF6FBF4A),
    greenBg = Color(0x296FBF4A),
    red = Color(0xFFE0523F),
    redBg = Color(0x29E0523F),
    orange = Color(0xFFF0A93A),
    orangeBg = Color(0x29F0A93A),
    purple = Color(0xFFB9A0EE),
    purpleBg = Color(0x29B9A0EE),
    canvas = Color(0xFF120F0E),
    card = Color(0xFF1C1816),
    fill1 = Color(0xFF221E1B),
    fill2 = Color(0xFF2A2521),
    fill3 = Color(0xFF38312B),
    border = Color(0xFF332C27),
    borderStrong = Color(0xFF4A4038),
    text1 = Color(0xFFF4EEE6),
    text2 = Color(0xFFBFB3A6),
    text3 = Color(0xFF8C8177),
    text4 = Color(0x38FFF0D7),
    accentFill = Color(0xFFE3B85C),
    onAccent = Color(0xFF1C1508),
    textGreen = Color(0xFF8FD46A),
    textRed = Color(0xFFFF8A77),
    textOrange = Color(0xFFFFBD63),
    goldText = Color(0xFFF0D08A),
    gold = Color(0xFFE3B85C),
    rowWin = Color(0x1A6FBF4A),
    rowLoss = Color(0x1CE0523F)
)

val LocalArco = staticCompositionLocalOf { ArcoLight }

@Composable
fun D2PulseTheme(darkMode: Boolean, content: @Composable () -> Unit) {
    val palette = if (darkMode) ArcoDark else ArcoLight
    val scheme = if (darkMode) {
        darkColorScheme(
            primary = palette.accentFill,
            onPrimary = palette.onAccent,
            primaryContainer = palette.blueBg,
            onPrimaryContainer = palette.goldText,
            secondaryContainer = palette.purpleBg,
            onSecondaryContainer = palette.purple,
            background = palette.canvas,
            onBackground = palette.text1,
            surface = palette.card,
            onSurface = palette.text1,
            surfaceVariant = palette.fill2,
            onSurfaceVariant = palette.text2,
            surfaceContainer = palette.card,
            surfaceContainerHigh = palette.fill1,
            surfaceContainerHighest = palette.fill2,
            outline = palette.borderStrong,
            outlineVariant = palette.border,
            error = palette.textRed
        )
    } else {
        lightColorScheme(
            primary = palette.accentFill,
            onPrimary = palette.onAccent,
            primaryContainer = palette.blueBg,
            onPrimaryContainer = palette.goldText,
            secondaryContainer = palette.purpleBg,
            onSecondaryContainer = palette.purple,
            background = palette.canvas,
            onBackground = palette.text1,
            surface = palette.card,
            onSurface = palette.text1,
            surfaceVariant = palette.fill2,
            onSurfaceVariant = palette.text2,
            surfaceContainer = palette.card,
            surfaceContainerHigh = palette.fill1,
            surfaceContainerHighest = palette.fill2,
            outline = palette.borderStrong,
            outlineVariant = palette.border,
            error = palette.textRed
        )
    }

    CompositionLocalProvider(LocalArco provides palette) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
