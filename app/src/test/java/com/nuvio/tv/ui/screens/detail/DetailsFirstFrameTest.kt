package com.nuvio.tv.ui.screens.detail

import android.view.KeyEvent
import androidx.compose.ui.focus.FocusDirection
import com.nuvio.tv.ui.screens.home.openingFacts
import com.nuvio.tv.domain.model.ScoreSource
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.ui.screens.detail.HeroFactKind.AGE
import com.nuvio.tv.ui.screens.detail.HeroFactKind.DATE
import com.nuvio.tv.ui.screens.detail.HeroFactKind.GENRES
import com.nuvio.tv.ui.screens.detail.HeroFactKind.LAST
import com.nuvio.tv.ui.screens.detail.HeroFactKind.RUNTIME
import com.nuvio.tv.ui.screens.detail.HeroFactKind.STATUS
import com.nuvio.tv.ui.screens.home.ContinueWatchingItem
import com.nuvio.tv.ui.screens.home.HeroBackdropState
import com.nuvio.tv.ui.screens.home.NextUpInfo
import com.nuvio.tv.ui.screens.home.OpeningFacts
import com.nuvio.tv.ui.screens.home.toMeta
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailsFirstFrameTest {
    @After fun clear() { HeroBackdropState.reset() }

    private val home = OpeningFacts(
        name = "Show", genres = listOf("Drama"), releaseInfo = "2019", runtime = "45", status = "Ended", imdbRating = 8.1f
    )

    private fun poster(id: String = "tt1", name: String = "Raw", genres: List<String> = emptyList(), year: String? = null) = MetaPreview(
        id = id, type = ContentType.SERIES, name = name, poster = "p", posterShape = PosterShape.POSTER, background = "b", logo = "l",
        description = "about", releaseInfo = year, imdbRating = null, genres = genres
    )

    private val card = ContinueWatchingItem.NextUp(
        NextUpInfo(
            contentId = "tt1", contentType = "series", name = "Show", poster = null, backdrop = "b", logo = "l",
            videoId = "", season = 1, episode = 2, episodeTitle = "Episode", thumbnail = null, hasAired = true, lastWatched = 0L, sortTimestamp = 0L
        )
    )

    @Test
    fun `facts that come later join at the end of their line`() {
        val line = HeroFactLine()
        assertEquals(listOf(STATUS, RUNTIME), line.arrange(listOf(STATUS, RUNTIME), hidden = false))
        assertEquals(listOf(STATUS, RUNTIME, AGE, LAST), line.arrange(listOf(AGE, STATUS, RUNTIME, LAST), hidden = false))
        assertTrue(line.isLate(AGE))
        assertFalse(line.isLate(RUNTIME))
    }

    @Test
    fun `a fact that has faded in does not do so again`() {
        val line = HeroFactLine()
        line.arrange(listOf(STATUS), hidden = false)
        line.arrange(listOf(AGE, STATUS), hidden = false)
        assertTrue(line.isLate(AGE))
        line.arrived(AGE)
        assertFalse(line.isLate(AGE))
        assertEquals(listOf(STATUS, AGE), line.arrange(listOf(AGE, STATUS), hidden = false))
        assertFalse(line.isLate(AGE))
    }

    @Test
    fun `the date and the genres keep the words they were seen with`() {
        val line = HeroFactLine()
        assertEquals("2018", line.words(DATE, "2018", hidden = true))
        assertEquals("", line.words(GENRES, "", hidden = false))
        assertEquals("2019", line.words(DATE, "2019", hidden = false))
        assertEquals("2019", line.words(DATE, "2019 - Present", hidden = false))
        assertEquals("Drama", line.words(GENRES, "Drama", hidden = false))
        assertEquals("Drama", line.words(GENRES, "", hidden = false))
    }

    @Test
    fun `a score TMDB gave the list stays when the details bring another one`() {
        val line = HeroFactLine()
        assertEquals(7.4f, line.tmdbScore(7.4f, hidden = false))
        assertEquals(7.4f, line.tmdbScore(null, hidden = false))
        assertEquals(7.5f, line.tmdbScore(7.5f, hidden = false))
        assertNull(HeroFactLine().tmdbScore(null, hidden = false))
        assertNull(HeroFactLine().apply { tmdbScore(7.4f, hidden = true) }.tmdbScore(null, hidden = false))
    }

    @Test
    fun `an early press is kept only where it leads somewhere`() {
        assertEquals(FocusDirection.Down, earlyWay(KeyEvent.KEYCODE_DPAD_DOWN, rtl = false))
        assertEquals(FocusDirection.Right, earlyWay(KeyEvent.KEYCODE_DPAD_RIGHT, rtl = false))
        assertNull(earlyWay(KeyEvent.KEYCODE_DPAD_LEFT, rtl = false))
        assertEquals(FocusDirection.Left, earlyWay(KeyEvent.KEYCODE_DPAD_LEFT, rtl = true))
        assertNull(earlyWay(KeyEvent.KEYCODE_DPAD_UP, rtl = false))
    }

    @Test
    fun `a line that nobody has seen yet takes its usual order`() {
        val line = HeroFactLine()
        line.arrange(listOf(STATUS, RUNTIME), hidden = true)
        assertEquals(listOf(AGE, STATUS, RUNTIME), line.arrange(listOf(AGE, STATUS, RUNTIME), hidden = false))
        assertFalse(line.isLate(AGE))
    }

    @Test
    fun `a line that was empty at first is not late`() {
        val line = HeroFactLine()
        line.arrange(emptyList(), hidden = false)
        assertEquals(listOf(AGE, RUNTIME), line.arrange(listOf(AGE, RUNTIME), hidden = false))
        assertFalse(line.isLate(RUNTIME))
    }

    @Test
    fun `the page keeps what it opened with until TMDB answers, then its own details win`() {
        val addon = OpeningFacts(name = "Show", genres = listOf("Raw"), releaseInfo = "2019-", ageRating = "M").toMeta("tt1", "series", null, null)

        val first = addon.withOpening(home, keepShown = true)
        assertEquals(listOf("Drama"), first.genres)
        assertEquals("2019", first.releaseInfo)
        assertEquals("45", first.runtime)
        assertEquals("M", first.ageRating)

        val last = addon.withOpening(home)
        assertEquals(listOf("Raw"), last.genres)
        assertEquals("2019-", last.releaseInfo)
        assertEquals("Ended", last.status)
        assertEquals(8.1f, last.imdbRating)
        assertSame(addon, addon.withOpening(null))
    }

    @Test
    fun `a score never changes hands without its source`() {
        val opened = OpeningFacts(name = "Show", imdbRating = 7.4f, scoreSource = ScoreSource.TMDB)
        val rated = OpeningFacts(name = "Show", imdbRating = 8.1f, scoreSource = ScoreSource.IMDB).toMeta("tt1", "series", null, null)
        val unrated = OpeningFacts(name = "Show").toMeta("tt1", "series", null, null)
        fun score(meta: com.nuvio.tv.domain.model.Meta) = meta.imdbRating to meta.scoreSource

        assertEquals(7.4f to ScoreSource.TMDB, score(rated.withOpening(opened, keepShown = true)))
        assertEquals(8.1f to ScoreSource.IMDB, score(rated.withOpening(opened)))
        assertEquals(7.4f to ScoreSource.TMDB, score(unrated.withOpening(opened)))
        assertEquals("an opening without a score takes nothing away", 8.1f to ScoreSource.IMDB,
            score(rated.withOpening(OpeningFacts("Show", scoreSource = ScoreSource.TMDB), keepShown = true)))
        assertEquals(7.4f to ScoreSource.TMDB, score(opened.toMeta("tt1", "series", null, null)))
        assertEquals(opened, opened.toMeta("tt1", "series", null, null).openingFacts())

        val list = poster().copy(imdbRating = 7.4f, scoreSource = ScoreSource.TMDB)
        val fuller = poster().copy(imdbRating = 8.1f, scoreSource = ScoreSource.IMDB)
        assertEquals(ScoreSource.IMDB, list.openingFacts(fuller).scoreSource)
        assertEquals(7.4f to ScoreSource.TMDB, list.openingFacts(poster().copy(imdbRating = null)).let { it.imdbRating to it.scoreSource })
    }

    @Test
    fun `a poster hands over its facts, the fuller ones first`() {
        HeroBackdropState.updateForPoster(poster(year = "2019"), enriched = poster(name = "Show", genres = listOf("Drama")))
        val facts = HeroBackdropState.takeOpeningFacts("tt1", "series")!!
        assertEquals("Show", facts.name)
        assertEquals(listOf("Drama"), facts.genres)
        assertEquals("2019", facts.releaseInfo)
        assertNull(HeroBackdropState.takeOpeningFacts("tt1", "series"))
    }

    @Test
    fun `another title never gets the facts, nor does one opened without any`() {
        HeroBackdropState.updateForPoster(poster())
        assertNull(HeroBackdropState.takeOpeningFacts("tt2", "series"))
        HeroBackdropState.updateForPoster(poster())
        HeroBackdropState.updateForTitle("tt1", "series", "b")
        assertNull(HeroBackdropState.takeOpeningFacts("tt1", "series"))
    }

    @Test
    fun `a card hands over the show's own description, or none`() {
        HeroBackdropState.updateForCard(card, home to "The show")
        assertEquals(home, HeroBackdropState.takeOpeningFacts("tt1", "series"))
        assertEquals("The show", HeroBackdropState.takeOpeningText("tt1", "series"))

        HeroBackdropState.updateForCard(card)
        assertEquals(OpeningFacts("Show"), HeroBackdropState.takeOpeningFacts("tt1", "series"))
        assertNull(HeroBackdropState.takeOpeningText("tt1", "series"))
    }

    @Test
    fun `what comes after the details leaves the page alone`() {
        val details = home.toMeta("tt1", "series", null, null)
        val open = MetaDetailsUiState(isLoading = false, meta = details, isInLibrary = true)
        val late: MetaDetailsUiState.() -> MetaDetailsUiState = { copy(opening = details, isInLibrary = false) }

        assertSame(open, open.whileOpening(late))
        val reloading = open.copy(isLoading = true)
        assertSame(reloading, reloading.whileOpening(late))
        val failed = MetaDetailsUiState(isLoading = false, error = "no")
        assertSame(failed, failed.whileOpening(late))
        assertEquals(details, MetaDetailsUiState().whileOpening(late).opening)
    }

    @Test
    fun `play has the focus once after the opening, and only when the opening was shown`() {
        val opening = HeroOpening()
        assertFalse(opening.takePlayFocus())
        opening.shownBeforeDetails(source = true)
        assertTrue(opening.factsShown && opening.sourceShown)
        assertTrue(opening.takePlayFocus())
        assertFalse(opening.takePlayFocus())
    }
}
