package com.nuvio.tv.ui.screens.player

import androidx.media3.common.MimeTypes
import com.nuvio.tv.core.share.ShareUse
import com.nuvio.tv.data.local.PlayerControlAction
import okhttp3.EventListener
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchElsewhereRulesTest {
    private val link = "https://example.com/a/film.mkv?k=1"

    @Test fun `one plain file over http can be shared`() {
        assertTrue(filmCanBeShared(link, null, encrypted = false, inParts = false))
        assertTrue(filmCanBeShared("http://127.0.0.1:5000/stream", MimeTypes.VIDEO_MATROSKA, encrypted = false, inParts = false))
        assertTrue(filmCanBeShared("https://example.com/download?file=a.m3u8", null, encrypted = false, inParts = false))
    }

    @Test fun `playlists, encrypted films, films in parts and other addresses can't`() {
        listOf(MimeTypes.APPLICATION_M3U8, MimeTypes.APPLICATION_MPD, MimeTypes.APPLICATION_SS).forEach {
            assertFalse(it, filmCanBeShared(link, it, encrypted = false, inParts = false))
        }
        assertFalse(filmCanBeShared("https://example.com/a/index.M3U8?k=1", null, encrypted = false, inParts = false))
        assertFalse(filmCanBeShared("https://example.com/a/film.mpd", null, encrypted = false, inParts = false))
        assertFalse(filmCanBeShared(link, null, encrypted = true, inParts = false))
        assertFalse(filmCanBeShared(link, null, encrypted = false, inParts = true))
        listOf("", "torrent://abc", "file:///a.mkv").forEach { assertFalse(it, filmCanBeShared(it, null, encrypted = false, inParts = false)) }
    }

    @Test fun `the button shows only when the film can be shared`() {
        fun available(can: Boolean) = playerControlAvailability(PlayerUiState(), PlaybackTimelineState(duration = 90_000), nativeVideoSelected = false, canWatchElsewhere = can)
        assertTrue(PlayerControlAction.WATCH_ELSEWHERE in available(true))
        assertEquals(available(true) - PlayerControlAction.WATCH_ELSEWHERE, available(false))
    }

    @Test fun `one note at a time, a refusal first`() {
        assertEquals(WatchElsewhereNote.REFUSED, watchElsewhereNote(ShareUse(1, refused = true), insideBox = true, large = true))
        assertEquals(WatchElsewhereNote.STAY_OPEN, watchElsewhereNote(ShareUse(1), insideBox = true, large = true))
        assertEquals(WatchElsewhereNote.WATCHING, watchElsewhereNote(ShareUse(1), insideBox = false, large = true))
        assertEquals(WatchElsewhereNote.LARGE, watchElsewhereNote(ShareUse(), insideBox = false, large = true))
        assertNull(watchElsewhereNote(ShareUse(), insideBox = false, large = false))
        assertEquals("the picked file is what matters", WatchElsewhereNote.PICKED, watchElsewhereNote(ShareUse(1), insideBox = false, large = true, picked = true))
        assertEquals(WatchElsewhereNote.REFUSED, watchElsewhereNote(ShareUse(1, refused = true), insideBox = false, large = true, picked = true))
    }

    private class Chain(private val asked: Request, private val answer: () -> okhttp3.Response) : okhttp3.Interceptor.Chain {
        override fun request() = asked
        override fun proceed(request: Request) = answer()
        override fun connection(): okhttp3.Connection? = null
        override fun call(): okhttp3.Call = error("not used")
        override fun connectTimeoutMillis() = 0
        override fun readTimeoutMillis() = 0
        override fun writeTimeoutMillis() = 0
        override fun withConnectTimeout(timeout: Int, unit: java.util.concurrent.TimeUnit) = this
        override fun withReadTimeout(timeout: Int, unit: java.util.concurrent.TimeUnit) = this
        override fun withWriteTimeout(timeout: Int, unit: java.util.concurrent.TimeUnit) = this
    }

    /** A server that takes the connection and never says a word. */
    private fun cancelReaches(scheme: String, step: (Request) -> Unit) {
        java.net.ServerSocket(0, 5, java.net.InetAddress.getByName("127.0.0.1")).use { silent ->
            val calls = com.nuvio.tv.core.share.ShareCalls()
            val request = Request.Builder().url("$scheme://127.0.0.1:${silent.localPort}/film.mkv").tag(com.nuvio.tv.core.share.ShareCalls::class.java, calls).build()
            val waiting = Thread { runCatching { step(request) } }.apply { isDaemon = true; start() }
            silent.soTimeout = 5_000
            silent.accept().use {
                it.soTimeout = 5_000
                assertTrue("it has asked", it.getInputStream().read() >= 0)
                assertTrue("it waits for an answer", waiting.isAlive)
                val from = System.nanoTime()
                calls.cancel()
                waiting.join(5_000)
                assertFalse("still waiting", waiting.isAlive)
                assertTrue((System.nanoTime() - from) / 1_000_000 < 3_000)
            }
        }
    }

    @Test fun `ending a transfer reaches the request a fallback has started`() {
        cancelReaches("http") { PlayerPlaybackNetworking.sharedFilmClientFor(it.url.toString(), emptyMap()).newCall(it).execute().close() }
        cancelReaches("http") { request ->
            PlayerPlaybackNetworking.sharedFilmTlsRepeat.intercept(Chain(request) { throw javax.net.ssl.SSLException("broken") }).close()
        }
        cancelReaches("https") { request ->
            val http2 = PlayerPlaybackNetworking.sharedFilmClientFor(request.url.toString(), emptyMap()).interceptors.last()
            http2.intercept(Chain(request) {
                okhttp3.Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1).code(426).message("Upgrade Required")
                    .body(okhttp3.ResponseBody.create(null, ByteArray(0))).build()
            }).close()
        }
    }

    @Test fun `a request added after the end is cancelled at once`() {
        val calls = com.nuvio.tv.core.share.ShareCalls()
        calls.cancel()
        val late = okhttp3.OkHttpClient().newCall(Request.Builder().url("http://127.0.0.1:9/").build())
        calls.add(late)
        assertTrue(late.isCanceled())
    }

    @Test fun `the shared film leaves its buffers to the kernel`() {
        val client = PlayerPlaybackNetworking.sharedFilmClientFor(link, emptyMap())
        assertSame(com.nuvio.tv.core.network.NoDelaySocketFactory, client.socketFactory)
    }

    @Test fun `the shared film goes out like the player's, outside its log`() {
        val first = MockWebServer()
        val second = MockWebServer()
        try {
            first.start(); second.start()
            first.enqueue(MockResponse().setResponseCode(302).addHeader("Location", second.url("/film.mkv")))
            second.enqueue(MockResponse().setBody("film"))
            val url = first.url("/film.mkv").toString()
            val client = PlayerPlaybackNetworking.sharedFilmClientFor(url, mapOf("Referer" to "https://example.com/", "Range" to "bytes=5-", "Authorization" to "secret"))
            val request = Request.Builder().url(url).header("Range", "bytes=0-").build()
            assertSame(EventListener.NONE, client.eventListenerFactory.create(client.newCall(request)))
            assertEquals("film", client.newCall(request).execute().use { it.body!!.string() })
            first.takeRequest()
            val seen = second.takeRequest()
            assertEquals("https://example.com/", seen.getHeader("Referer"))
            assertEquals("bytes=0-", seen.getHeader("Range"))
            assertNull("a login stays with its own server", seen.getHeader("Authorization"))
            assertEquals(PlayerMediaSourceFactory.DEFAULT_USER_AGENT, seen.getHeader("User-Agent"))
        } finally {
            first.shutdown(); second.shutdown()
        }
    }
}
