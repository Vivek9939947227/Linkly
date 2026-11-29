package com.linkly.app.ui.pen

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixNormal
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.linkly.app.net.LinklyTransportManager
import com.linkly.app.pen.PenCanvasView
import com.linkly.app.ui.common.CornerQuickSwitcher
import com.linkly.app.ui.common.ImmersiveModeEffect
import com.linkly.app.ui.home.LinklyRoute

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Clean, distraction-free full-screen Pen Tablet:
 * - True immersive mode (status & navigation bars hidden via WindowInsetsControllerCompat)
 * - Landscape locked + 1:1 PC aspect-ratio lock + reliable TCP stroke delivery
 * - Zero blur over canvas, subtle top-right Corner Quick-Switcher, and minimal Eraser + Clear pill
 */
@Composable
fun PenTabletScreen(
    transportManager: LinklyTransportManager,
    onSwitchRoute: (LinklyRoute) -> Unit,
    onBack: () -> Unit
) {
    ImmersiveModeEffect()

    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val transportState by transportManager.state.collectAsState()
    val pcAspect = remember(transportState.pcScreenWidth, transportState.pcScreenHeight) {
        (transportState.pcScreenWidth.toFloat() / transportState.pcScreenHeight.coerceAtLeast(1).toFloat())
            .coerceIn(0.6f, 3.2f)
    }

    DisposableEffect(activity) {
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose {
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            transportManager.sendReleaseAll()
        }
    }

    var eraserActive by remember { mutableStateOf(false) }
    var canvasRef by remember { mutableStateOf<PenCanvasView?>(null) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF04070E))
    ) {
        AndroidView(
            factory = { ctx ->
                PenCanvasView(ctx, transportManager).apply {
                    canvasRef = this
                }
            },
            update = { view ->
                view.eraserActive = eraserActive
                view.pcAspectRatio = pcAspect
            },
            modifier = Modifier.fillMaxSize()
        )

        // Subtle floating top-right Corner Quick-Switcher (Pen <-> Touchpad <-> Keyboard + Home)
        CornerQuickSwitcher(
            activeRoute = LinklyRoute.PEN,
            onSwitchRoute = onSwitchRoute,
            onHome = {
                transportManager.sendReleaseAll()
                onBack()
            },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(10.dp)
        )

        // Minimal bottom-right floating Eraser + Clear pill
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(10.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(Color(0xB80D1424))
                .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(999.dp))
                .padding(horizontal = 8.dp, vertical = 5.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (eraserActive) Color(0xFF9F1239) else Color.Transparent)
                    .clickable { eraserActive = !eraserActive }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoFixNormal,
                    contentDescription = "Eraser",
                    tint = if (eraserActive) Color.White else Color(0xFFCBD5E1),
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = "Eraser",
                    color = if (eraserActive) Color.White else Color(0xFFCBD5E1),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable { canvasRef?.clearCanvas() }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "Clear",
                    tint = Color(0xFFCBD5E1),
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = "Clear",
                    color = Color(0xFFCBD5E1),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}
