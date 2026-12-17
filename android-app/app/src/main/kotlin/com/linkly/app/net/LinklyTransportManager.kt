package com.linkly.app.net

import android.content.ClipDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.BatteryManager
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Base64
import java.io.ByteArrayOutputStream
import com.linkly.protocol.BinaryCodec
import com.linkly.protocol.ClockSyncMath
import com.linkly.protocol.FailoverRoute
import com.linkly.protocol.FileControlOp
import com.linkly.protocol.FileMetaInfo
import com.linkly.protocol.MessageType
import com.linkly.protocol.ProtocolConst
import com.linkly.protocol.RemotePairingParser
import com.linkly.protocol.SpscRingBuffer
import com.linkly.protocol.SystemActionOp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLSocket

enum class TransportMode { USB_TCP, WIFI_UDP, REMOTE_WSS }

enum class ConnectionPhase { DISCONNECTED, CONNECTING, CONNECTED, RECONNECTING }

enum class TransferDirection(val label: String) {
    PHONE_TO_PC("Phone → PC"),
    PC_TO_PHONE("PC → Phone")
}

enum class FileTransferStatus(val label: String) {
    TRANSFERRING("Transferring"),
    PAUSED("Paused"),
    COMPLETED("Completed"),
    CANCELLED("Cancelled"),
    FAILED("Failed"),
    AWAITING_OVERWRITE("Exists · Action Required")
}

enum class OverwriteChoice { OVERWRITE, RENAME, SKIP }

sealed class ClipboardSendResult {
    data class TextSent(val charCount: Int) : ClipboardSendResult()
    data class ImageSent(val byteCount: Int, val chunks: Int) : ClipboardSendResult()
    data object Empty : ClipboardSendResult()
    data class Error(val reason: String) : ClipboardSendResult()
}

data class FileOverwritePrompt(
    val transferId: Int,
    val fileName: String,
    val totalBytes: Long
)

data class FileTransferItem(
    val transferId: Int,
    val direction: TransferDirection,
    val fileName: String,
    val mimeType: String,
    val totalBytes: Long,
    val bytesTransferred: Long,
    val percent: Int,
    val status: FileTransferStatus = FileTransferStatus.TRANSFERRING,
    val sha256Hex: String = "",
    val sha256Verified: Boolean = false,
    val timestampMs: Long = System.currentTimeMillis(),
    val sourceUri: Uri? = null,
    val savedUri: Uri? = null,
    val error: String? = null
) {
    val completed: Boolean get() = status == FileTransferStatus.COMPLETED
}

data class LatencySnapshot(
    val rttMs: Double = 0.0,
    val p95Ms: Double = 0.0,
    val packetsPerSec: Int = 0,
    val droppedPackets: Long = 0L
)

data class TransportUiState(
    val connected: Boolean = false,
    val phase: ConnectionPhase = ConnectionPhase.DISCONNECTED,
    val mode: TransportMode = TransportMode.USB_TCP,
    val targetName: String = "",
    val statusLabel: String = "Disconnected · Tap Pair PC",
    val latency: LatencySnapshot = LatencySnapshot(),
    val pcScreenWidth: Int = 1920,
    val pcScreenHeight: Int = 1080,
    val lastRemoteText: String = "",
    val phoneBatteryPercent: Int? = null,
    val phoneCharging: Boolean = false,
    val lastRemoteClipboard: String = "",
    val pendingSharedUrl: String? = null,
    val lastLinkNotice: String = ""
)

private data class SessionTarget(
    val host: String,
    val port: Int,
    val expectedSha256: String?,
    val mode: TransportMode,
    val label: String
)

private class OutgoingControlState {
    val lock = Object()
    @Volatile var paused: Boolean = false
    @Volatile var cancelled: Boolean = false
}

private class IncomingFileReceiver(
    val meta: FileMetaInfo,
    val fileName: String,
    val mimeType: String,
    val mediaUri: Uri,
    val outputStream: OutputStream,
    val digest: MessageDigest = MessageDigest.getInstance("SHA-256"),
    var bytesReceived: Long = 0L,
    var lastReportedPct: Int = -1,
    @Volatile var paused: Boolean = false
)

class LinklyTransportManager private constructor(private val context: Context) {
    private val prefs = context.getSharedPreferences("linkly_pairing_prefs", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(TransportUiState())
    val state: StateFlow<TransportUiState> = _state.asStateFlow()

    private val _fileTransfers = MutableStateFlow<List<FileTransferItem>>(loadPersistedHistory())
    val fileTransfers: StateFlow<List<FileTransferItem>> = _fileTransfers.asStateFlow()

    private val _pendingOverwrite = MutableStateFlow<FileOverwritePrompt?>(null)
    val pendingOverwrite: StateFlow<FileOverwritePrompt?> = _pendingOverwrite.asStateFlow()

    private val ringBuffer = SpscRingBuffer(capacityPowerOfTwo = 256, slotSize = 1500)
    private val tcpTxSeq = AtomicInteger(1)
    private val udpTxSeq = AtomicInteger(1)
    private val nextFileId = AtomicInteger(5000)
    private val dropped = AtomicLong(0)
    private val sentWindowCount = AtomicInteger(0)
    private val webcamInFlight = AtomicInteger(0)
    private val udpVerified = AtomicBoolean(false)
    private val userDisconnected = AtomicBoolean(true)
    private val sessionEpoch = AtomicLong(0L)
    private val lastPongElapsedMs = AtomicLong(0L)
    private val backoffAttempt = AtomicInteger(0)

    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "LinklySessionIo")
    }
    private val scheduler = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "LinklyHeartbeat").apply { isDaemon = true }
    }
    private val penTcpExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "LinklyPenTcp").apply { priority = Thread.MAX_PRIORITY }
    }
    private val mediaExecutor = Executors.newSingleThreadExecutor()
    private val fileTxExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "LinklyFileTx")
    }

    private val sessionLock = Any()
    private val tcpWriteLock = Any()
    private val incomingFileLock = Any()
    private val pendingTextAcks = ConcurrentHashMap<Int, CompletableDeferred<Boolean>>()
    private val outgoingControls = ConcurrentHashMap<Int, OutgoingControlState>()

    private var incomingFile: IncomingFileReceiver? = null
    private var pendingCollisionMeta: Pair<FileMetaInfo, String>? = null
    private var lastTarget: SessionTarget? = null
    private var reconnectFuture: ScheduledFuture<*>? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    @Volatile private var sessionKey: ByteArray? = null
    @Volatile private var sessionSalt: ByteArray? = null
    @Volatile private var tlsSocket: SSLSocket? = null
    @Volatile private var tcpOutStream: DataOutputStream? = null
    @Volatile private var udpSocket: DatagramSocket? = null
    @Volatile private var remoteAddr: InetAddress? = null
    @Volatile private var remoteUdpPort: Int = 48201
    @Volatile private var activeMode: TransportMode = TransportMode.USB_TCP
    private var senderThread: HotPathSenderThread? = null
    private var remoteRelay: RemoteRelayTransport? = null
    private var pendingPairingCode: String? = null
    private var pendingRemoteFp: String = ""

    private val rttSamplesMs = ArrayDeque<Double>(64)

    init {
        startHeartbeatWatchdog()
        registerNetworkCallback()
    }

    fun isUserDisconnected(): Boolean = userDisconnected.get()

    fun getSavedPairingUri(): String = prefs.getString("last_uri", "") ?: ""

    fun getRelayUrl(): String = prefs.getString("relay_url", "") ?: ""

    fun setRelayUrl(rawUrl: String): Boolean {
        val cleaned = rawUrl.trim()
        if (cleaned.isEmpty()) {
            prefs.edit().remove("relay_url").apply()
            return true
        }
        if (!RemotePairingParser.isValidRelayWebSocketUrl(cleaned)) return false
        prefs.edit().putString("relay_url", cleaned).apply()
        return true
    }

    fun hasSavedRemoteCredentials(): Boolean {
        val relay = getRelayUrl()
        val pcId = prefs.getString("remote_pc_id", "") ?: ""
        val tok = prefs.getString("remote_device_token", "") ?: ""
        return RemotePairingParser.isValidRelayWebSocketUrl(relay) && pcId.isNotBlank() && tok.isNotBlank()
    }

    private fun getOrCreateRemoteDeviceId(): String {
        val existing = prefs.getString("remote_device_id", null)
        if (!existing.isNullOrBlank()) return existing
        val created = RemoteRelayTransport.newDeviceId()
        prefs.edit().putString("remote_device_id", created).apply()
        return created
    }

    private fun savePairingInfo(host: String, port: Int, sha256Pin: String, pcName: String) {
        val uri = "linkly://pair?host=${Uri.encode(host)}&port=$port&fp=${Uri.encode(sha256Pin)}&name=${Uri.encode(pcName)}"
        prefs.edit().putString("last_uri", uri).apply()
    }

    fun connectUsbAdbReverse(port: Int = 48200) {
        pendingPairingCode = null
        val target = SessionTarget("127.0.0.1", port, null, TransportMode.USB_TCP, "USB")
        startTargetConnection(target)
    }

    fun connectWifi(host: String, port: Int, sha256Pin: String, pcName: String) {
        pendingPairingCode = null
        savePairingInfo(host, port, sha256Pin, pcName)
        val target = SessionTarget(host, port, sha256Pin, TransportMode.WIFI_UDP, pcName)
        startTargetConnection(target)
    }

    fun connectRemoteWithCode(relayUrl: String, code: String, expectedFp: String, pcName: String) {
        val cleanedUrl = relayUrl.trim()
        if (!RemotePairingParser.isValidRelayWebSocketUrl(cleanedUrl)) {
            _state.value = _state.value.copy(
                connected = false,
                phase = ConnectionPhase.DISCONNECTED,
                statusLabel = "Relay not configured — open Settings"
            )
            return
        }
        setRelayUrl(cleanedUrl)
        pendingPairingCode = code.trim().uppercase()
        pendingRemoteFp = expectedFp.trim().lowercase()
        val target = SessionTarget(cleanedUrl, 443, expectedFp.ifBlank { null }, TransportMode.REMOTE_WSS, pcName.ifBlank { "Remote PC" })
        startTargetConnection(target)
    }

    /**
     * Smart auto-failover in priority order:
     * 1. USB (127.0.0.1:48200) -> 2. Direct Local Wi-Fi -> 3. Worldwide Relay (WSS)
     */
    fun connectSmartAutoFailover() {
        userDisconnected.set(false)
        backoffAttempt.set(0)
        cancelScheduledReconnect()
        LinklyConnectionService.startOrUpdate(context)
        val epoch = sessionEpoch.incrementAndGet()
        ioExecutor.execute {
            val usbOk = probeTcpReachable("127.0.0.1", 48200, 450)
            val savedLan = RemotePairingParser.parseLanPairingUri(getSavedPairingUri())
            val wifiOk = if (!usbOk && savedLan != null) {
                probeTcpReachable(savedLan.host, savedLan.port, 1200)
            } else {
                false
            }
            val route = RemotePairingParser.selectBestFailoverMode(
                usbReachable = usbOk,
                wifiReachable = wifiOk,
                relayConfiguredAndTrusted = hasSavedRemoteCredentials()
            )
            when (route) {
                FailoverRoute.USB_TCP -> {
                    val target = SessionTarget("127.0.0.1", 48200, null, TransportMode.USB_TCP, "USB")
                    lastTarget = target
                    openSession(target, epoch)
                }
                FailoverRoute.WIFI_UDP -> {
                    val lan = savedLan!!
                    val target = SessionTarget(lan.host, lan.port, lan.fingerprintSha256, TransportMode.WIFI_UDP, lan.pcName)
                    lastTarget = target
                    openSession(target, epoch)
                }
                FailoverRoute.REMOTE_WSS -> {
                    val url = getRelayUrl()
                    val name = prefs.getString("remote_pc_name", "Remote PC") ?: "Remote PC"
                    val fp = prefs.getString("remote_fp_sha256", "") ?: ""
                    val target = SessionTarget(url, 443, fp.ifBlank { null }, TransportMode.REMOTE_WSS, name)
                    lastTarget = target
                    openSession(target, epoch)
                }
                FailoverRoute.NONE -> {
                    _state.value = _state.value.copy(
                        connected = false,
                        phase = ConnectionPhase.DISCONNECTED,
                        statusLabel = if (getRelayUrl().isBlank()) {
                            "Relay not configured — open Settings"
                        } else {
                            "Disconnected · Tap Pair PC"
                        }
                    )
                }
            }
        }
    }

    private fun probeTcpReachable(host: String, port: Int, timeoutMs: Int): Boolean {
        return runCatching {
            Socket().use { s ->
                s.connect(InetSocketAddress(host, port), timeoutMs)
                true
            }
        }.getOrDefault(false)
    }

    private fun startTargetConnection(target: SessionTarget) {
        userDisconnected.set(false)
        lastTarget = target
        backoffAttempt.set(0)
        cancelScheduledReconnect()
        LinklyConnectionService.startOrUpdate(context)
        val epoch = sessionEpoch.incrementAndGet()
        ioExecutor.execute {
            openSession(target, epoch)
        }
    }

    private fun openSession(target: SessionTarget, epoch: Long) {
        synchronized(sessionLock) {
            if (epoch != sessionEpoch.get() || userDisconnected.get()) return
            disconnectInternal()
            val connectingLabel = if (backoffAttempt.get() > 0) {
                "Reconnecting · ${target.label}..."
            } else {
                "Connecting · ${target.label}..."
            }
            val nextPhase = if (backoffAttempt.get() > 0) {
                ConnectionPhase.RECONNECTING
            } else {
                ConnectionPhase.CONNECTING
            }
            _state.value = _state.value.copy(
                connected = false,
                phase = nextPhase,
                mode = target.mode,
                targetName = target.label,
                statusLabel = connectingLabel
            )

            try {
                if (target.mode == TransportMode.REMOTE_WSS) {
                    val relay = RemoteRelayTransport(
                        onStatusUpdate = { msg ->
                            if (epoch == sessionEpoch.get() && _state.value.phase != ConnectionPhase.CONNECTED) {
                                _state.value = _state.value.copy(statusLabel = msg)
                            }
                        },
                        onBinaryFrame = { wire -> handleIncomingWire(wire) },
                        onSocketClosed = { reason ->
                            if (epoch == sessionEpoch.get() && !userDisconnected.get()) {
                                scheduleReconnect(reason)
                            }
                        }
                    )
                    remoteRelay = relay
                    val devId = getOrCreateRemoteDeviceId()
                    val codeToUse = pendingPairingCode
                    val established = if (!codeToUse.isNullOrBlank()) {
                        pendingPairingCode = null
                        relay.connectWithPairingCode(
                            relayUrl = target.host,
                            code = codeToUse,
                            expectedFingerprintSha256 = pendingRemoteFp,
                            deviceId = devId
                        )
                    } else {
                        val savedPcId = prefs.getString("remote_pc_id", "") ?: ""
                        val savedToken = prefs.getString("remote_device_token", "") ?: ""
                        val savedFp = prefs.getString("remote_fp_sha256", "") ?: pendingRemoteFp
                        if (savedPcId.isBlank() || savedToken.isBlank()) {
                            throw IllegalStateException("No saved remote token; pair using 8-char code")
                        }
                        relay.reconnectWithToken(
                            relayUrl = target.host,
                            pcId = savedPcId,
                            deviceId = devId,
                            deviceToken = savedToken,
                            expectedFingerprintSha256 = savedFp
                        )
                    }

                    if (epoch != sessionEpoch.get() || userDisconnected.get()) {
                        relay.close()
                        return
                    }

                    prefs.edit()
                        .putString("relay_url", target.host)
                        .putString("remote_pc_id", established.pcId)
                        .putString("remote_pc_name", established.pcName)
                        .putString("remote_fp_sha256", established.fingerprintSha256)
                        .apply {
                            if (!established.deviceToken.isNullOrBlank()) {
                                putString("remote_device_token", established.deviceToken)
                            }
                        }
                        .apply()

                    sessionKey = established.aesKey
                    sessionSalt = established.salt
                    activeMode = TransportMode.REMOTE_WSS
                    udpVerified.set(false)
                    tcpTxSeq.set(1)
                    backoffAttempt.set(0)
                    lastPongElapsedMs.set(SystemClock.elapsedRealtime())

                    senderThread = HotPathSenderThread(context, ringBuffer) { packet, len ->
                        try {
                            val ok = remoteRelay?.sendBinaryFrame(packet.copyOf(len)) == true
                            if (ok) sentWindowCount.incrementAndGet() else dropped.incrementAndGet()
                        } catch (_: Exception) {
                            dropped.incrementAndGet()
                        }
                    }.also { it.start() }

                    _state.value = _state.value.copy(
                        connected = true,
                        phase = ConnectionPhase.CONNECTED,
                        mode = TransportMode.REMOTE_WSS,
                        targetName = established.pcName,
                        statusLabel = "Connected · Remote",
                        pcScreenWidth = established.screenWidth,
                        pcScreenHeight = established.screenHeight
                    )
                    sendPingNow()
                    return
                }

                val ssl = PinnedTlsSocketFactory(target.expectedSha256).connect(target.host, target.port, timeoutMs = 5_000)
                if (epoch != sessionEpoch.get() || userDisconnected.get()) {
                    runCatching { ssl.close() }
                    return
                }
                val input = BufferedInputStream(ssl.inputStream)
                val line = readLineUtf8(input)
                val json = JSONObject(line)
                val key = Base64.decode(json.getString("aesKeyB64"), Base64.DEFAULT)
                val salt = Base64.decode(json.getString("saltB64"), Base64.DEFAULT)
                val udpPort = json.optInt("udpPort", 48201)
                val pcName = json.optString("pcName", target.label)
                val screenW = json.optInt("screenWidth", 1920).coerceAtLeast(320)
                val screenH = json.optInt("screenHeight", 1080).coerceAtLeast(240)

                ssl.soTimeout = 0
                ssl.tcpNoDelay = true
                ssl.keepAlive = true

                sessionKey = key
                sessionSalt = salt
                tlsSocket = ssl
                activeMode = target.mode
                udpVerified.set(false)
                remoteAddr = InetAddress.getByName(target.host)
                remoteUdpPort = udpPort
                tcpTxSeq.set(1)
                udpTxSeq.set(1)
                backoffAttempt.set(0)
                lastPongElapsedMs.set(SystemClock.elapsedRealtime())

                val tcpOut = DataOutputStream(ssl.outputStream)
                tcpOutStream = tcpOut

                startTcpReceiveThread(DataInputStream(input), epoch)
                if (target.mode == TransportMode.WIFI_UDP) {
                    udpSocket = DatagramSocket().apply { soTimeout = 2000 }
                    startUdpReceiveThread(epoch)
                    sendUdpProbePing(key, salt)
                }

                senderThread = HotPathSenderThread(context, ringBuffer) { packet, len ->
                    try {
                        if (activeMode == TransportMode.WIFI_UDP && udpVerified.get()) {
                            val addr = remoteAddr ?: return@HotPathSenderThread
                            udpSocket?.send(DatagramPacket(packet, len, addr, remoteUdpPort))
                        } else {
                            writeTcpFrame(tcpOut, packet, len)
                        }
                        sentWindowCount.incrementAndGet()
                    } catch (_: Exception) {
                        dropped.incrementAndGet()
                    }
                }.also { it.start() }

                val pill = if (target.mode == TransportMode.USB_TCP) {
                    "Connected · USB"
                } else {
                    "Connected · Wi-Fi"
                }
                _state.value = _state.value.copy(
                    connected = true,
                    phase = ConnectionPhase.CONNECTED,
                    mode = target.mode,
                    targetName = pcName,
                    statusLabel = pill,
                    pcScreenWidth = screenW,
                    pcScreenHeight = screenH
                )
                sendPingNow()
            } catch (ex: Exception) {
                disconnectInternal()
                if (epoch == sessionEpoch.get() && !userDisconnected.get()) {
                    scheduleReconnect("Reconnect (${ex.javaClass.simpleName})")
                }
            }
        }
    }

    private fun startHeartbeatWatchdog() {
        scheduler.scheduleWithFixedDelay({
            try {
                if (userDisconnected.get()) return@scheduleWithFixedDelay
                val current = _state.value
                if (current.phase == ConnectionPhase.CONNECTED) {
                    val sincePong = SystemClock.elapsedRealtime() - lastPongElapsedMs.get()
                    if (sincePong > 10_000L) {
                        scheduleReconnect("Heartbeat timeout (>10s)")
                        return@scheduleWithFixedDelay
                    }
                    sendReliableTcp(MessageType.PING, buildPingPayload())
                }
            } catch (_: Exception) {
            }
        }, 3_000L, 3_000L, TimeUnit.MILLISECONDS)
    }

    private fun registerNetworkCallback() {
        if (networkCallback != null) return
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val req = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            .build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (userDisconnected.get()) return
                val cur = _state.value.phase
                if (cur == ConnectionPhase.RECONNECTING || lastTarget?.mode == TransportMode.WIFI_UDP) {
                    backoffAttempt.set(0)
                    connectSmartAutoFailover()
                }
            }

            override fun onLost(network: Network) {
                val target = lastTarget ?: return
                if (!userDisconnected.get() && target.mode != TransportMode.USB_TCP && _state.value.phase == ConnectionPhase.CONNECTED) {
                    scheduleReconnect("Network changed · Failover...")
                }
            }
        }
        if (runCatching { cm.registerNetworkCallback(req, cb) }.isSuccess) {
            networkCallback = cb
        }
    }

    private fun unregisterNetworkCallback() {
        val cb = networkCallback ?: return
        networkCallback = null
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching { cm.unregisterNetworkCallback(cb) }
    }

    @Synchronized
    private fun cancelScheduledReconnect() {
        reconnectFuture?.cancel(false)
        reconnectFuture = null
    }

    @Synchronized
    private fun triggerImmediateReconnect(reason: String) {
        val target = lastTarget ?: return
        if (userDisconnected.get()) return
        cancelScheduledReconnect()
        _state.value = _state.value.copy(
            connected = false,
            phase = ConnectionPhase.RECONNECTING,
            statusLabel = "Reconnecting..."
        )
        val epoch = sessionEpoch.incrementAndGet()
        ioExecutor.execute { openSession(target, epoch) }
    }

    @Synchronized
    private fun scheduleReconnect(reason: String) {
        val target = lastTarget ?: return
        if (userDisconnected.get()) return
        cancelScheduledReconnect()

        val attempt = backoffAttempt.getAndIncrement()
        val delayMs = BACKOFF_STEPS_MS[minOf(attempt, BACKOFF_STEPS_MS.lastIndex)]
        _state.value = _state.value.copy(
            connected = false,
            phase = ConnectionPhase.RECONNECTING,
            statusLabel = "Reconnecting..."
        )
        failAllPendingTextAcks()

        val epoch = sessionEpoch.incrementAndGet()
        reconnectFuture = scheduler.schedule({
            if (epoch == sessionEpoch.get() && !userDisconnected.get()) {
                if (attempt >= 1 && hasSavedRemoteCredentials()) {
                    connectSmartAutoFailover()
                } else {
                    ioExecutor.execute { openSession(target, epoch) }
                }
            }
        }, delayMs, TimeUnit.MILLISECONDS)
    }

    private fun failAllPendingTextAcks() {
        val keys = pendingTextAcks.keys.toList()
        for (k in keys) {
            pendingTextAcks.remove(k)?.complete(false)
        }
    }

    private fun sendUdpProbePing(key: ByteArray, salt: ByteArray) {
        val addr = remoteAddr ?: return
        val sock = udpSocket ?: return
        runCatching {
            val seq = udpTxSeq.getAndIncrement()
            val nowUs = (System.nanoTime() / 1_000L).toInt()
            val header = ByteBuffer.allocate(ProtocolConst.HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN).apply {
                BinaryCodec.writeHeader(this, MessageType.PING, 0x0001, seq, nowUs, 0)
            }.array()
            val wire = BinaryCodec.sealAesGcm(key, salt, ProtocolConst.DIR_PHONE_TO_PC, seq, header, ByteArray(0))
            sock.send(DatagramPacket(wire, wire.size, addr, remoteUdpPort))
        }
    }

    private fun writeTcpFrame(out: DataOutputStream, packet: ByteArray, len: Int) {
        if (len <= 0 || len > 65535) return
        synchronized(tcpWriteLock) {
            out.writeShort(len)
            out.write(packet, 0, len)
            out.flush()
        }
    }

    private fun sendReliableTcpWithSeq(type: Byte, plaintext: ByteArray): Int {
        if (plaintext.size > 65000) return -1
        val key = sessionKey ?: return -1
        val salt = sessionSalt ?: return -1
        val mode = activeMode
        val out = tcpOutStream
        val relay = remoteRelay
        if (mode == TransportMode.REMOTE_WSS && relay == null) return -1
        if (mode != TransportMode.REMOTE_WSS && out == null) return -1
        return try {
            synchronized(tcpWriteLock) {
                val seq = tcpTxSeq.getAndIncrement()
                val nowUs = (System.nanoTime() / 1_000L).toInt()
                val header = ByteBuffer.allocate(ProtocolConst.HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN).apply {
                    BinaryCodec.writeHeader(this, type, 0x0001, seq, nowUs, plaintext.size.toShort())
                }.array()
                val wire = BinaryCodec.sealAesGcm(key, salt, ProtocolConst.DIR_PHONE_TO_PC, seq, header, plaintext)
                if (wire.size > 65535) return -1
                if (mode == TransportMode.REMOTE_WSS) {
                    if (relay?.sendBinaryFrame(wire) != true) return -1
                } else {
                    out!!.writeShort(wire.size)
                    out.write(wire, 0, wire.size)
                    out.flush()
                }
                sentWindowCount.incrementAndGet()
                seq
            }
        } catch (_: Exception) {
            dropped.incrementAndGet()
            -1
        }
    }

    private fun sendReliableTcpSync(type: Byte, plaintext: ByteArray): Boolean =
        sendReliableTcpWithSeq(type, plaintext) > 0

    fun sendReliableTcp(type: Byte, plaintext: ByteArray) {
        if (plaintext.size > 65000) return
        penTcpExecutor.execute {
            sendReliableTcpSync(type, plaintext)
        }
    }

    /**
     * Confirmed TEXT delivery: waits for Windows TEXT_ACK matching the sent seq (up to 3s).
     */
    suspend fun sendTextConfirmed(backspaces: Int, utf8Text: String, timeoutMs: Long = 3000L): Boolean {
        if (!_state.value.connected) return false
        val payload = BinaryCodec.encodeText(backspaces, utf8Text)
        val deferred = CompletableDeferred<Boolean>()
        val seq = sendReliableTcpWithSeq(MessageType.TEXT, payload)
        if (seq <= 0) return false
        pendingTextAcks[seq] = deferred
        val ok = withTimeoutOrNull(timeoutMs) { deferred.await() } ?: false
        pendingTextAcks.remove(seq)
        return ok
    }

    fun sendPenInputReliable(payload: ByteArray) {
        sendReliableTcp(MessageType.INPUT, payload)
    }

    private fun readBatteryStatus(): Pair<Int, Boolean> {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val intent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
        val pctFromIntent = if (level >= 0) ((level * 100) / scale).coerceIn(0, 100) else null
        val pct = pctFromIntent
            ?: bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 }
            ?: 100
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL ||
            (bm?.isCharging == true)
        return pct to charging
    }

    private fun buildPingPayload(): ByteArray {
        val (pct, charging) = readBatteryStatus()
        _state.value = _state.value.copy(phoneBatteryPercent = pct, phoneCharging = charging)
        val nowUs = (System.nanoTime() / 1_000L).toInt()
        return BinaryCodec.encodePingBattery(nowUs, pct, charging)
    }

    fun sendPingNow() {
        sendReliableTcp(MessageType.PING, buildPingPayload())
    }

    fun sendOpenUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (!BinaryCodec.isValidHttpUrl(trimmed)) {
            _state.value = _state.value.copy(lastLinkNotice = "Enter a valid http:// or https:// link.")
            return false
        }
        if (!_state.value.connected) {
            _state.value = _state.value.copy(
                pendingSharedUrl = trimmed,
                lastLinkNotice = "Connect to your PC to open link."
            )
            return false
        }
        sendReliableTcp(MessageType.OPEN_URL, BinaryCodec.encodeOpenUrl(trimmed))
        _state.value = _state.value.copy(
            pendingSharedUrl = null,
            lastLinkNotice = "Opened on PC"
        )
        return true
    }

    fun handleSharedLinkText(rawText: String) {
        val extracted = extractFirstHttpUrl(rawText)
        if (extracted == null) {
            _state.value = _state.value.copy(lastLinkNotice = "Shared text has no valid http(s) link.")
            return
        }
        sendOpenUrl(extracted)
    }

    fun clearPendingSharedUrl() {
        _state.value = _state.value.copy(pendingSharedUrl = null)
    }

    fun clearLinkNotice() {
        _state.value = _state.value.copy(lastLinkNotice = "")
    }

    fun sendSystemAction(op: Byte): Boolean {
        if (!_state.value.connected) return false
        sendReliableTcp(MessageType.SYSTEM_ACTION, BinaryCodec.encodeSystemAction(op))
        return true
    }

    private fun extractFirstHttpUrl(raw: String): String? {
        val tokens = raw.trim().split(Regex("\\s+"))
        for (token in tokens) {
            val cleaned = token.trim(',', '.', ';', ')', ']', '>', '"', '\'')
            if (BinaryCodec.isValidHttpUrl(cleaned)) return cleaned
        }
        return if (BinaryCodec.isValidHttpUrl(raw.trim())) raw.trim() else null
    }

    fun sendReleaseAll() {
        sendReliableTcp(MessageType.RELEASE_ALL, ByteArray(0))
    }

    fun sendClipboardImage(imageBytes: ByteArray, format: Byte, autoPaste: Boolean): Int {
        if (!_state.value.connected || imageBytes.isEmpty()) return 0
        val chunkLimit = ProtocolConst.CLIPBOARD_IMAGE_CHUNK_SIZE
        val totalChunks = ((imageBytes.size + chunkLimit - 1) / chunkLimit).coerceAtLeast(1)
        if (totalChunks > 256) return 0
        val imageId = nextFileId.getAndIncrement()
        fileTxExecutor.execute {
            var offset = 0
            for (chunkIdx in 0 until totalChunks) {
                val end = minOf(offset + chunkLimit, imageBytes.size)
                val count = end - offset
                val packet = BinaryCodec.encodeClipboardImage(
                    imageId = imageId,
                    chunkIndex = chunkIdx,
                    totalChunks = totalChunks,
                    format = format,
                    autoPaste = autoPaste,
                    data = imageBytes,
                    offset = offset,
                    count = count
                )
                if (!sendReliableTcpSync(MessageType.CLIPBOARD_IMAGE, packet)) {
                    break
                }
                offset = end
            }
        }
        return totalChunks
    }

    suspend fun sendClipboardFromDevice(autoPaste: Boolean = true): ClipboardSendResult {
        if (!_state.value.connected) {
            return ClipboardSendResult.Error("Not connected to PC")
        }
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return ClipboardSendResult.Error("Clipboard unavailable")
        val clip = runCatching { cm.primaryClip }.getOrNull()
            ?: return ClipboardSendResult.Empty
        if (clip.itemCount <= 0) return ClipboardSendResult.Empty
        val item = clip.getItemAt(0)
        val uri = item.uri
        val mime = runCatching { uri?.let { context.contentResolver.getType(it) } }.getOrNull() ?: ""
        val hasImageDesc = clip.description?.let { desc ->
            desc.hasMimeType("image/*") || (0 until desc.mimeTypeCount).any { desc.getMimeType(it).startsWith("image/") }
        } == true

        if (uri != null && (mime.startsWith("image/") || hasImageDesc)) {
            val encoded = encodeClipboardImageUri(uri)
            if (encoded != null) {
                val (bytes, format) = encoded
                val chunks = sendClipboardImage(bytes, format, autoPaste)
                return if (chunks > 0) {
                    ClipboardSendResult.ImageSent(bytes.size, chunks)
                } else {
                    ClipboardSendResult.Error("Image too large or disconnected")
                }
            }
        }

        val text = runCatching { item.coerceToText(context)?.toString() }.getOrNull().orEmpty()
        if (text.isNotEmpty()) {
            val ok = sendTextConfirmed(0, text, timeoutMs = 3000L)
            return if (ok) {
                ClipboardSendResult.TextSent(text.length)
            } else {
                ClipboardSendResult.Error("Text send unconfirmed")
            }
        }
        return ClipboardSendResult.Empty
    }

    private fun encodeClipboardImageUri(uri: Uri): Pair<ByteArray, Byte>? {
        val resolver = context.contentResolver
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
            var sampleSize = 1
            while (maxDim / sampleSize > 1920) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val bmp = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
                ?: return@runCatching null
            try {
                val pngOut = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.PNG, 100, pngOut)
                val pngBytes = pngOut.toByteArray()
                if (pngBytes.size <= 240 * 1024) {
                    pngBytes to 0.toByte()
                } else {
                    val jpgOut = ByteArrayOutputStream()
                    bmp.compress(Bitmap.CompressFormat.JPEG, 88, jpgOut)
                    jpgOut.toByteArray() to 1.toByte()
                }
            } finally {
                bmp.recycle()
            }
        }.getOrNull()
    }

    fun sendFilesToPc(uris: List<Uri>) {
        if (uris.isEmpty()) return
        fileTxExecutor.execute {
            for (uri in uris) {
                streamSingleUriToPc(uri, existingTransferId = null)
            }
        }
    }

    fun retryOutgoingTransfer(transferId: Int) {
        val item = _fileTransfers.value.firstOrNull {
            it.transferId == transferId && it.direction == TransferDirection.PHONE_TO_PC
        } ?: return
        val uri = item.sourceUri ?: return
        fileTxExecutor.execute {
            streamSingleUriToPc(uri, existingTransferId = transferId)
        }
    }

    fun pauseTransfer(transferId: Int) {
        outgoingControls[transferId]?.let { ctrl ->
            synchronized(ctrl.lock) {
                ctrl.paused = true
                ctrl.lock.notifyAll()
            }
            val current = _fileTransfers.value.firstOrNull { it.transferId == transferId }
            if (current != null && current.status == FileTransferStatus.TRANSFERRING) {
                upsertTransfer(current.copy(status = FileTransferStatus.PAUSED), persist = false)
                sendReliableTcp(MessageType.FILE_CONTROL, BinaryCodec.encodeFileControl(transferId, FileControlOp.PAUSE, current.bytesTransferred))
            }
            return
        }
        synchronized(incomingFileLock) {
            val rx = incomingFile
            if (rx != null && rx.meta.transferId == transferId) {
                rx.paused = true
                val cur = _fileTransfers.value.firstOrNull { it.transferId == transferId }
                if (cur != null) {
                    upsertTransfer(cur.copy(status = FileTransferStatus.PAUSED), persist = false)
                }
                sendReliableTcp(MessageType.FILE_CONTROL, BinaryCodec.encodeFileControl(transferId, FileControlOp.PAUSE, rx.bytesReceived))
            }
        }
    }

    fun resumeTransfer(transferId: Int) {
        outgoingControls[transferId]?.let { ctrl ->
            synchronized(ctrl.lock) {
                ctrl.paused = false
                ctrl.lock.notifyAll()
            }
            val current = _fileTransfers.value.firstOrNull { it.transferId == transferId }
            if (current != null && current.status == FileTransferStatus.PAUSED) {
                upsertTransfer(current.copy(status = FileTransferStatus.TRANSFERRING), persist = false)
                sendReliableTcp(MessageType.FILE_CONTROL, BinaryCodec.encodeFileControl(transferId, FileControlOp.RESUME, current.bytesTransferred))
            }
            return
        }
        synchronized(incomingFileLock) {
            val rx = incomingFile
            if (rx != null && rx.meta.transferId == transferId) {
                rx.paused = false
                val cur = _fileTransfers.value.firstOrNull { it.transferId == transferId }
                if (cur != null) {
                    upsertTransfer(cur.copy(status = FileTransferStatus.TRANSFERRING), persist = false)
                }
                sendReliableTcp(MessageType.FILE_CONTROL, BinaryCodec.encodeFileControl(transferId, FileControlOp.RESUME, rx.bytesReceived))
            }
        }
    }

    fun cancelTransfer(transferId: Int) {
        outgoingControls[transferId]?.let { ctrl ->
            synchronized(ctrl.lock) {
                ctrl.cancelled = true
                ctrl.paused = false
                ctrl.lock.notifyAll()
            }
            sendReliableTcp(MessageType.FILE_CONTROL, BinaryCodec.encodeFileControl(transferId, FileControlOp.CANCEL, 0L))
            return
        }
        synchronized(incomingFileLock) {
            val rx = incomingFile
            if (rx != null && rx.meta.transferId == transferId) {
                cancelIncomingFileLocked()
                val cur = _fileTransfers.value.firstOrNull { it.transferId == transferId }
                if (cur != null) {
                    upsertTransfer(cur.copy(status = FileTransferStatus.CANCELLED, error = "Cancelled by user"), persist = true)
                }
                sendReliableTcp(MessageType.FILE_CONTROL, BinaryCodec.encodeFileControl(transferId, FileControlOp.CANCEL, rx.bytesReceived))
            }
        }
    }

    fun resolveOverwritePrompt(choice: OverwriteChoice) {
        val pending = synchronized(incomingFileLock) {
            val p = pendingCollisionMeta
            pendingCollisionMeta = null
            _pendingOverwrite.value = null
            p
        } ?: return

        val (meta, safeName) = pending
        when (choice) {
            OverwriteChoice.OVERWRITE -> {
                deleteExistingDownload(safeName)
                startIncomingWrite(meta, safeName)
            }
            OverwriteChoice.RENAME -> {
                val unique = makeUniqueFileName(safeName)
                startIncomingWrite(meta, unique)
            }
            OverwriteChoice.SKIP -> {
                upsertTransfer(
                    FileTransferItem(
                        transferId = meta.transferId,
                        direction = TransferDirection.PC_TO_PHONE,
                        fileName = safeName,
                        mimeType = meta.mimeType,
                        totalBytes = meta.totalBytes,
                        bytesTransferred = 0L,
                        percent = 0,
                        status = FileTransferStatus.CANCELLED,
                        sha256Hex = meta.sha256Hex,
                        error = "Skipped duplicate"
                    ),
                    persist = true
                )
                sendReliableTcp(MessageType.FILE_CONTROL, BinaryCodec.encodeFileControl(meta.transferId, FileControlOp.CANCEL, 0L))
                sendReliableTcp(MessageType.FILE_ACK, BinaryCodec.encodeFileAck(meta.transferId, 2, 0L))
            }
        }
    }

    private fun streamSingleUriToPc(uri: Uri, existingTransferId: Int?) {
        val resolver = context.contentResolver
        var rawName = "shared_file.bin"
        var totalBytes = 0L
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0 && !c.isNull(nameIdx)) rawName = c.getString(nameIdx)
                if (sizeIdx >= 0 && !c.isNull(sizeIdx)) totalBytes = c.getLong(sizeIdx).coerceAtLeast(0L)
            }
        }
        val fileName = sanitizeFileName(rawName)
        val mimeType = resolver.getType(uri) ?: "application/octet-stream"
        val transferId = existingTransferId ?: nextFileId.getAndIncrement()
        val ctrl = OutgoingControlState()
        outgoingControls[transferId] = ctrl

        var computedSha = ""
        try {
            val md = MessageDigest.getInstance("SHA-256")
            val hashBuf = ByteArray(64 * 1024)
            var measured = 0L
            resolver.openInputStream(uri)?.use { s ->
                while (true) {
                    val r = s.read(hashBuf)
                    if (r <= 0) break
                    md.update(hashBuf, 0, r)
                    measured += r
                }
            } ?: throw IllegalStateException("Could not open selected file")
            if (totalBytes <= 0L) totalBytes = measured
            computedSha = md.digest().joinToString("") { "%02x".format(it) }
        } catch (ex: Exception) {
            outgoingControls.remove(transferId)
            upsertTransfer(
                FileTransferItem(
                    transferId = transferId,
                    direction = TransferDirection.PHONE_TO_PC,
                    fileName = fileName,
                    mimeType = mimeType,
                    totalBytes = totalBytes,
                    bytesTransferred = 0L,
                    percent = 0,
                    status = FileTransferStatus.FAILED,
                    sourceUri = uri,
                    error = ex.message ?: "Read failed"
                ),
                persist = true
            )
            return
        }

        upsertTransfer(
            FileTransferItem(
                transferId = transferId,
                direction = TransferDirection.PHONE_TO_PC,
                fileName = fileName,
                mimeType = mimeType,
                totalBytes = totalBytes,
                bytesTransferred = 0L,
                percent = 0,
                status = FileTransferStatus.TRANSFERRING,
                sha256Hex = computedSha,
                sourceUri = uri
            ),
            persist = false
        )

        if (!_state.value.connected) {
            outgoingControls.remove(transferId)
            upsertTransfer(
                FileTransferItem(
                    transferId = transferId,
                    direction = TransferDirection.PHONE_TO_PC,
                    fileName = fileName,
                    mimeType = mimeType,
                    totalBytes = totalBytes,
                    bytesTransferred = 0L,
                    percent = 0,
                    status = FileTransferStatus.FAILED,
                    sha256Hex = computedSha,
                    sourceUri = uri,
                    error = "Not connected to PC"
                ),
                persist = true
            )
            return
        }

        try {
            val meta = BinaryCodec.encodeFileMeta(
                transferId = transferId,
                totalBytes = totalBytes,
                chunkSize = ProtocolConst.FILE_CHUNK_SIZE,
                fileName = fileName,
                mimeType = mimeType,
                sha256Hex = computedSha,
                resumeOffset = 0L,
                collisionPolicy = 0
            )
            if (!sendReliableTcpSync(MessageType.FILE_META, meta)) {
                throw IllegalStateException("Failed to send FILE_META")
            }

            var sent = 0L
            var chunkIndex = 0
            var lastPct = -1
            val buffer = ByteArray(ProtocolConst.FILE_CHUNK_SIZE)

            resolver.openInputStream(uri)?.use { stream ->
                while (true) {
                    synchronized(ctrl.lock) {
                        while (ctrl.paused && !ctrl.cancelled) {
                            ctrl.lock.wait(250)
                        }
                        if (ctrl.cancelled) {
                            throw CancellationTransferException()
                        }
                    }

                    val read = stream.read(buffer)
                    if (read <= 0) break
                    val chunk = BinaryCodec.encodeFileChunk(transferId, chunkIndex++, buffer, read)
                    if (!sendReliableTcpSync(MessageType.FILE_CHUNK, chunk)) {
                        throw IllegalStateException("Connection lost while streaming")
                    }
                    sent += read
                    val pct = if (totalBytes <= 0L) 100 else ((sent * 100L) / totalBytes).toInt().coerceIn(0, 100)
                    if (pct != lastPct) {
                        lastPct = pct
                        upsertTransfer(
                            FileTransferItem(
                                transferId = transferId,
                                direction = TransferDirection.PHONE_TO_PC,
                                fileName = fileName,
                                mimeType = mimeType,
                                totalBytes = maxOf(totalBytes, sent),
                                bytesTransferred = sent,
                                percent = pct,
                                status = if (ctrl.paused) FileTransferStatus.PAUSED else FileTransferStatus.TRANSFERRING,
                                sha256Hex = computedSha,
                                sourceUri = uri
                            ),
                            persist = false
                        )
                    }
                }
            } ?: throw IllegalStateException("Could not open selected file")

            upsertTransfer(
                FileTransferItem(
                    transferId = transferId,
                    direction = TransferDirection.PHONE_TO_PC,
                    fileName = fileName,
                    mimeType = mimeType,
                    totalBytes = maxOf(totalBytes, sent),
                    bytesTransferred = sent,
                    percent = 100,
                    status = FileTransferStatus.COMPLETED,
                    sha256Hex = computedSha,
                    sha256Verified = computedSha.isNotEmpty(),
                    sourceUri = uri
                ),
                persist = true
            )
        } catch (_: CancellationTransferException) {
            upsertTransfer(
                FileTransferItem(
                    transferId = transferId,
                    direction = TransferDirection.PHONE_TO_PC,
                    fileName = fileName,
                    mimeType = mimeType,
                    totalBytes = totalBytes,
                    bytesTransferred = _fileTransfers.value.firstOrNull { it.transferId == transferId }?.bytesTransferred ?: 0L,
                    percent = _fileTransfers.value.firstOrNull { it.transferId == transferId }?.percent ?: 0,
                    status = FileTransferStatus.CANCELLED,
                    sha256Hex = computedSha,
                    sourceUri = uri,
                    error = "Cancelled"
                ),
                persist = true
            )
        } catch (ex: Exception) {
            upsertTransfer(
                FileTransferItem(
                    transferId = transferId,
                    direction = TransferDirection.PHONE_TO_PC,
                    fileName = fileName,
                    mimeType = mimeType,
                    totalBytes = totalBytes,
                    bytesTransferred = 0L,
                    percent = 0,
                    status = FileTransferStatus.FAILED,
                    sha256Hex = computedSha,
                    sourceUri = uri,
                    error = ex.message ?: "Transfer failed"
                ),
                persist = true
            )
        } finally {
            outgoingControls.remove(transferId)
        }
    }

    private fun handleIncomingFileMeta(plaintext: ByteArray) {
        val meta = BinaryCodec.decodeFileMeta(plaintext) ?: return
        val safeName = sanitizeFileName(meta.fileName)
        synchronized(incomingFileLock) {
            cancelIncomingFileLocked()
            if (meta.collisionPolicy == 0.toByte() && existsInDownloads(safeName)) {
                pendingCollisionMeta = meta to safeName
                _pendingOverwrite.value = FileOverwritePrompt(meta.transferId, safeName, meta.totalBytes)
                upsertTransfer(
                    FileTransferItem(
                        transferId = meta.transferId,
                        direction = TransferDirection.PC_TO_PHONE,
                        fileName = safeName,
                        mimeType = meta.mimeType.ifBlank { "application/octet-stream" },
                        totalBytes = meta.totalBytes,
                        bytesTransferred = 0L,
                        percent = 0,
                        status = FileTransferStatus.AWAITING_OVERWRITE,
                        sha256Hex = meta.sha256Hex
                    ),
                    persist = false
                )
                return
            }
        }
        startIncomingWrite(meta, safeName)
    }

    private fun startIncomingWrite(meta: FileMetaInfo, safeName: String) {
        val mime = meta.mimeType.ifBlank { "application/octet-stream" }
        synchronized(incomingFileLock) {
            try {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/Linkly")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("MediaStore insert failed")

                if (meta.totalBytes == 0L) {
                    val doneVals = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                    resolver.update(uri, doneVals, null, null)
                    upsertTransfer(
                        FileTransferItem(
                            transferId = meta.transferId,
                            direction = TransferDirection.PC_TO_PHONE,
                            fileName = safeName,
                            mimeType = mime,
                            totalBytes = 0L,
                            bytesTransferred = 0L,
                            percent = 100,
                            status = FileTransferStatus.COMPLETED,
                            sha256Hex = meta.sha256Hex,
                            sha256Verified = true,
                            savedUri = uri
                        ),
                        persist = true
                    )
                    sendReliableTcp(MessageType.FILE_ACK, BinaryCodec.encodeFileAck(meta.transferId, 1, 0L, meta.sha256Hex))
                    return
                }

                val out = resolver.openOutputStream(uri)
                    ?: throw IllegalStateException("Could not open MediaStore OutputStream")
                incomingFile = IncomingFileReceiver(
                    meta = meta,
                    fileName = safeName,
                    mimeType = mime,
                    mediaUri = uri,
                    outputStream = out
                )
                upsertTransfer(
                    FileTransferItem(
                        transferId = meta.transferId,
                        direction = TransferDirection.PC_TO_PHONE,
                        fileName = safeName,
                        mimeType = mime,
                        totalBytes = meta.totalBytes,
                        bytesTransferred = 0L,
                        percent = 0,
                        status = FileTransferStatus.TRANSFERRING,
                        sha256Hex = meta.sha256Hex,
                        savedUri = uri
                    ),
                    persist = false
                )
                sendReliableTcp(MessageType.FILE_ACK, BinaryCodec.encodeFileAck(meta.transferId, 0, 0L))
            } catch (ex: Exception) {
                upsertTransfer(
                    FileTransferItem(
                        transferId = meta.transferId,
                        direction = TransferDirection.PC_TO_PHONE,
                        fileName = safeName,
                        mimeType = mime,
                        totalBytes = meta.totalBytes,
                        bytesTransferred = 0L,
                        percent = 0,
                        status = FileTransferStatus.FAILED,
                        sha256Hex = meta.sha256Hex,
                        error = ex.message ?: "Save failed"
                    ),
                    persist = true
                )
                sendReliableTcp(MessageType.FILE_ACK, BinaryCodec.encodeFileAck(meta.transferId, 2, 0L))
            }
        }
    }

    private fun handleIncomingFileChunk(plaintext: ByteArray) {
        val chunk = BinaryCodec.decodeFileChunk(plaintext) ?: return
        synchronized(incomingFileLock) {
            val rx = incomingFile ?: return
            if (rx.meta.transferId != chunk.transferId) return
            try {
                if (chunk.data.isNotEmpty()) {
                    rx.outputStream.write(chunk.data)
                    rx.digest.update(chunk.data)
                    rx.bytesReceived += chunk.data.size
                }
                val pct = if (rx.meta.totalBytes <= 0L) 100 else ((rx.bytesReceived * 100L) / rx.meta.totalBytes).toInt().coerceIn(0, 100)
                val done = rx.bytesReceived >= rx.meta.totalBytes
                if (done) {
                    rx.outputStream.flush()
                    rx.outputStream.close()
                    val actualSha = rx.digest.digest().joinToString("") { "%02x".format(it) }
                    val expectedSha = rx.meta.sha256Hex.lowercase()
                    val hashValid = expectedSha.isBlank() || expectedSha == actualSha
                    incomingFile = null

                    if (!hashValid) {
                        runCatching { context.contentResolver.delete(rx.mediaUri, null, null) }
                        upsertTransfer(
                            FileTransferItem(
                                transferId = rx.meta.transferId,
                                direction = TransferDirection.PC_TO_PHONE,
                                fileName = rx.fileName,
                                mimeType = rx.mimeType,
                                totalBytes = rx.meta.totalBytes,
                                bytesTransferred = rx.bytesReceived,
                                percent = 0,
                                status = FileTransferStatus.FAILED,
                                sha256Hex = actualSha,
                                sha256Verified = false,
                                error = "SHA-256 verification failed"
                            ),
                            persist = true
                        )
                        sendReliableTcp(MessageType.FILE_ACK, BinaryCodec.encodeFileAck(rx.meta.transferId, 2, rx.bytesReceived, actualSha))
                        return
                    }

                    val doneVals = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                    context.contentResolver.update(rx.mediaUri, doneVals, null, null)
                    upsertTransfer(
                        FileTransferItem(
                            transferId = rx.meta.transferId,
                            direction = TransferDirection.PC_TO_PHONE,
                            fileName = rx.fileName,
                            mimeType = rx.mimeType,
                            totalBytes = rx.meta.totalBytes,
                            bytesTransferred = rx.bytesReceived,
                            percent = 100,
                            status = FileTransferStatus.COMPLETED,
                            sha256Hex = actualSha,
                            sha256Verified = true,
                            savedUri = rx.mediaUri
                        ),
                        persist = true
                    )
                    sendReliableTcp(MessageType.FILE_ACK, BinaryCodec.encodeFileAck(rx.meta.transferId, 1, rx.bytesReceived, actualSha))
                } else if (pct != rx.lastReportedPct) {
                    rx.lastReportedPct = pct
                    upsertTransfer(
                        FileTransferItem(
                            transferId = rx.meta.transferId,
                            direction = TransferDirection.PC_TO_PHONE,
                            fileName = rx.fileName,
                            mimeType = rx.mimeType,
                            totalBytes = rx.meta.totalBytes,
                            bytesTransferred = rx.bytesReceived,
                            percent = pct,
                            status = if (rx.paused) FileTransferStatus.PAUSED else FileTransferStatus.TRANSFERRING,
                            sha256Hex = rx.meta.sha256Hex,
                            savedUri = rx.mediaUri
                        ),
                        persist = false
                    )
                }
            } catch (ex: Exception) {
                val meta = rx.meta
                val name = rx.fileName
                val mime = rx.mimeType
                val received = rx.bytesReceived
                cancelIncomingFileLocked()
                upsertTransfer(
                    FileTransferItem(
                        transferId = chunk.transferId,
                        direction = TransferDirection.PC_TO_PHONE,
                        fileName = name,
                        mimeType = mime,
                        totalBytes = meta.totalBytes,
                        bytesTransferred = received,
                        percent = 0,
                        status = FileTransferStatus.FAILED,
                        error = ex.message ?: "Write error"
                    ),
                    persist = true
                )
                sendReliableTcp(MessageType.FILE_ACK, BinaryCodec.encodeFileAck(chunk.transferId, 2, received))
            }
        }
    }

    private fun handleIncomingFileAck(plaintext: ByteArray) {
        val ack = BinaryCodec.decodeFileAck(plaintext) ?: return
        val current = _fileTransfers.value.firstOrNull { it.transferId == ack.transferId } ?: return
        when (ack.status.toInt()) {
            1 -> {
                val updated = current.copy(
                    status = FileTransferStatus.COMPLETED,
                    percent = 100,
                    sha256Verified = ack.sha256Hex.isBlank() || current.sha256Hex.equals(ack.sha256Hex, ignoreCase = true)
                )
                upsertTransfer(updated, persist = true)
            }
            2 -> {
                upsertTransfer(
                    current.copy(
                        status = FileTransferStatus.FAILED,
                        error = "PC rejected or SHA-256 failed"
                    ),
                    persist = true
                )
            }
        }
    }

    private fun handleIncomingFileControl(plaintext: ByteArray) {
        val ctrl = BinaryCodec.decodeFileControl(plaintext) ?: return
        outgoingControls[ctrl.transferId]?.let { outCtrl ->
            synchronized(outCtrl.lock) {
                when (ctrl.op) {
                    FileControlOp.PAUSE -> outCtrl.paused = true
                    FileControlOp.RESUME -> outCtrl.paused = false
                    FileControlOp.CANCEL -> {
                        outCtrl.cancelled = true
                        outCtrl.paused = false
                    }
                }
                outCtrl.lock.notifyAll()
            }
        }
        synchronized(incomingFileLock) {
            val rx = incomingFile
            if (rx != null && rx.meta.transferId == ctrl.transferId) {
                when (ctrl.op) {
                    FileControlOp.PAUSE -> rx.paused = true
                    FileControlOp.RESUME -> rx.paused = false
                    FileControlOp.CANCEL -> cancelIncomingFileLocked()
                }
            }
        }
        val item = _fileTransfers.value.firstOrNull { it.transferId == ctrl.transferId } ?: return
        val nextStatus = when (ctrl.op) {
            FileControlOp.PAUSE -> FileTransferStatus.PAUSED
            FileControlOp.RESUME -> FileTransferStatus.TRANSFERRING
            FileControlOp.CANCEL -> FileTransferStatus.CANCELLED
            else -> item.status
        }
        upsertTransfer(
            item.copy(
                status = nextStatus,
                error = if (ctrl.op == FileControlOp.CANCEL) "Cancelled by PC" else item.error
            ),
            persist = ctrl.op == FileControlOp.CANCEL
        )
    }

    private fun cancelIncomingFileLocked() {
        val rx = incomingFile ?: return
        incomingFile = null
        runCatching { rx.outputStream.close() }
        runCatching { context.contentResolver.delete(rx.mediaUri, null, null) }
    }

    private fun sanitizeFileName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[\\x00-\\x1F<>:\"/\\\\|?*]"), "_")
            .replace("..", "_")
            .trim()
        return base.ifBlank { "linkly_file.bin" }.take(180)
    }

    private fun existsInDownloads(fileName: String): Boolean {
        val selection = "${MediaStore.Downloads.DISPLAY_NAME} = ? AND ${MediaStore.Downloads.RELATIVE_PATH} LIKE ?"
        val args = arrayOf(fileName, "%Linkly%")
        return runCatching {
            context.contentResolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Downloads._ID),
                selection,
                args,
                null
            )?.use { it.moveToFirst() } == true
        }.getOrDefault(false)
    }

    private fun deleteExistingDownload(fileName: String) {
        val selection = "${MediaStore.Downloads.DISPLAY_NAME} = ? AND ${MediaStore.Downloads.RELATIVE_PATH} LIKE ?"
        val args = arrayOf(fileName, "%Linkly%")
        runCatching {
            context.contentResolver.delete(MediaStore.Downloads.EXTERNAL_CONTENT_URI, selection, args)
        }
    }

    private fun makeUniqueFileName(fileName: String): String {
        val dot = fileName.lastIndexOf('.')
        val stem = if (dot > 0) fileName.substring(0, dot) else fileName
        val ext = if (dot > 0) fileName.substring(dot) else ""
        for (i in 1..999) {
            val candidate = "$stem ($i)$ext"
            if (!existsInDownloads(candidate)) return candidate
        }
        return "$stem-${System.currentTimeMillis()}$ext"
    }

    private fun upsertTransfer(item: FileTransferItem, persist: Boolean) {
        val list = _fileTransfers.value.toMutableList()
        val idx = list.indexOfFirst { it.transferId == item.transferId && it.direction == item.direction }
        if (idx >= 0) {
            list[idx] = item
        } else {
            list.add(0, item)
        }
        val capped = list.take(50)
        _fileTransfers.value = capped
        if (persist) {
            savePersistedHistory(capped)
        }
    }

    private fun savePersistedHistory(items: List<FileTransferItem>) {
        val arr = JSONArray()
        items.filter {
            it.status == FileTransferStatus.COMPLETED ||
                it.status == FileTransferStatus.CANCELLED ||
                it.status == FileTransferStatus.FAILED
        }.take(30).forEach { item ->
            arr.put(JSONObject().apply {
                put("id", item.transferId)
                put("dir", item.direction.name)
                put("name", item.fileName)
                put("mime", item.mimeType)
                put("total", item.totalBytes)
                put("sent", item.bytesTransferred)
                put("pct", item.percent)
                put("status", item.status.name)
                put("sha", item.sha256Hex)
                put("verified", item.sha256Verified)
                put("ts", item.timestampMs)
                put("uri", item.savedUri?.toString() ?: "")
                put("err", item.error ?: "")
            })
        }
        prefs.edit().putString("file_history_json", arr.toString()).apply()
    }

    private fun loadPersistedHistory(): List<FileTransferItem> {
        val raw = prefs.getString("file_history_json", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                FileTransferItem(
                    transferId = o.getInt("id"),
                    direction = TransferDirection.valueOf(o.getString("dir")),
                    fileName = o.getString("name"),
                    mimeType = o.optString("mime", "application/octet-stream"),
                    totalBytes = o.getLong("total"),
                    bytesTransferred = o.getLong("sent"),
                    percent = o.getInt("pct"),
                    status = FileTransferStatus.valueOf(o.getString("status")),
                    sha256Hex = o.optString("sha", ""),
                    sha256Verified = o.optBoolean("verified", false),
                    timestampMs = o.optLong("ts", System.currentTimeMillis()),
                    savedUri = o.optString("uri", "").takeIf { it.isNotBlank() }?.let { Uri.parse(it) },
                    error = o.optString("err", "").takeIf { it.isNotBlank() }
                )
            }
        }.getOrDefault(emptyList())
    }

    fun sendMediaFrame(type: Byte, plaintext: ByteArray): Boolean {
        if (plaintext.size > 65000) return false
        if (sessionKey == null || sessionSalt == null) return false
        if (activeMode != TransportMode.REMOTE_WSS && tcpOutStream == null) return false
        if (activeMode == TransportMode.REMOTE_WSS && remoteRelay?.isOpen() != true) return false

        if (type == MessageType.WEBCAM_FRAME) {
            if (webcamInFlight.get() >= 2) return false
            webcamInFlight.incrementAndGet()
        }

        mediaExecutor.execute {
            try {
                sendReliableTcpSync(type, plaintext)
            } finally {
                if (type == MessageType.WEBCAM_FRAME) {
                    webcamInFlight.decrementAndGet()
                }
            }
        }
        return true
    }

    fun enqueueEncrypted(type: Byte, plaintext: ByteArray) {
        val key = sessionKey ?: return
        val salt = sessionSalt ?: return
        val useUdp = activeMode == TransportMode.WIFI_UDP && udpVerified.get()
        val seq = if (useUdp) udpTxSeq.getAndIncrement() else tcpTxSeq.getAndIncrement()
        val nowUs = (System.nanoTime() / 1_000L).toInt()
        val header = ByteBuffer.allocate(ProtocolConst.HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN).apply {
            BinaryCodec.writeHeader(this, type, 0x0001, seq, nowUs, plaintext.size.toShort())
        }.array()
        val wire = BinaryCodec.sealAesGcm(key, salt, ProtocolConst.DIR_PHONE_TO_PC, seq, header, plaintext)
        if (!ringBuffer.offer(wire, wire.size)) {
            dropped.incrementAndGet()
        }
    }

    private fun startUdpReceiveThread(epoch: Long) {
        Thread({
            val buf = ByteArray(1500)
            val pkt = DatagramPacket(buf, buf.size)
            while (epoch == sessionEpoch.get() && udpSocket?.isClosed == false) {
                try {
                    udpSocket?.receive(pkt)
                    udpVerified.set(true)
                    handleIncomingWire(buf.copyOf(pkt.length))
                } catch (_: Exception) {
                }
            }
        }, "LinklyUdpRecv").apply { isDaemon = true }.start()
    }

    private fun startTcpReceiveThread(input: DataInputStream, epoch: Long) {
        Thread({
            while (epoch == sessionEpoch.get() && tlsSocket?.isClosed == false) {
                try {
                    val len = input.readUnsignedShort()
                    if (len < ProtocolConst.HEADER_BYTES + ProtocolConst.GCM_TAG_BYTES) continue
                    val frame = ByteArray(len)
                    input.readFully(frame)
                    handleIncomingWire(frame)
                } catch (_: SocketTimeoutException) {
                    continue
                } catch (_: Exception) {
                    if (epoch == sessionEpoch.get() && !userDisconnected.get()) {
                        scheduleReconnect("Socket dropped")
                    }
                    break
                }
            }
        }, "LinklyTcpRecv").apply { isDaemon = true }.start()
    }

    private fun handleIncomingWire(wire: ByteArray) {
        val key = sessionKey ?: return
        val salt = sessionSalt ?: return
        val opened = runCatching {
            BinaryCodec.openAesGcm(key, salt, ProtocolConst.DIR_PC_TO_PHONE, wire)
        }.getOrNull() ?: return

        when (opened.header.type) {
            MessageType.PONG -> {
                lastPongElapsedMs.set(SystemClock.elapsedRealtime())
                val nowUs = (System.nanoTime() / 1_000L).toInt()
                val rttUs = ClockSyncMath.diffUs(nowUs, opened.header.timestampUs).coerceAtLeast(0)
                val rttMs = rttUs / 1000.0
                synchronized(rttSamplesMs) {
                    if (rttSamplesMs.size >= 64) rttSamplesMs.removeFirst()
                    rttSamplesMs.addLast(rttMs)
                    val sorted = rttSamplesMs.sorted()
                    val p95 = sorted[((sorted.size - 1) * 95) / 100]
                    _state.value = _state.value.copy(
                        latency = LatencySnapshot(
                            rttMs = rttMs,
                            p95Ms = p95,
                            packetsPerSec = sentWindowCount.getAndSet(0),
                            droppedPackets = dropped.get()
                        )
                    )
                }
            }
            MessageType.TEXT_ACK -> {
                val ack = BinaryCodec.decodeTextAck(opened.plaintext) ?: return
                pendingTextAcks.remove(ack.ackedSeq)?.complete(ack.status.toInt() == 0)
            }
            MessageType.TEXT -> {
                val msg = BinaryCodec.decodeText(opened.plaintext) ?: return
                _state.value = _state.value.copy(lastRemoteText = msg.utf8Text)
                sendReliableTcp(MessageType.TEXT_ACK, BinaryCodec.encodeTextAck(opened.header.seq, 0))
            }
            MessageType.CLIPBOARD_TEXT -> {
                val clipText = BinaryCodec.decodeClipboardText(opened.plaintext) ?: return
                Handler(Looper.getMainLooper()).post {
                    runCatching {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("Linkly", clipText))
                    }
                }
                _state.value = _state.value.copy(
                    lastRemoteText = clipText,
                    lastRemoteClipboard = clipText
                )
                sendReliableTcp(MessageType.TEXT_ACK, BinaryCodec.encodeTextAck(opened.header.seq, 0))
            }
            MessageType.FILE_META -> handleIncomingFileMeta(opened.plaintext)
            MessageType.FILE_CHUNK -> handleIncomingFileChunk(opened.plaintext)
            MessageType.FILE_ACK -> handleIncomingFileAck(opened.plaintext)
            MessageType.FILE_CONTROL -> handleIncomingFileControl(opened.plaintext)
        }
    }

    private fun readLineUtf8(input: BufferedInputStream): String {
        val out = java.io.ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1 || b == '\n'.code) break
            out.write(b)
        }
        return out.toString("UTF-8")
    }

    private fun disconnectInternal() {
        synchronized(incomingFileLock) {
            cancelIncomingFileLocked()
            pendingCollisionMeta = null
            _pendingOverwrite.value = null
        }
        failAllPendingTextAcks()
        senderThread?.shutdown()
        senderThread = null
        tcpOutStream = null
        udpVerified.set(false)
        runCatching { udpSocket?.close() }
        runCatching { tlsSocket?.close() }
        runCatching { remoteRelay?.close() }
        udpSocket = null
        tlsSocket = null
        remoteRelay = null
        sessionKey = null
        sessionSalt = null
    }

    fun disconnectByUser() {
        userDisconnected.set(true)
        sessionEpoch.incrementAndGet()
        cancelScheduledReconnect()
        sendReleaseAll()
        ioExecutor.execute {
            synchronized(sessionLock) {
                disconnectInternal()
            }
        }
        LinklyConnectionService.stop(context)
        _state.value = _state.value.copy(
            connected = false,
            phase = ConnectionPhase.DISCONNECTED,
            statusLabel = "Disconnected"
        )
    }

    fun unpair() {
        prefs.edit()
            .remove("last_uri")
            .remove("remote_pc_id")
            .remove("remote_pc_name")
            .remove("remote_device_token")
            .remove("remote_fp_sha256")
            .apply()
        pendingPairingCode = null
        pendingRemoteFp = ""
        lastTarget = null
        disconnectByUser()
        _state.value = _state.value.copy(
            targetName = "",
            statusLabel = "Disconnected · Tap Pair PC"
        )
    }

    fun disconnect() {
        disconnectByUser()
    }

    fun releaseResources() {
        unregisterNetworkCallback()
        disconnectByUser()
        runCatching { ioExecutor.shutdownNow() }
        runCatching { scheduler.shutdownNow() }
        runCatching { penTcpExecutor.shutdownNow() }
        runCatching { mediaExecutor.shutdownNow() }
        runCatching { fileTxExecutor.shutdownNow() }
    }

    private class CancellationTransferException : RuntimeException()

    companion object {
        private val BACKOFF_STEPS_MS = longArrayOf(500L, 1_000L, 2_000L, 5_000L)

        @Volatile
        private var instance: LinklyTransportManager? = null

        fun getInstance(context: Context): LinklyTransportManager =
            instance ?: synchronized(this) {
                instance ?: LinklyTransportManager(context.applicationContext).also { instance = it }
            }
    }
}
