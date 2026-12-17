package com.linkly.app.ui.trackpad

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linkly.app.input.TrackpadAccelerator
import com.linkly.app.net.LatencySnapshot
import com.linkly.app.net.LinklyTransportManager
import com.linkly.app.ui.common.CornerQuickSwitcher
import com.linkly.app.ui.common.ImmersiveModeEffect
import com.linkly.app.ui.common.OrientationLockEffect
import com.linkly.app.ui.common.ScreenOrientationMode
import com.linkly.app.ui.home.LinklyRoute
import com.linkly.app.ui.hud.LatencyHudOverlay
import com.linkly.app.ui.theme.AuroraBackdrop
import com.linkly.app.ui.theme.LinklyPalette
import com.linkly.protocol.BinaryCodec
import com.linkly.protocol.MessageType
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun TrackpadScreen(
    transportManager: LinklyTransportManager,
    showLatencyHud: Boolean,
    latency: LatencySnapshot,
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

    var sensitivity by remember { mutableFloatStateOf(1.25f) }
    var dragLock by remember { mutableStateOf(false) }
    var buttonMask by remember { mutableIntStateOf(0) }
    var gestureHint by remember { mutableStateOf("1-finger move/tap · 2-finger scroll & right-click") }

    fun sendMouse(dx: Short = 0, dy: Short = 0, wheelV: Short = 0, wheelH: Short = 0, buttons: Int = buttonMask) {
        val effectiveButtons = if (dragLock) buttons or 0x01 else buttons
        val payload = BinaryCodec.encodeMouse(dx, dy, wheelV, wheelH, effectiveButtons)
        transportManager.enqueueEncrypted(MessageType.MOUSE, payload)
    }

    AuroraBackdrop {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = if (showCornerSwitcher) 156.dp else 0.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Touchpad", color = LinklyPalette.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text(
                        text = gestureHint,
                        color = LinklyPalette.AccentCyan,
                        fontSize = 11.5.sp,
                        maxLines = 1
                    )
                }
                if (showCornerSwitcher || onCycleOrientation != null) {
                    FilterChip(
                        selected = activeOrientation != ScreenOrientationMode.AUTO,
                        onClick = {
                            if (onCycleOrientation != null) onCycleOrientation()
                            else localOrientation = localOrientation.next()
                        },
                        shape = RoundedCornerShape(999.dp),
                        label = { Text(activeOrientation.shortLabel, fontSize = 11.sp) }
                    )
                }
            }

            if (showLatencyHud) {
                Spacer(Modifier.height(8.dp))
                LatencyHudOverlay(snapshot = latency)
            }

            Spacer(Modifier.height(10.dp))

            val padShape = RoundedCornerShape(26.dp)
            // Edge-to-edge full-screen Liquid Glass multi-touch precision trackpad surface
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(padShape)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(LinklyPalette.GlassFillTop, LinklyPalette.GlassFillBottom)
                        ),
                        padShape
                    )
                    .border(
                        width = 1.5.dp,
                        brush = Brush.linearGradient(
                            colors = listOf(LinklyPalette.SpecularRimTopLeft, LinklyPalette.SpecularRimBottomRight)
                        ),
                        shape = padShape
                    )
                    .pointerInput(sensitivity, dragLock) {
                        awaitPointerEventScope {
                            var downTimeMs = 0L
                            var maxPointers = 0
                            var movedDist = 0f
                            var scrollAccumY = 0f
                            var scrollAccumX = 0f

                            while (true) {
                                val event = awaitPointerEvent()
                                val active = event.changes.filter { it.pressed }
                                val count = active.size

                                if (count > 0 && maxPointers == 0) {
                                    downTimeMs = System.currentTimeMillis()
                                    movedDist = 0f
                                    scrollAccumY = 0f
                                    scrollAccumX = 0f
                                }
                                if (count > maxPointers) maxPointers = count

                                if (count == 1) {
                                    val change = active[0]
                                    val delta = change.position - change.previousPosition
                                    movedDist += abs(delta.x) + abs(delta.y)
                                    if (abs(delta.x) > 0.1f || abs(delta.y) > 0.1f) {
                                        val (dx, dy) = TrackpadAccelerator.scale(delta.x, delta.y, sensitivity)
                                        sendMouse(dx = dx, dy = dy)
                                        gestureHint = "Move dx=$dx dy=$dy"
                                    }
                                    change.consume()
                                } else if (count >= 2) {
                                    val avgDx = active.map { it.position.x - it.previousPosition.x }.average().toFloat()
                                    val avgDy = active.map { it.position.y - it.previousPosition.y }.average().toFloat()
                                    movedDist += abs(avgDx) + abs(avgDy)
                                    scrollAccumY += avgDy
                                    scrollAccumX += avgDx

                                    val stepV = (scrollAccumY / 26f).roundToInt()
                                    val stepH = (scrollAccumX / 26f).roundToInt()
                                    if (stepV != 0 || stepH != 0) {
                                        scrollAccumY -= stepV * 26f
                                        scrollAccumX -= stepH * 26f
                                        sendMouse(wheelV = (-stepV).toShort(), wheelH = stepH.toShort())
                                        gestureHint = "Scroll V=${-stepV} H=$stepH"
                                    }
                                    active.forEach { it.consume() }
                                } else if (maxPointers > 0) {
                                    val elapsed = System.currentTimeMillis() - downTimeMs
                                    if (elapsed < 220L && movedDist < 18f) {
                                        if (maxPointers == 1) {
                                            sendMouse(buttons = buttonMask or 0x01)
                                            sendMouse(buttons = buttonMask and 0x01.inv())
                                            gestureHint = "Left Click (1-finger tap)"
                                        } else if (maxPointers >= 2) {
                                            sendMouse(buttons = buttonMask or 0x02)
                                            sendMouse(buttons = buttonMask and 0x02.inv())
                                            gestureHint = "Right Click (2-finger tap)"
                                        }
                                    }
                                    maxPointers = 0
                                }
                            }
                        }
                    }
            ) {
                Text(
                    text = "Multi-Touch Trackpad",
                    color = LinklyPalette.TextMuted,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            Spacer(Modifier.height(10.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                MouseHoldButton(
                    label = "Left",
                    modifier = Modifier.weight(1f),
                    onPressChanged = { down ->
                        buttonMask = if (down) buttonMask or 0x01 else buttonMask and 0x01.inv()
                        sendMouse(buttons = buttonMask)
                    }
                )
                MouseHoldButton(
                    label = "Middle",
                    modifier = Modifier.weight(0.7f),
                    onPressChanged = { down ->
                        buttonMask = if (down) buttonMask or 0x04 else buttonMask and 0x04.inv()
                        sendMouse(buttons = buttonMask)
                    }
                )
                MouseHoldButton(
                    label = "Right",
                    modifier = Modifier.weight(1f),
                    onPressChanged = { down ->
                        buttonMask = if (down) buttonMask or 0x02 else buttonMask and 0x02.inv()
                        sendMouse(buttons = buttonMask)
                    }
                )
            }

            Spacer(Modifier.height(6.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                FilterChip(
                    selected = dragLock,
                    onClick = {
                        dragLock = !dragLock
                        sendMouse(buttons = if (dragLock) buttonMask or 0x01 else buttonMask and 0x01.inv())
                    },
                    shape = RoundedCornerShape(999.dp),
                    label = { Text(if (dragLock) "Drag: ON" else "Drag", fontSize = 11.sp) }
                )
                Text(
                    text = "%.2fx".format(sensitivity),
                    color = LinklyPalette.TextSecondary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp
                )
                Slider(
                    value = sensitivity,
                    onValueChange = { sensitivity = it },
                    valueRange = 0.5f..2.4f,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        if (showCornerSwitcher) {
            CornerQuickSwitcher(
                activeRoute = LinklyRoute.MOUSE,
                onSwitchRoute = { next ->
                    dragLock = false
                    buttonMask = 0
                    onSwitchRoute(next)
                },
                onHome = {
                    dragLock = false
                    buttonMask = 0
                    transportManager.sendReleaseAll()
                    onBack()
                },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp)
            )
        }
    }
}

@Composable
private fun MouseHoldButton(
    label: String,
    modifier: Modifier = Modifier,
    onPressChanged: (Boolean) -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    LaunchedEffect(pressed) {
        onPressChanged(pressed)
    }

    val shape = RoundedCornerShape(999.dp)
    Button(
        onClick = {},
        interactionSource = interaction,
        shape = shape,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (pressed) LinklyPalette.AccentBlue else LinklyPalette.KeycapBg
        ),
        modifier = modifier
            .height(50.dp)
            .border(1.dp, LinklyPalette.SpecularRimTopLeft, shape)
    ) {
        Text(
            text = label,
            color = if (pressed) Color.White else LinklyPalette.TextPrimary,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp
        )
    }
}
