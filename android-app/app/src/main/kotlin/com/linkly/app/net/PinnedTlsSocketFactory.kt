package com.linkly.app.net

import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/**
 * Errata #3: Require TLS 1.2+ (Windows 10 compatible) and pin exact leaf certificate SHA-256.
 * Passing null expectedLeafSha256Hex is permitted ONLY for local USB adb reverse loopback (127.0.0.1).
 */
class PinnedTlsSocketFactory(expectedLeafSha256Hex: String?) {
    private val expectedHex = expectedLeafSha256Hex?.replace(":", "")?.lowercase()

    fun connect(host: String, port: Int, timeoutMs: Int = 5_000): SSLSocket {
        if (expectedHex == null && host != "127.0.0.1") {
            throw SecurityException("Non-loopback TLS connections require an exact SHA-256 leaf pin.")
        }

        val trustManager = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                val leaf = chain.firstOrNull()
                    ?: throw CertificateException("Empty server certificate chain")
                val digest = MessageDigest.getInstance("SHA-256").digest(leaf.encoded)
                val actualHex = digest.joinToString("") { "%02x".format(it) }
                if (expectedHex != null && actualHex != expectedHex) {
                    throw CertificateException("TLS leaf SHA-256 pin mismatch")
                }
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }

        val sslContext = SSLContext.getInstance("TLS")
        sslContext.init(null, arrayOf(trustManager), SecureRandom())
        val socket = sslContext.socketFactory.createSocket(host, port) as SSLSocket
        socket.soTimeout = timeoutMs
        socket.enabledProtocols = socket.supportedProtocols.filter {
            it == "TLSv1.2" || it == "TLSv1.3"
        }.toTypedArray()
        socket.tcpNoDelay = true
        socket.startHandshake()
        return socket
    }
}
