package com.nuvio.tv.ui.screens.home

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModernHeroTextHeightTest {
    private val portraitScale = 0.84f * 1.08f

    private fun portraitCardHeight(widthDp: Int) = (widthDp * 3 / 2).dp * portraitScale

    private fun landscapeCardHeight(widthDp: Int) = widthDp.dp * 1.24f * 1.34f / 1.77f

    private fun heroBlock(portrait: Boolean, lines: Int, reason: Boolean = false): Dp =
        HERO_LOGO_HEIGHT + modernHeroTextUnderLogo(portrait, lines, reason)

    private fun room(screen: Dp, fraction: Float, card: Dp) =
        modernHeroTextMaxHeight(screen, modernRowsViewportHeight(screen, fraction, card))

    @Test
    fun `four lines fit at 1080p with the usual card sizes`() {
        for (width in listOf(104, 112, 120, 126, 134, 140)) {
            assertTrue(room(540.dp, 0.52f, portraitCardHeight(width)) >= heroBlock(portrait = true, lines = 4))
        }
        for (width in listOf(104, 112, 120, 126, 134, 140, 176)) {
            assertTrue(room(540.dp, 0.49f, landscapeCardHeight(width)) >= heroBlock(portrait = false, lines = 4))
        }
    }

    @Test
    fun `smaller ui scales keep four lines`() {
        for (screen in listOf(568.dp, 600.dp, 635.dp, 720.dp)) {
            assertTrue(room(screen, 0.52f, portraitCardHeight(176)) >= heroBlock(portrait = true, lines = 4))
        }
    }

    @Test
    fun `extra large cards still leave three lines`() {
        val room = room(540.dp, 0.52f, portraitCardHeight(176))
        assertTrue(room >= heroBlock(portrait = true, lines = 3))
        assertTrue(room < heroBlock(portrait = true, lines = 4, reason = true))
    }

    @Test
    fun `the facts above the description are as high as on a 1080p screenshot`() {
        val facts = modernHeroTextUnderLogo(portrait = true, lines = 3, reason = true) - 18.dp * 2 - 16.dp
        assertEquals(82.5f, facts.value, 1.5f)
    }

    @Test
    fun `the logo stays as high as ever at 1080p with the usual card sizes`() {
        for (width in listOf(104, 112, 120, 126, 134, 140)) {
            assertEquals(100f, modernHeroLogoHeight(room(540.dp, 0.52f, portraitCardHeight(width)), portrait = true).value, 0f)
        }
        for (width in listOf(104, 112, 120, 126, 134, 140, 176)) {
            assertEquals(100f, modernHeroLogoHeight(room(540.dp, 0.49f, landscapeCardHeight(width)), portrait = false).value, 0f)
        }
    }

    @Test
    fun `at the largest interface size three lines fit under a lower logo, also with the time left`() {
        val screen = 540.dp / 1.15f
        for ((portrait, room) in listOf(true to room(screen, 0.52f, portraitCardHeight(126)), false to room(screen, 0.49f, landscapeCardHeight(126)))) {
            val logo = modernHeroLogoHeight(room, portrait)
            assertTrue(logo < 100.dp)
            assertTrue(logo + modernHeroTextUnderLogo(portrait, lines = 3, reason = true) <= room + 0.01.dp)
        }
    }

    @Test
    fun `the block stays a few dp off the top edge`() {
        val rows = modernRowsViewportHeight(540.dp, 0.52f, portraitCardHeight(126))
        assertEquals((540.dp - rows - 16.dp - 4.dp).value, modernHeroTextMaxHeight(540.dp, rows).value, 0.01f)
    }

    @Test
    fun `no room gives zero rather than a negative height`() {
        assertEquals(0f, modernHeroTextMaxHeight(100.dp, 120.dp).value, 0.01f)
    }

    @Test
    fun `the logo gives up only what three lines need and never goes below its smallest height`() {
        val needed = heroBlock(portrait = true, lines = 3, reason = true)
        assertEquals(100f, modernHeroLogoHeight(needed, portrait = true).value, 0.01f)
        assertEquals(80f, modernHeroLogoHeight(needed - 20.dp, portrait = true).value, 0.01f)
        assertEquals(60f, modernHeroLogoHeight(needed - 60.dp, portrait = true).value, 0.01f)
        assertEquals(60f, modernHeroLogoHeight(0.dp, portrait = true).value, 0.01f)
    }
}
