package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.data.local.StatsPanelCorner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StatsCornerLayoutTest {
    private val nbsp = ' '

    @Test
    fun `units stay with their numbers`() {
        assertEquals("CLL 617 · FALL 496 · MDL 1001${nbsp}nits".replace(" · ", " ·$nbsp"),
            statsWrapFriendly("CLL 617 · FALL 496 · MDL 1001 nits"))
        assertEquals("Java 114/384${nbsp}MB ·${nbsp}native 1205${nbsp}MB", statsWrapFriendly("Java 114/384 MB · native 1205 MB"))
        assertEquals("drift avg 25${nbsp}ms/s ·${nbsp}max 40", statsWrapFriendly("drift avg 25 ms/s · max 40"))
        assertEquals("98.5${nbsp}s ahead", statsWrapFriendly("98.5 s ahead"))
    }

    @Test
    fun `clock and data rate units stay with their numbers`() {
        assertEquals("2.40${nbsp}GHz ·${nbsp}cap 2.40${nbsp}GHz", statsWrapFriendly("2.40 GHz · cap 2.40 GHz"))
        assertEquals("640${nbsp}kbps", statsWrapFriendly("640 kbps"))
        assertEquals("-3${nbsp}dB", statsWrapFriendly("-3 dB"))
    }

    @Test
    fun `the title side follows the layout direction even when its details line fills the width`() {
        assertTrue(titleBlockOnLeft(rightToLeft = false))
        assertFalse(titleBlockOnLeft(rightToLeft = true))
        val rtlTitle = ControlsTitleBlock(clearancePx = 500f, onLeft = titleBlockOnLeft(rightToLeft = true))
        val bottomStartInRtlIsRight = StatsPanelCorner.BOTTOM_START.isOnLeft(rightToLeft = true)
        assertEquals(510f, statsTitleClearance(bottomStartInRtlIsRight, rtlTitle, 10f), 0f)
    }

    @Test
    fun `a narrow button row is on the side it sits nearer to`() {
        assertFalse(controlsBlockOnLeft(left = 3000f, right = 3780f, rootWidth = 3840f))
        assertTrue(controlsBlockOnLeft(left = 60f, right = 840f, rootWidth = 3840f))
        val buttons = ControlsTitleBlock(clearancePx = 260f, onLeft = false)
        assertEquals(272f, statsTitleClearance(panelOnLeft = false, title = buttons, gapPx = 12f), 0f)
    }

    @Test
    fun `a line never ends on the separator`() {
        val wrapped = statsWrapFriendly("3840×2160 · 23.976 fps · dolby-vision")
        assertEquals("3840×2160 ·${nbsp}23.976${nbsp}fps ·${nbsp}dolby-vision", wrapped)
        assertFalse(wrapped.contains("· "))
    }

    @Test
    fun `words that only start like a unit keep their space`() {
        assertEquals("8 sessions", statsWrapFriendly("8 sessions"))
        assertEquals("3 channels", statsWrapFriendly("3 channels"))
    }

    @Test
    fun `a bottom panel clears the title only on the title's side`() {
        val title = ControlsTitleBlock(clearancePx = 520f, onLeft = true)
        assertEquals(532f, statsTitleClearance(panelOnLeft = true, title = title, gapPx = 12f), 0f)
        assertEquals(0f, statsTitleClearance(panelOnLeft = false, title = title, gapPx = 12f), 0f)
        assertEquals(0f, statsTitleClearance(panelOnLeft = true, title = null, gapPx = 12f), 0f)
        assertEquals(0f, statsTitleClearance(panelOnLeft = true, title = title.copy(clearancePx = 0f), gapPx = 12f), 0f)
    }

    @Test
    fun `right to left titles sit on the right`() {
        val title = ControlsTitleBlock(clearancePx = 400f, onLeft = false)
        assertEquals(410f, statsTitleClearance(panelOnLeft = false, title = title, gapPx = 10f), 0f)
    }

    @Test
    fun `the title clearance wins over a lower seek bar line`() {
        val title = statsTitleClearance(panelOnLeft = true, title = ControlsTitleBlock(520f, true), gapPx = 12f)
        assertEquals(532f, statsBottomClearance(controlsPx = maxOf(180f, title), besidePx = 0f, seekPx = 0f), 0f)
    }
}
