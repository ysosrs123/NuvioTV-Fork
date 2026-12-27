package com.nuvio.tv.core.player

import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.util.Log
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.DefaultAllocator
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** A film's default buffer on a box up to 3.2 GB: smaller only with swap used up and memory near the low-memory line. */
class StockBufferStartSizeTest {

    @Before
    fun silenceLog() = Log.setLogLevel(Log.LOG_LEVEL_OFF)

    @After
    fun restoreLog() = Log.setLogLevel(Log.LOG_LEVEL_ALL)

    private val mb = 1024L * 1024L
    private val shield = 2_946L * mb
    private val web = 19_000_000L
    private val playerId = PlayerId("test")
    private val full = StockBufferCeiling.STOCK_TARGET_MB

    private fun free(availMb: Long, swapFreeMb: Long = 0L, low: Boolean = false) =
        BufferSizing.FreeMemory(availMb * mb, 216L * mb, low, swapFreeMb)

    private fun size(
        free: BufferSizing.FreeMemory?,
        ram: Long = shield,
        engineMb: Int = 0,
        heldMb: Int = 0,
        fourK: Boolean = false,
        bps: Long = web,
    ) = StockBufferCeiling.startSize(ram, free, engineMb, heldMb, fourK, bps)

    @Test
    fun `each side of the memory limit, then no more than what is missing`() {
        assertEquals(-1L, size(free(522)).capBytes)
        assertEquals("room", size(free(522)).why)
        assertEquals(137, size(free(521)).sizedMb)
        assertEquals("short", size(free(521)).why)
        assertEquals(137 * mb, size(free(521)).capBytes)
        assertEquals(96, size(free(480)).sizedMb)
        assertEquals(50, size(free(376)).sizedMb)
    }

    @Test
    fun `each side of the swap limit`() {
        val limit = BufferMemoryKeeper.WARNING_SWAP_MB
        assertEquals(50, size(free(376, swapFreeMb = limit - 1)).sizedMb)
        for (swap in listOf(limit, limit + 1, 400L, -1L)) for (avail in listOf(100L, 376L, 521L)) for (low in listOf(false, true)) {
            val s = size(free(avail, swap, low), engineMb = 224)
            assertEquals("swap=$swap avail=$avail", full, s.sizedMb)
            assertEquals(-1L, s.capBytes)
            assertEquals("swap_left", s.why)
        }
    }

    @Test
    fun `each side of the box limits`() {
        val from = BufferSizing.PIECE_CAP_RAM_BYTES
        val until = BufferSizing.SWAP_SIZING_RAM_BYTES
        for (ram in listOf(from, 1_917L * mb, shield, until - 1)) assertEquals(50, size(free(376), ram).sizedMb)
        for (ram in listOf(0L, 904L * mb, from - 1, until, 3_715L * mb, 7_852L * mb)) {
            assertEquals("ram=$ram", -1L, size(free(376), ram, engineMb = 224).capBytes)
            assertFalse(StockBufferCeiling.sizesStart(ram))
        }
        assertEquals(-1L, size(null).capBytes)
    }

    @Test
    fun `a Shield with swap used up that has room keeps its size`() {
        for (avail in listOf(539L, 574L, 788L, 810L, 977L)) assertEquals(-1L, size(free(avail)).capBytes)
    }

    @Test
    fun `the engine counts with what its profile may still take`() {
        assertEquals(-1L, size(free(666), engineMb = 144).capBytes)
        assertEquals(137, size(free(665), engineMb = 144).sizedMb)
        assertEquals(58, size(free(666), engineMb = 224).sizedMb)
        assertEquals(-1L, size(free(746), engineMb = 224).capBytes)
    }

    @Test
    fun `what the last film still holds counts back and a decoder in app memory asks for more`() {
        assertEquals(96, size(free(430), heldMb = 50).sizedMb)
        assertEquals(58, size(free(522), fourK = true).sizedMb)
    }

    @Test
    fun `low memory gives the least size`() {
        assertEquals(50, size(free(900, low = true)).sizedMb)
    }

    @Test
    fun `the least size holds 8 seconds of any film up to 100 Mbit per second`() {
        for (mbps in listOf(5L, 19L, 40L, 60L, 80L, 100L)) {
            val floor = size(free(230), bps = mbps * 1_000_000L).sizedMb
            assertTrue("$mbps Mbit/s: $floor MB", floor * mb * 8.0 / (mbps * 1_000_000.0) >= 8.0)
            assertTrue(floor in 50..96)
        }
        assertEquals(77, StockBufferCeiling.startFloorMb(80_000_000L))
        assertEquals(96, StockBufferCeiling.startFloorMb(100_000_000L))
        assertEquals(96, StockBufferCeiling.startFloorMb(140_000_000L))
        assertEquals(80, StockBufferCeiling.startFloorMb(0L))
    }

    private fun control(capMb: Long): Pair<ReservableLoadControl, DefaultAllocator> {
        val allocator = DefaultAllocator(false, C.DEFAULT_BUFFER_SEGMENT_SIZE)
        val lc = ReservableLoadControl(
            allocator, 50_000, 50_000, 2_500, 5_000, (20 * mb).toInt(), false, 1_500, true,
            heapCeiling = StockBufferCeiling(
                heapLimitBytes = { 512 * mb }, heapUsedBytes = { 60 * mb }, clock = { 0L },
                startCapBytes = if (capMb < 0L) -1L else capMb * mb,
            ),
        )
        lc.onPrepared(playerId)
        lc.onTracksSelected(params(0), TrackGroupArray.EMPTY, arrayOf<ExoTrackSelection?>())
        return lc to allocator
    }

    private fun params(bufferedMs: Long) = LoadControl.Parameters(
        playerId, Timeline.EMPTY, MediaPeriodId(Any()), 0L, bufferedMs * 1000L, 1f,
        true, false, C.TIME_UNSET, C.TIME_UNSET
    )

    private fun DefaultAllocator.fillTo(megabytes: Long) {
        while (totalBytesAllocated < megabytes * mb) allocate()
    }

    @Test
    fun `loading stops at the start size but never with under 5 s ahead`() {
        val (lc, allocator) = control(capMb = 8)
        allocator.fillTo(7)
        assertTrue(lc.shouldContinueLoading(params(30_000)))
        allocator.fillTo(8)
        assertFalse(lc.shouldContinueLoading(params(30_000)))
        assertFalse(lc.shouldContinueLoading(params(5_000)))
        assertTrue(lc.shouldContinueLoading(params(4_900)))
        assertTrue(lc.shouldStartPlayback(params(5_000)))
    }

    @Test
    fun `a player kept for the next film takes that film's size, up and down`() {
        val (lc, allocator) = control(capMb = 8)
        allocator.fillTo(10)
        assertFalse(lc.shouldContinueLoading(params(30_000)))
        lc.takeStartSize(control(capMb = -1).first)
        assertTrue(lc.shouldContinueLoading(params(30_000)))
        lc.takeStartSize(control(capMb = 9).first)
        assertFalse(lc.shouldContinueLoading(params(30_000)))
    }
}
