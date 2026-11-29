package com.nuvio.tv.core.player

import com.nuvio.tv.ui.screens.detail.trailerHoldsDimOff
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrailerDimHoldTest {
    private fun mayEngage(trailerWatched: Boolean, playbackActive: Boolean = false, idleMs: Long = 130_000L) =
        screensaverMayEngage(
            overlayVisible = false,
            windowFocused = true,
            playbackActive = playbackActive,
            trailerWatched = trailerWatched,
            idleMs = idleMs,
            timeoutMs = 120_000L
        )

    @Test
    fun `a trailer opened with the Trailer button holds the dim off`() {
        assertTrue(trailerHoldsDimOff(isTrailerPlaying = true, showTrailerControls = true))
        assertFalse(mayEngage(trailerWatched = true))
    }

    @Test
    fun `an auto preview and a background trailer leave the dim to its timer`() {
        assertFalse(trailerHoldsDimOff(isTrailerPlaying = true, showTrailerControls = false))
        assertFalse(trailerHoldsDimOff(isTrailerPlaying = false, showTrailerControls = false))
        assertTrue(mayEngage(trailerWatched = false))
    }

    @Test
    fun `without a watched trailer the dim waits for the timeout as before`() {
        assertFalse(mayEngage(trailerWatched = false, idleMs = 119_000L))
        assertFalse(mayEngage(trailerWatched = false, playbackActive = true))
    }
}
