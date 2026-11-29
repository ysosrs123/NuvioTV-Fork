package com.nuvio.tv.core.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SwapStartSizingTest {

    private val mb = 1024L * 1024L
    private val gb = 1024L * mb

    private fun free(roomMb: Long, swapFreeMb: Long = -1L) =
        BufferSizing.FreeMemory((144 + roomMb) * mb, 144 * mb, false, swapFreeMb)

    private fun sized(roomMb: Long, swapFreeMb: Long = -1L, fourK: Boolean = false) =
        BufferSizing.sizedBudgetMb(200, free(roomMb, swapFreeMb), 0, 0, fourK, 50)

    @Test
    fun `swap used up at the start keeps the keeper's line free once the buffer is full`() {
        assertEquals(200, sized(roomMb = 400))
        assertEquals(400 - 164 - 140, sized(roomMb = 400, swapFreeMb = 0))
        // 4K keeps 220 MB for its decoder: 400 - 164 - 220 = 16, held up by the 50 MB floor.
        assertEquals(50, sized(roomMb = 400, swapFreeMb = 0, fourK = true))
        assertEquals(500 - 164 - 220, sized(roomMb = 500, swapFreeMb = 0, fourK = true))
    }

    @Test
    fun `a box that keeps swap full with plenty free still gets its full size`() {
        assertEquals(200, sized(roomMb = 700, swapFreeMb = 0))
    }

    @Test
    fun `swap with room left sizes as before`() {
        assertEquals(sized(roomMb = 400), sized(roomMb = 400, swapFreeMb = 200))
        assertEquals(sized(roomMb = 300), sized(roomMb = 300, swapFreeMb = BufferMemoryKeeper.WARNING_SWAP_MB))
    }

    @Test
    fun `the floor still holds`() {
        assertEquals(50, sized(roomMb = 200, swapFreeMb = 0))
    }

    @Test
    fun `swap is read for sizing only on boxes up to 3 GB`() {
        assertTrue(BufferSizing.swapSizesStart(2 * gb))
        assertTrue(BufferSizing.swapSizesStart(3 * gb))
        assertFalse(BufferSizing.swapSizesStart(4 * gb))
        assertFalse(BufferSizing.swapSizesStart(0L))
    }

    @Test
    fun `without a swap reading a 4 GB box sizes exactly as before`() {
        val before = BufferSizing.FreeMemory(544 * mb, 144 * mb, false)
        assertEquals(-1L, before.swapFreeMb)
        assertEquals(
            BufferSizing.sizedBudgetMb(1000, before, 0, 0, false, 50),
            (400 - BufferSizing.SIZING_MARGIN_MB - 140).coerceIn(50, 1000)
        )
    }

    @Test
    fun `the sizing line says the swap when it was read`() {
        assertTrue(BufferSizing.describe(200, 96, free(400, 0), 0, 0).endsWith(" swapFreeMb=0"))
        assertFalse(BufferSizing.describe(200, 200, free(400), 0, 0).contains("swapFreeMb"))
    }
}
