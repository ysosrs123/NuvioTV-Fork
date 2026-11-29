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
import org.junit.Test

class LastWarningPiecesTest {

    private val mb = 1024L * 1024L
    private val playerId = PlayerId("test")
    private val allocator = DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE, 0, false)
    private var now = 1_000_000L
    // Inbox 591 at its level 80: 325 MB free, line 144 MB, swap 166 MB free. The box's numbers do not back the warning.
    private val free = BufferSizing.FreeMemory(325 * mb, 144 * mb, false)
    private var front = true
    private var drops = 0

    private val worker = object : BufferMemoryKeeper.Worker {
        override fun run(task: () -> Unit) = task()
        override fun runLater(delayMs: Long, task: () -> Unit) = Unit
    }

    private fun params() = LoadControl.Parameters(
        playerId, Timeline.EMPTY, MediaPeriodId(Any()), 0L, 0L, 1f, true, false, C.TIME_UNSET, C.TIME_UNSET
    )

    private fun control() = ReservableLoadControl(
        allocator = allocator,
        minBufferMs = 15_000,
        maxBufferMs = 45_000,
        bufferForPlaybackMs = 3_000,
        bufferForPlaybackAfterRebufferMs = 3_000,
        targetBufferBytes = (120 * mb).toInt(),
        prioritizeTimeOverSizeThresholds = false,
        backBufferDurationMs = 0,
        retainBackBufferFromKeyframe = true,
    ).also {
        it.onPrepared(playerId)
        it.onTracksSelected(params(), TrackGroupArray.EMPTY, arrayOf<ExoTrackSelection?>())
    }

    private fun keeper(
        lc: ReservableLoadControl = control(),
        ramMb: Long = 1_920L,
        fireOs: Boolean = false,
        playing: Boolean = true,
        budgetManaged: Boolean = true,
    ) = BufferMemoryKeeper(
        lc, { free }, { now }, worker, budgetManaged, 0L,
        swapFreeMb = { 166L },
        inFront = { front },
        fireOs = fireOs,
        smallBox = BufferSizing.isSmallBox(ramMb * mb),
        pausedCutNeedsProof = ramMb * mb >= BufferSizing.PAUSED_CUT_PROOF_FROM_BYTES,
        onLastWarningPieces = { drops++ },
    ).also { it.onPlayingChanged(playing) }

    @Test
    fun `a 1_9 GB box playing lets the pieces go on the last warning although its numbers look fine`() {
        assertFalse(BufferMemoryKeeper.warningStands(free, 166L))
        keeper().onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertEquals(1, drops)
    }

    @Test
    fun `one drop per burst of warnings`() {
        val k = keeper()
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        now += 2_000L
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertEquals(1, drops)
        now += BufferMemoryKeeper.WARNING_BURST_MS
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertEquals(2, drops)
    }

    @Test
    fun `milder warnings leave the pieces alone`() {
        val k = keeper()
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_MODERATE)
        assertEquals(0, drops)
    }

    @Test
    fun `paused, behind another app, Fire OS, under 1_8 GB and 4 GB boxes are left alone`() {
        keeper(playing = false).onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        keeper(fireOs = true).onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        keeper(ramMb = 1_670L).onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        keeper(ramMb = 4_096L).onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        front = false
        keeper().onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertEquals(0, drops)
    }

    @Test
    fun `a hand-set buffer lets the pieces go and keeps its own size`() {
        val lc = control()
        val k = keeper(lc = lc, budgetManaged = false)
        k.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertEquals(1, drops)
        assertEquals(-1L, k.warningCapBytes)
        assertEquals((120 * mb).toInt(), lc.allocatorTargetBytes())
    }
}
