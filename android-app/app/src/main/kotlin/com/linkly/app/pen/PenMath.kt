package com.linkly.app.pen

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow

enum class PressureCurve(val label: String, val gamma: Float) {
    SOFT("Soft", 0.65f),
    LINEAR("Linear", 1.0f),
    FIRM("Firm", 1.55f);

    fun toU16(rawPressure: Float): Int {
        val clamped = rawPressure.coerceIn(0f, 1f)
        if (clamped <= 0f) return 0
        val curved = clamped.toDouble().pow(gamma.toDouble()).toFloat().coerceIn(0f, 1f)
        return (curved * 65535f).toInt().coerceIn(0, 65535)
    }
}

class LowPassFilter {
    private var initialized = false
    private var prev = 0f

    fun filter(value: Float, alpha: Float): Float {
        if (!initialized) {
            initialized = true
            prev = value
            return value
        }
        val next = alpha * value + (1f - alpha) * prev
        prev = next
        return next
    }

    fun reset() {
        initialized = false
        prev = 0f
    }
}

class OneEuroFilter1D(
    private val minCutoff: Float = 1.6f,
    private val beta: Float = 0.04f,
    private val dCutoff: Float = 1.0f
) {
    private val xFilter = LowPassFilter()
    private val dxFilter = LowPassFilter()
    private var lastValue = 0f
    private var lastTimeSec = -1.0

    fun filter(value: Float, timeSec: Double): Float {
        if (lastTimeSec < 0.0) {
            lastTimeSec = timeSec
            lastValue = value
            return xFilter.filter(value, 1f)
        }
        val dt = (timeSec - lastTimeSec).coerceAtLeast(1e-4).toFloat()
        lastTimeSec = timeSec
        val dValue = (value - lastValue) / dt
        lastValue = value

        val edValue = dxFilter.filter(dValue, alpha(dCutoff, dt))
        val cutoff = minCutoff + beta * abs(edValue)
        return xFilter.filter(value, alpha(cutoff, dt))
    }

    fun reset() {
        xFilter.reset()
        dxFilter.reset()
        lastTimeSec = -1.0
        lastValue = 0f
    }

    private fun alpha(cutoff: Float, dt: Float): Float {
        val tau = 1f / (2f * PI.toFloat() * cutoff)
        return 1f / (1f + tau / dt)
    }
}

class OneEuroFilter2D(
    minCutoff: Float = 1.6f,
    beta: Float = 0.04f,
    dCutoff: Float = 1.0f
) {
    private val filterX = OneEuroFilter1D(minCutoff, beta, dCutoff)
    private val filterY = OneEuroFilter1D(minCutoff, beta, dCutoff)

    fun filter(x: Float, y: Float, timeSec: Double): Pair<Float, Float> =
        filterX.filter(x, timeSec) to filterY.filter(y, timeSec)

    fun reset() {
        filterX.reset()
        filterY.reset()
    }
}

data class ActiveRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(1f)
    val height: Float get() = (bottom - top).coerceAtLeast(1f)
}

data class WritingZone(
    val enabled: Boolean = false,
    val scale: Float = 0.45f,
    val offsetX: Float = 0.275f,
    val offsetY: Float = 0.275f
) {
    fun pan(dx: Float, dy: Float): WritingZone {
        val maxOff = (1f - scale).coerceAtLeast(0f)
        return copy(
            offsetX = (offsetX + dx).coerceIn(0f, maxOff),
            offsetY = (offsetY + dy).coerceIn(0f, maxOff)
        )
    }

    fun centered(): WritingZone {
        val c = ((1f - scale) * 0.5f).coerceAtLeast(0f)
        return copy(offsetX = c, offsetY = c)
    }

    fun cycleScale(): WritingZone {
        val next = when {
            scale < 0.40f -> 0.45f
            scale < 0.55f -> 0.65f
            else -> 0.32f
        }
        val maxOff = (1f - next).coerceAtLeast(0f)
        val cx = (offsetX + scale * 0.5f) - next * 0.5f
        val cy = (offsetY + scale * 0.5f) - next * 0.5f
        return copy(
            scale = next,
            offsetX = cx.coerceIn(0f, maxOff),
            offsetY = cy.coerceIn(0f, maxOff)
        )
    }
}

object AspectRatioMapper {
    /**
     * Computes the largest centered 1:1 aspect-ratio-locked rectangle inside (surfaceW, surfaceH)
     * matching targetAspect (pcWidth / pcHeight) so circles and letters never stretch.
     */
    fun computeActiveRect(
        surfaceW: Float,
        surfaceH: Float,
        targetAspect: Float = 16f / 9f,
        marginPx: Float = 8f
    ): ActiveRect {
        if (surfaceW <= 2f || surfaceH <= 2f) return ActiveRect(0f, 0f, surfaceW, surfaceH)
        val availW = (surfaceW - marginPx * 2f).coerceAtLeast(1f)
        val availH = (surfaceH - marginPx * 2f).coerceAtLeast(1f)
        val safeAspect = targetAspect.coerceIn(0.4f, 4.0f)
        val surfaceAspect = availW / availH

        val rectW: Float
        val rectH: Float
        if (surfaceAspect > safeAspect) {
            rectH = availH
            rectW = availH * safeAspect
        } else {
            rectW = availW
            rectH = availW / safeAspect
        }
        val left = (surfaceW - rectW) * 0.5f
        val top = (surfaceH - rectH) * 0.5f
        return ActiveRect(left, top, left + rectW, top + rectH)
    }

    fun mapToScreen(
        rawX: Float,
        rawY: Float,
        activeRect: ActiveRect,
        zone: WritingZone = WritingZone(),
        leftHanded: Boolean = false
    ): Pair<Float, Float> {
        var nx = ((rawX - activeRect.left) / activeRect.width).coerceIn(0f, 1f)
        var ny = ((rawY - activeRect.top) / activeRect.height).coerceIn(0f, 1f)
        if (leftHanded) {
            nx = 1f - nx
            ny = 1f - ny
        }
        if (zone.enabled) {
            nx = (zone.offsetX + nx * zone.scale).coerceIn(0f, 1f)
            ny = (zone.offsetY + ny * zone.scale).coerceIn(0f, 1f)
        }
        return nx to ny
    }
}

object AreaMapper {
    fun map(
        rawX: Float,
        rawY: Float,
        width: Float,
        height: Float,
        rotationDeg: Int = 0,
        leftHanded: Boolean = false
    ): Pair<Float, Float> {
        if (width <= 1f || height <= 1f) return 0f to 0f
        var nx = (rawX / width).coerceIn(0f, 1f)
        var ny = (rawY / height).coerceIn(0f, 1f)
        if (leftHanded) {
            nx = 1f - nx
            ny = 1f - ny
        }
        return when (((rotationDeg % 360) + 360) % 360) {
            90 -> ny to (1f - nx)
            180 -> (1f - nx) to (1f - ny)
            270 -> (1f - ny) to nx
            else -> nx to ny
        }
    }
}

class PalmRejectionGate(private val lockWindowMs: Long = 300L) {
    private var lastStylusMs: Long = -10_000L

    fun recordStylusActivity(nowMs: Long) {
        lastStylusMs = nowMs
    }

    fun shouldAcceptFinger(nowMs: Long, enabled: Boolean): Boolean {
        if (!enabled) return true
        return (nowMs - lastStylusMs) > lockWindowMs
    }
}
