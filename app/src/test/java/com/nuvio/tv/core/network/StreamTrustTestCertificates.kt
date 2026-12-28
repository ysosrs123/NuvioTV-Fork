package com.nuvio.tv.core.network

import java.io.ByteArrayInputStream
import java.net.InetAddress
import java.net.Socket
import java.security.KeyFactory
import java.security.KeyStore
import java.security.cert.CertPathBuilderException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import java.util.Properties
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread

internal object StreamTrustTestCertificates {
    const val AUTH_TYPE = "ECDHE_ECDSA"

    private val values = Properties().apply {
        requireNotNull(StreamTrustTestCertificates::class.java.getResourceAsStream("/stream-trust-test.properties")).use(::load)
    }

    val issuer = certificate("issuer")
    val good = certificate("good")
    val expired = certificate("expired")
    val self = certificate("self")
    val other = certificate("other")
    val expiredSelf = certificate("expiredSelf")
    val middle = certificate("middle")
    val underOldMiddle = certificate("underOldMiddle")
    val expiredUnderOldMiddle = certificate("expiredUnderOldMiddle")

    private fun bytes(name: String): ByteArray = Base64.getDecoder().decode(values.getProperty(name))

    private fun certificate(name: String): X509Certificate = CertificateFactory.getInstance("X.509")
        .generateCertificate(ByteArrayInputStream(bytes("$name.certificate"))) as X509Certificate

    fun serverContext(name: String): SSLContext {
        val password = CharArray(0)
        val key = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(bytes("$name.key")))
        val store = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setKeyEntry("server", key, password, arrayOf(certificate(name)))
        }
        val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, password) }
        return SSLContext.getInstance("TLS").apply { init(keys.keyManagers, null, null) }
    }

    /** A box whose own list holds only [trusted]. The checks are real, the refusals worded as Android words them. */
    fun box(vararg trusted: X509Certificate, blocked: X509Certificate? = null): ServerTrust.PinningTrustManager {
        val real = trusted.takeIf { it.isNotEmpty() }?.let { issuers ->
            val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
            issuers.forEachIndexed { index, certificate -> store.setCertificateEntry("$index", certificate) }
            TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(store) }
                .trustManagers.filterIsInstance<X509TrustManager>().first()
        }
        val platform = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
                if (blocked in chain) throw CertificateException("Certificate blocklisted by public key: $blocked")
                try {
                    (real ?: throw noAnchor()).checkServerTrusted(chain, AUTH_TYPE)
                } catch (error: CertificateException) {
                    throw if (error.cause is CertPathBuilderException) noAnchor() else error
                }
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = real?.acceptedIssuers ?: emptyArray()

            private fun noAnchor() =
                CertificateException(CertPathValidatorException("Trust anchor for certification path not found.", null, null, -1))
        }
        return ServerTrust.trustManager(platform, hostChain = { manager, chain, authType, _ ->
            manager.checkServerTrusted(chain, authType)
            chain.toList()
        }) as ServerTrust.PinningTrustManager
    }

    fun answer(certificate: X509Certificate, at: Long = 1L) = AllowedStreamCertificate(
        fingerprint = sha256Fingerprint(certificate),
        label = "My provider",
        site = "stream.test",
        problem = CertificateProblem.UNTRUSTED,
        allowedAtMs = at,
        validUntilMs = certificate.notAfter.time
    )
}

/** Answers every request on 127.0.0.1 and counts what really reached it. */
internal class StreamTrustTestServer(certificate: String) : AutoCloseable {
    private val socket = StreamTrustTestCertificates.serverContext(certificate).serverSocketFactory
        .createServerSocket(0, 16, InetAddress.getByName("127.0.0.1")) as SSLServerSocket
    val port: Int = socket.localPort
    val requests = AtomicInteger()
    val connections = AtomicInteger()

    init {
        thread(isDaemon = true) {
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                connections.incrementAndGet()
                thread(isDaemon = true) { runCatching { serve(client) } }
            }
        }
    }

    private fun serve(client: Socket) = client.use {
        val input = it.getInputStream().bufferedReader()
        while (true) {
            var line = input.readLine() ?: return
            requests.incrementAndGet()
            while (line.isNotEmpty()) line = input.readLine() ?: return
            it.getOutputStream().apply {
                write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok".toByteArray())
                flush()
            }
        }
    }

    override fun close() = socket.close()
}
