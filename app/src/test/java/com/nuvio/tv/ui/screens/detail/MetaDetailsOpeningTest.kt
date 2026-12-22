package com.nuvio.tv.ui.screens.detail

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.tv.R
import com.nuvio.tv.core.tmdb.TmdbEnrichment
import com.nuvio.tv.core.tmdb.TmdbIdStore
import com.nuvio.tv.core.tmdb.TmdbMetadataService
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.remote.api.TmdbCreditsResponse
import com.nuvio.tv.data.remote.api.TmdbDetailsResponse
import com.nuvio.tv.data.remote.api.TmdbImagesResponse
import com.nuvio.tv.data.remote.api.TmdbMovieReleaseDatesResponse
import com.nuvio.tv.data.remote.api.TmdbVideosResponse
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.domain.model.TmdbSettings
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response

class MetaDetailsOpeningTest {

    @Test
    fun `a cached enrichment gives the title its TMDB text, artwork and credit at once`() {
        val merged = mergeEnrichment(addonMeta(), enrichment(), TmdbSettings(enabled = true), isSeries = false)

        assertEquals("TMDB title", merged.name)
        assertEquals("TMDB synopsis", merged.description)
        assertEquals(listOf("Drama"), merged.genres)
        assertEquals("backdrop.jpg", merged.background)
        assertEquals("logo.png", merged.logo)
        assertEquals(listOf("A Director"), merged.director)
        assertEquals("118", merged.runtime)
    }

    @Test
    fun `groups switched off keep the add-on's own fields`() {
        val settings = TmdbSettings(enabled = true, useArtwork = false, useBasicInfo = false, useCredits = false, useDetails = false)

        val merged = mergeEnrichment(addonMeta(), enrichment(), settings, isSeries = false)

        assertEquals("Add-on title", merged.name)
        assertEquals("Add-on synopsis", merged.description)
        assertNull(merged.background)
        assertEquals(emptyList<String>(), merged.director)
        assertNull(merged.runtime)
    }

    @Test
    fun `merging the same enrichment twice changes nothing, so the later publish redraws nothing`() {
        val settings = TmdbSettings(enabled = true)
        val once = mergeEnrichment(addonMeta(), enrichment(), settings, isSeries = false)

        assertEquals(once, mergeEnrichment(once, enrichment(), settings, isSeries = false))
    }

    @Test
    fun `a TMDB id is found in memory only, never looked up`() {
        val service = TmdbService(mockk<TmdbApi>(), mockk<TmdbIdStore>(relaxed = true))
        service.preCacheMapping("tt100", 42, "series")

        assertEquals("42", service.peekTmdbId("tt100", "series"))
        assertEquals("42", service.peekTmdbId("tt100:1:2", "tv"))
        assertNull(service.peekTmdbId("tt100", "movie"))
        assertEquals("7", service.peekTmdbId("tmdb:7", "movie"))
        assertEquals("42", service.peekTmdbId("addon-id", "tv", fallbackImdbId = "tt100"))
        assertNull(service.peekTmdbId("addon-id", "tv"))
    }

    @Test
    fun `an enrichment can be read from memory once it has been fetched`() = runTest {
        val api = mockk<TmdbApi>()
        coEvery { api.getMovieDetails(any(), any(), any()) } returns Response.success(TmdbDetailsResponse(id = 10))
        coEvery { api.getMovieCredits(any(), any(), any()) } returns Response.success(TmdbCreditsResponse())
        coEvery { api.getMovieImages(any(), any(), any()) } returns Response.success(TmdbImagesResponse())
        coEvery { api.getMovieReleaseDates(any(), any()) } returns Response.success(TmdbMovieReleaseDatesResponse())
        coEvery { api.getMovieVideos(any(), any(), any()) } returns Response.success(TmdbVideosResponse(id = 10))
        val service = TmdbMetadataService(api)

        assertNull(service.peekEnrichment("10", ContentType.MOVIE, "en"))
        val fetched = service.fetchEnrichment("10", ContentType.MOVIE, "en")

        assertSame(fetched, service.peekEnrichment("10", ContentType.MOVIE, "en"))
        assertNull(service.peekEnrichment("10", ContentType.MOVIE, "de"))
        assertNull(service.peekEnrichment("10", ContentType.SERIES, "en"))
    }

    @Test
    fun `the synopsis is as long as before, eight lines or six with the source badges`() {
        for (textLines in 1..20) for (badges in listOf(false, true)) {
            val before = minOf(textLines, if (badges) 6 else 8)
            assertTrue("$textLines lines, badges $badges", minOf(textLines, heroSynopsisLineCap(badges)) >= before)
        }
    }

    @Test
    fun `late rows never move the buttons, whatever the synopsis length`() {
        for (textScale in listOf(1f, 1.3f, 2f)) for (textLines in 0..12) for (badgesOn in listOf(false, true)) {
            val sizes = HeroSizes(textScale)
            val planned = sizes.reserve(textLines, badgesOn)
            for (credit in listOf(false, true)) for (ratings in listOf(false, true))
                for (badges in listOf(false, badgesOn)) for (secondInfoRow in listOf(false, true)) {
                    val drawn = sizes.credit(credit) + sizes.ratings(ratings) + (if (badges) sizes.source else 0.dp) +
                        sizes.synopsis(textLines, badges) + sizes.info(secondInfoRow)
                    assertTrue(
                        "scale $textScale lines $textLines credit $credit ratings $ratings badges $badges info $secondInfoRow",
                        drawn.value <= planned.value + 0.5f
                    )
                }
        }
    }

    @Test
    fun `a short synopsis does not keep eight lines free`() {
        val sizes = HeroSizes(1f)

        assertEquals(120.dp, sizes.reserve(8, badgesOn = false) - sizes.reserve(2, badgesOn = false))
    }

    @Test
    fun `the longest synopsis with every row on still leaves the logo its height above the buttons`() {
        val buttonsAndGaps = (48 + 2 * 8 + 16 + 16).dp

        assertTrue(540.dp - buttonsAndGaps - HeroSizes(1f).reserve(20, badgesOn = true) >= 100.dp)
    }

    @Test
    fun `logo, buttons and the synopsis stay on screen on every canvas, scale and text size`() {
        val canvases = listOf(960 to 540, 1024 to 768, 1280 to 720, 1920 to 1080, 854 to 480, 960 to 480)
        val scales = listOf(72, 75, 80, 85, 90, 95, 100, 105, 110, 115, 120)
        // MainActivity holds the system text size at 1.15.
        for ((_, canvasHeight) in canvases) for (percent in scales) for (textScale in listOf(1f, 1.15f)) {
            // The automatic scale passes 115 only on canvases taller than the 720 dp reference.
            if (percent > 115 && canvasHeight <= 720) continue
            val viewport = canvasHeight.dp * (100f / percent)
            val sizes = HeroSizes(textScale)
            for (textLines in listOf(0, 1, 4, 6, 8, 20)) for (badges in listOf(false, true))
                for (captions in listOf(false, true)) for (tallTitle in listOf(false, true)) {
                    val title = if (tallTitle) 88.dp * 1.55f * textScale + 8.dp else 100.dp
                    val buttons = maxOf(48.dp, 28.dp + 20.dp * textScale) + if (captions) 16.dp * textScale + 8.dp else 0.dp
                    val text = sizes.reserve(textLines, badges)
                    val content = title + buttons + 16.dp + text + 16.dp
                    val hero = maxOf(heroMinimumHeight(viewport), content)
                    val top = hero - content
                    val buttonsBottom = top + title + buttons
                    val mix = "$canvasHeight dp at $percent %, text $textScale, $textLines lines, badges $badges, " +
                        "captions $captions, tall title $tallTitle"

                    assertTrue("$mix: title at $top", top >= 0.dp)
                    assertTrue("$mix: buttons end at $buttonsBottom of $viewport", buttonsBottom + 4.dp <= viewport)
                    val oldTop = maxOf(0.dp, 540.dp - content)
                    assertTrue("$mix: the synopsis starts lower than before", top <= oldTop)
                    if (content <= viewport) assertTrue("$mix: rows below the screen", hero <= viewport)
                }
        }
    }

    @Test
    fun `once shown the text block only grows, and it is never lower than its rows`() {
        assertEquals(400, heroBlockHeight(planned = 360, content = 340, shownBefore = 400))
        assertEquals(420, heroBlockHeight(planned = 420, content = 340, shownBefore = 400))
        assertEquals(430, heroBlockHeight(planned = 420, content = 430, shownBefore = 400))
    }

    @Test
    fun `the ratings row keeps its place while loading and gives it up when no ratings came`() {
        assertTrue(heroRatingsRowShown(loading = true, hasRatings = false))
        assertTrue(heroRatingsRowShown(loading = false, hasRatings = true))
        assertFalse(heroRatingsRowShown(loading = false, hasRatings = false))
    }

    @Test
    fun `Rate stays for the whole opening once it has been shown`() {
        assertTrue(heroRateShown(availableNow = true, availableDuringOpening = false))
        assertTrue(heroRateShown(availableNow = false, availableDuringOpening = true))
        assertFalse(heroRateShown(availableNow = false, availableDuringOpening = false))
    }

    @Test
    fun `the Play label keeps room for the episode labels on a series and Play or Resume on a film`() {
        assertEquals(
            listOf(R.string.detail_btn_next_episode to true, R.string.detail_btn_play_episode to true),
            playLabelSlotStrings(PlayLabelSlot.EPISODE)
        )
        assertEquals(
            listOf(R.string.detail_btn_play to false, R.string.detail_btn_resume to false),
            playLabelSlotStrings(PlayLabelSlot.TITLE)
        )
    }

    /** Row heights as the page draws them, with text [textScale] times the normal size. */
    private class HeroSizes(private val textScale: Float) {
        private val gap = 12.dp
        private val textLine = 20.dp * textScale
        private val smallLine = 16.dp * textScale
        private val synopsisLine = 20.dp * textScale
        val source = maxOf(24.dp, 18.dp * textScale + 4.dp) + 14.dp

        fun credit(shown: Boolean) = if (shown) textLine + gap else 0.dp
        fun ratings(shown: Boolean) = if (shown) (24 + 14).dp else 0.dp
        fun info(secondRow: Boolean) = maxOf(30.dp, textLine) + if (secondRow) 8.dp + smallLine + 8.dp else 0.dp

        fun synopsis(textLines: Int, badges: Boolean): Dp {
            if (textLines == 0) return 0.dp
            val cap = if (badges) 6 else 8
            val readMore = if (textLines > cap) 4.dp + smallLine + 16.dp else 0.dp
            return synopsisLine * minOf(textLines, cap) + readMore + gap
        }

        fun reserve(textLines: Int, badgesOn: Boolean): Dp {
            fun planned(badges: Boolean): Dp {
                if (textLines == 0) return 0.dp
                val cap = heroSynopsisLineCap(badges)
                return heroSynopsisHeight(synopsisLine * minOf(textLines, cap), textLines > cap, smallLine, gap)
            }
            return heroTextReserve(
                rowsAbove = credit(true) + ratings(true),
                sourceRow = if (badgesOn) heroSourceRowHeight(18.dp * textScale) else 0.dp,
                synopsisAlone = planned(false),
                synopsisWithSource = planned(true),
                infoHeight = heroInfoHeight(textLine, smallLine, badgePadding = 4.dp, rowGap = 8.dp)
            )
        }
    }

    private fun enrichment() = TmdbEnrichment(
        localizedTitle = "TMDB title",
        description = "TMDB synopsis",
        genres = listOf("Drama"),
        backdrop = "backdrop.jpg",
        logo = "logo.png",
        poster = null,
        directorMembers = emptyList(),
        writerMembers = emptyList(),
        castMembers = emptyList(),
        releaseInfo = null,
        rating = 7.5,
        runtimeMinutes = 118,
        director = listOf("A Director"),
        writer = emptyList(),
        productionCompanies = emptyList(),
        networks = emptyList(),
        ageRating = null,
        status = null,
        countries = null,
        language = null,
        collectionId = null,
        collectionName = null
    )

    private fun addonMeta() = Meta(
        id = "tt1",
        type = ContentType.MOVIE,
        name = "Add-on title",
        poster = null,
        posterShape = PosterShape.POSTER,
        background = null,
        logo = null,
        description = "Add-on synopsis",
        releaseInfo = "2024",
        imdbRating = null,
        genres = listOf("Drama", "Thriller"),
        runtime = null,
        director = emptyList(),
        cast = emptyList(),
        videos = emptyList(),
        country = null,
        awards = null,
        language = null,
        links = emptyList()
    )
}
