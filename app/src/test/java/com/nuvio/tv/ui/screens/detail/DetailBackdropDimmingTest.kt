package com.nuvio.tv.ui.screens.detail

import org.junit.Assert.assertEquals
import org.junit.Test

class DetailBackdropDimmingTest {
    @Test
    fun `from Home to an episode the picture starts bright and dims at once`() {
        assertEquals(0.5f, detailBackdropStart(hidden = false, pastHero = true, fromHomePicture = true), 0f)
        assertEquals(0.15f, detailBackdropAlpha(hidden = false, pastHero = true), 0f)
    }

    @Test
    fun `from the player to an episode the picture starts dimmed`() {
        assertEquals(0.15f, detailBackdropStart(hidden = false, pastHero = true, fromHomePicture = false), 0f)
    }

    @Test
    fun `at the top the picture is bright, and under a trailer it is gone`() {
        assertEquals(1f, detailBackdropStart(hidden = false, pastHero = false, fromHomePicture = false), 0f)
        assertEquals(0f, detailBackdropStart(hidden = true, pastHero = true, fromHomePicture = true), 0f)
    }
}
