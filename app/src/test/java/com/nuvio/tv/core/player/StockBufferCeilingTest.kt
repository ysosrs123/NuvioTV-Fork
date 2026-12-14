package com.nuvio.tv.core.player

import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.util.Log
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocation
import androidx.media3.exoplayer.upstream.DefaultAllocator
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class StockBufferCeilingTest {

    // Media3 warns when the target fills with under 0.5 s ahead; on the JVM its stack-trace helper returns null.
    @Before
    fun silenceLog() = Log.setLogLevel(Log.LOG_LEVEL_OFF)

    @After
    fun restoreLog() = Log.setLogLevel(Log.LOG_LEVEL_ALL)

    private val mb = 1024L * 1024L
    private val playerId = PlayerId("test")
    private val allocator = DefaultAllocator(false, C.DEFAULT_BUFFER_SEGMENT_SIZE)
    private val taken = ArrayList<Allocation>()
    private var now = 0L
    private var boxCapMb = -1L

    private fun params(bufferedMs: Long) = LoadControl.Parameters(
        playerId, Timeline.EMPTY, MediaPeriodId(Any()), 0L, bufferedMs * 1000L, 1f,
        true, false, C.TIME_UNSET, C.TIME_UNSET
    )

    private fun fillTo(megabytes: Long) {
        while (allocator.totalBytesAllocated < megabytes * mb) taken += allocator.allocate()
        now += 1_000L
    }

    private fun stock(targetMb: Long, ceiling: StockBufferCeiling?) = ReservableLoadControl(
        allocator = allocator,
        minBufferMs = 50_000,
        maxBufferMs = 50_000,
        bufferForPlaybackMs = 2_500,
        bufferForPlaybackAfterRebufferMs = 5_000,
        targetBufferBytes = (targetMb * mb).toInt(),
        prioritizeTimeOverSizeThresholds = false,
        backBufferDurationMs = 1_500,
        retainBackBufferFromKeyframe = true,
        heapCeiling = ceiling,
    ).also {
        it.onPrepared(playerId)
        it.onTracksSelected(params(0), TrackGroupArray.EMPTY, arrayOf<ExoTrackSelection?>())
    }

    private fun ceiling(limitMb: Long, othersMb: Long) = StockBufferCeiling(
        heapLimitBytes = { limitMb * mb },
        heapUsedBytes = { othersMb * mb + allocator.memoryFootprint },
        boxCap = { if (boxCapMb < 0L) -1L else boxCapMb * mb },
        clock = { now },
    )

    @Test
    fun `a 384 or 512 MB heap with a usual set-up leaves the stock buffer its full 138 MB`() {
        for (others in listOf(40L, 77L, 133L, 180L)) {
            val bytes = StockBufferCeiling.ceilingBytes(384 * mb, (others + 138) * mb, 138 * mb, 0L)
            assertTrue("others=$others", bytes >= StockBufferCeiling.STOCK_TARGET_MB * mb)
        }
        assertTrue(StockBufferCeiling.ceilingBytes(512 * mb, (250 + 138) * mb, 138 * mb, 0L) >= 138 * mb)
    }

    @Test
    fun `a buffer far past Media3's target stops at 45 percent of the heap`() {
        val bytes = StockBufferCeiling.ceilingBytes(384 * mb, 383 * mb, 282 * mb, 0L)
        assertEquals(384 * mb * 45 / 100, bytes)
    }

    @Test
    fun `a heap filled by other data leaves the buffer only what is free above the reserve`() {
        val reserve = StockBufferCeiling.reserveBytes(384 * mb, 383 * mb, 114 * mb, 0L)
        assertEquals(384 * mb - 384 * mb * 15 / 100 - 269 * mb, reserve)
        assertEquals(StockBufferCeiling.MIN_BYTES, StockBufferCeiling.reserveBytes(384 * mb, 383 * mb, 20 * mb, 0L))
    }

    @Test
    fun `small heaps get a smaller share and pieces in the heap come out of it`() {
        assertEquals(256 * mb * 45 / 100, StockBufferCeiling.ceilingBytes(256 * mb, 80 * mb, 23 * mb, 0L))
        assertEquals(174 * mb * 45 / 100, StockBufferCeiling.ceilingBytes(174 * mb, 60 * mb, 10 * mb, 0L))
        assertEquals(384 * mb * 45 / 100 - 64 * mb, StockBufferCeiling.ceilingBytes(384 * mb, 200 * mb, 100 * mb, 64 * mb))
        assertEquals(Long.MAX_VALUE, StockBufferCeiling.ceilingBytes(0L, 0L, 0L, 0L))
    }

    @Test
    fun `without a heap ceiling a film with under 5 s ahead loads past the target up to the min-ahead ceiling`() {
        val lc = stock(targetMb = 20, ceiling = null)
        fillTo(20)
        assertFalse(lc.shouldContinueLoading(params(bufferedMs = 30_000)))
        assertTrue(lc.shouldContinueLoading(params(bufferedMs = 2_000)))
        fillTo(40)
        assertTrue(lc.shouldContinueLoading(params(bufferedMs = 2_000)))
        fillTo(52)
        assertFalse(lc.shouldContinueLoading(params(bufferedMs = 2_000)))
    }

    @Test
    fun `with enough buffered ahead the share stops loading`() {
        // Limit 64 MB: share 28.8 MB raised to the 32 MB floor, reserve 44.4 MB, target 40 MB.
        val lc = stock(targetMb = 40, ceiling = ceiling(limitMb = 64, othersMb = 10))
        fillTo(20)
        assertTrue(lc.shouldContinueLoading(params(bufferedMs = 30_000)))
        fillTo(31)
        assertTrue(lc.shouldContinueLoading(params(bufferedMs = 30_000)))
        fillTo(33)
        assertFalse(lc.shouldContinueLoading(params(bufferedMs = 30_000)))
    }

    @Test
    fun `with under 5 s ahead the share yields and loading goes on, so the film never stalls at it`() {
        val lc = stock(targetMb = 40, ceiling = ceiling(limitMb = 64, othersMb = 10))
        fillTo(29)
        assertTrue(lc.shouldContinueLoading(params(bufferedMs = 2_000)))
        fillTo(40)
        assertTrue(lc.shouldContinueLoading(params(bufferedMs = 4_900)))
    }

    @Test
    fun `the reserve stops loading even with under 5 s ahead, and playback may start on what is held`() {
        val lc = stock(targetMb = 40, ceiling = ceiling(limitMb = 64, othersMb = 10))
        fillTo(45)
        assertFalse(lc.shouldContinueLoading(params(bufferedMs = 2_000)))
        assertTrue(lc.shouldStartPlayback(params(bufferedMs = 1_000)))
    }

    @Test
    fun `below the ceiling the load control answers exactly as without one`() {
        val plain = stock(targetMb = 20, ceiling = null)
        val capped = stock(targetMb = 20, ceiling = ceiling(limitMb = 64, othersMb = 10))
        for (heldMb in listOf(0L, 5L, 12L, 19L, 20L, 24L)) {
            fillTo(heldMb)
            for (ahead in listOf(0L, 1_000L, 2_600L, 4_900L, 5_100L, 20_000L, 49_000L, 51_000L)) {
                assertEquals("held=$heldMb ahead=$ahead", plain.shouldContinueLoading(params(ahead)),
                    capped.shouldContinueLoading(params(ahead)))
                assertEquals("start held=$heldMb ahead=$ahead", plain.shouldStartPlayback(params(ahead)),
                    capped.shouldStartPlayback(params(ahead)))
            }
        }
    }

    @Test
    fun `only a box under 1_5 GB gets a size from its free memory, and a 2 GB box is left alone`() {
        val free = BufferSizing.FreeMemory(381 * mb, 144 * mb, false)
        assertEquals(69 * mb, StockBufferCeiling.boxCapBytes(1_200 * mb, free, 0, false, 50))
        assertEquals(-1L, StockBufferCeiling.boxCapBytes(1_917 * mb, free, 0, false, 50))
        assertEquals(-1L, StockBufferCeiling.boxCapBytes(2_048 * mb, free, 0, false, 50))
        assertEquals(-1L, StockBufferCeiling.boxCapBytes(3_900 * mb, free, 0, false, 50))
        assertEquals(-1L, StockBufferCeiling.boxCapBytes(0L, free, 0, false, 50))
        assertEquals(-1L, StockBufferCeiling.boxCapBytes(1_200 * mb, null, 0, false, 50))
        val tight = BufferSizing.FreeMemory(300 * mb, 144 * mb, false)
        assertEquals(50 * mb, StockBufferCeiling.boxCapBytes(1_200 * mb, tight, 0, false, 50))
    }

    @Test
    fun `what the buffer holds counts back, so it does not shrink itself as it fills`() {
        val filled = BufferSizing.FreeMemory(312 * mb, 144 * mb, false)
        assertEquals(69 * mb, StockBufferCeiling.boxCapBytes(1_200 * mb, filled, 69, false, 50))
        val roomy = BufferSizing.FreeMemory(700 * mb, 144 * mb, false)
        assertEquals(-1L, StockBufferCeiling.boxCapBytes(1_200 * mb, roomy, 0, false, 50))
    }

    @Test
    fun `the box size lifts once the box has room again, for the same film or the next on a reused player`() {
        boxCapMb = 8
        val lc = stock(targetMb = 20, ceiling = ceiling(limitMb = 64, othersMb = 10))
        fillTo(8)
        assertFalse(lc.shouldContinueLoading(params(bufferedMs = 30_000)))
        assertTrue(lc.shouldContinueLoading(params(bufferedMs = 2_000)))
        boxCapMb = -1
        now += StockBufferCeiling.BOX_READ_EVERY_MS
        assertTrue(lc.shouldContinueLoading(params(bufferedMs = 30_000)))
    }

    @Test
    fun `the heap is read at most every quarter second`() {
        var reads = 0
        var at = 0L
        val c = StockBufferCeiling({ reads++; 384 * mb }, { 100 * mb }, clock = { at })
        c.reached(0L, 0L, false)
        c.reached(0L, 0L, false)
        at += StockBufferCeiling.READ_EVERY_MS - 1
        c.reached(0L, 0L, false)
        assertEquals(1, reads)
        at += 1
        c.reached(0L, 0L, false)
        assertEquals(2, reads)
    }
}
