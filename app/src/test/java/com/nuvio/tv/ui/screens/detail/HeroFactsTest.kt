package com.nuvio.tv.ui.screens.detail

import androidx.compose.ui.unit.dp
import com.nuvio.tv.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

class HeroFactsTest {
    @Test
    fun `a film that is out does not say so`() {
        assertNull(heroStatusRes("Released", series = false))
        assertNull(heroStatusRes(null, series = false))
        assertNull(heroStatusRes("something new", series = true))
        assertEquals(R.string.movie_status_post_production, heroStatusRes("Post Production", series = false))
        assertEquals(R.string.series_status_continuing, heroStatusRes("Returning Series", series = true))
        assertEquals(R.string.series_status_ended, heroStatusRes(" ended ", series = true))
    }

    @Test
    fun `a language code reads as a name`() {
        assertEquals("English", heroLanguageLabel("en", Locale.ENGLISH))
        assertEquals("Japanisch", heroLanguageLabel("ja", Locale.GERMAN))
        assertEquals("Brazilian", heroLanguageLabel(" Brazilian ", Locale.ENGLISH))
        assertEquals("QQ", heroLanguageLabel("qq", Locale.ENGLISH))
        assertNull(heroLanguageLabel("  ", Locale.ENGLISH))
    }

    @Test
    fun `the line keeps its order and leaves no gap`() {
        val full = heroFactTexts("2026", listOf("Drama", "Mystery", "Thriller", "Crime"), "Australia", "English")
        assertEquals(HeroFactTexts("2026", "Drama, Mystery, Thriller", "Australia  \u00B7  English"), full)
        assertEquals(HeroFactTexts("", "", "English"), heroFactTexts(" ", emptyList(), null, "English"))
        assertEquals(HeroFactTexts("", "", ""), heroFactTexts(null, emptyList(), null, null))
    }

    @Test
    fun `a release date is read with and without a time`() {
        val day = java.time.LocalDate.of(2024, 3, 15)
        assertEquals(day, heroReleaseDay("2024-03-15T00:00:00.000Z"))
        assertEquals(day, heroReleaseDay("2024-03-15"))
        assertNull(heroReleaseDay("2024"))
        assertNull(heroReleaseDay(null))
    }

    @Test
    fun `the line is as high without a rating logo as with one`() {
        assertEquals(30.dp, heroFactsHeight(20.dp))
        assertEquals(34.dp, heroFactsHeight(34.dp))
    }

    @Test
    fun `both release dates stand where they fit, else the one a viewer at home needs`() {
        val cinema = "In cinemas 25 November"
        val home = "At home from 12 February 2027"
        assertTrue(fittingDates(cinema, home, homeKnown = true) { true }.let { it.startsWith(cinema) && it.endsWith(home) })
        assertEquals(home, fittingDates(cinema, home, homeKnown = true) { false })
        assertEquals(cinema, fittingDates(cinema, "No home release date yet", homeKnown = false) { false })
        assertEquals(home, fittingDates(null, home, homeKnown = true) { false })
        assertEquals(cinema, fittingDates(cinema, null, homeKnown = false) { false })
    }
}
