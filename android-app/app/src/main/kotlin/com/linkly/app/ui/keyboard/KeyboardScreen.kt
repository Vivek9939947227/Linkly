package com.linkly.app.ui.keyboard

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linkly.app.input.GboardDiffEngine
import com.linkly.app.input.ModifierMode
import com.linkly.app.input.ModifierStateController
import com.linkly.app.input.PcModifier
import com.linkly.app.net.LatencySnapshot
import com.linkly.app.net.LinklyTransportManager
import com.linkly.app.ui.common.CornerQuickSwitcher
import com.linkly.app.ui.common.ImmersiveModeEffect
import com.linkly.app.ui.glass.GlassCard
import com.linkly.app.ui.home.LinklyRoute
import com.linkly.app.ui.hud.LatencyHudOverlay
import com.linkly.app.ui.theme.AuroraBackdrop
import com.linkly.app.ui.theme.LinklyPalette
import com.linkly.protocol.BinaryCodec
import com.linkly.protocol.MessageType
import kotlinx.coroutines.launch

private data class PcKeySpec(val label: String, val hidUsage: Int)

private val QUICK_SPECIAL_KEYS = listOf(
    PcKeySpec("Space", 0x2C),
    PcKeySpec("Esc", 0x29),
    PcKeySpec("Tab", 0x2B),
    PcKeySpec("Bksp", 0x2A),
    PcKeySpec("Enter", 0x28),
    PcKeySpec("Del", 0x4C),
    PcKeySpec("Home", 0x4A),
    PcKeySpec("End", 0x4D)
)

private val FUNCTION_KEYS = (1..12).map { n -> PcKeySpec("F$n", 0x39 + n) }

@Composable
fun KeyboardScreen(
    transportManager: LinklyTransportManager,
    showLatencyHud: Boolean,
    latency: LatencySnapshot,
    onSwitchRoute: (LinklyRoute) -> Unit,
    onBack: () -> Unit,
    showCornerSwitcher: Boolean = true
) {
    if (showCornerSwitcher) {
        ImmersiveModeEffect()
    }

    val scope = rememberCoroutineScope()
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current

    val modController = remember { ModifierStateController() }
    var modRevision by remember { mutableIntStateOf(0) }
    var confirmedDraft by remember { mutableStateOf("") }
    var isSendingConfirmed by remember { mutableStateOf(false) }
    var deliveryFailed by remember { mutableStateOf(false) }
    var liveSyncMode by remember { mutableStateOf(false) }
    var liveBuffer by remember { mutableStateOf("") }
    var lastAction by remember { mutableStateOf("Ready to type on your Windows PC") }

    val statusTint by animateColorAsState(
        targetValue = if (deliveryFailed) LinklyPalette.ErrorRose else LinklyPalette.TextSecondary,
        animationSpec = tween(220),
        label = "keyboardStatusColor"
    )

    fun sendConfirmedText() {
        val textToSend = confirmedDraft
        if (textToSend.isEmpty() || isSendingConfirmed) return
        isSendingConfirmed = true
        deliveryFailed = false
        lastAction = "Sending message..."
        scope.launch {
            val ok = transportManager.sendTextConfirmed(0, textToSend, timeoutMs = 3000L)
            isSendingConfirmed = false
            if (ok) {
                confirmedDraft = ""
                deliveryFailed = false
                lastAction = "Sent to PC"
            } else {
                deliveryFailed = true
                lastAction = "Delivery failed — text preserved"
            }
        }
    }

    fun sendHidTap(hidUsage: Int, extraModMask: Int = 0, label: String) {
        val mods = modController.activeBitmask() or extraModMask
        transportManager.enqueueEncrypted(MessageType.KEY, BinaryCodec.encodeKey(hidUsage, true, mods))
        transportManager.enqueueEncrypted(MessageType.KEY, BinaryCodec.encodeKey(hidUsage, false, mods))
        val cleared = modController.consumeSticky()
        for (m in cleared) {
            transportManager.enqueueEncrypted(
                MessageType.KEY,
                BinaryCodec.encodeKey(m.hidUsage, false, modController.activeBitmask())
            )
        }
        modRevision++
        lastAction = "Pressed $label"
    }

    fun sendCombo(modMask: Int, hidUsage: Int, label: String) {
        val allMods = modController.activeBitmask() or modMask
        transportManager.enqueueEncrypted(MessageType.KEY, BinaryCodec.encodeKey(hidUsage, true, allMods))
        transportManager.enqueueEncrypted(MessageType.KEY, BinaryCodec.encodeKey(hidUsage, false, allMods))
        lastAction = "Shortcut $label"
    }

    AuroraBackdrop(modifier = Modifier.imePadding()) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val horizontalPad = if (maxWidth >= 600.dp) 24.dp else 14.dp

            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 720.dp)
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = horizontalPad, vertical = 12.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(end = if (showCornerSwitcher) 156.dp else 0.dp)
                    ) {
                        Text(
                            text = "Keyboard Control",
                            color = LinklyPalette.TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = lastAction,
                            color = statusTint,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (showLatencyHud) {
                        Spacer(Modifier.height(8.dp))
                        LatencyHudOverlay(snapshot = latency)
                    }

                    Spacer(Modifier.height(12.dp))

                    val gboardShape = RoundedCornerShape(999.dp)
                    // Prominent Liquid Glass capsule CTA to bring up Gboard immediately
                    Button(
                        onClick = {
                            runCatching { focusRequester.requestFocus() }
                            keyboardController?.show()
                            lastAction = "System Keyboard (Gboard) opened"
                        },
                        shape = gboardShape,
                        colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent),
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .clip(gboardShape)
                            .background(
                                Brush.horizontalGradient(
                                    colors = listOf(LinklyPalette.AccentBlue, Color(0xFF0284C7))
                                )
                            )
                            .border(
                                width = 1.dp,
                                brush = Brush.linearGradient(
                                    colors = listOf(Color(0x88FFFFFF), Color(0x2838BDF8))
                                ),
                                shape = gboardShape
                            )
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Keyboard,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "Show Keyboard (Gboard)",
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp
                        )
                    }

                    Spacer(Modifier.height(12.dp))

                    GlassCard(
                        blurEnabled = false,
                        cornerRadius = 24.dp,
                        accentGlow = true,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                FilterChip(
                                    selected = !liveSyncMode,
                                    onClick = { liveSyncMode = false },
                                    shape = RoundedCornerShape(999.dp),
                                    label = { Text("Quick Message", fontSize = 12.sp) },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                )
                                FilterChip(
                                    selected = liveSyncMode,
                                    onClick = { liveSyncMode = true },
                                    shape = RoundedCornerShape(999.dp),
                                    label = { Text("Live Typing", fontSize = 12.sp) },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                )
                            }

                            Spacer(Modifier.height(10.dp))

                            AnimatedContent(
                                targetState = liveSyncMode,
                                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(150)) },
                                label = "keyboardInputMode"
                            ) { isLive ->
                                if (!isLive) {
                                    Column {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            OutlinedTextField(
                                                value = confirmedDraft,
                                                onValueChange = {
                                                    confirmedDraft = it
                                                    if (deliveryFailed) deliveryFailed = false
                                                },
                                                label = { Text("Type text (auto-clears on PC ACK)") },
                                                placeholder = { Text("Enter text and press Send...") },
                                                singleLine = true,
                                                shape = RoundedCornerShape(16.dp),
                                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                                keyboardActions = KeyboardActions(onSend = { sendConfirmedText() }),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .focusRequester(focusRequester)
                                            )
                                            Button(
                                                onClick = { sendConfirmedText() },
                                                enabled = confirmedDraft.isNotEmpty() && !isSendingConfirmed,
                                                shape = RoundedCornerShape(999.dp),
                                                colors = ButtonDefaults.buttonColors(containerColor = LinklyPalette.AccentBlue),
                                                modifier = Modifier.height(54.dp)
                                            ) {
                                                if (isSendingConfirmed) {
                                                    CircularProgressIndicator(
                                                        color = Color.White,
                                                        strokeWidth = 2.dp,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                } else {
                                                    Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Send", tint = Color.White)
                                                }
                                            }
                                        }

                                        if (deliveryFailed) {
                                            Spacer(Modifier.height(8.dp))
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .background(Color(0x33EF4444), RoundedCornerShape(16.dp))
                                                    .border(1.dp, Color(0x66EF4444), RoundedCornerShape(16.dp))
                                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                                            ) {
                                                Text(
                                                    text = "Delivery unconfirmed — text preserved",
                                                    color = Color(0xFFFCA5A5),
                                                    fontSize = 12.sp,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                OutlinedButton(
                                                    onClick = { sendConfirmedText() },
                                                    shape = RoundedCornerShape(999.dp),
                                                    modifier = Modifier.heightIn(min = 48.dp)
                                                ) {
                                                    Icon(
                                                        Icons.Rounded.Refresh,
                                                        contentDescription = "Retry",
                                                        tint = Color(0xFFFCA5A5),
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                    Spacer(Modifier.width(4.dp))
                                                    Text("Retry", color = Color(0xFFFCA5A5), fontSize = 12.sp)
                                                }
                                            }
                                        }
                                    }
                                } else {
                                    OutlinedTextField(
                                        value = liveBuffer,
                                        onValueChange = { updated ->
                                            val diff = GboardDiffEngine.computeDiff(liveBuffer, updated)
                                            liveBuffer = updated
                                            if (diff.backspaces > 0 || diff.insertText.isNotEmpty()) {
                                                val payload = BinaryCodec.encodeText(diff.backspaces, diff.insertText)
                                                transportManager.enqueueEncrypted(MessageType.TEXT, payload)
                                                lastAction = "TEXT bs=${diff.backspaces} +${diff.insertText.length}ch"
                                            }
                                        },
                                        label = { Text("Live Gboard / Voice / Emoji Stream") },
                                        placeholder = { Text("Keystrokes stream live as you type...") },
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .focusRequester(focusRequester)
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    GlassCard(blurEnabled = false, cornerRadius = 24.dp, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "Modifiers (1-tap Sticky · 2-tap Lock · 0x%02X)".format(
                                        if (modRevision >= 0) modController.activeBitmask() else 0
                                    ),
                                    color = LinklyPalette.TextSecondary,
                                    fontSize = 11.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                Button(
                                    onClick = {
                                        modController.releaseAll()
                                        modRevision++
                                        transportManager.sendReleaseAll()
                                        lastAction = "RELEASE_ALL sent"
                                    },
                                    shape = RoundedCornerShape(999.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF7F1D1D)),
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Text("Release All", color = Color.White, fontSize = 12.sp)
                                }
                            }

                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                for (mod in PcModifier.entries) {
                                    val mode = if (modRevision >= 0) modController.modeOf(mod) else ModifierMode.OFF
                                    val suffix = when (mode) {
                                        ModifierMode.OFF -> ""
                                        ModifierMode.STICKY -> " •"
                                        ModifierMode.LOCKED -> " ★"
                                    }
                                    FilterChip(
                                        selected = mode != ModifierMode.OFF,
                                        onClick = {
                                            val next = modController.tap(mod)
                                            modRevision++
                                            val isDown = next != ModifierMode.OFF
                                            transportManager.enqueueEncrypted(
                                                MessageType.KEY,
                                                BinaryCodec.encodeKey(mod.hidUsage, isDown, modController.activeBitmask())
                                            )
                                            lastAction = "${mod.label}: ${next.name}"
                                        },
                                        shape = RoundedCornerShape(999.dp),
                                        label = { Text("${mod.label}$suffix", fontSize = 12.sp) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                    )
                                }
                            }

                            Spacer(Modifier.height(10.dp))

                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                item { ShortcutPill("Ctrl+C") { sendCombo(PcModifier.CTRL.mask, 0x06, "Ctrl+C") } }
                                item { ShortcutPill("Ctrl+V") { sendCombo(PcModifier.CTRL.mask, 0x19, "Ctrl+V") } }
                                item { ShortcutPill("Ctrl+Z") { sendCombo(PcModifier.CTRL.mask, 0x1D, "Ctrl+Z") } }
                                item { ShortcutPill("Ctrl+S") { sendCombo(PcModifier.CTRL.mask, 0x16, "Ctrl+S") } }
                                item { ShortcutPill("Alt+Tab") { sendCombo(PcModifier.ALT.mask, 0x2B, "Alt+Tab") } }
                                item { ShortcutPill("Win+D") { sendCombo(PcModifier.WIN.mask, 0x07, "Win+D") } }
                            }

                            Spacer(Modifier.height(10.dp))

                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(QUICK_SPECIAL_KEYS) { key ->
                                    KeycapButton(key.label) { sendHidTap(key.hidUsage, label = key.label) }
                                }
                            }

                            Spacer(Modifier.height(8.dp))

                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(FUNCTION_KEYS) { key ->
                                    KeycapButton(key.label) { sendHidTap(key.hidUsage, label = key.label) }
                                }
                            }

                            Spacer(Modifier.height(14.dp))

                            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                                KeycapButton("↑") { sendHidTap(0x52, label = "ArrowUp") }
                                Spacer(Modifier.height(8.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    KeycapButton("←") { sendHidTap(0x50, label = "ArrowLeft") }
                                    KeycapButton("↓") { sendHidTap(0x51, label = "ArrowDown") }
                                    KeycapButton("→") { sendHidTap(0x4F, label = "ArrowRight") }
                                }
                            }
                        }
                    }
                }
            }

            if (showCornerSwitcher) {
                CornerQuickSwitcher(
                    activeRoute = LinklyRoute.KEYBOARD,
                    onSwitchRoute = { next ->
                        modController.releaseAll()
                        onSwitchRoute(next)
                    },
                    onHome = {
                        modController.releaseAll()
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
}

@Composable
private fun ShortcutPill(label: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(999.dp)
    Button(
        onClick = onClick,
        shape = shape,
        colors = ButtonDefaults.buttonColors(containerColor = LinklyPalette.AccentBlue),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .border(1.dp, Color(0x44FFFFFF), shape)
    ) {
        Text(label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun KeycapButton(label: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Button(
        onClick = onClick,
        shape = shape,
        colors = ButtonDefaults.buttonColors(containerColor = LinklyPalette.KeycapBg),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .border(1.dp, LinklyPalette.SpecularRimTopLeft, shape)
    ) {
        Text(label, color = LinklyPalette.TextPrimary, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
    }
}
