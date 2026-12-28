package com.nuvio.tv.ui.screens.player

import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ConnectException
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketAddress
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

class Ipv6WatchTest {
    private val four = InetAddress.getByName("127.0.0.1")
    private val six = InetAddress.getByName("2001:db8::1")

    @Test
    fun countsAnIpv6ThatWasBegunAndLost() {
        val watch = Ipv6Watch()
        assertNull(watch.line())
        fun connection(vararg begins: Pair<InetAddress, Long>, stands: InetAddress) = watch.Connection().run {
            begins.forEach { (address, at) -> begins(address, at) }
            stands(stands)
        }
        connection(six to 1_000, stands = six)
        connection(six to 1_000, four to 1_250, stands = six)
        connection(four to 1_000, stands = four)
        assertEquals("ipv6 new_connections=3 begun=2 lost_at_once=0 lost_after_waiting=0", watch.line())
        connection(six to 2_000, four to 2_250, stands = four)
        connection(six to 3_000, four to 3_040, stands = four)
        connection(six to 4_000, four to 4_252, stands = four)
        assertEquals("ipv6 new_connections=6 begun=5 lost_at_once=1 lost_after_waiting=2 usual_wait=250ms", watch.line())
    }

    @Test
    fun aRedirectIsAConnectionOfItsOwn() {
        val watch = Ipv6Watch()
        watch.Connection().run {
            begins(six, 1_000); begins(four, 1_250); stands(four)
            begins(four, 1_400); stands(four)
        }
        assertEquals("ipv6 new_connections=2 begun=1 lost_at_once=0 lost_after_waiting=1 usual_wait=250ms", watch.line())
    }

    /** A network where nothing answers over IPv6, with the player's own listener. */
    @Test
    fun thePlayersConnectionsAreCountedWithoutAnyName() = MockWebServer().use { server ->
        server.start(four, 0)
        repeat(2) { server.enqueue(MockResponse().setBody("film").addHeader("Connection", "close")) }
        val before = numbers()
        val client = OkHttpClient.Builder()
            .dns(object : Dns { override fun lookup(hostname: String) = listOf(four, six) })
            .proxy(Proxy.NO_PROXY).socketFactory(NoIpv6).eventListenerFactory(PlaybackConnectionEvents).callTimeout(20, TimeUnit.SECONDS).build()
        repeat(2) { client.newCall(Request.Builder().url("http://films.example.test:${server.port}/film.mkv").build()).execute().use { it.body?.string() } }
        PlaybackConnectionEvents.clear()
        val line = PlaybackConnectionEvents.ipv6.line().orEmpty()
        assertEquals("two made, two begun, two lost, and a new film keeps the count", listOf(2, 2, 2), numbers().zip(before) { now, then -> now - then })
        assertTrue(line, Regex("[a-z0-9_]+( [a-z0-9_]+=\\d+(ms)?)+").matches(line))
    }

    private fun numbers(): List<Int> {
        val all = Regex("=(\\d+)").findAll(PlaybackConnectionEvents.ipv6.line().orEmpty()).map { it.groupValues[1].toInt() }.toList()
        return if (all.isEmpty()) listOf(0, 0, 0) else listOf(all[0], all[1], all[2] + all[3])
    }

    private object NoIpv6 : SocketFactory() {
        override fun createSocket(): Socket = object : Socket() {
            override fun connect(endpoint: SocketAddress?, timeout: Int) {
                if ((endpoint as InetSocketAddress).address is Inet6Address) throw ConnectException("no way there")
                super.connect(endpoint, timeout)
            }
        }
        override fun createSocket(host: String?, port: Int): Socket = error("not used")
        override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket = error("not used")
        override fun createSocket(host: InetAddress?, port: Int): Socket = error("not used")
        override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket = error("not used")
    }
}
