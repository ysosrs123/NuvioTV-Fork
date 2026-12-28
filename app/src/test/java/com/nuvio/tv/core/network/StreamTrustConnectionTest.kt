package com.nuvio.tv.core.network

import com.nuvio.tv.core.network.StreamTrustTestCertificates.answer
import com.nuvio.tv.core.network.StreamTrustTestCertificates.issuer
import com.nuvio.tv.core.network.StreamTrustTestCertificates.self
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocketFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import java.io.IOException

class StreamTrustConnectionTest {
    private var saved: String? = null
    private val certificates = AllowedStreamCertificates({ saved }, { saved = it; true }, Dispatchers.IO)
    private val pool = ConnectionPool()
    private val loopback = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> = listOf(InetAddress.getByName("127.0.0.1"))
    }
    private val client = OkHttpClient.Builder()
        .withStreamTrust()
        .connectionPool(pool)
        .dns(loopback)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()

    @Before
    fun attach() {
        ServerTrust.update(emptyMap(), emptySet())
        StreamTrust.attach(certificates, StreamIssuersTest.issuers(issuer))
        StreamTrust.closeConnectionsOnForget(pool)
    }

    @After
    fun detach() {
        pool.evictAll()
        StreamTrust.attach(null, null)
    }

    private fun get(server: StreamTrustTestServer, host: String): String? =
        client.newCall(Request.Builder().url("https://$host:${server.port}/film?token=secret").build())
            .execute().use { it.body?.string() }

    private fun refusal(server: StreamTrustTestServer, host: String): StreamCertificateException? {
        val before = server.requests.get()
        val error = assertThrows(IOException::class.java) { get(server, host) }
        assertEquals("the request must not leave the box", before, server.requests.get())
        generateSequence<Throwable>(error) { it.cause }.forEach { assertFalse(it.message.orEmpty().contains(host)) }
        return findStreamCertificateFault(error)
    }

    @Test
    fun aGoodServerPlaysAndOnlyUnderItsOwnName() {
        StreamTrustTestServer("good").use { server ->
            assertEquals("ok", get(server, "good.stream.test"))
            assertEquals(CertificateProblem.NAME_MISMATCH, refusal(server, "elsewhere.stream.test")?.problem)
        }
    }

    @Test
    fun anAnswerCountsForTheCertificateUntilItIsForgotten() = runBlocking {
        StreamTrustTestServer("self").use { server ->
            assertEquals(CertificateProblem.UNTRUSTED, refusal(server, "self.stream.test")?.problem)

            certificates.allow(answer(self))
            assertEquals("ok", get(server, "self.stream.test"))
            assertEquals("ok", get(server, "second.stream.test"))
            assertEquals(2, pool.connectionCount())
            assertEquals("another provider with the same certificate", CertificateProblem.UNTRUSTED, refusal(server, "self.stream.example")?.problem)

            certificates.forget(answer(self))
            assertEquals(0, pool.connectionCount())
            assertEquals(CertificateProblem.UNTRUSTED, refusal(server, "self.stream.test")?.problem)
        }
    }

    @Test
    fun afterForgettingNoSavedTlsSessionIsLeft() = runBlocking {
        val used = mutableListOf<Int>()
        val factory = RenewableSocketFactory {
            val number = used.size
            used += 0
            object : SSLSocketFactory() {
                private val real = SSLSocketFactory.getDefault() as SSLSocketFactory
                override fun getDefaultCipherSuites(): Array<String> = real.defaultCipherSuites
                override fun getSupportedCipherSuites(): Array<String> = real.supportedCipherSuites
                override fun createSocket(s: Socket?, h: String?, p: Int, close: Boolean): Socket =
                    real.createSocket(s, h, p, close).also { used[number]++ }
                override fun createSocket(h: String?, p: Int): Socket = error("not used")
                override fun createSocket(h: String?, p: Int, l: InetAddress?, lp: Int): Socket = error("not used")
                override fun createSocket(h: InetAddress?, p: Int): Socket = error("not used")
                override fun createSocket(a: InetAddress?, p: Int, l: InetAddress?, lp: Int): Socket = error("not used")
            }
        }
        StreamTrustTestServer("self").use { server ->
            fun open() = factory.createSocket(Socket("127.0.0.1", server.port), "self.stream.test", server.port, true).close()
            open()
            factory.renew()
            open()
            assertEquals(listOf(1, 1), used)
        }

        val streams = StreamTrust.newSocketFactory() as RenewableSocketFactory
        val current = RenewableSocketFactory::class.java.getDeclaredField("current").apply { isAccessible = true }
        val before = current.get(streams)
        certificates.allow(answer(self))
        assertSame(before, current.get(streams))
        certificates.forget(answer(self))
        assertNotSame(before, current.get(streams))
    }

    @Test
    fun aSavedAnswerCountsOnlyOnceItHasBeenRead() = runBlocking {
        certificates.allow(answer(self))
        val afterRestart = AllowedStreamCertificates({ saved }, { true }, Dispatchers.IO)
        StreamTrust.attach(afterRestart, null)
        StreamTrustTestServer("self").use { server ->
            assertEquals(CertificateProblem.UNTRUSTED, refusal(server, "self.stream.test")?.problem)
            afterRestart.load()
            assertEquals("ok", get(server, "self.stream.test"))
        }
    }

    @Test
    fun withoutItsListsStreamTrustIsAsStrictAsTheBox() {
        StreamTrust.attach(null, null)
        StreamTrustTestServer("good").use { server ->
            assertEquals(CertificateProblem.UNTRUSTED, refusal(server, "good.stream.test")?.problem)
        }
        assertNull(StreamTrust.allowed)
    }
}
