package com.nuvio.tv.core.scout

import com.nuvio.tv.core.poster.CustomPosterScreen
import com.nuvio.tv.core.poster.withCustomPosterUrl
import com.nuvio.tv.core.scout.ask.AskItem
import com.nuvio.tv.core.scout.ask.toMeta
import com.nuvio.tv.core.scout.ask.toSaved
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.ui.screens.scout.ask.askVoiceShouldStop
import com.nuvio.tv.ui.screens.scout.ask.joinAskWords
import com.nuvio.tv.ui.screens.scout.ask.unquoted
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ScoutArtworkTest {
    private val pattern = "https://art.example/{imdb_id}/poster.jpg"

    private fun title(imdb: String? = null) = MetaPreview(
        id = "tmdb:157336",
        type = ContentType.MOVIE,
        rawType = "movie",
        name = "Interstellar",
        poster = "https://image.tmdb.org/t/p/w500/a.jpg",
        posterShape = PosterShape.POSTER,
        background = "https://image.tmdb.org/t/p/w1280/b.jpg",
        logo = null,
        description = null,
        releaseInfo = "2014",
        imdbRating = null,
        genres = emptyList(),
        imdbId = imdb
    )

    @Test
    fun addonArtReplacesTheTmdbArtAndKeepsWhatItLacks() {
        val shown = title().withChosenArt("tt0816692", "https://addon/p.jpg", null, "https://addon/l.png", "169", listOf("Sci-Fi"))
        assertEquals("https://addon/p.jpg", shown.poster)
        assertEquals("https://image.tmdb.org/t/p/w1280/b.jpg", shown.background)
        assertEquals("https://addon/l.png", shown.logo)
        assertEquals("tt0816692", shown.imdbId)
        assertEquals("169", shown.runtime)
    }

    @Test
    fun blankAddonArtIsIgnored() {
        assertEquals(title().poster, title().withChosenArt(null, " ", "", "").poster)
    }

    @Test
    fun customAddressWinsOverEverythingAndKeepsAFallback() {
        val shown = title().withChosenArt("tt0816692", "https://addon/p.jpg", null, null).withCustomPosterUrl(pattern)
        assertEquals("https://art.example/tt0816692/poster.jpg", shown.poster)
        assertEquals("https://addon/p.jpg", shown.rawPosterUrl)
    }

    @Test
    fun savedRowKeepsTheChosenArtNotTheCustomAddress() {
        val shown = title("tt0816692").withCustomPosterUrl(pattern)
        val back = AskItem(shown, "why").toSaved().toMeta()
        assertEquals(title().poster, back.poster)
        assertEquals("tt0816692", back.imdbId)
        assertEquals("https://art.example/tt0816692/poster.jpg", back.withCustomPosterUrl(pattern).poster)
    }

    private fun artwork(enabled: Set<CustomPosterScreen>, pattern: String = this.pattern): ScoutArtwork {
        val layout = mockk<LayoutPreferenceDataStore> {
            every { customPosterUrlPattern } returns flowOf(pattern)
            every { customPosterEnabledScreens } returns flowOf(enabled)
        }
        val tmdb = mockk<TmdbService> {
            coEvery { tmdbToImdb(157336, any()) } returns "tt0816692"
            coEvery { tmdbToImdb(1, any()) } returns null
        }
        val own = mockk<ScoutAddonArt> { coEvery { forItems(any()) } answers { firstArg() } }
        return ScoutArtwork(tmdb, mockk(), mockk(), layout, { mockk() }, own)
    }

    private val drawn = listOf(
        ScoutPosterTitle("movie:157336", "tmdb:157336", false, "Interstellar", "https://image.tmdb.org/a.jpg"),
        ScoutPosterTitle("tt0137523", "tt0137523", false, "Fight Club", null),
        ScoutPosterTitle("tv:1", "tmdb:1", true, "No IMDb id", "https://image.tmdb.org/c.jpg")
    )

    @Test
    fun titlesScoutDrawsItselfTakeTheCustomAddressWhereThereIsOne() = runBlocking {
        assertEquals(
            mapOf("movie:157336" to "https://art.example/tt0816692/poster.jpg", "tt0137523" to "https://art.example/tt0137523/poster.jpg"),
            artwork(setOf(CustomPosterScreen.COLLECTIONS)).posters(drawn, CustomPosterScreen.COLLECTIONS)
        )
    }

    @Test
    fun withoutACustomAddressForTheScreenNothingChanges() = runBlocking {
        assertEquals(emptyMap<String, String>(), artwork(setOf(CustomPosterScreen.HOME)).posters(drawn, CustomPosterScreen.COLLECTIONS))
        assertEquals(emptyMap<String, String>(), artwork(CustomPosterScreen.ALL, pattern = "").posters(drawn, CustomPosterScreen.COLLECTIONS))
    }

    private fun followed(news: Flow<Unit>, pattern: String, art: (List<MetaPreview>) -> List<MetaPreview>): Flow<Map<String, String>> {
        val layout = mockk<LayoutPreferenceDataStore> {
            every { customPosterUrlPattern } returns flowOf(pattern)
            every { customPosterEnabledScreens } returns flowOf(CustomPosterScreen.ALL)
        }
        val tmdb = mockk<TmdbService> { coEvery { tmdbToImdb(any(), any()) } returns "tt0816692" }
        val own = mockk<ScoutAddonArt> {
            every { changes } returns news
            coEvery { forItems(any()) } answers { art(firstArg()) }
        }
        return ScoutArtwork(tmdb, mockk(), mockk(), layout, { mockk() }, own)
            .postersAsTheyCome(drawn.take(1), CustomPosterScreen.COLLECTIONS)
    }

    @Test
    fun anAddonsPosterShowsAsSoonAsItHasComeIn() = runTest(UnconfinedTestDispatcher()) {
        val news = MutableSharedFlow<Unit>()
        var addonPoster: String? = null
        val seen = mutableListOf<Map<String, String>>()
        backgroundScope.launch {
            followed(news, "") { items -> items.map { it.copy(poster = addonPoster ?: it.poster) } }.collect { seen += it }
        }
        runCurrent()
        assertEquals(listOf(emptyMap<String, String>()), seen)
        addonPoster = "https://addon/p.jpg"
        news.emit(Unit)
        runCurrent()
        assertEquals(listOf(emptyMap(), mapOf("movie:157336" to "https://addon/p.jpg")), seen)
    }

    @Test
    fun aFailedLookUpKeepsThePostersShown() = runTest(UnconfinedTestDispatcher()) {
        val news = MutableSharedFlow<Unit>()
        var asked = 0
        val seen = mutableListOf<Map<String, String>>()
        backgroundScope.launch {
            followed(news, pattern) { items -> if (++asked == 1) items else error("offline") }.collect { seen += it }
        }
        runCurrent()
        news.emit(Unit)
        runCurrent()
        assertEquals(2, asked)
        assertEquals(listOf(mapOf("movie:157336" to "https://art.example/tt0816692/poster.jpg")), seen)
    }

    @Test
    fun voiceKeepsListeningThroughShortPauses() {
        assertFalse(askVoiceShouldStop(keepGoing = true, hasWords = true, quietMs = 2_000, tooLong = false))
        assertTrue(askVoiceShouldStop(keepGoing = true, hasWords = true, quietMs = 5_000, tooLong = false))
        assertFalse(askVoiceShouldStop(keepGoing = true, hasWords = false, quietMs = 5_000, tooLong = false))
        assertTrue(askVoiceShouldStop(keepGoing = true, hasWords = false, quietMs = 10_000, tooLong = false))
        assertTrue(askVoiceShouldStop(keepGoing = true, hasWords = true, quietMs = 0, tooLong = true))
        assertTrue(askVoiceShouldStop(keepGoing = false, hasWords = false, quietMs = 0, tooLong = false))
    }

    @Test
    fun wordsAddUpAcrossPauses() {
        assertEquals("I want a series that teenagers like", joinAskWords("I want a series", "that teenagers like"))
        assertEquals("just this", joinAskWords("", "just this"))
        assertEquals("just this", joinAskWords("just this", " "))
    }

    @Test
    fun starterTextsLoseTheirQuotesInAnyLanguage() {
        assertEquals("Films like Inception", unquoted("\"Films like Inception\""))
        assertEquals("寒い場所", unquoted("「寒い場所」"))
        assertEquals("Filme wie Inception", unquoted("„Filme wie Inception“"))
    }
}
