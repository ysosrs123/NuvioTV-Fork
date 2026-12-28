package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.network.AllowedStreamCertificates
import com.nuvio.tv.core.network.StreamCertificateException
import com.nuvio.tv.core.network.StreamTrust
import com.nuvio.tv.core.network.StreamTrustTestCertificates
import com.nuvio.tv.core.network.StreamTrustTestServer
import com.nuvio.tv.core.network.findStreamCertificateFault
import java.io.File
import java.io.IOException
import java.net.SocketException
import java.security.cert.CertificateException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackNetworkingSslVerificationTest {
    private val playback = PlayerPlaybackNetworking.playbackHttpClient
    private val repeat = PlayerPlaybackNetworking.repeatPlaybackHttpClient

    private fun assertChecks(client: OkHttpClient) {
        assertSame(StreamTrust.trustManager, client.x509TrustManager)
        assertSame(StreamTrust.verifier, client.hostnameVerifier)
        assertTrue(StreamTrust.connectionGuard in client.networkInterceptors)
    }

    @Test
    fun `both clients check the certificate, the name and connections kept from before`() {
        listOf(playback, repeat).forEach { client ->
            assertChecks(client)
            assertEquals(15_000, client.connectTimeoutMillis)
            assertEquals(15_000, client.readTimeoutMillis)
            assertTrue(client.retryOnConnectionFailure)
        }
    }

    @Test
    fun `clients made from playback's keep its checks`() {
        assertChecks(PlayerPlaybackNetworking.createHttpClient(mapOf("Referer" to "https://addon.example/")))
        assertChecks(PlayerPlaybackNetworking.createPlaybackStreamClient(emptyMap()))
        assertChecks(PlayerPlaybackNetworking.sharedFilmClientFor("https://films.example/film.mkv", emptyMap()))
        assertChecks(PlayerPlaybackNetworking.oneAttemptClient(seconds = 8))
        assertChecks(subtitleHttpClient)
        assertChecks(subtitleRepeatHttpClient)
    }

    @Test
    fun `the repeat starts afresh`() {
        assertNotSame(playback.sslSocketFactory, repeat.sslSocketFactory)
        assertNotSame(playback.connectionPool, repeat.connectionPool)
    }

    @Test
    fun `TLS 1_3 and 1_2 are offered`() {
        val protocols = SSLContext.getDefault().defaultSSLParameters.protocols.toList()
        assertTrue(protocols.containsAll(listOf("TLSv1.3", "TLSv1.2")))
    }

    @Test
    fun `a broken handshake is repeated once, and the repeat checks the certificate too`() {
        StreamTrustTestServer("self").use { server ->
            val chain = BrokenChain(server.port, SSLException("Connection reset", SocketException("Connection reset")))
            val error = assertThrows(IOException::class.java) { playback.interceptors.last().intercept(chain) }
            assertEquals(1, chain.attempts)
            assertTrue(generateSequence<Throwable>(error) { it.cause }.any { it is StreamCertificateException })
            assertEquals(1, server.connections.get())
            assertEquals(0, server.requests.get())
        }
    }

    @Test
    fun `a refused certificate is not repeated`() {
        StreamTrustTestServer("self").use { server ->
            val refused = SSLHandshakeException("x").apply { initCause(CertificateException("x")) }
            val chain = BrokenChain(server.port, refused)
            assertSame(refused, assertThrows(IOException::class.java) { playback.interceptors.last().intercept(chain) })
            assertEquals(0, server.connections.get())
        }
    }

    @Test
    fun `a film shared with another device is refused, repeated and allowed like the player's own`() {
        val certificates = AllowedStreamCertificates({ null }, { true }, Dispatchers.Unconfined)
        StreamTrust.attach(certificates, null)
        try {
            StreamTrustTestServer("self").use { server ->
                val url = "https://127.0.0.1:${server.port}/film.mkv"
                val client = PlayerPlaybackNetworking.sharedFilmClientFor(url, emptyMap())
                fun get() = client.newCall(Request.Builder().url(url).build()).execute().use { it.body?.string() }
                val refusal = findStreamCertificateFault(assertThrows(IOException::class.java) { get() })
                assertEquals("127.0.0.1", refusal?.facts?.site)
                assertEquals("a refusal is final", 1, server.connections.get())

                val chain = BrokenChain(server.port, SSLException("Connection reset"))
                assertThrows(IOException::class.java) { PlayerPlaybackNetworking.sharedFilmTlsRepeat.intercept(chain) }
                assertEquals("the repeat checks too", 0, server.requests.get())

                val answer = StreamTrustTestCertificates.answer(StreamTrustTestCertificates.self).copy(site = "127.0.0.1")
                runBlocking { certificates.allow(answer) }
                assertEquals("ok", get())
                assertEquals("ok", PlayerPlaybackNetworking.sharedFilmTlsRepeat.intercept(chain).use { it.body?.string() })
            }
        } finally {
            StreamTrust.attach(null, null)
        }
    }

    @Test
    fun `nothing that plays accepts every certificate`() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val acceptsAll = Regex("""fun checkServerTrusted\([^)]*\)[^\n]*(=\s*Unit|\{\s*\})""")
        val found = listOf("ui/screens/player", "core/player", "core/network").flatMap { folder ->
            File(root, "com/nuvio/tv/$folder").walkTopDown().filter { it.extension == "kt" && it.name != "ServerTrust.kt" }
                .filter { file -> file.readText().let { acceptsAll.containsMatchIn(it) || "uncheckedClientVerifier" in it } }
        }
        assertEquals(emptyList<File>(), found)
    }

    private class BrokenChain(port: Int, private val failure: IOException) : Interceptor.Chain {
        private val request = Request.Builder().url("https://127.0.0.1:$port/film.mkv").build()
        var attempts = 0

        override fun request(): Request = request
        override fun proceed(request: Request): Response {
            attempts++
            throw failure
        }
        override fun connection(): okhttp3.Connection? = null
        override fun call(): okhttp3.Call = error("Not needed")
        override fun connectTimeoutMillis(): Int = 15_000
        override fun readTimeoutMillis(): Int = 15_000
        override fun writeTimeoutMillis(): Int = 15_000
        override fun withConnectTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain = this
        override fun withReadTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain = this
        override fun withWriteTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain = this
    }
}
