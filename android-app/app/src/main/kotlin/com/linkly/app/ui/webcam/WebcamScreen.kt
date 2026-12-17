package com.linkly.app.ui.webcam

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.graphics.YuvImage
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Size
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.linkly.app.net.LatencySnapshot
import com.linkly.app.net.LinklyTransportManager
import com.linkly.app.ui.hud.LatencyHudOverlay
import com.linkly.app.ui.theme.LinklyPalette
import com.linkly.protocol.BinaryCodec
import com.linkly.protocol.MessageType
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/**
 * Strictly zero backdrop/glass blur over the camera preview surface (Errata #6).
 */
@Composable
fun WebcamScreen(
    transportManager: LinklyTransportManager,
    showLatencyHud: Boolean,
    latency: LatencySnapshot,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    var useFrontCamera by remember { mutableStateOf(true) }
    var streaming by remember { mutableStateOf(true) }
    var framesSent by remember { mutableIntStateOf(0) }
    var activeSizeLabel by remember { mutableStateOf("640x480") }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }

    // Automatically request CAMERA runtime permission when WebcamScreen opens
    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    val controller = remember {
        Camera2WebcamController(
            context = context,
            transportManager = transportManager,
            onFrameCount = { seq, label ->
                framesSent = seq
                activeSizeLabel = label
            }
        )
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, hasCameraPermission, useFrontCamera) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                controller.stop()
            } else if (event == Lifecycle.Event.ON_START && hasCameraPermission) {
                controller.resumeIfReady(front = useFrontCamera)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            controller.stop()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LinklyPalette.ObsidianBg)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .background(LinklyPalette.HeaderBarBg)
                .padding(horizontal = 8.dp, vertical = 6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = {
                    controller.stop()
                    onBack()
                }) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = LinklyPalette.TextPrimary)
                }
                Column {
                    Text("Webcam", color = LinklyPalette.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    Text(
                        text = if (streaming) "Live ($activeSizeLabel)" else "Stream Paused",
                        color = LinklyPalette.ConnectedEmerald,
                        fontSize = 11.5.sp
                    )
                }
            }

            Button(
                onClick = {
                    streaming = !streaming
                    controller.streamingEnabled = streaming
                },
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (streaming) Color(0xFF991B1B) else LinklyPalette.AccentBlue
                )
            ) {
                Text(if (streaming) "Pause" else "Stream", color = Color.White, fontSize = 12.sp)
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .background(LinklyPalette.HeaderBarBg)
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            FilterChip(
                selected = useFrontCamera,
                onClick = {
                    useFrontCamera = true
                    controller.restart(front = true)
                },
                label = { Text("Front Lens", fontSize = 11.sp) }
            )
            FilterChip(
                selected = !useFrontCamera,
                onClick = {
                    useFrontCamera = false
                    controller.restart(front = false)
                },
                label = { Text("Rear Lens", fontSize = 11.sp) }
            )
        }

        if (showLatencyHud) {
            Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                LatencyHudOverlay(snapshot = latency)
            }
        }

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(8.dp)
                .background(Color(0xFF04070E), RoundedCornerShape(14.dp))
                .border(1.dp, Color(0xFF1E293B), RoundedCornerShape(14.dp))
        ) {
            if (!hasCameraPermission) {
                Button(
                    onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                    colors = ButtonDefaults.buttonColors(containerColor = LinklyPalette.AccentBlue)
                ) {
                    Text("Grant Camera Permission", color = Color.White)
                }
            } else {
                AndroidView(
                    factory = { ctx ->
                        TextureView(ctx).apply {
                            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                    controller.start(st, front = useFrontCamera)
                                }
                                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = Unit
                                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                    controller.detachSurface()
                                    return true
                                }
                                override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                            }
                            if (isAvailable) {
                                surfaceTexture?.let { controller.start(it, front = useFrontCamera) }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

private class Camera2WebcamController(
    private val context: Context,
    private val transportManager: LinklyTransportManager,
    private val onFrameCount: (Int, String) -> Unit
) {
    @Volatile var streamingEnabled: Boolean = true
    @Volatile private var stopped: Boolean = false
    private var bgThread: HandlerThread? = null
    private var bgHandler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var previewSurface: Surface? = null
    private var activeTexture: SurfaceTexture? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val frameSeq = AtomicInteger(0)
    private var lastSentMs = 0L

    fun restart(front: Boolean) {
        val st = activeTexture ?: return
        stop()
        start(st, front)
    }

    @SuppressLint("MissingPermission")
    fun start(surfaceTexture: SurfaceTexture, front: Boolean) {
        stop()
        stopped = false
        activeTexture = surfaceTexture
        val thread = HandlerThread("LinklyCamera2").also { it.start() }
        val handler = Handler(thread.looper)
        bgThread = thread
        bgHandler = handler

        val mgr = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val targetFacing = if (front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        val cameraId = mgr.cameraIdList.firstOrNull { id ->
            mgr.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == targetFacing
        } ?: mgr.cameraIdList.firstOrNull() ?: return

        val chosen = chooseClosestSize(mgr, cameraId, 640, 480)
        val width = chosen.width
        val height = chosen.height
        val sizeLabel = "${width}x${height}"

        surfaceTexture.setDefaultBufferSize(width, height)
        val surface = Surface(surfaceTexture)
        previewSurface = surface
        val reader = ImageReader.newInstance(width, height, ImageFormat.YUV_420_888, 2)
        imageReader = reader

        reader.setOnImageAvailableListener({ r ->
            val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                if (stopped) return@setOnImageAvailableListener
                val now = System.currentTimeMillis()
                if (!streamingEnabled || (now - lastSentMs) < 50L) return@setOnImageAvailableListener
                lastSentMs = now
                val nv21 = yuv420ToNv21(img)
                val out = ByteArrayOutputStream()
                val yuvImg = YuvImage(nv21, ImageFormat.NV21, img.width, img.height, null)
                yuvImg.compressToJpeg(Rect(0, 0, img.width, img.height), 65, out)
                var jpeg = out.toByteArray()
                if (jpeg.size > 60000) {
                    out.reset()
                    yuvImg.compressToJpeg(Rect(0, 0, img.width, img.height), 45, out)
                    jpeg = out.toByteArray()
                }
                if (jpeg.size <= 62000) {
                    val seq = frameSeq.incrementAndGet()
                    val payload = BinaryCodec.encodeMediaFrame(
                        streamId = 2,
                        codec = 0, // JPEG
                        flags = 1, // keyframe
                        width = img.width,
                        height = img.height,
                        frameSeq = seq,
                        data = jpeg
                    )
                    if (transportManager.sendMediaFrame(MessageType.WEBCAM_FRAME, payload)) {
                        mainHandler.post { if (!stopped) onFrameCount(seq, sizeLabel) }
                    }
                }
            } catch (_: Exception) {
            } finally {
                img.close()
            }
        }, handler)

        runCatching {
            mgr.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(cam: CameraDevice) {
                    if (stopped) {
                        runCatching { cam.close() }
                        return
                    }
                    cameraDevice = cam
                    val targetSurface = previewSurface ?: run {
                        runCatching { cam.close() }
                        return
                    }
                    val req = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                        addTarget(targetSurface)
                        addTarget(reader.surface)
                    }
                    @Suppress("DEPRECATION")
                    cam.createCaptureSession(
                        listOf(targetSurface, reader.surface),
                        object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(s: CameraCaptureSession) {
                                if (stopped) {
                                    runCatching { s.close() }
                                    return
                                }
                                session = s
                                runCatching { s.setRepeatingRequest(req.build(), null, handler) }
                            }
                            override fun onConfigureFailed(s: CameraCaptureSession) = Unit
                        },
                        handler
                    )
                }
                override fun onDisconnected(cam: CameraDevice) {
                    cam.close()
                    if (cameraDevice === cam) cameraDevice = null
                }
                override fun onError(cam: CameraDevice, error: Int) {
                    cam.close()
                    if (cameraDevice === cam) cameraDevice = null
                }
            }, handler)
        }
    }

    fun resumeIfReady(front: Boolean) {
        if (!stopped) return
        val st = activeTexture ?: return
        start(st, front)
    }

    fun detachSurface() {
        stop()
        activeTexture = null
    }

    fun stop() {
        stopped = true
        mainHandler.removeCallbacksAndMessages(null)
        runCatching { session?.close() }
        runCatching { cameraDevice?.close() }
        runCatching { imageReader?.close() }
        runCatching { previewSurface?.release() }
        session = null
        cameraDevice = null
        imageReader = null
        previewSurface = null
        bgThread?.quitSafely()
        bgThread = null
        bgHandler = null
    }

    private fun chooseClosestSize(mgr: CameraManager, cameraId: String, targetW: Int, targetH: Int): Size {
        val map = mgr.getCameraCharacteristics(cameraId)
            .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val sizes = map?.getOutputSizes(ImageFormat.YUV_420_888)
        if (sizes.isNullOrEmpty()) return Size(targetW, targetH)
        return sizes.minByOrNull { s ->
            abs(s.width - targetW) + abs(s.height - targetH)
        } ?: Size(targetW, targetH)
    }

    private fun yuv420ToNv21(image: android.media.Image): ByteArray {
        val w = image.width
        val h = image.height
        val ySize = w * h
        val uvSize = w * h / 4
        val nv21 = ByteArray(ySize + uvSize * 2)

        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]

        val yBuf = yPlane.buffer
        val yLimit = yBuf.limit()
        val yRowStride = yPlane.rowStride
        var pos = 0
        for (row in 0 until h) {
            val rowStart = row * yRowStride
            val copyLen = minOf(w, (yLimit - rowStart).coerceAtLeast(0))
            if (copyLen > 0) {
                yBuf.position(rowStart)
                yBuf.get(nv21, pos, copyLen)
            }
            pos += w
        }

        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer
        val uLimit = uBuf.limit()
        val vLimit = vBuf.limit()
        val uvRowStride = vPlane.rowStride
        val uvPixelStride = vPlane.pixelStride
        for (row in 0 until h / 2) {
            for (col in 0 until w / 2) {
                val idx = row * uvRowStride + col * uvPixelStride
                nv21[pos++] = if (idx < vLimit) vBuf.get(idx) else 128.toByte()
                nv21[pos++] = if (idx < uLimit) uBuf.get(idx) else 128.toByte()
            }
        }
        return nv21
    }
}
