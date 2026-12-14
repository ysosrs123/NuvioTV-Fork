package com.nuvio.tv.core.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OpenSubtitlesHasherTest {

    private lateinit var server: MockWebServer
    private lateinit var scope: CoroutineScope
    private var nowMs = 1_000_000L

    @Before
    fun setUp() {
        OpenSubtitlesHasher.clearCache()
        OpenSubtitlesHasher.clockMs = { nowMs }
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        scope.cancel()
        server.shutdown()
        OpenSubtitlesHasher.clearCache()
    }

    @Test
    fun `a link that gave no hash is not tried again for two minutes`() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(200)
        }
        val url = server.url("/refused.mkv").toString()
        assertNull(OpenSubtitlesHasher.computeWithin(url, emptyMap(), 5_000L, scope) { OkHttpClient() })
        assertEquals(1, server.requestCount)

        nowMs += 60_000L
        val started = System.nanoTime()
        assertNull(OpenSubtitlesHasher.computeWithin(url, emptyMap(), 5_000L, scope) { OkHttpClient() })
        assertTrue((System.nanoTime() - started) / 1_000_000 < 100)
        assertEquals(1, server.requestCount)

        nowMs += 61_000L
        assertNull(OpenSubtitlesHasher.computeWithin(url, emptyMap(), 5_000L, scope) { OkHttpClient() })
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `closing the player scope cancels the request and is not held as a failure`() = runBlocking {
        val gate = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                gate.await(5, TimeUnit.SECONDS)
                return MockResponse().setResponseCode(404)
            }
        }
        val url = server.url("/closed.mkv").toString()
        val playerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        assertNull(OpenSubtitlesHasher.computeWithin(url, emptyMap(), 200L, playerScope) { OkHttpClient() })
        playerScope.cancel()
        gate.countDown()

        val file = PatternFile(1_000_000L)
        server.dispatcher = file
        val again = OpenSubtitlesHasher.computeWithin(url, emptyMap(), 5_000L, scope) { OkHttpClient() }
        assertEquals("c53aaa1e941294e3", again?.hash)
    }

    @Test
    fun `hash of a patterned file matches the reference`() {
        val size = 1_000_000L
        val head = ByteArray(65536) { pattern(it.toLong()) }
        val tail = ByteArray(65536) { pattern(size - 65536 + it) }
        assertEquals("c53aaa1e941294e3", OpenSubtitlesHasher.hashOf(size, head, tail))
    }

    @Test
    fun `word sums wrap at 64 bits`() {
        val ones = ByteArray(65536) { 0xFF.toByte() }
        assertEquals("000000000002cd40", OpenSubtitlesHasher.hashOf(200_000L, ones, ones))
    }

    @Test
    fun `an all-zero file hashes to its size, files over 4 GB included`() {
        val zeros = ByteArray(65536)
        assertEquals("00000001000100a8", OpenSubtitlesHasher.hashOf(4_295_033_000L, zeros, zeros))
    }

    @Test
    fun `a file smaller than one chunk is read whole for both ends and its last word is zero padded`() {
        val small = smallFile()
        assertEquals("3d86d62770c21059", OpenSubtitlesHasher.hashOf(1001L, small, small))
    }

    @Test
    fun `two range requests give the reference hash and the result is cached per link`() = runBlocking {
        val file = PatternFile(1_000_000L)
        server.dispatcher = file
        val url = server.url("/movie.mkv").toString()

        val result = OpenSubtitlesHasher.computeWithin(url, emptyMap(), 5_000L, scope) { OkHttpClient() }

        assertEquals("c53aaa1e941294e3", result?.hash)
        assertEquals(1_000_000L, result?.fileSize)
        assertEquals(listOf("bytes=0-65535", "bytes=934464-999999"), file.ranges)
        assertEquals(result, OpenSubtitlesHasher.computeWithin(url, emptyMap(), 5_000L, scope) { OkHttpClient() })
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `a small file needs one request`() = runBlocking {
        val small = smallFile()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(206)
                .setHeader("Content-Range", "bytes 0-1000/1001")
                .setBody(Buffer().write(small))
        }
        val result = OpenSubtitlesHasher.computeWithin(server.url("/s.mp4").toString(), emptyMap(), 5_000L, scope) { OkHttpClient() }
        assertEquals("3d86d62770c21059", result?.hash)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `a host that ignores the range gives no hash`() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) =
                MockResponse().setResponseCode(200).setBody(Buffer().write(ByteArray(200_000)))
        }
        assertNull(OpenSubtitlesHasher.computeWithin(server.url("/a.mkv").toString(), emptyMap(), 5_000L, scope) { OkHttpClient() })
    }

    @Test
    fun `a reply for the wrong window gives no hash`() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(206)
                .setHeader("Content-Range", "bytes 0-65535/1000000")
                .setBody(Buffer().write(ByteArray(65536)))
        }
        assertNull(OpenSubtitlesHasher.computeWithin(server.url("/b.mkv").toString(), emptyMap(), 5_000L, scope) { OkHttpClient() })
    }

    @Test
    fun `a slow host does not hold the subtitle fetch past the wait`() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                Thread.sleep(1_000)
                return MockResponse().setResponseCode(404)
            }
        }
        val started = System.nanoTime()
        assertNull(OpenSubtitlesHasher.computeWithin(server.url("/c.mkv").toString(), emptyMap(), 200L, scope) { OkHttpClient() })
        assertTrue((System.nanoTime() - started) / 1_000_000 < 900)
    }

    @Test
    fun `only plain http files are hashed`() {
        assertTrue(OpenSubtitlesHasher.canHash("https://cdn.example.com/dl/abc/Movie.2024.2160p.mkv?token=1"))
        assertTrue(OpenSubtitlesHasher.canHash("http://192.168.1.20:8096/Videos/1/stream?static=true"))
        assertFalse(OpenSubtitlesHasher.canHash("https://cdn.example.com/hls/master.m3u8?x=1"))
        assertFalse(OpenSubtitlesHasher.canHash("https://cdn.example.com/dash/manifest.mpd"))
        assertFalse(OpenSubtitlesHasher.canHash("http://127.0.0.1:11470/abc/0"))
        assertFalse(OpenSubtitlesHasher.canHash("http://localhost:8080/file.mkv"))
        assertFalse(OpenSubtitlesHasher.canHash("file:///sdcard/Movies/a.mkv"))
        assertFalse(OpenSubtitlesHasher.canHash("content://media/external/video/1"))
    }

    private class PatternFile(private val size: Long) : Dispatcher() {
        val ranges = mutableListOf<String>()

        override fun dispatch(request: RecordedRequest): MockResponse {
            val range = request.getHeader("Range").orEmpty()
            synchronized(ranges) { ranges += range }
            val (from, to) = range.removePrefix("bytes=").split("-").map { it.toLong() }
            val last = minOf(to, size - 1)
            val body = ByteArray((last - from + 1).toInt()) { pattern(from + it) }
            return MockResponse().setResponseCode(206)
                .setHeader("Content-Range", "bytes $from-$last/$size")
                .setBody(Buffer().write(body))
        }
    }

    private companion object {
        fun pattern(index: Long): Byte = ((index * 31 + 7) % 251).toByte()
        fun smallFile() = ByteArray(1001) { ((it * 13) % 256).toByte() }
    }
}
