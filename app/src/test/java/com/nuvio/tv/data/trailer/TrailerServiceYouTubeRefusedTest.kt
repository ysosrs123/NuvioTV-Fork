package com.nuvio.tv.data.trailer

import android.util.Log
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.data.local.TmdbSettingsDataStore
import com.nuvio.tv.data.local.TrailerSettings
import com.nuvio.tv.data.local.TrailerSettingsDataStore
import com.nuvio.tv.data.local.TrailerSource
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.remote.api.TmdbVideoResult
import com.nuvio.tv.data.remote.api.TmdbVideosResponse
import com.nuvio.tv.data.remote.api.TrailerApi
import com.nuvio.tv.domain.model.TmdbSettings
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import retrofit2.Response

class TrailerServiceYouTubeRefusedTest {

    private var nowMs = 1_800_000_000_000L
    private val clock = object : Clock() {
        override fun getZone(): ZoneId = ZoneId.of("UTC")
        override fun withZone(zone: ZoneId?): Clock = this
        override fun instant(): Instant = Instant.ofEpochMilli(nowMs)
        override fun millis(): Long = nowMs
    }
    private val tmdbApi = mockk<TmdbApi>()
    private val extractor = mockk<InAppYouTubeExtractor>()
    private val imdb = relaxedImdbResolver()
    private val tmdb = mockk<TmdbService> { every { apiKey() } returns "tmdb-key" }
    private val tmdbSettings = MutableStateFlow(TmdbSettings(language = "en", useTrailers = true))
    private val trailerSettings = MutableStateFlow(TrailerSettings())
    private val service = TrailerService(
        trailerApi = mockk<TrailerApi>(relaxed = true),
        tmdbApi = tmdbApi,
        inAppYouTubeExtractor = extractor,
        tmdbSettingsDataStore = mockk<TmdbSettingsDataStore> {
            every { settings } returns tmdbSettings
        },
        tmdbService = tmdb,
        imdbTrailerResolver = imdb,
        trailerSettingsDataStore = mockk<TrailerSettingsDataStore> {
            every { settings } returns trailerSettings
        },
        clock = clock,
        backendConfigured = false
    )

    @Before
    fun setUp() {
        TrailerPlaybackFailures.reset()
        mockkStatic(Log::class)
        every { Log.d(any<String>(), any<String>()) } returns 0
        every { Log.w(any<String>(), any<String>()) } returns 0
        every { Log.e(any<String>(), any<String>()) } returns 0
        every { Log.e(any<String>(), any<String>(), any<Throwable>()) } returns 0
        coEvery { tmdbApi.getMovieVideos(any(), any(), any()) } returns Response.success(
            TmdbVideosResponse(
                id = 1,
                results = listOf(
                    TmdbVideoResult(
                        iso6391 = "en",
                        name = "Official Trailer",
                        key = "dQw4w9WgXcQ",
                        site = "YouTube",
                        type = "Trailer",
                        official = true
                    )
                )
            )
        )
        every { extractor.isRateLimited() } returns false
        every { extractor.isBotChecked() } returns false
        every { extractor.unplayableReason(any()) } returns null
        coEvery { tmdb.tmdbToImdb(any(), any()) } answers { "tt" + firstArg<Int>().toString().padStart(7, '0') }
        coEvery { imdb.resolveFromDataService(any()) } returns null
    }

    @After
    fun tearDown() {
        TrailerPlaybackFailures.reset()
        unmockkStatic(Log::class)
    }

    private suspend fun lookup(tmdbId: String) = service.lookupTrailer("Title", "2026", tmdbId, "movie")

    private fun youTubeDemandsSignIn() {
        coEvery { extractor.extractPlaybackSource(any()) } returns null
        every { extractor.unplayableReason(any()) } returns YouTubeUnplayableReason.SIGN_IN_REQUIRED
    }

    private fun youTubeAnswers() {
        coEvery { extractor.extractPlaybackSource(any()) } returns TrailerPlaybackSource("https://cdn.example/yt.mp4")
        every { extractor.unplayableReason(any()) } returns null
    }

    @Test
    fun `YouTube is asked first and IMDb is left alone when it answers`() = runTest {
        youTubeAnswers()

        assertEquals("https://cdn.example/yt.mp4", lookup("101").source?.videoUrl)

        coVerify(exactly = 0) { imdb.resolveFromDataService(any()) }
    }

    @Test
    fun `IMDb stands in when YouTube demands a sign-in`() = runTest {
        youTubeDemandsSignIn()
        coEvery { imdb.resolveFromDataService("tt0000101") } returns TrailerPlaybackSource("https://cdn.example/imdb.mp4")

        assertEquals("https://cdn.example/imdb.mp4", lookup("101").source?.videoUrl)
    }

    @Test
    fun `IMDb's SD trailer stands in when YouTube demands a sign-in and IMDb has no HD`() = runTest {
        youTubeDemandsSignIn()
        every { imdb.lowResolutionFallback("tt0000101") } returns TrailerPlaybackSource("https://cdn.example/imdb-sd.mp4")

        assertEquals("https://cdn.example/imdb-sd.mp4", lookup("101").source?.videoUrl)
    }

    @Test
    fun `a title YouTube removed does not reach for IMDb's SD trailer`() = runTest {
        coEvery { extractor.extractPlaybackSource(any()) } returns null
        every { extractor.unplayableReason(any()) } returns YouTubeUnplayableReason.UNAVAILABLE
        every { imdb.lowResolutionFallback(any()) } returns TrailerPlaybackSource("https://cdn.example/imdb-sd.mp4")

        assertNull(lookup("101").source)
    }

    @Test
    fun `the next titles skip YouTube for ten minutes, then it is asked again`() = runTest {
        youTubeDemandsSignIn()
        lookup("101")
        coVerify(exactly = 1) { extractor.extractPlaybackSource(any()) }

        coEvery { imdb.resolveFromDataService("tt0000102") } returns TrailerPlaybackSource("https://cdn.example/imdb2.mp4")
        assertEquals("https://cdn.example/imdb2.mp4", lookup("102").source?.videoUrl)
        assertNull(lookup("103").source)
        coVerify(exactly = 1) { extractor.extractPlaybackSource(any()) }

        nowMs += 10 * 60_000L
        youTubeAnswers()
        assertEquals("https://cdn.example/yt.mp4", lookup("104").source?.videoUrl)
    }

    @Test
    fun `a bot check starts the rest and the next titles go straight to IMDb`() = runTest {
        var botChecked = false
        coEvery { extractor.extractPlaybackSource(any()) } answers {
            botChecked = true
            null
        }
        every { extractor.isRateLimited() } answers { botChecked }
        every { extractor.isBotChecked() } answers { botChecked }
        coEvery { imdb.resolveFromDataService("tt0000101") } returns TrailerPlaybackSource("https://cdn.example/imdb1.mp4")
        coEvery { imdb.resolveFromDataService("tt0000102") } returns TrailerPlaybackSource("https://cdn.example/imdb2.mp4")

        assertEquals("https://cdn.example/imdb1.mp4", lookup("101").source?.videoUrl)
        assertEquals("https://cdn.example/imdb2.mp4", lookup("102").source?.videoUrl)

        assertEquals(true, service.isYouTubeResting())
        coVerify(exactly = 1) { extractor.extractPlaybackSource(any()) }
    }

    @Test
    fun `the rest ends with the bot check and the first YouTube success clears it`() = runTest {
        var botChecked = true
        every { extractor.isRateLimited() } answers { botChecked }
        every { extractor.isBotChecked() } answers { botChecked }
        coEvery { extractor.extractPlaybackSource(any()) } returns null
        lookup("101")
        assertEquals(true, service.isYouTubeResting())

        botChecked = false
        nowMs += 10 * 60_000L
        youTubeAnswers()
        assertEquals("https://cdn.example/yt.mp4", lookup("102").source?.videoUrl)
        assertEquals(false, service.isYouTubeResting())
    }

    @Test
    fun `with TMDB trailers off IMDb still stands in for the title's own ids, without TMDB, for ten minutes`() = runTest {
        tmdbSettings.value = TmdbSettings(language = "en", useTrailers = false)
        every { extractor.isRateLimited() } returns true
        every { extractor.isBotChecked() } returns true
        coEvery { imdb.resolveFromDataService("tt0000101") } returns TrailerPlaybackSource("https://cdn.example/imdb.mp4")
        suspend fun preview(ytIds: List<String>) =
            lookupTrailerPreview(service, tmdb, "tt0000101", "movie", "Title", "2026", null, ytIds)

        assertEquals("https://cdn.example/imdb.mp4", preview(listOf("dQw4w9WgXcQ")).source?.videoUrl)
        preview(listOf("dQw4w9WgXcQ"))
        coVerify(exactly = 1) { imdb.resolveFromDataService(any()) }
        nowMs += 10 * 60_000L
        preview(listOf("dQw4w9WgXcQ"))
        coVerify(exactly = 2) { imdb.resolveFromDataService(any()) }

        assertNull(preview(emptyList()).source)
        coVerify(exactly = 0) { extractor.extractPlaybackSource(any()) }
        coVerify(exactly = 0) { tmdbApi.getMovieVideos(any(), any(), any()) }
        coVerify(exactly = 0) { tmdb.tmdbToImdb(any(), any()) }
        coVerify(exactly = 0) { tmdb.ensureTmdbId(any(), any(), any()) }
    }

    @Test
    fun `an ordinary rate limit does not start the ten minute rest`() = runTest {
        var limited = false
        coEvery { extractor.extractPlaybackSource(any()) } answers {
            limited = true
            null
        }
        every { extractor.isRateLimited() } answers { limited }

        lookup("101")
        limited = false

        assertEquals(false, service.isYouTubeResting())
    }

    @Test
    fun `a title YouTube removed asks IMDb for that title only`() = runTest {
        coEvery { extractor.extractPlaybackSource(any()) } returns null
        every { extractor.unplayableReason(any()) } returns YouTubeUnplayableReason.UNAVAILABLE

        assertNull(lookup("101").source)

        coVerify(exactly = 1) { imdb.resolveFromDataService("tt0000101") }
        youTubeAnswers()
        assertEquals("https://cdn.example/yt.mp4", lookup("102").source?.videoUrl)
    }

    private var links = 0

    private fun youTubeHandsOutLinks() {
        coEvery { extractor.extractPlaybackSource(any()) } answers {
            TrailerPlaybackSource("https://rr1.googlevideo.com/videoplayback?n=${++links}", "https://rr1.googlevideo.com/audio")
        }
    }

    private fun imdbHas(tmdbId: String) {
        coEvery { imdb.resolveFromDataService("tt0000$tmdbId") } returns
            TrailerPlaybackSource("https://cdn.example/imdb-$tmdbId.mp4")
    }

    private fun refuse(url: String) = TrailerPlaybackFailures.report(url, refused = true, nowMs = nowMs)

    private suspend fun lookupAndRefuse(tmdbId: String) = lookup(tmdbId).source!!.videoUrl.also(::refuse)

    @Test
    fun `a refused video goes to IMDb on the one retry of the same press`() = runTest {
        youTubeHandsOutLinks()
        imdbHas("101")
        val retriedAt = mutableMapOf<String, Long>()

        val refused = lookupAndRefuse("101")

        assertEquals(true, retryTrailerPreviewAfterFailure(retriedAt, "tt1", refused, nowMs))
        assertEquals("https://cdn.example/imdb-101.mp4", lookup("101").source?.videoUrl)
        coVerify(exactly = 1) { extractor.extractPlaybackSource(any()) }
    }

    @Test
    fun `a fresh link that is refused after a network failure still goes to IMDb`() = runTest {
        youTubeHandsOutLinks()
        imdbHas("101")
        val retriedAt = mutableMapOf<String, Long>()

        val first = lookup("101").source!!.videoUrl
        TrailerPlaybackFailures.report(first)
        assertEquals(true, retryTrailerPreviewAfterFailure(retriedAt, "tt1", first, nowMs))
        val fresh = lookupAndRefuse("101")

        assertEquals(true, retryTrailerPreviewAfterFailure(retriedAt, "tt1", fresh, nowMs))
        assertEquals("https://cdn.example/imdb-101.mp4", lookup("101").source?.videoUrl)
    }

    @Test
    fun `without an IMDb trailer a refused title gets one fresh link and then stops`() = runTest {
        youTubeHandsOutLinks()
        val retriedAt = mutableMapOf<String, Long>()

        val first = lookupAndRefuse("101")
        assertEquals(true, retryTrailerPreviewAfterFailure(retriedAt, "tt1", first, nowMs))
        val fresh = lookupAndRefuse("101")

        assertNotEquals(first, fresh)
        assertEquals(false, retryTrailerPreviewAfterFailure(retriedAt, "tt1", fresh, nowMs))
    }

    @Test
    fun `one refused title leaves YouTube open for the others, however often it is refused`() = runTest {
        youTubeHandsOutLinks()
        repeat(4) { lookupAndRefuse("101") }

        assertEquals(false, service.isYouTubeResting())
        assertEquals("https://rr1.googlevideo.com/videoplayback?n=5", lookup("102").source?.videoUrl)
    }

    @Test
    fun `three titles refused in a row rest YouTube for ten minutes`() = runTest {
        youTubeHandsOutLinks()
        lookupAndRefuse("101")
        lookupAndRefuse("102")
        assertEquals(false, service.isYouTubeResting())
        lookupAndRefuse("103")
        assertEquals(true, service.isYouTubeResting())

        imdbHas("104")
        assertEquals("https://cdn.example/imdb-104.mp4", lookup("104").source?.videoUrl)
        coVerify(exactly = 3) { extractor.extractPlaybackSource(any()) }

        nowMs += 10 * 60_000L
        assertEquals(false, service.isYouTubeResting())
        assertEquals("https://rr1.googlevideo.com/videoplayback?n=4", lookup("105").source?.videoUrl)
    }

    @Test
    fun `a YouTube trailer that plays clears the count, an IMDb one does not`() = runTest {
        youTubeHandsOutLinks()
        lookupAndRefuse("101")
        lookupAndRefuse("102")
        TrailerPlaybackFailures.reportPlayed(lookup("103").source!!.videoUrl)
        lookupAndRefuse("104")
        lookupAndRefuse("105")
        assertEquals(false, service.isYouTubeResting())

        TrailerPlaybackFailures.reportPlayed("https://cdn.example/imdb.mp4")
        lookupAndRefuse("106")
        assertEquals(true, service.isYouTubeResting())
    }

    @Test
    fun `a network failure is no refusal, and the failed link is not handed out again`() = runTest {
        youTubeHandsOutLinks()
        imdbHas("101")
        for (id in listOf("101", "102", "103")) TrailerPlaybackFailures.report(lookup(id).source!!.videoUrl)

        assertEquals(false, service.isYouTubeResting())
        assertEquals("https://rr1.googlevideo.com/videoplayback?n=4", lookup("101").source?.videoUrl)
        coVerify(exactly = 0) { imdb.resolveFromDataService(any()) }
    }

    @Test
    fun `a clip picked by hand is never swapped and never counts`() = runTest {
        youTubeHandsOutLinks()
        imdbHas("101")
        suspend fun clip(id: String) =
            service.lookupYouTubeTrailer("https://www.youtube.com/watch?v=$id").source!!.videoUrl

        for (id in listOf("aaaaaaaaaaa", "bbbbbbbbbbb", "ccccccccccc")) refuse(clip(id))

        assertEquals(false, service.isYouTubeResting())
        assertEquals("https://rr1.googlevideo.com/videoplayback?n=4", clip("aaaaaaaaaaa"))
        coVerify(exactly = 0) { imdb.resolveFromDataService(any()) }
    }

    @Test
    fun `a title's own refused trailer goes to IMDb on the next lookup`() = runTest {
        tmdbSettings.value = TmdbSettings(language = "en", useTrailers = false)
        youTubeHandsOutLinks()
        imdbHas("101")
        suspend fun preview() =
            lookupTrailerPreview(service, tmdb, "tt0000101", "movie", "Title", "2026", null, listOf("dQw4w9WgXcQ"))

        refuse(preview().source!!.videoUrl)

        assertEquals("https://cdn.example/imdb-101.mp4", preview().source?.videoUrl)
        assertEquals(false, service.isYouTubeResting())
    }

    @Test
    fun `with IMDb first in the settings a refused title keeps that order`() = runTest {
        trailerSettings.value = TrailerSettings(source = TrailerSource.IMDB)
        youTubeHandsOutLinks()
        coEvery { imdb.resolve(any(), any()) } returns null

        lookupAndRefuse("101")

        assertEquals("https://rr1.googlevideo.com/videoplayback?n=2", lookup("101").source?.videoUrl)
        coVerify(exactly = 2) { imdb.resolve("tt0000101", any()) }
        coVerify(exactly = 0) { imdb.resolveFromDataService(any()) }
    }

    @Test
    fun `only a 401 or 403 on YouTube's first chunk is a refusal`() {
        val link = "https://rr1---sn-a.googlevideo.com/videoplayback?expire=1"

        assertEquals(true, isFirstChunkRefusal(403, "$link&range=0-10485759", 0))
        assertEquals(true, isFirstChunkRefusal(401, link, 0))
        assertEquals(false, isFirstChunkRefusal(403, "$link&range=10485760-20971519", 0))
        assertEquals(false, isFirstChunkRefusal(403, link, 500))
        assertEquals(false, isFirstChunkRefusal(429, link, 0))
        assertEquals(false, isFirstChunkRefusal(503, link, 0))
        assertEquals(false, isFirstChunkRefusal(403, "https://imdb-video.media-imdb.com/a.mp4", 0))
        assertEquals(false, isYouTubeVideoRefusal(IllegalStateException(java.net.SocketTimeoutException())))
    }
}
