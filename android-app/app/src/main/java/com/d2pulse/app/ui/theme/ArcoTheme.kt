package com.d2pulse.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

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
    val border: Color,
    val text1: Color,
    val text2: Color,
    val text3: Color
)

val ArcoLight = ArcoPalette(
    blue = Color(0xFF165DFF),
    blueBg = Color(0xFFE8F3FF),
    green = Color(0xFF00B42A),
    greenBg = Color(0xFFE8FFEA),
    red = Color(0xFFF53F3F),
    redBg = Color(0xFFFFECE8),
    orange = Color(0xFFFF7D00),
    orangeBg = Color(0xFFFFF7E8),
    purple = Color(0xFF722ED1),
    purpleBg = Color(0xFFF5E8FF),
    canvas = Color(0xFFF2F3F5),
    card = Color(0xFFFFFFFF),
    fill1 = Color(0xFFF7F8FA),
    fill2 = Color(0xFFF2F3F5),
    border = Color(0xFFE5E6EB),
    text1 = Color(0xFF1D2129),
    text2 = Color(0xFF4E5969),
    text3 = Color(0xFF86909C)
)

val ArcoDark = ArcoPalette(
    blue = Color(0xFF3C7EFF),
    blueBg = Color(0x2E3C7EFF),
    green = Color(0xFF23C343),
    greenBg = Color(0x2E23C343),
    red = Color(0xFFF76560),
    redBg = Color(0x2EF76560),
    orange = Color(0xFFFF9A2E),
    orangeBg = Color(0x2EFF9A2E),
    purple = Color(0xFFA871E3),
    purpleBg = Color(0x2EA871E3),
    canvas = Color(0xFF17171A),
    card = Color(0xFF232324),
    fill1 = Color(0xFF2A2A2C),
    fill2 = Color(0xFF313134),
    border = Color(0xFF333336),
    text1 = Color(0xEBFFFFFF),
    text2 = Color(0xB3FFFFFF),
    text3 = Color(0x7AFFFFFF)
)

val LocalArco = staticCompositionLocalOf { ArcoLight }

@Composable
fun D2PulseTheme(darkMode: Boolean, content: @Composable () -> Unit) {
    val palette = if (darkMode) ArcoDark else ArcoLight
    val scheme = if (darkMode) {
        darkColorScheme(
            primary = palette.blue,
            background = palette.canvas,
            surface = palette.card,
            onPrimary = Color.White,
            onBackground = palette.text1,
            onSurface = palette.text1
        )
    } else {
        lightColorScheme(
            primary = palette.blue,
            background = palette.canvas,
            surface = palette.card,
            onPrimary = Color.White,
            onBackground = palette.text1,
            onSurface = palette.text1
        )
    }

    CompositionLocalProvider(LocalArco provides palette) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
