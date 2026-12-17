package com.linkly.app.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mouse
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.linkly.app.net.TransportUiState
import com.linkly.app.ui.common.InputWorkspaceScreen
import com.linkly.app.ui.files.FileShareScreen
import com.linkly.app.ui.glass.BlurPreference
import com.linkly.app.ui.glass.GlassCapabilities
import com.linkly.app.ui.glass.GlassCard
import com.linkly.app.ui.hud.LatencyHudOverlay
import com.linkly.app.ui.pairing.PairingSheet
import com.linkly.app.ui.theme.AuroraBackdrop
import com.linkly.app.ui.theme.LinklyPalette
import com.linkly.app.ui.theme.LinklyThemeMode
import com.linkly.app.ui.webcam.WebcamScreen
import com.linkly.protocol.BinaryCodec
import com.linkly.protocol.RemotePairingParser
import com.linkly.protocol.SystemActionOp

enum class LinklyRoute(val title: String, val shortTitle: String, val subtitle: String, val icon: ImageVector) {
    PEN("Pen", "Pen", "Full-screen stylus pad", Icons.Rounded.Draw),
    KEYBOARD("Keyboard", "Keyboard", "Type directly on your PC", Icons.Rounded.Keyboard),
    MOUSE("Touchpad", "Touchpad", "Multi-touch pointer control", Icons.Rounded.Mouse),
    FILES("File Share", "Files", "Send & receive files", Icons.Rounded.UploadFile),
    WEBCAM("Webcam", "Webcam", "Use phone camera on PC", Icons.Rounded.CameraAlt),
    SETTINGS("Settings", "Settings", "Appearance, remote & diagnostics", Icons.Rounded.Settings)
}

@Composable
fun LinklyAppRoot(transportManager: LinklyTransportManager) {
    val context = LocalContext.current
    val transportState by transportManager.state.collectAsState()
    var activeRoute by remember { mutableStateOf<LinklyRoute?>(null) }
    var showPairingSheet by remember { mutableStateOf(false) }
    var showSendLinkDialog by remember { mutableStateOf(false) }
    var blurPref by remember { mutableStateOf(BlurPreference.AUTO) }
    var showLatencyHud by remember { mutableStateOf(false) }

    val isMediaOrCanvas = activeRoute == LinklyRoute.PEN ||
        activeRoute == LinklyRoute.WEBCAM
    val policy = remember(blurPref, isMediaOrCanvas) {
        GlassCapabilities.evaluate(context, blurPref, isMediaOrCanvas)
    }

    AuroraBackdrop {
        if (activeRoute == null) {
            LinklyHomeContent(
                state = transportState,
                hasSavedPairing = transportManager.getSavedPairingUri().isNotBlank() ||
                    transportManager.hasSavedRemoteCredentials(),
                showLatencyHud = showLatencyHud,
                onSelectRoute = { activeRoute = it },
                onOpenPairSheet = { showPairingSheet = true },
                onOpenSendLinkDialog = { showSendLinkDialog = true },
                onSendPendingSharedLink = {
                    transportState.pendingSharedUrl?.let { transportManager.sendOpenUrl(it) }
                },
                onDismissPendingSharedLink = { transportManager.clearPendingSharedUrl() },
                onSystemAction = { op -> transportManager.sendSystemAction(op) },
                onSmartConnect = { transportManager.connectSmartAutoFailover() },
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

        if (showSendLinkDialog) {
            SendLinkDialog(
                connected = transportState.connected,
                initialUrl = transportState.pendingSharedUrl.orEmpty(),
                onSendUrl = { url -> transportManager.sendOpenUrl(url) },
                onDismiss = { showSendLinkDialog = false }
            )
        }

        if (showPairingSheet) {
            PairingSheet(
                currentStatus = transportState.statusLabel,
                phase = transportState.phase,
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
    state: TransportUiState,
    hasSavedPairing: Boolean,
    showLatencyHud: Boolean,
    onSelectRoute: (LinklyRoute) -> Unit,
    onOpenPairSheet: () -> Unit,
    onOpenSendLinkDialog: () -> Unit,
    onSendPendingSharedLink: () -> Unit,
    onDismissPendingSharedLink: () -> Unit,
    onSystemAction: (Byte) -> Unit,
    onSmartConnect: () -> Unit,
    onDisconnect: () -> Unit
) {
    val gridState = rememberLazyGridState()
    val collapsed by remember {
        derivedStateOf {
            gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 72
        }
    }
    val phase = state.phase
    val targetDotColor = when (phase) {
        ConnectionPhase.CONNECTED -> LinklyPalette.ConnectedEmerald
        ConnectionPhase.RECONNECTING, ConnectionPhase.CONNECTING -> LinklyPalette.WarningAmber
        ConnectionPhase.DISCONNECTED -> LinklyPalette.TextMuted
    }
    val statusDotColor by animateColorAsState(
        targetValue = targetDotColor,
        animationSpec = tween(250),
        label = "homeStatusColor"
    )
    val transportIcon = when (state.mode) {
        TransportMode.USB_TCP -> Icons.Rounded.Usb
        TransportMode.WIFI_UDP -> Icons.Rounded.Wifi
        TransportMode.REMOTE_WSS -> Icons.Rounded.Public
    }

    val batterySuffix = state.phoneBatteryPercent?.let { pct ->
        if (state.phoneCharging) " · $pct% ⚡" else " · $pct%"
    }.orEmpty()
    val pillText = when (phase) {
        ConnectionPhase.CONNECTED -> if (state.targetName.isNotBlank()) state.targetName else "Connected"
        ConnectionPhase.RECONNECTING, ConnectionPhase.CONNECTING -> "Reconnecting"
        ConnectionPhase.DISCONNECTED -> "Not Connected"
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val horizontalPad = if (maxWidth >= 600.dp) 28.dp else 18.dp

        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                state = gridState,
                contentPadding = PaddingValues(
                    start = horizontalPad,
                    end = horizontalPad,
                    top = 36.dp,
                    bottom = 104.dp
                ),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .widthIn(max = 680.dp)
                    .fillMaxSize()
                    .statusBarsPadding()
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(modifier = Modifier.padding(bottom = 4.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Linkly",
                                    style = MaterialTheme.typography.displaySmall,
                                    color = LinklyPalette.TextPrimary
                                )
                                Text(
                                    text = when (phase) {
                                        ConnectionPhase.CONNECTED -> "Connected to your PC$batterySuffix"
                                        ConnectionPhase.CONNECTING, ConnectionPhase.RECONNECTING -> "Reconnecting to your PC..."
                                        ConnectionPhase.DISCONNECTED -> "Pair with your Windows PC"
                                    },
                                    fontSize = 13.sp,
                                    color = LinklyPalette.TextSecondary
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            GlassCard(
                                blurEnabled = false,
                                cornerRadius = 8.dp,
                                accentGlow = false,
                                onClick = onOpenPairSheet,
                                modifier = Modifier.heightIn(min = 36.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                ) {
                                    if (phase == ConnectionPhase.CONNECTING || phase == ConnectionPhase.RECONNECTING) {
                                        CircularProgressIndicator(
                                            color = statusDotColor,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(11.dp)
                                        )
                                    } else {
                                        Box(
                                            modifier = Modifier
                                                .size(8.dp)
                                                .background(statusDotColor, CircleShape)
                                        )
                                    }
                                    Spacer(Modifier.width(7.dp))
                                    Icon(
                                        imageVector = transportIcon,
                                        contentDescription = null,
                                        tint = LinklyPalette.AccentBlue,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = pillText,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = LinklyPalette.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        if (!state.pendingSharedUrl.isNullOrBlank()) {
                            Spacer(Modifier.height(10.dp))
                            GlassCard(
                                blurEnabled = false,
                                cornerRadius = 10.dp,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 10.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Link ready to open on PC",
                                            color = LinklyPalette.TextPrimary,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = state.pendingSharedUrl,
                                            color = LinklyPalette.TextSecondary,
                                            fontSize = 11.5.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    TextButton(onClick = onDismissPendingSharedLink) {
                                        Text("Clear", color = LinklyPalette.TextSecondary, fontSize = 12.sp)
                                    }
                                    Button(
                                        onClick = onSendPendingSharedLink,
                                        enabled = phase == ConnectionPhase.CONNECTED,
                                        shape = RoundedCornerShape(8.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = LinklyPalette.AccentBlue,
                                            contentColor = LinklyPalette.AccentOnBlue
                                        ),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                        modifier = Modifier.heightIn(min = 34.dp)
                                    ) {
                                        Text("Open", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }

                        if (state.lastRemoteClipboard.isNotBlank()) {
                            Spacer(Modifier.height(10.dp))
                            GlassCard(
                                blurEnabled = false,
                                cornerRadius = 10.dp,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.ContentPaste,
                                        contentDescription = null,
                                        tint = LinklyPalette.AccentBlue,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Copied from PC clipboard",
                                            color = LinklyPalette.TextPrimary,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = state.lastRemoteClipboard,
                                            color = LinklyPalette.TextSecondary,
                                            fontSize = 11.5.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }

                        if (phase == ConnectionPhase.DISCONNECTED && hasSavedPairing) {
                            Spacer(Modifier.height(10.dp))
                            GlassCard(
                                blurEnabled = false,
                                cornerRadius = 10.dp,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 10.dp)
                                ) {
                                    Text(
                                        text = "PC ready to reconnect",
                                        color = LinklyPalette.TextSecondary,
                                        fontSize = 13.sp,
                                        modifier = Modifier.weight(1f)
                                    )
                                    OutlinedButton(
                                        onClick = onSmartConnect,
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.heightIn(min = 38.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Refresh,
                                            contentDescription = null,
                                            tint = LinklyPalette.AccentBlue,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Spacer(Modifier.width(5.dp))
                                        Text("Reconnect", color = LinklyPalette.TextPrimary, fontSize = 12.sp)
                                    }
                                }
                            }
                        } else if (phase == ConnectionPhase.CONNECTED && showLatencyHud) {
                            Spacer(Modifier.height(10.dp))
                            LatencyHudOverlay(snapshot = state.latency)
                        } else if (phase != ConnectionPhase.DISCONNECTED && phase != ConnectionPhase.CONNECTED) {
                            Spacer(Modifier.height(10.dp))
                            GlassCard(
                                blurEnabled = false,
                                cornerRadius = 10.dp,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 10.dp)
                                ) {
                                    Text(
                                        text = "Reconnecting to your PC...",
                                        color = LinklyPalette.TextSecondary,
                                        fontSize = 12.5.sp
                                    )
                                    OutlinedButton(
                                        onClick = onDisconnect,
                                        shape = RoundedCornerShape(8.dp),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                        modifier = Modifier.heightIn(min = 34.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.LinkOff,
                                            contentDescription = "Disconnect",
                                            tint = LinklyPalette.ErrorRose,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text("Cancel", color = LinklyPalette.ErrorRose, fontSize = 11.5.sp)
                                    }
                                }
                            }
                        }
                    }
                }

                items(LinklyRoute.entries, key = { it.name }) { tile ->
                    val iconBg = if (LinklyPalette.darkMode) Color(0xFF353535) else Color(0xFFEFF4F9)
                    GlassCard(
                        blurEnabled = false,
                        cornerRadius = 12.dp,
                        onClick = { onSelectRoute(tile) },
                        modifier = Modifier.heightIn(min = 126.dp)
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
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(iconBg)
                            ) {
                                Icon(
                                    imageVector = tile.icon,
                                    contentDescription = tile.shortTitle,
                                    tint = LinklyPalette.AccentBlue,
                                    modifier = Modifier.size(20.dp)
                                )
                            }

                            Column {
                                Text(
                                    text = tile.shortTitle,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = LinklyPalette.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = tile.subtitle,
                                    fontSize = 11.5.sp,
                                    color = LinklyPalette.TextMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    GlassCard(
                        blurEnabled = false,
                        cornerRadius = 12.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "Quick Controls",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = LinklyPalette.TextPrimary
                                )
                                TextButton(
                                    onClick = onOpenSendLinkDialog,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.heightIn(min = 32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                        contentDescription = null,
                                        tint = LinklyPalette.AccentBlue,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = "Send Link to PC",
                                        color = LinklyPalette.AccentBlue,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                QuickControlIconTile(
                                    icon = Icons.Rounded.SkipPrevious,
                                    label = "Prev",
                                    enabled = phase == ConnectionPhase.CONNECTED,
                                    onClick = { onSystemAction(SystemActionOp.PREV_TRACK) },
                                    modifier = Modifier.weight(1f)
                                )
                                QuickControlIconTile(
                                    icon = Icons.Rounded.PlayArrow,
                                    label = "Play",
                                    enabled = phase == ConnectionPhase.CONNECTED,
                                    onClick = { onSystemAction(SystemActionOp.PLAY_PAUSE) },
                                    modifier = Modifier.weight(1f)
                                )
                                QuickControlIconTile(
                                    icon = Icons.Rounded.SkipNext,
                                    label = "Next",
                                    enabled = phase == ConnectionPhase.CONNECTED,
                                    onClick = { onSystemAction(SystemActionOp.NEXT_TRACK) },
                                    modifier = Modifier.weight(1f)
                                )
                                QuickControlIconTile(
                                    icon = Icons.AutoMirrored.Rounded.VolumeDown,
                                    label = "Vol-",
                                    enabled = phase == ConnectionPhase.CONNECTED,
                                    onClick = { onSystemAction(SystemActionOp.VOLUME_DOWN) },
                                    modifier = Modifier.weight(1f)
                                )
                                QuickControlIconTile(
                                    icon = Icons.AutoMirrored.Rounded.VolumeUp,
                                    label = "Vol+",
                                    enabled = phase == ConnectionPhase.CONNECTED,
                                    onClick = { onSystemAction(SystemActionOp.VOLUME_UP) },
                                    modifier = Modifier.weight(1f)
                                )
                                QuickControlIconTile(
                                    icon = Icons.Rounded.Lock,
                                    label = "Lock",
                                    enabled = phase == ConnectionPhase.CONNECTED,
                                    onClick = { onSystemAction(SystemActionOp.LOCK_PC) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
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
                color = LinklyPalette.HeaderBarBg,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .statusBarsPadding()
                        .height(52.dp)
                        .padding(horizontal = 20.dp)
                ) {
                    Text(
                        text = "Linkly",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 18.sp,
                        color = LinklyPalette.TextPrimary
                    )
                    Text(
                        text = pillText,
                        fontSize = 12.sp,
                        color = statusDotColor,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp)
        ) {
            Button(
                onClick = onOpenPairSheet,
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = LinklyPalette.AccentBlue,
                    contentColor = LinklyPalette.AccentOnBlue
                ),
                contentPadding = PaddingValues(0.dp),
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.QrCodeScanner,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (phase == ConnectionPhase.CONNECTED) "Connection & Pairing" else "Pair PC",
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun QuickControlIconTile(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = if (enabled) LinklyPalette.SubtleHoverBg else LinklyPalette.ObsidianBg
    val tint = if (enabled) LinklyPalette.TextPrimary else LinklyPalette.TextMuted
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .border(1.dp, LinklyPalette.DividerColor, RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 4.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = label,
            fontSize = 10.5.sp,
            color = if (enabled) LinklyPalette.TextSecondary else LinklyPalette.TextMuted,
            maxLines = 1
        )
    }
}

@Composable
private fun SendLinkDialog(
    connected: Boolean,
    initialUrl: String,
    onSendUrl: (String) -> Boolean,
    onDismiss: () -> Unit
) {
    var draft by remember(initialUrl) { mutableStateOf(initialUrl.ifBlank { "https://" }) }
    var errorMsg by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = LinklyPalette.DeepSlateBg,
        titleContentColor = LinklyPalette.TextPrimary,
        textContentColor = LinklyPalette.TextSecondary,
        title = {
            Text("Send Link to PC", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
        },
        text = {
            Column {
                Text(
                    text = "Open any web link directly in your Windows default browser.",
                    fontSize = 13.sp,
                    color = LinklyPalette.TextSecondary
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = draft,
                    onValueChange = {
                        draft = it
                        errorMsg = ""
                    },
                    label = { Text("https://...") },
                    singleLine = true,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                if (errorMsg.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(text = errorMsg, color = LinklyPalette.ErrorRose, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmed = draft.trim()
                    if (!BinaryCodec.isValidHttpUrl(trimmed)) {
                        errorMsg = "Enter a valid http:// or https:// web link."
                    } else if (!connected) {
                        errorMsg = "Connect to your PC first to open this link."
                    } else if (onSendUrl(trimmed)) {
                        onDismiss()
                    }
                },
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = LinklyPalette.AccentBlue,
                    contentColor = LinklyPalette.AccentOnBlue
                )
            ) {
                Text("Open on PC")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = LinklyPalette.TextSecondary)
            }
        }
    )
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
    var showDiagnostics by remember { mutableStateOf(false) }
    var relayMsg by remember(savedRelayUrl) {
        mutableStateOf(
            if (RemotePairingParser.isValidRelayWebSocketUrl(savedRelayUrl)) {
                "Remote relay address saved."
            } else {
                "Optional: save your remote relay address."
            }
        )
    }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = 720.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(20.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(LinklyPalette.DeepSlateBg)
                        .border(1.dp, LinklyPalette.DividerColor, RoundedCornerShape(8.dp))
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = LinklyPalette.TextPrimary
                    )
                }
                Spacer(Modifier.width(12.dp))
                Text(
                    text = route.shortTitle,
                    style = MaterialTheme.typography.headlineSmall,
                    color = LinklyPalette.TextPrimary
                )
            }

            if (showLatencyHud) {
                Spacer(Modifier.height(12.dp))
                LatencyHudOverlay(snapshot = latency)
            }

            Spacer(Modifier.height(16.dp))

            GlassCard(
                blurEnabled = false,
                cornerRadius = 12.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(
                        text = route.subtitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = LinklyPalette.TextPrimary
                    )

                    if (route == LinklyRoute.SETTINGS) {
                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = "App Theme",
                            color = LinklyPalette.TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            for (mode in LinklyThemeMode.entries) {
                                val selected = LinklyPalette.themeMode == mode
                                Button(
                                    onClick = { LinklyPalette.themeMode = mode },
                                    shape = RoundedCornerShape(8.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (selected) LinklyPalette.AccentBlue else LinklyPalette.SubtleHoverBg,
                                        contentColor = if (selected) LinklyPalette.AccentOnBlue else LinklyPalette.TextPrimary
                                    ),
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 40.dp)
                                ) {
                                    Text(mode.label, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }

                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = "Worldwide Remote",
                            color = LinklyPalette.TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = relayMsg,
                            color = if (RemotePairingParser.isValidRelayWebSocketUrl(savedRelayUrl)) {
                                LinklyPalette.ConnectedEmerald
                            } else {
                                LinklyPalette.TextSecondary
                            },
                            fontSize = 12.sp
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = relayDraft,
                            onValueChange = { relayDraft = it },
                            label = { Text("Relay address") },
                            singleLine = true,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Button(
                                onClick = {
                                    val cleaned = relayDraft.trim()
                                    val saved = onSaveRelayUrl(cleaned)
                                    relayMsg = if (cleaned.isEmpty()) {
                                        "Relay address cleared."
                                    } else if (saved) {
                                        "Saved Relay address: $cleaned"
                                    } else {
                                        "Enter a valid secure relay address."
                                    }
                                },
                                shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = LinklyPalette.AccentBlue,
                                    contentColor = LinklyPalette.AccentOnBlue
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 44.dp)
                            ) {
                                Text("Save Relay", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                            }
                            if (hasRemoteTrust || savedRelayUrl.isNotBlank()) {
                                OutlinedButton(
                                    onClick = onSmartAutoFailover,
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 44.dp)
                                ) {
                                    Text("Reconnect", color = LinklyPalette.TextPrimary, fontSize = 12.5.sp)
                                }
                            }
                        }

                        if (phase != ConnectionPhase.DISCONNECTED) {
                            Spacer(Modifier.height(12.dp))
                            OutlinedButton(
                                onClick = onDisconnect,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 44.dp)
                            ) {
                                Text("Disconnect Session", color = LinklyPalette.ErrorRose)
                            }
                        }
                    }
                }
            }

            if (route == LinklyRoute.SETTINGS) {
                Spacer(Modifier.height(12.dp))
                GlassCard(
                    blurEnabled = false,
                    cornerRadius = 12.dp,
                    onClick = { showDiagnostics = !showDiagnostics },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = if (showDiagnostics) "Hide Advanced Diagnostics" else "Advanced Diagnostics",
                            color = LinklyPalette.TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.5.sp
                        )
                        if (showDiagnostics) {
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = "Display Policy: $policyReason",
                                style = MaterialTheme.typography.bodyMedium,
                                color = LinklyPalette.TextSecondary
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 44.dp)
                            ) {
                                Text(
                                    text = "Show Latency HUD",
                                    color = LinklyPalette.TextPrimary,
                                    fontSize = 13.sp
                                )
                                Switch(
                                    checked = showLatencyHud,
                                    onCheckedChange = onToggleHud
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 44.dp)
                            ) {
                                Text(
                                    text = "Reduced Visual Effects",
                                    color = LinklyPalette.TextPrimary,
                                    fontSize = 13.sp
                                )
                                Switch(
                                    checked = blurPref == BlurPreference.OFF,
                                    onCheckedChange = { onToggleBlur(!it) }
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            Button(
                                onClick = onSendPing,
                                shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = LinklyPalette.AccentBlue,
                                    contentColor = LinklyPalette.AccentOnBlue
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 42.dp)
                            ) {
                                Text("Test Connection Latency", fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}
