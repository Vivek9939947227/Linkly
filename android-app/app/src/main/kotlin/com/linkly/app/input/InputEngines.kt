package com.linkly.app.input

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt

data class TextDiffOp(val backspaces: Int, val insertText: String)

/**
 * Computes minimal backspace + UTF-8 insertion diffs for soft IME / Gboard autocorrect & emoji.
 */
object GboardDiffEngine {
    fun computeDiff(previous: String, current: String): TextDiffOp {
        val minLen = minOf(previous.length, current.length)
        var common = 0
        while (common < minLen && previous[common] == current[common]) {
            common++
        }
        // Avoid splitting a UTF-16 surrogate pair across the boundary
        if (common > 0 && Character.isHighSurrogate(previous[common - 1])) {
            common--
        }
        val deletedTail = previous.substring(common)
        val backspaces = deletedTail.codePointCount(0, deletedTail.length)
        val insertText = current.substring(common)
        return TextDiffOp(backspaces = backspaces, insertText = insertText)
    }
}

enum class ModifierMode { OFF, STICKY, LOCKED }

enum class PcModifier(val mask: Int, val hidUsage: Int, val label: String) {
    CTRL(0x01, 0xE0, "Ctrl"),
    SHIFT(0x02, 0xE1, "Shift"),
    ALT(0x04, 0xE2, "Alt"),
    WIN(0x08, 0xE3, "Win")
}

/**
 * 1-tap = Sticky (auto-clears after next key press), 2-tap = Locked, 3-tap = Off.
 */
class ModifierStateController {
    private val modes = mutableMapOf(
        PcModifier.CTRL to ModifierMode.OFF,
        PcModifier.SHIFT to ModifierMode.OFF,
        PcModifier.ALT to ModifierMode.OFF,
        PcModifier.WIN to ModifierMode.OFF
    )

    fun tap(modifier: PcModifier): ModifierMode {
        val next = when (modes[modifier] ?: ModifierMode.OFF) {
            ModifierMode.OFF -> ModifierMode.STICKY
            ModifierMode.STICKY -> ModifierMode.LOCKED
            ModifierMode.LOCKED -> ModifierMode.OFF
        }
        modes[modifier] = next
        return next
    }

    fun modeOf(modifier: PcModifier): ModifierMode = modes[modifier] ?: ModifierMode.OFF

    fun activeBitmask(): Int {
        var mask = 0
        for ((mod, mode) in modes) {
            if (mode != ModifierMode.OFF) mask = mask or mod.mask
        }
        return mask
    }

    fun consumeSticky(): List<PcModifier> {
        val cleared = mutableListOf<PcModifier>()
        for (mod in PcModifier.entries) {
            if (modes[mod] == ModifierMode.STICKY) {
                modes[mod] = ModifierMode.OFF
                cleared.add(mod)
            }
        }
        return cleared
    }

    fun releaseAll() {
        for (mod in PcModifier.entries) {
            modes[mod] = ModifierMode.OFF
        }
    }
}

/**
 * Splits relative HID mouse deltas into chunks strictly within [-127, 127] (never -128).
 */
object HidDeltaSplitter {
    fun split(dx: Int, dy: Int): List<Pair<Int, Int>> {
        if (dx == 0 && dy == 0) return emptyList()
        val out = mutableListOf<Pair<Int, Int>>()
        var rx = dx
        var ry = dy
        while (rx != 0 || ry != 0) {
            val sx = rx.coerceIn(-127, 127)
            val sy = ry.coerceIn(-127, 127)
            out.add(sx to sy)
            rx -= sx
            ry -= sy
        }
        return out
    }
}

object TrackpadAccelerator {
    fun scale(rawDx: Float, rawDy: Float, sensitivity: Float): Pair<Short, Short> {
        val speed = hypot(rawDx.toDouble(), rawDy.toDouble()).toFloat()
        val gain = (1f + (speed / 28f).pow(0.75f)).coerceIn(1f, 3.2f) * sensitivity.coerceIn(0.4f, 2.5f)
        val sx = (rawDx * gain).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        val sy = (rawDy * gain).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        if (sx == 0.toShort() && abs(rawDx) > 0.35f) {
            return (if (rawDx > 0f) 1 else -1).toShort() to sy
        }
        if (sy == 0.toShort() && abs(rawDy) > 0.35f) {
            return sx to (if (rawDy > 0f) 1 else -1).toShort()
        }
        return sx to sy
    }
}
