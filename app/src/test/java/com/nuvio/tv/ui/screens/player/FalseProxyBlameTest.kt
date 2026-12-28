package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.network.ArcProxy
import com.nuvio.tv.core.network.ProxyFailures
import com.nuvio.tv.core.network.ProxyKind
import com.nuvio.tv.core.network.ProxyProblem
import com.nuvio.tv.core.network.ProxySettings
import com.nuvio.tv.core.network.withStreamProxy
import okhttp3.Call
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory
import kotlin.concurrent.thread

/** A proxy that is fine must not be called unreachable because a connection to it was given up. */
class FalseProxyBlameTest {
    private val fine = InetAddress.getByName("127.0.0.1")
    private val hangs = InetAddress.getByName("127.0.0.2")
    private val dead = InetAddress.getByName("127.0.0.3")
    private val proxy = MockWebServer()
    private val connecting = CountDownLatch(1)

    /** [hangs] never answers and waits until somebody closes the socket, [dead] turns it down. */
    private inner class MadeUpSocket : Socket() {
        private val shut = CountDownLatch(1)
        override fun connect(endpoint: SocketAddress, timeout: Int) {
            when ((endpoint as InetSocketAddress).address) {
                hangs -> {
                    connecting.countDown()
                    throw if (shut.await(10, TimeUnit.SECONDS)) SocketException("Socket closed") else SocketTimeoutException("connect timed out")
                }
                dead -> throw ConnectException("Connection refused")
                else -> super.connect(endpoint, timeout)
            }
        }
        override fun close() { shut.countDown(); super.close() }
    }

    private val sockets = object : SocketFactory() {
        override fun createSocket(): Socket = MadeUpSocket()
        override fun createSocket(host: String?, port: Int) = throw UnsupportedOperationException()
        override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int) = throw UnsupportedOperationException()
        override fun createSocket(host: InetAddress?, port: Int) = throw UnsupportedOperationException()
        override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int) = throw UnsupportedOperationException()
    }

    @Before
    fun start() {
        proxy.start(fine, 0)
        ArcProxy.set(ProxySettings(true, ProxyKind.HTTP, "proxy.example.test", proxy.port), newPassword = "")
    }

    @After
    fun stop() {
        ArcProxy.set(ProxySettings(), newPassword = "")
        proxy.shutdown()
    }

    private fun film(vararg proxyAddresses: InetAddress): Call = OkHttpClient.Builder().withStreamProxy().socketFactory(sockets)
        .dns(object : Dns { override fun lookup(hostname: String) = proxyAddresses.toList() })
        .eventListenerFactory(PlaybackConnectionEvents).callTimeout(20, TimeUnit.SECONDS).build()
        .newCall(Request.Builder().url("http://films.example.test/film.mkv").build())

    @Test
    fun stoppingAFilmWhileTheProxyIsConnectedBlamesNobody() {
        val call = film(hangs)
        val ended = CountDownLatch(1)
        thread(isDaemon = true) { runCatching { call.execute().close() }; ended.countDown() }
        assertTrue(connecting.await(10, TimeUnit.SECONDS))
        call.cancel()
        assertTrue(ended.await(10, TimeUnit.SECONDS))
        assertNull(ArcProxy.problemSince(0))
    }

    @Test
    fun theSlowerOfTwoAddressesIsNotAFault() {
        proxy.enqueue(MockResponse().setBody("film"))
        assertEquals("film", film(hangs, fine).execute().use { it.body!!.string() })
        // The slower one is closed on a thread of its own.
        repeat(20) { Thread.sleep(25); assertNull(ArcProxy.problemSince(0)) }
    }

    @Test
    fun aDeadAddressIsForgottenOnceTheOtherAnswers() {
        proxy.enqueue(MockResponse().setBody("film"))
        assertEquals("film", film(dead, fine).execute().use { it.body!!.string() })
        assertNull(ArcProxy.problemSince(0))
    }

    @Test
    fun aProxyThatIsReallyNotThereIsStillNamed() {
        assertThrows(IOException::class.java) { film(dead).execute() }
        assertEquals(ProxyProblem.UNREACHABLE, ArcProxy.problemSince(0))
        for (error in listOf(SocketException("Connection refused"), SocketTimeoutException("connect timed out"), SocketException("Connection reset"), IOException("SOCKS : authentication failed")))
            assertFalse("$error", ProxyFailures.endedOnPurpose(error))
    }
}
