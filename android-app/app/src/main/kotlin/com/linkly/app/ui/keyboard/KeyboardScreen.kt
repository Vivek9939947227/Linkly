package com.linkly.app.ui.keyboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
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
import com.linkly.app.ui.home.LinklyRoute
import com.linkly.app.ui.hud.LatencyHudOverlay
import com.linkly.app.ui.theme.LinklyPalette
import com.linkly.protocol.BinaryCodec
import com.linkly.protocol.MessageType

private data class PcKeySpec(val label: String, val hidUsage: Int)

private val QUICK_SPECIAL_KEYS = listOf(
    PcKeySpec("Esc", 0x29),
    PcKeySpec("Tab", 0x2B),
    PcKeySpec("Bksp", 0x2A),
    PcKeySpec("Enter", 0x28),
    PcKeySpec("Del", 0x4C),
    PcKeySpec("Home", 0x4A),
    PcKeySpec("End", 0x4D),
    PcKeySpec("PgUp", 0x4B),
    PcKeySpec("PgDn", 0x4E)
)

private val FUNCTION_KEYS = (1..12).map { n -> PcKeySpec("F$n", 0x39 + n) }

@Composable
fun KeyboardScreen(
    transportManager: LinklyTransportManager,
    showLatencyHud: Boolean,
    latency: LatencySnapshot,
    onSwitchRoute: (LinklyRoute) -> Unit,
    onBack: () -> Unit
) {
    ImmersiveModeEffect()

    val modController = remember { ModifierStateController() }
    var modRevision by remember { mutableIntStateOf(0) }
    var imeBuffer by remember { mutableStateOf("") }
    var lastAction by remember { mutableStateOf("Ready · Gboard UTF-8 sync + HID keys") }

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
        lastAction = "KEY $label (HID 0x%02X · mods 0x%02X)".format(hidUsage, mods)
    }

    fun sendCombo(modMask: Int, hidUsage: Int, label: String) {
        val allMods = modController.activeBitmask() or modMask
        transportManager.enqueueEncrypted(MessageType.KEY, BinaryCodec.encodeKey(hidUsage, true, allMods))
        transportManager.enqueueEncrypted(MessageType.KEY, BinaryCodec.encodeKey(hidUsage, false, allMods))
        lastAction = "Shortcut $label"
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(LinklyPalette.ObsidianBg)
            .imePadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 156.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Keyboard", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    Text(
                        text = lastAction,
                        color = Color(0xFF93C5FD),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        maxLines = 1
                    )
                }
            }

            if (showLatencyHud) {
                Spacer(Modifier.height(6.dp))
                LatencyHudOverlay(snapshot = latency)
            }

            Spacer(Modifier.height(10.dp))

            // Live Gboard / Android IME UTF-8 text relay
            OutlinedTextField(
                value = imeBuffer,
                onValueChange = { updated ->
                    val diff = GboardDiffEngine.computeDiff(imeBuffer, updated)
                    imeBuffer = updated
                    if (diff.backspaces > 0 || diff.insertText.isNotEmpty()) {
                        val payload = BinaryCodec.encodeText(diff.backspaces, diff.insertText)
                        transportManager.enqueueEncrypted(MessageType.TEXT, payload)
                        lastAction = "TEXT bs=${diff.backspaces} +${diff.insertText.length}ch"
                    }
                },
                label = { Text("Type with Gboard / Voice / Emoji (synced live to PC)") },
                placeholder = { Text("Start typing here to stream UTF-8 to Windows...") },
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(10.dp))

            // Sticky / Locked PC Modifier Bar + Release All
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Modifiers (1-tap Sticky · 2-tap Lock · 0x%02X)".format(
                        if (modRevision >= 0) modController.activeBitmask() else 0
                    ),
                    color = Color(0xFF94A3B8),
                    fontSize = 11.sp
                )
                Button(
                    onClick = {
                        modController.releaseAll()
                        modRevision++
                        transportManager.sendReleaseAll()
                        lastAction = "RELEASE_ALL sent"
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF7F1D1D)),
                    modifier = Modifier.height(32.dp)
                ) {
                    Text("Release All", color = Color.White, fontSize = 11.sp)
                }
            }

            Spacer(Modifier.height(6.dp))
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
                        label = { Text("${mod.label}$suffix", fontSize = 12.sp) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // Common Windows shortcuts
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { ShortcutPill("Ctrl+C") { sendCombo(PcModifier.CTRL.mask, 0x06, "Ctrl+C") } }
                item { ShortcutPill("Ctrl+V") { sendCombo(PcModifier.CTRL.mask, 0x19, "Ctrl+V") } }
                item { ShortcutPill("Ctrl+Z") { sendCombo(PcModifier.CTRL.mask, 0x1D, "Ctrl+Z") } }
                item { ShortcutPill("Ctrl+S") { sendCombo(PcModifier.CTRL.mask, 0x16, "Ctrl+S") } }
                item { ShortcutPill("Alt+Tab") { sendCombo(PcModifier.ALT.mask, 0x2B, "Alt+Tab") } }
                item { ShortcutPill("Win+D") { sendCombo(PcModifier.WIN.mask, 0x07, "Win+D") } }
            }

            Spacer(Modifier.height(10.dp))

            // Special PC keys row
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(QUICK_SPECIAL_KEYS) { key ->
                    KeycapButton(key.label) { sendHidTap(key.hidUsage, label = key.label) }
                }
            }

            Spacer(Modifier.height(8.dp))

            // Function keys F1-F12
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(FUNCTION_KEYS) { key ->
                    KeycapButton(key.label) { sendHidTap(key.hidUsage, label = key.label) }
                }
            }

            Spacer(Modifier.height(12.dp))

            // Inverted-T Arrow Key Cluster
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                KeycapButton("↑") { sendHidTap(0x52, label = "ArrowUp") }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KeycapButton("←") { sendHidTap(0x50, label = "ArrowLeft") }
                    KeycapButton("↓") { sendHidTap(0x51, label = "ArrowDown") }
                    KeycapButton("→") { sendHidTap(0x4F, label = "ArrowRight") }
                }
            }
        }

        // Subtle floating top-right Corner Quick-Switcher (Pen <-> Touchpad <-> Keyboard + Home)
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

@Composable
private fun ShortcutPill(label: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(containerColor = LinklyPalette.AccentBlue),
        modifier = Modifier.height(38.dp)
    ) {
        Text(label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun KeycapButton(label: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF152038)),
        modifier = Modifier.height(42.dp)
    ) {
        Text(label, color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
    }
}
