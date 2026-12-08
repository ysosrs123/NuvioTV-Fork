package com.nuvio.tv.ui.screens.player

import androidx.media3.common.C
import com.nuvio.tv.ui.screens.player.AfrHdmiSoundGap.Reason
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AfrHdmiSoundGapTest {

    private val soundbar = setOf(C.ENCODING_AC3, C.ENCODING_E_AC3, C.ENCODING_E_AC3_JOC, C.ENCODING_DOLBY_TRUEHD)
    private val part = setOf(C.ENCODING_AC3)

    @After
    fun tearDown() = AfrHdmiSoundGap.forgetSeenDrop()

    /** Runs the wait on a fake clock; [output] gives the formats listed at a time since the start. */
    private fun waitOn(
        before: Set<Int> = soundbar,
        switched: Boolean = true,
        droppedBefore: Boolean = false,
        output: (Long) -> Set<Int>
    ): AfrHdmiSoundGap.Outcome = runBlocking {
        var t = 1_000L
        val start = t
        AfrHdmiSoundGap.awaitIfDropped(
            switchedThisStart = switched,
            before = before,
            requestedAtElapsed = start - 200,
            read = { output(t - start) },
            clock = { t },
            sleep = { t += it },
            droppedBefore = droppedBefore
        )
    }

    @Test
    fun holds_onlyWhenThisStartSwitchedAndTheFormatsWentAway() {
        assertTrue(AfrHdmiSoundGap.shouldHold(switchedThisStart = true, before = soundbar, now = emptySet()))
        assertFalse(AfrHdmiSoundGap.shouldHold(switchedThisStart = true, before = soundbar, now = soundbar))
        assertFalse(AfrHdmiSoundGap.shouldHold(switchedThisStart = false, before = soundbar, now = emptySet()))
        assertFalse(AfrHdmiSoundGap.shouldHold(switchedThisStart = true, before = emptySet(), now = emptySet()))
    }

    @Test
    fun noWait_reasonsForTheLog() {
        val noSwitch = waitOn(switched = false) { emptySet() }
        assertEquals(Reason.NO_MODE_CHANGE, noSwitch.reason)
        assertEquals(0L, noSwitch.waitedMs)
        assertEquals(Reason.NO_BITSTREAM_BEFORE, waitOn(before = emptySet()) { emptySet() }.reason)
        val kept = waitOn { soundbar }
        assertEquals(Reason.FORMATS_KEPT, kept.reason)
        assertEquals(0L, kept.waitedMs)
    }

    @Test
    fun fullReturn_isTakenOnceItHoldsForTheConfirmTime() {
        val out = waitOn { ms -> if (ms < 1_500) emptySet() else soundbar }
        assertEquals(Reason.RETURNED, out.reason)
        assertEquals(1_500L + AfrHdmiSoundGap.FULL_CONFIRM_MS, out.waitedMs)
        assertEquals(soundbar, out.formats)
    }

    @Test
    fun partialReturn_settlesAfterTheGrace() {
        val out = waitOn { ms -> if (ms < 1_000) emptySet() else part }
        assertEquals(Reason.PARTIAL_SETTLED, out.reason)
        assertEquals(1_000L + AfrHdmiSoundGap.PARTIAL_GRACE_MS, out.waitedMs)
        assertEquals(part, out.formats)
    }

    @Test
    fun flapping_restartsTheConfirm() {
        // Plugs in at 1.0 s, out again at 1.2 s, in for good at 1.6 s (two plug-in events on the Fire).
        val out = waitOn { ms ->
            when {
                ms < 1_000 -> emptySet()
                ms < 1_200 -> soundbar
                ms < 1_600 -> emptySet()
                else -> soundbar
            }
        }
        assertEquals(Reason.RETURNED, out.reason)
        assertEquals(1_600L + AfrHdmiSoundGap.FULL_CONFIRM_MS, out.waitedMs)
    }

    @Test
    fun neverBack_givesUpAtTheCap() {
        val out = waitOn { emptySet() }
        assertEquals(Reason.TIMED_OUT, out.reason)
        assertEquals(AfrHdmiSoundGap.MAX_HOLD_MS, out.waitedMs)
        assertTrue(out.formats.isEmpty())
    }

    @Test
    fun backButNotConfirmedAtTheCap_stillStopsAtTheCap() {
        val out = waitOn { ms -> if (ms < AfrHdmiSoundGap.MAX_HOLD_MS - 100) emptySet() else soundbar }
        assertEquals(Reason.TIMED_OUT, out.reason)
        assertEquals(AfrHdmiSoundGap.MAX_HOLD_MS, out.waitedMs)
    }

    @Test
    fun boxSeenDropping_waitsForADropThatIsStillComing() {
        // Request 200 ms before the start; the drop comes 300 ms in, sound back at 1.8 s.
        val out = waitOn(droppedBefore = true) { ms ->
            when {
                ms < 300 -> soundbar
                ms < 1_800 -> emptySet()
                else -> soundbar
            }
        }
        assertEquals(Reason.RETURNED, out.reason)
        assertEquals(1_800L + AfrHdmiSoundGap.FULL_CONFIRM_MS, out.waitedMs)
    }

    @Test
    fun boxSeenDropping_noDropInTheWindow_keepsTheFormats() {
        val out = waitOn(droppedBefore = true) { soundbar }
        assertEquals(Reason.FORMATS_KEPT, out.reason)
        assertEquals(AfrHdmiSoundGap.DROP_WINDOW_MS - 200, out.waitedMs)
    }

    @Test
    fun mayStillDrop_onlyOnABoxSeenDroppingAndJustAfterTheRequest() {
        assertTrue(AfrHdmiSoundGap.mayStillDrop(true, soundbar, soundbar, droppedBefore = true, sinceRequestMs = 200))
        assertFalse(AfrHdmiSoundGap.mayStillDrop(true, soundbar, soundbar, droppedBefore = false, sinceRequestMs = 200))
        assertFalse(AfrHdmiSoundGap.mayStillDrop(true, soundbar, soundbar, droppedBefore = true,
            sinceRequestMs = AfrHdmiSoundGap.DROP_WINDOW_MS))
        assertFalse(AfrHdmiSoundGap.mayStillDrop(false, soundbar, soundbar, droppedBefore = true, sinceRequestMs = 200))
    }
}
