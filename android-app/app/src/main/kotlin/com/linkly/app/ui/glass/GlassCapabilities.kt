package com.linkly.app.ui.glass

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.linkly.app.ui.theme.LinklyPalette

enum class BlurPreference { AUTO, ON, OFF }

data class GlassPolicy(
    val blurEnabled: Boolean,
    val reason: String
)

object GlassCapabilities {
    fun evaluate(
        context: Context,
        preference: BlurPreference,
        isMediaOrCanvasRoute: Boolean
    ): GlassPolicy {
        if (isMediaOrCanvasRoute) {
            return GlassPolicy(false, "Zero-blur rule over live media/canvas")
        }
        if (preference == BlurPreference.OFF) {
            return GlassPolicy(false, "Disabled in Appearance settings")
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return GlassPolicy(false, "API 29-30 translucent specular fallback")
        }
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        if (am?.isLowRamDevice == true) {
            return GlassPolicy(false, "Low-RAM device fallback")
        }
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (pm?.isPowerSaveMode == true) {
            return GlassPolicy(false, "Battery Saver active")
        }
        return GlassPolicy(true, "Liquid Glass active (API 31+)")
    }
}

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    blurEnabled: Boolean = true,
    cornerRadius: Dp = 24.dp,
    accentGlow: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    val bgBrush = if (blurEnabled) {
        Brush.verticalGradient(
            colors = listOf(LinklyPalette.GlassFillTop, LinklyPalette.GlassFillBottom)
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(LinklyPalette.GlassFallbackTop, LinklyPalette.GlassFallbackBottom)
        )
    }
    val borderBrush = Brush.linearGradient(
        colors = listOf(LinklyPalette.SpecularRimTopLeft, LinklyPalette.SpecularRimBottomRight)
    )

    val interactiveModifier = if (onClick != null) {
        Modifier.clickable(onClick = onClick)
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .clip(shape)
            .background(bgBrush, shape)
            .drawWithContent {
                drawContent()
                if (accentGlow) {
                    val glowTint = if (LinklyPalette.darkMode) Color(0x1C38BDF8) else Color(0x38FFFFFF)
                    drawRect(
                        brush = Brush.linearGradient(
                            colors = listOf(glowTint, Color.Transparent),
                            start = Offset.Zero,
                            end = Offset(size.width * 0.6f, size.height * 0.45f)
                        )
                    )
                }
            }
            .border(width = 1.5.dp, brush = borderBrush, shape = shape)
            .then(interactiveModifier),
        content = content
    )
}
