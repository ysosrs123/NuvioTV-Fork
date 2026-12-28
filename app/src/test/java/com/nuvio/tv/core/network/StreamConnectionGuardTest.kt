package com.nuvio.tv.core.network

import com.nuvio.tv.core.network.StreamTrustTestCertificates.answer
import com.nuvio.tv.core.network.StreamTrustTestCertificates.box
import com.nuvio.tv.core.network.StreamTrustTestCertificates.issuer
import com.nuvio.tv.core.network.StreamTrustTestCertificates.self
import io.mockk.mockk
import io.mockk.verify
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class StreamConnectionGuardTest {
    private val list = AllowedStreamCertificates({ null }, { true }, Dispatchers.Unconfined)
    private val proven = ProvenHosts()
    private val pool = ConnectionPool()
    private val trust = StreamTrustManager(box(issuer), issuers = { null }, isAllowed = list::allows, proven = proven)
    private val client = OkHttpClient.Builder()
        .sslSocketFactory(SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }.socketFactory, trust)
        .hostnameVerifier { _, _ -> true }
        .addNetworkInterceptor(StreamConnectionGuard(isAllowed = list::allows, wasForgotten = list::wasForgotten, check = trust::checkAgain))
        .connectionPool(pool)
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> = listOf(InetAddress.getByName("127.0.0.1"))
        })
        .callTimeout(20, TimeUnit.SECONDS)
        .build()

    @Before
    @After
    fun reset() {
        ServerTrust.update(emptyMap(), emptySet())
        pool.evictAll()
    }

    private fun open(server: StreamTrustTestServer, host: String): Response =
        client.newCall(Request.Builder().url("https://$host:${server.port}/film").build()).execute()

    @Test
    fun aConnectionInUseWhileItsCertificateWasForgottenTakesNoFurtherRequest() = runBlocking {
        list.onForgotten = pool::evictAll
        StreamTrustTestServer("self").use { server ->
            list.allow(answer(self))
            val playing = open(server, "self.stream.test")
            list.forget(answer(self))
            assertEquals("the connection in use stays open", 1, pool.connectionCount())
            assertEquals("ok", playing.use { it.body?.string() })
            assertEquals("and goes back to the pool", 1, pool.idleConnectionCount())

            val error = assertThrows(IOException::class.java) { open(server, "self.stream.test") }
            assertEquals(CertificateProblem.UNTRUSTED, findStreamCertificateFault(error)?.problem)
            assertEquals(1, server.requests.get())
            assertEquals("it was the old connection that was refused", 1, server.connections.get())

            list.allow(answer(self))
            assertEquals("ok", open(server, "self.stream.test").use { it.body?.string() })
            assertEquals("and it is never used again", 2, server.connections.get())
        }
    }

    @Test
    fun nothingIsLookedAtBeforeAnythingWasForgotten() {
        val chain = mockk<Interceptor.Chain>(relaxed = true)
        StreamConnectionGuard(
            anyForgotten = { false }, isAllowed = { _, _ -> error("asked") }, wasForgotten = { _, _ -> error("asked") }, check = { _, _ -> }
        ).intercept(chain)
        verify(exactly = 0) { chain.connection() }
        verify(exactly = 1) { chain.proceed(any()) }
    }

    @Test
    fun onlyAServerThatNeedsNoAnswerIsProven() = runBlocking {
        StreamTrustTestServer("good").use { server ->
            open(server, "good.stream.test").close()
            assertTrue("GOOD.stream.test" in proven)
            assertThrows(IOException::class.java) { open(server, "elsewhere.test") }
            assertFalse("elsewhere.test" in proven)
        }
        StreamTrustTestServer("self").use { server ->
            proven.prove("self.stream.test")
            assertThrows(IOException::class.java) { open(server, "self.stream.test") }
            assertFalse("a server that changed its certificate has to prove itself again", "self.stream.test" in proven)
            list.allow(answer(self))
            open(server, "self.stream.test").close()
            assertFalse("self.stream.test" in proven)
        }
    }

    @Test
    fun aServerLetThroughByTheAnswerIsKnownUntilThatIsTakenBack() = runBlocking {
        list.onForgotten = {
            pool.evictAll()
            proven.forgetAnswers()
        }
        StreamTrustTestServer("self").use { server ->
            assertThrows(IOException::class.java) { open(server, "self.stream.test") }
            assertFalse("a refused one isn't let through", proven.needsAnswer("self.stream.test"))
            list.allow(answer(self))
            open(server, "self.stream.test").close()
            assertTrue(proven.needsAnswer("SELF.stream.test"))
            list.forget(answer(self))
            assertFalse(proven.needsAnswer("self.stream.test"))
        }
        StreamTrustTestServer("good").use { server ->
            proven.letThrough("good.stream.test")
            open(server, "good.stream.test").close()
            assertFalse("a server that got a right certificate needs no answer", proven.needsAnswer("good.stream.test"))
            assertTrue("good.stream.test" in proven)
        }
    }
}
