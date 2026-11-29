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

class PausedWarningCutTest {

    private val mb = 1024L * 1024L
    private val playerId = PlayerId("test")
    private val allocator = DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE, 0, false)
    private var now = 1_000_000L
    // Room above the line, so only the warning acts and not the free-memory rules.
    private var free = BufferSizing.FreeMemory(700 * mb, 144 * mb, false)
    private var front = true

    private val worker = object : BufferMemoryKeeper.Worker {
        override fun run(task: () -> Unit) = task()
        override fun runLater(delayMs: Long, task: () -> Unit) = Unit
    }

    private fun params(bufferedMs: Long) = LoadControl.Parameters(
        playerId, Timeline.EMPTY, MediaPeriodId(Any()), 0L, bufferedMs * 1000L, 1f, true, false,
        C.TIME_UNSET, C.TIME_UNSET
    )

    private fun control(budgetMb: Int) = ReservableLoadControl(
        allocator = allocator,
        minBufferMs = 15_000,
        maxBufferMs = 45_000,
        bufferForPlaybackMs = 3_000,
        bufferForPlaybackAfterRebufferMs = 3_000,
        targetBufferBytes = budgetMb * 1024 * 1024,
        prioritizeTimeOverSizeThresholds = false,
        backBufferDurationMs = 0,
        retainBackBufferFromKeyframe = true,
    ).also {
        it.onPrepared(playerId)
        it.onTracksSelected(params(0), TrackGroupArray.EMPTY, arrayOf<ExoTrackSelection?>())
    }

    private fun keeper(
        lc: ReservableLoadControl,
        smallBox: Boolean,
        warningsOnly: Boolean = false,
        ramBytes: Long = 1_670L * mb,
    ) = BufferMemoryKeeper(
        lc, { free }, { now }, worker, true, 0L,
        inFront = { front },
        warningsOnly = warningsOnly,
        smallBox = smallBox,
        pausedCutNeedsProof = ramBytes >= BufferSizing.PAUSED_CUT_PROOF_FROM_BYTES,
    ).also { it.onPlayingChanged(false) }

    @Test
    fun `a 1_67 GB box is cut on the warning alone while paused`() {
        val lc = control(budgetMb = 120)
        val k = keeper(lc, smallBox = true, ramBytes = 1_670L * mb)
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertEquals(90 * mb, k.effectiveCapBytes())
    }

    @Test
    fun `a 2 GB box keeps its paused buffer when its own numbers do not back the warning`() {
        val lc = control(budgetMb = 120)
        val k = keeper(lc, smallBox = true, ramBytes = 2_048L * mb)
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertEquals(-1L, k.warningCapBytes)
        assertEquals((120 * mb).toInt(), lc.allocatorTargetBytes())
    }

    @Test
    fun `a 2 GB box is cut while paused when its numbers back the warning`() {
        free = BufferSizing.FreeMemory(200 * mb, 144 * mb, false)
        val lc = control(budgetMb = 120)
        val k = keeper(lc, smallBox = true, ramBytes = 2_048L * mb)
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertEquals(90 * mb, k.warningCapBytes)
    }

    @Test
    fun `a 2 GB box playing is still cut on the warning alone`() {
        val lc = control(budgetMb = 120)
        val k = keeper(lc, smallBox = true, ramBytes = 2_048L * mb)
        k.onPlayingChanged(true)
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertEquals(90 * mb, k.effectiveCapBytes())
    }

    @Test
    fun `a strong warning while paused on a small box cuts the buffer as it would while playing`() {
        val lc = control(budgetMb = 120)
        val k = keeper(lc, smallBox = true)
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertEquals(90 * mb, k.effectiveCapBytes())
        assertEquals((90 * mb).toInt(), lc.allocatorTargetBytes())
        while (allocator.totalBytesAllocated < 90 * mb) allocator.allocate()
        assertFalse(lc.shouldContinueLoading(params(bufferedMs = 20_000)))
    }

    @Test
    fun `stock buffers on a small box are cut while paused too`() {
        val lc = control(budgetMb = 120)
        val k = keeper(lc, smallBox = true, warningsOnly = true)
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertEquals(90 * mb, k.effectiveCapBytes())
    }

    @Test
    fun `a 4 GB box keeps its paused buffer through the same warning`() {
        free = BufferSizing.FreeMemory(1_200 * mb, 216 * mb, false)
        val lc = control(budgetMb = 120)
        val k = keeper(lc, smallBox = false)
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertEquals(-1L, k.warningCapBytes)
        assertEquals(-1L, k.effectiveCapBytes())
        assertEquals((120 * mb).toInt(), lc.allocatorTargetBytes())
    }

    @Test
    fun `a paused small box behind another app is not cut`() {
        front = false
        val lc = control(budgetMb = 120)
        val k = keeper(lc, smallBox = true)
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertEquals(-1L, k.warningCapBytes)
    }

    @Test
    fun `playing again after a paused cut waits the cool-down before growing back`() {
        val lc = control(budgetMb = 120)
        val k = keeper(lc, smallBox = true)
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        k.onPlayingChanged(true)
        now += BufferMemoryKeeper.WARNING_COOL_DOWN_MS - 1
        k.check()
        assertEquals(90 * mb, k.effectiveCapBytes())
        now += 1
        k.check()
        assertTrue(k.warningCapBytes < 0L)
    }
}
