package com.nuvio.tv.data.trailer

import android.util.Log
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class InAppYouTubeExtractorRequestFlowTest {

    private val videoId = "dQw4w9WgXcQ"
    private val asked = CopyOnWriteArrayList<String>()
    private val players = CopyOnWriteArrayList<Request>()
    private val replies = mutableMapOf<String, String>()
    private var playerStatus = 200
    private var watchPages = 0
    private var watchStatus = 200
    private var refusedVisitors = emptySet<String>()
    private var gateNow = 1_000_000L

    @get:Rule
    val folder = TemporaryFolder()

    private val configFile by lazy { File(folder.root, "config.properties") }
    private val extractor = newExtractor()

    private fun newExtractor(store: YouTubeWatchConfigStore? = null) = InAppYouTubeExtractor(
        configStore = store,
        rateLimitGate = YouTubeRateLimitGate { gateNow },
        interceptor = Interceptor { chain ->
            val request = chain.request()
            when (request.url.encodedPath) {
                "/watch" -> {
                    watchPages++
                    answer(request, watchStatus, """<script>{"VISITOR_DATA":"visitor-$watchPages"}</script>""")
                }
                "/youtubei/v1/player" -> {
                    val key = YOUTUBE_CLIENTS.single { it.id == request.header("x-youtube-client-name") }.key
                    asked += key
                    players += request
                    val body = if (request.header("x-goog-visitor-id") in refusedVisitors) botCheck else replies.getValue(key)
                    answer(request, playerStatus, body)
                }
                else -> error("unexpected request ${request.url}")
            }
        }
    )

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.isLoggable(any(), any()) } returns false
        every { Log.d(any<String>(), any<String>()) } returns 0
        every { Log.w(any<String>(), any<String>()) } returns 0
    }

    @After
    fun tearDown() = unmockkStatic(Log::class)

    private fun answer(request: Request, status: Int, body: String) = Response.Builder()
        .request(request).protocol(Protocol.HTTP_1_1).code(status).message("test")
        .body(body.toResponseBody()).build()

    private fun playable(name: String) = """
        {"playabilityStatus": {"status": "OK"}, "videoDetails": {"videoId": "$videoId"},
         "streamingData": {"adaptiveFormats": [
           {"itag": 137, "url": "https://cdn.example/$name-video.mp4", "mimeType": "video/mp4; codecs=\"avc1.640028\"",
            "width": 1920, "height": 1080, "fps": 24, "bitrate": 4000000},
           {"itag": 140, "url": "https://cdn.example/$name-audio.m4a", "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"",
            "bitrate": 130000, "audioSampleRate": "44100"}]}}
    """

    private fun refusal(status: String, reason: String) =
        """{"playabilityStatus": {"status": "$status", "reason": "$reason"}}"""

    private val sessionOnly = """
        {"playabilityStatus": {"status": "OK"}, "streamingData": {
         "serverAbrStreamingUrl": "https://cdn.example/sabr", "adaptiveFormats": [{"itag": 137, "mimeType": "video/mp4"}]}}
    """

    private val botCheck = refusal("LOGIN_REQUIRED", "Sign in to confirm you�re not a bot")

    private fun extract(from: InAppYouTubeExtractor = extractor) = runBlocking { from.extractPlaybackSource(videoId) }

    private fun visitors() = players.map { it.header("x-goog-visitor-id") }

    private fun savedExtractor(): InAppYouTubeExtractor {
        val store = YouTubeWatchConfigStore(configFile)
        store.save(YouTubeWatchConfigStore.Entry("saved", System.currentTimeMillis()))
        return newExtractor(store)
    }

    private fun savedId() = YouTubeWatchConfigStore(configFile).load(Long.MAX_VALUE)?.visitorData

    private fun rest() {
        gateNow += YouTubeRateLimitGate.BOT_CHECK_COOLDOWN_MS
    }

    @Test
    fun `a playable answer needs one request, with the visitor id and no key`() {
        replies["visionos"] = playable("visionos")

        val source = extract()

        assertEquals("https://cdn.example/visionos-video.mp4", source?.videoUrl)
        assertEquals("https://cdn.example/visionos-audio.m4a", source?.audioUrl)
        assertEquals(listOf("visionos"), asked.toList())
        val sent = players.single()
        assertEquals("visitor-1", sent.header("x-goog-visitor-id"))
        assertEquals("application/json", sent.header("content-type"))
        assertEquals("POST", sent.method)
        assertNull(sent.url.queryParameter("key"))
    }

    @Test
    fun `a video the first identity refuses is taken from the next, and no further one is asked`() {
        replies["visionos"] = refusal("UNPLAYABLE", "Video unavailable")
        replies["ios_producer"] = playable("producer")

        assertEquals("https://cdn.example/producer-video.mp4", extract()?.videoUrl)
        assertEquals(listOf("visionos", "ios_producer"), asked.toList())
        assertNull(extractor.unplayableReason(videoId))
    }

    @Test
    fun `answers without direct links move on through the whole table and are no refusal`() {
        YOUTUBE_CLIENTS.forEach { replies[it.key] = sessionOnly }

        assertNull(extract())
        assertEquals(listOf("visionos", "ios_producer", "android"), asked.toList())
        assertNull(extractor.unplayableReason(videoId))
        assertFalse(extractor.isRateLimited())
    }

    @Test
    fun `the bot check stops at once and starts the pause`() {
        replies["visionos"] = refusal("LOGIN_REQUIRED", "Sign in to confirm you’re not a bot")

        assertNull(extract())
        assertEquals(listOf("visionos"), asked.toList())
        assertTrue(extractor.isBotChecked())

        assertNull(extract())
        assertEquals(1, asked.size)
    }

    @Test
    fun `a bot check from a later identity starts the same pause`() {
        replies["visionos"] = sessionOnly
        replies["ios_producer"] = refusal("LOGIN_REQUIRED", "Sign in to confirm you’re not a bot")

        assertNull(extract())
        assertEquals(listOf("visionos", "ios_producer"), asked.toList())
        assertTrue(extractor.isBotChecked())
    }

    @Test
    fun `a sign-in request gets one retry with a fresh visitor id`() {
        replies["visionos"] = refusal("LOGIN_REQUIRED", "Please sign in")

        assertNull(extract())
        assertEquals(listOf("visionos", "visionos"), asked.toList())
        assertEquals(listOf("visitor-1", "visitor-2"), players.map { it.header("x-goog-visitor-id") })
        assertEquals(YouTubeUnplayableReason.SIGN_IN_REQUIRED, extractor.unplayableReason(videoId))
        assertFalse(extractor.isBotChecked())
    }

    @Test
    fun `an age gate costs one request and keeps the visitor id`() {
        replies["visionos"] = refusal("LOGIN_REQUIRED", "Sign in to confirm your age")

        assertNull(extract())
        assertEquals(listOf("visionos"), asked.toList())
        assertEquals(1, watchPages)
        assertEquals(YouTubeUnplayableReason.AGE_RESTRICTED, extractor.unplayableReason(videoId))
        assertFalse(extractor.isRateLimited())
    }

    @Test
    fun `a video every identity refuses is unavailable`() {
        YOUTUBE_CLIENTS.forEach { replies[it.key] = refusal("ERROR", "Video unavailable") }

        assertNull(extract())
        assertEquals(3, asked.size)
        assertEquals(YouTubeUnplayableReason.UNAVAILABLE, extractor.unplayableReason(videoId))
    }

    @Test
    fun `answers about one video keep a saved visitor id`() {
        val saved = savedExtractor()
        listOf(
            refusal("ERROR", "Video unavailable"),
            refusal("LOGIN_REQUIRED", "Sign in to confirm your age"),
            sessionOnly,
            playable("other").replace(videoId, "aaaaaaaaaaa")
        ).forEach { reply ->
            YOUTUBE_CLIENTS.forEach { replies[it.key] = reply }
            assertNull(extract(saved))
        }

        assertEquals(0, watchPages)
        assertEquals(setOf<String?>("saved"), visitors().toSet())
        assertEquals("saved", savedId())
    }

    @Test
    fun `a bot check with a saved visitor id makes no second request and keeps it`() {
        val saved = savedExtractor()
        refusedVisitors = setOf("saved")

        assertNull(extract(saved))

        assertEquals(1, asked.size)
        assertEquals(0, watchPages)
        assertTrue(saved.isBotChecked())
        assertEquals("saved", savedId())
    }

    @Test
    fun `an id still refused after the rest is replaced once, and the pause starts again when that fails`() {
        val saved = savedExtractor()
        replies["visionos"] = botCheck
        extract(saved)
        rest()

        assertNull(extract(saved))
        assertEquals(listOf("saved", "saved", "visitor-1"), visitors())
        assertEquals(1, watchPages)
        assertTrue(saved.isBotChecked())

        assertNull(extract(saved))
        assertEquals(1, watchPages)
        assertEquals(3, asked.size)
    }

    @Test
    fun `a stale id recovers with the new one, which is kept`() {
        val saved = savedExtractor()
        replies["visionos"] = playable("visionos")
        refusedVisitors = setOf("saved")
        extract(saved)
        rest()

        assertEquals("https://cdn.example/visionos-video.mp4", extract(saved)?.videoUrl)
        assertFalse(saved.isRateLimited())
        assertEquals("visitor-1", savedId())
        extract(saved)
        assertEquals(listOf("saved", "saved", "visitor-1", "visitor-1"), visitors())
        assertEquals(1, watchPages)
    }

    @Test
    fun `an unavailable video with the new id ends the pause`() {
        val saved = savedExtractor()
        YOUTUBE_CLIENTS.forEach { replies[it.key] = refusal("ERROR", "Video unavailable") }
        refusedVisitors = setOf("saved")
        extract(saved)
        rest()

        assertNull(extract(saved))
        assertFalse(saved.isRateLimited())
        assertEquals(YouTubeUnplayableReason.UNAVAILABLE, saved.unplayableReason(videoId))
    }

    @Test
    fun `a watch page that fails after the rest does not ask with the refused id again`() {
        val saved = savedExtractor()
        refusedVisitors = setOf("saved")
        extract(saved)
        rest()
        listOf(500, 429).forEach { status ->
            watchStatus = status
            val before = asked.size
            assertNull(extract(saved))
            assertEquals(before + 1, asked.size)
            assertTrue(saved.isBotChecked())
            rest()
        }
        assertEquals("saved", savedId())
    }

    @Test
    fun `an id that answers again after the rest is kept, and one that worked survives failures`() {
        val saved = savedExtractor()
        replies["visionos"] = playable("visionos")
        refusedVisitors = setOf("saved")
        extract(saved)
        rest()
        refusedVisitors = emptySet()
        assertEquals("https://cdn.example/visionos-video.mp4", extract(saved)?.videoUrl)

        playerStatus = 500
        assertNull(extract(saved))
        playerStatus = 200
        refusedVisitors = setOf("saved")
        assertNull(extract(saved))

        assertEquals(0, watchPages)
        assertEquals("saved", savedId())
    }

    @Test
    fun `a failed request with a saved id that never worked asks for a fresh one`() {
        val saved = savedExtractor()
        playerStatus = 500
        YOUTUBE_CLIENTS.forEach { replies[it.key] = "{}" }

        assertNull(extract(saved))
        assertEquals(1, watchPages)
        assertEquals("visitor-1", savedId())
    }

    @Test
    fun `lookups refused together after the rest fetch one new id`() {
        val saved = savedExtractor()
        replies["visionos"] = botCheck
        extract(saved)
        rest()

        runBlocking {
            List(4) { async(Dispatchers.IO) { saved.extractPlaybackSource(videoId) } }.awaitAll()
        }

        assertEquals(1, watchPages)
        assertTrue(saved.isBotChecked())
    }

    @Test
    fun `too many requests is a rate limit, not a bot check`() {
        replies["visionos"] = "{}"
        playerStatus = 429

        assertNull(extract())
        assertEquals(1, asked.size)
        assertTrue(extractor.isRateLimited())
        assertFalse(extractor.isBotChecked())
    }
}
