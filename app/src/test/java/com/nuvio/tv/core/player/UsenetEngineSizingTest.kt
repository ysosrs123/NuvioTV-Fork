package com.nuvio.tv.core.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class UsenetEngineSizingTest {

    private val mb = 1024L * 1024L
    private val gb = 1024L * mb

    private fun free(availMb: Long, thresholdMb: Long, low: Boolean = false, swapFreeMb: Long = -1L) =
        BufferSizing.FreeMemory(availMb * mb, thresholdMb * mb, low, swapFreeMb)

    private fun cache(aheadMb: Long, backMb: Long) = BufferSizing.MpvCache(aheadMb * mb, backMb * mb)

    private val boxes = listOf(0L, 904 * mb, (1.3 * gb).toLong(), (1.9 * gb).toLong(), (2.8 * gb).toLong(), (3.8 * gb).toLong(), 8 * gb)
    private val frees = listOf(
        null, free(248, 64), free(400, 64), free(425, 130), free(588, 130), free(740, 130), free(409, 144),
        free(257, 144, swapFreeMb = 65), free(1288, 220), free(2400, 220), free(2400, 220, low = true), free(5600, 300),
    )

    @Test
    fun `any other stream sizes exactly as before`() {
        for (box in boxes) {
            // What the player gets for a stream that is not the engine's, with the engine running at its largest limit.
            val engine = BufferSizing.engineGrowthMb(box) {
                com.nuvio.tv.core.usenet.UsenetEngineMemory.outsideBudgetMb(false, 224, null)
            }
            assertEquals(0, engine)
            for (f in frees) for (fourK in listOf(false, true)) for (bps in listOf(0L, 8_000_000L, 80_000_000L)) {
                val boxMb = BufferSizing.autoBufferMbForRam(box)
                val floor = BufferSizing.sizedFloorMb(BufferSizing.isOneGbBox(box, lowRamDevice = false), bps)
                for ((window, held) in listOf(0 to 0, 96 to 0, 0 to 80)) {
                    assertEquals(
                        "$box $f $fourK $bps",
                        BufferSizing.sizedBudgetMb(boxMb, f, window, held, fourK, floor),
                        BufferSizing.sizedBudgetMb(boxMb, f, window + engine, held, fourK, floor)
                    )
                }
                for (automatic in listOf(true, false)) {
                    assertEquals(
                        "$box $f $fourK $bps $automatic",
                        BufferSizing.mpvCacheFor(box, automatic, f, bps, fourK),
                        BufferSizing.mpvCacheFor(box, automatic, f, bps, fourK, outsideBudgetMb = engine)
                    )
                }
            }
        }
    }

    @Test
    fun `boxes from 2_3 GB up never count the engine and never ask for its memory`() {
        for (box in listOf((2.3 * gb).toLong(), (2.8 * gb).toLong(), (3.8 * gb).toLong(), 8 * gb)) {
            var asked = false
            assertEquals(0, BufferSizing.engineGrowthMb(box) { asked = true; 224 })
            assertFalse(asked)
        }
        for (box in listOf(0L, 904 * mb, (1.3 * gb).toLong(), (1.9 * gb).toLong(), (2.2 * gb).toLong())) {
            for (engine in listOf(96, 144, 224)) assertEquals(engine, BufferSizing.engineGrowthMb(box) { engine })
        }
    }

    @Test
    fun `a 2 GB box leaves room for the engine when memory is short`() {
        val boxMb = BufferSizing.autoBufferMbForRam((1.9 * gb).toLong())
        // Fire TV Stick 4K Max: 588 MB free against a 130 MB line, 290 MB spare.
        val stick = free(588, 130)
        assertEquals(200, BufferSizing.sizedBudgetMb(boxMb, stick, 0, 0))
        assertEquals(194, BufferSizing.sizedBudgetMb(boxMb, stick, 96, 0))
        assertEquals(146, BufferSizing.sizedBudgetMb(boxMb, stick, 144, 0))
        assertEquals(66, BufferSizing.sizedBudgetMb(boxMb, stick, 224, 0))
        // With other apps stopped there is room for the box size and every profile.
        for (engine in listOf(96, 144, 224)) assertEquals(200, BufferSizing.sizedBudgetMb(boxMb, free(740, 130), engine, 0))
        // Never under the floor.
        for (engine in listOf(96, 144, 224)) assertEquals(50, BufferSizing.sizedBudgetMb(boxMb, free(425, 130), engine, 0))
    }

    @Test
    fun `a 1 GB box keeps its floor`() {
        val box = 904 * mb
        val boxMb = BufferSizing.autoBufferMbForRam(box)
        val floor = BufferSizing.sizedFloorMb(BufferSizing.isOneGbBox(box, lowRamDevice = false), 0L)
        val tv = free(400, 64)
        assertEquals(100, BufferSizing.sizedBudgetMb(boxMb, tv, 0, 0, floorMb = floor))
        assertEquals(72, BufferSizing.sizedBudgetMb(boxMb, tv, 96, 0, floorMb = floor))
        assertEquals(24, BufferSizing.sizedBudgetMb(boxMb, tv, 144, 0, floorMb = floor))
        assertEquals(24, BufferSizing.sizedBudgetMb(boxMb, tv, 224, 0, floorMb = floor))
    }

    @Test
    fun `MPV's cache leaves room for the engine on small boxes`() {
        val stick = (1.9 * gb).toLong()
        val f = free(588, 130)
        assertEquals(BufferSizing.MPV_CACHE_DEFAULT, BufferSizing.mpvCacheFor(stick, true, f))
        assertEquals(BufferSizing.MPV_CACHE_DEFAULT, BufferSizing.mpvCacheFor(stick, true, f, outsideBudgetMb = 96))
        assertEquals(BufferSizing.MPV_CACHE_DEFAULT, BufferSizing.mpvCacheFor(stick, true, f, outsideBudgetMb = 144))
        assertEquals(cache(64, 2), BufferSizing.mpvCacheFor(stick, true, f, outsideBudgetMb = 224))
        val oneGb = 904 * mb
        val tv = free(400, 64)
        assertEquals(cache(64, 36), BufferSizing.mpvCacheFor(oneGb, true, tv))
        assertEquals(cache(64, 8), BufferSizing.mpvCacheFor(oneGb, true, tv, outsideBudgetMb = 96))
        assertEquals(cache(24, 0), BufferSizing.mpvCacheFor(oneGb, true, tv, outsideBudgetMb = 144))
        // A size set by hand and bigger boxes keep today's cache.
        assertEquals(BufferSizing.MPV_CACHE_DEFAULT, BufferSizing.mpvCacheFor(oneGb, false, tv, outsideBudgetMb = 224))
        assertEquals(BufferSizing.MPV_CACHE_DEFAULT, BufferSizing.mpvCacheFor(8 * gb, true, tv, outsideBudgetMb = 224))
    }
}
