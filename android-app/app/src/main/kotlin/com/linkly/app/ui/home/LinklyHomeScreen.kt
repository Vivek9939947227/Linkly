package com.linkly.app.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Mouse
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linkly.app.net.ConnectionPhase
import com.linkly.app.net.LatencySnapshot
import com.linkly.app.net.LinklyTransportManager
import com.linkly.app.net.TransportMode
import com.linkly.app.ui.common.InputWorkspaceScreen
import com.linkly.app.ui.files.FileShareScreen
import com.linkly.app.ui.glass.BlurPreference
import com.linkly.app.ui.glass.GlassCapabilities
import com.linkly.app.ui.glass.GlassCard
import com.linkly.app.ui.hud.LatencyHudOverlay
import com.linkly.app.ui.pairing.PairingSheet
import com.linkly.app.ui.theme.LinklyPalette
import com.linkly.app.ui.webcam.WebcamScreen
import com.linkly.protocol.RemotePairingParser

enum class LinklyRoute(val title: String, val subtitle: String, val icon: ImageVector) {
    PEN("Pen / Pan-Pad", "Full-screen low-latency ink & zone", Icons.Rounded.Draw),
    KEYBOARD("Keyboard", "Confirmed delivery + Gboard sync", Icons.Rounded.Keyboard),
    MOUSE("Mouse / Trackpad", "Full-screen multi-touch", Icons.Rounded.Mouse),
    FILES("File Share", "SHA-256 Pause/Resume transfer", Icons.Rounded.UploadFile),
    WEBCAM("Webcam", "Camera2 virtual feed", Icons.Rounded.CameraAlt),
    SETTINGS("Settings", "Relay URL, glass & failover", Icons.Rounded.Settings)
}

@Composable
fun LinklyAppRoot(transportManager: LinklyTransportManager) {
    val context = LocalContext.current
    val transportState by transportManager.state.collectAsState()
    var activeRoute by remember { mutableStateOf<LinklyRoute?>(null) }
    var showPairingSheet by remember { mutableStateOf(false) }
    var blurPref by remember { mutableStateOf(BlurPreference.AUTO) }
    var showLatencyHud by remember { mutableStateOf(true) }

    val isMediaOrCanvas = activeRoute == LinklyRoute.PEN ||
        activeRoute == LinklyRoute.WEBCAM
    val policy = remember(blurPref, isMediaOrCanvas) {
        GlassCapabilities.evaluate(context, blurPref, isMediaOrCanvas)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF13254A),
                        Color(0xFF0A1121),
                        LinklyPalette.ObsidianBg
                    ),
                    radius = 1200f
                )
            )
    ) {
        if (activeRoute == null) {
            LinklyHomeContent(
                transportLabel = transportState.statusLabel,
                phase = transportState.phase,
                mode = transportState.mode,
                latency = transportState.latency,
                showLatencyHud = showLatencyHud,
                blurEnabled = policy.blurEnabled,
                onSelectRoute = { activeRoute = it },
                onOpenPairSheet = { showPairingSheet = true },
                onDisconnect = { transportManager.disconnectByUser() }
            )
        } else if (
            activeRoute == LinklyRoute.KEYBOARD ||
            activeRoute == LinklyRoute.MOUSE ||
            activeRoute == LinklyRoute.PEN
        ) {
            val initialPage = when (activeRoute) {
                LinklyRoute.KEYBOARD -> 0
                LinklyRoute.MOUSE -> 1
                else -> 2
            }
            InputWorkspaceScreen(
                transportManager = transportManager,
                initialPage = initialPage,
                showLatencyHud = showLatencyHud,
                latency = transportState.latency,
                onBackHome = { activeRoute = null }
            )
        } else if (activeRoute == LinklyRoute.FILES) {
            FileShareScreen(
                transportManager = transportManager,
                showLatencyHud = showLatencyHud,
                latency = transportState.latency,
                onBack = { activeRoute = null }
            )
        } else if (activeRoute == LinklyRoute.WEBCAM) {
            WebcamScreen(
                transportManager = transportManager,
                showLatencyHud = showLatencyHud,
                latency = transportState.latency,
                onBack = { activeRoute = null }
            )
        } else {
            FeatureShellScreen(
                route = activeRoute!!,
                blurPref = blurPref,
                showLatencyHud = showLatencyHud,
                policyReason = policy.reason,
                latency = transportState.latency,
                phase = transportState.phase,
                savedRelayUrl = transportManager.getRelayUrl(),
                hasRemoteTrust = transportManager.hasSavedRemoteCredentials(),
                onSaveRelayUrl = { url -> transportManager.setRelayUrl(url) },
                onSmartAutoFailover = { transportManager.connectSmartAutoFailover() },
                onToggleBlur = { enabled ->
                    blurPref = if (enabled) BlurPreference.AUTO else BlurPreference.OFF
                },
                onToggleHud = { showLatencyHud = it },
                onSendPing = { transportManager.sendPingNow() },
                onDisconnect = { transportManager.disconnectByUser() },
                onBack = { activeRoute = null }
            )
        }

        if (showPairingSheet) {
            PairingSheet(
                currentStatus = transportState.statusLabel,
                isActiveOrReconnecting = transportState.phase != ConnectionPhase.DISCONNECTED,
                savedPairingUri = transportManager.getSavedPairingUri(),
                savedRelayUrl = transportManager.getRelayUrl(),
                hasSavedRemoteSession = transportManager.hasSavedRemoteCredentials(),
                onConnectUsb = { transportManager.connectUsbAdbReverse() },
                onConnectWifi = { info ->
                    transportManager.connectWifi(info.host, info.port, info.fingerprintSha256, info.pcName)
                },
                onConnectRemoteCode = { relayUrl, code, expectedFp, pcName ->
                    transportManager.connectRemoteWithCode(relayUrl, code, expectedFp, pcName)
                },
                onSmartAutoFailover = { transportManager.connectSmartAutoFailover() },
                onOpenSettings = {
                    showPairingSheet = false
                    activeRoute = LinklyRoute.SETTINGS
                },
                onDisconnect = { transportManager.disconnectByUser() },
                onUnpair = { transportManager.unpair() },
                onDismiss = { showPairingSheet = false }
            )
        }
    }
}

@Composable
private fun LinklyHomeContent(
    transportLabel: String,
    phase: ConnectionPhase,
    mode: TransportMode,
    latency: LatencySnapshot,
    showLatencyHud: Boolean,
    blurEnabled: Boolean,
    onSelectRoute: (LinklyRoute) -> Unit,
    onOpenPairSheet: () -> Unit,
    onDisconnect: () -> Unit
) {
    val gridState = rememberLazyGridState()
    val collapsed by remember {
        derivedStateOf {
            gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 72
        }
    }
    val statusDotColor = when (phase) {
        ConnectionPhase.CONNECTED -> LinklyPalette.ConnectedEmerald
        ConnectionPhase.RECONNECTING, ConnectionPhase.CONNECTING -> Color(0xFFFBBF24)
        ConnectionPhase.DISCONNECTED -> Color(0xFF94A3B8)
    }
    val transportIcon = when (mode) {
        TransportMode.USB_TCP -> Icons.Rounded.Usb
        TransportMode.WIFI_UDP -> Icons.Rounded.Wifi
        TransportMode.REMOTE_WSS -> Icons.Rounded.Public
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            state = gridState,
            contentPadding = PaddingValues(
                start = 20.dp,
                end = 20.dp,
                top = 68.dp,
                bottom = 112.dp
            ),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxSize().statusBarsPadding()
        ) {
            item(span = { GridItemSpan(2) }) {
                Column(modifier = Modifier.padding(bottom = 8.dp)) {
                    Text(
                        text = "Linkly",
                        style = MaterialTheme.typography.displaySmall,
                        color = LinklyPalette.TextPrimary
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        GlassCard(
                            blurEnabled = blurEnabled,
                            cornerRadius = 999.dp,
                            onClick = onOpenPairSheet,
                            modifier = Modifier.weight(1f, fill = false)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .background(statusDotColor, CircleShape)
                                )
                                Spacer(Modifier.width(8.dp))
                                Icon(
                                    imageVector = transportIcon,
                                    contentDescription = null,
                                    tint = LinklyPalette.AccentCyan,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = transportLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = LinklyPalette.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        if (phase != ConnectionPhase.DISCONNECTED) {
                            OutlinedButton(
                                onClick = onDisconnect,
                                shape = RoundedCornerShape(999.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.height(34.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.LinkOff,
                                    contentDescription = "Disconnect",
                                    tint = Color(0xFFFCA5A5),
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("Disconnect", color = Color(0xFFFCA5A5), fontSize = 11.sp)
                            }
                        }
                    }

                    if (showLatencyHud) {
                        Spacer(Modifier.height(12.dp))
                        LatencyHudOverlay(snapshot = latency)
                    }
                }
            }

            items(LinklyRoute.entries) { tile ->
                GlassCard(
                    blurEnabled = blurEnabled,
                    cornerRadius = 24.dp,
                    onClick = { onSelectRoute(tile) },
                    modifier = Modifier.height(148.dp)
                ) {
                    Column(
                        verticalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(42.dp)
                                .background(Color(0x283B82F6), RoundedCornerShape(14.dp))
                        ) {
                            Icon(
                                imageVector = tile.icon,
                                contentDescription = tile.title,
                                tint = Color(0xFF93C5FD),
                                modifier = Modifier.size(22.dp)
                            )
                        }

                        Column {
                            Text(
                                text = tile.title,
                                style = MaterialTheme.typography.titleMedium,
                                color = LinklyPalette.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = tile.subtitle,
                                style = MaterialTheme.typography.bodyMedium,
                                fontSize = 12.sp,
                                color = LinklyPalette.TextSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = collapsed,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Surface(
                color = Color(0xDC0A1121),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .statusBarsPadding()
                        .height(54.dp)
                        .padding(horizontal = 20.dp)
                ) {
                    Text(
                        text = "Linkly",
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        color = LinklyPalette.TextPrimary
                    )
                    Text(
                        text = transportLabel,
                        fontSize = 12.sp,
                        color = statusDotColor
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color(0xF0070B14))
                    )
                )
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            Button(
                onClick = onOpenPairSheet,
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = LinklyPalette.AccentBlue,
                    contentColor = Color.White
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.QrCodeScanner,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "Pair PC",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun FeatureShellScreen(
    route: LinklyRoute,
    blurPref: BlurPreference,
    showLatencyHud: Boolean,
    policyReason: String,
    latency: LatencySnapshot,
    phase: ConnectionPhase,
    savedRelayUrl: String,
    hasRemoteTrust: Boolean,
    onSaveRelayUrl: (String) -> Boolean,
    onSmartAutoFailover: () -> Unit,
    onToggleBlur: (Boolean) -> Unit,
    onToggleHud: (Boolean) -> Unit,
    onSendPing: () -> Unit,
    onDisconnect: () -> Unit,
    onBack: () -> Unit
) {
    var relayDraft by remember(savedRelayUrl) { mutableStateOf(savedRelayUrl) }
    var relayMsg by remember(savedRelayUrl) {
        mutableStateOf(
            if (RemotePairingParser.isValidRelayWebSocketUrl(savedRelayUrl)) {
                "Relay URL configured (ECDH + AES-128-GCM E2E)."
            } else {
                "Relay not configured — deploy relay-server/ & save wss:// URL."
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(20.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    tint = LinklyPalette.TextPrimary
                )
            }
            Spacer(Modifier.width(6.dp))
            Text(
                text = route.title,
                style = MaterialTheme.typography.headlineSmall,
                color = LinklyPalette.TextPrimary
            )
        }

        if (showLatencyHud) {
            Spacer(Modifier.height(10.dp))
            LatencyHudOverlay(snapshot = latency)
        }

        Spacer(Modifier.height(16.dp))

        GlassCard(
            blurEnabled = route == LinklyRoute.SETTINGS && blurPref != BlurPreference.OFF,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    text = route.subtitle,
                    style = MaterialTheme.typography.titleMedium,
                    color = LinklyPalette.TextPrimary
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Glass Policy: $policyReason",
                    style = MaterialTheme.typography.bodyMedium,
                    color = LinklyPalette.TextSecondary
                )

                if (route == LinklyRoute.SETTINGS) {
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = "Worldwide Relay Server (WSS)",
                        color = LinklyPalette.TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = relayMsg,
                        color = if (RemotePairingParser.isValidRelayWebSocketUrl(savedRelayUrl)) {
                            Color(0xFF6EE7B7)
                        } else {
                            Color(0xFFFBBF24)
                        },
                        fontSize = 12.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = relayDraft,
                        onValueChange = { relayDraft = it },
                        label = { Text("Relay URL (e.g. wss://your-relay.onrender.com)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Button(
                            onClick = {
                                val cleaned = relayDraft.trim()
                                val saved = onSaveRelayUrl(cleaned)
                                relayMsg = if (cleaned.isEmpty()) {
                                    "Relay URL cleared (not configured)."
                                } else if (saved) {
                                    "Saved Relay URL: $cleaned"
                                } else {
                                    "Invalid URL — must start with wss:// (or ws://localhost)."
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = LinklyPalette.AccentBlue),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Save Relay URL", color = Color.White, fontSize = 12.sp)
                        }
                        if (hasRemoteTrust || savedRelayUrl.isNotBlank()) {
                            OutlinedButton(
                                onClick = onSmartAutoFailover,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Auto-Failover", color = LinklyPalette.TextPrimary, fontSize = 12.sp)
                            }
                        }
                    }

                    Spacer(Modifier.height(16.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Enable Frosted Glass (API 31+)",
                            color = LinklyPalette.TextPrimary,
                            fontSize = 14.sp
                        )
                        Switch(
                            checked = blurPref != BlurPreference.OFF,
                            onCheckedChange = onToggleBlur
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Show Pipeline Latency HUD",
                            color = LinklyPalette.TextPrimary,
                            fontSize = 14.sp
                        )
                        Switch(
                            checked = showLatencyHud,
                            onCheckedChange = onToggleHud
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    Button(
                        onClick = onSendPing,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = LinklyPalette.AccentBlue),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Send Encrypted PING Probe", color = Color.White)
                    }
                    if (phase != ConnectionPhase.DISCONNECTED) {
                        Spacer(Modifier.height(10.dp))
                        OutlinedButton(
                            onClick = onDisconnect,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Disconnect Session", color = Color(0xFFFCA5A5))
                        }
                    }
                }
            }
        }
    }
}
