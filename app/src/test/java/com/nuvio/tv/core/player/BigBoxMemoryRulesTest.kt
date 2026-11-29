package com.nuvio.tv.core.player

import android.content.ComponentCallbacks2
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2 GB and 4 GB boxes with a 384 or 512 MB heap and no warning from Android: none of the memory rules changes anything. */
class BigBoxMemoryRulesTest {

    private val mb = 1024L * 1024L
    private val boxes = listOf(1_917L * mb, 2_048L * mb, 3_900L * mb)

    @Test
    fun `the stock buffer gets no size from free memory and its heap ceiling sits above Media3's target`() {
        for (ram in boxes) for (freeMb in listOf(250L, 381L, 500L, 1_200L)) {
            val free = BufferSizing.FreeMemory(freeMb * mb, 144 * mb, false)
            assertEquals(-1L, StockBufferCeiling.boxCapBytes(ram, free, 0, false, 50))
            assertEquals(-1L, StockBufferCeiling.boxCapBytes(ram, free, 0, true, 50))
        }
        val target = StockBufferCeiling.STOCK_TARGET_MB * mb
        for (heapMb in listOf(384L, 512L)) for (othersMb in listOf(60L, 120L, 180L)) {
            val bytes = StockBufferCeiling.ceilingBytes(heapMb * mb, othersMb * mb + target, target, 0L)
            assertTrue("heap=$heapMb others=$othersMb", bytes > target)
        }
    }

    @Test
    fun `a 4 GB box never holds the speed-up whatever Android sends`() {
        var released = 0
        val hold = SpeedupWarningHold(smallBox = false, fireOs = false, inFront = { true }, clock = { 0L },
            release = { released++ }, stands = { true })
        for (level in listOf(
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE, ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW,
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL, ComponentCallbacks2.TRIM_MEMORY_BACKGROUND,
            ComponentCallbacks2.TRIM_MEMORY_COMPLETE,
        )) assertFalse(hold.onTrimMemory(level))
        assertEquals(400 * mb, hold.room(400 * mb, 0L))
        assertEquals(0, released)
    }

    @Test
    fun `a 2 GB box with no warning, or one its numbers do not back, keeps its read-ahead`() {
        val quiet = SpeedupWarningHold(smallBox = true, fireOs = false, inFront = { true }, clock = { 0L },
            stands = { false })
        assertEquals(400 * mb, quiet.room(400 * mb, 0L))
        assertFalse(quiet.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL))
        assertFalse(quiet.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE))
        assertEquals(400 * mb, quiet.room(400 * mb, 0L))
    }

    @Test
    fun `with no warning cut the way back follows the usual cool-down`() {
        val never = Long.MIN_VALUE / 2
        for (now in listOf(0L, 60_000L, 3_600_000L)) {
            assertEquals(BufferMemoryKeeper.warningCoolDownOver(now, never), WarningRegrow.coolDownOver(now, never, 0))
            assertTrue(WarningRegrow.mayStepUp(now, never, 0, never))
        }
        assertEquals(BufferMemoryKeeper.WARNING_COOL_DOWN_MS, WarningRegrow.coolDownMs(0))
        assertEquals(BufferMemoryKeeper.WARNING_COOL_DOWN_MS, WarningRegrow.coolDownMs(1))
    }
}
