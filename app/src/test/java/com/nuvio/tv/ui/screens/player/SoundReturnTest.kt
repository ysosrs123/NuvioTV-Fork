package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.ui.screens.player.SoundReturn.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundReturnTest {

    private fun SoundReturn.Ticker.playing(times: Int): List<Action> =
        List(times) { tick(sameStream = true, soundStillOff = true, playing = true, mayRebuild = true) }

    @Test
    fun `the sound comes back after fifteen seconds of playing`() {
        val ticker = SoundReturn.Ticker()

        assertEquals(listOf(Action.WAIT, Action.WAIT, Action.REBUILD), ticker.playing(3))
    }

    @Test
    fun `a pause, a seek or buffering starts the fifteen seconds over`() {
        val ticker = SoundReturn.Ticker()
        ticker.playing(2)

        repeat(120) { assertEquals(Action.WAIT, ticker.tick(true, true, playing = false, mayRebuild = false)) }

        assertEquals(listOf(Action.WAIT, Action.WAIT, Action.REBUILD), ticker.playing(3))
    }

    @Test
    fun `an output that is not there yet also starts the count over`() {
        val ticker = SoundReturn.Ticker()
        ticker.playing(2)
        assertEquals(Action.WAIT, ticker.tick(true, true, playing = true, mayRebuild = false))

        assertEquals(listOf(Action.WAIT, Action.WAIT, Action.REBUILD), ticker.playing(3))
    }

    @Test
    fun `another link or sound already back stops the checks`() {
        assertEquals(Action.STOP, SoundReturn.Ticker().tick(sameStream = false, soundStillOff = true, playing = true, mayRebuild = true))
        assertEquals(Action.STOP, SoundReturn.Ticker().tick(sameStream = true, soundStillOff = false, playing = true, mayRebuild = true))
    }

    @Test
    fun `checks give up after the overall limit however long it sits paused`() {
        val ticker = SoundReturn.Ticker()
        repeat(SoundReturn.MAX_CHECKS) { ticker.tick(true, true, playing = false, mayRebuild = false) }

        assertEquals(Action.STOP, ticker.tick(true, true, playing = true, mayRebuild = true))
    }

    @Test
    fun `after one return that fails the sound stays off for the stream`() {
        val played = mutableSetOf("link")
        val tried = mutableSetOf<String>()

        assertTrue(SoundReturn.tries("link" in played, "link" in tried))
        tried += "link"
        assertFalse(SoundReturn.tries("link" in played, "link" in tried))
        assertFalse(SoundReturn.tries(audioPlayedBefore = false, alreadyTried = false))
    }

    @Test
    fun `any output Android reports counts, Bluetooth and USB included`() {
        assertTrue(SoundReturn.outputReady(liveBitstream = true, routeKey = null))
        assertTrue(SoundReturn.outputReady(liveBitstream = false, routeKey = "type:bluetooth_a2dp"))
        assertTrue(SoundReturn.outputReady(liveBitstream = false, routeKey = "type:usb_headset"))
        assertFalse(SoundReturn.outputReady(liveBitstream = false, routeKey = null))
    }
}
