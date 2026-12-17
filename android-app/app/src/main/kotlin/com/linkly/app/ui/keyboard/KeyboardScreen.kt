package com.linkly.app.ui.keyboard

import android.content.res.Configuration
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixNormal
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Mouse
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.linkly.app.input.GboardDiffEngine
import com.linkly.app.input.ModifierMode
import com.linkly.app.input.ModifierStateController
import com.linkly.app.input.PcModifier
import com.linkly.app.input.TrackpadAccelerator
import com.linkly.app.net.ClipboardSendResult
import com.linkly.app.net.LatencySnapshot
import com.linkly.app.net.LinklyTransportManager
import com.linkly.app.pen.PenCanvasView
import com.linkly.app.pen.WritingZone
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private data class PcKeySpec(
    val label: String,
    val hidUsage: Int,
    val weight: Float = 1f,
    val shiftMask: Int = 0
)

private val FUNCTION_KEYS = (1..12).map { n -> PcKeySpec("F$n", 0x39 + n) }

private val EXTRA_EDIT_KEYS = listOf(
    PcKeySpec("Esc", 0x29),
    PcKeySpec("Tab", 0x2B),
    PcKeySpec("Ins", 0x49),
    PcKeySpec("Del", 0x4C),
    PcKeySpec("Home", 0x4A),
    PcKeySpec("End", 0x4D),
    PcKeySpec("PgUp", 0x4B),
    PcKeySpec("PgDn", 0x4E),
    PcKeySpec("PrtSc", 0x46)
)

private val FULL_PC_ROW_NUMS = listOf(
    PcKeySpec("1", 0x1E), PcKeySpec("2", 0x1F), PcKeySpec("3", 0x20),
    PcKeySpec("4", 0x21), PcKeySpec("5", 0x22), PcKeySpec("6", 0x23),
    PcKeySpec("7", 0x24), PcKeySpec("8", 0x25), PcKeySpec("9", 0x26),
    PcKeySpec("0", 0x27), PcKeySpec("-", 0x2D), PcKeySpec("=", 0x2E),
    PcKeySpec("⌫", 0x2A, weight = 1.45f)
)

private val FULL_PC_ROW_TOP = listOf(
    PcKeySpec("Tab", 0x2B, weight = 1.25f),
    PcKeySpec("Q", 0x14), PcKeySpec("W", 0x1A), PcKeySpec("E", 0x08),
    PcKeySpec("R", 0x15), PcKeySpec("T", 0x17), PcKeySpec("Y", 0x1C),
    PcKeySpec("U", 0x18), PcKeySpec("I", 0x0C), PcKeySpec("O", 0x12),
    PcKeySpec("P", 0x13), PcKeySpec("[", 0x2F), PcKeySpec("]", 0x30)
)

private val FULL_PC_ROW_MID = listOf(
    PcKeySpec("A", 0x04), PcKeySpec("S", 0x16), PcKeySpec("D", 0x07),
    PcKeySpec("F", 0x09), PcKeySpec("G", 0x0A), PcKeySpec("H", 0x0B),
    PcKeySpec("J", 0x0D), PcKeySpec("K", 0x0E), PcKeySpec("L", 0x0F),
    PcKeySpec(";", 0x33), PcKeySpec("'", 0x34),
    PcKeySpec("Enter", 0x28, weight = 1.6f)
)

private val FULL_PC_ROW_BOT = listOf(
    PcKeySpec("Z", 0x1D), PcKeySpec("X", 0x1B), PcKeySpec("C", 0x06),
    PcKeySpec("V", 0x19), PcKeySpec("B", 0x05), PcKeySpec("N", 0x11),
    PcKeySpec("M", 0x10), PcKeySpec(",", 0x36), PcKeySpec(".", 0x37),
    PcKeySpec("/", 0x38), PcKeySpec("↑", 0x52)
)

private const val IME_SENTINEL = " "

@Composable
fun KeyboardScreen(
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

    val scope = rememberCoroutineScope()
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val transportState by transportManager.state.collectAsState()
    val pcAspect = remember(transportState.pcScreenWidth, transportState.pcScreenHeight) {
        (transportState.pcScreenWidth.toFloat() / transportState.pcScreenHeight.coerceAtLeast(1).toFloat())
            .coerceIn(0.6f, 3.2f)
    }

    val modController = remember { ModifierStateController() }
    var modRevision by remember { mutableIntStateOf(0) }

    // Hidden 1-char sentinel IME buffer so repeated Backspaces and Gboard autocorrect diff cleanly
    var imeField by remember { mutableStateOf(TextFieldValue(IME_SENTINEL, TextRange(1))) }
    var committedBuffer by remember { mutableStateOf(IME_SENTINEL) }

    // Top Pad mode (false = Mouse Pad, true = Pen Tab) & Drag Lock
    var penPadActive by remember { mutableStateOf(false) }
    var penEraserActive by remember { mutableStateOf(false) }
    var penCanvasRef by remember { mutableStateOf<PenCanvasView?>(null) }
    var dragLock by remember { mutableStateOf(false) }
    var padSensitivity by remember { mutableFloatStateOf(1.25f) }

    // Transient clipboard toast pill
    var toastText by remember { mutableStateOf<String?>(null) }

    // 4-Slide HorizontalPager: 0=Gboard, 1=Extra Keys, 2=Full PC Keyboard, 3=Full-Screen Mouse/Pen
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { 4 })
    var handleDragAccum by remember { mutableFloatStateOf(0f) }

    fun toggleOrientation() {
        if (onCycleOrientation != null) {
            onCycleOrientation()
        } else {
            localOrientation = localOrientation.next()
        }
    }

    fun showTransientFeedback(msg: String) {
        toastText = msg
        scope.launch {
            delay(2100L)
            if (toastText == msg) toastText = null
        }
    }

    fun openSystemKeyboard() {
        runCatching { focusRequester.requestFocus() }
        keyboardController?.show()
    }

    fun hideSystemKeyboard() {
        keyboardController?.hide()
    }

    LaunchedEffect(pagerState.currentPage) {
        if (pagerState.currentPage == 0) {
            delay(90L)
            openSystemKeyboard()
        } else {
            hideSystemKeyboard()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            keyboardController?.hide()
            modController.releaseAll()
            transportManager.sendReleaseAll()
        }
    }

    fun sendMouse(dx: Short = 0, dy: Short = 0, wheelV: Short = 0, wheelH: Short = 0, buttons: Int = 0) {
        val effectiveButtons = if (dragLock) buttons or 0x01 else buttons
        val payload = BinaryCodec.encodeMouse(dx, dy, wheelV, wheelH, effectiveButtons)
        transportManager.enqueueEncrypted(MessageType.MOUSE, payload)
    }

    fun sendHidTap(hidUsage: Int, extraModMask: Int = 0) {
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
    }

    fun sendCombo(modMask: Int, hidUsage: Int) {
        val allMods = modController.activeBitmask() or modMask
        transportManager.enqueueEncrypted(MessageType.KEY, BinaryCodec.encodeKey(hidUsage, true, allMods))
        transportManager.enqueueEncrypted(MessageType.KEY, BinaryCodec.encodeKey(hidUsage, false, allMods))
        modController.consumeSticky()
        modRevision++
    }

    fun triggerClipboardPaste() {
        scope.launch {
            when (val res = transportManager.sendClipboardFromDevice(autoPaste = true)) {
                is ClipboardSendResult.TextSent -> showTransientFeedback("Pasted ${res.charCount} chars")
                is ClipboardSendResult.ImageSent -> showTransientFeedback("Pasted screenshot (${res.byteCount / 1024} KB)")
                ClipboardSendResult.Empty -> showTransientFeedback("Clipboard is empty")
                is ClipboardSendResult.Error -> showTransientFeedback(res.reason)
            }
        }
    }

    AuroraBackdrop(modifier = Modifier.imePadding()) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Hidden 1dp focusable IME bridge (zero visible text box)
            BasicTextField(
                value = imeField,
                onValueChange = { updated ->
                    val nextText = updated.text
                    if (nextText.isEmpty()) {
                        committedBuffer = IME_SENTINEL
                        imeField = TextFieldValue(IME_SENTINEL, TextRange(1))
                        transportManager.enqueueEncrypted(MessageType.TEXT, BinaryCodec.encodeText(1, ""))
                        return@BasicTextField
                    }
                    if (!nextText.startsWith(IME_SENTINEL)) {
                        val normalized = IME_SENTINEL + nextText
                        val diff = GboardDiffEngine.computeDiff(committedBuffer, normalized)
                        if (diff.backspaces > 0 || diff.insertText.isNotEmpty()) {
                            transportManager.enqueueEncrypted(
                                MessageType.TEXT,
                                BinaryCodec.encodeText(diff.backspaces, diff.insertText)
                            )
                        }
                        committedBuffer = normalized
                        imeField = TextFieldValue(normalized, TextRange(normalized.length))
                        return@BasicTextField
                    }

                    val diff = GboardDiffEngine.computeDiff(committedBuffer, nextText)
                    if (diff.backspaces > 0 || diff.insertText.isNotEmpty()) {
                        val newlineIdx = diff.insertText.indexOf('\n')
                        if (newlineIdx >= 0) {
                            val beforeNl = diff.insertText.substring(0, newlineIdx)
                            val afterNl = diff.insertText.substring(newlineIdx + 1)
                            if (diff.backspaces > 0 || beforeNl.isNotEmpty()) {
                                transportManager.enqueueEncrypted(
                                    MessageType.TEXT,
                                    BinaryCodec.encodeText(diff.backspaces, beforeNl)
                                )
                            }
                            sendHidTap(0x28) // Enter
                            if (afterNl.isNotEmpty()) {
                                transportManager.enqueueEncrypted(
                                    MessageType.TEXT,
                                    BinaryCodec.encodeText(0, afterNl)
                                )
                            }
                            committedBuffer = IME_SENTINEL
                            imeField = TextFieldValue(IME_SENTINEL, TextRange(1))
                            return@BasicTextField
                        }
                        transportManager.enqueueEncrypted(
                            MessageType.TEXT,
                            BinaryCodec.encodeText(diff.backspaces, diff.insertText)
                        )
                    }

                    if (updated.composition == null && nextText.length > 96) {
                        committedBuffer = IME_SENTINEL
                        imeField = TextFieldValue(IME_SENTINEL, TextRange(1))
                    } else {
                        committedBuffer = nextText
                        imeField = updated
                    }
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Default
                ),
                singleLine = false,
                modifier = Modifier
                    .size(1.dp)
                    .alpha(0f)
                    .focusRequester(focusRequester)
                    .onPreviewKeyEvent { keyEvent ->
                        if (keyEvent.type == KeyEventType.KeyDown) {
                            when (keyEvent.key) {
                                Key.Enter -> {
                                    sendHidTap(0x28)
                                    true
                                }
                                Key.Backspace -> {
                                    if (committedBuffer.length <= 1) {
                                        transportManager.enqueueEncrypted(MessageType.TEXT, BinaryCodec.encodeText(1, ""))
                                        true
                                    } else {
                                        false
                                    }
                                }
                                else -> false
                            }
                        } else {
                            false
                        }
                    }
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = if (isLandscape) 10.dp else 10.dp, vertical = 6.dp)
            ) {
                if (showLatencyHud) {
                    LatencyHudOverlay(snapshot = latency)
                    Spacer(Modifier.height(6.dp))
                }

                // TOP HALF (Slides 1..3) OR FULL-SCREEN (Slide 4) Interactive Mouse Pad / Pen Tab
                val isFullScreenPad = pagerState.currentPage == 3
                val padModifier = if (isFullScreenPad) {
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                } else {
                    Modifier
                        .fillMaxWidth()
                        .weight(if (isLandscape) 0.42f else 0.48f)
                }

                InteractivePadSurface(
                    penMode = penPadActive,
                    eraserActive = penEraserActive,
                    pcAspectRatio = pcAspect,
                    dragLock = dragLock,
                    sensitivity = padSensitivity,
                    isFullScreen = isFullScreenPad,
                    orientationLabel = activeOrientation.shortLabel,
                    onTogglePenMode = {
                        penPadActive = !penPadActive
                        if (penPadActive) dragLock = false
                    },
                    onToggleEraser = { penEraserActive = !penEraserActive },
                    onClearPen = { penCanvasRef?.clearCanvas() },
                    onPenViewReady = { penCanvasRef = it },
                    onToggleDragLock = {
                        dragLock = !dragLock
                        sendMouse(buttons = if (dragLock) 0x01 else 0)
                    },
                    onToggleOrientation = ::toggleOrientation,
                    onCycleSlideBack = {
                        scope.launch { pagerState.animateScrollToPage(0) }
                    },
                    onMouseEvent = { dx, dy, wv, wh, btns ->
                        sendMouse(dx = dx, dy = dy, wheelV = wv, wheelH = wh, buttons = btns)
                    },
                    modifier = padModifier
                )

                Spacer(Modifier.height(6.dp))

                // SLIM SWIPE HANDLE BAR WITH 4 DOTS (Isolated swipe target between Pad and Deck)
                SlideHandleBar(
                    currentPage = pagerState.currentPage,
                    pageCount = 4,
                    onSelectPage = { idx -> scope.launch { pagerState.animateScrollToPage(idx) } },
                    onDragStep = { delta ->
                        handleDragAccum += delta
                    },
                    onDragEnd = {
                        val threshold = 44f
                        val cur = pagerState.currentPage
                        if (handleDragAccum <= -threshold && cur < 3) {
                            scope.launch { pagerState.animateScrollToPage(cur + 1) }
                        } else if (handleDragAccum >= threshold && cur > 0) {
                            scope.launch { pagerState.animateScrollToPage(cur - 1) }
                        }
                        handleDragAccum = 0f
                    }
                )

                // BOTTOM 4-SLIDE PAGER (Collapsed when Slide 4 Full-Screen Pad is active)
                if (!isFullScreenPad) {
                    Spacer(Modifier.height(6.dp))
                    HorizontalPager(
                        state = pagerState,
                        userScrollEnabled = false,
                        beyondViewportPageCount = 0,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(if (isLandscape) 0.58f else 0.52f)
                    ) { page ->
                        when (page) {
                            0 -> Slide1SystemKeyboardDeck(
                                modRevision = modRevision,
                                modController = modController,
                                orientationLabel = activeOrientation.shortLabel,
                                onPaste = ::triggerClipboardPaste,
                                onOpenGboard = ::openSystemKeyboard,
                                onCycleOrientation = ::toggleOrientation,
                                onTapHid = { usage -> sendHidTap(usage) },
                                onToggleMod = { mod ->
                                    val next = modController.tap(mod)
                                    modRevision++
                                    transportManager.enqueueEncrypted(
                                        MessageType.KEY,
                                        BinaryCodec.encodeKey(mod.hidUsage, next != ModifierMode.OFF, modController.activeBitmask())
                                    )
                                }
                            )
                            1 -> Slide2ExtraPcKeysDeck(
                                modRevision = modRevision,
                                modController = modController,
                                isLandscape = isLandscape,
                                onTapHid = { usage -> sendHidTap(usage) },
                                onCombo = { mask, usage -> sendCombo(mask, usage) },
                                onReleaseAll = {
                                    modController.releaseAll()
                                    modRevision++
                                    transportManager.sendReleaseAll()
                                },
                                onToggleMod = { mod ->
                                    val next = modController.tap(mod)
                                    modRevision++
                                    transportManager.enqueueEncrypted(
                                        MessageType.KEY,
                                        BinaryCodec.encodeKey(mod.hidUsage, next != ModifierMode.OFF, modController.activeBitmask())
                                    )
                                }
                            )
                            2 -> Slide3BuiltInPcKeyboardDeck(
                                modRevision = modRevision,
                                modController = modController,
                                isLandscape = isLandscape,
                                onTapHid = { spec -> sendHidTap(spec.hidUsage, spec.shiftMask) },
                                onToggleMod = { mod ->
                                    val next = modController.tap(mod)
                                    modRevision++
                                    transportManager.enqueueEncrypted(
                                        MessageType.KEY,
                                        BinaryCodec.encodeKey(mod.hidUsage, next != ModifierMode.OFF, modController.activeBitmask())
                                    )
                                }
                            )
                            else -> Box(modifier = Modifier.fillMaxSize())
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = toastText != null,
                enter = fadeIn(tween(140)),
                exit = fadeOut(tween(180)),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(LinklyPalette.HeaderBarBg)
                        .border(1.dp, LinklyPalette.SpecularRimTopLeft, RoundedCornerShape(999.dp))
                        .padding(horizontal = 14.dp, vertical = 7.dp)
                ) {
                    Text(
                        text = toastText ?: "",
                        color = LinklyPalette.TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            if (showCornerSwitcher) {
                CornerQuickSwitcher(
                    activeRoute = LinklyRoute.KEYBOARD,
                    onSwitchRoute = { next ->
                        hideSystemKeyboard()
                        modController.releaseAll()
                        onSwitchRoute(next)
                    },
                    onHome = {
                        hideSystemKeyboard()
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
private fun InteractivePadSurface(
    penMode: Boolean,
    eraserActive: Boolean,
    pcAspectRatio: Float,
    dragLock: Boolean,
    sensitivity: Float,
    isFullScreen: Boolean,
    orientationLabel: String,
    onTogglePenMode: () -> Unit,
    onToggleEraser: () -> Unit,
    onClearPen: () -> Unit,
    onPenViewReady: (PenCanvasView) -> Unit,
    onToggleDragLock: () -> Unit,
    onToggleOrientation: () -> Unit,
    onCycleSlideBack: () -> Unit,
    onMouseEvent: (Short, Short, Short, Short, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(22.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .then(
                if (penMode) {
                    Modifier.background(Color(0xFF04070E), shape)
                } else {
                    Modifier
                        .background(
                            Brush.verticalGradient(
                                listOf(LinklyPalette.GlassFillTop, LinklyPalette.GlassFillBottom)
                            ),
                            shape
                        )
                        .border(
                            1.5.dp,
                            Brush.linearGradient(
                                listOf(LinklyPalette.SpecularRimTopLeft, LinklyPalette.SpecularRimBottomRight)
                            ),
                            shape
                        )
                }
            )
    ) {
        if (penMode) {
            val zone = remember { WritingZone(enabled = false) }
            AndroidView(
                factory = { ctx ->
                    PenCanvasView(ctx, transportManager = com.linkly.app.net.LinklyTransportManager.getInstance(ctx)).apply {
                        onPenViewReady(this)
                    }
                },
                update = { view ->
                    view.eraserActive = eraserActive
                    view.pcAspectRatio = pcAspectRatio
                    view.writingZone = zone
                },
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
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
                                        onMouseEvent(dx, dy, 0, 0, 0)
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
                                        onMouseEvent(0, 0, (-stepV).toShort(), stepH.toShort(), 0)
                                    }
                                    active.forEach { it.consume() }
                                } else if (maxPointers > 0) {
                                    val elapsed = System.currentTimeMillis() - downTimeMs
                                    if (elapsed < 220L && movedDist < 18f) {
                                        if (maxPointers == 1) {
                                            onMouseEvent(0, 0, 0, 0, 0x01)
                                            onMouseEvent(0, 0, 0, 0, 0)
                                        } else {
                                            onMouseEvent(0, 0, 0, 0, 0x02)
                                            onMouseEvent(0, 0, 0, 0, 0)
                                        }
                                    }
                                    maxPointers = 0
                                }
                            }
                        }
                    }
            ) {
                Text(
                    text = if (isFullScreen) "Full-Screen Touchpad" else "Touchpad",
                    color = LinklyPalette.TextMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        // Corner Pen Tab toggle + mini controls
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(8.dp)
        ) {
            if (isFullScreen) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(LinklyPalette.HeaderBarBg)
                        .border(1.dp, LinklyPalette.SpecularRimTopLeft, RoundedCornerShape(999.dp))
                        .clickable(onClick = onToggleOrientation)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Rounded.ScreenRotation, contentDescription = "Rotate", tint = LinklyPalette.TextPrimary, modifier = Modifier.size(14.dp))
                        Text(orientationLabel, color = LinklyPalette.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(LinklyPalette.HeaderBarBg)
                        .border(1.dp, LinklyPalette.SpecularRimTopLeft, RoundedCornerShape(999.dp))
                        .clickable(onClick = onCycleSlideBack)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Rounded.Keyboard, contentDescription = "Show Deck", tint = LinklyPalette.TextPrimary, modifier = Modifier.size(14.dp))
                        Text("Keys", color = LinklyPalette.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }

            if (penMode) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (eraserActive) Color(0xFF9F1239) else Color(0xCC0D1424))
                        .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(999.dp))
                        .clickable(onClick = onToggleEraser)
                        .padding(horizontal = 9.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Rounded.AutoFixNormal, contentDescription = "Eraser", tint = Color.White, modifier = Modifier.size(15.dp))
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0xCC0D1424))
                        .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(999.dp))
                        .clickable(onClick = onClearPen)
                        .padding(horizontal = 9.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Clear", tint = Color.White, modifier = Modifier.size(15.dp))
                }
            } else {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (dragLock) LinklyPalette.AccentBlue else LinklyPalette.HeaderBarBg)
                        .border(1.dp, LinklyPalette.SpecularRimTopLeft, RoundedCornerShape(999.dp))
                        .clickable(onClick = onToggleDragLock)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = if (dragLock) "Drag ON" else "Drag",
                        color = if (dragLock) Color.White else LinklyPalette.TextSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (penMode) LinklyPalette.AccentBlue else LinklyPalette.HeaderBarBg)
                    .border(1.dp, LinklyPalette.SpecularRimTopLeft, RoundedCornerShape(999.dp))
                    .clickable(onClick = onTogglePenMode)
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(
                        imageVector = if (penMode) Icons.Rounded.Mouse else Icons.Rounded.Draw,
                        contentDescription = if (penMode) "Switch to Mouse Pad" else "Switch to Pen Tab",
                        tint = if (penMode) Color.White else LinklyPalette.TextPrimary,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = if (penMode) "Mouse" else "Pen",
                        color = if (penMode) Color.White else LinklyPalette.TextPrimary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun SlideHandleBar(
    currentPage: Int,
    pageCount: Int,
    onSelectPage: (Int) -> Unit,
    onDragStep: (Float) -> Unit,
    onDragEnd: () -> Unit
) {
    val slideTitles = listOf("Gboard", "PC Keys", "Keyboard", "Full Pad")
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(999.dp))
            .background(LinklyPalette.HeaderBarBg)
            .border(1.dp, LinklyPalette.SpecularRimTopLeft, RoundedCornerShape(999.dp))
            .pointerInput(currentPage) {
                detectHorizontalDragGestures(
                    onHorizontalDrag = { _, dragAmount -> onDragStep(dragAmount) },
                    onDragEnd = onDragEnd
                )
            }
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(
            text = slideTitles.getOrElse(currentPage) { "Gboard" },
            color = LinklyPalette.TextSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            for (idx in 0 until pageCount) {
                val active = idx == currentPage
                val dotW by animateDpAsState(
                    targetValue = if (active) 20.dp else 7.dp,
                    animationSpec = tween(180),
                    label = "slideDotW"
                )
                val dotColor by animateColorAsState(
                    targetValue = if (active) LinklyPalette.AccentBlue else LinklyPalette.TextMuted.copy(alpha = 0.45f),
                    animationSpec = tween(180),
                    label = "slideDotC"
                )
                Box(
                    modifier = Modifier
                        .size(width = dotW, height = 7.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                        .clickable { onSelectPage(idx) }
                )
            }
        }
    }
}

@Composable
private fun Slide1SystemKeyboardDeck(
    modRevision: Int,
    modController: ModifierStateController,
    orientationLabel: String,
    onPaste: () -> Unit,
    onOpenGboard: () -> Unit,
    onCycleOrientation: () -> Unit,
    onTapHid: (Int) -> Unit,
    onToggleMod: (PcModifier) -> Unit
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        // Minimal 1-row quick bar above auto-opened Gboard: Paste, Esc, Tab, Ctrl, Alt, Rotate
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            val ctrlOn = if (modRevision >= 0) modController.modeOf(PcModifier.CTRL) != ModifierMode.OFF else false
            val altOn = if (modRevision >= 0) modController.modeOf(PcModifier.ALT) != ModifierMode.OFF else false

            QuickBarChip(
                label = "Paste",
                icon = Icons.Rounded.ContentPaste,
                accent = true,
                onClick = onPaste,
                modifier = Modifier.weight(1.25f)
            )
            QuickBarChip(label = "Esc", onClick = { onTapHid(0x29) }, modifier = Modifier.weight(0.9f))
            QuickBarChip(label = "Tab", onClick = { onTapHid(0x2B) }, modifier = Modifier.weight(0.9f))
            QuickBarChip(label = "Ctrl", active = ctrlOn, onClick = { onToggleMod(PcModifier.CTRL) }, modifier = Modifier.weight(0.95f))
            QuickBarChip(label = "Alt", active = altOn, onClick = { onToggleMod(PcModifier.ALT) }, modifier = Modifier.weight(0.9f))
            QuickBarChip(
                label = orientationLabel,
                icon = Icons.Rounded.ScreenRotation,
                onClick = onCycleOrientation,
                modifier = Modifier.weight(1f)
            )
        }

        // Clean tap-to-refocus surface for Gboard (no text box)
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(18.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(LinklyPalette.GlassFillTop, LinklyPalette.GlassFillBottom)
                    )
                )
                .border(1.dp, LinklyPalette.SpecularRimTopLeft, RoundedCornerShape(18.dp))
                .clickable(onClick = onOpenGboard)
                .padding(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Rounded.Keyboard, contentDescription = null, tint = LinklyPalette.AccentBlue, modifier = Modifier.size(18.dp))
                Text(
                    text = "System Keyboard Active · Tap to focus Gboard",
                    color = LinklyPalette.TextSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun Slide2ExtraPcKeysDeck(
    modRevision: Int,
    modController: ModifierStateController,
    isLandscape: Boolean,
    onTapHid: (Int) -> Unit,
    onCombo: (Int, Int) -> Unit,
    onReleaseAll: () -> Unit,
    onToggleMod: (PcModifier) -> Unit
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(if (isLandscape) 6.dp else 8.dp),
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        // Quick Shortcuts Row
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            DeckShortcutButton("Ctrl+C", Modifier.weight(1f)) { onCombo(PcModifier.CTRL.mask, 0x06) }
            DeckShortcutButton("Ctrl+V", Modifier.weight(1f)) { onCombo(PcModifier.CTRL.mask, 0x19) }
            DeckShortcutButton("Ctrl+X", Modifier.weight(1f)) { onCombo(PcModifier.CTRL.mask, 0x1B) }
            DeckShortcutButton("Ctrl+Z", Modifier.weight(1f)) { onCombo(PcModifier.CTRL.mask, 0x1D) }
            DeckShortcutButton("Alt+Tab", Modifier.weight(1f)) { onCombo(PcModifier.ALT.mask, 0x2B) }
            DeckShortcutButton("Win+D", Modifier.weight(1f)) { onCombo(PcModifier.WIN.mask, 0x07) }
        }

        // Sticky / Locking Modifiers
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            for (mod in PcModifier.entries) {
                val mode = if (modRevision >= 0) modController.modeOf(mod) else ModifierMode.OFF
                val suffix = when (mode) {
                    ModifierMode.OFF -> ""
                    ModifierMode.STICKY -> " •"
                    ModifierMode.LOCKED -> " ★"
                }
                QuickBarChip(
                    label = "${mod.label}$suffix",
                    active = mode != ModifierMode.OFF,
                    onClick = { onToggleMod(mod) },
                    modifier = Modifier.weight(1f)
                )
            }
            QuickBarChip(label = "Rel All", onClick = onReleaseAll, modifier = Modifier.weight(1f))
        }

        // F1-F12 (2 compact rows of 6)
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.fillMaxWidth()) {
            FUNCTION_KEYS.take(6).forEach { key ->
                CompactKeycap(key.label, Modifier.weight(1f)) { onTapHid(key.hidUsage) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.fillMaxWidth()) {
            FUNCTION_KEYS.drop(6).forEach { key ->
                CompactKeycap(key.label, Modifier.weight(1f)) { onTapHid(key.hidUsage) }
            }
        }

        // Extra Editing Keys (Esc, Tab, Ins, Del, Home, End, PgUp, PgDn, PrtSc)
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.fillMaxWidth()) {
            EXTRA_EDIT_KEYS.take(5).forEach { key ->
                CompactKeycap(key.label, Modifier.weight(1f)) { onTapHid(key.hidUsage) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.fillMaxWidth()) {
            EXTRA_EDIT_KEYS.drop(5).forEach { key ->
                CompactKeycap(key.label, Modifier.weight(1f)) { onTapHid(key.hidUsage) }
            }
        }

        // Arrow Cluster
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            CompactKeycap("←", Modifier.width(56.dp)) { onTapHid(0x50) }
            CompactKeycap("↑", Modifier.width(56.dp)) { onTapHid(0x52) }
            CompactKeycap("↓", Modifier.width(56.dp)) { onTapHid(0x51) }
            CompactKeycap("→", Modifier.width(56.dp)) { onTapHid(0x4F) }
        }
    }
}

@Composable
private fun Slide3BuiltInPcKeyboardDeck(
    modRevision: Int,
    modController: ModifierStateController,
    isLandscape: Boolean,
    onTapHid: (PcKeySpec) -> Unit,
    onToggleMod: (PcModifier) -> Unit
) {
    val rowGap = if (isLandscape) 4.dp else 5.dp
    val keyH = if (isLandscape) 34.dp else 40.dp
    Column(
        verticalArrangement = Arrangement.spacedBy(rowGap),
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        @Composable
        fun KeyRow(keys: List<PcKeySpec>) {
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.fillMaxWidth()) {
                keys.forEach { spec ->
                    CompactKeycap(
                        label = spec.label,
                        height = keyH,
                        modifier = Modifier.weight(spec.weight)
                    ) { onTapHid(spec) }
                }
            }
        }

        KeyRow(FULL_PC_ROW_NUMS)
        KeyRow(FULL_PC_ROW_TOP)
        KeyRow(FULL_PC_ROW_MID)
        KeyRow(FULL_PC_ROW_BOT)

        // Space + Modifiers + Arrow Cluster Bottom Row
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.fillMaxWidth()) {
            val ctrlOn = if (modRevision >= 0) modController.modeOf(PcModifier.CTRL) != ModifierMode.OFF else false
            val shiftOn = if (modRevision >= 0) modController.modeOf(PcModifier.SHIFT) != ModifierMode.OFF else false
            val winOn = if (modRevision >= 0) modController.modeOf(PcModifier.WIN) != ModifierMode.OFF else false
            val altOn = if (modRevision >= 0) modController.modeOf(PcModifier.ALT) != ModifierMode.OFF else false

            CompactKeycap("Ctrl", Modifier.weight(1.1f), height = keyH, active = ctrlOn) { onToggleMod(PcModifier.CTRL) }
            CompactKeycap("Shift", Modifier.weight(1.1f), height = keyH, active = shiftOn) { onToggleMod(PcModifier.SHIFT) }
            CompactKeycap("Win", Modifier.weight(0.95f), height = keyH, active = winOn) { onToggleMod(PcModifier.WIN) }
            CompactKeycap("Alt", Modifier.weight(0.95f), height = keyH, active = altOn) { onToggleMod(PcModifier.ALT) }
            CompactKeycap("Space", Modifier.weight(2.6f), height = keyH) { onTapHid(PcKeySpec("Space", 0x2C)) }
            CompactKeycap("←", Modifier.weight(0.85f), height = keyH) { onTapHid(PcKeySpec("←", 0x50)) }
            CompactKeycap("↓", Modifier.weight(0.85f), height = keyH) { onTapHid(PcKeySpec("↓", 0x51)) }
            CompactKeycap("→", Modifier.weight(0.85f), height = keyH) { onTapHid(PcKeySpec("→", 0x4F)) }
        }
    }
}

@Composable
private fun QuickBarChip(
    label: String,
    modifier: Modifier = Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    active: Boolean = false,
    accent: Boolean = false,
    onClick: () -> Unit
) {
    val bg = when {
        accent || active -> LinklyPalette.AccentBlue
        else -> LinklyPalette.KeycapBg
    }
    val fg = if (accent || active) Color.White else LinklyPalette.TextPrimary
    val shape = RoundedCornerShape(999.dp)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .height(38.dp)
            .clip(shape)
            .background(bg)
            .border(1.dp, LinklyPalette.SpecularRimTopLeft, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(13.dp))
            }
            Text(label, color = fg, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

@Composable
private fun DeckShortcutButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Button(
        onClick = onClick,
        shape = shape,
        colors = ButtonDefaults.buttonColors(containerColor = LinklyPalette.AccentBlue),
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
        modifier = modifier
            .height(36.dp)
            .border(1.dp, Color(0x44FFFFFF), shape)
    ) {
        Text(label, color = Color.White, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun CompactKeycap(
    label: String,
    modifier: Modifier = Modifier,
    height: androidx.compose.ui.unit.Dp = 38.dp,
    active: Boolean = false,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(10.dp)
    Button(
        onClick = onClick,
        shape = shape,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (active) LinklyPalette.AccentBlue else LinklyPalette.KeycapBg
        ),
        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp),
        modifier = modifier
            .height(height)
            .border(1.dp, LinklyPalette.SpecularRimTopLeft, shape)
    ) {
        Text(
            text = label,
            color = if (active) Color.White else LinklyPalette.TextPrimary,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}
