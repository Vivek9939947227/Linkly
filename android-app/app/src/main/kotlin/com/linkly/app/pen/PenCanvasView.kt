package com.linkly.app.pen

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import com.linkly.app.net.LinklyTransportManager
import com.linkly.protocol.BinaryCodec
import com.linkly.protocol.InputRecord
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

private data class LocalStroke(
    val path: Path,
    val pointsX: FloatArray,
    val pointsY: FloatArray
)

/**
 * Clean, zero-blur full-screen SurfaceView for accurate handwriting:
 * - 1:1 PC monitor aspect-ratio locked active box (no stretched circles/letters)
 * - requestUnbufferedDispatch + drains ALL MotionEvent historical points over reliable TCP_NODELAY
 * - Clean local ink preview + Windows Ink ERASER flag + Clear
 */
class PenCanvasView(
    context: Context,
    private val transportManager: LinklyTransportManager
) : SurfaceView(context), SurfaceHolder.Callback {

    var eraserActive: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                redrawSurface()
            }
        }

    var pcAspectRatio: Float = 16f / 9f
        set(value) {
            if (abs(field - value) > 0.005f) {
                field = value
                recomputeActiveRect()
                redrawSurface()
            }
        }

    var writingZone: WritingZone = WritingZone(enabled = false)
        set(value) {
            if (field != value) {
                field = value
                redrawSurface()
            }
        }

    private val filter = OneEuroFilter2D(minCutoff = 2.4f, beta = 0.06f)
    private val palmGate = PalmRejectionGate(lockWindowMs = 300L)
    private val activePath = Path()
    private val activePtsX = ArrayList<Float>(128)
    private val activePtsY = ArrayList<Float>(128)
    private var isDrawingLocal = false
    private val strokes = mutableListOf<LocalStroke>()

    private var activeRect = ActiveRect(0f, 0f, 1f, 1f)
    private val activeRectF = RectF()

    private val outerBgPaint = Paint().apply {
        color = Color.parseColor("#04070E")
        style = Paint.Style.FILL
    }
    private val canvasBgPaint = Paint().apply {
        color = Color.parseColor("#0A101F")
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
    }
    private val inkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F8FAFC")
        style = Paint.Style.STROKE
        strokeWidth = 4.6f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val hoverPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
    }

    private var surfaceReady = false
    private var hoverX = -1f
    private var hoverY = -1f

    init {
        holder.addCallback(this)
        isFocusable = true
        isFocusableInTouchMode = true
    }

    fun clearCanvas() {
        strokes.clear()
        activePath.reset()
        activePtsX.clear()
        activePtsY.clear()
        isDrawingLocal = false
        redrawSurface()
    }

    private fun recomputeActiveRect() {
        if (width <= 0 || height <= 0) return
        activeRect = AspectRatioMapper.computeActiveRect(
            surfaceW = width.toFloat(),
            surfaceH = height.toFloat(),
            targetAspect = pcAspectRatio,
            marginPx = 6f
        )
        activeRectF.set(activeRect.left, activeRect.top, activeRect.right, activeRect.bottom)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        surfaceReady = true
        recomputeActiveRect()
        redrawSurface()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        recomputeActiveRect()
        redrawSurface()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        surfaceReady = false
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        if (width <= 0 || height <= 0) return true
        val toolType = event.getToolType(0)
        val nowMs = SystemClock.uptimeMillis()
        if (toolType == MotionEvent.TOOL_TYPE_STYLUS || toolType == MotionEvent.TOOL_TYPE_ERASER) {
            palmGate.recordStylusActivity(nowMs)
        }
        hoverX = event.x
        hoverY = event.y
        val rec = buildRecord(
            rawX = event.x,
            rawY = event.y,
            rawPressure = 0f,
            tiltRad = event.getAxisValue(MotionEvent.AXIS_TILT),
            orientationRad = event.getAxisValue(MotionEvent.AXIS_ORIENTATION),
            distanceRaw = event.getAxisValue(MotionEvent.AXIS_DISTANCE),
            buttonState = event.buttonState,
            actionCode = 0,
            toolType = toolType,
            eventTimeMs = event.eventTime,
            bypassFilter = true
        )
        sendBatchesReliable(listOf(rec))
        redrawSurface()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (width <= 0 || height <= 0) return true
        requestUnbufferedDispatch(event)

        val toolType = event.getToolType(0)
        val nowMs = SystemClock.uptimeMillis()
        val isStylus = toolType == MotionEvent.TOOL_TYPE_STYLUS || toolType == MotionEvent.TOOL_TYPE_ERASER

        if (isStylus) {
            palmGate.recordStylusActivity(nowMs)
        } else if (!palmGate.shouldAcceptFinger(nowMs, enabled = true)) {
            return true
        }

        val effectiveEraser = eraserActive || toolType == MotionEvent.TOOL_TYPE_ERASER

        val actionCode: Byte = when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                filter.reset()
                if (effectiveEraser) {
                    eraseLocalStrokesNear(event.x, event.y)
                    isDrawingLocal = false
                } else {
                    activePath.reset()
                    activePtsX.clear()
                    activePtsY.clear()
                    activePath.moveTo(event.x, event.y)
                    activePtsX.add(event.x)
                    activePtsY.add(event.y)
                    isDrawingLocal = true
                }
                1
            }
            MotionEvent.ACTION_MOVE -> 2
            MotionEvent.ACTION_UP -> 3
            MotionEvent.ACTION_CANCEL -> {
                activePath.reset()
                activePtsX.clear()
                activePtsY.clear()
                isDrawingLocal = false
                4
            }
            else -> return true
        }

        hoverX = event.x
        hoverY = event.y

        // Drain ALL historical points without truncating so fast handwriting never omits strokes
        val allRecords = ArrayList<InputRecord>(event.historySize + 1)
        for (h in 0 until event.historySize) {
            val hx = event.getHistoricalX(0, h)
            val hy = event.getHistoricalY(0, h)
            val hp = event.getHistoricalPressure(0, h)
            if (actionCode == 2.toByte()) {
                if (effectiveEraser) {
                    eraseLocalStrokesNear(hx, hy)
                } else if (isDrawingLocal) {
                    activePath.lineTo(hx, hy)
                    activePtsX.add(hx)
                    activePtsY.add(hy)
                }
            }
            allRecords.add(
                buildRecord(
                    rawX = hx,
                    rawY = hy,
                    rawPressure = hp,
                    tiltRad = event.getHistoricalAxisValue(MotionEvent.AXIS_TILT, 0, h),
                    orientationRad = event.getHistoricalAxisValue(MotionEvent.AXIS_ORIENTATION, 0, h),
                    distanceRaw = event.getHistoricalAxisValue(MotionEvent.AXIS_DISTANCE, 0, h),
                    buttonState = event.buttonState,
                    actionCode = 2,
                    toolType = toolType,
                    eventTimeMs = event.getHistoricalEventTime(h),
                    bypassFilter = false
                )
            )
        }

        if (actionCode == 2.toByte()) {
            if (effectiveEraser) {
                eraseLocalStrokesNear(event.x, event.y)
            } else if (isDrawingLocal) {
                activePath.lineTo(event.x, event.y)
                activePtsX.add(event.x)
                activePtsY.add(event.y)
            }
        } else if (actionCode == 3.toByte()) {
            if (effectiveEraser) {
                eraseLocalStrokesNear(event.x, event.y)
            } else if (isDrawingLocal) {
                activePath.lineTo(event.x, event.y)
                activePtsX.add(event.x)
                activePtsY.add(event.y)
                strokes.add(
                    LocalStroke(
                        path = Path(activePath),
                        pointsX = activePtsX.toFloatArray(),
                        pointsY = activePtsY.toFloatArray()
                    )
                )
                activePath.reset()
                activePtsX.clear()
                activePtsY.clear()
                isDrawingLocal = false
            }
        }

        val isEndpoint = actionCode == 1.toByte() || actionCode == 3.toByte() || actionCode == 4.toByte()
        allRecords.add(
            buildRecord(
                rawX = event.x,
                rawY = event.y,
                rawPressure = if (actionCode == 3.toByte() || actionCode == 4.toByte()) 0f else event.pressure,
                tiltRad = event.getAxisValue(MotionEvent.AXIS_TILT),
                orientationRad = event.getAxisValue(MotionEvent.AXIS_ORIENTATION),
                distanceRaw = event.getAxisValue(MotionEvent.AXIS_DISTANCE),
                buttonState = event.buttonState,
                actionCode = actionCode,
                toolType = toolType,
                eventTimeMs = event.eventTime,
                bypassFilter = isEndpoint
            )
        )

        sendBatchesReliable(allRecords)
        redrawSurface()
        return true
    }

    private fun eraseLocalStrokesNear(ex: Float, ey: Float) {
        val radius = 26f
        strokes.removeAll { stroke ->
            var hit = false
            val xs = stroke.pointsX
            val ys = stroke.pointsY
            for (i in xs.indices) {
                if (hypot(xs[i] - ex, ys[i] - ey) <= radius) {
                    hit = true
                    break
                }
            }
            hit
        }
    }

    private fun buildRecord(
        rawX: Float,
        rawY: Float,
        rawPressure: Float,
        tiltRad: Float,
        orientationRad: Float,
        distanceRaw: Float,
        buttonState: Int,
        actionCode: Byte,
        toolType: Int,
        eventTimeMs: Long,
        bypassFilter: Boolean
    ): InputRecord {
        val (nxRaw, nyRaw) = AspectRatioMapper.mapToScreen(
            rawX = rawX,
            rawY = rawY,
            activeRect = activeRect,
            zone = writingZone,
            leftHanded = false
        )
        val (nx, ny) = if (!bypassFilter) {
            filter.filter(nxRaw, nyRaw, eventTimeMs / 1000.0)
        } else {
            nxRaw to nyRaw
        }

        val pressureU16 = if (actionCode == 1.toByte() || actionCode == 2.toByte()) {
            val effective = if (rawPressure <= 0f) 0.55f else rawPressure
            PressureCurve.LINEAR.toU16(effective)
        } else 0

        val tiltDeg = Math.toDegrees(tiltRad.toDouble()).coerceIn(0.0, 90.0)
        val tiltXDeg = (tiltDeg * sin(orientationRad.toDouble())).coerceIn(-90.0, 90.0)
        val tiltYDeg = (tiltDeg * cos(orientationRad.toDouble())).coerceIn(-90.0, 90.0)
        val orientDeg = ((Math.toDegrees(orientationRad.toDouble()) % 360.0) + 360.0) % 360.0

        val effectiveEraser = eraserActive || toolType == MotionEvent.TOOL_TYPE_ERASER
        var buttons = 0
        if ((buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0) buttons = buttons or 0x01
        if ((buttonState and MotionEvent.BUTTON_STYLUS_SECONDARY) != 0 || effectiveEraser) buttons = buttons or 0x02
        if (actionCode == 1.toByte() || actionCode == 2.toByte()) buttons = buttons or 0x04

        val toolByte: Byte = when {
            effectiveEraser -> 1
            toolType == MotionEvent.TOOL_TYPE_FINGER -> 2
            else -> 0
        }

        val distanceU16 = (distanceRaw.coerceIn(0f, 1f) * 65535f).roundToInt().coerceIn(0, 65535)
        return InputRecord(
            timeUs = eventTimeMs * 1_000L,
            x = nx.coerceIn(0f, 1f),
            y = ny.coerceIn(0f, 1f),
            pressure = pressureU16,
            tiltX = (tiltXDeg * 100.0).roundToInt().coerceIn(-9000, 9000).toShort(),
            tiltY = (tiltYDeg * 100.0).roundToInt().coerceIn(-9000, 9000).toShort(),
            orientation = (orientDeg * 100.0).roundToInt().coerceIn(0, 35999).toShort(),
            buttons = buttons.toShort(),
            distance = distanceU16,
            action = actionCode,
            tool = toolByte
        )
    }

    private fun sendBatchesReliable(records: List<InputRecord>) {
        if (records.isEmpty()) return
        var idx = 0
        while (idx < records.size) {
            val end = minOf(idx + 32, records.size)
            val chunk = records.subList(idx, end)
            val payload = BinaryCodec.encodeInputBatch(chunk)
            transportManager.sendPenInputReliable(payload)
            idx = end
        }
    }

    private fun redrawSurface() {
        if (!surfaceReady) return
        val canvas = holder.lockCanvas() ?: return
        try {
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), outerBgPaint)
            canvas.drawRoundRect(activeRectF, 12f, 12f, canvasBgPaint)

            canvas.save()
            canvas.clipRect(activeRectF)

            for (stroke in strokes) {
                canvas.drawPath(stroke.path, inkPaint)
            }
            if (isDrawingLocal) {
                canvas.drawPath(activePath, inkPaint)
            }
            canvas.restore()

            borderPaint.color = when {
                eraserActive -> Color.parseColor("#F43F5E")
                writingZone.enabled -> Color.parseColor("#0EA5E9")
                else -> Color.parseColor("#1E3A8A")
            }
            canvas.drawRoundRect(activeRectF, 12f, 12f, borderPaint)

            if (hoverX >= 0f && hoverY >= 0f) {
                hoverPaint.color = if (eraserActive) Color.parseColor("#FB7185") else Color.parseColor("#93C5FD")
                val r = if (eraserActive) 18f else 10f
                canvas.drawCircle(hoverX, hoverY, r, hoverPaint)
            }
        } finally {
            holder.unlockCanvasAndPost(canvas)
        }
    }
}
