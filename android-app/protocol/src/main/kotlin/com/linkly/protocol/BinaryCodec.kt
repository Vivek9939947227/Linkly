package com.linkly.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object ProtocolConst {
    const val MAGIC: Short = 0x5043
    const val VERSION: Byte = 1
    const val HEADER_BYTES = 16
    const val GCM_TAG_BITS = 128
    const val GCM_TAG_BYTES = 16
    const val INPUT_RECORD_BYTES = 32
    const val FILE_CHUNK_SIZE = 64_000
    const val CLIPBOARD_IMAGE_CHUNK_SIZE = 44_000
    const val DIR_PHONE_TO_PC: Byte = 0
    const val DIR_PC_TO_PHONE: Byte = 1
}

object MessageType {
    const val INPUT: Byte = 1
    const val KEY: Byte = 2
    const val MOUSE: Byte = 3
    const val TEXT: Byte = 4
    const val RELEASE_ALL: Byte = 5
    const val CONFIG: Byte = 6
    const val PING: Byte = 7
    const val PONG: Byte = 8
    const val WEBCAM_FRAME: Byte = 10
    const val FILE_META: Byte = 11
    const val FILE_CHUNK: Byte = 12
    const val FILE_ACK: Byte = 13
    const val TEXT_ACK: Byte = 14
    const val FILE_CONTROL: Byte = 15
    const val CLIPBOARD_IMAGE: Byte = 16
    const val OPEN_URL: Byte = 17
    const val SYSTEM_ACTION: Byte = 18
    const val CLIPBOARD_TEXT: Byte = 19
}

object SystemActionOp {
    const val PLAY_PAUSE: Byte = 1
    const val NEXT_TRACK: Byte = 2
    const val PREV_TRACK: Byte = 3
    const val VOLUME_UP: Byte = 4
    const val VOLUME_DOWN: Byte = 5
    const val VOLUME_MUTE: Byte = 6
    const val LOCK_PC: Byte = 7
}

data class PingBatteryInfo(
    val clientTxUs: Int,
    val batteryPercent: Int,
    val isCharging: Boolean
)

data class ClipboardImageChunk(
    val imageId: Int,
    val chunkIndex: Int,
    val totalChunks: Int,
    val format: Byte,
    val autoPaste: Boolean,
    val data: ByteArray
)

object FileControlOp {
    const val PAUSE: Byte = 1
    const val RESUME: Byte = 2
    const val CANCEL: Byte = 3
}

data class TextPayloadInfo(
    val backspaces: Int,
    val utf8Text: String
)

data class TextAckInfo(
    val ackedSeq: Int,
    val status: Byte
)

data class FileControlInfo(
    val transferId: Int,
    val op: Byte,
    val offsetBytes: Long
)

data class FileMetaInfo(
    val transferId: Int,
    val totalBytes: Long,
    val chunkSize: Int,
    val fileName: String,
    val mimeType: String,
    val sha256Hex: String = "",
    val resumeOffset: Long = 0L,
    val collisionPolicy: Byte = 0
)

data class FileChunkInfo(
    val transferId: Int,
    val chunkIndex: Int,
    val data: ByteArray
)

data class FileAckInfo(
    val transferId: Int,
    val status: Byte,
    val receivedBytes: Long,
    val sha256Hex: String = ""
)

data class MediaFrame(
    val streamId: Byte,
    val codec: Byte,
    val flags: Byte,
    val width: Int,
    val height: Int,
    val frameSeq: Int,
    val data: ByteArray
)

data class PacketHeader(
    val magic: Short,
    val version: Byte,
    val type: Byte,
    val flags: Short,
    val seq: Int,
    val timestampUs: Int,
    val payloadLen: Short
)

data class OpenedFrame(val header: PacketHeader, val plaintext: ByteArray)

data class InputRecord(
    val timeUs: Long,
    val x: Float,
    val y: Float,
    val pressure: Int,
    val tiltX: Short,
    val tiltY: Short,
    val orientation: Short,
    val buttons: Short,
    val distance: Int,
    val action: Byte,
    val tool: Byte
)

object BinaryCodec {
    fun writeHeader(
        buf: ByteBuffer,
        type: Byte,
        flags: Short,
        seq: Int,
        timestampUs: Int,
        payloadLen: Short
    ) {
        buf.order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(ProtocolConst.MAGIC)
        buf.put(ProtocolConst.VERSION)
        buf.put(type)
        buf.putShort(flags)
        buf.putInt(seq)
        buf.putInt(timestampUs)
        buf.putShort(payloadLen)
    }

    fun readHeader(bytes: ByteArray): PacketHeader {
        val buf = ByteBuffer.wrap(bytes, 0, ProtocolConst.HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        return PacketHeader(
            magic = buf.short,
            version = buf.get(),
            type = buf.get(),
            flags = buf.short,
            seq = buf.int,
            timestampUs = buf.int,
            payloadLen = buf.short
        )
    }

    /** Errata #1: count u8 (1..32) + count x 32-byte records */
    fun encodeInputBatch(records: List<InputRecord>): ByteArray {
        require(records.size in 1..32) { "INPUT count must be 1..32" }
        val buf = ByteBuffer.allocate(1 + records.size * ProtocolConst.INPUT_RECORD_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
        buf.put(records.size.toByte())
        for (r in records) {
            buf.putLong(r.timeUs)
            buf.putFloat(r.x)
            buf.putFloat(r.y)
            buf.putShort(r.pressure.coerceIn(0, 65535).toShort())
            buf.putShort(r.tiltX)
            buf.putShort(r.tiltY)
            buf.putShort(r.orientation)
            buf.putShort(r.buttons)
            buf.putShort(r.distance.coerceIn(0, 65535).toShort())
            buf.put(r.action)
            buf.put(r.tool)
            buf.putShort(0) // reserved u16
        }
        return buf.array()
    }

    /** Errata #1: KEY hidUsage u16, action u8 (0 up, 1 down), modifiers u8 */
    fun encodeKey(hidUsage: Int, down: Boolean, modifiers: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(hidUsage.toShort())
            put(if (down) 1 else 0)
            put(modifiers.toByte())
        }.array()

    /** Errata #1: MOUSE dx/dy/wheelV/wheelH i16, buttons u8, reserved u8 */
    fun encodeMouse(dx: Short, dy: Short, wheelV: Short, wheelH: Short, buttons: Int): ByteArray =
        ByteBuffer.allocate(10).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(dx)
            putShort(dy)
            putShort(wheelV)
            putShort(wheelH)
            put((buttons and 0x1F).toByte())
            put(0)
        }.array()

    /** Errata #1: TEXT backspaces u16, byteLen u16, UTF-8 bytes */
    fun encodeText(backspaces: Int, utf8Text: String): ByteArray {
        val raw = utf8Text.toByteArray(StandardCharsets.UTF_8)
        return ByteBuffer.allocate(4 + raw.size).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(backspaces.toShort())
            putShort(raw.size.toShort())
            put(raw)
        }.array()
    }

    fun decodeText(payload: ByteArray): TextPayloadInfo? {
        if (payload.size < 4) return null
        val buf = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        val backspaces = buf.short.toInt() and 0xFFFF
        val byteLen = buf.short.toInt() and 0xFFFF
        if (buf.remaining() < byteLen) return null
        val textBytes = ByteArray(byteLen)
        buf.get(textBytes)
        return TextPayloadInfo(backspaces, String(textBytes, StandardCharsets.UTF_8))
    }

    /** Phase 3: TEXT_ACK ackedSeq i32, status u8 (0 = OK, 1 = Error) */
    fun encodeTextAck(ackedSeq: Int, status: Byte = 0): ByteArray =
        ByteBuffer.allocate(5).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(ackedSeq)
            put(status)
        }.array()

    fun decodeTextAck(payload: ByteArray): TextAckInfo? {
        if (payload.size < 5) return null
        val buf = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        return TextAckInfo(ackedSeq = buf.int, status = buf.get())
    }

    /** Phase 5: 12-byte little-endian media header + encoded JPEG webcam frame bytes */
    fun encodeMediaFrame(
        streamId: Byte,
        codec: Byte,
        flags: Byte,
        width: Int,
        height: Int,
        frameSeq: Int,
        data: ByteArray
    ): ByteArray = ByteBuffer.allocate(12 + data.size).order(ByteOrder.LITTLE_ENDIAN).apply {
        put(streamId)
        put(codec)
        put(flags)
        put(0)
        putShort(width.toShort())
        putShort(height.toShort())
        putInt(frameSeq)
        put(data)
    }.array()

    fun decodeMediaFrame(payload: ByteArray): MediaFrame? {
        if (payload.size < 12) return null
        val buf = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        val streamId = buf.get()
        val codec = buf.get()
        val flags = buf.get()
        buf.get() // reserved
        val width = buf.short.toInt() and 0xFFFF
        val height = buf.short.toInt() and 0xFFFF
        val frameSeq = buf.int
        val data = ByteArray(payload.size - 12)
        buf.get(data)
        return MediaFrame(streamId, codec, flags, width, height, frameSeq, data)
    }

    /** Bidirectional File Share: FILE_META matching Windows WireCodec.EncodeFileMeta byte-for-byte */
    fun encodeFileMeta(
        transferId: Int,
        totalBytes: Long,
        chunkSize: Int,
        fileName: String,
        mimeType: String,
        sha256Hex: String = "",
        resumeOffset: Long = 0L,
        collisionPolicy: Byte = 0
    ): ByteArray {
        val nameBytes = fileName.toByteArray(StandardCharsets.UTF_8)
        val mimeBytes = mimeType.toByteArray(StandardCharsets.UTF_8)
        val shaBytes = sha256Hex.toByteArray(StandardCharsets.UTF_8)
        val hasExt = shaBytes.isNotEmpty() || resumeOffset > 0L || collisionPolicy != 0.toByte()
        val size = 4 + 8 + 4 + 2 + nameBytes.size + 2 + mimeBytes.size +
            if (hasExt) (2 + shaBytes.size + 8 + 1) else 0
        return ByteBuffer.allocate(size)
            .order(ByteOrder.LITTLE_ENDIAN)
            .apply {
                putInt(transferId)
                putLong(totalBytes)
                putInt(chunkSize)
                putShort(nameBytes.size.toShort())
                put(nameBytes)
                putShort(mimeBytes.size.toShort())
                put(mimeBytes)
                if (hasExt) {
                    putShort(shaBytes.size.toShort())
                    put(shaBytes)
                    putLong(resumeOffset)
                    put(collisionPolicy)
                }
            }.array()
    }

    fun decodeFileMeta(payload: ByteArray): FileMetaInfo? {
        if (payload.size < 20) return null
        val buf = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        val transferId = buf.int
        val totalBytes = buf.long
        val chunkSize = buf.int
        val nameLen = buf.short.toInt() and 0xFFFF
        if (buf.remaining() < nameLen + 2) return null
        val nameBytes = ByteArray(nameLen)
        buf.get(nameBytes)
        val mimeLen = buf.short.toInt() and 0xFFFF
        if (buf.remaining() < mimeLen) return null
        val mimeBytes = ByteArray(mimeLen)
        buf.get(mimeBytes)

        var sha256Hex = ""
        var resumeOffset = 0L
        var collisionPolicy: Byte = 0
        if (buf.remaining() >= 2) {
            val shaLen = buf.short.toInt() and 0xFFFF
            if (buf.remaining() >= shaLen + 9) {
                val shaBytes = ByteArray(shaLen)
                buf.get(shaBytes)
                sha256Hex = String(shaBytes, StandardCharsets.UTF_8)
                resumeOffset = buf.long
                collisionPolicy = buf.get()
            }
        }
        return FileMetaInfo(
            transferId = transferId,
            totalBytes = totalBytes,
            chunkSize = chunkSize,
            fileName = String(nameBytes, StandardCharsets.UTF_8),
            mimeType = String(mimeBytes, StandardCharsets.UTF_8),
            sha256Hex = sha256Hex,
            resumeOffset = resumeOffset,
            collisionPolicy = collisionPolicy
        )
    }

    fun encodeFileChunk(transferId: Int, chunkIndex: Int, data: ByteArray, count: Int = data.size): ByteArray =
        ByteBuffer.allocate(8 + count).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(transferId)
            putInt(chunkIndex)
            put(data, 0, count)
        }.array()

    fun decodeFileChunk(payload: ByteArray): FileChunkInfo? {
        if (payload.size < 8) return null
        val buf = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        val transferId = buf.int
        val chunkIndex = buf.int
        val data = ByteArray(payload.size - 8)
        buf.get(data)
        return FileChunkInfo(transferId, chunkIndex, data)
    }

    fun encodeFileAck(transferId: Int, status: Byte, receivedBytes: Long, sha256Hex: String = ""): ByteArray {
        val shaBytes = sha256Hex.toByteArray(StandardCharsets.UTF_8)
        val extra = if (shaBytes.isNotEmpty()) 2 + shaBytes.size else 0
        return ByteBuffer.allocate(13 + extra).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(transferId)
            put(status)
            putLong(receivedBytes)
            if (shaBytes.isNotEmpty()) {
                putShort(shaBytes.size.toShort())
                put(shaBytes)
            }
        }.array()
    }

    fun decodeFileAck(payload: ByteArray): FileAckInfo? {
        if (payload.size < 13) return null
        val buf = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        val transferId = buf.int
        val status = buf.get()
        val receivedBytes = buf.long
        var sha = ""
        if (buf.remaining() >= 2) {
            val shaLen = buf.short.toInt() and 0xFFFF
            if (buf.remaining() >= shaLen) {
                val b = ByteArray(shaLen)
                buf.get(b)
                sha = String(b, StandardCharsets.UTF_8)
            }
        }
        return FileAckInfo(transferId, status, receivedBytes, sha)
    }

    fun encodeFileControl(transferId: Int, op: Byte, offsetBytes: Long = 0L): ByteArray =
        ByteBuffer.allocate(13).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(transferId)
            put(op)
            putLong(offsetBytes)
        }.array()

    fun decodeFileControl(payload: ByteArray): FileControlInfo? {
        if (payload.size < 13) return null
        val buf = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        return FileControlInfo(transferId = buf.int, op = buf.get(), offsetBytes = buf.long)
    }

    /** Phase 7A: CLIPBOARD_IMAGE chunk header (10B) + PNG/JPEG slice */
    fun encodeClipboardImage(
        imageId: Int,
        chunkIndex: Int,
        totalChunks: Int,
        format: Byte,
        autoPaste: Boolean,
        data: ByteArray,
        offset: Int = 0,
        count: Int = data.size
    ): ByteArray = ByteBuffer.allocate(10 + count).order(ByteOrder.LITTLE_ENDIAN).apply {
        putInt(imageId)
        putShort(chunkIndex.toShort())
        putShort(totalChunks.toShort())
        put(format)
        put(if (autoPaste) 1 else 0)
        put(data, offset, count)
    }.array()

    fun decodeClipboardImage(payload: ByteArray): ClipboardImageChunk? {
        if (payload.size < 10) return null
        val buf = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        val imageId = buf.int
        val chunkIndex = buf.short.toInt() and 0xFFFF
        val totalChunks = buf.short.toInt() and 0xFFFF
        val format = buf.get()
        val autoPaste = buf.get().toInt() != 0
        val data = ByteArray(payload.size - 10)
        buf.get(data)
        return ClipboardImageChunk(imageId, chunkIndex, totalChunks, format, autoPaste, data)
    }

    /** Phase 7B: Battery heartbeat + Open URL + Quick PC Media/Lock + Clipboard Text Sync */
    fun encodePingBattery(clientTxUs: Int, batteryPercent: Int, isCharging: Boolean): ByteArray =
        ByteBuffer.allocate(6).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(clientTxUs)
            put(batteryPercent.coerceIn(0, 100).toByte())
            put(if (isCharging) 1 else 0)
        }.array()

    fun decodePingBattery(payload: ByteArray): PingBatteryInfo? {
        if (payload.size >= 6) {
            val buf = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
            val txUs = buf.int
            val pct = (buf.get().toInt() and 0xFF).coerceIn(0, 100)
            val charging = buf.get().toInt() != 0
            return PingBatteryInfo(txUs, pct, charging)
        }
        if (payload.size == 2) {
            val pct = (payload[0].toInt() and 0xFF).coerceIn(0, 100)
            val charging = payload[1].toInt() != 0
            return PingBatteryInfo(0, pct, charging)
        }
        return null
    }

    fun isValidHttpUrl(raw: String?): Boolean {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.length < 10 || trimmed.length > 2048) return false
        if (trimmed.toByteArray(StandardCharsets.UTF_8).size > 2048) return false
        for (ch in trimmed) {
            if (ch.code <= 0x20 || ch.code == 0x7F) return false
        }
        val uri = runCatching { java.net.URI(trimmed) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "http" && scheme != "https") return false
        return !uri.host.isNullOrBlank()
    }

    fun encodeOpenUrl(url: String): ByteArray {
        val utf8 = url.trim().toByteArray(StandardCharsets.UTF_8)
        require(utf8.size <= 2048) { "URL exceeds 2048 UTF-8 bytes" }
        return ByteBuffer.allocate(2 + utf8.size).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(utf8.size.toShort())
            put(utf8)
        }.array()
    }

    fun decodeOpenUrl(payload: ByteArray): String? {
        if (payload.size < 2) return null
        val buf = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        val len = buf.short.toInt() and 0xFFFF
        if (len == 0 || len > 2048 || payload.size != 2 + len) return null
        val bytes = ByteArray(len)
        buf.get(bytes)
        val candidate = String(bytes, StandardCharsets.UTF_8)
        return if (isValidHttpUrl(candidate)) candidate.trim() else null
    }

    fun encodeSystemAction(op: Byte): ByteArray = byteArrayOf(op)

    fun decodeSystemAction(payload: ByteArray): Byte? {
        if (payload.isEmpty()) return null
        val v = payload[0]
        return if (v in SystemActionOp.PLAY_PAUSE..SystemActionOp.LOCK_PC) v else null
    }

    fun encodeClipboardText(text: String): ByteArray {
        val raw = text.toByteArray(StandardCharsets.UTF_8)
        val len = minOf(raw.size, 60000)
        return ByteBuffer.allocate(2 + len).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(len.toShort())
            put(raw, 0, len)
        }.array()
    }

    fun decodeClipboardText(payload: ByteArray): String? {
        if (payload.size < 2) return null
        val buf = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        val len = buf.short.toInt() and 0xFFFF
        if (payload.size != 2 + len) return null
        val bytes = ByteArray(len)
        buf.get(bytes)
        return String(bytes, StandardCharsets.UTF_8)
    }

    /** Errata #2: 12-byte GCM nonce = salt(4) | direction(1) | zero(3) | seq(4 LE) */
    fun buildNonce(salt: ByteArray, direction: Byte, seq: Int, out12: ByteArray) {
        require(salt.size == 4 && out12.size == 12)
        System.arraycopy(salt, 0, out12, 0, 4)
        out12[4] = direction
        out12[5] = 0
        out12[6] = 0
        out12[7] = 0
        out12[8] = (seq and 0xFF).toByte()
        out12[9] = ((seq ushr 8) and 0xFF).toByte()
        out12[10] = ((seq ushr 16) and 0xFF).toByte()
        out12[11] = ((seq ushr 24) and 0xFF).toByte()
    }

    fun sealAesGcm(
        key16: ByteArray,
        salt4: ByteArray,
        direction: Byte,
        seq: Int,
        header16: ByteArray,
        plaintext: ByteArray
    ): ByteArray {
        val nonce = ByteArray(12)
        buildNonce(salt4, direction, seq, nonce)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key16, "AES"), GCMParameterSpec(ProtocolConst.GCM_TAG_BITS, nonce))
        cipher.updateAAD(header16)
        val ctAndTag = cipher.doFinal(plaintext)
        return ByteArray(header16.size + ctAndTag.size).also { out ->
            System.arraycopy(header16, 0, out, 0, header16.size)
            System.arraycopy(ctAndTag, 0, out, header16.size, ctAndTag.size)
        }
    }

    fun openAesGcm(
        key16: ByteArray,
        salt4: ByteArray,
        direction: Byte,
        wire: ByteArray
    ): OpenedFrame {
        require(wire.size >= ProtocolConst.HEADER_BYTES + ProtocolConst.GCM_TAG_BYTES)
        val header = readHeader(wire)
        require(header.magic == ProtocolConst.MAGIC && header.version == ProtocolConst.VERSION)
        val nonce = ByteArray(12)
        buildNonce(salt4, direction, header.seq, nonce)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key16, "AES"), GCMParameterSpec(ProtocolConst.GCM_TAG_BITS, nonce))
        cipher.updateAAD(wire, 0, ProtocolConst.HEADER_BYTES)
        val plaintext = cipher.doFinal(wire, ProtocolConst.HEADER_BYTES, wire.size - ProtocolConst.HEADER_BYTES)
        return OpenedFrame(header, plaintext)
    }
}

class ReplayWindow {
    private var initialized = false
    private var highest: Long = 0
    private var bitmap: Long = 0

    fun accept(seqUnsigned: Long): Boolean {
        if (!initialized) {
            initialized = true
            highest = seqUnsigned
            bitmap = 1L
            return true
        }
        if (seqUnsigned > highest) {
            val shift = seqUnsigned - highest
            bitmap = if (shift >= 64) 1L else (bitmap shl shift.toInt()) or 1L
            highest = seqUnsigned
            return true
        }
        val delta = highest - seqUnsigned
        if (delta >= 64) return false
        val mask = 1L shl delta.toInt()
        if ((bitmap and mask) != 0L) return false
        bitmap = bitmap or mask
        return true
    }
}

/** Errata #4: Wrap-safe signed 32-bit microsecond delta across ~71.58-minute rollover. */
object ClockSyncMath {
    fun diffUs(later: Int, earlier: Int): Int = later - earlier

    fun computeRttUs(t1: Int, t2: Int, t3: Int, t4: Int): Int {
        val total = diffUs(t4, t1)
        val remote = diffUs(t3, t2)
        return (total - remote).coerceAtLeast(0)
    }

    fun computeOffsetUs(t1: Int, t2: Int, t3: Int, t4: Int): Int {
        val leg1 = diffUs(t2, t1).toLong()
        val leg2 = diffUs(t3, t4).toLong()
        return ((leg1 + leg2) / 2L).toInt()
    }
}

class SpscRingBuffer(capacityPowerOfTwo: Int, val slotSize: Int) {
    private val mask = capacityPowerOfTwo - 1
    private val slots = Array(capacityPowerOfTwo) { ByteArray(slotSize) }
    private val lengths = IntArray(capacityPowerOfTwo)
    private val head = AtomicInteger(0)
    private val tail = AtomicInteger(0)

    fun offer(src: ByteArray, len: Int): Boolean {
        val t = tail.get()
        val next = (t + 1) and mask
        if (next == head.get()) return false
        System.arraycopy(src, 0, slots[t], 0, len)
        lengths[t] = len
        tail.lazySet(next)
        return true
    }

    fun poll(dst: ByteArray): Int {
        val h = head.get()
        if (h == tail.get()) return 0
        val len = lengths[h]
        System.arraycopy(slots[h], 0, dst, 0, len)
        head.lazySet((h + 1) and mask)
        return len
    }
}

enum class FailoverRoute { USB_TCP, WIFI_UDP, REMOTE_WSS, NONE }

data class ParsedLanPairing(
    val host: String,
    val port: Int,
    val fingerprintSha256: String,
    val pcName: String
)

data class ParsedRemotePairing(
    val relayUrl: String,
    val code: String,
    val fingerprintSha256: String,
    val pcName: String
)

object RemotePairingParser {
    fun isValidRelayWebSocketUrl(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return false
        val uri = runCatching { java.net.URI(trimmed) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        val host = uri.host?.lowercase() ?: return false
        if (scheme == "wss") return host.isNotBlank()
        if (scheme == "ws") {
            return host == "localhost" || host == "127.0.0.1" || host == "::1" || host == "10.0.2.2"
        }
        return false
    }

    private fun parseQueryMap(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isBlank()) continue
            val idx = pair.indexOf('=')
            val key = if (idx >= 0) pair.substring(0, idx) else pair
            val valRaw = if (idx >= 0) pair.substring(idx + 1) else ""
            val decodedKey = java.net.URLDecoder.decode(key, "UTF-8")
            val decodedVal = java.net.URLDecoder.decode(valRaw, "UTF-8")
            out[decodedKey] = decodedVal
        }
        return out
    }

    fun parseLanPairingUri(raw: String): ParsedLanPairing? {
        val uri = runCatching { java.net.URI(raw.trim()) }.getOrNull() ?: return null
        if (uri.scheme != "linkly" || uri.host != "pair") return null
        val q = parseQueryMap(uri.rawQuery)
        val host = q["host"]?.takeIf { it.isNotBlank() } ?: return null
        val port = q["port"]?.toIntOrNull() ?: 48200
        val fp = q["fp"]?.takeIf { it.length >= 32 } ?: return null
        val name = q["name"]?.takeIf { it.isNotBlank() } ?: "Windows PC"
        return ParsedLanPairing(host, port, fp, name)
    }

    fun parseRemotePairingUri(raw: String): ParsedRemotePairing? {
        val uri = runCatching { java.net.URI(raw.trim()) }.getOrNull() ?: return null
        if (uri.scheme != "linkly" || uri.host != "remote") return null
        val q = parseQueryMap(uri.rawQuery)
        val relay = q["relay"]?.trim().orEmpty()
        if (!isValidRelayWebSocketUrl(relay)) return null
        val code = q["code"]?.trim()?.uppercase()?.replace(Regex("[^A-Z0-9]"), "").orEmpty()
        if (code.length < 6) return null
        val fp = q["fp"]?.trim()?.lowercase().orEmpty()
        if (fp.length < 32) return null
        val name = q["name"]?.takeIf { it.isNotBlank() } ?: "Windows PC"
        return ParsedRemotePairing(relay, code, fp, name)
    }

    fun isRemoteCodeExpired(expiresAtMs: Long, nowMs: Long): Boolean =
        expiresAtMs <= 0L || nowMs >= expiresAtMs

    fun selectBestFailoverMode(
        usbReachable: Boolean,
        wifiReachable: Boolean,
        relayConfiguredAndTrusted: Boolean
    ): FailoverRoute = when {
        usbReachable -> FailoverRoute.USB_TCP
        wifiReachable -> FailoverRoute.WIFI_UDP
        relayConfiguredAndTrusted -> FailoverRoute.REMOTE_WSS
        else -> FailoverRoute.NONE
    }
}
