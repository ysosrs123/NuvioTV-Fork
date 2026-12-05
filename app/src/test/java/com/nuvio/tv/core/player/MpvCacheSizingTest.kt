package com.nuvio.tv.core.player

import com.nuvio.tv.data.repository.NativeMemoryItems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MpvCacheSizingTest {

    private val mb = 1024L * 1024L
    private val gb = 1024L * mb

    private fun free(availMb: Long, thresholdMb: Long, low: Boolean = false, swapFreeMb: Long = -1L) =
        BufferSizing.FreeMemory(availMb * mb, thresholdMb * mb, low, swapFreeMb)

    private fun cache(aheadMb: Long, backMb: Long) = BufferSizing.MpvCache(aheadMb * mb, backMb * mb)

    private val plenty = free(availMb = 1_200, thresholdMb = 144)
    private val low = free(availMb = 200, thresholdMb = 144, low = true)

    private fun sized(totalMem: Long, free: BufferSizing.FreeMemory?, automatic: Boolean = true, bitrate: Long = 0L, fourK: Boolean = false) =
        BufferSizing.mpvCacheFor(totalMem, automatic, free, bitrate, fourK)

    @Test
    fun `today's cache is 64 MB ahead and 64 MB behind`() {
        assertEquals(cache(64, 64), BufferSizing.MPV_CACHE_DEFAULT)
        assertEquals(128L, BufferSizing.MPV_CACHE_DEFAULT.totalMb)
    }

    @Test
    fun `1 GB box takes its automatic buffer size and fills ahead first`() {
        val box = (0.9 * gb).toLong()
        assertEquals(cache(64, 36), sized(box, null))
        assertEquals(cache(64, 36), sized(box, plenty))
        assertEquals(cache(24, 0), sized(box, low))
        assertEquals(cache(39, 0), sized(box, low, bitrate = 40_000_000L))
    }

    @Test
    fun `1_5 GB box takes its automatic buffer size`() {
        val box = (1.3 * gb).toLong()
        assertEquals(cache(64, 61), sized(box, null))
        assertEquals(cache(64, 61), sized(box, plenty))
        assertEquals(cache(50, 0), sized(box, low))
    }

    @Test
    fun `1_9 GB box keeps today's cache with room and is lowered to what is free`() {
        val box = (1.9 * gb).toLong()
        assertEquals(BufferSizing.MPV_CACHE_DEFAULT, sized(box, null))
        assertEquals(BufferSizing.MPV_CACHE_DEFAULT, sized(box, plenty))
        // 400 - 144 - 28 - 140 = 88 MB
        assertEquals(cache(64, 24), sized(box, free(availMb = 400, thresholdMb = 144)))
        // A 4K decoder in app memory keeps 220 MB for itself: down to the floor, all of it ahead.
        assertEquals(cache(50, 0), sized(box, free(availMb = 400, thresholdMb = 144), fourK = true))
        assertEquals(cache(50, 0), sized(box, low))
        // The Mi Box 4 of inbox 726: 257 MB available, 144 MB line, 65 MB of swap free.
        assertEquals(cache(50, 0), sized(box, free(availMb = 257, thresholdMb = 144, swapFreeMb = 65)))
    }

    @Test
    fun `a size set by hand keeps today's cache on a small box`() {
        assertEquals(BufferSizing.MPV_CACHE_DEFAULT, sized((1.9 * gb).toLong(), low, automatic = false))
        assertEquals(BufferSizing.MPV_CACHE_DEFAULT, sized((0.9 * gb).toLong(), low, automatic = false))
        assertFalse(BufferSizing.mpvCacheFollowsBox((1.9 * gb).toLong(), automatic = false))
    }

    @Test
    fun `ahead never goes over today's 64 MB`() {
        for (box in listOf((0.9 * gb).toLong(), (1.3 * gb).toLong(), (1.9 * gb).toLong())) {
            for (f in listOf(null, plenty, low, free(availMb = 330, thresholdMb = 144))) {
                val c = sized(box, f)
                assertTrue(c.aheadBytes <= 64 * mb)
                assertTrue(c.aheadBytes + c.backBytes <= 128 * mb)
            }
        }
    }

    @Test
    fun `boxes from 2_3 GB up keep today's cache whatever is free`() {
        for (box in listOf((2.3 * gb).toLong(), (2.8 * gb).toLong(), 4 * gb, 8 * gb)) {
            assertFalse(BufferSizing.mpvCacheFollowsBox(box, automatic = true))
            assertEquals(BufferSizing.MPV_CACHE_DEFAULT, sized(box, null))
            assertEquals(BufferSizing.MPV_CACHE_DEFAULT, sized(box, low))
            assertEquals(BufferSizing.MPV_CACHE_DEFAULT, sized(box, low, fourK = true))
        }
        assertTrue(BufferSizing.mpvCacheFollowsBox((2.2 * gb).toLong(), automatic = true))
    }

    @Test
    fun `unknown memory keeps today's cache`() {
        assertFalse(BufferSizing.mpvCacheFollowsBox(0L, automatic = true))
        assertEquals(BufferSizing.MPV_CACHE_DEFAULT, sized(0L, low))
        assertEquals(BufferSizing.MPV_CACHE_DEFAULT, sized(-1L, null))
    }

    @Test
    fun `the native memory line shows MPV's cache and the torrent engine's memory`() {
        val items = NativeMemoryItems.Items(
            rangeHeldBytes = 0L, rangePieces = 0L, rangeIdleBytes = 0L, bufferBytes = null,
            pictureBytes = 9L shl 20, libassPlayers = 0, pluginRuntime = false,
            loaderThreads = 0, dispatcherWorkers = 13, playbackThreads = 0, rangeWorkers = 0, openFiles = 271,
            mpvCache = cache(34, 16), torrentMemoryUsedBytes = 40L shl 20, torrentMemoryCapacityBytes = 242L shl 20
        )
        assertEquals(
            "Native memory items: range pieces 0 MB (0), range pool 0 MB, player buffer none, mpv cache 34+16 MB, " +
                "torrent memory 40 of 242 MB, pictures 9 MB, libass 0, plugin runtime off, loader threads 0, " +
                "dispatcher workers 13, playback threads 0, range workers 0, open files 271",
            NativeMemoryItems.format(items)
        )
    }

    @Test
    fun `MPV's cache is reported only while MPV plays`() {
        PlaybackMemoryFacts.onMpvStarted("auto_safe", cache(34, 16))
        assertEquals(cache(34, 16), PlaybackMemoryFacts.mpvCache())
        PlaybackMemoryFacts.onExoBuilt(nativeMemory = true, buffer = "automatic", allocator = null)
        assertEquals(null, PlaybackMemoryFacts.mpvCache())
        PlaybackMemoryFacts.clear()
    }
}
