package com.nuvio.tv.ui.components

import androidx.media3.common.Player
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrailerStoppedTest {
    @Test
    fun `a trailer that plays to the end has stopped`() {
        assertTrue(trailerStoppedForGood(owner = true, showing = true, playbackState = Player.STATE_ENDED, playWhenReady = true, failed = false))
    }

    @Test
    fun `the idle dimmer stopping the player mid-trailer ends it for the page too`() {
        // The dimmer pauses and stops the shared player but leaves this screen as its owner.
        assertTrue(trailerStoppedForGood(owner = true, showing = true, playbackState = Player.STATE_IDLE, playWhenReady = false, failed = false))
    }

    @Test
    fun `a screen that gave the player up is not told`() {
        assertFalse(trailerStoppedForGood(owner = false, showing = true, playbackState = Player.STATE_IDLE, playWhenReady = false, failed = false))
        assertFalse(trailerStoppedForGood(owner = false, showing = true, playbackState = Player.STATE_ENDED, playWhenReady = true, failed = false))
    }

    @Test
    fun `a failed load is left to the error path`() {
        assertFalse(trailerStoppedForGood(owner = true, showing = true, playbackState = Player.STATE_IDLE, playWhenReady = true, failed = true))
    }

    @Test
    fun `a paused trailer at its end and a trailer no longer shown are not ended again`() {
        assertFalse(trailerStoppedForGood(owner = true, showing = true, playbackState = Player.STATE_ENDED, playWhenReady = false, failed = false))
        assertFalse(trailerStoppedForGood(owner = true, showing = false, playbackState = Player.STATE_IDLE, playWhenReady = false, failed = false))
    }

    @Test
    fun `buffering and playing are not an end`() {
        assertFalse(trailerStoppedForGood(owner = true, showing = true, playbackState = Player.STATE_BUFFERING, playWhenReady = true, failed = false))
        assertFalse(trailerStoppedForGood(owner = true, showing = true, playbackState = Player.STATE_READY, playWhenReady = true, failed = false))
    }
}
