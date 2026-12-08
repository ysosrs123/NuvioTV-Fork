package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PictureHostTest {
    private val healthy = PictureHost.State(
        hasView = true,
        attached = true,
        boundToPlayer = true,
        surfaceValid = true,
        width = 3840,
        height = 2160,
        rendered = 0,
        skipped = 0,
        dropped = 0,
    )

    @Test
    fun `a view on screen with a surface and nothing skipped is left alone`() {
        assertFalse(PictureHost.needsRebuild(healthy))
    }

    @Test
    fun `late frames with a surface are a decoder matter, not a view matter`() {
        assertFalse(PictureHost.needsRebuild(healthy.copy(dropped = 300)))
    }

    @Test
    fun `no view is rebuilt`() {
        assertTrue(PictureHost.needsRebuild(healthy.copy(hasView = false)))
    }

    @Test
    fun `a view that never reached the screen is rebuilt`() {
        assertTrue(PictureHost.needsRebuild(healthy.copy(attached = false)))
    }

    @Test
    fun `a view showing another player is rebuilt`() {
        assertTrue(PictureHost.needsRebuild(healthy.copy(boundToPlayer = false)))
    }

    @Test
    fun `a view without a surface is rebuilt`() {
        assertTrue(PictureHost.needsRebuild(healthy.copy(surfaceValid = false)))
    }

    @Test
    fun `every frame skipped and none shown is rebuilt even when the view looks right`() {
        assertTrue(PictureHost.needsRebuild(healthy.copy(skipped = 447)))
    }

    @Test
    fun `skips with drops beside them are a decoder catching up, not a missing surface`() {
        assertFalse(PictureHost.needsRebuild(healthy.copy(skipped = 40, dropped = 12)))
    }

    @Test
    fun `skips after a first picture are not a missing surface`() {
        assertFalse(PictureHost.needsRebuild(healthy.copy(rendered = 120, skipped = 3)))
    }

    @Test
    fun `the report line carries the player and every count`() {
        assertEquals(
            "picture_host player=1f view=true attached=false bound=true surface=false size=0x0 " +
                "rendered=0 skipped=447 dropped=0",
            PictureHost.line(
                healthy.copy(attached = false, surfaceValid = false, width = 0, height = 0, skipped = 447),
                playerId = 31,
            )
        )
    }
}
