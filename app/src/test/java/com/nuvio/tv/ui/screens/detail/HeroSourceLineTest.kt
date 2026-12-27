package com.nuvio.tv.ui.screens.detail

import com.nuvio.tv.data.local.StreamAutoPlayMode
import org.junit.Assert.assertEquals
import org.junit.Test

class HeroSourceLineTest {
    @Test fun `source line needs pre-search and an auto-play mode other than manual`() {
        for (mode in StreamAutoPlayMode.entries) {
            assertEquals(mode != StreamAutoPlayMode.MANUAL, heroSourceLineOn(true, mode))
            assertEquals(false, heroSourceLineOn(false, mode))
        }
    }

    @Test fun `a focused episode answers the line only when the line is about it`() {
        assertEquals(true, answersHeroLine(focusedEpisode = false, key = "e1", heroKey = null))
        assertEquals(false, answersHeroLine(focusedEpisode = true, key = "e2", heroKey = "e1"))
        assertEquals(true, answersHeroLine(focusedEpisode = true, key = "e1", heroKey = "e1"))
        assertEquals(false, answersHeroLine(focusedEpisode = true, key = "e1", heroKey = null))
    }

    @Test
    fun `the row follows the search and the badges switch`() {
        assertEquals(HeroSourceRow.BADGES, heroSourceRowFor(true, StreamAutoPlayMode.FIRST_STREAM, badges = true))
        assertEquals(HeroSourceRow.SIGN, heroSourceRowFor(true, StreamAutoPlayMode.FIRST_STREAM, badges = false))
        assertEquals(HeroSourceRow.OFF, heroSourceRowFor(true, StreamAutoPlayMode.MANUAL, badges = true))
        assertEquals(HeroSourceRow.OFF, heroSourceRowFor(false, StreamAutoPlayMode.FIRST_STREAM, badges = true))
    }

    @org.junit.Test
    fun `a length that arrives late ranks again, the same one twice does nothing`() {
        org.junit.Assert.assertEquals(PrefetchChange.TITLE, prefetchChange("a", null, null, null))
        org.junit.Assert.assertNull(prefetchChange("a", null, "a", null))
        org.junit.Assert.assertEquals(PrefetchChange.LENGTH, prefetchChange("a", 45L, "a", null))
        org.junit.Assert.assertNull(prefetchChange("a", 45L, "a", 45L))
        org.junit.Assert.assertEquals(PrefetchChange.LENGTH, prefetchChange("a", 47L, "a", 45L))
        org.junit.Assert.assertEquals("another title of the same length", PrefetchChange.TITLE, prefetchChange("b", 45L, "a", 45L))
        org.junit.Assert.assertEquals("asked again after the line was cleared", PrefetchChange.TITLE, prefetchChange("a", 45L, null, 45L))
    }
}
