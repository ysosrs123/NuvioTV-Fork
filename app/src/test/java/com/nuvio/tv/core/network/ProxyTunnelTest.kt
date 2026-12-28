package com.nuvio.tv.core.network

import com.nuvio.tv.ui.screens.player.PlaybackEndpoint
import com.nuvio.tv.ui.screens.player.goesThroughProxy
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
import java.io.InputStream
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.security.KeyStore
import java.util.Base64
import java.util.Collections
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread

/** Hosts Java can't read, with a real client, a proxy that counts and a server that counts. Every name is made up. */
class ProxyTunnelTest {
    private val here = InetAddress.getByName("127.0.0.1")
    private val server = MockWebServer()
    private val looked: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val proxy = MadeUpProxy()

    /** Takes both kinds of requests an HTTP proxy gets, and SOCKS5. Every host leads to this computer. */
    private inner class MadeUpProxy {
        val asked: MutableList<String> = Collections.synchronizedList(mutableListOf())
        @Volatile var signIn: String? = null
        @Volatile var refuses = false
        @Volatile var silent = false
        @Volatile var slowMs = 0L
        private val door = ServerSocket(0, 20, here)
        val port = door.localPort

        init {
            thread(isDaemon = true) {
                while (true) {
                    val from = runCatching { door.accept() }.getOrNull() ?: break
                    thread(isDaemon = true) { runCatching { from.use(::serve) } }
                }
            }
        }

        fun close() = door.close()

        private fun serve(from: Socket) {
            val input = from.getInputStream()
            val first = input.read()
            if (first == 5) socks(from, input) else http(from, input, first)
        }

        private fun http(from: Socket, input: InputStream, first: Int) {
            val head = StringBuilder().append(first.toChar())
            while (!head.endsWith("\r\n\r\n")) head.append(input.read().toChar())
            val (method, target) = head.lines().first().split(' ')
            if (method != "CONNECT") {
                val url = URI(target)
                asked += "GET ${url.host}"
                val to = Socket(here, url.port)
                to.getOutputStream().write(head.toString().replaceFirst(target, url.path).toByteArray())
                return join(from, to)
            }
            asked += "CONNECT ${target.substringBeforeLast(':')}"
            if (silent) { input.read(); return }
            Thread.sleep(slowMs)
            val expected = signIn
            val said = when {
                refuses -> "403 Forbidden"
                expected != null && expected !in head -> "407 Proxy Authentication Required"
                else -> "200 Connection established"
            }
            from.getOutputStream().write("HTTP/1.1 $said\r\nVia: made up\r\n\r\n".toByteArray())
            if (said.startsWith("200")) join(from, Socket(here, target.substringAfterLast(':').toInt()))
        }

        private fun socks(from: Socket, input: InputStream) {
            val out = from.getOutputStream()
            fun text() = String(ByteArray(input.read()) { input.read().toByte() })
            val ways = List(input.read()) { input.read() }
            if (signIn == null) out.write(byteArrayOf(5, 0)) else {
                if (2 !in ways) return out.write(byteArrayOf(5, -1))
                out.write(byteArrayOf(5, 2))
                input.read()
                val right = "${text()}:${text()}" == signIn
                out.write(byteArrayOf(1, if (right) 0 else 1))
                if (!right) return
            }
            repeat(4) { input.read() }
            val host = text()
            val port = input.read() * 256 + input.read()
            asked += "SOCKS $host"
            out.write(byteArrayOf(5, if (refuses) 2 else 0, 0, 1, 0, 0, 0, 0, 0, 0))
            if (!refuses) join(from, Socket(here, port))
        }

        private fun join(from: Socket, to: Socket) = to.use {
            val back = thread(isDaemon = true) {
                runCatching { to.getInputStream().copyTo(from.getOutputStream()) }
                runCatching { from.close() }
            }
            runCatching { from.getInputStream().copyTo(to.getOutputStream()) }
            runCatching { to.shutdownOutput() }
            back.join(5_000)
        }
    }

    private val client by lazy {
        val usual = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                looked += hostname
                return listOf(here)
            }
        }
        OkHttpClient.Builder().socketFactory(PlaybackSocketFactory).withStreamProxy().dns(ArcProxy.dnsOver(usual))
            .callTimeout(20, TimeUnit.SECONDS).build()
    }

    /** For https: a certificate made for this test, good for *.example.test until 2126. It opens nothing. */
    private val madeUp by lazy {
        KeyStore.getInstance("PKCS12").apply { load(Base64.getDecoder().decode(MADE_UP_CERTIFICATE).inputStream(), "made-up".toCharArray()) }
    }

    private fun serverKeepsItsCertificate() {
        val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(madeUp, "made-up".toCharArray()) }
        server.useHttps(SSLContext.getInstance("TLS").apply { init(keys.keyManagers, null, null) }.socketFactory, false)
    }

    private fun clientThatTrustsIt(): OkHttpClient {
        val known = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null); setCertificateEntry("made-up", madeUp.getCertificate("s")) }
        val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(known) }.trustManagers.filterIsInstance<X509TrustManager>().single()
        return client.newBuilder().sslSocketFactory(SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }.socketFactory, trust).build()
    }

    @Before
    fun start() = server.start(here, 0)

    @After
    fun stop() {
        ArcProxy.set(ProxySettings(), newPassword = "")
        proxy.close()
        server.shutdown()
    }

    private fun on(kind: ProxyKind, name: String = "", word: String = "", port: Int = proxy.port) {
        ArcProxy.set(ProxySettings(true, kind, "127.0.0.1", port, name), newPassword = word)
        client.connectionPool.evictAll()
    }

    private fun address(host: String, path: String = "/film.mkv") = "http://$host:${server.port}$path"
    private fun ask(url: String, client: OkHttpClient = this.client) = client.newCall(Request.Builder().url(url).build()).execute().use { it.body!!.string() }

    @Test
    fun aHostWithAnUnderscoreGoesThroughTheProxyAndIsNeverLookedUp() {
        assertNull("Java finds no host", URI(address("cdn_7.example.test")).host)
        for ((kind, way) in listOf(ProxyKind.HTTP to "CONNECT", ProxyKind.SOCKS5 to "SOCKS")) {
            proxy.asked.clear()
            on(kind)
            server.enqueue(MockResponse().setBody("film"))
            assertEquals("film", ask(address("cdn_7.example.test")))
            assertEquals(listOf("$way cdn_7.example.test"), proxy.asked.toList())
            assertEquals("GET /film.mkv HTTP/1.1", server.takeRequest().requestLine)
        }
        assertEquals(emptyList<String>(), looked.toList())
    }

    @Test
    fun aRedirectToSuchAHostStaysInTheProxy() {
        on(ProxyKind.HTTP)
        server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", address("cdn_7.example.test", "/there.mkv")).addHeader("Connection", "close"))
        server.enqueue(MockResponse().setBody("film"))
        assertEquals("film", ask(address("films.example.test")))
        assertEquals(listOf("GET films.example.test", "CONNECT cdn_7.example.test"), proxy.asked.toList())
        assertEquals(emptyList<String>(), looked.toList())
    }

    @Test
    fun httpsGoesThroughTheTunnelWithTheServersOwnCertificate() {
        serverKeepsItsCertificate()
        val client = clientThatTrustsIt()
        fun secure(host: String, path: String = "/film.mkv") = address(host, path).replace("http:", "https:")
        for ((kind, way) in listOf(ProxyKind.HTTP to "CONNECT", ProxyKind.SOCKS5 to "SOCKS")) {
            proxy.asked.clear()
            on(kind)
            server.enqueue(MockResponse().setBody("film"))
            assertEquals("film", ask(secure("cdn_7.example.test"), client))
            assertEquals(listOf("$way cdn_7.example.test"), proxy.asked.toList())
            assertTrue("spoken with the server itself", server.takeRequest().handshake != null)
        }

        proxy.asked.clear()
        on(ProxyKind.HTTP)
        server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", secure("cdn_8.example.test", "/there.mkv")))
        server.enqueue(MockResponse().setBody("film"))
        assertEquals("film", ask(secure("films.example.test"), client))
        assertEquals(listOf("CONNECT films.example.test", "CONNECT cdn_8.example.test"), proxy.asked.toList())
        assertEquals(emptyList<String>(), looked.toList())
    }

    @Test
    fun piecesOfAFilmShareOneTunnelAndStoppingOneBlamesNobody() {
        serverKeepsItsCertificate()
        val client = clientThatTrustsIt()
        proxy.signIn = okhttp3.Credentials.basic("viewer", "p@ss word", Charsets.UTF_8)
        on(ProxyKind.HTTP, "viewer", "p@ss word")
        fun piece(host: String, range: String) = Request.Builder().url(address(host).replace("http:", "https:")).header("Range", range).build()
        for ((range, body) in listOf("bytes=0-3" to "film", "bytes=4-6" to "end")) {
            server.enqueue(MockResponse().setResponseCode(206).setBody(body))
            assertEquals(body, client.newCall(piece("cdn_7.example.test", range)).execute().use { it.body!!.string() })
            assertEquals(range, server.takeRequest().getHeader("Range"))
        }
        assertEquals("one connection for both", listOf("CONNECT cdn_7.example.test"), proxy.asked.toList())

        proxy.silent = true
        val stopped = client.newCall(piece("cdn_8.example.test", "bytes=0-3"))
        val ended = java.util.concurrent.CountDownLatch(1)
        thread(isDaemon = true) { runCatching { stopped.execute().close() }; ended.countDown() }
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (proxy.asked.size < 2 && System.nanoTime() < until) Thread.sleep(10)
        stopped.cancel()
        assertTrue("it ends at once", ended.await(5, TimeUnit.SECONDS))
        assertNull(ArcProxy.problemSince(0))
    }

    @Test
    fun aServerThatHangsBehindTheProxyIsNotTheProxysFault() {
        proxy.silent = true
        on(ProxyKind.HTTP)
        assertThrows(IOException::class.java) { ask(address("cdn_7.example.test"), client.newBuilder().readTimeout(300, TimeUnit.MILLISECONDS).build()) }
        assertNull(ArcProxy.problemSince(0))
    }

    /** A client of its own, for a proxy whose name leads to [addresses]. */
    private fun <T> behind(vararg addresses: InetAddress, said: MutableList<String> = mutableListOf(), test: (OkHttpClient) -> T): T {
        var settings = ProxySettings(true, ProxyKind.HTTP, "proxy.example.test", proxy.port)
        val lookUp = object : Dns { override fun lookup(hostname: String) = if (hostname == "proxy.example.test") addresses.toList() else error(hostname) }
        val tunnel = ProxyTunnel(9, { settings }, { "" }, onFailure = { said += "failed" }, onReached = { said += "reached" }, proxysDns = lookUp)
        try {
            return test(OkHttpClient.Builder().socketFactory(NoDelaySocketFactory).proxySelector(ArcProxySelector({ settings })).dns(tunnel.dns(lookUp) { false }).callTimeout(20, TimeUnit.SECONDS).build())
        } finally {
            settings = settings.copy(enabled = false)
        }
    }

    @Test
    fun aSlowProxyWithTwoAddressesIsAskedForTheServerOnce() = behind(here, here) { client ->
        proxy.slowMs = 900
        server.enqueue(MockResponse().setBody("film"))
        assertEquals("film", ask(address("cdn_7.example.test"), client))
        assertEquals(listOf("CONNECT cdn_7.example.test"), proxy.asked.toList())
        assertEquals("one connection at the server", 0, server.takeRequest().sequenceNumber)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun aDeadFirstAddressOfTheProxyIsPassedOverAtTheNextTryAndRemembered() {
        val said = mutableListOf<String>()
        behind(InetAddress.getByName("127.0.0.2"), here, said = said) { client ->
            assertThrows(IOException::class.java) { ask(address("cdn_7.example.test"), client) }
            for (host in listOf("cdn_7.example.test", "cdn_8.example.test")) {
                server.enqueue(MockResponse().setBody("film").addHeader("Connection", "close"))
                assertEquals("film", ask(address(host), client))
            }
        }
        assertEquals("not called unreachable, or the film wouldn't try again", listOf("reached", "reached"), said)
    }

    @Test
    fun theProxyIsUnreachableOnceEveryAddressHasFailedSinceItLastWorked() {
        val said = mutableListOf<String>()
        val first = InetAddress.getByName("192.0.2.1")
        val second = InetAddress.getByName("192.0.2.2")
        val lookUp = object : Dns { override fun lookup(hostname: String) = listOf(first, second) }
        val tunnel = ProxyTunnel(9, { ProxySettings(true, ProxyKind.HTTP, "proxy.example.test", 8080) }, { "" }, onFailure = { said += "failed" }, onReached = { said += "reached" }, proxysDns = lookUp)
        fun tries(vararg dead: InetAddress, meanwhile: () -> Unit = {}): InetAddress? {
            var asked: InetAddress? = null
            runCatching { tunnel.open(Socket(), InetSocketAddress(here, 80), 1_000) { to, _ -> asked = to.address; meanwhile(); if (to.address in dead) throw ConnectException("refused") } }
            return asked
        }
        var beside: InetAddress? = null
        assertEquals(first, tries(first) { beside = tries(first) })
        assertEquals("two at the same time", first, beside)
        assertEquals("one address, though it failed twice", emptyList<String>(), said)
        assertEquals(second, tries(first))
        assertEquals("the one that works is asked first", second, tries(second))
        assertEquals("an earlier failure of the first one is over", listOf("reached"), said)
        assertEquals(first, tries(first))
        assertEquals(listOf("reached", "failed"), said)
        assertEquals("and it goes on from there", second, tries())
    }

    @Test
    fun anAddressThatHangsIsGivenThreeSecondsWhileOthersAreLeft() {
        var addresses = listOf(InetAddress.getByName("192.0.2.1"), InetAddress.getByName("192.0.2.2"))
        val lookUp = object : Dns { override fun lookup(hostname: String) = addresses }
        val tunnel = ProxyTunnel(9, { ProxySettings(true, ProxyKind.HTTP, "proxy.example.test", 8080) }, { "" }, proxysDns = lookUp)
        fun waits(limit: Int): Int {
            var given = -1
            runCatching { tunnel.open(Socket(), InetSocketAddress(here, 80), limit) { _, within -> given = within; throw SocketTimeoutException("Connect timed out") } }
            return given
        }
        assertEquals(3_000, waits(15_000))
        assertEquals("the last one has all the time", 15_000, waits(15_000))
        assertEquals("no limit at all", 3_000, waits(0))
        assertEquals(0, waits(0))
        assertEquals("a shorter limit stays", 1_000, waits(1_000))
        addresses = addresses.take(1)
        assertEquals("a proxy with one address, as before", 15_000, waits(15_000))
    }

    @Test
    fun whoSaysNoIsToldApartFromWhoIsNotThere() {
        for (refused in listOf("Unexpected response code for CONNECT: 403", "Unexpected response code for CONNECT: 405", "the stream proxy doesn't open this address (2)"))
            assertEquals(refused, ProxyProblem.NOT_OPENED, ProxyFailures.classify(IOException(refused)))
        for (server in listOf("Unexpected response code for CONNECT: 502", "SOCKS: no way to the server (4)")) assertNull(server, ProxyFailures.classify(IOException(server)))
    }

    @Test
    fun aCertificateNobodyKnowsIsNotTheProxysFault() {
        serverKeepsItsCertificate()
        on(ProxyKind.HTTP)
        assertThrows(SSLException::class.java) { ask(address("cdn_7.example.test").replace("http:", "https:")) }
        assertNull(ArcProxy.problemSince(0))
        assertEquals(emptyList<String>(), looked.toList())
    }

    @Test
    fun theSignInGoesToTheProxyAndAWrongOneIsNamed() {
        proxy.signIn = okhttp3.Credentials.basic("viewer", "p@ss word", Charsets.UTF_8)
        on(ProxyKind.HTTP, "viewer", "p@ss word")
        server.enqueue(MockResponse().setBody("film"))
        assertEquals("film", ask(address("cdn_7.example.test")))
        assertNull("not to the server", server.takeRequest().getHeader("Proxy-Authorization"))

        proxy.signIn = "viewer:p@ss word"
        on(ProxyKind.SOCKS5, "viewer", "p@ss word")
        server.enqueue(MockResponse().setBody("film"))
        assertEquals("film", ask(address("cdn_7.example.test")))

        for (kind in ProxyKind.entries) {
            on(kind, "viewer", "made-up-wrong-word")
            val error = assertThrows(IOException::class.java) { ask(address("cdn_7.example.test")) }
            assertEquals(ProxyProblem.REJECTED, ArcProxy.problemSince(0))
            assertFalse("made-up-wrong-word" in error.toString())
        }
        assertEquals("nothing went around it", 2, server.requestCount)
    }

    @Test
    fun whatTheProxyDoesNotOpenIsRefusedWithAReasonAndNeverOpenedDirect() {
        proxy.refuses = true
        for (kind in ProxyKind.entries) {
            on(kind)
            val error = assertThrows(IOException::class.java) { ask(address("cdn_7.example.test")) }
            assertTrue("${error.message}", "stream proxy doesn't open this address" in error.message.orEmpty())
            assertEquals(ProxyProblem.NOT_OPENED, ArcProxy.problemSince(0))
        }
        on(ProxyKind.HTTP, port = ServerSocket(0, 1, here).use { it.localPort })
        assertThrows(IOException::class.java) { ask(address("cdn_7.example.test")) }
        assertEquals(ProxyProblem.UNREACHABLE, ArcProxy.problemSince(0))
        assertEquals(0, server.requestCount)
        assertEquals(emptyList<String>(), looked.toList())
    }

    @Test
    fun homeStaysDirectWithAnUnderscoreToo() {
        on(ProxyKind.HTTP)
        for (host in listOf("my_nas", "my_nas.lan", "media_box.local")) {
            looked.clear()
            server.enqueue(MockResponse().setBody("home").addHeader("Connection", "close"))
            assertEquals(host, "home", ask(address(host)))
            assertEquals(listOf(host), looked.toList())
        }
        assertEquals(emptyList<String>(), proxy.asked.toList())
        assertFalse("a media server outside", ProxyRoutes.usesProxy("http://my_jelly.example.test/", ArcProxy.settings.value) { it == "my_jelly.example.test" })
    }

    @Test
    fun withTheProxyOffNothingChanges() {
        val hosts = listOf("cdn_7.example.test", "films.example.test")
        for (host in hosts) {
            server.enqueue(MockResponse().setBody("film").addHeader("Connection", "close"))
            assertEquals("film", ask(address(host)))
        }
        assertEquals(hosts, looked.toList())
        assertEquals(emptyList<String>(), proxy.asked.toList())
    }

    @Test
    fun everyoneKeepsTheOrdinarySocketUntilSuchAHostComes() {
        val ordinary = Socket::class.java
        assertEquals("no proxy", ordinary, PlaybackSocketFactory.createSocket().use { it.javaClass })
        server.enqueue(MockResponse().setBody("film").addHeader("Connection", "close"))
        ask(address("cdn_7.example.test"))
        assertEquals("such a host without a proxy", ordinary, PlaybackSocketFactory.createSocket().use { it.javaClass })

        on(ProxyKind.HTTP)
        server.enqueue(MockResponse().setBody("film").addHeader("Connection", "close"))
        ask(address("films.example.test"))
        assertEquals("a proxy and any other host", ordinary, PlaybackSocketFactory.createSocket().use { it.javaClass })
        server.enqueue(MockResponse().setBody("film").addHeader("Connection", "close"))
        ask(address("cdn_7.example.test"))
        assertEquals("CONNECT cdn_7.example.test", proxy.asked.last())
        assertEquals(ProxiedSocket::class.java, NoDelaySocketFactory.createSocket().use { it.javaClass })

        ArcProxy.setEnabled(false)
        assertEquals("the proxy is off again", ordinary, PlaybackSocketFactory.createSocket().use { it.javaClass })
        ArcProxy.setEnabled(true)
        assertEquals("and on again", ordinary, PlaybackSocketFactory.createSocket().use { it.javaClass })
    }

    @Test
    fun everybodyWhoAsksGetsTheSameAnswer() {
        on(ProxyKind.HTTP)
        val answers = mapOf(
            "http://cdn_7.example.test/a" to true, "https://films.example.test:8443/a?b=c" to true, "http://[2001:db8::7]:80/" to true,
            "http://my_nas/a" to false, "http://192.168.1.20:8096/a" to false, "http://[fd00::5]/" to false, "http://box.lan/a" to false,
        )
        for ((url, proxied) in answers) {
            assertEquals(url, proxied, ArcProxy.routes(url))
            assertEquals(url, proxied, ArcProxy.mpvProxyFor(url).isNotEmpty())
            assertEquals(url, if (proxied) Proxy.Type.HTTP else Proxy.Type.DIRECT, ArcProxy.selector.select(URI(url)).single().type())
        }
        assertTrue(PlaybackEndpoint("http", "cdn_7.example.test", 80).goesThroughProxy())
        assertFalse(PlaybackEndpoint("http", "my_nas", 80).goesThroughProxy())
        assertTrue("never past the proxy when nobody can read it", ArcProxy.routes("http://a b/film"))
        for (other in listOf("file:///sdcard/film.mkv", "content://x/1", "")) assertFalse(other, ArcProxy.routes(other))
    }

    private companion object {
        const val MADE_UP_CERTIFICATE =
            "MIIEFgIBAzCCA8AGCSqGSIb3DQEHAaCCA7EEggOtMIIDqTCCASAGCSqGSIb3DQEHAaCCAREEggENMIIBCTCCAQUGCyqGSIb3DQEMCgECoIG9MIG6MGYGCSqG" +
            "SIb3DQEFDTBZMDgGCSqGSIb3DQEFDDArBBQlJBZs8KXrmMqc6Ui1ziJJim9u3AICJxACASAwDAYIKoZIhvcNAgkFADAdBglghkgBZQMEASoEEHHT3kU0y3vY" +
            "huC3hTks0IoEUP4vjYDevdcy/O7Y/b6FetXJtL8qR8zZ/H0JDouKSD3Vyb+/8ynAgHJP9NDNgClAMBGyrvxO+MXN5vTJieJFO3TAqEXZHbsLp1W/rLno2aAL" +
            "MTYwEQYJKoZIhvcNAQkUMQQeAgBzMCEGCSqGSIb3DQEJFTEUBBJUaW1lIDE3OTgzMzI1ODk2MDYwggKBBgkqhkiG9w0BBwagggJyMIICbgIBADCCAmcGCSqG" +
            "SIb3DQEHATBmBgkqhkiG9w0BBQ0wWTA4BgkqhkiG9w0BBQwwKwQUN3C5XOjiEGuRFzWqooiis/PmducCAicQAgEgMAwGCCqGSIb3DQIJBQAwHQYJYIZIAWUD" +
            "BAEqBBA1oFnWN4ZhLl6qIGctnX+pgIIB8P/rcZbZr9/5mDN1xcxbkbZz4qkSeHqsvjgGT52Zc3sUaifawaChsCXf+Yw2ag9PXTyBUNAJ8EC8KwvZw5+7zo5m" +
            "O3dn2x9Ky/mTD87wQLEXmRlUVpM6bk7+PwKYDAshnRUuvPceg/IfESLqWNih3hB3CPOGP1+wghPhYcxKpiZe2NlkFroE43wKyvfkQvcCspYnipIYb8dX7Kgz" +
            "fzGXbQA7nQ0ZNev8KwWucJzY8dhyhfHlDoGuDPkRRWbmeHFrTon+GXqyZFiE0NCh9PoXeRp+No9xLjZt8Z33lcR9Tef70eQm7If+CAZniM+kETZ/0d+LrZeY" +
            "Djgd2pA9OtrfO2wF5yARPlZQsHmBflvPiOC4WNytquMTy9HlBdQCDDCP5LqYv0hAVORL7vHIkPNR49tN28581zcvcZ3PXtSwzoVkfpAcOe37Qwggg93zXnyP" +
            "KlIOk4OHjazUQLp7ozZPHASbB6QH8KGgaTVvAndoJ7afry1hqeh8ufNMTHPdVdpALW9WBvJlNni8lx+HJFkeHgT7zusNkgElpbAdJ9row017tLsu0h8JxQIw" +
            "EZWGjDXQo47GcWkPTfYSD3gVoP23Wlez0ho3nH5mxpDa5Gs45B/cRoHFGLd65vhHL3bjBn+BL9ZTg2uXqKEoqp3tWHM2r7IwTTAxMA0GCWCGSAFlAwQCAQUA" +
            "BCB1R1L3luiBoijxHipNx+Y3VEo2AQHxq3G5VkDfy0RH+QQUxgy2rGaMZxyXJgBuXLuBwfXsrH8CAicQ"
    }
}
