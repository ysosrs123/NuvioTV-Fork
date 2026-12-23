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

    @Test
    fun `the row follows the search and the badges switch`() {
        assertEquals(HeroSourceRow.BADGES, heroSourceRowFor(true, StreamAutoPlayMode.FIRST_STREAM, badges = true))
        assertEquals(HeroSourceRow.SIGN, heroSourceRowFor(true, StreamAutoPlayMode.FIRST_STREAM, badges = false))
        assertEquals(HeroSourceRow.OFF, heroSourceRowFor(true, StreamAutoPlayMode.MANUAL, badges = true))
        assertEquals(HeroSourceRow.OFF, heroSourceRowFor(false, StreamAutoPlayMode.FIRST_STREAM, badges = true))
    }
}
