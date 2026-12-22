package com.nuvio.tv.core.network

import com.nuvio.tv.ui.screens.player.OutsideFailureStreak
import com.nuvio.tv.ui.screens.player.PlayerErrorCause
import com.nuvio.tv.ui.screens.player.ProxyCardRule
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException

class ProxyRulesTest {
    private val socks = ProxySettings(true, ProxyKind.SOCKS5, "nl.socks.example.net", 1080, "viewer")
    private val http = ProxySettings(true, ProxyKind.HTTP, "proxy.example.net", 8080, "viewer")

    @Test
    fun offByDefaultAndOnlyActiveWhenComplete() {
        assertFalse(ProxySettings().active)
        assertFalse(socks.copy(enabled = false).active)
        assertFalse(socks.copy(host = "").active)
        assertFalse(socks.copy(port = 0).active)
        assertFalse(socks.copy(port = 70000).active)
        assertTrue(socks.active)
        assertNull(socks.copy(enabled = false).proxy())
        assertEquals(Proxy.Type.SOCKS, socks.proxy()?.type())
        assertEquals(Proxy.Type.HTTP, http.proxy()?.type())
    }

    @Test
    fun theProxyAddressStaysUnresolvedSoTheProxyLooksTheSourceUp() {
        val address = socks.proxy()?.address() as InetSocketAddress
        assertTrue(address.isUnresolved)
        assertEquals("nl.socks.example.net", address.hostString)
    }

    @Test
    fun settingsTextNeverCarriesTheUsername() {
        val text = socks.toString()
        assertFalse(text.contains("viewer"))
        assertTrue(text.contains("username=set"))
    }

    @Test
    fun inputIsCheckedBeforeSaving() {
        assertNull(proxyInputProblem("nl.socks.example.net", "1080"))
        assertNull(proxyInputProblem("socks5://nl.socks.example.net/", "1080"))
        assertNull(proxyInputProblem("[2001:db8::1]", "8080"))
        assertNull(proxyInputProblem("185.10.1.2", "89"))
        assertEquals(ProxyInputProblem.HOST, proxyInputProblem("", "1080"))
        assertEquals(ProxyInputProblem.HOST, proxyInputProblem("bad host", "1080"))
        assertEquals(ProxyInputProblem.PORT, proxyInputProblem("proxy.example.net", "0"))
        assertEquals(ProxyInputProblem.PORT, proxyInputProblem("proxy.example.net", "65536"))
        assertEquals(ProxyInputProblem.PORT, proxyInputProblem("proxy.example.net", "abc"))
        assertEquals("nl.socks.example.net", normalisedProxyHost(" socks5://nl.socks.example.net/ "))
        assertEquals("2001:db8::1", normalisedProxyHost("[2001:db8::1]"))
    }

    @Test
    fun homeNetworkAndThisBoxGoDirect() {
        listOf(
            "localhost", "127.0.0.1", "10.0.0.5", "172.16.4.1", "172.31.255.1", "192.168.1.60", "169.254.1.1",
            "100.100.1.1", "::1", "[::1]", "fd00::5", "fe80::1", "::ffff:192.168.1.2", "nas.local", "box.lan",
            "server.home.arpa", "jellyfin", "", null
        ).forEach { host -> assertTrue("$host", ProxyRoutes.goesDirect(host)) }
    }

    @Test
    fun theInternetGoesThroughTheProxy() {
        listOf(
            "real-debrid.com", "download.real-debrid.com", "torrentio.strem.fun", "8.8.8.8", "172.32.0.1",
            "192.169.1.1", "100.128.0.1", "2001:db8::1", "::ffff:8.8.8.8"
        ).forEach { host -> assertFalse(host, ProxyRoutes.goesDirect(host)) }
    }

    @Test
    fun theViewersOwnMediaServersGoDirect() {
        val servers = setOf("jelly.example.org")
        assertTrue(ProxyRoutes.goesDirect("jelly.example.org") { it in servers })
        assertFalse(ProxyRoutes.goesDirect("cdn.example.org") { it in servers })
    }

    @Test
    fun selectorRoutesOnlyRemoteHostsAndOnlyWhenOn() {
        var current = socks
        val selector = ArcProxySelector({ current })
        assertEquals(listOf(socks.proxy()), selector.select(URI("https://download.real-debrid.com/d/abc")))
        assertEquals(listOf(Proxy.NO_PROXY), selector.select(URI("http://127.0.0.1:8090/stream")))
        assertEquals(listOf(Proxy.NO_PROXY), selector.select(URI("http://192.168.1.20:8096/Videos/1")))
        current = socks.copy(enabled = false)
        assertEquals(listOf(Proxy.NO_PROXY), selector.select(URI("https://download.real-debrid.com/d/abc")))
    }

    @Test
    fun aFailedProxyConnectionIsReported() {
        val seen = mutableListOf<IOException>()
        val selector = ArcProxySelector({ socks }, onFailure = { seen += it })
        selector.connectFailed(URI("https://a.example"), null, ConnectException("refused"))
        assertEquals(1, seen.size)
    }

    @Test
    fun proxyOffKeepsTheSystemProxyChoice() {
        val system = Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("corp-proxy.example", 3128))
        val fake = object : ProxySelector() {
            override fun select(uri: URI?): List<Proxy> = listOf(system)
            override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) = Unit
        }
        var current = socks.copy(enabled = false)
        val seen = mutableListOf<IOException>()
        val selector = ArcProxySelector({ current }, onFailure = { seen += it }, fallback = fake)
        assertEquals(listOf(system), selector.select(URI("https://download.real-debrid.com/d/abc")))
        selector.connectFailed(URI("https://a.example"), InetSocketAddress.createUnresolved("a.example", 443), ConnectException("refused"))
        assertEquals(0, seen.size)
        current = socks
        assertEquals(listOf(socks.proxy()), selector.select(URI("https://download.real-debrid.com/d/abc")))
        assertEquals(listOf(Proxy.NO_PROXY), selector.select(URI("http://192.168.1.20:8096/Videos/1")))
    }

    @Test
    fun proxyOffWithNoSystemSelectorGoesDirect() {
        val selector = ArcProxySelector({ socks.copy(enabled = false) }, fallback = null)
        assertEquals(listOf(Proxy.NO_PROXY), selector.select(URI("https://download.real-debrid.com/d/abc")))
    }

    @Test
    fun httpCredentialsGoOnlyToTheHttpProxySet() {
        val proxy = http.proxy()
        assertTrue(ProxyCredentialScope.answersHttpProxy(http, proxy, alreadySent = false))
        assertFalse(ProxyCredentialScope.answersHttpProxy(http, proxy, alreadySent = true))
        assertFalse(ProxyCredentialScope.answersHttpProxy(http, Proxy.NO_PROXY, alreadySent = false))
        assertFalse(ProxyCredentialScope.answersHttpProxy(http, null, alreadySent = false))
        val other = Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("evil.example.net", 8080))
        assertFalse(ProxyCredentialScope.answersHttpProxy(http, other, alreadySent = false))
        val otherPort = Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("proxy.example.net", 3128))
        assertFalse(ProxyCredentialScope.answersHttpProxy(http, otherPort, alreadySent = false))
        assertFalse(ProxyCredentialScope.answersHttpProxy(http.copy(username = ""), proxy, alreadySent = false))
        assertFalse(ProxyCredentialScope.answersHttpProxy(http.copy(enabled = false), proxy, alreadySent = false))
    }

    @Test
    fun socksCredentialsGoOnlyToTheSocksProxySet() {
        assertTrue(ProxyCredentialScope.answersSocks(socks, "SOCKS5", "nl.socks.example.net", 1080))
        assertTrue(ProxyCredentialScope.answersSocks(socks, "SOCKS5", "NL.SOCKS.EXAMPLE.NET", 1080))
        assertFalse(ProxyCredentialScope.answersSocks(socks, "http", "nl.socks.example.net", 1080))
        assertFalse(ProxyCredentialScope.answersSocks(socks, "https", "media.example.org", 443))
        assertFalse(ProxyCredentialScope.answersSocks(socks, "SOCKS5", "other.example.net", 1080))
        assertFalse(ProxyCredentialScope.answersSocks(socks, "SOCKS5", "nl.socks.example.net", 1081))
        assertFalse(ProxyCredentialScope.answersSocks(socks, "SOCKS5", null, 1080))
        assertFalse(ProxyCredentialScope.answersSocks(socks.copy(kind = ProxyKind.HTTP), "SOCKS5", "nl.socks.example.net", 1080))
        assertFalse(ProxyCredentialScope.answersSocks(socks.copy(username = ""), "SOCKS5", "nl.socks.example.net", 1080))
    }

    @Test
    fun anHttpProxySignInIsSentOnceAndARefusalIsReported() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(407).addHeader("Proxy-Authenticate", "Basic realm=\"proxy\""))
            server.enqueue(MockResponse().setBody("film"))
            server.enqueue(MockResponse().setResponseCode(407).addHeader("Proxy-Authenticate", "Basic realm=\"proxy\""))
            server.enqueue(MockResponse().setResponseCode(407).addHeader("Proxy-Authenticate", "Basic realm=\"proxy\""))
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            val settings = ProxySettings(true, ProxyKind.HTTP, "127.0.0.1", server.port, "viewer")
            var rejected = 0
            val client = OkHttpClient.Builder()
                .proxySelector(ArcProxySelector({ settings }))
                .proxyAuthenticator(ArcProxyAuthenticator({ settings }, { "p@ss word" }, onRejected = { rejected++ }))
                .build()

            client.newCall(Request.Builder().url("http://media.example.org/film.mkv").build()).execute().use {
                assertEquals("film", it.body?.string())
            }
            val first = server.takeRequest()
            val second = server.takeRequest()
            assertTrue(first.requestLine.contains("http://media.example.org/film.mkv"))
            assertNull(first.getHeader("Proxy-Authorization"))
            assertEquals(okhttp3.Credentials.basic("viewer", "p@ss word"), second.getHeader("Proxy-Authorization"))

            client.newCall(Request.Builder().url("http://media.example.org/film.mkv").build()).execute().use {
                assertEquals(407, it.code)
            }
            assertEquals(1, rejected)
        }
    }

    @Test
    fun noSignInForAnythingButAProxyChallenge() {
        val auth = ArcProxyAuthenticator({ http }, { "secret" })
        val request = Request.Builder().url("https://api.example.org/").build()
        val unauthorised = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(401).message("").build()
        assertNull(auth.authenticate(null, unauthorised))
        val challenge = unauthorised.newBuilder().code(407).build()
        assertNull(auth.authenticate(null, challenge))
    }

    @Test
    fun failuresAreSortedIntoProxyOrSource() {
        assertEquals(ProxyProblem.UNREACHABLE, ProxyFailures.classify(ConnectException("Connection refused")))
        assertEquals(ProxyProblem.UNREACHABLE, ProxyFailures.classify(SocketTimeoutException("connect timed out")))
        assertEquals(ProxyProblem.UNREACHABLE, ProxyFailures.classify(UnknownHostException("nl.socks.example.net")))
        assertEquals(ProxyProblem.REJECTED, ProxyFailures.classify(SocketException("SOCKS : authentication failed")))
        assertEquals(ProxyProblem.REJECTED, ProxyFailures.classify(IOException("Failed to authenticate with proxy")))
        assertNull(ProxyFailures.classify(SocketException("SOCKS: Host unreachable")))
        assertNull(ProxyFailures.classify(IOException("Unexpected response code for CONNECT: 502")))
        assertNull(ProxyFailures.classify(IllegalStateException("not a network failure")))
    }

    @Test
    fun mpvGetsAnHttpProxyAndIsStoppedByASocksOne() {
        assertEquals("", mpvHttpProxyValue(http.copy(enabled = false), "pw", "https://cdn.example.org/a.mkv"))
        assertEquals(
            "http://viewer:p%40ss%20word@proxy.example.net:8080",
            mpvHttpProxyValue(http, "p@ss word", "https://cdn.example.org/a.mkv")
        )
        assertEquals(
            "http://proxy.example.net:8080",
            mpvHttpProxyValue(http.copy(username = ""), "", "http://cdn.example.org/a.mkv")
        )
        assertEquals(MPV_BLOCKED_PROXY, mpvHttpProxyValue(socks, "pw", "https://cdn.example.org/a.mkv"))
        assertEquals("", mpvHttpProxyValue(socks, "pw", "http://127.0.0.1:8090/stream"))
        assertEquals("", mpvHttpProxyValue(http, "pw", "http://192.168.1.20:32400/library/parts/1/file.mkv"))
        assertEquals("", mpvHttpProxyValue(http, "pw", "file:///sdcard/film.mkv"))
        assertEquals("", mpvHttpProxyValue(http, "pw", "https://jelly.example.org/v.mkv") { it == "jelly.example.org" })
    }

    @Test
    fun theProxyCardOnlyReplacesConnectionCards() {
        assertTrue(ProxyCardRule.replaces(null))
        assertTrue(ProxyCardRule.replaces(PlayerErrorCause.ServerUnreachable))
        assertTrue(ProxyCardRule.replaces(PlayerErrorCause.ServerSilent))
        assertFalse(ProxyCardRule.replaces(PlayerErrorCause.BoxCannotDecode))
        assertFalse(ProxyCardRule.replaces(PlayerErrorCause.NotVideoFile))
        assertTrue(OutsideFailureStreak.viewerSide(PlayerErrorCause.ProxyFailed))
        assertTrue(OutsideFailureStreak.blocksSend(PlayerErrorCause.ProxyFailed))
    }

    @Test
    fun aProxyThatFailedBeforeTheFirstFrameStopsTheRetries() {
        assertTrue(ProxyCardRule.stopsRetrying(beforeFirstFrame = true, proxyFailed = true, sourceAnswered = false, goesDirect = false))
        assertFalse(ProxyCardRule.stopsRetrying(beforeFirstFrame = false, proxyFailed = true, sourceAnswered = false, goesDirect = false))
        assertFalse(ProxyCardRule.stopsRetrying(beforeFirstFrame = true, proxyFailed = false, sourceAnswered = false, goesDirect = false))
        assertFalse(ProxyCardRule.stopsRetrying(beforeFirstFrame = true, proxyFailed = true, sourceAnswered = true, goesDirect = false))
        assertFalse(ProxyCardRule.stopsRetrying(beforeFirstFrame = true, proxyFailed = true, sourceAnswered = false, goesDirect = true))
    }
}
