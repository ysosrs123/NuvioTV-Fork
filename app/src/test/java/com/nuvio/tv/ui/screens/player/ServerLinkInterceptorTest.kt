package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.data.mediaserver.ServerLink
import com.nuvio.tv.data.mediaserver.ServerLinkSource
import com.nuvio.tv.ui.screens.player.RedirectHeaders.keepHeadersOnRedirect
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Test

class ServerLinkInterceptorTest {
    private val player = "https://silo.example/stream/1?st=old".toHttpUrl()
    private val renewed = "https://silo.example/stream/1?st=new".toHttpUrl()
    private val sent = mutableListOf<Request>()
    private val closed = mutableListOf<Boolean>()

    private fun watched(text: String): okhttp3.ResponseBody {
        val content = okio.Buffer().writeUtf8(text)
        val source = object : okio.ForwardingSource(content) {
            override fun close() {
                closed += true
                super.close()
            }
        }
        return source.buffer().asResponseBody(null, text.length.toLong())
    }

    private inner class Source(var next: ServerLink?) : ServerLinkSource {
        var current: ServerLink? = ServerLink(player.toString(), player, mapOf("Authorization" to "old"), replaced = false)
        var renewals = 0
        var asked: suspend () -> Unit = {}
        var length: Long? = null
        val subtitles = mutableMapOf<HttpUrl, ServerLink>()
        override fun link(url: HttpUrl) = current?.takeIf { url == player || url == it.url }
        override fun subtitleLink(url: HttpUrl) = subtitles[url]
        override suspend fun renewedLink(link: ServerLink, background: Boolean): ServerLink? {
            renewals++
            asked()
            next?.let { current = it }
            return next
        }
        override fun onLength(link: ServerLink, totalBytes: Long): Boolean {
            if (length == null) length = totalBytes
            return length == totalBytes
        }
    }

    private fun newLink() = ServerLink(player.toString(), renewed, mapOf("Authorization" to "new"), replaced = true)

    private fun client(source: Source, answer: (Request) -> Pair<Int, Long>) = OkHttpClient.Builder()
        .addInterceptor(ServerLinkInterceptor { source })
        .addInterceptor(Interceptor { chain ->
            val request = chain.request()
            sent += request
            val (code, total) = answer(request)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("x")
                .apply { if (code == 206) header("Content-Range", "bytes 100-199/$total") }
                .body(watched("body $code")).build()
        })
        .build()

    private fun OkHttpClient.read(url: HttpUrl = player): Response = newCall(
        Request.Builder().url(url).header("Range", "bytes=100-").header("Authorization", "old").build()
    ).execute()

    @Test
    fun aClosedSessionIsReplacedInsideTheSameRequest() {
        val source = Source(newLink())
        val client = client(source) { if (it.url == renewed) 206 to 1_000L else 410 to 0L }

        val response = client.read()

        assertEquals(206, response.code)
        assertEquals("body 206", response.body.string())
        assertEquals(player, response.request.url)
        assertEquals(listOf(player, renewed), sent.map { it.url })
        assertEquals("bytes=100-", sent.last().header("Range"))
        assertEquals("new", sent.last().header("Authorization"))

        client.read().close()
        assertEquals(renewed, sent.last().url)
        assertEquals(3, sent.size)
        assertEquals(1, source.renewals)
    }

    @Test
    fun withoutANewSessionTheRefusalReachesThePlayer() {
        val response = client(Source(null)) { 410 to 0L }.read()

        assertEquals(410, response.code)
        assertEquals("body 410", response.body.string())
        assertEquals(1, sent.size)
    }

    @Test
    fun aNewSessionThatIsRefusedTooIsNotReplacedAgain() {
        val source = Source(newLink())

        assertEquals(410, client(source) { 410 to 0L }.read().code)
        assertEquals(1, source.renewals)
        assertEquals(2, sent.size)
    }

    @Test
    fun anInterruptedWaitEndsAsAnIoErrorAndKeepsTheInterrupt() {
        val source = Source(newLink()).apply {
            asked = {
                Thread.currentThread().interrupt()
                kotlinx.coroutines.awaitCancellation()
            }
        }
        val client = client(source) { 410 to 0L }
        try {
            client.read()
            org.junit.Assert.fail("expected an interrupted read")
        } catch (_: java.io.InterruptedIOException) {
        }
        assertEquals(true, Thread.interrupted())
        assertEquals(true, closed.single())
    }

    @Test
    fun anUnexpectedFaultLeavesTheServersRefusal() {
        listOf(IllegalStateException("x"), kotlinx.coroutines.CancellationException("x")).forEach { fault ->
            closed.clear()
            val source = Source(newLink()).apply { asked = { throw fault } }

            val response = client(source) { 410 to 0L }.read()

            assertEquals(410, response.code)
            assertEquals("body 410", response.body.string())
            assertEquals(true, closed.single())
        }
    }

    @Test
    fun aFileOfAnotherLengthIsRefused() {
        val source = Source(newLink()).apply { length = 1_000L }

        assertEquals(410, client(source) { if (it.url == renewed) 206 to 2_000L else 410 to 0L }.read().code)
    }

    @Test
    fun otherAnswersAndOtherAddressesAreLeftAlone() {
        val source = Source(newLink())
        val client = client(source) { 503 to 0L }

        assertEquals(503, client.read().code)
        assertEquals(503, client.read("https://cdn.example/film.mkv".toHttpUrl()).code)
        assertEquals(0, source.renewals)
        assertEquals(410, client(source) { 410 to 0L }.read("https://cdn.example/film.mkv".toHttpUrl()).code)
        assertEquals(0, source.renewals)
    }

    @Test
    fun aSubtitleFollowsItsSession() {
        val old = "https://silo.example/sub/1?st=old".toHttpUrl()
        val now = "https://silo.example/sub/1?st=new".toHttpUrl()
        val source = Source(null).apply { subtitles[old] = ServerLink("k", now, emptyMap(), replaced = true) }

        client(source) { 200 to 0L }.read(old).close()

        assertEquals(now, sent.single().url)
    }

    @Test
    fun theNewSignInIsKeptWhereTheStreamsHeadersAreAddedOnEveryHop() {
        val source = Source(null).apply { current = newLink() }
        val server = okhttp3.mockwebserver.MockWebServer()
        server.enqueue(okhttp3.mockwebserver.MockResponse().setBody("film"))
        server.start()
        try {
            source.current = ServerLink(player.toString(), server.url("/"), mapOf("authorization" to "new"), replaced = true)
            OkHttpClient.Builder().addInterceptor(ServerLinkInterceptor { source })
                .keepHeadersOnRedirect(mapOf("Authorization" to "old")).build().read().close()

            assertEquals("new", server.takeRequest().getHeader("Authorization"))
        } finally {
            server.shutdown()
        }
    }
}
