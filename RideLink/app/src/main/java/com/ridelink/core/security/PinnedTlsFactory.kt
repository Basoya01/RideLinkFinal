package com.ridelink.core.security

import android.net.Network
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

object PinnedTlsFactory {

    private val strictTls13 = arrayOf("TLSv1.3")

    fun connectPinnedClient(
        identity: KeystoreIdentityManager,
        host: String,
        port: Int,
        expectedServerFingerprintSha256: String,
        connectTimeoutMs: Int = 5_000,
        handshakeTimeoutMs: Int = 6_000,
        readTimeoutMs: Int = 0,
        tcpNoDelay: Boolean = true,
        sendBufferSize: Int = 128 * 1024,
        network: Network? = null
    ): SSLSocket {
        val normalizedExpected = expectedServerFingerprintSha256.lowercase()
        val pinnedTrustManager = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                throw CertificateException("Client trust check not supported on client TrustManager")
            }

            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                val leaf = chain?.firstOrNull()
                    ?: throw CertificateException("Server presented empty certificate chain")
                leaf.checkValidity()
                val actualFp = KeystoreIdentityManager.sha256Hex(leaf.encoded)
                if (!constantTimeEquals(actualFp, normalizedExpected)) {
                    throw CertificateException("Viewer certificate fingerprint mismatch (possible MITM)")
                }
            }

            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }

        val sslContext = SSLContext.getInstance("TLSv1.3").apply {
            init(arrayOf(identity.createKeyManager()), arrayOf<TrustManager>(pinnedTrustManager), SecureRandom())
        }

        var rawSocket: Socket? = null
        var sslSocket: SSLSocket? = null
        try {
            val socket = if (network != null) {
                val boundRaw = network.socketFactory.createSocket()
                rawSocket = boundRaw
                boundRaw.tcpNoDelay = tcpNoDelay
                boundRaw.sendBufferSize = sendBufferSize
                boundRaw.connect(InetSocketAddress(host, port), connectTimeoutMs)
                (sslContext.socketFactory.createSocket(boundRaw, host, port, true) as SSLSocket)
            } else {
                (sslContext.socketFactory.createSocket() as SSLSocket).also { s ->
                    s.tcpNoDelay = tcpNoDelay
                    s.sendBufferSize = sendBufferSize
                    s.connect(InetSocketAddress(host, port), connectTimeoutMs)
                }
            }
            sslSocket = socket
            socket.enabledProtocols = strictTls13
            socket.soTimeout = handshakeTimeoutMs
            socket.startHandshake()
            socket.soTimeout = readTimeoutMs
            return socket
        } catch (err: Exception) {
            runCatching { sslSocket?.close() }
            runCatching { rawSocket?.close() }
            throw err
        }
    }

    fun createMutualAuthServerSocket(
        identity: KeystoreIdentityManager,
        port: Int = 0,
        clientCertValidator: (clientFingerprintSha256: String) -> Boolean
    ): SSLServerSocket {
        val clientTrustManager = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                val leaf = chain?.firstOrNull()
                    ?: throw CertificateException("Client presented no certificate")
                leaf.checkValidity()
                val fp = KeystoreIdentityManager.sha256Hex(leaf.encoded)
                if (!clientCertValidator(fp)) {
                    throw CertificateException("Unauthorized client certificate rejected")
                }
            }

            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                throw CertificateException("Server trust check not supported on server TrustManager")
            }

            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }

        val sslContext = SSLContext.getInstance("TLSv1.3").apply {
            init(arrayOf(identity.createKeyManager()), arrayOf<TrustManager>(clientTrustManager), SecureRandom())
        }

        val server = sslContext.serverSocketFactory.createServerSocket() as SSLServerSocket
        server.reuseAddress = true
        server.enabledProtocols = strictTls13
        server.needClientAuth = true
        server.bind(InetSocketAddress(port))
        return server
    }

    fun extractPeerFingerprintSha256(socket: SSLSocket): String {
        val leaf = socket.session.peerCertificates.firstOrNull() as? X509Certificate
            ?: throw CertificateException("No peer X.509 certificate in TLS session")
        return KeystoreIdentityManager.sha256Hex(leaf.encoded)
    }

    internal fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var diff = 0
        for (i in a.indices) {
            diff = diff or (a[i].code xor b[i].code)
        }
        return diff == 0
    }
}
