package com.linkly.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import javax.crypto.AEADBadTagException

class ProtocolCodecTest {
    @Test
    fun errata1PayloadsMatchExactByteSizes() {
        val input = BinaryCodec.encodeInputBatch(
            listOf(
                InputRecord(1234L, 0.5f, 0.25f, 32768, 1500, -1200, 9000, 0x04, 0, 2, 0)
            )
        )
        assertEquals(1 + 32, input.size)
        assertEquals(4, BinaryCodec.encodeKey(0x04, true, 0x02).size)
        assertEquals(10, BinaryCodec.encodeMouse(12, -8, 1, 0, 1).size)
        val text = BinaryCodec.encodeText(2, "Hi")
        assertEquals(6, text.size)
    }

    @Test
    fun inputBatchEncodesFivePenSamplesExactly() {
        val records = (0 until 5).map { idx ->
            InputRecord(
                timeUs = 10_000L + idx * 4_000L,
                x = 0.2f + idx * 0.1f,
                y = 0.5f,
                pressure = 16000 + idx * 8000,
                tiltX = (1200 - idx * 200).toShort(),
                tiltY = (-600).toShort(),
                orientation = 4500,
                buttons = 0x05,
                distance = 0,
                action = if (idx == 0) 1 else if (idx == 4) 3 else 2,
                tool = 0
            )
        }
        val batch = BinaryCodec.encodeInputBatch(records)
        assertEquals(1 + 5 * 32, batch.size)
        assertEquals(5.toByte(), batch[0])
    }

    @Test
    fun utf8EmojiTextAndMouseWheelEncodeExactErrata1Frames() {
        val textFrame = BinaryCodec.encodeText(backspaces = 2, utf8Text = "Hi 🚀")
        // 4-byte header (bs u16 + byteLen u16) + "Hi " (3B) + "🚀" (4B) = 11 bytes
        assertEquals(11, textFrame.size)
        val mouseFrame = BinaryCodec.encodeMouse(dx = -15, dy = 24, wheelV = -2, wheelH = 1, buttons = 0x05)
        assertEquals(10, mouseFrame.size)
        assertEquals(0x05.toByte(), mouseFrame[8])
    }

    @Test
    fun clockSyncHandlesU32WrapAround() {
        val t1 = 0xFFFFFE00.toInt()
        val t4 = 0x00000200
        val t2 = t1 + 400 + 5000
        val t3 = t2 + 224

        assertEquals(800, ClockSyncMath.computeRttUs(t1, t2, t3, t4))
        assertEquals(5000, ClockSyncMath.computeOffsetUs(t1, t2, t3, t4))
    }

    @Test
    fun aesGcmRoundTripsPayloadWithHeaderAad() {
        val rng = SecureRandom()
        val key = ByteArray(16).also { rng.nextBytes(it) }
        val salt = ByteArray(4).also { rng.nextBytes(it) }
        val payload = BinaryCodec.encodeKey(0x04, true, 0x01)
        val header = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).apply {
            BinaryCodec.writeHeader(this, MessageType.KEY, 0x0001, 42, 1000, payload.size.toShort())
        }.array()

        val wire = BinaryCodec.sealAesGcm(key, salt, ProtocolConst.DIR_PHONE_TO_PC, 42, header, payload)
        val opened = BinaryCodec.openAesGcm(key, salt, ProtocolConst.DIR_PHONE_TO_PC, wire)
        assertEquals(42, opened.header.seq)
        assertArrayEquals(payload, opened.plaintext)
    }

    @Test(expected = AEADBadTagException::class)
    fun aesGcmRejectsTamperedHeaderAad() {
        val rng = SecureRandom()
        val key = ByteArray(16).also { rng.nextBytes(it) }
        val salt = ByteArray(4).also { rng.nextBytes(it) }
        val header = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).apply {
            BinaryCodec.writeHeader(this, MessageType.KEY, 0x0001, 1, 1000, 4)
        }.array()
        val payload = byteArrayOf(0x04, 0x00, 0x01, 0x02)

        val wire = BinaryCodec.sealAesGcm(key, salt, ProtocolConst.DIR_PHONE_TO_PC, 1, header, payload)
        wire[10] = (wire[10].toInt() xor 0x01).toByte()
        BinaryCodec.openAesGcm(key, salt, ProtocolConst.DIR_PHONE_TO_PC, wire)
    }

    @Test
    fun replayWindowRejectsDuplicatesAndStalePackets() {
        val win = ReplayWindow()
        assertTrue(win.accept(10))
        assertFalse(win.accept(10))
        assertTrue(win.accept(80))
        assertFalse(win.accept(10))
        assertTrue(win.accept(79))
    }

    @Test
    fun spscRingBufferPreservesFifoOrder() {
        val ring = SpscRingBuffer(capacityPowerOfTwo = 4, slotSize = 16)
        assertTrue(ring.offer(byteArrayOf(1, 2), 2))
        assertTrue(ring.offer(byteArrayOf(3, 4, 5), 3))
        assertTrue(ring.offer(byteArrayOf(6), 1))
        assertFalse(ring.offer(byteArrayOf(7), 1))

        val out = ByteArray(16)
        assertEquals(2, ring.poll(out))
        assertEquals(3, ring.poll(out))
    }

    @Test
    fun utf8EmojiTextAndMouseWheelEncodeExactLengths() {
        val emojiText = BinaryCodec.encodeText(1, "Hi🚀")
        // 2B backspaces + 2B byteLen + 2B ("Hi") + 4B (rocket emoji UTF-8) = 10B
        assertEquals(10, emojiText.size)

        val mouse = BinaryCodec.encodeMouse(120, -45, 2, -1, 0x05)
        assertEquals(10, mouse.size)
        assertEquals(0x05.toByte(), mouse[8])
    }

    @Test
    fun mediaFrameEnvelopeRoundTripsCleanly() {
        val sample = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02)
        val encoded = BinaryCodec.encodeMediaFrame(1, 0, 1, 1280, 720, 42, sample)
        assertEquals(12 + 4, encoded.size)
        val decoded = BinaryCodec.decodeMediaFrame(encoded)!!
        assertEquals(1280, decoded.width)
        assertEquals(720, decoded.height)
        assertEquals(42, decoded.frameSeq)
        assertArrayEquals(sample, decoded.data)
    }

    @Test
    fun fileTransferPacketsRoundTripCleanly() {
        val metaRaw = BinaryCodec.encodeFileMeta(42, 128_000L, ProtocolConst.FILE_CHUNK_SIZE, "notes.pdf", "application/pdf")
        val meta = BinaryCodec.decodeFileMeta(metaRaw)!!
        assertEquals(42, meta.transferId)
        assertEquals(128_000L, meta.totalBytes)
        assertEquals(ProtocolConst.FILE_CHUNK_SIZE, meta.chunkSize)
        assertEquals("notes.pdf", meta.fileName)
        assertEquals("application/pdf", meta.mimeType)

        val sample = byteArrayOf(1, 2, 3, 4, 5)
        val chunkRaw = BinaryCodec.encodeFileChunk(42, 3, sample, sample.size)
        val chunk = BinaryCodec.decodeFileChunk(chunkRaw)!!
        assertEquals(42, chunk.transferId)
        assertEquals(3, chunk.chunkIndex)
        assertArrayEquals(sample, chunk.data)

        val ackRaw = BinaryCodec.encodeFileAck(42, 1, 128_000L)
        val ack = BinaryCodec.decodeFileAck(ackRaw)!!
        assertEquals(42, ack.transferId)
        assertEquals(1.toByte(), ack.status)
        assertEquals(128_000L, ack.receivedBytes)
    }

    @Test
    fun textAckAndFileControlRoundTripCleanly() {
        val ackRaw = BinaryCodec.encodeTextAck(ackedSeq = 99, status = 0)
        val ack = BinaryCodec.decodeTextAck(ackRaw)!!
        assertEquals(99, ack.ackedSeq)
        assertEquals(0.toByte(), ack.status)

        val textRaw = BinaryCodec.encodeText(backspaces = 1, utf8Text = "Confirmed")
        val textDecoded = BinaryCodec.decodeText(textRaw)!!
        assertEquals(1, textDecoded.backspaces)
        assertEquals("Confirmed", textDecoded.utf8Text)

        val ctrlRaw = BinaryCodec.encodeFileControl(77, FileControlOp.PAUSE, 64_000L)
        val ctrl = BinaryCodec.decodeFileControl(ctrlRaw)!!
        assertEquals(77, ctrl.transferId)
        assertEquals(FileControlOp.PAUSE, ctrl.op)
        assertEquals(64_000L, ctrl.offsetBytes)
    }

    @Test
    fun extendedFileMetaWithSha256AndPingHeaderRoundTrip() {
        val sha = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
        val metaRaw = BinaryCodec.encodeFileMeta(
            transferId = 88,
            totalBytes = 256_000L,
            chunkSize = ProtocolConst.FILE_CHUNK_SIZE,
            fileName = "deck.pdf",
            mimeType = "application/pdf",
            sha256Hex = sha,
            resumeOffset = 128_000L,
            collisionPolicy = 1
        )
        val meta = BinaryCodec.decodeFileMeta(metaRaw)!!
        assertEquals(sha, meta.sha256Hex)
        assertEquals(128_000L, meta.resumeOffset)
        assertEquals(1.toByte(), meta.collisionPolicy)

        val pingHdr = ByteBuffer.allocate(ProtocolConst.HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN).apply {
            BinaryCodec.writeHeader(this, MessageType.PING, 0x0001, 12, 555_000, 0)
        }.array()
        val parsed = BinaryCodec.readHeader(pingHdr)
        assertEquals(MessageType.PING, parsed.type)
        assertEquals(12, parsed.seq)
    }

    @Test
    fun phase4RemoteUriValidationCodeExpiryAndFailoverOrderWork() {
        assertTrue(RemotePairingParser.isValidRelayWebSocketUrl("wss://linkly-relay.onrender.com"))
        assertTrue(RemotePairingParser.isValidRelayWebSocketUrl("ws://127.0.0.1:8080"))
        assertFalse(RemotePairingParser.isValidRelayWebSocketUrl("http://example.com"))
        assertFalse(RemotePairingParser.isValidRelayWebSocketUrl("ws://public-host.example.com"))

        val fp = "a".repeat(64)
        val uri = "linkly://remote?relay=wss%3A%2F%2Frelay.example.com&code=ab34cd56&fp=$fp&name=StudioPC"
        val parsed = RemotePairingParser.parseRemotePairingUri(uri)!!
        assertEquals("wss://relay.example.com", parsed.relayUrl)
        assertEquals("AB34CD56", parsed.code)
        assertEquals(fp, parsed.fingerprintSha256)
        assertEquals("StudioPC", parsed.pcName)

        assertFalse(RemotePairingParser.isRemoteCodeExpired(2000L, 1999L))
        assertTrue(RemotePairingParser.isRemoteCodeExpired(2000L, 2000L))

        assertEquals(FailoverRoute.USB_TCP, RemotePairingParser.selectBestFailoverMode(true, true, true))
        assertEquals(FailoverRoute.WIFI_UDP, RemotePairingParser.selectBestFailoverMode(false, true, true))
        assertEquals(FailoverRoute.REMOTE_WSS, RemotePairingParser.selectBestFailoverMode(false, false, true))
        assertEquals(FailoverRoute.NONE, RemotePairingParser.selectBestFailoverMode(false, false, false))
    }

    @Test
    fun clipboardImagePacketRoundTripsAndRejectsShortPayload() {
        val samplePng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val wire = BinaryCodec.encodeClipboardImage(
            imageId = 707,
            chunkIndex = 0,
            totalChunks = 2,
            format = 0,
            autoPaste = true,
            data = samplePng
        )
        assertEquals(MessageType.CLIPBOARD_IMAGE, 16.toByte())
        assertEquals(10 + samplePng.size, wire.size)
        val decoded = BinaryCodec.decodeClipboardImage(wire)!!
        assertEquals(707, decoded.imageId)
        assertEquals(0, decoded.chunkIndex)
        assertEquals(2, decoded.totalChunks)
        assertEquals(0.toByte(), decoded.format)
        assertTrue(decoded.autoPaste)
        assertArrayEquals(samplePng, decoded.data)
        assertEquals(null, BinaryCodec.decodeClipboardImage(byteArrayOf(1, 2, 3)))
    }

    @Test
    fun phase7BEcosystemPayloadsRoundTripAndValidateUrls() {
        val ping = BinaryCodec.encodePingBattery(42_000, 84, true)
        assertEquals(6, ping.size)
        val decodedPing = BinaryCodec.decodePingBattery(ping)!!
        assertEquals(84, decodedPing.batteryPercent)
        assertTrue(decodedPing.isCharging)

        assertTrue(BinaryCodec.isValidHttpUrl("https://github.com/linkly"))
        assertFalse(BinaryCodec.isValidHttpUrl("file:///C:/Windows/System32/cmd.exe"))
        assertFalse(BinaryCodec.isValidHttpUrl("javascript:alert(1)"))

        val urlWire = BinaryCodec.encodeOpenUrl("https://example.com/guide")
        assertEquals("https://example.com/guide", BinaryCodec.decodeOpenUrl(urlWire))
        assertEquals(null, BinaryCodec.decodeOpenUrl(BinaryCodec.encodeOpenUrl("file:///etc/passwd")))

        val actWire = BinaryCodec.encodeSystemAction(SystemActionOp.LOCK_PC)
        assertEquals(1, actWire.size)
        assertEquals(SystemActionOp.LOCK_PC, BinaryCodec.decodeSystemAction(actWire))

        val clipWire = BinaryCodec.encodeClipboardText("Sync 🚀")
        assertEquals("Sync 🚀", BinaryCodec.decodeClipboardText(clipWire))
    }
}
