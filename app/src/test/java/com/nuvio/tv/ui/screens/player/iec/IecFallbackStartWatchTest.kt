package com.nuvio.tv.ui.screens.player.iec

import androidx.media3.exoplayer.audio.AudioSink
import com.nuvio.tv.ui.screens.player.fallbackRestartSeekMs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class IecFallbackStartWatchTest {

    private val ms = 1_000_000L
    private val none = emptyList<IecFallbackStartWatch.Step>()

    private fun run(
        watch: IecFallbackStartWatch,
        fromMs: Long,
        toMs: Long,
        playing: Boolean = true,
        position: (Long) -> Long
    ): List<IecFallbackStartWatch.Step> {
        val steps = mutableListOf<IecFallbackStartWatch.Step>()
        var t = fromMs
        while (t <= toMs) {
            watch.note(t * ms, position(t), playing)?.let { steps += it }
            t += 10
        }
        return steps
    }

    @Test
    fun aStillPositionRestartsOnceThenDecodes() {
        val watch = IecFallbackStartWatch()
        watch.arm()
        assertEquals(listOf(IecFallbackStartWatch.Step.RESTART), run(watch, 0, 1_600) { 5_000_000L })
        watch.onFlush()
        assertEquals(listOf(IecFallbackStartWatch.Step.DECODE), run(watch, 1_610, 4_700) { 5_000_000L })
        assertFalse(watch.isArmed)
        assertEquals(none, run(watch, 4_710, 8_000) { 5_000_000L })
    }

    @Test
    fun thePcmStepWaitsThreeSeconds() {
        val watch = IecFallbackStartWatch()
        watch.arm()
        assertEquals(listOf(IecFallbackStartWatch.Step.RESTART), run(watch, 0, 1_600) { 5_000_000L })
        watch.onFlush()
        assertEquals(none, run(watch, 1_610, 4_500) { 5_000_000L })
        assertEquals(listOf(IecFallbackStartWatch.Step.DECODE), run(watch, 4_510, 4_700) { 5_000_000L })
    }

    @Test
    fun aSeekBetweenTheStepsStartsTheWaitAgain() {
        val watch = IecFallbackStartWatch()
        watch.arm()
        assertEquals(listOf(IecFallbackStartWatch.Step.RESTART), run(watch, 0, 1_600) { 5_000_000L })
        watch.onFlush()
        assertEquals(none, run(watch, 1_610, 3_600) { 5_000_000L })
        watch.onFlush()
        assertEquals(none, run(watch, 3_610, 6_500) { 9_000_000L })
        assertEquals(listOf(IecFallbackStartWatch.Step.DECODE), run(watch, 6_510, 6_700) { 9_000_000L })
    }

    @Test
    fun nothingFiresBeforeOneAndAHalfSeconds() {
        val watch = IecFallbackStartWatch()
        watch.arm()
        assertEquals(none, run(watch, 0, 1_400) { 5_000_000L })
    }

    @Test
    fun aMovingPositionEndsTheWatch() {
        val watch = IecFallbackStartWatch()
        watch.arm()
        assertEquals(none, run(watch, 0, 5_000) { t -> 5_000_000L + t * 1_000L })
        assertFalse(watch.isArmed)
    }

    @Test
    fun aSmallWobbleIsNotMovement() {
        val watch = IecFallbackStartWatch()
        watch.arm()
        assertEquals(
            listOf(IecFallbackStartWatch.Step.RESTART),
            run(watch, 0, 1_600) { t -> 5_000_000L - (t % 60) * 1_000L }
        )
    }

    @Test
    fun soundThatMovesAfterTheRestartEndsTheWatch() {
        val watch = IecFallbackStartWatch()
        watch.arm()
        assertEquals(listOf(IecFallbackStartWatch.Step.RESTART), run(watch, 0, 1_600) { 5_000_000L })
        watch.onFlush()
        assertEquals(none, run(watch, 1_610, 6_000) { t -> 5_000_000L + (t - 1_610) * 1_000L })
        assertFalse(watch.isArmed)
    }

    @Test
    fun pausesAndAnUnknownPositionDoNotCount() {
        val watch = IecFallbackStartWatch()
        watch.arm()
        assertEquals(none, run(watch, 0, 5_000, playing = false) { 5_000_000L })
        assertEquals(none, run(watch, 5_010, 9_000) { AudioSink.CURRENT_POSITION_NOT_SET })
        val steps = mutableListOf<IecFallbackStartWatch.Step>()
        var t = 9_010L
        while (t < 15_000L) {
            val playing = (t / 1_000L) % 2L == 0L
            watch.note(t * ms, 5_000_000L, playing)?.let { steps += it }
            t += 10
        }
        assertEquals(none, steps)
    }

    @Test
    fun notArmedNeverFires() {
        val watch = IecFallbackStartWatch()
        assertNull(watch.note(0, 0, true))
        assertEquals(none, run(watch, 0, 10_000) { 5_000_000L })
    }

    @Test
    fun theRestartSeekGoesOneMillisecondBack() {
        assertEquals(3_169_181L, fallbackRestartSeekMs(3_169_182L))
        assertEquals(1L, fallbackRestartSeekMs(0L))
    }
}
