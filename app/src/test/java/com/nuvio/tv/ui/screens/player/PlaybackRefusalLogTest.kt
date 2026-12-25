package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.player.thumbnail.RequestBudget
import com.nuvio.tv.core.player.thumbnail.RequestTally
import okhttp3.Headers.Companion.headersOf
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PlaybackRefusalLogTest {
    private val server = MockWebServer()
    private val lines = ArrayList<String>()
    private val recorded = ArrayList<String>()
    private var now = 1_000_000L
    private lateinit var client: OkHttpClient
    private val busyHosts = com.nuvio.tv.core.player.BusyHosts({ now }, {})

    @Before
    fun setUp() {
        server.start()
        client = OkHttpClient.Builder()
            .addNetworkInterceptor(PlaybackRefusalLog(budget = RequestBudget { now }, busyHosts = busyHosts, sink = { lines += it }, recorder = { recorded += it }, clockMs = { now }, pageAllowed = { true }))
            .build()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun get(path: String = "/f?token=SECRET"): Int =
        client.newCall(Request.Builder().url(server.url(path)).build()).execute().use { it.code }

    private fun answer(code: Int, body: String = "", vararg headers: Pair<String, String>): MockResponse {
        val response = MockResponse().setResponseCode(code).setBody(body)
        headers.forEach { response.addHeader(it.first, it.second) }
        return response
    }

    @Test
    fun `a refusal marks its host once playback leaves the source, and an answer clears it`() {
        val source = com.nuvio.tv.domain.model.Stream(
            name = "Film", title = null, description = null, url = server.url("/f").toString(), ytId = null, infoHash = null,
            fileIdx = null, externalUrl = null, behaviorHints = null, addonName = "Addon", addonLogo = null
        )
        server.enqueue(answer(429, "", "Retry-After" to "120"))
        get()
        busyHosts.onSourceLeft()
        now += 119_000L
        assertTrue(busyHosts.isBusy(source))
        server.enqueue(answer(206, "x"))
        get()
        assertFalse(busyHosts.isBusy(source))
    }

    @Test
    fun `an answered request logs nothing`() {
        server.enqueue(answer(206, "x"))
        assertEquals(206, get())
        assertTrue(lines.isEmpty())
    }

    @Test
    fun `a refusal names the headers, the page and the counts, not the link`() {
        server.enqueue(answer(206, "x"))
        server.enqueue(
            answer(
                429, "<html><title>Too  many requests</title></html>",
                "Server" to "cloudflare", "CF-Ray" to "abc-BNE", "Retry-After" to "300",
                "Content-Type" to "text/html", "Set-Cookie" to "session=SECRET"
            )
        )
        get()
        assertEquals(429, get())
        val line = lines.single()
        assertTrue(line, line.startsWith("NET_REFUSED code=429"))
        assertTrue(line, "last60s=2 last300s=2" in line)
        assertTrue(line, "Retry-After=300" in line)
        assertTrue(line, "CF-Ray=abc " in line || line.contains("CF-Ray=abc]"))
        assertFalse(line, "BNE" in line)
        assertTrue(line, "Server=cloudflare" in line)
        assertTrue(line, "page=[Too many requests]" in line)
        assertFalse(line, "SECRET" in line)
    }

    @Test
    fun `a 503 is logged and the caller still reads the page`() {
        server.enqueue(answer(503, "busy", "Content-Type" to "text/plain"))
        client.newCall(Request.Builder().url(server.url("/f")).build()).execute().use {
            assertEquals(503, it.code)
            assertEquals("busy", it.body.string())
        }
        assertTrue(lines.single(), "page=[]" in lines.single())
    }

    @Test
    fun `a 426 keeps the protocol the server asked for and nothing of the link`() {
        server.enqueue(answer(426, "Upgrade Required", "Upgrade" to "h2c", "Connection" to "Upgrade", "Set-Cookie" to "s=SECRET"))
        assertEquals(426, get())
        assertTrue(lines.single(), lines.single().startsWith("NET_UPGRADE code=426 upgrade=h2c scheme=http proto=http/1.1 headers=["))
        assertFalse(lines.single(), "SECRET" in lines.single())
        val kept = recorded.single()
        assertTrue(kept, kept.startsWith("refused code=426 server="))
        assertTrue(kept, kept.endsWith("upgrade=h2c scheme=http proto=http/1.1"))
        assertFalse(kept, "SECRET" in kept || "token" in kept)
    }

    @Test
    fun `a 426 without an upgrade header says none`() {
        server.enqueue(answer(426))
        get()
        assertTrue(lines.single(), "upgrade=none" in lines.single())
    }

    @Test
    fun `a 426 page that asks for a newer app is kept in the network line, not in the recorder`() {
        server.enqueue(answer(426, "<html><title>Please update your app</title></html>", "Content-Type" to "text/html", "Server" to "edge"))
        get()
        assertTrue(lines.single(), "page=[Please update your app]" in lines.single())
        assertTrue(lines.single(), "Server=edge" in lines.single())
        assertFalse(recorded.single(), "Please update" in recorded.single())
    }

    @Test
    fun `a json 426 keeps only its message, never the rest of the body`() {
        server.enqueue(answer(426, """{"code":426,"token":"ab12","user":"viewer_one","message":"Please update the app"}""", "Content-Type" to "application/json"))
        get()
        val line = lines.single()
        assertTrue(line, "page=[Please update the app]" in line)
        assertFalse(line, "ab12" in line || "viewer_one" in line || "token" in line)
    }

    @Test
    fun `a json 426 without a message field keeps no page text`() {
        server.enqueue(answer(426, """{"token":"ab12","user":"viewer_one"}""", "Content-Type" to "application/json"))
        get()
        assertTrue(lines.single(), lines.single().endsWith("page=[]"))
    }

    @Test
    fun `a message holding a secret is cleaned`() {
        assertEquals("", PlaybackRefusalLog.answerText("""{"data":1}"""))
        val kept = PlaybackRefusalLog.answerText("""{"error":"bad token=ab12cd for someone@example.com"}""")
        assertFalse(kept, "ab12cd" in kept || "someone@example.com" in kept)
    }

    @Test
    fun `a key, a user name or a query string after a plain word is cleaned`() {
        fun page(text: String) = PlaybackRefusalLog.answerText("""{"error":"$text"}""")
        mapOf(
            "Invalid API key abc123XYZ" to "abc123XYZ",
            "invalid apikey abc123" to "abc123",
            "Invalid token 9f8e7d6c5b" to "9f8e7d6c5b",
            "Token \\\"abc123def\\\" is invalid" to "abc123def",
            "User viewer_one not found" to "viewer_one",
            "/manifest.json?key=k3y99&u=someone" to "k3y99",
            "User not found: viewer_one" to "viewer_one",
            "Invalid API key provided: abc123" to "abc123",
            "token is invalid: 9f8e7d6c" to "9f8e7d6c"
        ).forEach { (text, secret) ->
            val kept = page(text)
            assertFalse("$text -> $kept", secret in kept)
            assertFalse("$text -> $kept", "someone" in kept)
        }
        assertEquals("Invalid API key [redacted]", page("Invalid API key abc123XYZ"))
        assertEquals("/manifest.json?[query]", page("/manifest.json?key=k3y99&u=someone"))
        assertEquals("User not found: [redacted]", page("User not found: viewer_one"))
        assertEquals("Error: Forbidden", page("Error: Forbidden"))
    }

    @Test
    fun `a plain word after key, token or user stays`() {
        assertEquals("User not found", PlaybackRefusalLog.answerText("""{"error":"User not found"}"""))
        assertEquals("Token expired", PlaybackRefusalLog.answerText("""{"error":"Token expired"}"""))
        assertEquals("Rate limit reached for this key", PlaybackRefusalLog.answerText("""{"error":"Rate limit reached for this key"}"""))
    }

    @Test
    fun `a box on the home network or a bare address writes no page`() {
        assertFalse(PlaybackRefusalLog.pageAllowedFor("192.168.1.20"))
        assertFalse(PlaybackRefusalLog.pageAllowedFor("diskstation.local"))
        assertFalse(PlaybackRefusalLog.pageAllowedFor("nas"))
        assertFalse(PlaybackRefusalLog.pageAllowedFor("203.0.113.7"))
        assertTrue(PlaybackRefusalLog.pageAllowedFor("api.example.com"))
        val lines = mutableListOf<String>()
        val client = okhttp3.OkHttpClient.Builder()
            .addNetworkInterceptor(PlaybackRefusalLog(sink = { lines += it }, recorder = {}))
            .build()
        server.enqueue(answer(403, "<html><title>DiskStation - Viewers NAS</title></html>", "Content-Type" to "text/html"))
        client.newCall(okhttp3.Request.Builder().url(server.url("/video.mkv")).build()).execute().close()
        assertTrue(lines.joinToString(), lines.single().endsWith("page=[]"))
    }

    @Test
    fun `cf-ray keeps its id and drops the data centre`() {
        val headers = okhttp3.Headers.headersOf("CF-RAY", "8f1a2b3c4d5e6f70-SYD", "Server", "cloudflare")
        val kept = PlaybackRefusalLog.interestingHeaders(headers)
        assertTrue(kept, "CF-RAY=8f1a2b3c4d5e6f70" in kept)
        assertFalse(kept, "SYD" in kept)
    }

    @Test
    fun `other refusals log no upgrade line`() {
        listOf(400, 403, 428).forEach { server.enqueue(answer(it, "", "Upgrade" to "h2c")) }
        repeat(3) { get() }
        assertTrue(lines.toString(), lines.none { "NET_UPGRADE" in it || "upgrade=" in it })
        assertTrue(recorded.toString(), recorded.none { "upgrade=" in it || "code=428" in it })
    }

    @Test
    fun `a 403 keeps the server's cleaned message and not the link`() {
        server.enqueue(answer(
            403,
            """{"user":"viewer_one","token":"ab12","message":"Access  denied for token=ab12"}""",
            "Content-Type" to "application/json", "Server" to "edge"
        ))
        assertEquals(403, get())
        val line = lines.single()
        assertTrue(line, line.startsWith("NET_REFUSED code=403 host=local network "))
        assertTrue(line, "Server=edge" in line)
        assertTrue(line, "page=[Access denied for" in line)
        assertFalse(line, "ab12" in line || "viewer_one" in line || "SECRET" in line || "/f" in line)
        val kept = recorded.single()
        assertTrue(kept, kept.startsWith("refused code=403 server=local network ") && kept.endsWith(" said=yes"))
    }

    @Test
    fun `a 400 repeated thirty times gives one line until a minute has passed`() {
        repeat(31) { server.enqueue(answer(400, "<title>Bad range</title>", "Content-Type" to "text/html")) }
        repeat(30) { assertEquals(400, get()) }
        assertEquals(1, lines.size)
        assertEquals(1, recorded.size)
        assertTrue(lines.single(), "page=[Bad range]" in lines.single())
        now += 60_000L
        get()
        assertEquals(2, lines.size)
    }

    @Test
    fun `a plain refusal does not count towards the busy budget`() {
        val budget = RequestBudget { now }
        val log = OkHttpClient.Builder()
            .addNetworkInterceptor(PlaybackRefusalLog(budget = budget, sink = {}, recorder = {}, clockMs = { now }, pageAllowed = { true }))
            .build()
        server.enqueue(answer(403, "", "Retry-After" to "900"))
        log.newCall(Request.Builder().url(server.url("/f")).build()).execute().close()
        assertFalse(budget.holdsThumbnails(server.url("/f").toString()))
    }

    @Test
    fun `a 200 records nothing`() {
        server.enqueue(answer(200, """{"message":"fine"}""", "Content-Type" to "application/json"))
        assertEquals(200, get())
        assertTrue(lines.isEmpty())
        assertTrue(recorded.isEmpty())
    }

    @Test
    fun `an upgrade value keeps protocol tokens only`() {
        assertEquals("HTTP/2.0,TLS/1.3", PlaybackRefusalLog.upgradeToken("HTTP/2.0,  TLS/1.3"))
        assertEquals("h2,websocket", PlaybackRefusalLog.upgradeToken("h2, websocket"))
        assertEquals("none", PlaybackRefusalLog.upgradeToken(null))
        assertEquals("none", PlaybackRefusalLog.upgradeToken("  "))
        assertEquals("h2c", PlaybackRefusalLog.upgradeToken("h2c, https://host.example/p?k=1, host.example, a b"))
        assertEquals("none", PlaybackRefusalLog.upgradeToken("x".repeat(500)))
        assertEquals("a,b,c", PlaybackRefusalLog.upgradeToken("a,b,c,d,e"))
    }

    @Test
    fun `a page that is not text is not read`() {
        server.enqueue(answer(429, "binary", "Content-Type" to "video/x-matroska"))
        get()
        assertTrue(lines.single(), "page=[]" in lines.single())
    }

    @Test
    fun `a refusal behind a redirect counts each hop`() {
        server.enqueue(answer(302, "", "Location" to "/next"))
        server.enqueue(answer(429))
        assertEquals(429, get())
        assertTrue(lines.single(), "last60s=2" in lines.single())
    }

    @Test
    fun `counts forget what is older than their window`() {
        val tally = RequestTally()
        tally.add("tb-cdn.io", 0L)
        tally.add("tb-cdn.io", 250_000L)
        tally.add("tb-cdn.st", 250_000L)
        assertEquals(1, tally.count("tb-cdn.io", 290_000L, 60_000L))
        assertEquals(2, tally.count("tb-cdn.io", 290_000L, 300_000L))
        assertEquals(1, tally.count("tb-cdn.st", 290_000L, 300_000L))
        tally.add("tb-cdn.io", 300_000L)
        assertEquals(2, tally.count("tb-cdn.io", 300_000L, 300_000L))
        assertEquals(0, tally.count("other.net", 300_000L, 300_000L))
    }

    @Test
    fun `servers of one CDN share a domain and addresses stay whole`() {
        assertEquals("tb-cdn.io", RequestBudget.domainOf("store-013.wnam.tb-cdn.io"))
        assertEquals("tb-cdn.io", RequestBudget.domainOf("wormhole-002.wnam.tb-cdn.io"))
        assertEquals("192.168.1.240", RequestBudget.domainOf("192.168.1.240"))
    }

    @Test
    fun `only the listed headers are kept`() {
        val kept = PlaybackRefusalLog.interestingHeaders(
            headersOf("X-RateLimit-After", "8", "Set-Cookie", "a=b", "Authorization", "c", "cf-mitigated", "challenge")
        )
        assertEquals("X-RateLimit-After=8 cf-mitigated=challenge", kept)
    }

    @Test
    fun `a page text stays short and drops secrets`() {
        assertEquals("", PlaybackRefusalLog.answerText(null))
        assertEquals("", PlaybackRefusalLog.answerText("plain text that is not a title"))
        assertEquals(160, PlaybackRefusalLog.answerText("<title>${"x".repeat(500)}</title>").length)
        assertFalse(PlaybackRefusalLog.answerText("<title>Bearer abcdef refused</title>").contains("abcdef"))
    }

    @Test
    fun `a json 429 keeps only its message, not a nested account`() {
        server.enqueue(answer(
            429,
            """{"account":{"name":"viewer_one","plan":"pro"},"pin":"1234","error":"Too many requests"}""",
            "Content-Type" to "application/json"
        ))
        get()
        val line = lines.single()
        assertTrue(line, "page=[Too many requests]" in line)
        assertFalse(line, "viewer_one" in line || "1234" in line || "pro" in line)
    }
}
