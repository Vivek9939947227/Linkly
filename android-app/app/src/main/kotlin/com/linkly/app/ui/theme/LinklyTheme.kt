package com.linkly.app.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object LinklyPalette {
    var darkMode by mutableStateOf(false)

    val ObsidianBg: Color get() = if (darkMode) Color(0xFF050814) else Color(0xFFF8FAFC)
    val AuroraNavy: Color get() = if (darkMode) Color(0xFF0A1638) else Color(0xFFE0F2FE)
    val DeepSlateBg: Color get() = if (darkMode) Color(0xFF101E44) else Color(0xFFF5F3FF)

    val GlassFillTop: Color get() = if (darkMode) Color(0x2EFFFFFF) else Color(0xB8FFFFFF)
    val GlassFillBottom: Color get() = if (darkMode) Color(0x12FFFFFF) else Color(0x78FFFFFF)
    val GlassFallbackTop: Color get() = if (darkMode) Color(0xEC162447) else Color(0xF5FFFFFF)
    val GlassFallbackBottom: Color get() = if (darkMode) Color(0xF00B1228) else Color(0xECF1F5F9)

    val SpecularRimTopLeft: Color get() = if (darkMode) Color(0x5CFFFFFF) else Color(0xF2FFFFFF)
    val SpecularRimBottomRight: Color get() = if (darkMode) Color(0x24FFFFFF) else Color(0x99E2E8F0)

    val AccentBlue = Color(0xFF007AFF)
    val AccentCyan: Color get() = if (darkMode) Color(0xFF38BDF8) else Color(0xFF0284C7)
    val AccentViolet: Color get() = if (darkMode) Color(0xFF818CF8) else Color(0xFF7C3AED)
    val ConnectedEmerald: Color get() = if (darkMode) Color(0xFF34D399) else Color(0xFF059669)
    val WarningAmber: Color get() = if (darkMode) Color(0xFFFBBF24) else Color(0xFFD97706)
    val ErrorRose: Color get() = if (darkMode) Color(0xFFFCA5A5) else Color(0xFFE11D48)
    val ErrorRed = Color(0xFFEF4444)

    val TextPrimary: Color get() = if (darkMode) Color(0xFFF8FAFC) else Color(0xFF0F172A)
    val TextSecondary: Color get() = if (darkMode) Color(0xFFCBD5E1) else Color(0xFF475569)
    val TextMuted: Color get() = if (darkMode) Color(0xFF94A3B8) else Color(0xFF64748B)

    val SheetBg: Color get() = if (darkMode) Color(0xFF0A1432) else Color(0xFFF8FAFC)
    val HeaderBarBg: Color get() = if (darkMode) Color(0xDC0E1938) else Color(0xCCFFFFFF)
    val KeycapBg: Color get() = if (darkMode) Color(0xCC16254A) else Color(0xE6FFFFFF)
    val PillTrackBg: Color get() = if (darkMode) Color(0xB809122B) else Color(0xB8E2E8F0)
    val PillSurfaceBg: Color get() = if (darkMode) Color(0x26FFFFFF) else Color(0x9EFFFFFF)
    val DividerColor: Color get() = if (darkMode) Color(0x24FFFFFF) else Color(0x330F172A)
}

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF007AFF),
    secondary = Color(0xFF38BDF8),
    background = Color(0xFF0A1638),
    surface = Color(0xFF101E44),
    onBackground = Color(0xFFF8FAFC),
    onSurface = Color(0xFFF8FAFC)
)

private val LightScheme = lightColorScheme(
    primary = Color(0xFF007AFF),
    secondary = Color(0xFF0284C7),
    background = Color(0xFFE0F2FE),
    surface = Color(0xFFFFFFFF),
    onBackground = Color(0xFF0F172A),
    onSurface = Color(0xFF0F172A)
)

private val LinklyTypography = Typography(
    displaySmall = TextStyle(fontWeight = FontWeight.Bold, fontSize = 32.sp, letterSpacing = (-0.6).sp),
    headlineSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 21.sp, letterSpacing = (-0.2).sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 15.sp),
    bodyMedium = TextStyle(fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 18.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp)
)

@Composable
fun AuroraBackdrop(
    modifier: Modifier = Modifier,
    accentAlpha: Float = 1f,
    content: @Composable BoxScope.() -> Unit
) {
    val isDark = LinklyPalette.darkMode
    val a = accentAlpha.coerceIn(0.2f, 1f)
    val baseColors = if (isDark) {
        listOf(Color(0xFF0A1638), Color(0xFF122662), Color(0xFF060B1E))
    } else {
        listOf(Color(0xFFF8FAFC), Color(0xFFE0F2FE), Color(0xFFF5F3FF), Color(0xFFDBEAFE))
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(colors = baseColors))
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            if (isDark) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFF1D4ED8).copy(alpha = 0.44f * a), Color.Transparent),
                        center = Offset(w * 0.14f, h * 0.12f),
                        radius = w * 0.74f
                    ),
                    radius = w * 0.74f,
                    center = Offset(w * 0.14f, h * 0.12f)
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFF0284C7).copy(alpha = 0.34f * a), Color.Transparent),
                        center = Offset(w * 0.88f, h * 0.32f),
                        radius = w * 0.66f
                    ),
                    radius = w * 0.66f,
                    center = Offset(w * 0.88f, h * 0.32f)
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFF4F46E5).copy(alpha = 0.34f * a), Color.Transparent),
                        center = Offset(w * 0.45f, h * 0.86f),
                        radius = w * 0.70f
                    ),
                    radius = w * 0.70f,
                    center = Offset(w * 0.45f, h * 0.86f)
                )
            } else {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFF38BDF8).copy(alpha = 0.32f * a), Color.Transparent),
                        center = Offset(w * 0.16f, h * 0.12f),
                        radius = w * 0.72f
                    ),
                    radius = w * 0.72f,
                    center = Offset(w * 0.16f, h * 0.12f)
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFFC4B5FD).copy(alpha = 0.36f * a), Color.Transparent),
                        center = Offset(w * 0.88f, h * 0.34f),
                        radius = w * 0.66f
                    ),
                    radius = w * 0.66f,
                    center = Offset(w * 0.88f, h * 0.34f)
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFF93C5FD).copy(alpha = 0.34f * a), Color.Transparent),
                        center = Offset(w * 0.42f, h * 0.85f),
                        radius = w * 0.70f
                    ),
                    radius = w * 0.70f,
                    center = Offset(w * 0.42f, h * 0.85f)
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFFFEF3C7).copy(alpha = 0.42f * a), Color.Transparent),
                        center = Offset(w * 0.22f, h * 0.56f),
                        radius = w * 0.48f
                    ),
                    radius = w * 0.48f,
                    center = Offset(w * 0.22f, h * 0.56f)
                )
            }
        }
        content()
    }
}

@Composable
fun LinklyTheme(
    darkTheme: Boolean = LinklyPalette.darkMode,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkScheme else LightScheme,
        typography = LinklyTypography,
        content = content
    )
}
