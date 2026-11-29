package com.nuvio.tv.core.player

import android.content.ComponentCallbacks2
import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.DefaultAllocator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WarningRegrowTest {

    private val mb = 1024L * 1024L
    private val minute = 60_000L
    private val playerId = PlayerId("test")
    private val allocator = DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE, 0, false)
    private var now = 1_000_000L
    private var free = BufferSizing.FreeMemory(515 * mb, 144 * mb, false)

    private val worker = object : BufferMemoryKeeper.Worker {
        override fun run(task: () -> Unit) = task()
        override fun runLater(delayMs: Long, task: () -> Unit) = Unit
    }

    private fun params() = LoadControl.Parameters(
        playerId, Timeline.EMPTY, MediaPeriodId(Any()), 0L, 0L, 1f, true, false, C.TIME_UNSET, C.TIME_UNSET
    )

    private fun keeper(budgetMb: Long, ceilingMb: Long): BufferMemoryKeeper {
        val control = ReservableLoadControl(
            allocator = allocator,
            minBufferMs = 15_000,
            maxBufferMs = 45_000,
            bufferForPlaybackMs = 3_000,
            bufferForPlaybackAfterRebufferMs = 3_000,
            targetBufferBytes = (budgetMb * mb).toInt(),
            prioritizeTimeOverSizeThresholds = false,
            backBufferDurationMs = 0,
            retainBackBufferFromKeyframe = true,
        ).also {
            it.onPrepared(playerId)
            it.onTracksSelected(params(), TrackGroupArray.EMPTY, arrayOf<ExoTrackSelection?>())
        }
        return BufferMemoryKeeper(
            control, { free }, { now }, worker, true, ceilingMb * mb,
            inFront = { true },
        ).also { it.onPlayingChanged(true) }
    }

    @Test
    fun `one warning keeps the ten minute cool-down and two or more wait thirty`() {
        assertEquals(10 * minute, WarningRegrow.coolDownMs(0))
        assertEquals(10 * minute, WarningRegrow.coolDownMs(1))
        assertEquals(30 * minute, WarningRegrow.coolDownMs(2))
        assertEquals(30 * minute, WarningRegrow.coolDownMs(5))
        assertTrue(WarningRegrow.coolDownOver(10 * minute, 0L, 1))
        assertFalse(WarningRegrow.coolDownOver(29 * minute, 0L, 2))
        assertTrue(WarningRegrow.coolDownOver(30 * minute, 0L, 2))
    }

    @Test
    fun `after repeated cuts the way back is one step a minute`() {
        val never = Long.MIN_VALUE / 2
        assertTrue(WarningRegrow.mayStepUp(10 * minute, 0L, 1, never))
        assertTrue(WarningRegrow.mayStepUp(10 * minute + 10_000L, 0L, 1, 10 * minute))
        assertTrue(WarningRegrow.mayStepUp(30 * minute, 0L, 3, never))
        assertFalse(WarningRegrow.mayStepUp(30 * minute + 10_000L, 0L, 3, 30 * minute))
        assertTrue(WarningRegrow.mayStepUp(31 * minute, 0L, 3, 30 * minute))
    }

    private val short = BufferSizing.FreeMemory(230 * mb, 144 * mb, false)
    private val roomy = BufferSizing.FreeMemory(515 * mb, 144 * mb, false)

    private fun cutThreeTimes(k: BufferMemoryKeeper) {
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        now += 152_000L
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        now += 249_000L
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
    }

    @Test
    fun `a buffer cut three times with the box short does not grow back ten minutes after the last warning`() {
        val budget = 456 * mb
        val k = keeper(budgetMb = 456, ceilingMb = 500)
        free = short
        cutThreeTimes(k)
        val first = budget - budget / 4
        val second = first - first / 4
        val third = second - second / 4
        assertEquals(third, k.warningCapBytes)
        assertEquals(192L, third / mb)

        free = roomy
        now += 10 * minute
        k.check()
        assertEquals(third, k.warningCapBytes)
        now += 15 * minute
        k.check()
        assertEquals(third, k.warningCapBytes)
        assertEquals(0L, k.grownBytes)

        now += 5 * minute
        k.check()
        assertEquals(third + budget / 4, k.warningCapBytes)
        now += 10_000L
        k.check()
        assertEquals(third + budget / 4, k.warningCapBytes)
        now += 50_000L
        k.check()
        assertEquals(third + budget / 2, k.warningCapBytes)
        now += minute
        k.check()
        assertEquals(-1L, k.warningCapBytes)
    }

    @Test
    fun `cuts on warnings the box's numbers do not back keep the usual ten minutes`() {
        val k = keeper(budgetMb = 456, ceilingMb = 500)
        free = roomy
        cutThreeTimes(k)
        assertEquals(192L, k.warningCapBytes / mb)
        now += 10 * minute
        k.check()
        assertTrue(k.warningCapBytes > 192 * mb || k.warningCapBytes < 0L)
    }

    @Test
    fun `the next film on a reused player starts the count again`() {
        val k = keeper(budgetMb = 456, ceilingMb = 500)
        free = short
        cutThreeTimes(k)
        k.onNewFilm()
        now += 6_000L
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        val cap = k.warningCapBytes
        free = roomy
        now += 10 * minute
        k.check()
        assertTrue(k.warningCapBytes > cap || k.warningCapBytes < 0L)
    }

    @Test
    fun `a single warning comes back after ten minutes as before`() {
        val k = keeper(budgetMb = 400, ceilingMb = 400)
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        assertEquals(300 * mb, k.effectiveCapBytes())
        now += 10 * minute - 1
        k.check()
        assertEquals(300 * mb, k.effectiveCapBytes())
        now += 1
        k.check()
        assertEquals(-1L, k.warningCapBytes)
        assertEquals(-1L, k.effectiveCapBytes())
    }

    @Test
    fun `a box with room and no warning grows its buffer as before`() {
        free = BufferSizing.FreeMemory(1_200 * mb, 144 * mb, false)
        val k = keeper(budgetMb = 456, ceilingMb = 500)
        now += minute
        k.check()
        assertEquals(32 * mb, k.grownBytes)
        now += 10_000L
        k.check()
        assertEquals(44 * mb, k.grownBytes)
        assertEquals(-1L, k.warningCapBytes)
        assertEquals(-1L, k.effectiveCapBytes())
    }
}
