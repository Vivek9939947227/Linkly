package com.linkly.app.ui.theme

import android.content.Context
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

enum class LinklyThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark")
}

object LinklyPalette {
    var themeMode by mutableStateOf(LinklyThemeMode.SYSTEM)
    var darkMode by mutableStateOf(false)

    val ObsidianBg: Color get() = if (darkMode) Color(0xFF202020) else Color(0xFFF3F3F3)
    val AuroraNavy: Color get() = if (darkMode) Color(0xFF202020) else Color(0xFFF3F3F3)
    val DeepSlateBg: Color get() = if (darkMode) Color(0xFF2B2B2B) else Color(0xFFFFFFFF)

    val GlassFillTop: Color get() = if (darkMode) Color(0xFF2B2B2B) else Color(0xFFFFFFFF)
    val GlassFillBottom: Color get() = if (darkMode) Color(0xFF2B2B2B) else Color(0xFFFFFFFF)
    val GlassFallbackTop: Color get() = if (darkMode) Color(0xFF2B2B2B) else Color(0xFFFFFFFF)
    val GlassFallbackBottom: Color get() = if (darkMode) Color(0xFF252525) else Color(0xFFF9F9F9)

    val SpecularRimTopLeft: Color get() = if (darkMode) Color(0xFF383838) else Color(0xFFE5E5E5)
    val SpecularRimBottomRight: Color get() = if (darkMode) Color(0xFF383838) else Color(0xFFE5E5E5)

    val AccentBlue: Color get() = if (darkMode) Color(0xFF60CDFF) else Color(0xFF0067C0)
    val AccentOnBlue: Color get() = if (darkMode) Color(0xFF001E2E) else Color.White
    val AccentCyan: Color get() = if (darkMode) Color(0xFF60CDFF) else Color(0xFF0078D4)
    val AccentViolet: Color get() = if (darkMode) Color(0xFF60CDFF) else Color(0xFF0067C0)
    val ConnectedEmerald: Color get() = if (darkMode) Color(0xFF6CCB5F) else Color(0xFF0F7B0F)
    val WarningAmber: Color get() = if (darkMode) Color(0xFFFCE100) else Color(0xFF9D5D00)
    val ErrorRose: Color get() = if (darkMode) Color(0xFFFF99A4) else Color(0xFFC42B1C)
    val ErrorRed = Color(0xFFC42B1C)

    val TextPrimary: Color get() = if (darkMode) Color(0xFFFFFFFF) else Color(0xFF1A1A1A)
    val TextSecondary: Color get() = if (darkMode) Color(0xFFB3B3B3) else Color(0xFF5D5D5D)
    val TextMuted: Color get() = if (darkMode) Color(0xFF8A8A8A) else Color(0xFF6E6E6E)

    val SheetBg: Color get() = if (darkMode) Color(0xFF202020) else Color(0xFFF3F3F3)
    val HeaderBarBg: Color get() = if (darkMode) Color(0xF52B2B2B) else Color(0xF5F3F3F3)
    val KeycapBg: Color get() = if (darkMode) Color(0xFF323232) else Color(0xFFFFFFFF)
    val PillTrackBg: Color get() = if (darkMode) Color(0xFF323232) else Color(0xFFEBEBEB)
    val PillSurfaceBg: Color get() = if (darkMode) Color(0xFF2B2B2B) else Color(0xFFFFFFFF)
    val DividerColor: Color get() = if (darkMode) Color(0xFF383838) else Color(0xFFE5E5E5)
    val SubtleHoverBg: Color get() = if (darkMode) Color(0xFF353535) else Color(0xFFF5F5F5)
}

@Composable
fun resolveIsDarkTheme(): Boolean {
    val systemDark = isSystemInDarkTheme()
    return when (LinklyPalette.themeMode) {
        LinklyThemeMode.SYSTEM -> systemDark
        LinklyThemeMode.LIGHT -> false
        LinklyThemeMode.DARK -> true
    }
}

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF60CDFF),
    secondary = Color(0xFF60CDFF),
    background = Color(0xFF202020),
    surface = Color(0xFF2B2B2B),
    onBackground = Color(0xFFFFFFFF),
    onSurface = Color(0xFFFFFFFF)
)

private val LightScheme = lightColorScheme(
    primary = Color(0xFF0067C0),
    secondary = Color(0xFF0078D4),
    background = Color(0xFFF3F3F3),
    surface = Color(0xFFFFFFFF),
    onBackground = Color(0xFF1A1A1A),
    onSurface = Color(0xFF1A1A1A)
)

private val LinklyTypography = Typography(
    displaySmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 28.sp, letterSpacing = (-0.4).sp),
    headlineSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 20.sp, letterSpacing = (-0.2).sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 15.sp),
    bodyMedium = TextStyle(fontWeight = FontWeight.Normal, fontSize = 13.5.sp, lineHeight = 19.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp)
)

fun isReducedMotionEnabled(context: Context): Boolean {
    return runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)
}

@Composable
fun AuroraBackdrop(
    modifier: Modifier = Modifier,
    accentAlpha: Float = 1f,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(LinklyPalette.ObsidianBg)
    ) {
        content()
    }
}

@Composable
fun LinklyTheme(
    darkTheme: Boolean = resolveIsDarkTheme(),
    content: @Composable () -> Unit
) {
    LinklyPalette.darkMode = darkTheme
    MaterialTheme(
        colorScheme = if (darkTheme) DarkScheme else LightScheme,
        typography = LinklyTypography,
        content = content
    )
}
