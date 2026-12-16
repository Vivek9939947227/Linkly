package com.linkly.app.ui.common

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linkly.app.net.ConnectionPhase
import com.linkly.app.net.LatencySnapshot
import com.linkly.app.net.LinklyTransportManager
import com.linkly.app.ui.home.LinklyRoute
import com.linkly.app.ui.keyboard.KeyboardScreen
import com.linkly.app.ui.pen.PenTabletScreen
import com.linkly.app.ui.theme.LinklyPalette
import com.linkly.app.ui.trackpad.TrackpadScreen
import kotlinx.coroutines.launch

private data class WorkspaceTabSpec(
    val title: String,
    val icon: ImageVector,
    val route: LinklyRoute
)

private val WORKSPACE_TABS = listOf(
    WorkspaceTabSpec("Keyboard", Icons.Rounded.Keyboard, LinklyRoute.KEYBOARD),
    WorkspaceTabSpec("Mouse", Icons.Rounded.TouchApp, LinklyRoute.MOUSE),
    WorkspaceTabSpec("Pen / Pan-Pad", Icons.Rounded.Draw, LinklyRoute.PEN)
)

@Composable
fun InputWorkspaceScreen(
    transportManager: LinklyTransportManager,
    initialPage: Int,
    showLatencyHud: Boolean,
    latency: LatencySnapshot,
    onBackHome: () -> Unit
) {
    ImmersiveModeEffect()

    val clampedInitial = initialPage.coerceIn(0, WORKSPACE_TABS.lastIndex)
    val pagerState = rememberPagerState(initialPage = clampedInitial, pageCount = { WORKSPACE_TABS.size })
    val scope = rememberCoroutineScope()
    val transportState by transportManager.state.collectAsState()
    var dragAccum by remember { mutableFloatStateOf(0f) }

    fun navigateToRoute(route: LinklyRoute) {
        val targetPage = WORKSPACE_TABS.indexOfFirst { it.route == route }.takeIf { it >= 0 } ?: 0
        scope.launch { pagerState.animateScrollToPage(targetPage) }
    }

    val targetStatusColor = when (transportState.phase) {
        ConnectionPhase.CONNECTED -> LinklyPalette.ConnectedEmerald
        ConnectionPhase.CONNECTING, ConnectionPhase.RECONNECTING -> Color(0xFFFBBF24)
        ConnectionPhase.DISCONNECTED -> Color(0xFFF87171)
    }
    val statusDotColor by animateColorAsState(
        targetValue = targetStatusColor,
        animationSpec = tween(250),
        label = "workspaceStatusDot"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LinklyPalette.ObsidianBg)
    ) {
        // Dedicated top swipe header bar (only area that accepts horizontal page swipes)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xF00A1121))
                .border(1.dp, Color(0x1EFFFFFF))
                .pointerInput(pagerState.currentPage) {
                    detectHorizontalDragGestures(
                        onDragStart = { dragAccum = 0f },
                        onHorizontalDrag = { _, dragAmount -> dragAccum += dragAmount },
                        onDragEnd = {
                            val threshold = 48f
                            if (dragAccum <= -threshold && pagerState.currentPage < WORKSPACE_TABS.lastIndex) {
                                scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
                            } else if (dragAccum >= threshold && pagerState.currentPage > 0) {
                                scope.launch { pagerState.animateScrollToPage(pagerState.currentPage - 1) }
                            }
                            dragAccum = 0f
                        }
                    )
                }
                .padding(horizontal = 8.dp, vertical = 6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = {
                        transportManager.sendReleaseAll()
                        onBackHome()
                    },
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(Icons.Rounded.Home, contentDescription = "Home", tint = Color.White, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(4.dp))
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .background(statusDotColor, CircleShape)
                        .semantics { contentDescription = transportState.statusLabel }
                )
            }

            // Accessible tappable tabs + smooth animated indicators
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0xFF131D33))
                        .padding(3.dp)
                ) {
                    WORKSPACE_TABS.forEachIndexed { idx, spec ->
                        val active = pagerState.currentPage == idx
                        val pillBg by animateColorAsState(
                            targetValue = if (active) LinklyPalette.AccentBlue else Color.Transparent,
                            animationSpec = tween(200),
                            label = "workspaceTabBg"
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(pillBg)
                                .heightIn(min = 38.dp)
                                .clickable(role = Role.Tab) {
                                    scope.launch { pagerState.animateScrollToPage(idx) }
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = spec.icon,
                                contentDescription = null,
                                tint = if (active) Color.White else Color(0xFF94A3B8),
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = spec.title,
                                color = if (active) Color.White else Color(0xFF94A3B8),
                                fontSize = 11.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
                            )
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    WORKSPACE_TABS.indices.forEach { idx ->
                        val active = pagerState.currentPage == idx
                        val dotWidth by animateDpAsState(
                            targetValue = if (active) 16.dp else 5.dp,
                            animationSpec = tween(200),
                            label = "workspaceDotWidth"
                        )
                        val dotColor by animateColorAsState(
                            targetValue = if (active) LinklyPalette.AccentBlue else Color(0xFF334155),
                            animationSpec = tween(200),
                            label = "workspaceDotColor"
                        )
                        Box(
                            modifier = Modifier
                                .size(width = dotWidth, height = 4.dp)
                                .clip(CircleShape)
                                .background(dotColor)
                        )
                    }
                }
            }

            Spacer(Modifier.width(24.dp))
        }

        // Gesture-isolated body: userScrollEnabled = false protects Touchpad & Pen Canvas drags
        HorizontalPager(
            state = pagerState,
            userScrollEnabled = false,
            beyondViewportPageCount = 0,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) { page ->
            when (page) {
                0 -> KeyboardScreen(
                    transportManager = transportManager,
                    showLatencyHud = showLatencyHud,
                    latency = latency,
                    onSwitchRoute = ::navigateToRoute,
                    onBack = onBackHome,
                    showCornerSwitcher = false
                )
                1 -> TrackpadScreen(
                    transportManager = transportManager,
                    showLatencyHud = showLatencyHud,
                    latency = latency,
                    onSwitchRoute = ::navigateToRoute,
                    onBack = onBackHome,
                    showCornerSwitcher = false
                )
                else -> PenTabletScreen(
                    transportManager = transportManager,
                    onSwitchRoute = ::navigateToRoute,
                    onBack = onBackHome,
                    showCornerSwitcher = false
                )
            }
        }
    }
}
