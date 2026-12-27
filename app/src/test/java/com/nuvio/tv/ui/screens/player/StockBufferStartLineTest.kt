package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.player.BufferSizing
import com.nuvio.tv.core.player.StockBufferCeiling
import org.junit.Assert.assertEquals
import org.junit.Test

class StockBufferStartLineTest {
    private val mb = 1024L * 1024L

    @Test
    fun `the report line has the size before and after and why`() {
        val free = BufferSizing.FreeMemory(480 * mb, 216 * mb, false, 0L)
        val size = StockBufferCeiling.startSize(2_946 * mb, free, 20, 0, false, 19_000_000L)
        assertEquals(
            "buffer_start fromMb=138 toMb=76 why=short availMb=480 lineMb=216 swapFreeMb=0 engineMb=20 heldMb=0",
            startSizeLine(size, free, 20, 0),
        )
        val unread = StockBufferCeiling.startSize(2_946 * mb, null, 0, 0, false, 0L)
        assertEquals(
            "buffer_start fromMb=138 toMb=138 why=memory_unknown availMb=-1 lineMb=-1 swapFreeMb=-1 engineMb=0 heldMb=0",
            startSizeLine(unread, null, 0, 0),
        )
    }
}
