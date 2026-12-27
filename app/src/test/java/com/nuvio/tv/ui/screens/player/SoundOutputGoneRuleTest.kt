package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.ui.screens.player.SoundOutputGoneRule.Loss
import com.nuvio.tv.ui.screens.player.SoundOutputGoneRule.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundOutputGoneRuleTest {

    private fun step(
        sinceMs: Long,
        hdmiBack: Boolean,
        ownSwitchOver: Boolean = false,
        rebuilding: Boolean = false,
        routeSettling: Boolean = false
    ) = SoundOutputGoneRule.step(sinceMs, hdmiBack, ownSwitchOver, rebuilding, routeSettling)

    /** Runs the checks as the player does; [backFromMs] is when HDMI is reported again, null for never;
     *  [switchedBeforeMs] is how long before the loss Arc asked for a picture mode. */
    private fun outcome(backFromMs: Long?, switchedBeforeMs: Long? = null): Pair<Step, Long> {
        val goneAt = 100_000L
        val switchedAt = switchedBeforeMs?.let { goneAt - it } ?: 0L
        var now = 0L
        while (true) {
            now += SoundOutputGoneRule.POLL_MS
            // Android still lists the lost output for the first second.
            val back = now < 1_000L || (backFromMs != null && now >= backFromMs)
            val step = step(now, back, SoundOutputGoneRule.ownSwitchOver(goneAt + now, goneAt, switchedAt))
            if (step != Step.WAIT) return step to now
        }
    }

    @Test
    fun `a TV that was turned off keeps the film paused`() {
        assertEquals(Step.STAY_PAUSED to SoundOutputGoneRule.RETURN_WINDOW_MS, outcome(backFromMs = null))
    }

    @Test
    fun `the output still listed right after the loss does not start the film`() {
        assertEquals(Step.WAIT, step(sinceMs = 900L, hdmiBack = true))
        assertEquals(Step.WAIT, step(sinceMs = 1_999L, hdmiBack = true))
    }

    @Test
    fun `a short interruption goes on by itself`() {
        assertEquals(Step.PLAY to 2_000L, outcome(backFromMs = 1_200L))
        assertEquals(Step.PLAY to 3_500L, outcome(backFromMs = 3_400L))
        assertEquals(Step.PLAY to 12_000L, outcome(backFromMs = 12_000L))
    }

    @Test
    fun `HDMI back long after the loss leaves the film to the viewer`() {
        assertEquals(Step.STAY_PAUSED, outcome(backFromMs = 60_000L).first)
    }

    @Test
    fun `after Arc's own mode switch the film goes on even when the box never reports HDMI again`() {
        assertEquals(Step.PLAY to 5_000L, outcome(backFromMs = null, switchedBeforeMs = 0L))
    }

    @Test
    fun `a start that waited for the TV to settle is not held for the same time again`() {
        // The film starts 2 to 5 s after the request at the earliest, so a loss while it plays comes after that.
        assertEquals(Step.PLAY to 3_000L, outcome(backFromMs = null, switchedBeforeMs = 2_000L))
        assertEquals(Step.PLAY to 2_000L, outcome(backFromMs = null, switchedBeforeMs = 5_000L))
        val latest = (2_000L..SoundOutputGoneRule.OWN_SWITCH_BEFORE_MS step 250L).maxOf { before ->
            before + outcome(backFromMs = null, switchedBeforeMs = before).second
        }
        assertEquals("at the latest this long after the request", 12_000L, latest)
    }

    @Test
    fun `only a recent mode switch counts as the cause`() {
        assertFalse(SoundOutputGoneRule.causedByOwnSwitch(goneAtMs = 100_000L, switchRequestedAtMs = 0L))
        assertFalse(SoundOutputGoneRule.causedByOwnSwitch(goneAtMs = 5_000L, switchRequestedAtMs = 0L))
        assertFalse(SoundOutputGoneRule.causedByOwnSwitch(goneAtMs = 100_000L, switchRequestedAtMs = 60_000L))
        assertTrue(SoundOutputGoneRule.causedByOwnSwitch(goneAtMs = 100_000L, switchRequestedAtMs = 98_000L))
        assertTrue(SoundOutputGoneRule.causedByOwnSwitch(goneAtMs = 100_000L, switchRequestedAtMs = 101_000L))
    }

    @Test
    fun `a rebuild is waited out, also past the return window`() {
        assertEquals(Step.WAIT, step(sinceMs = 4_000L, hdmiBack = true, rebuilding = true))
        assertEquals(Step.WAIT, step(sinceMs = 20_000L, hdmiBack = true, rebuilding = true))
        assertEquals(Step.PLAY, step(sinceMs = 20_250L, hdmiBack = true))
        assertEquals(Step.STAY_PAUSED, step(sinceMs = 45_000L, hdmiBack = true, rebuilding = true))
    }

    @Test
    fun `the formats are read again first, but not for ever`() {
        assertEquals(Step.WAIT, step(sinceMs = 3_000L, hdmiBack = true, routeSettling = true))
        assertEquals(Step.PLAY, step(sinceMs = 8_000L, hdmiBack = true, routeSettling = true))
        assertEquals(Step.PLAY, step(sinceMs = 2_000L, hdmiBack = true, ownSwitchOver = true, routeSettling = true))
    }

    @Test
    fun `headphones taken off are never waited for`() {
        listOf("bluetooth_a2dp", "ble_headset", "usb_headset", "wired_headphones").forEach {
            assertEquals(it, Loss.HEADPHONES, SoundOutputGoneRule.lossOf("type:$it|name:x", onTvSet = false))
            assertEquals(it, Loss.HEADPHONES, SoundOutputGoneRule.lossOf("type:$it|name:x", onTvSet = true))
        }
    }

    @Test
    fun `HDMI, a box that calls it a speaker and an unknown output may return`() {
        listOf("type:hdmi|name:x", "type:hdmi_arc|name:x", "type:built_in_speaker|name:x", null).forEach {
            assertEquals(it.toString(), Loss.HDMI, SoundOutputGoneRule.lossOf(it, onTvSet = false))
        }
    }

    @Test
    fun `a soundbar turned off on a TV holds nothing, by ARC, eARC or optical`() {
        listOf("type:hdmi_arc|name:x", "type:hdmi_earc|name:x", "type:type_6|name:x", "type:built_in_speaker|name:x", null)
            .forEach {
                assertEquals(it.toString(), Loss.SOUND_OF_TV, SoundOutputGoneRule.lossOf(it, onTvSet = true))
            }
    }

    @Test
    fun `a party guest steps out at once, a host only once the film stays paused`() {
        assertTrue(SoundOutputGoneRule.awayAtOnce(Loss.HDMI, hostsParty = false))
        assertFalse(SoundOutputGoneRule.awayAtOnce(Loss.HDMI, hostsParty = true))
        assertTrue(SoundOutputGoneRule.awayAtOnce(Loss.HEADPHONES, hostsParty = true))
    }

    @Test
    fun `a film the viewer paused stays paused when HDMI drops`() {
        assertFalse(SoundOutputGoneRule.interrupts(wasPlaying = false, heldByArc = false))
        assertTrue(SoundOutputGoneRule.interrupts(wasPlaying = true, heldByArc = false))
        assertTrue(SoundOutputGoneRule.interrupts(wasPlaying = false, heldByArc = true))
    }

    @Test
    fun `a short HDMI drop leaves the film to the thumbnails screen, headphones pause it`() {
        assertTrue(SoundOutputGoneRule.leavesThumbnailsHold(Loss.HDMI, heldForThumbnails = true))
        assertFalse(SoundOutputGoneRule.leavesThumbnailsHold(Loss.HEADPHONES, heldForThumbnails = true))
        assertFalse(SoundOutputGoneRule.leavesThumbnailsHold(Loss.HDMI, heldForThumbnails = false))
    }
}
