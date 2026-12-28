package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.network.AllowedStreamCertificates
import com.nuvio.tv.core.network.CertificateProblem
import com.nuvio.tv.core.network.ServerTrust
import com.nuvio.tv.core.network.StreamIssuersTest
import com.nuvio.tv.core.network.StreamTrust
import com.nuvio.tv.core.network.StreamTrustTestCertificates
import com.nuvio.tv.core.network.StreamTrustTestServer
import com.nuvio.tv.core.network.withStreamTrust
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CertificateSecondLookTest {
    private val certificates = AllowedStreamCertificates({ null }, { true }, Dispatchers.IO)
    private val client = OkHttpClient.Builder()
        .withStreamTrust(StreamTrust.newSocketFactory())
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> = listOf(InetAddress.getByName("127.0.0.1"))
        })
        .callTimeout(20, TimeUnit.SECONDS)
        .build()

    @Before
    fun attach() {
        ServerTrust.update(emptyMap(), emptySet())
        StreamTrust.attach(certificates, StreamIssuersTest.issuers(StreamTrustTestCertificates.issuer))
    }

    @After
    fun detach() {
        client.connectionPool.evictAll()
        StreamTrust.attach(null, null)
    }

    private fun ask(port: Int, host: String) =
        CertificateSecondLook.ask(Request.Builder().url("https://$host:$port/film.mkv").build(), client)

    @Test
    fun aCertificateArcRefusesTooIsTheReason() {
        StreamTrustTestServer("self").use { server ->
            val answer = ask(server.port, "self.stream.test")
            assertEquals(CertificateProblem.UNTRUSTED, (answer as OwnCertificateAnswer.Refused).fault.problem)
            assertEquals(0, server.requests.get())
        }
    }

    @Test
    fun aServerThatIsRightOnlyBecauseTheViewerSaidSoIsToldApart() {
        runBlocking { certificates.allow(StreamTrustTestCertificates.answer(StreamTrustTestCertificates.self)) }
        StreamTrustTestServer("self").use { server ->
            assertSame(OwnCertificateAnswer.AllowedByViewer, ask(server.port, "self.stream.test"))
        }
    }

    @Test
    fun aGoodServerAndALostConnectionAreNotAboutTheCertificate() {
        StreamTrustTestServer("good").use { server ->
            assertSame(OwnCertificateAnswer.NotTheReason, ask(server.port, "good.stream.test"))
        }
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { hangsUp ->
            thread(isDaemon = true) { while (!hangsUp.isClosed) runCatching { hangsUp.accept().close() } }
            assertSame(OwnCertificateAnswer.NotTheReason, ask(hangsUp.localPort, "good.stream.test"))
        }
    }

    @Test
    fun onlyAFailedSecureConnectionGetsASecondLook() {
        listOf(
            "[ffmpeg] tls: mbedtls_ssl_handshake returned -0x2700", "[ffmpeg] tls: Certificate verification failed", "TLS handshake failed"
        ).forEach { assertTrue(it, CertificateSecondLook.isSecureConnectionFailure(it)) }
        listOf(null, "", "[ffmpeg] http: HTTP error 404 Not Found", "[ffmpeg] tcp: Connection refused")
            .forEach { assertFalse(it.orEmpty(), CertificateSecondLook.isSecureConnectionFailure(it)) }
    }
}
