package com.linkly.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object LinklyPalette {
    val ObsidianBg = Color(0xFF070B14)
    val DeepSlateBg = Color(0xFF0D1424)
    val GlassFillDark = Color(0x18FFFFFF)
    val GlassFallbackDark = Color(0xEB131C2E)
    val GlassBorderDark = Color(0x26FFFFFF)
    val GlassHighlightDark = Color(0x38FFFFFF)
    val AccentBlue = Color(0xFF3B82F6)
    val AccentCyan = Color(0xFF38BDF8)
    val ConnectedEmerald = Color(0xFF34D399)
    val TextPrimary = Color(0xFFF8FAFC)
    val TextSecondary = Color(0xFF94A3B8)
}

private val DarkScheme = darkColorScheme(
    primary = LinklyPalette.AccentBlue,
    secondary = LinklyPalette.AccentCyan,
    background = LinklyPalette.ObsidianBg,
    surface = LinklyPalette.DeepSlateBg,
    onBackground = LinklyPalette.TextPrimary,
    onSurface = LinklyPalette.TextPrimary
)

private val LightScheme = lightColorScheme(
    primary = Color(0xFF2563EB),
    background = Color(0xFFF4F6FA),
    surface = Color(0xFFFFFFFF),
    onBackground = Color(0xFF0F172A),
    onSurface = Color(0xFF0F172A)
)

private val LinklyTypography = Typography(
    displaySmall = TextStyle(fontWeight = FontWeight.Bold, fontSize = 32.sp, letterSpacing = (-0.5).sp),
    headlineSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 20.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 15.sp),
    bodyMedium = TextStyle(fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 18.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp)
)

@Composable
fun LinklyTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkScheme else LightScheme,
        typography = LinklyTypography,
        content = content
    )
}
