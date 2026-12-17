package com.linkly.app.ui.common

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.linkly.app.ui.home.LinklyRoute
import com.linkly.app.ui.theme.LinklyPalette

enum class ScreenOrientationMode(val shortLabel: String) {
    AUTO("Auto"),
    PORTRAIT("Port"),
    LANDSCAPE("Land");

    fun next(): ScreenOrientationMode = when (this) {
        AUTO -> PORTRAIT
        PORTRAIT -> LANDSCAPE
        LANDSCAPE -> AUTO
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Unlocks full sensor rotation by default across Keyboard, Mouse Pad, and Pen Tab,
 * with instant 1-tap Portrait/Landscape lock switching and clean exit restoration.
 */
@Composable
fun OrientationLockEffect(mode: ScreenOrientationMode) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    DisposableEffect(activity, mode) {
        activity?.requestedOrientation = when (mode) {
            ScreenOrientationMode.AUTO -> ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
            ScreenOrientationMode.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            ScreenOrientationMode.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        onDispose {
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
}

/**
 * Enables true full-screen immersive mode hiding Android status & navigation bars
 * with transient swipe-to-reveal behavior, restoring system bars cleanly on exit.
 */
@Composable
fun ImmersiveModeEffect() {
    val view = LocalView.current
    DisposableEffect(view) {
        val window = view.context.findActivity()?.window
        val controller = if (window != null) WindowCompat.getInsetsController(window, view) else null
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())

        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

/**
 * Compact, subtle top-right floating pill for instant 1-tap switching between
 * Pen Tablet, Touchpad, Keyboard, and Home without returning to the Home grid.
 * Strictly zero backdrop blur so it stays safe over the front-buffered Pen surface.
 */
@Composable
fun CornerQuickSwitcher(
    activeRoute: LinklyRoute,
    onSwitchRoute: (LinklyRoute) -> Unit,
    onHome: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(LinklyPalette.HeaderBarBg)
            .border(1.dp, LinklyPalette.SpecularRimTopLeft, RoundedCornerShape(999.dp))
            .padding(horizontal = 5.dp, vertical = 4.dp)
    ) {
        SwitcherIcon(
            icon = Icons.Rounded.Draw,
            contentDescription = "Pen Tablet",
            selected = activeRoute == LinklyRoute.PEN,
            onClick = { if (activeRoute != LinklyRoute.PEN) onSwitchRoute(LinklyRoute.PEN) }
        )
        SwitcherIcon(
            icon = Icons.Rounded.TouchApp,
            contentDescription = "Touchpad",
            selected = activeRoute == LinklyRoute.MOUSE,
            onClick = { if (activeRoute != LinklyRoute.MOUSE) onSwitchRoute(LinklyRoute.MOUSE) }
        )
        SwitcherIcon(
            icon = Icons.Rounded.Keyboard,
            contentDescription = "Keyboard",
            selected = activeRoute == LinklyRoute.KEYBOARD,
            onClick = { if (activeRoute != LinklyRoute.KEYBOARD) onSwitchRoute(LinklyRoute.KEYBOARD) }
        )
        Box(
            modifier = Modifier
                .padding(horizontal = 2.dp)
                .width(1.dp)
                .height(16.dp)
                .background(LinklyPalette.DividerColor)
        )
        SwitcherIcon(
            icon = Icons.Rounded.Home,
            contentDescription = "Home",
            selected = false,
            onClick = onHome
        )
    }
}

@Composable
private fun SwitcherIcon(
    icon: ImageVector,
    contentDescription: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(if (selected) LinklyPalette.AccentBlue else Color.Transparent)
            .clickable(onClick = onClick)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (selected) Color.White else LinklyPalette.TextSecondary,
            modifier = Modifier.size(16.dp)
        )
    }
}
