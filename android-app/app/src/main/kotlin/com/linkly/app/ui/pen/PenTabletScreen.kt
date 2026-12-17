package com.linkly.app.ui.pen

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
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AutoFixNormal
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.ZoomIn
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.linkly.app.net.LinklyTransportManager
import com.linkly.app.pen.PenCanvasView
import com.linkly.app.pen.WritingZone
import com.linkly.app.ui.common.CornerQuickSwitcher
import com.linkly.app.ui.common.ImmersiveModeEffect
import com.linkly.app.ui.common.OrientationLockEffect
import com.linkly.app.ui.common.ScreenOrientationMode
import com.linkly.app.ui.home.LinklyRoute

@Composable
fun PenTabletScreen(
    transportManager: LinklyTransportManager,
    onSwitchRoute: (LinklyRoute) -> Unit,
    onBack: () -> Unit,
    showCornerSwitcher: Boolean = true,
    orientationMode: ScreenOrientationMode = ScreenOrientationMode.AUTO,
    onCycleOrientation: (() -> Unit)? = null
) {
    var localOrientation by remember { mutableStateOf(ScreenOrientationMode.AUTO) }
    val activeOrientation = if (onCycleOrientation != null) orientationMode else localOrientation

    if (showCornerSwitcher) {
        ImmersiveModeEffect()
        OrientationLockEffect(activeOrientation)
    }

    val transportState by transportManager.state.collectAsState()
    val pcAspect = remember(transportState.pcScreenWidth, transportState.pcScreenHeight) {
        (transportState.pcScreenWidth.toFloat() / transportState.pcScreenHeight.coerceAtLeast(1).toFloat())
            .coerceIn(0.6f, 3.2f)
    }

    DisposableEffect(Unit) {
        onDispose {
            transportManager.sendReleaseAll()
        }
    }

    var eraserActive by remember { mutableStateOf(false) }
    var writingZone by remember { mutableStateOf(WritingZone(enabled = false)) }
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
                view.writingZone = writingZone
            },
            modifier = Modifier.fillMaxSize()
        )

        if (showCornerSwitcher) {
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
        }

        // Bottom-left Pan-Pad precision WritingZone controls when active
        if (writingZone.enabled) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(10.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xB80D1424))
                    .border(1.dp, Color(0x3338BDF8), RoundedCornerShape(999.dp))
                    .padding(horizontal = 8.dp, vertical = 5.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Pan Left",
                    tint = Color(0xFF93C5FD),
                    modifier = Modifier.size(18.dp).clickable { writingZone = writingZone.pan(-0.1f, 0f) }
                )
                Icon(
                    imageVector = Icons.Rounded.ArrowUpward,
                    contentDescription = "Pan Up",
                    tint = Color(0xFF93C5FD),
                    modifier = Modifier.size(18.dp).clickable { writingZone = writingZone.pan(0f, -0.1f) }
                )
                Icon(
                    imageVector = Icons.Rounded.CenterFocusStrong,
                    contentDescription = "Center Zone",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp).clickable { writingZone = writingZone.centered() }
                )
                Icon(
                    imageVector = Icons.Rounded.ArrowDownward,
                    contentDescription = "Pan Down",
                    tint = Color(0xFF93C5FD),
                    modifier = Modifier.size(18.dp).clickable { writingZone = writingZone.pan(0f, 0.1f) }
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                    contentDescription = "Pan Right",
                    tint = Color(0xFF93C5FD),
                    modifier = Modifier.size(18.dp).clickable { writingZone = writingZone.pan(0.1f, 0f) }
                )
                Text(
                    text = "${(writingZone.scale * 100).toInt()}%",
                    color = Color(0xFF38BDF8),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .padding(start = 4.dp)
                        .clickable { writingZone = writingZone.cycleScale() }
                )
            }
        }

        // Minimal bottom-right floating Rotate + Pan-Pad + Eraser + Clear pill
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
                    .clickable {
                        if (onCycleOrientation != null) {
                            onCycleOrientation()
                        } else {
                            localOrientation = localOrientation.next()
                        }
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.ScreenRotation,
                    contentDescription = "Orientation",
                    tint = Color(0xFFCBD5E1),
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = activeOrientation.shortLabel,
                    color = Color(0xFFCBD5E1),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (writingZone.enabled) Color(0xFF0284C7) else Color.Transparent)
                    .clickable { writingZone = writingZone.copy(enabled = !writingZone.enabled) }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.ZoomIn,
                    contentDescription = "Pan-Pad Zone",
                    tint = if (writingZone.enabled) Color.White else Color(0xFFCBD5E1),
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = "Pan-Pad",
                    color = if (writingZone.enabled) Color.White else Color(0xFFCBD5E1),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )
            }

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
