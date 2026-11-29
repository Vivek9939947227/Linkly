package com.linkly.app.net

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Base64
import com.linkly.protocol.BinaryCodec
import com.linkly.protocol.ClockSyncMath
import com.linkly.protocol.MessageType
import com.linkly.protocol.ProtocolConst
import com.linkly.protocol.SpscRingBuffer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLSocket

enum class TransportMode { USB_TCP, WIFI_UDP }

enum class TransferDirection(val label: String) {
    PHONE_TO_PC("Phone → PC"),
    PC_TO_PHONE("PC → Phone")
}

data class FileTransferItem(
    val transferId: Int,
    val direction: TransferDirection,
    val fileName: String,
    val mimeType: String,
    val totalBytes: Long,
    val bytesTransferred: Long,
    val percent: Int,
    val completed: Boolean,
    val savedUri: Uri? = null,
    val error: String? = null
)

data class LatencySnapshot(
    val rttMs: Double = 0.0,
    val p95Ms: Double = 0.0,
    val packetsPerSec: Int = 0,
    val droppedPackets: Long = 0L
)

data class TransportUiState(
    val connected: Boolean = false,
    val mode: TransportMode = TransportMode.USB_TCP,
    val statusLabel: String = "Not Connected · Tap Pair PC",
    val latency: LatencySnapshot = LatencySnapshot(),
    val pcScreenWidth: Int = 1920,
    val pcScreenHeight: Int = 1080
)

private class IncomingFileReceiver(
    val transferId: Int,
    val fileName: String,
    val mimeType: String,
    val totalBytes: Long,
    val mediaUri: Uri,
    val outputStream: OutputStream,
    var bytesReceived: Long = 0L,
    var lastReportedPct: Int = -1
)

class LinklyTransportManager(private val context: Context) {
    private val prefs = context.getSharedPreferences("linkly_pairing_prefs", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(TransportUiState())
    val state: StateFlow<TransportUiState> = _state.asStateFlow()

    private val _fileTransfers = MutableStateFlow<List<FileTransferItem>>(emptyList())
    val fileTransfers: StateFlow<List<FileTransferItem>> = _fileTransfers.asStateFlow()

    private val ringBuffer = SpscRingBuffer(capacityPowerOfTwo = 256, slotSize = 1500)
    private val txSeq = AtomicInteger(1)
    private val nextFileId = AtomicInteger(5000)
    private val dropped = AtomicLong(0)
    private val sentWindowCount = AtomicInteger(0)
    private val webcamInFlight = AtomicInteger(0)
    private val udpVerified = AtomicBoolean(false)
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val penTcpExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "LinklyPenTcp").apply { priority = Thread.MAX_PRIORITY }
    }
    private val mediaExecutor = Executors.newSingleThreadExecutor()
    private val fileTxExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "LinklyFileTx")
    }
    private val tcpWriteLock = Any()
    private val incomingFileLock = Any()
    private var incomingFile: IncomingFileReceiver? = null

    @Volatile private var sessionKey: ByteArray? = null
    @Volatile private var sessionSalt: ByteArray? = null
    @Volatile private var tlsSocket: SSLSocket? = null
    @Volatile private var tcpOutStream: DataOutputStream? = null
    @Volatile private var udpSocket: DatagramSocket? = null
    @Volatile private var remoteAddr: InetAddress? = null
    @Volatile private var remoteUdpPort: Int = 48201
    @Volatile private var activeMode: TransportMode = TransportMode.USB_TCP
    private var senderThread: HotPathSenderThread? = null

    private val rttSamplesMs = ArrayDeque<Double>(64)

    fun getSavedPairingUri(): String = prefs.getString("last_uri", "") ?: ""

    private fun savePairingInfo(host: String, port: Int, sha256Pin: String, pcName: String) {
        val uri = "linkly://pair?host=${Uri.encode(host)}&port=$port&fp=${Uri.encode(sha256Pin)}&name=${Uri.encode(pcName)}"
        prefs.edit().putString("last_uri", uri).apply()
    }

    fun connectUsbAdbReverse(port: Int = 48200) {
        ioExecutor.execute {
            openSession("127.0.0.1", port, expectedSha256 = null, mode = TransportMode.USB_TCP, label = "USB")
        }
    }

    fun connectWifi(host: String, port: Int, sha256Pin: String, pcName: String) {
        savePairingInfo(host, port, sha256Pin, pcName)
        ioExecutor.execute {
            openSession(host, port, expectedSha256 = sha256Pin, mode = TransportMode.WIFI_UDP, label = pcName)
        }
    }

    private fun openSession(
        host: String,
        port: Int,
        expectedSha256: String?,
        mode: TransportMode,
        label: String
    ) {
        disconnectInternal()
        _state.value = _state.value.copy(connected = false, mode = mode, statusLabel = "Connecting · $label...")
        try {
            val ssl = PinnedTlsSocketFactory(expectedSha256).connect(host, port)
            val input = BufferedInputStream(ssl.inputStream)
            val line = readLineUtf8(input)
            val json = JSONObject(line)
            val key = Base64.decode(json.getString("aesKeyB64"), Base64.DEFAULT)
            val salt = Base64.decode(json.getString("saltB64"), Base64.DEFAULT)
            val udpPort = json.optInt("udpPort", 48201)
            val pcName = json.optString("pcName", label)
            val screenW = json.optInt("screenWidth", 1920).coerceAtLeast(320)
            val screenH = json.optInt("screenHeight", 1080).coerceAtLeast(240)

            // Critical: switch persistent TLS stream to infinite read timeout after handshake
            ssl.soTimeout = 0
            ssl.tcpNoDelay = true

            sessionKey = key
            sessionSalt = salt
            tlsSocket = ssl
            activeMode = mode
            udpVerified.set(false)
            remoteAddr = InetAddress.getByName(host)
            remoteUdpPort = udpPort
            txSeq.set(1)

            val tcpOut = DataOutputStream(ssl.outputStream)
            tcpOutStream = tcpOut

            startTcpReceiveThread(DataInputStream(input))
            if (mode == TransportMode.WIFI_UDP) {
                udpSocket = DatagramSocket().apply { soTimeout = 2000 }
                startUdpReceiveThread()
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

            val pill = if (mode == TransportMode.USB_TCP) "Connected · USB" else "Connected · $pcName"
            _state.value = _state.value.copy(
                connected = true,
                mode = mode,
                statusLabel = pill,
                pcScreenWidth = screenW,
                pcScreenHeight = screenH
            )
            sendPingNow()
        } catch (ex: Exception) {
            _state.value = _state.value.copy(
                connected = false,
                mode = mode,
                statusLabel = "Disconnected (${ex.javaClass.simpleName})"
            )
        }
    }

    private fun sendUdpProbePing(key: ByteArray, salt: ByteArray) {
        val addr = remoteAddr ?: return
        val sock = udpSocket ?: return
        runCatching {
            val seq = txSeq.getAndIncrement()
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

    private fun sendReliableTcpSync(type: Byte, plaintext: ByteArray): Boolean {
        if (plaintext.size > 65000) return false
        val key = sessionKey ?: return false
        val salt = sessionSalt ?: return false
        val out = tcpOutStream ?: return false
        return try {
            synchronized(tcpWriteLock) {
                val seq = txSeq.getAndIncrement()
                val nowUs = (System.nanoTime() / 1_000L).toInt()
                val header = ByteBuffer.allocate(ProtocolConst.HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN).apply {
                    BinaryCodec.writeHeader(this, type, 0x0001, seq, nowUs, plaintext.size.toShort())
                }.array()
                val wire = BinaryCodec.sealAesGcm(key, salt, ProtocolConst.DIR_PHONE_TO_PC, seq, header, plaintext)
                if (wire.size > 65535) return false
                out.writeShort(wire.size)
                out.write(wire, 0, wire.size)
                out.flush()
                sentWindowCount.incrementAndGet()
            }
            true
        } catch (_: Exception) {
            dropped.incrementAndGet()
            false
        }
    }

    /**
     * Strictly ordered, reliable TCP_NODELAY delivery for handwriting strokes and shortcuts.
     * Never uses lossy UDP and never drops DOWN/MOVE/UP events.
     */
    fun sendReliableTcp(type: Byte, plaintext: ByteArray) {
        if (plaintext.size > 65000) return
        penTcpExecutor.execute {
            sendReliableTcpSync(type, plaintext)
        }
    }

    fun sendPenInputReliable(payload: ByteArray) {
        sendReliableTcp(MessageType.INPUT, payload)
    }

    fun sendPingNow() {
        enqueueEncrypted(MessageType.PING, ByteArray(0))
    }

    fun sendReleaseAll() {
        sendReliableTcp(MessageType.RELEASE_ALL, ByteArray(0))
    }

    /**
     * Phone -> PC bidirectional file streaming over reliable encrypted TCP (64 KB chunks).
     * Uses ContentResolver with zero storage permissions required.
     */
    fun sendFilesToPc(uris: List<Uri>) {
        if (uris.isEmpty()) return
        fileTxExecutor.execute {
            for (uri in uris) {
                streamSingleUriToPc(uri)
            }
        }
    }

    private fun streamSingleUriToPc(uri: Uri) {
        val resolver = context.contentResolver
        var fileName = "shared_file.bin"
        var totalBytes = 0L
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0 && !c.isNull(nameIdx)) fileName = c.getString(nameIdx)
                if (sizeIdx >= 0 && !c.isNull(sizeIdx)) totalBytes = c.getLong(sizeIdx).coerceAtLeast(0L)
            }
        }
        val mimeType = resolver.getType(uri) ?: "application/octet-stream"
        val transferId = nextFileId.getAndIncrement()

        upsertTransfer(
            FileTransferItem(
                transferId = transferId,
                direction = TransferDirection.PHONE_TO_PC,
                fileName = fileName,
                mimeType = mimeType,
                totalBytes = totalBytes,
                bytesTransferred = 0L,
                percent = 0,
                completed = false,
                savedUri = uri
            )
        )

        if (!_state.value.connected) {
            upsertTransfer(
                FileTransferItem(
                    transferId = transferId,
                    direction = TransferDirection.PHONE_TO_PC,
                    fileName = fileName,
                    mimeType = mimeType,
                    totalBytes = totalBytes,
                    bytesTransferred = 0L,
                    percent = 0,
                    completed = false,
                    error = "Not connected to PC"
                )
            )
            return
        }

        try {
            val meta = BinaryCodec.encodeFileMeta(
                transferId = transferId,
                totalBytes = totalBytes,
                chunkSize = ProtocolConst.FILE_CHUNK_SIZE,
                fileName = fileName,
                mimeType = mimeType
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
                                completed = false,
                                savedUri = uri
                            )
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
                    completed = true,
                    savedUri = uri
                )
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
                    completed = false,
                    error = ex.message ?: "Transfer failed"
                )
            )
        }
    }

    private fun handleIncomingFileMeta(plaintext: ByteArray) {
        val meta = BinaryCodec.decodeFileMeta(plaintext) ?: return
        synchronized(incomingFileLock) {
            cancelIncomingFileLocked()
            val safeName = meta.fileName.substringAfterLast('/').substringAfterLast('\\').ifBlank { "linkly_file.bin" }
            val mime = meta.mimeType.ifBlank { "application/octet-stream" }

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
                            completed = true,
                            savedUri = uri
                        )
                    )
                    sendReliableTcp(MessageType.FILE_ACK, BinaryCodec.encodeFileAck(meta.transferId, 1, 0L))
                    return
                }

                val out = resolver.openOutputStream(uri)
                    ?: throw IllegalStateException("Could not open MediaStore OutputStream")
                incomingFile = IncomingFileReceiver(
                    transferId = meta.transferId,
                    fileName = safeName,
                    mimeType = mime,
                    totalBytes = meta.totalBytes,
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
                        completed = false,
                        savedUri = uri
                    )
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
                        completed = false,
                        error = ex.message ?: "Save failed"
                    )
                )
                sendReliableTcp(MessageType.FILE_ACK, BinaryCodec.encodeFileAck(meta.transferId, 2, 0L))
            }
        }
    }

    private fun handleIncomingFileChunk(plaintext: ByteArray) {
        val chunk = BinaryCodec.decodeFileChunk(plaintext) ?: return
        synchronized(incomingFileLock) {
            val rx = incomingFile ?: return
            if (rx.transferId != chunk.transferId) return
            try {
                if (chunk.data.isNotEmpty()) {
                    rx.outputStream.write(chunk.data)
                    rx.bytesReceived += chunk.data.size
                }
                val pct = if (rx.totalBytes <= 0L) 100 else ((rx.bytesReceived * 100L) / rx.totalBytes).toInt().coerceIn(0, 100)
                val done = rx.bytesReceived >= rx.totalBytes
                if (done) {
                    rx.outputStream.flush()
                    rx.outputStream.close()
                    val doneVals = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                    context.contentResolver.update(rx.mediaUri, doneVals, null, null)
                    incomingFile = null

                    upsertTransfer(
                        FileTransferItem(
                            transferId = rx.transferId,
                            direction = TransferDirection.PC_TO_PHONE,
                            fileName = rx.fileName,
                            mimeType = rx.mimeType,
                            totalBytes = rx.totalBytes,
                            bytesTransferred = rx.bytesReceived,
                            percent = 100,
                            completed = true,
                            savedUri = rx.mediaUri
                        )
                    )
                    sendReliableTcp(MessageType.FILE_ACK, BinaryCodec.encodeFileAck(rx.transferId, 1, rx.bytesReceived))
                } else if (pct != rx.lastReportedPct) {
                    rx.lastReportedPct = pct
                    upsertTransfer(
                        FileTransferItem(
                            transferId = rx.transferId,
                            direction = TransferDirection.PC_TO_PHONE,
                            fileName = rx.fileName,
                            mimeType = rx.mimeType,
                            totalBytes = rx.totalBytes,
                            bytesTransferred = rx.bytesReceived,
                            percent = pct,
                            completed = false,
                            savedUri = rx.mediaUri
                        )
                    )
                }
            } catch (ex: Exception) {
                val name = rx.fileName
                val mime = rx.mimeType
                val total = rx.totalBytes
                val received = rx.bytesReceived
                cancelIncomingFileLocked()
                upsertTransfer(
                    FileTransferItem(
                        transferId = chunk.transferId,
                        direction = TransferDirection.PC_TO_PHONE,
                        fileName = name,
                        mimeType = mime,
                        totalBytes = total,
                        bytesTransferred = received,
                        percent = 0,
                        completed = false,
                        error = ex.message ?: "Write error"
                    )
                )
                sendReliableTcp(MessageType.FILE_ACK, BinaryCodec.encodeFileAck(chunk.transferId, 2, received))
            }
        }
    }

    private fun handleIncomingFileAck(plaintext: ByteArray) {
        val ack = BinaryCodec.decodeFileAck(plaintext) ?: return
        if (ack.status.toInt() == 2) {
            val current = _fileTransfers.value.toMutableList()
            val idx = current.indexOfFirst { it.transferId == ack.transferId }
            if (idx >= 0) {
                current[idx] = current[idx].copy(completed = false, error = "PC rejected file")
                _fileTransfers.value = current
            }
        }
    }

    private fun cancelIncomingFileLocked() {
        val rx = incomingFile ?: return
        incomingFile = null
        runCatching { rx.outputStream.close() }
        runCatching { context.contentResolver.delete(rx.mediaUri, null, null) }
    }

    private fun upsertTransfer(item: FileTransferItem) {
        val list = _fileTransfers.value.toMutableList()
        val idx = list.indexOfFirst { it.transferId == item.transferId && it.direction == item.direction }
        if (idx >= 0) {
            list[idx] = item
        } else {
            list.add(0, item)
        }
        _fileTransfers.value = list.take(50)
    }

    fun sendMediaFrame(type: Byte, plaintext: ByteArray): Boolean {
        if (plaintext.size > 65000) return false
        if (sessionKey == null || sessionSalt == null || tcpOutStream == null) return false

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
        val seq = txSeq.getAndIncrement()
        val nowUs = (System.nanoTime() / 1_000L).toInt()
        val header = ByteBuffer.allocate(ProtocolConst.HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN).apply {
            BinaryCodec.writeHeader(this, type, 0x0001, seq, nowUs, plaintext.size.toShort())
        }.array()
        val wire = BinaryCodec.sealAesGcm(key, salt, ProtocolConst.DIR_PHONE_TO_PC, seq, header, plaintext)
        if (!ringBuffer.offer(wire, wire.size)) {
            dropped.incrementAndGet()
        }
    }

    private fun startUdpReceiveThread() {
        Thread({
            val buf = ByteArray(1500)
            val pkt = DatagramPacket(buf, buf.size)
            while (udpSocket?.isClosed == false) {
                try {
                    udpSocket?.receive(pkt)
                    udpVerified.set(true)
                    handleIncomingWire(buf.copyOf(pkt.length))
                } catch (_: Exception) {
                }
            }
        }, "LinklyUdpRecv").start()
    }

    private fun startTcpReceiveThread(input: DataInputStream) {
        Thread({
            while (tlsSocket?.isClosed == false) {
                try {
                    val len = input.readUnsignedShort()
                    if (len < ProtocolConst.HEADER_BYTES + ProtocolConst.GCM_TAG_BYTES) continue
                    val frame = ByteArray(len)
                    input.readFully(frame)
                    handleIncomingWire(frame)
                } catch (_: SocketTimeoutException) {
                    continue
                } catch (_: Exception) {
                    if (tlsSocket?.isClosed == false) {
                        _state.value = _state.value.copy(connected = false, statusLabel = "Disconnected")
                    }
                    break
                }
            }
        }, "LinklyTcpRecv").start()
    }

    private fun handleIncomingWire(wire: ByteArray) {
        val key = sessionKey ?: return
        val salt = sessionSalt ?: return
        val opened = runCatching {
            BinaryCodec.openAesGcm(key, salt, ProtocolConst.DIR_PC_TO_PHONE, wire)
        }.getOrNull() ?: return

        when (opened.header.type) {
            MessageType.PONG -> {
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
            MessageType.FILE_META -> handleIncomingFileMeta(opened.plaintext)
            MessageType.FILE_CHUNK -> handleIncomingFileChunk(opened.plaintext)
            MessageType.FILE_ACK -> handleIncomingFileAck(opened.plaintext)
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
        }
        senderThread?.shutdown()
        senderThread = null
        tcpOutStream = null
        udpVerified.set(false)
        runCatching { udpSocket?.close() }
        runCatching { tlsSocket?.close() }
        udpSocket = null
        tlsSocket = null
        sessionKey = null
        sessionSalt = null
    }

    fun disconnect() {
        sendReleaseAll()
        disconnectInternal()
    }
}
