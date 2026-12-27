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
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import retrofit2.Response

class TrailerServiceLanguageFallbackTest {

    private val nowMs = 1_800_000_000_000L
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

    private fun service(language: String, source: TrailerSource = TrailerSource.YOUTUBE) = TrailerService(
        trailerApi = mockk<TrailerApi>(relaxed = true),
        tmdbApi = tmdbApi,
        inAppYouTubeExtractor = extractor,
        tmdbSettingsDataStore = mockk<TmdbSettingsDataStore> {
            every { settings } returns MutableStateFlow(TmdbSettings(language = language, useTrailers = true))
        },
        tmdbService = tmdb,
        imdbTrailerResolver = imdb,
        trailerSettingsDataStore = mockk<TrailerSettingsDataStore> {
            every { settings } returns MutableStateFlow(TrailerSettings(source = source))
        },
        clock = clock,
        backendConfigured = false
    )

    private fun video(key: String, lang: String, type: String = "Trailer") = TmdbVideoResult(
        iso6391 = lang,
        name = "$type $key",
        key = key,
        site = "YouTube",
        type = type,
        official = true
    )

    private fun tmdbHas(language: String, vararg videos: TmdbVideoResult) {
        coEvery { tmdbApi.getMovieVideos(any(), any(), language) } returns
            Response.success(TmdbVideosResponse(id = 1, results = videos.toList()))
    }

    private fun youTubePlays(vararg keys: String) {
        coEvery { extractor.extractPlaybackSource(any()) } answers {
            val url = firstArg<String>()
            keys.firstOrNull { url.endsWith(it) }?.let { TrailerPlaybackSource("https://cdn.example/$it.mp4") }
        }
    }

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.d(any<String>(), any<String>()) } returns 0
        every { Log.w(any<String>(), any<String>()) } returns 0
        every { Log.e(any<String>(), any<String>()) } returns 0
        every { Log.e(any<String>(), any<String>(), any<Throwable>()) } returns 0
        every { extractor.isRateLimited() } returns false
        every { extractor.isBotChecked() } returns false
        every { extractor.unplayableReason(any()) } returns YouTubeUnplayableReason.UNAVAILABLE
        coEvery { tmdb.tmdbToImdb(any(), any()) } answers { "tt" + firstArg<Int>().toString().padStart(7, '0') }
        coEvery { imdb.resolveFromDataService(any()) } returns null
        coEvery { imdb.resolve(any(), any()) } returns null
    }

    @After
    fun tearDown() = unmockkStatic(Log::class)

    @Test
    fun `an English trailer plays when every German one is refused`() = runTest {
        tmdbHas("de-DE", video("deTrailer01", "de"), video("deTrailer02", "de"))
        tmdbHas("en-US", video("enTrailer01", "en"))
        youTubePlays("enTrailer01")

        val result = service("de-DE").lookupTrailer("Title", "2026", "101", "movie")

        assertEquals("https://cdn.example/enTrailer01.mp4", result.source?.videoUrl)
        coVerify(exactly = 0) { imdb.resolveFromDataService(any()) }
    }

    @Test
    fun `a German trailer that plays keeps English unasked`() = runTest {
        tmdbHas("de-DE", video("deTrailer01", "de"))
        tmdbHas("en-US", video("enTrailer01", "en"))
        youTubePlays("deTrailer01")

        val result = service("de-DE").lookupTrailer("Title", "2026", "101", "movie")

        assertEquals("https://cdn.example/deTrailer01.mp4", result.source?.videoUrl)
        coVerify(exactly = 0) { tmdbApi.getMovieVideos(any(), any(), "en-US") }
    }

    @Test
    fun `without a trailer from Spain the one from Mexico plays and English stays unasked`() = runTest {
        coEvery { tmdbApi.getMovieVideos(any(), any(), "es", "es-ES,es-MX") } returns Response.success(
            TmdbVideosResponse(id = 1, results = listOf(video("mxTrailer01", "es").copy(iso31661 = "MX")))
        )
        tmdbHas("en-US", video("enTrailer01", "en"))
        youTubePlays("mxTrailer01", "enTrailer01")

        val result = service("es").lookupTrailer("Title", "2026", "101", "movie")

        assertEquals("https://cdn.example/mxTrailer01.mp4", result.source?.videoUrl)
        coVerify(exactly = 0) { tmdbApi.getMovieVideos(any(), any(), "en-US") }
    }

    @Test
    fun `a video already tried in German is not tried again in English`() = runTest {
        tmdbHas("de-DE", video("sharedKey01", "de"))
        tmdbHas("en-US", video("sharedKey01", "en"))
        youTubePlays()

        service("de-DE").lookupTrailer("Title", "2026", "101", "movie")

        coVerify(exactly = 1) { extractor.extractPlaybackSource(match { it.endsWith("sharedKey01") }) }
    }

    @Test
    fun `IMDb plays when neither German nor English plays`() = runTest {
        tmdbHas("de-DE", video("deTrailer01", "de"))
        tmdbHas("en-US", video("enTrailer01", "en"))
        youTubePlays()
        coEvery { imdb.resolveFromDataService("tt0000101") } returns TrailerPlaybackSource("https://cdn.example/imdb.mp4")

        val result = service("de-DE").lookupTrailer("Title", "2026", "101", "movie")

        assertEquals("https://cdn.example/imdb.mp4", result.source?.videoUrl)
    }

    @Test
    fun `IMDb plays for an English viewer when every YouTube trailer is refused`() = runTest {
        tmdbHas("en-US", video("enTrailer01", "en"), video("enTrailer02", "en"))
        youTubePlays()
        coEvery { imdb.resolveFromDataService("tt0000101") } returns TrailerPlaybackSource("https://cdn.example/imdb.mp4")

        val result = service("en").lookupTrailer("Title", "2026", "101", "movie")

        assertEquals("https://cdn.example/imdb.mp4", result.source?.videoUrl)
        coVerify(exactly = 1) { tmdbApi.getMovieVideos(any(), any(), "en-US") }
    }

    @Test
    fun `a rate limit stops the English round`() = runTest {
        tmdbHas("de-DE", video("deTrailer01", "de"))
        tmdbHas("en-US", video("enTrailer01", "en"))
        youTubePlays()
        every { extractor.unplayableReason(any()) } returns null
        every { extractor.isRateLimited() } returnsMany listOf(false, true)

        service("de-DE").lookupTrailer("Title", "2026", "101", "movie")

        coVerify(exactly = 0) { tmdbApi.getMovieVideos(any(), any(), "en-US") }
    }

    @Test
    fun `no trailer anywhere stays an empty slot without asking IMDb`() = runTest {
        tmdbHas("de-DE")
        tmdbHas("en-US")
        youTubePlays()

        val result = service("de-DE").lookupTrailer("Title", "2026", "101", "movie")

        assertNull(result.source)
        coVerify(exactly = 0) { imdb.resolveFromDataService(any()) }
    }

    @Test
    fun `German videos that are not trailers still lead to the English trailer`() = runTest {
        tmdbHas("de-DE", video("deFeature01", "de", type = "Featurette"))
        tmdbHas("en-US", video("enTrailer01", "en"))
        youTubePlays("enTrailer01")

        val result = service("de-DE").lookupTrailer("Title", "2026", "101", "movie")

        assertEquals("https://cdn.example/enTrailer01.mp4", result.source?.videoUrl)
    }

    @Test
    fun `a refused title is not tried again on the next visit`() = runTest {
        tmdbHas("de-DE", video("deTrailer01", "de"))
        tmdbHas("en-US", video("enTrailer01", "en"))
        youTubePlays()
        val service = service("de-DE")

        service.lookupTrailer("Title", "2026", "101", "movie")
        service.lookupTrailer("Title", "2026", "101", "movie")

        coVerify(exactly = 2) { extractor.extractPlaybackSource(any()) }
        coVerify(exactly = 1) { imdb.resolveFromDataService(any()) }
    }

    @Test
    fun `with IMDb trailers on, English YouTube follows a German refusal`() = runTest {
        tmdbHas("de-DE", video("deTrailer01", "de"))
        tmdbHas("en-US", video("enTrailer01", "en"))
        youTubePlays("enTrailer01")

        val result = service("de-DE", TrailerSource.IMDB).lookupTrailer("Title", "2026", "101", "movie")

        assertEquals("https://cdn.example/enTrailer01.mp4", result.source?.videoUrl)
        coVerify(exactly = 1) { imdb.resolve("tt0000101", "movie") }
        coVerify(exactly = 0) { imdb.resolveFromDataService(any()) }
    }
}
