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
    fun `the text the page opened with stays when neither the add-on nor TMDB has one`() {
        val none = addonMeta().copy(description = null)
        val merged = mergeEnrichment(none, enrichment().copy(description = null), TmdbSettings(enabled = true), isSeries = false)

        assertEquals("Home text", merged.orOpeningText("Home text").description)
        assertEquals("Home text", none.copy(description = " ").orOpeningText("Home text").description)
        assertEquals("Add-on synopsis", addonMeta().orOpeningText("Home text").description)
        assertSame(none, none.orOpeningText(null))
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
    fun `whatever comes after the first frame, the buttons stay where they were`() {
        for (textScale in listOf(1f, 1.15f)) for (badges in listOf(false, true)) for (hero in listOf(470, 540)) for (lines in 0..20) {
            val sizes = HeroSizes(textScale)
            val plan = sizes.plan(lines, badges, hero.dp)
            val room = plan.height.value.toInt()
            val tops = listOf(lines, lines + 1, 20).flatMap { later ->
                listOf(false, true).map { late ->
                    val block = maxOf(room, sizes.drawn(later, badges, late, plan.maxLines).value.toInt())
                    heroColumnTop(hero, sizes.above.value.toInt() + block + 16, grown = block - room)
                }
            }
            assertEquals("scale $textScale badges $badges hero $hero lines $lines: $tops", 1, tops.distinct().size)
        }
    }

    @Test
    fun `director and ratings are in view and the title keeps its margin, for one to eight lines`() {
        // 75 percent has the full hero height, 115 percent on a 540 dp screen leaves 470.
        for (hero in listOf(540, 470)) for (textScale in listOf(1f, 1.15f)) for (badges in listOf(false, true))
            for (ratings in listOf(false, true)) for (lines in 1..8) {
                val sizes = HeroSizes(textScale)
                val plan = sizes.plan(lines, badges, hero.dp, ratings)
                val drawn = sizes.drawn(lines, badges, late = true, plan.maxLines, ratings)
                val grown = maxOf(drawn, plan.height) - plan.height
                val top = hero.dp - (sizes.above + plan.height + 16.dp)
                val mix = "$hero dp, text $textScale, badges $badges, ratings $ratings, $lines lines: $plan"

                assertTrue("$mix: title at $top", top >= 16.dp)
                assertTrue("$mix: last row $grown too low", grown <= 12.dp)
                assertEquals("$mix: cut although there is room", lines <= plan.maxLines, plan.lines == lines)
            }
    }

    @Test
    fun `a longer text starts higher and a shorter one lower`() {
        for (badges in listOf(false, true)) {
            val heights = (1..6).map { HeroSizes(1f).plan(it, badges, 540.dp).height }
            assertEquals(heights.sorted().distinct(), heights)
        }
    }

    @Test
    fun `a synopsis is shortened only as far as the screen needs`() {
        val normal = HeroSizes(1f)
        assertEquals(6, normal.plan(6, true, 540.dp).lines)
        assertEquals(8, normal.plan(8, false, 540.dp).lines)
        assertEquals(6, normal.plan(6, true, 470.dp).lines)
        assertEquals(5, normal.plan(5, true, 440.dp).lines)
        assertEquals(4, normal.plan(6, true, 440.dp).lines)
        assertEquals(6, normal.plan(6, false, 440.dp).lines)
        for (lines in 1..20) for (hero in listOf(300, 470, 540)) {
            assertTrue(HeroSizes(1.15f).plan(lines, true, hero.dp).lines >= minOf(lines, 3))
        }
    }

    @Test
    fun `the title gets its space only from room that is left, and never less than before`() {
        assertEquals(16.dp, heroTitleSpace(wanted = 32.dp, usual = 16.dp, free = 200.dp))
        assertEquals(24.dp, heroTitleSpace(wanted = 32.dp, usual = 8.dp, free = 200.dp))
        assertEquals(5.dp, heroTitleSpace(wanted = 32.dp, usual = 16.dp, free = 5.dp))
        assertEquals(0.dp, heroTitleSpace(wanted = 32.dp, usual = 16.dp, free = (-20).dp))
        for (hero in listOf(540, 470)) for (textScale in listOf(1f, 1.15f)) for (badges in listOf(false, true)) for (lines in 0..20) {
            val sizes = HeroSizes(textScale)
            val plan = sizes.plan(lines, badges, hero.dp)
            val free = hero.dp - 16.dp - sizes.above - 16.dp - plan.height
            val top = hero.dp - 16.dp - plan.height - sizes.above - heroTitleSpace(32.dp, 16.dp, free)

            assertTrue("$hero dp, text $textScale, badges $badges, $lines lines: title at $top", top >= 16.dp)
        }
        val full = HeroSizes(1f).plan(6, true, 440.dp)
        assertEquals(4, full.lines)
        assertEquals(0.dp, heroTitleSpace(32.dp, 16.dp, 440.dp - 32.dp - HeroSizes(1f).above - full.height))
    }

    @Test
    fun `a text that only runs over at the width of a cut one counts as cut`() {
        val plan = planHeroText(lines = 6, linesBesideHighlight = 7, cap = 6, room = 500.dp) { lines, cut -> 20.dp * lines + if (cut) 20.dp else 0.dp }

        assertEquals(HeroTextPlan(lines = 6, maxLines = 6, height = 140.dp), plan)
    }

    @Test
    fun `the page keeps the plan its placeholder made`() {
        val opening = HeroOpening()
        val settings = listOf<Any>(true, true)
        val placeholder = opening.planFor(settings, 300.dp) { HeroSizes(1f).plan(4, true, 540.dp) }

        assertEquals(placeholder, opening.planFor(settings, 300.dp) { HeroSizes(1f).plan(8, true, 540.dp) })
        assertEquals(150.dp, opening.planFor(settings, 150.dp) { error("made twice") }.height)
        assertEquals(HeroTextPlan(1, 6, 10.dp), opening.planFor(listOf(false, true), 300.dp) { HeroTextPlan(1, 6, 10.dp) })
    }

    @Test
    fun `the line of dates is settled once, so the title does not move for it`() {
        val recent = HeroOpening()
        assertFalse(recent.keepsDatesLine(null))
        assertTrue(recent.keepsDatesLine(true))
        assertTrue(recent.keepsDatesLine(false))
        val older = HeroOpening()
        assertFalse(older.keepsDatesLine(false))
        assertFalse(older.keepsDatesLine(true))
    }

    @Test
    fun `a late arrival goes after what is there and keeps its place`() {
        val rows = mutableListOf<String>()
        rows.arrive("credit", false)
        rows.arrive("ratings", true)
        rows.arrive("credit", true)
        rows.arrive("ratings", false)
        rows.arrive("ratings", true)

        assertEquals(listOf("ratings", "credit"), rows)
    }

    @Test
    fun `a longer text that comes late moves the page up until the last row is in view`() {
        // On these the hero is as high as the screen.
        for (hero in listOf(540, 470)) for (textScale in listOf(1f, 1.15f)) for (badges in listOf(false, true))
            for (ratings in listOf(false, true)) for (first in 1..8) for (later in 1..20) {
                val sizes = HeroSizes(textScale)
                val plan = sizes.plan(first, badges, hero.dp, ratings)
                val room = hero.dp - 16.dp - sizes.above - 16.dp
                val titleSpace = heroTitleSpace(32.dp, 16.dp, room - plan.height)
                val needed = sizes.drawn(later, badges, late = true, plan.maxLines, ratings)
                val rise = heroLateRise(needed, plan.height, room, titleSpace, below = 0.dp)
                val mix = "hero $hero, text $textScale, badges $badges, ratings $ratings, $first then $later lines"

                val titleTop = 16.dp + room - plan.height - titleSpace - rise.total + rise.fromTitle
                assertTrue("$mix: title at $titleTop", titleTop >= 15.9.dp)
                val under = needed - plan.height - rise.total
                // A first text that already filled the page has nothing to give for the Read more of a longer one.
                assertTrue("$mix: last row $under past the end of the hero", under <= 16.dp || room - plan.height < 16.dp)
                if (later <= first) assertEquals(mix, HeroLateRise.NONE, rise)
            }
    }

    @Test
    fun `the page stays where it is when the longer text has room`() {
        assertEquals(HeroLateRise.NONE, heroLateRise(needed = 312.dp, planned = 300.dp, room = 380.dp, titleSpace = 16.dp, below = 0.dp))
        assertEquals(HeroLateRise.NONE, heroLateRise(needed = 367.dp, planned = 300.dp, room = 380.dp, titleSpace = 16.dp, below = 180.dp))
        assertEquals(HeroLateRise.NONE, heroLateRise(needed = 367.dp, planned = 300.dp, room = 300.dp, titleSpace = 0.dp, below = 0.dp))
        assertEquals(HeroLateRise(50.dp, 0.dp), heroLateRise(needed = 350.dp, planned = 300.dp, room = 380.dp, titleSpace = 16.dp, below = 0.dp))
        assertEquals(HeroLateRise(80.dp, 16.dp), heroLateRise(needed = 390.dp, planned = 300.dp, room = 380.dp, titleSpace = 16.dp, below = 0.dp))
    }

    @Test
    fun `a column taller than the hero starts at its top`() {
        assertEquals(0, heroColumnTop(hero = 480, column = 600, grown = 0))
        assertEquals(20, heroColumnTop(hero = 480, column = 600, grown = 140))
    }

    @Test
    fun `the source row has its place from the start only when there is something to look for`() {
        assertTrue(heroSourceRowPlanned(HeroSourceRow.BADGES, caughtUp = false))
        assertTrue(heroSourceRowPlanned(HeroSourceRow.SIGN, caughtUp = false))
        assertFalse(heroSourceRowPlanned(HeroSourceRow.BADGES, caughtUp = true))
        assertFalse(heroSourceRowPlanned(HeroSourceRow.OFF, caughtUp = false))
    }

    @Test
    fun `Rate and trailer stand in the order they came, whichever is first`() {
        for (order in listOf(listOf("rate", "trailer"), listOf("trailer", "rate"))) {
            val buttons = mutableListOf<String>()
            for (seen in 1..2) for (button in listOf("rate", "trailer")) buttons.arrive(button, button in order.take(seen))
            assertEquals(order, buttons)
        }
    }

    @Test
    fun `with the source row or the ratings off no room is kept for them`() {
        val sizes = HeroSizes(1f)
        val all = sizes.plan(4, true, 540.dp).height

        assertEquals(sizes.source, all - sizes.plan(4, false, 540.dp).height)
        assertEquals(38.dp, all - sizes.plan(4, true, 540.dp, ratingsOn = false).height)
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
            for (textLines in listOf(0, 1, 4, 6, 8, 20)) for (badges in listOf(false, true)) for (dates in listOf(false, true))
                for (captions in listOf(false, true)) for (tallTitle in listOf(false, true)) {
                    val title = if (tallTitle) 88.dp * 1.55f * textScale + 8.dp else 100.dp
                    val buttons = maxOf(48.dp, 28.dp + 20.dp * textScale) + if (captions) 16.dp * textScale + 8.dp else 0.dp
                    val facts = sizes.facts + if (dates) 20.dp * textScale else 0.dp
                    val minimum = heroMinimumHeight(viewport)
                    val plan = sizes.plan(textLines, badges, minimum, above = title + facts + buttons + 16.dp)
                    val room = plan.height
                    val text = maxOf(room, sizes.drawn(textLines, badges, late = true, plan.maxLines))
                    val content = title + facts + buttons + 16.dp + text + 16.dp
                    val top = heroColumnTop(minimum.value.toInt(), content.value.toInt(), (text - room).value.toInt()).dp
                    val hero = maxOf(minimum, top + content)
                    val buttonsBottom = top + title + facts + buttons
                    val mix = "$canvasHeight dp at $percent %, text $textScale, $textLines lines, badges $badges, " +
                        "captions $captions, tall title $tallTitle, dates $dates"

                    assertTrue("$mix: title at $top", top >= 0.dp)
                    assertTrue("$mix: buttons end at $buttonsBottom of $viewport", buttonsBottom + 4.dp <= viewport)
                    if (title + facts + buttons + room + 32.dp <= viewport && text == room) {
                        assertTrue("$mix: rows below the screen", hero <= viewport + 1.dp)
                    }
                }
        }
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

        /** The line of facts and the gap below it. */
        val facts = heroFactsHeight(textLine) + gap

        /** Logo, facts, buttons and the gap below them. */
        val above = 100.dp + facts + heroButtonsHeight(textLine) + 16.dp

        fun plan(textLines: Int, badgesOn: Boolean, hero: Dp, ratingsOn: Boolean = true, above: Dp = this.above) =
            planHeroText(textLines, textLines, heroSynopsisLineCap(badgesOn), room = hero - 16.dp - above - 16.dp) { lines, cut ->
                block(lines, cut, badgesOn, late = true, ratingsOn)
            }

        fun drawn(textLines: Int, badgesOn: Boolean, late: Boolean, maxLines: Int, ratingsOn: Boolean = true): Dp =
            block(minOf(textLines, maxLines), textLines > maxLines, badgesOn, late, ratingsOn)

        private fun block(lines: Int, cut: Boolean, badgesOn: Boolean, late: Boolean, ratingsOn: Boolean): Dp = heroTextReserve(
            sourceRow = if (badgesOn) heroSourceRowHeight(18.dp * textScale) else 0.dp,
            synopsis = if (lines == 0) 0.dp else heroSynopsisHeight(synopsisLine * lines, cut, smallLine),
            credit = if (late) textLine + gap else 0.dp,
            ratings = if (late && ratingsOn) (24 + 14).dp else 0.dp
        )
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
