package com.nuvio.tv.core.player

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class ThumbAddressReserveTest {
    @After
    fun reset() = BufferSizing.resetThumbAddressWantForTest()

    @Test
    fun theBufferLeavesRoomOnlyWhileThumbnailsAsk() {
        BufferSizing.resetThumbAddressWantForTest()
        assertEquals(0L, BufferSizing.thumbAddressReserveMb(nowMs = 10_000L))
        BufferSizing.noteThumbAddressWanted(nowMs = 10_000L)
        assertEquals(BufferSizing.THUMB_ADDRESS_RESERVE_MB, BufferSizing.thumbAddressReserveMb(nowMs = 10_000L))
        assertEquals(BufferSizing.THUMB_ADDRESS_RESERVE_MB,
            BufferSizing.thumbAddressReserveMb(nowMs = 10_000L + BufferSizing.THUMB_ADDRESS_WANT_MS - 1))
        assertEquals(0L, BufferSizing.thumbAddressReserveMb(nowMs = 10_000L + BufferSizing.THUMB_ADDRESS_WANT_MS))
    }

    @Test
    fun theBufferGivesBackMemoryOnlyWhileACopyDecodes() {
        BufferSizing.resetThumbAddressWantForTest()
        assertEquals(0L, BufferSizing.thumbMemoryReserveMb(nowMs = 5_000L))
        BufferSizing.noteThumbMemoryWanted(nowMs = 5_000L)
        assertEquals(BufferSizing.THUMB_MEMORY_RESERVE_MB, BufferSizing.thumbMemoryReserveMb(nowMs = 6_000L))
        assertEquals(0L, BufferSizing.thumbMemoryReserveMb(nowMs = 5_000L + BufferSizing.THUMB_ADDRESS_WANT_MS))
    }
}
