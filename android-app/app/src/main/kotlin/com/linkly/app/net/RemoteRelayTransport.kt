package com.linkly.app.net

import android.os.Build
import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import javax.crypto.KeyAgreement

data class RemoteSessionEstablished(
    val pcId: String,
    val pcName: String,
    val fingerprintSha256: String,
    val deviceId: String,
    val deviceToken: String?,
    val aesKey: ByteArray,
    val salt: ByteArray,
    val screenWidth: Int,
    val screenHeight: Int
)

class RemoteRelayTransport(
    private val onStatusUpdate: (String) -> Unit,
    private val onBinaryFrame: (ByteArray) -> Unit,
    private val onSocketClosed: (String) -> Unit
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    @Volatile private var activeSocket: WebSocket? = null

    fun isOpen(): Boolean = activeSocket != null

    fun sendBinaryFrame(wire: ByteArray): Boolean {
        val ws = activeSocket ?: return false
        return ws.send(wire.toByteString(0, wire.size))
    }

    fun close() {
        val ws = activeSocket
        activeSocket = null
        runCatching { ws?.close(1000, "Session closed") }
    }

    fun connectWithPairingCode(
        relayUrl: String,
        code: String,
        expectedFingerprintSha256: String,
        deviceId: String,
        timeoutMs: Long = 60_000L
    ): RemoteSessionEstablished {
        close()
        val keyPair = generateEcdhKeyPair()
        val phonePubB64 = Base64.encodeToString(keyPair.public.encoded, Base64.NO_WRAP)
        val future = CompletableFuture<RemoteSessionEstablished>()
        val cleanCode = code.trim().uppercase().replace(Regex("[^A-Z0-9]"), "")
        val deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "Android Phone" }

        val req = Request.Builder().url(relayUrl.trim()).build()
        val ws = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                activeSocket = webSocket
                val payload = JSONObject().apply {
                    put("type", "pair_request")
                    put("code", cleanCode)
                    put("deviceId", deviceId)
                    put("deviceName", deviceName)
                    put("phoneEcdhPubB64", phonePubB64)
                    if (expectedFingerprintSha256.isNotBlank()) {
                        put("expectedFingerprintSha256", expectedFingerprintSha256.lowercase())
                    }
                }.toString()
                webSocket.send(payload)
                onStatusUpdate("Awaiting Windows PC Approve/Deny...")
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching {
                    val json = JSONObject(text)
                    when (json.optString("type")) {
                        "pair_pending" -> {
                            val pcName = json.optString("pcName", "Windows PC")
                            onStatusUpdate("Approve on $pcName...")
                        }
                        "pair_approved" -> {
                            val pcId = json.getString("pcId")
                            val pcName = json.optString("pcName", "Windows PC")
                            val fp = json.optString("fingerprintSha256", expectedFingerprintSha256).lowercase()
                            if (expectedFingerprintSha256.isNotBlank() &&
                                !fp.equals(expectedFingerprintSha256.trim(), ignoreCase = true)
                            ) {
                                throw SecurityException("PC certificate fingerprint mismatch")
                            }
                            val pcPubB64 = json.getString("pcEcdhPubB64")
                            val salt = Base64.decode(json.getString("saltB64"), Base64.DEFAULT)
                            val aesKey = deriveRelayAesKey(keyPair.private, pcPubB64, fp)
                            val issuedToken = json.optString("deviceToken", "").takeIf { it.isNotBlank() }
                            future.complete(
                                RemoteSessionEstablished(
                                    pcId = pcId,
                                    pcName = pcName,
                                    fingerprintSha256 = fp,
                                    deviceId = json.optString("deviceId", deviceId),
                                    deviceToken = issuedToken,
                                    aesKey = aesKey,
                                    salt = salt,
                                    screenWidth = json.optInt("screenWidth", 1920).coerceAtLeast(320),
                                    screenHeight = json.optInt("screenHeight", 1080).coerceAtLeast(240)
                                )
                            )
                        }
                        "pair_denied" -> {
                            future.completeExceptionally(IllegalStateException(json.optString("reason", "Denied on PC")))
                        }
                        "pair_error", "error" -> {
                            future.completeExceptionally(IllegalStateException(json.optString("error", "Relay pairing error")))
                        }
                        "revoked" -> {
                            onSocketClosed("Revoked by Windows PC")
                        }
                    }
                }.onFailure { err ->
                    if (!future.isDone) future.completeExceptionally(err)
                }
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                onBinaryFrame(bytes.toByteArray())
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (activeSocket === webSocket) activeSocket = null
                if (!future.isDone) future.completeExceptionally(t)
                else onSocketClosed("Relay link lost (${t.javaClass.simpleName})")
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (activeSocket === webSocket) activeSocket = null
                if (!future.isDone) future.completeExceptionally(IllegalStateException(reason.ifBlank { "Closed ($code)" }))
                else onSocketClosed("Relay closed ($reason)")
            }
        })

        return try {
            future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (ex: Exception) {
            runCatching { ws.close(1000, "Timeout or failed") }
            throw ex
        }
    }

    fun reconnectWithToken(
        relayUrl: String,
        pcId: String,
        deviceId: String,
        deviceToken: String,
        expectedFingerprintSha256: String,
        timeoutMs: Long = 10_000L
    ): RemoteSessionEstablished {
        close()
        val keyPair = generateEcdhKeyPair()
        val phonePubB64 = Base64.encodeToString(keyPair.public.encoded, Base64.NO_WRAP)
        val future = CompletableFuture<RemoteSessionEstablished>()

        val req = Request.Builder().url(relayUrl.trim()).build()
        val ws = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                activeSocket = webSocket
                val payload = JSONObject().apply {
                    put("type", "auth_connect")
                    put("role", "phone")
                    put("pcId", pcId)
                    put("deviceId", deviceId)
                    put("token", deviceToken)
                    put("phoneEcdhPubB64", phonePubB64)
                }.toString()
                webSocket.send(payload)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching {
                    val json = JSONObject(text)
                    when (json.optString("type")) {
                        "auth_ok" -> {
                            val pcName = json.optString("pcName", "Windows PC")
                            val fp = json.optString("fingerprintSha256", expectedFingerprintSha256).lowercase()
                            if (expectedFingerprintSha256.isNotBlank() &&
                                !fp.equals(expectedFingerprintSha256.trim(), ignoreCase = true)
                            ) {
                                throw SecurityException("PC certificate fingerprint mismatch")
                            }
                            val pcPubB64 = json.getString("pcEcdhPubB64")
                            val salt = Base64.decode(json.getString("saltB64"), Base64.DEFAULT)
                            val aesKey = deriveRelayAesKey(keyPair.private, pcPubB64, fp)
                            future.complete(
                                RemoteSessionEstablished(
                                    pcId = pcId,
                                    pcName = pcName,
                                    fingerprintSha256 = fp,
                                    deviceId = deviceId,
                                    deviceToken = deviceToken,
                                    aesKey = aesKey,
                                    salt = salt,
                                    screenWidth = json.optInt("screenWidth", 1920).coerceAtLeast(320),
                                    screenHeight = json.optInt("screenHeight", 1080).coerceAtLeast(240)
                                )
                            )
                        }
                        "auth_error", "error" -> {
                            future.completeExceptionally(IllegalStateException(json.optString("error", "Auth failed")))
                        }
                        "revoked" -> {
                            val err = IllegalStateException("Device token revoked by Windows PC")
                            if (!future.isDone) future.completeExceptionally(err)
                            onSocketClosed("Revoked by Windows PC")
                        }
                        "peer_status" -> {
                            if (!json.optBoolean("online", true)) {
                                onSocketClosed("PC went offline")
                            }
                        }
                    }
                }.onFailure { err ->
                    if (!future.isDone) future.completeExceptionally(err)
                }
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                onBinaryFrame(bytes.toByteArray())
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (activeSocket === webSocket) activeSocket = null
                if (!future.isDone) future.completeExceptionally(t)
                else onSocketClosed("Relay link lost (${t.javaClass.simpleName})")
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (activeSocket === webSocket) activeSocket = null
                if (!future.isDone) future.completeExceptionally(IllegalStateException(reason.ifBlank { "Closed ($code)" }))
                else onSocketClosed("Relay closed ($reason)")
            }
        })

        return try {
            future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (ex: Exception) {
            runCatching { ws.close(1000, "Reconnect timeout") }
            throw ex
        }
    }

    companion object {
        fun generateEcdhKeyPair(): KeyPair {
            val kpg = KeyPairGenerator.getInstance("EC")
            kpg.initialize(ECGenParameterSpec("secp256r1"))
            return kpg.generateKeyPair()
        }

        fun deriveRelayAesKey(privateKey: PrivateKey, pcSpkiB64: String, expectedFpHex: String): ByteArray {
            val pubBytes = Base64.decode(pcSpkiB64, Base64.DEFAULT)
            val kf = KeyFactory.getInstance("EC")
            val pcPub = kf.generatePublic(X509EncodedKeySpec(pubBytes))
            val ka = KeyAgreement.getInstance("ECDH")
            ka.init(privateKey)
            ka.doPhase(pcPub, true)
            val sharedSecret = ka.generateSecret()

            val contextBytes = ("linkly-e2e-v1" + expectedFpHex.trim().lowercase()).toByteArray(Charsets.UTF_8)
            val md = MessageDigest.getInstance("SHA-256")
            md.update(sharedSecret)
            md.update(contextBytes)
            return md.digest().copyOfRange(0, 16)
        }

        fun newDeviceId(): String = UUID.randomUUID().toString().replace("-", "")
    }
}
