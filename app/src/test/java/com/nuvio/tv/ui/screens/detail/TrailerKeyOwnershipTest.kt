package com.nuvio.tv.ui.screens.detail

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrailerKeyOwnershipTest {
    @Test
    fun `auto preview that has not shown a frame leaves keys and back to the page`() {
        assertFalse(
            trailerPreviewOwnsKeys(isTrailerPlaying = true, showTrailerControls = false, isTrailerRendered = false)
        )
    }

    @Test
    fun `auto preview on screen takes keys and back`() {
        assertTrue(
            trailerPreviewOwnsKeys(isTrailerPlaying = true, showTrailerControls = false, isTrailerRendered = true)
        )
    }

    @Test
    fun `trailer opened with the trailer button takes keys while it loads`() {
        assertTrue(
            trailerPreviewOwnsKeys(isTrailerPlaying = true, showTrailerControls = true, isTrailerRendered = false)
        )
    }

    @Test
    fun `no full-screen trailer never takes keys`() {
        assertFalse(
            trailerPreviewOwnsKeys(isTrailerPlaying = false, showTrailerControls = false, isTrailerRendered = true)
        )
    }

    @Test
    fun `one select press during an auto preview starts the film on release`() {
        assertEquals(
            AutoPreviewPlayKey.CONSUME,
            autoPreviewPlayKeyAction(true, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.ACTION_DOWN)
        )
        assertEquals(
            AutoPreviewPlayKey.PLAY,
            autoPreviewPlayKeyAction(true, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.ACTION_UP)
        )
    }

    @Test
    fun `media play during an auto preview starts the film and is not passed on`() {
        assertEquals(
            AutoPreviewPlayKey.CONSUME,
            autoPreviewPlayKeyAction(true, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.ACTION_DOWN)
        )
        assertEquals(
            AutoPreviewPlayKey.PLAY,
            autoPreviewPlayKeyAction(true, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.ACTION_UP)
        )
    }

    @Test
    fun `without an auto preview play keys go to the page as usual`() {
        assertEquals(
            AutoPreviewPlayKey.NONE,
            autoPreviewPlayKeyAction(false, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.ACTION_UP)
        )
    }

    @Test
    fun `back and arrows during an auto preview are left to the preview rules`() {
        assertEquals(
            AutoPreviewPlayKey.NONE,
            autoPreviewPlayKeyAction(true, KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_UP)
        )
        assertEquals(
            AutoPreviewPlayKey.NONE,
            autoPreviewPlayKeyAction(true, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.ACTION_DOWN)
        )
    }

    @Test
    fun `press during a preview while sources load, sources arrive at 6 s, film starts`() {
        assertEquals(
            QueuedPlayStep.WAIT,
            queuedPlayStep(isSeries = false, hasNextToWatch = false, availabilityLoaded = false, waitedMs = 0L)
        )
        assertEquals(
            QueuedPlayStep.WAIT,
            queuedPlayStep(isSeries = false, hasNextToWatch = false, availabilityLoaded = false, waitedMs = 5_900L)
        )
        assertEquals(
            QueuedPlayStep.PLAY,
            queuedPlayStep(isSeries = false, hasNextToWatch = false, availabilityLoaded = true, waitedMs = 6_000L)
        )
    }

    @Test
    fun `a series press waits for the next episode`() {
        assertEquals(
            QueuedPlayStep.WAIT,
            queuedPlayStep(isSeries = true, hasNextToWatch = false, availabilityLoaded = true, waitedMs = 6_000L)
        )
        assertEquals(
            QueuedPlayStep.PLAY,
            queuedPlayStep(isSeries = true, hasNextToWatch = true, availabilityLoaded = true, waitedMs = 6_000L)
        )
    }

    @Test
    fun `a queued press is dropped only after the hard cap`() {
        assertEquals(
            QueuedPlayStep.WAIT,
            queuedPlayStep(isSeries = false, hasNextToWatch = false, availabilityLoaded = false, waitedMs = 14_999L)
        )
        assertEquals(
            QueuedPlayStep.GIVE_UP,
            queuedPlayStep(isSeries = false, hasNextToWatch = false, availabilityLoaded = false, waitedMs = 15_000L)
        )
    }

    @Test
    fun `film auto preview on screen keeps a key holder so select still starts the film`() {
        assertTrue(trailerKeyHolderShown(isTrailerPlaying = true))
        assertTrue(
            trailerPreviewOwnsKeys(isTrailerPlaying = true, showTrailerControls = false, isTrailerRendered = true)
        )
        assertEquals(
            AutoPreviewPlayKey.PLAY,
            autoPreviewPlayKeyAction(true, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.ACTION_UP)
        )
        assertEquals(
            QueuedPlayStep.PLAY,
            queuedPlayStep(isSeries = false, hasNextToWatch = false, availabilityLoaded = true, waitedMs = 40_000L)
        )
    }

    @Test
    fun `no full-screen trailer means no key holder`() {
        assertFalse(trailerKeyHolderShown(isTrailerPlaying = false))
        assertFalse(trailerKeyHolderShown(isTrailerPlaying = true, isLoading = true))
    }

    @Test
    fun `focus goes back to play when a trailer that held focus ends`() {
        assertTrue(playFocusReturnsAfterTrailer(isTrailerPlaying = false, holderHadFocus = true))
        assertFalse(playFocusReturnsAfterTrailer(isTrailerPlaying = true, holderHadFocus = true))
        assertFalse(playFocusReturnsAfterTrailer(isTrailerPlaying = false, holderHadFocus = false))
    }

    @Test
    fun `an arrow pressed during an auto preview brings the page back`() {
        listOf(
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT
        ).forEach { assertTrue(autoPreviewDirectionWakesPage(true, it, KeyEvent.ACTION_DOWN)) }
    }

    @Test
    fun `arrow releases, other keys and opened trailers do not wake the page`() {
        assertFalse(autoPreviewDirectionWakesPage(true, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.ACTION_UP))
        assertFalse(autoPreviewDirectionWakesPage(true, KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_DOWN))
        assertFalse(autoPreviewDirectionWakesPage(true, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.ACTION_DOWN))
        assertFalse(autoPreviewDirectionWakesPage(false, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.ACTION_DOWN))
    }

    @Test
    fun `holding the arrow that woke the page is swallowed until it is released`() {
        val wake = KeyEvent.KEYCODE_DPAD_DOWN
        assertEquals(PreviewWakeKeyStep.SWALLOW, previewWakeKeyStep(wake, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.ACTION_DOWN, 1))
        assertEquals(PreviewWakeKeyStep.SWALLOW, previewWakeKeyStep(wake, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.ACTION_DOWN, 2))
        assertEquals(PreviewWakeKeyStep.RELEASE, previewWakeKeyStep(wake, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.ACTION_UP, 0))
    }

    @Test
    fun `a new press of the woken arrow after a missed release goes to the page`() {
        assertEquals(
            PreviewWakeKeyStep.CLEAR,
            previewWakeKeyStep(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.ACTION_DOWN, 0)
        )
    }

    @Test
    fun `other keys and presses after the release go to the page`() {
        assertEquals(
            PreviewWakeKeyStep.PASS,
            previewWakeKeyStep(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_DOWN, 0)
        )
        assertEquals(
            PreviewWakeKeyStep.PASS,
            previewWakeKeyStep(KeyEvent.KEYCODE_UNKNOWN, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.ACTION_DOWN, 0)
        )
        assertEquals(
            PreviewWakeKeyStep.PASS,
            previewWakeKeyStep(KeyEvent.KEYCODE_UNKNOWN, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.ACTION_UP, 0)
        )
    }

    @Test
    fun `select, enter and play keys count as play`() {
        listOf(
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        ).forEach { assertTrue(isPlayKey(it)) }
    }

    @Test
    fun `back and arrows are not play`() {
        listOf(
            KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_ESCAPE,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT
        ).forEach { assertFalse(isPlayKey(it)) }
    }
}
